package com.homebudget.app.ui.common

import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.inventory.StockLineInput
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.model.StockLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One line for the preview, made the same way for an expense and a bill line. */
fun stockLineInput(
    name: String,
    categoryId: Long?,
    quantityMilli: Long?,
    unit: String?,
    packMilli: Long?,
    packUnit: String?,
    link: StockLink,
    systemAdded: Boolean,
    saved: SavedLine?,
): StockLineInput {
    val pack = LineQuantity.unitOf(packUnit)?.let { u -> packMilli?.let { PackSize(it, u) } }
    return StockLineInput(name.trim(), categoryId, quantityMilli, LineQuantity.unitOf(unit), pack, link, systemAdded, saved)
}

/** Stored without a link or a mark, name and category unchanged: the save leaves the line alone. */
fun StockLineInput.savedUnlinked(): Boolean {
    val stored = saved ?: return false
    return !link.picked && stored.link == StockLink(null, false) &&
        stored.name.trim() == name.trim() && stored.categoryId == categoryId
}

/**
 * The answer for one line. [mark] null: checked, and the line has no mark. [notStock]: a stored line without a link
 * whose name is marked "Not a stock item".
 */
data class CheckedMark(val mark: StockMark?, val notStock: Boolean = false)

/**
 * The stock marks of a form's lines by line key: one preview for all lines after typing pauses, never one per key.
 * Until the new answer is there a line keeps the mark it had. A failed preview shows no marks; it never stops the form.
 */
class LineStockMarks(private val stock: StockRepository, scope: CoroutineScope) {
    /** [turn] makes a repeated check of the same lines a new request. */
    private data class Request(
        val lines: Map<String, StockLineInput> = emptyMap(),
        val approvedBill: Boolean = false,
        val turn: Int = 0,
    )

    private val request = MutableStateFlow(Request())
    private val answers = MutableStateFlow<Map<String, CheckedMark>>(emptyMap())
    val marks: StateFlow<Map<String, CheckedMark>> = answers.asStateFlow()

    init {
        scope.launch {
            request.collectLatest { asked ->
                if (asked.lines.isEmpty()) return@collectLatest
                delay(PAUSE_MILLIS)
                answers.value = check(asked)
            }
        }
    }

    /**
     * The lines as they are now, in order. Leave out lines that don't count, such as those left out of a bill; give none
     * for an income, a transfer or a refund, or with Household stock off. The same lines again cost nothing.
     */
    fun show(lines: Map<String, StockLineInput>, approvedBill: Boolean = false) {
        request.update { it.copy(lines = lines, approvedBill = approvedBill) }
        answers.update { old -> if (old.keys.all { it in lines }) old else old.filterKeys { it in lines } }
    }

    /** What the next check will say about a line whose item was just chosen, so the sheet shows it at once. */
    fun expect(key: String, mark: StockMark) = answers.update { if (key in request.value.lines) it + (key to CheckedMark(mark)) else it }

    /** Checks the same lines again, after an item was added to stock or changed. */
    fun refresh() = request.update { it.copy(turn = it.turn + 1) }

    private suspend fun check(asked: Request): Map<String, CheckedMark> = try {
        val found = stock.preview(asked.lines.values.toList(), asked.approvedBill)
        // The preview gives no mark both for a marked name and for a line stored before stock was used.
        val unclear = asked.lines.values.zip(found)
            .filter { (line, mark) -> mark == null && !line.systemAdded && line.savedUnlinked() }.map { (line, _) -> line.name }
        val marked = if (unclear.isEmpty()) emptySet() else stock.markedNotStock(unclear.distinct())
        asked.lines.entries.zip(found) { (key, line), mark ->
            key to CheckedMark(mark, notStock = mark == null && line.savedUnlinked() && line.name in marked)
        }.toMap()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyMap()
    }

    companion object {
        const val PAUSE_MILLIS = 300L
    }
}
