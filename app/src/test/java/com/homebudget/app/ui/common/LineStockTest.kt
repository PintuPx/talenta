package com.homebudget.app.ui.common

import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.ui.household.FakeStockRepository
import com.homebudget.app.ui.household.stockItem
import com.homebudget.app.ui.household.stockRow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** What the item sheet says about a line's stock, and Add to stock (B16 Acceptance 52 to 64). Made-up data only. */
class LineStockTest {
    private val none = StockLink(itemUid = null, picked = false)
    private val facts = LineStockFacts(offered = true, tracked = true, checked = true)
    private val rice = StockMark("rice", "Fake rice", checkQuantity = false)
    private val stock = FakeStockRepository()
    private val errors = mutableListOf<String>()

    @Test
    fun aMarkSaysWhatSavingDoes() {
        assertEquals(LineStock.Linked("Fake rice", false), lineStock(none, rice, facts))
        assertEquals(LineStock.Linked("Fake rice", true), lineStock(none, rice.copy(checkQuantity = true), facts))
        assertEquals(LineStock.NewItem(true), lineStock(none, StockMark(null, null, true), facts))
    }

    @Test
    fun aPickedNoIsNotAStockItemAlsoInACategoryThatIsOff() {
        assertEquals(LineStock.NotStock, lineStock(NOT_STOCK_LINK, null, facts))
        assertEquals(LineStock.NotStock, lineStock(NOT_STOCK_LINK, null, facts.copy(tracked = false, checked = false)))
        assertEquals(LineStock.NotStock, lineStock(NOT_STOCK_LINK, null, facts.copy(approvedBill = true)))
    }

    @Test
    fun aNameMarkedNotAStockItemSaysSoOnANewLine() {
        assertEquals(LineStock.NotStock, lineStock(none, null, facts))
    }

    @Test
    fun notInStockIsForAnApprovedBillOnly() {
        assertEquals(LineStock.NotInStock, lineStock(none, null, facts.copy(approvedBill = true)))
        assertEquals(LineStock.NotInStock, lineStock(none, null, facts.copy(approvedBill = true, savedUnlinked = true)))
        assertNull(lineStock(none, null, facts.copy(savedUnlinked = true)))
    }

    @Test
    fun nothingIsSaidWhereStockDoesNotApplyOrIsNotKnownYet() {
        assertNull(lineStock(NOT_STOCK_LINK, null, facts.copy(offered = false)))
        assertNull(lineStock(none, rice, facts.copy(offered = false)))
        assertNull(lineStock(none, null, facts.copy(tracked = false)))
        assertNull(lineStock(none, null, facts.copy(tracked = false, approvedBill = true)))
        assertNull(lineStock(none, null, facts.copy(checked = false)))
    }

    @Test
    fun aCountedItemIsLinkedAtOnceAndKeepsItsCount() = runTest {
        stock.takenBack = "rice"
        stock.put(stockItem("rice", lastCountedAt = LocalDateTime.of(2026, 12, 1, 9, 0)))
        assertEquals(
            AddToStock.Linked(StockLink("rice", picked = true), "Fake rice", needsCount = false, untracked = false),
            addLineToStock(stock, " Fake rice ", errors::add),
        )
        assertEquals(listOf("takeBackNotStock Fake rice"), stock.calls)
        assertTrue(stock.counts.isEmpty())
    }

    @Test
    fun anItemNeverCountedAsksForACount() = runTest {
        stock.takenBack = "rice"
        stock.put(stockItem("rice", recordedMilli = null))
        assertEquals(true, (addLineToStock(stock, "Fake rice", errors::add) as AddToStock.Linked).needsCount)
        assertTrue(stock.counts.isEmpty())
    }

    @Test
    fun aCategoryThatIsOffIsReportedAndNotSwitchedOn() = runTest {
        stock.takenBack = "rice"
        stock.put(stockItem("rice").copy(tracked = false))
        assertEquals(true, (addLineToStock(stock, "Fake rice", errors::add) as AddToStock.Linked).untracked)
        assertEquals(listOf("takeBackNotStock Fake rice"), stock.calls)
    }

    @Test
    fun aNameWithoutAnItemOpensTheSetupAndMakesNothing() = runTest {
        assertEquals(AddToStock.SetUpItem, addLineToStock(stock, "Fake new thing", errors::add))
        assertTrue(stock.added.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun aRefusalShowsItsTextAndLinksNothing() = runTest {
        stock.takenBack = "rice"
        stock.refusal = "Made-up refusal"
        assertNull(addLineToStock(stock, "Fake rice", errors::add))
        assertEquals(listOf("Made-up refusal"), errors)
    }

    @Test
    fun aFailedReadAfterwardsStillLinksTheItem() = runTest {
        stock.takenBack = "rice"
        stock.failReads = true
        assertEquals(
            AddToStock.Linked(pickedLink("rice"), "Fake rice", needsCount = false, untracked = false),
            addLineToStock(stock, "Fake rice", errors::add),
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun theListIsByNameWithTheAmountOfTheStockList() {
        val rows = listOf(
            stockRow("d", name = "fake tea", milli = null, status = StockStatus.NOT_COUNTED),
            stockRow("c", name = "Fake sugar", milli = 0, status = StockStatus.OUT),
            stockRow("b", name = "Fake rice", milli = 3_000, estimated = true),
            stockRow("a", name = "Fake oil"),
        )
        assertEquals(
            listOf("a" to "5 kg", "b" to "About 3 kg", "c" to "0", "d" to "Unknown"),
            stockChoices(rows).map { it.uid to it.quantity },
        )
    }
}
