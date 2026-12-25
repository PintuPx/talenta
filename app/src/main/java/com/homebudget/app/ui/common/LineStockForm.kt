package com.homebudget.app.ui.common

import androidx.lifecycle.SavedStateHandle
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.inventory.StockLineInput
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockMatching
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.domain.report.ItemNameKey
import com.homebudget.app.domain.shopping.ShoppingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

/** What the expense form and bill review need for stock and the shopping list. */
class StockFormTools @Inject constructor(
    val stock: StockRepository,
    val shopping: ShoppingRepository,
    val settings: SettingsRepository,
    val monthLocks: MonthLockRepository,
)

/** A short message inside the item sheet, where a message at the bottom of the screen would be hidden. */
data class LineNotice(val lineKey: String, val text: String)

/** Stock on the lines of a form, by line key. A line without an entry in [parts] has no Stock part. */
data class LineStockUi(
    val marks: Map<String, StockMark> = emptyMap(),
    val parts: Map<String, LineStock> = emptyMap(),
    /** Null while the list is loading. */
    val choices: List<StockChoice>? = null,
    val choicesError: String? = null,
    val busy: Boolean = false,
    val notice: LineNotice? = null,
    /** A bill of a closed month: the Stock part only informs. */
    val monthClosed: Boolean = false,
)

/** A screen to open from the item sheet. */
sealed interface StockFormEvent {
    data class SetStock(val itemUid: String) : StockFormEvent
    data class AddItem(val name: String, val unit: String?, val categoryId: Long?) : StockFormEvent
}

/** The lines of a form as they are now. */
data class StockFormLines(
    /** Only lines of a purchase that count: none for an income, a transfer or a refund, no line left out of a bill. */
    val lines: Map<String, StockLineInput> = emptyMap(),
    val categories: List<Category> = emptyList(),
    val approvedBill: Boolean = false,
    /** The months of a bill, as stored and as typed; the expense form knows its closed month itself. */
    val months: Set<YearMonth> = emptySet(),
)

/**
 * The stock marks and the item sheet's Stock part of one open form. A choice goes to the line at once through [setLink];
 * the form's own Save stores it. Only "Add to stock" writes by itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LineStockForm(
    private val tools: StockFormTools,
    private val scope: CoroutineScope,
    private val savedStateHandle: SavedStateHandle,
    private val setLink: (key: String, link: StockLink) -> Unit,
) {
    private data class Local(
        val choices: List<StockChoice>? = null,
        val choicesError: String? = null,
        val busy: Boolean = false,
        val notice: LineNotice? = null,
    )

    private val marks = LineStockMarks(tools.stock, scope)
    private val form = MutableStateFlow(StockFormLines())
    private val local = MutableStateFlow(Local())
    private val events = Channel<StockFormEvent>(Channel.BUFFERED)
    val screens: Flow<StockFormEvent> = events.receiveAsFlow()

    private val monthClosed: Flow<Boolean> = form.map { it.months }.distinctUntilChanged().flatMapLatest { months ->
        if (months.isEmpty()) flowOf(false) else combine(months.map(tools.monthLocks::observeClosed)) { closed -> closed.any { it } }
    }

    val ui: Flow<LineStockUi> = combine(form, marks.marks, local, monthClosed) { f, checked, l, closed ->
        LineStockUi(
            marks = checked.mapNotNull { (key, answer) -> answer.mark?.let { key to it } }.toMap(),
            parts = partsOf(f, checked),
            choices = l.choices,
            choicesError = l.choicesError,
            busy = l.busy,
            notice = l.notice,
            monthClosed = closed,
        )
    }.distinctUntilChanged()

    /** Follows the form. With Household stock off there are no marks, no Stock part and no reads. */
    fun follow(lines: Flow<StockFormLines>) {
        scope.launch {
            combine(lines, tools.settings.settings.map { it.householdStock }) { l, on -> if (on) l else StockFormLines() }
                .distinctUntilChanged()
                .collect {
                    marks.show(it.lines, it.approvedBill)
                    form.value = it
                }
        }
    }

    private fun partsOf(f: StockFormLines, checked: Map<String, CheckedMark>): Map<String, LineStock> {
        if (f.lines.isEmpty()) return emptyMap()
        val categories = f.categories.associateBy { it.id }
        return f.lines.mapNotNull { (key, line) ->
            val facts = LineStockFacts(
                offered = !line.systemAdded,
                tracked = isTracked(line, categories),
                checked = key in checked,
                approvedBill = f.approvedBill,
                savedUnlinked = line.savedUnlinked() && checked[key]?.notStock != true,
            )
            lineStock(line.link, checked[key]?.mark, facts)?.let { key to it }
        }.toMap()
    }

    private fun isTracked(line: StockLineInput, categories: Map<Long, Category>) =
        StockMatching.isTracked(line.categoryId, categories) && ItemNameKey.of(line.name).isNotEmpty()

    private fun linked(key: String, link: StockLink, name: String, untracked: Boolean) {
        val line = form.value.lines[key] ?: return
        setLink(key, link)
        showLinked(key, line, link, name, untracked)
    }

    /** A category that is off: the line shows no mark, so the sheet says why. */
    private fun showLinked(key: String, line: StockLineInput, link: StockLink, name: String, untracked: Boolean) {
        if (untracked || !isTracked(line, form.value.categories.associateBy { it.id })) {
            notice(key, NOT_UPDATED_BY_PURCHASES)
        } else {
            marks.expect(key, StockMark(link.itemUid, name, checkQuantity = false))
        }
    }

    private fun notice(key: String, text: String?) = local.update { it.copy(notice = text?.let { t -> LineNotice(key, t) }) }

    fun addToStock(key: String) {
        val line = form.value.lines[key] ?: return
        if (local.value.busy) return
        local.update { it.copy(busy = true, notice = null) }
        scope.launch {
            try {
                when (val result = addLineToStock(tools.stock, line.name) { notice(key, it) }) {
                    is AddToStock.Linked -> {
                        linked(key, result.link, result.name, result.untracked)
                        marks.refresh()
                        if (result.needsCount) result.link.itemUid?.let { events.send(StockFormEvent.SetStock(it)) }
                    }
                    AddToStock.SetUpItem -> {
                        savedStateHandle[ADDING_KEY] = key
                        events.send(StockFormEvent.AddItem(line.name, line.unit?.name, line.categoryId))
                    }
                    null -> Unit
                }
            } finally {
                local.update { it.copy(busy = false) }
            }
        }
    }

    /** Add stock item handed back the item it made; call it once the form has loaded. */
    fun itemAdded(itemUid: String) {
        val key = savedStateHandle.remove<String>(ADDING_KEY) ?: return
        val link = pickedLink(itemUid)
        setLink(key, link)
        marks.refresh()
        scope.launch {
            // The line is linked already, so a failed read only leaves the mark to the next check.
            val item = itemOrNull(tools.stock, itemUid) ?: return@launch
            val line = form.map { it.lines[key] }.first { it?.link == link } ?: return@launch
            showLinked(key, line, link, item.ref.name, untracked = !item.tracked)
        }
    }

    fun loadChoices() {
        local.update { it.copy(choices = null, choicesError = null) }
        scope.launch {
            try {
                val rows = tools.stock.observeStock().first()
                local.update { it.copy(choices = stockChoices(rows)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                local.update { it.copy(choicesError = "Could not load your stock") }
            }
        }
    }

    fun choose(key: String, itemUid: String) {
        notice(key, null)
        val name = local.value.choices?.firstOrNull { it.uid == itemUid }?.name ?: return
        linked(key, pickedLink(itemUid), name, untracked = false)
    }

    fun notStock(key: String) {
        notice(key, null)
        setLink(key, NOT_STOCK_LINK)
    }

    fun sheetClosed() = local.update { it.copy(notice = null) }

    private companion object {
        const val ADDING_KEY = "stock_adding_line"
        const val NOT_UPDATED_BY_PURCHASES = "Purchases don't update this item"
    }
}
