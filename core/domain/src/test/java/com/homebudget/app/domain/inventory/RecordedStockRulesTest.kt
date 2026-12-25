package com.homebudget.app.domain.inventory

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordedStockRulesTest {
    private fun at(day: Int, hour: Int = 9, minute: Int = 0, second: Int = 0): LocalDateTime =
        LocalDateTime.of(2026, 12, day, hour, minute, second)

    private val now = at(22, 12)

    private fun count(milli: Long, at: LocalDateTime, sequence: Long = 1, unit: StockUnit = StockUnit.KG) =
        StockEvent(StockEventKind.COUNT, Quantity(milli, unit), at, sequence)

    private fun wasted(milli: Long, at: LocalDateTime, sequence: Long = 2) =
        StockEvent(StockEventKind.WASTED, Quantity(milli, StockUnit.KG), at, sequence)

    private fun returned(milli: Long, at: LocalDateTime, sequence: Long = 3) =
        StockEvent(StockEventKind.RETURNED, Quantity(milli, StockUnit.KG), at, sequence)

    private fun buy(milli: Long?, at: LocalDateTime, unit: StockUnit? = StockUnit.KG) =
        StockPurchase(milli, unit, null, at)

    private fun recorded(
        events: List<StockEvent> = emptyList(),
        purchases: List<StockPurchase> = emptyList(),
        unit: StockUnit = StockUnit.KG,
    ) = RecordedStockRules.recorded(StockHistory(unit, events, purchases, emptyList()), now)

    @Test fun nothingRecordedIsUnknownNotZero() {
        val stock = recorded()
        assertNull(stock.milli)
        assertFalse(stock.counted)
        assertFalse(stock.checkQuantity)
    }

    @Test fun countPlusLaterPurchasesLessWastedAndReturned() {
        val stock = recorded(
            events = listOf(count(10_000, at(1)), wasted(1000, at(3)), returned(500, at(4))),
            purchases = listOf(buy(2000, at(2))),
        )
        assertEquals(10_500L, stock.milli)
        assertTrue(stock.counted)
        assertEquals(1, stock.sinceCount.size)
    }

    @Test fun latestCountWinsByTimeThenSequence() {
        assertEquals(3000L, recorded(listOf(count(3000, at(5)), count(9000, at(1), 7))).milli)
        assertEquals(4000L, recorded(listOf(count(4000, at(5), 2), count(9000, at(5), 1))).milli)
    }

    @Test fun purchaseInTheCountMinuteIsAlreadyCounted() {
        val stock = recorded(
            events = listOf(count(1000, at(5, 9, 0, 10))),
            purchases = listOf(buy(2000, at(5, 9, 0, 50)), buy(3000, at(4))),
        )
        assertEquals(1000L, stock.milli)
        assertTrue(stock.sinceCount.isEmpty())
    }

    @Test fun purchaseOneMinuteAfterTheCountAdds() {
        assertEquals(3000L, recorded(listOf(count(1000, at(5))), listOf(buy(2000, at(5, 9, 1)))).milli)
    }

    @Test fun futurePurchaseIsComingAndAddsNothing() {
        val later = buy(5000, at(28))
        val stock = recorded(listOf(count(1000, at(22))), listOf(later))
        assertEquals(1000L, stock.milli)
        assertEquals(listOf(later), stock.coming)
        assertTrue(stock.sinceCount.isEmpty())
    }

    @Test fun purchaseInTheCurrentMinuteCounts() {
        val stock = recorded(listOf(count(1000, at(1))), listOf(buy(1000, at(22, 12, 0, 40))))
        assertEquals(2000L, stock.milli)
        assertTrue(stock.coming.isEmpty())
    }

    @Test fun wastedMoreThanStockStopsAtZeroThenLaterPurchaseAddsInFull() {
        val stock = recorded(
            events = listOf(count(1000, at(1)), wasted(5000, at(2))),
            purchases = listOf(buy(2000, at(3))),
        )
        assertEquals(2000L, stock.milli)
    }

    @Test fun wastedInTheCountMinuteAppliesOnlyWhenEnteredAfterIt() {
        assertEquals(700L, recorded(listOf(count(1000, at(5), 5), wasted(300, at(5), 6))).milli)
        assertEquals(1000L, recorded(listOf(count(1000, at(5), 5), wasted(300, at(5), 4))).milli)
    }

    @Test fun withoutACountItStartsAtTheFirstUsablePurchase() {
        val stock = recorded(
            events = listOf(wasted(500, at(1)), wasted(200, at(4))),
            purchases = listOf(buy(2000, at(3)), buy(1000, at(5))),
        )
        assertEquals(2800L, stock.milli)
        assertFalse(stock.counted)
        assertEquals(2, stock.sinceCount.size)
    }

    @Test fun unusablePurchaseAfterTheCountSetsCheckQuantity() {
        for (bad in listOf(buy(null, at(2)), buy(1000, at(2), StockUnit.L), buy(1000, at(2), null))) {
            val stock = recorded(listOf(count(1000, at(1))), listOf(bad))
            assertEquals(1000L, stock.milli)
            assertTrue(stock.checkQuantity)
            assertEquals(listOf(bad), stock.sinceCount)
        }
    }

    @Test fun lineWithoutUnitDoesNotAddToAPiecesItem() {
        val stock = recorded(purchases = listOf(buy(2000, at(2), null)), unit = StockUnit.PCS)
        assertNull(stock.milli)
        assertTrue(stock.checkQuantity)
    }

    @Test fun setStockClearsCheckQuantityForEarlierPurchases() {
        val stock = recorded(listOf(count(1000, at(3))), listOf(buy(null, at(2))))
        assertFalse(stock.checkQuantity)
    }

    @Test fun countInAnotherKindOfUnitIsUnknown() {
        val stock = recorded(listOf(count(3000, at(1), unit = StockUnit.PCS)), listOf(buy(1000, at(2))))
        assertNull(stock.milli)
        assertTrue(stock.counted)
        assertTrue(stock.checkQuantity)
    }

    @Test fun totalIsCappedAtTheQuantityLimit() {
        val stock = recorded(
            listOf(count(1_000_000_000, at(1))),
            listOf(buy(1_000_000_000, at(2))),
        )
        assertEquals(1_000_000_000L, stock.milli)
    }
}
