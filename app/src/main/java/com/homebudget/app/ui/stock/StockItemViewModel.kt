package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.ForecastRules
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockItemRef
import com.homebudget.app.domain.inventory.StockItemSettings
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.UnitConversion
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.ui.common.MAX_ITEM_NAME
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import javax.inject.Inject

enum class ItemDialogKind {
    LOW_LEVEL, KEEP_DAYS, UNIT, PACK, CATEGORY, NOTE, USE, WASTED, RETURNED, RENAME, MERGE, MERGE_AMOUNT,
    NOT_STOCK, ARCHIVE,
}

/** The open sheet or dialog and what is typed in it, kept over process death. */
@Serializable
data class ItemDialog(
    val kind: ItemDialogKind,
    /** The sheet's main field; for USE the used quantity. */
    val text: String = "",
    val unit: String? = null,
    /** USE only: "per this many days". */
    val days: String = "1",
    /** USE only. */
    val lasts: String = "",
    /** USE only: the field typed last is kept, the other is worked out. */
    val typedLasts: Boolean = false,
    /** MERGE_AMOUNT only: the item this one is merged into. */
    val targetUid: String? = null,
    val targetName: String = "",
    val privateSpace: Boolean = false,
    val error: String? = null,
)

/** The two values of the daily use sheet, one of them worked out. */
data class UseValues(val use: String, val days: String, val lasts: String)

data class StockItemUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val item: StockItemDetails? = null,
    val categories: List<Category> = emptyList(),
    val today: LocalDate = LocalDate.MIN,
    val dialog: ItemDialog? = null,
    val mergeCandidates: List<StockItemRef> = emptyList(),
    val saving: Boolean = false,
    val closed: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StockItemViewModel @Inject constructor(
    private val stock: StockRepository,
    private val shopping: ShoppingRepository,
    categories: CategoryRepository,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider,
    todayProvider: TodayProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val uid: String = savedStateHandle.get<String>("uid").orEmpty()

    val setStock = SetStockController(savedStateHandle, stock, shopping, messages, spaceProvider, viewModelScope)

    private data class Local(
        val mergeCandidates: List<StockItemRef> = emptyList(),
        val saving: Boolean = false,
        val closed: Boolean = false,
    )

    private val local = MutableStateFlow(Local())
    private val openDialog = MutableStateFlow(
        savedStateHandle.readDraft(DIALOG_KEY, ItemDialog.serializer())?.takeIf { it.privateSpace == inPrivateSpace() },
    )

    /** The open sheet itself: what is typed is shown from here, never from the worked-out [state]. */
    val dialog: StateFlow<ItemDialog?> = openDialog.asStateFlow()
    private val retry = MutableStateFlow(0)

    private data class Loaded(val item: StockItemDetails?, val failed: Boolean)

    private val item = retry.flatMapLatest {
        stock.observeItem(uid).map { Loaded(it, false) }.catch { emit(Loaded(null, true)) }
    }

    val state: StateFlow<StockItemUiState> = combine(
        item,
        categories.observeCategories(),
        todayProvider.today,
        local,
        openDialog,
    ) { loaded, cats, today, l, d ->
        StockItemUiState(
            loading = false,
            error = if (loaded.failed) "Could not load your stock" else null,
            item = loaded.item,
            categories = cats,
            today = today,
            dialog = d,
            mergeCandidates = l.mergeCandidates,
            saving = l.saving,
            // Gone, or in the other space. An item that couldn't be read is not gone.
            closed = l.closed || (loaded.item == null && !loaded.failed),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StockItemUiState())

    init {
        viewModelScope.launch {
            spaceProvider.current.collect {
                if (openDialog.value?.privateSpace?.let { it != inPrivateSpace() } == true) dismiss()
            }
        }
        if (openDialog.value?.kind == ItemDialogKind.MERGE) loadCandidates()
        // "Add to stock" on an expense or bill line, for an item without a count: Set stock opens here, once.
        if (savedStateHandle.get<Boolean>("setStock") == true && savedStateHandle.get<Boolean>(SET_OPENED_KEY) != true) {
            savedStateHandle[SET_OPENED_KEY] = true
            setStock.open(uid)
        }
        // "Edit daily use" on the Stock list opens the sheet here, once.
        if (savedStateHandle.get<Boolean>("editUse") == true && savedStateHandle.get<Boolean>(USE_OPENED_KEY) != true) {
            savedStateHandle[USE_OPENED_KEY] = true
            viewModelScope.launch {
                attempt(messages::show) { openUse(stock.observeItem(uid).first()) }
            }
        }
    }

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private fun setDialog(dialog: ItemDialog?) {
        savedStateHandle.writeDraft(DIALOG_KEY, ItemDialog.serializer(), dialog)
        openDialog.value = dialog
    }

    private fun editDialog(transform: (ItemDialog) -> ItemDialog) {
        openDialog.value?.let { setDialog(transform(it).copy(error = null)) }
    }

    private fun fail(message: String) {
        when (openDialog.value?.kind) {
            // These only offer choices and have no place for an error: close, so the message is seen.
            null, ItemDialogKind.UNIT, ItemDialogKind.CATEGORY, ItemDialogKind.NOT_STOCK, ItemDialogKind.ARCHIVE -> {
                setDialog(null)
                messages.show(message)
            }
            else -> editError(message)
        }
    }

    private fun editError(message: String) {
        openDialog.value?.let { setDialog(it.copy(error = message)) }
    }

    /** Opens a sheet or dialog with the item's present value in it. */
    fun open(kind: ItemDialogKind) {
        val item = state.value.item ?: return
        val s = item.settings
        when (kind) {
            ItemDialogKind.USE -> openUse(item)
            else -> setDialog(
                ItemDialog(
                    kind = kind,
                    text = when (kind) {
                        ItemDialogKind.LOW_LEVEL ->
                            if (s.lowStockMilli > 0) LineQuantity.formatQuantity(s.lowStockMilli) else ""
                        ItemDialogKind.KEEP_DAYS -> s.keepDays?.toString().orEmpty()
                        ItemDialogKind.PACK -> s.pack?.let { LineQuantity.formatQuantity(it.milli) }.orEmpty()
                        ItemDialogKind.NOTE -> s.note
                        ItemDialogKind.RENAME -> item.ref.name
                        else -> ""
                    },
                    unit = if (kind == ItemDialogKind.PACK) s.pack?.unit?.name else null,
                    privateSpace = inPrivateSpace(),
                ),
            )
        }
        if (kind == ItemDialogKind.MERGE) loadCandidates()
    }

    private fun openUse(item: StockItemDetails?) {
        if (item == null) return
        val use = item.use
        setDialog(
            ItemDialog(
                kind = ItemDialogKind.USE,
                text = use?.let { LineQuantity.formatQuantity(it.quantity.milli) }.orEmpty(),
                unit = (use?.quantity?.unit ?: item.ref.unit).name,
                days = use?.days?.toString() ?: "1",
                privateSpace = inPrivateSpace(),
            ),
        )
    }

    private fun loadCandidates() {
        viewModelScope.launch {
            attempt(messages::show) {
                val found = stock.mergeCandidates(uid)
                local.update { it.copy(mergeCandidates = found) }
            }
        }
    }

    fun dismiss() = setDialog(null)

    fun setText(value: String) = editDialog {
        val max = if (it.kind == ItemDialogKind.NOTE) InventoryRules.MAX_NOTE else MAX_ITEM_NAME
        it.withShownUse().copy(text = value.take(max))
    }

    fun setDialogUnit(unit: StockUnit) = editDialog { it.copy(unit = unit.name) }
    fun setDays(value: String) = editDialog { it.withShownUse().copy(days = value.take(4)) }
    fun setLasts(value: String) = editDialog { it.copy(lasts = value.take(4), typedLasts = true) }

    /** Typing the use or its days after "Lasts for": the field that isn't typed keeps the value that was shown. */
    private fun ItemDialog.withShownUse(): ItemDialog {
        if (!typedLasts) return this
        val shown = state.value.item?.let { useValues(it, this) } ?: return copy(typedLasts = false)
        // No days were worked out: the ones from before stay, so the field is never left empty.
        return copy(text = shown.use, days = shown.days.ifEmpty { days }, typedLasts = false)
    }

    /** The stock the use sheet works with: today's estimate, else the recorded figure. */
    private fun stockNow(item: StockItemDetails): Quantity? =
        (item.forecast.estimateMilli ?: item.recorded.milli)?.let { Quantity(it, item.ref.unit) }

    fun useValues(item: StockItemDetails, d: ItemDialog): UseValues {
        val stockNow = stockNow(item)
        val unit = LineQuantity.unitOf(d.unit) ?: item.ref.unit
        return if (d.typedLasts) {
            val lasts = d.lasts.toIntOrNull()
            // A stock of 0 would work out as a use of 0, which means "Not used regularly".
            val rate = if (stockNow != null && stockNow.milli > 0L && lasts != null) {
                ForecastRules.useFor(stockNow, lasts, state.value.today)
            } else {
                null
            }
            // Shown in the unit chosen beside the field; the save keeps the item's own unit.
            val use = rate?.let { UnitConversion.convert(it.quantity.milli, it.quantity.unit, null, unit) }
            UseValues(use?.let { LineQuantity.formatQuantity(it) }.orEmpty(), rate?.days?.toString().orEmpty(), d.lasts)
        } else {
            val milli = InventoryRules.parseQuantity(d.text, unit)
            val days = d.days.toIntOrNull()
            val lasts = if (stockNow != null && milli != null && days != null) {
                ForecastRules.lastsDays(stockNow, Quantity(milli, unit), days)
            } else {
                null
            }
            UseValues(d.text, d.days, lasts?.toString().orEmpty())
        }
    }

    /** Saves the open sheet. */
    fun save() {
        val item = state.value.item ?: return
        val d = openDialog.value ?: return
        val s = item.settings
        val unit = item.ref.unit
        when (d.kind) {
            ItemDialogKind.LOW_LEVEL -> {
                val milli = if (d.text.isBlank()) 0L else {
                    val typed = typedQuantity(d.text, unit, allowZero = true)
                    typed.milli ?: return fail(typed.error.orEmpty())
                }
                saveSettings(s.copy(lowStockMilli = milli))
            }
            ItemDialogKind.KEEP_DAYS -> {
                val days = if (d.text.isBlank()) null else {
                    d.text.trim().toIntOrNull()?.takeIf { it in 1..ForecastRules.MAX_DAYS }
                        ?: return fail("Enter 1 to ${ForecastRules.MAX_DAYS} days")
                }
                saveSettings(s.copy(keepDays = days))
            }
            ItemDialogKind.PACK -> {
                if (d.text.isBlank()) return saveSettings(s.copy(pack = null))
                val packUnit = LineQuantity.unitOf(d.unit) ?: return fail("Pick a unit")
                val typed = typedQuantity(d.text, packUnit, allowZero = false)
                saveSettings(s.copy(pack = PackSize(typed.milli ?: return fail(typed.error.orEmpty()), packUnit)))
            }
            ItemDialogKind.NOTE -> saveSettings(s.copy(note = d.text.trim()))
            ItemDialogKind.USE -> saveUse(item, d)
            ItemDialogKind.WASTED, ItemDialogKind.RETURNED -> saveRemoval(item, d)
            ItemDialogKind.RENAME -> {
                if (d.text.isBlank()) return fail("Enter a name")
                write { stock.rename(uid, d.text.trim()) }
            }
            ItemDialogKind.MERGE_AMOUNT -> {
                val target = d.targetUid ?: return
                val targetUnit = LineQuantity.unitOf(d.unit) ?: unit
                val typed = typedQuantity(d.text, targetUnit, allowZero = true)
                merge(target, Quantity(typed.milli ?: return fail(typed.error.orEmpty()), targetUnit))
            }
            else -> Unit
        }
    }

    private fun saveUse(item: StockItemDetails, d: ItemDialog) {
        val unit = LineQuantity.unitOf(d.unit) ?: item.ref.unit
        val quantity: Quantity
        val days: Int
        if (d.typedLasts) {
            days = d.lasts.toIntOrNull()?.takeIf { it in 1..ForecastRules.MAX_DAYS }
                ?: return fail("Enter 1 to ${ForecastRules.MAX_DAYS} days")
            quantity = stockNow(item) ?: return fail("Set stock to start")
            if (quantity.milli <= 0L) return fail("There is no stock left. Enter the daily use instead")
        } else {
            val typed = typedQuantity(d.text, unit, allowZero = true)
            quantity = Quantity(typed.milli ?: return fail(typed.error.orEmpty()), unit)
            days = d.days.toIntOrNull()?.takeIf { it in 1..ForecastRules.MAX_DAYS }
                ?: return fail("Enter 1 to ${ForecastRules.MAX_DAYS} days")
        }
        write { stock.setUse(uid, quantity, days) }
    }

    private fun saveRemoval(item: StockItemDetails, d: ItemDialog) {
        val unit = LineQuantity.unitOf(d.unit) ?: item.ref.unit
        val typed = typedQuantity(d.text, unit, allowZero = false)
        val milli = typed.milli ?: return fail(typed.error.orEmpty())
        val recorded = item.recorded.milli ?: return fail("Set stock to start")
        val inItemUnit = UnitConversion.convert(milli, unit, null, item.ref.unit)
        if (inItemUnit == null || inItemUnit > recorded) return fail("At most ${amountText(recorded, item.ref.unit)}")
        write {
            if (d.kind == ItemDialogKind.WASTED) {
                stock.recordWasted(uid, Quantity(milli, unit))
            } else {
                stock.recordReturned(uid, Quantity(milli, unit))
            }
        }
    }

    private fun saveSettings(settings: StockItemSettings) = write { stock.saveSettings(uid, settings) }

    fun setUnit(unit: StockUnit) {
        val settings = state.value.item?.settings ?: return
        saveSettings(settings.copy(unit = unit))
    }

    fun setCategory(id: Long?) {
        val settings = state.value.item?.settings ?: return
        saveSettings(settings.copy(categoryId = id))
    }

    /** One write at a time; the sheet closes when it went through. */
    private fun write(closeScreen: Boolean = false, block: suspend () -> Unit) {
        if (local.value.saving) return
        local.update { it.copy(saving = true) }
        viewModelScope.launch {
            val ok = attempt(::fail, block)
            local.update { it.copy(saving = false) }
            if (ok) {
                setDialog(null)
                if (closeScreen) local.update { it.copy(closed = true) }
            }
        }
    }

    fun tryAgain() = retry.update { it + 1 }

    fun verify() = write { stock.verify(uid) }

    /** Merges at once, or first asks how much there is now when both items were counted. */
    fun chooseMergeTarget(target: StockItemRef) {
        if (local.value.saving) return
        local.update { it.copy(saving = true) }
        viewModelScope.launch {
            var ask: Boolean? = null
            attempt(::fail) { ask = stock.bothCounted(uid, target.uid) }
            local.update { it.copy(saving = false) }
            // Cancelled while it was checked: nothing is merged.
            if (openDialog.value?.kind != ItemDialogKind.MERGE) return@launch
            when (ask) {
                true -> setDialog(
                    ItemDialog(
                        kind = ItemDialogKind.MERGE_AMOUNT,
                        unit = target.unit.name,
                        targetUid = target.uid,
                        targetName = target.name,
                        privateSpace = inPrivateSpace(),
                    ),
                )
                false -> merge(target.uid, null)
                null -> Unit
            }
        }
    }

    /** Merges without an amount: the later of the two counts is used. */
    fun skipMergeAmount() {
        val d = openDialog.value?.takeIf { it.kind == ItemDialogKind.MERGE_AMOUNT } ?: return
        merge(d.targetUid ?: return, null)
    }

    private fun merge(targetUid: String, countNow: Quantity?) =
        write(closeScreen = true) { stock.mergeInto(uid, targetUid, countNow) }

    fun notAStockItem() = write(closeScreen = true) { stock.notAStockItem(uid) }

    fun archive() = write(closeScreen = true) {
        stock.archive(uid)
        messages.show(UserMessage("Item archived", "Undo") { stock.unarchive(uid) })
    }

    fun addToList() = write {
        shopping.addStockItem(uid)
        messages.show("On the shopping list")
    }

    fun markOutOfStock() {
        viewModelScope.launch { markOutOfStockWithUndo(stock, messages, uid) }
    }

    private companion object {
        const val DIALOG_KEY = "stock_item_dialog"
        const val USE_OPENED_KEY = "stock_item_use_opened"
        const val SET_OPENED_KEY = "set_stock_opened"
    }
}
