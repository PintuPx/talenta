package com.homebudget.app.ui.common

import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.inventory.StockLineInput
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.ui.household.FakeStockRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The marks of a form's lines (B16 Acceptance 39 to 44, 63). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
class LineStockMarksTest {
    private val none = StockLink(null, false)
    private val stock = FakeStockRepository().apply {
        onPreview = { lines -> lines.map { if (it.name.isEmpty()) null else StockMark(it.name, it.name, false) } }
    }

    private fun line(name: String, saved: SavedLine? = null, link: StockLink = none) =
        stockLineInput(name, 7, 5_000, "KG", null, null, link, systemAdded = false, saved = saved)

    private fun LineStockMarks.names() = marks.value.mapValues { it.value.mark?.itemName }

    @Test
    fun fastTypingInFiftyLinesAsksOnce() = runTest {
        val marks = LineStockMarks(stock, backgroundScope)
        repeat(20) { n ->
            marks.show((1..50).associate { "l$it" to line("Fake $it $n") })
            advanceTimeBy(100)
            runCurrent()
        }
        assertTrue(stock.previews.isEmpty())
        advanceTimeBy(LineStockMarks.PAUSE_MILLIS)
        runCurrent()
        assertEquals(1, stock.previews.size)
        assertEquals("Fake 50 19", marks.names()["l50"])
    }

    @Test
    fun theSameLinesAreNotAskedAgainUnlessRefreshed() = runTest {
        val marks = LineStockMarks(stock, backgroundScope)
        repeat(2) {
            marks.show(mapOf("a" to line("Fake rice")))
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertEquals(1, stock.previews.size)
        marks.refresh()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, stock.previews.size)
    }

    @Test
    fun aLineKeepsItsMarkUntilTheNewAnswer() = runTest {
        val marks = LineStockMarks(stock, backgroundScope)
        marks.show(mapOf("a" to line("Fake rice")))
        advanceTimeBy(1_000)
        runCurrent()
        marks.show(mapOf("a" to line("Fake oil"), "b" to line("")))
        assertEquals(mapOf("a" to "Fake rice"), marks.names())
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(mapOf("a" to "Fake oil", "b" to null), marks.names())
        // Checked, and without a mark: not the same as not checked yet.
        assertEquals(CheckedMark(null), marks.marks.value["b"])
    }

    @Test
    fun anOldAnswerNeverReplacesANewerOne() = runTest {
        val gate = CompletableDeferred<Unit>()
        stock.previewGate = gate
        val marks = LineStockMarks(stock, backgroundScope)
        marks.show(mapOf("a" to line("Fake rice")))
        advanceTimeBy(1_000)
        runCurrent()
        stock.previewGate = null
        marks.show(mapOf("a" to line("Fake oil")))
        advanceTimeBy(1_000)
        gate.complete(Unit)
        runCurrent()
        assertEquals(mapOf("a" to "Fake oil"), marks.names())
    }

    @Test
    fun aChosenItemShowsAtOnceAndTheCheckConfirmsIt() = runTest {
        val marks = LineStockMarks(stock, backgroundScope)
        marks.show(mapOf("a" to line("Fake rice")))
        marks.expect("a", StockMark("oil", "Fake oil", false))
        marks.expect("gone", StockMark("oil", "Fake oil", false))
        assertEquals(mapOf("a" to "Fake oil"), marks.names())
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(mapOf("a" to "Fake rice"), marks.names())
    }

    @Test
    fun removedLinesLoseTheirMarkAtOnce() = runTest {
        val marks = LineStockMarks(stock, backgroundScope)
        marks.show(mapOf("a" to line("Fake rice"), "b" to line("Fake oil")))
        advanceTimeBy(1_000)
        runCurrent()
        marks.show(mapOf("b" to line("Fake oil")))
        assertEquals(setOf("b"), marks.marks.value.keys)
        marks.show(emptyMap())
        assertTrue(marks.marks.value.isEmpty())
    }

    @Test
    fun aFailedPreviewShowsNothingAndTheNextOneWorks() = runTest {
        val answer = stock.onPreview
        val marks = LineStockMarks(stock, backgroundScope)
        stock.onPreview = { error("made-up read failure") }
        marks.show(mapOf("a" to line("Fake rice")))
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(marks.marks.value.isEmpty())
        stock.onPreview = answer
        marks.show(mapOf("a" to line("Fake oil")))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(mapOf("a" to "Fake oil"), marks.names())
    }

    @Test
    fun anApprovedBillIsPreviewedAsOne() = runTest {
        listOf(true, false).forEach { approved ->
            LineStockMarks(stock, backgroundScope).show(mapOf("a" to line("Fake rice")), approvedBill = approved)
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(approved, stock.previews.last().second)
        }
    }

    @Test
    fun aLineIsHandedOverWithItsUnitsAndPack() {
        val made = stockLineInput(" Fake rice ", 7, 2_000, "PACK", 500, "G", none, systemAdded = true, saved = null)
        assertEquals(
            StockLineInput("Fake rice", 7, 2_000, StockUnit.PACK, PackSize(500, StockUnit.G), none, systemAdded = true),
            made,
        )
        assertNull(stockLineInput("Fake rice", 7, null, null, 500, null, none, false, null).pack)
    }

    @Test
    fun onlyAnUnchangedLineStoredWithoutALinkStaysUnlinked() {
        val stored = SavedLine("Fake rice", 7, none)
        assertTrue(line("Fake rice ", stored).savedUnlinked())
        assertFalse(line("Fake rice").savedUnlinked())
        assertFalse(line("Fake oil", stored).savedUnlinked())
        assertFalse(line("Fake rice", stored.copy(categoryId = 8)).savedUnlinked())
        assertFalse(line("Fake rice", stored, link = pickedLink("rice")).savedUnlinked())
        assertFalse(line("Fake rice", stored.copy(link = NOT_STOCK_LINK)).savedUnlinked())
    }

    @Test
    fun onlyStoredLinesWithoutAMarkAreAskedForTheirName() = runTest {
        stock.onPreview = { lines -> lines.map { null } }
        stock.marked = setOf("Fake rice", "Fake tea")
        val marks = LineStockMarks(stock, backgroundScope)
        marks.show(
            mapOf(
                "marked" to line("Fake rice", SavedLine("Fake rice", 7, none)),
                "old" to line("Fake oil", SavedLine("Fake oil", 7, none)),
                "new" to line("Fake tea"),
            ),
        )
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(listOf("Fake rice", "Fake oil")), stock.markedAsked)
        assertEquals(setOf("marked"), marks.marks.value.filterValues { it.notStock }.keys)
    }
}
