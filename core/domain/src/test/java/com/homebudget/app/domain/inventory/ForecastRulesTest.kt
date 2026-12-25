package com.homebudget.app.domain.inventory

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastRulesTest {
    private fun dec(day: Int): LocalDate = LocalDate.of(2026, 12, day)

    private fun noon(date: LocalDate): LocalDateTime = date.atTime(12, 0)

    private fun count(milli: Long, date: LocalDate, unit: StockUnit = StockUnit.KG) =
        StockEvent(StockEventKind.COUNT, Quantity(milli, unit), date.atTime(9, 0), 1)

    private fun use(milli: Long, days: Int, from: LocalDate, unit: StockUnit = StockUnit.KG) =
        UseRate(from, Quantity(milli, unit), days)

    private fun history(
        stock: Long?,
        uses: List<UseRate>,
        unit: StockUnit = StockUnit.KG,
        on: LocalDate = dec(1),
        purchases: List<StockPurchase> = emptyList(),
    ) = StockHistory(unit, listOfNotNull(stock?.let { count(it, on, unit) }), purchases, uses)

    private val rice = history(10_000, listOf(use(500, 1, dec(1))))

    private fun forecast(h: StockHistory, today: LocalDate, low: Long = 0) =
        ForecastRules.forecast(h, noon(today), low)

    private fun suggestion(h: StockHistory, today: LocalDate, low: Long, keep: Int?) =
        ForecastRules.suggestion(h, noon(today), low, keep)

    private fun kg(milli: Long) = Suggestion.Amount(Quantity(milli, StockUnit.KG))

    // 17.7 table

    @Test fun riceCountedOnTheFirst() {
        assertEquals(Forecast(10_000, 20, dec(21), dec(17)), forecast(rice, dec(1), 2000))
        assertEquals(kg(13_000), suggestion(rice, dec(1), 2000, 30))
    }

    @Test fun riceOpenedOnTheEleventh() {
        assertEquals(Forecast(5000, 10, dec(21), dec(17)), forecast(rice, dec(11), 2000))
        assertEquals(kg(13_000), suggestion(rice, dec(11), 2000, 30))
    }

    @Test fun lastsChangedToFiveDaysKeepsTheEstimate() {
        val typed = ForecastRules.useFor(Quantity(5000, StockUnit.KG), 5, dec(11))!!
        val changed = rice.copy(uses = rice.uses + typed)
        assertEquals(Forecast(5000, 5, dec(16), dec(14)), forecast(changed, dec(11), 2000))
        assertEquals(4000L, forecast(changed, dec(12), 2000).estimateMilli)
    }

    @Test fun milkWithoutACountStartsAtTheFirstPurchase() {
        val jan2 = LocalDate.of(2027, 1, 2)
        val milk = history(
            null, listOf(use(1000, 1, jan2, StockUnit.PACK)), StockUnit.PACK,
            purchases = listOf(StockPurchase(3000, StockUnit.PACK, null, jan2.atTime(9, 0))),
        )
        assertEquals(Forecast(3000, 3, jan2.plusDays(3), jan2.plusDays(3)), forecast(milk, jan2))
    }

    @Test fun oilLastsEightDays() {
        val oil = history(4000, listOf(use(1500, 3, dec(1), StockUnit.L)), StockUnit.L)
        assertEquals(8, forecast(oil, dec(1)).lastsDays)
    }

    @Test fun threeKilogramsADayBuysByTheDayItRunsShort() {
        val h = history(10_000, listOf(use(3000, 1, dec(1))))
        assertEquals(Forecast(10_000, 3, dec(4), dec(4)), forecast(h, dec(1)))
    }

    @Test fun comingPurchaseDoesNotMoveTheDates() {
        val bought = StockPurchase(5000, StockUnit.KG, null, dec(28).atTime(9, 0))
        val h = history(2000, listOf(use(500, 1, dec(22))), on = dec(22), purchases = listOf(bought))
        assertEquals(Forecast(2000, 4, dec(26), dec(26)), forecast(h, dec(22)))
        assertEquals(5000L, forecast(h, dec(28)).estimateMilli)
    }

    @Test fun keepBelowTheLowLevelGivesNoQuantity() {
        val h = history(1500, listOf(use(500, 1, dec(1))))
        assertEquals(Forecast(1500, 3, dec(4), dec(1)), forecast(h, dec(1), 2000))
        assertEquals(Suggestion.BelowLowLevel, suggestion(h, dec(1), 2000, 3))
    }

    @Test fun keepEqualToTheLowLevelGivesNoQuantity() {
        assertEquals(Suggestion.OnlyCoversLowLevel, suggestion(rice, dec(1), 2000, 4))
    }

    @Test fun noUseGivesNoDateAndNoQuantity() {
        val h = history(3000, emptyList())
        assertEquals(Forecast(3000, null, null, null), forecast(h, dec(20), 2000))
        assertEquals(Suggestion.NotAvailable, suggestion(h, dec(20), 2000, 30))
    }

    // 17.5 table

    @Test fun useZeroGivesNoForecast() {
        val h = history(3000, listOf(use(0, 1, dec(1))))
        assertEquals(Forecast(3000, null, null, null), forecast(h, dec(20)))
        assertNull(ForecastRules.lastsDays(Quantity(3000, StockUnit.KG), Quantity(0, StockUnit.KG), 1))
    }

    @Test fun stockZeroBuysByToday() {
        val h = history(0, listOf(use(500, 1, dec(1))))
        assertEquals(Forecast(0, 0, dec(5), dec(5)), forecast(h, dec(5), 2000))
    }

    @Test fun unknownStockGivesNothing() {
        val h = history(null, listOf(use(500, 1, dec(1))))
        assertEquals(Forecast(null, null, null, null), forecast(h, dec(5)))
        assertEquals(Suggestion.NotAvailable, suggestion(h, dec(5), 0, 30))
    }

    @Test fun lastsZeroIsRefused() {
        assertNull(ForecastRules.useFor(Quantity(5000, StockUnit.KG), 0, dec(1)))
        assertNull(ForecastRules.useFor(Quantity(5000, StockUnit.KG), 3651, dec(1)))
    }

    @Test fun anyTwoValuesGiveTheThird() {
        val oil = Quantity(4000, StockUnit.L)
        val perThree = Quantity(1500, StockUnit.L)
        assertEquals(8, ForecastRules.lastsDays(oil, perThree, 3))
        assertEquals(4000L, ForecastRules.stockFor(perThree, 3, 8, StockUnit.L))
        assertEquals(334L, ForecastRules.stockFor(Quantity(1000, StockUnit.KG), 3, 1, StockUnit.KG))
        assertEquals(UseRate(dec(1), oil, 8), ForecastRules.useFor(oil, 8, dec(1)))
        assertEquals(20, ForecastRules.lastsDays(Quantity(10_000, StockUnit.KG), Quantity(500_000, StockUnit.G), 1))
        assertNull(ForecastRules.lastsDays(oil, Quantity(1000, StockUnit.KG), 1))
    }

    // Segments, rounding and limits

    @Test fun roundingDownNeverBuildsUp() {
        val h = history(1000, listOf(use(1000, 3, dec(1))))
        assertEquals(667L, forecast(h, dec(2)).estimateMilli)
        assertEquals(334L, forecast(h, dec(3)).estimateMilli)
        assertEquals(0L, forecast(h, dec(4)).estimateMilli)
        for (day in 1..3) assertEquals(dec(4), forecast(h, dec(day)).lastsUntil)
    }

    @Test fun purchaseAfterRunningOutIsNotChargedForTheEmptyDays() {
        val bought = StockPurchase(2000, StockUnit.KG, null, dec(10).atTime(9, 0))
        val h = history(1000, listOf(use(500, 1, dec(1))), purchases = listOf(bought))
        assertEquals(2000L, forecast(h, dec(10)).estimateMilli)
        assertEquals(1500L, forecast(h, dec(11)).estimateMilli)
    }

    @Test fun firstUseTypedLaterAppliesFromTheCount() {
        val h = history(10_000, listOf(use(500, 1, dec(9))))
        assertEquals(5000L, forecast(h, dec(11)).estimateMilli)
    }

    @Test fun changedUseAppliesFromItsDay() {
        val h = history(10_000, listOf(use(500, 1, dec(1)), use(1000, 1, dec(5))))
        assertEquals(8000L, forecast(h, dec(5)).estimateMilli)
        assertEquals(6000L, forecast(h, dec(7)).estimateMilli)
    }

    @Test fun useInGramsOnAKilogramItem() {
        val h = history(10_000, listOf(use(500_000, 1, dec(1), StockUnit.G)))
        assertEquals(5000L, forecast(h, dec(11)).estimateMilli)
    }

    @Test fun datesCrossAMonthAndALeapDay() {
        val feb28 = LocalDate.of(2028, 2, 28)
        val h = history(2000, listOf(use(1000, 1, feb28, StockUnit.PCS)), StockUnit.PCS, on = feb28)
        assertEquals(LocalDate.of(2028, 3, 1), forecast(h, feb28).lastsUntil)
    }

    @Test fun datesCrossAYear() {
        val dec31 = dec(31)
        val h = history(2000, listOf(use(1000, 1, dec31)), on = dec31)
        assertEquals(LocalDate.of(2027, 1, 2), forecast(h, dec31).lastsUntil)
    }

    @Test fun veryLongLastsIsCappedWithoutDates() {
        val h = history(1_000_000_000, listOf(use(1, 3650, dec(1))))
        assertEquals(Forecast(1_000_000_000, 3650, null, null), forecast(h, dec(1)))
        assertEquals(Suggestion.NotAvailable, suggestion(h, dec(1), 0, 30))
        assertFalse(ForecastRules.isSuggested(h, noon(dec(1)), 0))
    }

    @Test fun exactlyTheCapStillHasDates() {
        val h = history(3_650_000, listOf(use(1000, 1, dec(1))))
        assertEquals(dec(1).plusDays(3650), forecast(h, dec(1)).lastsUntil)
    }

    @Test fun largestValuesDoNotOverflow() {
        val h = history(1_000_000_000, listOf(use(1_000_000_000, 1, dec(1))))
        assertEquals(Forecast(1_000_000_000, 1, dec(2), dec(2)), forecast(h, dec(1)))
        assertEquals(Suggestion.NotAvailable, suggestion(h, dec(1), 0, 3650))
    }

    @Test fun suggestedQuantityIsRoundedUpOnce() {
        // 30 days of 1 kg per 7 days = 4.2857 kg, less nothing left: 4.3 kg.
        val h = history(0, listOf(use(1000, 7, dec(1))))
        assertEquals(kg(4300), suggestion(h, dec(1), 0, 30))
        val eggs = history(0, listOf(use(1000, 7, dec(1), StockUnit.PCS)), StockUnit.PCS)
        assertEquals(Suggestion.Amount(Quantity(5000, StockUnit.PCS)), suggestion(eggs, dec(1), 0, 30))
    }

    @Test fun noKeepDaysGivesNoQuantity() {
        assertEquals(Suggestion.NotAvailable, suggestion(rice, dec(1), 2000, null))
    }

    // Suggested items

    @Test fun suggestedWhenBuyByIsWithinSevenDays() {
        assertFalse(ForecastRules.isSuggested(rice, noon(dec(9)), 2000))
        assertTrue(ForecastRules.isSuggested(rice, noon(dec(10)), 2000))
        assertTrue(ForecastRules.isSuggested(rice, noon(dec(20)), 2000))
    }

    @Test fun withoutAUseSuggestedAtOrBelowALowLevel() {
        val h = history(2000, emptyList())
        assertTrue(ForecastRules.isSuggested(h, noon(dec(1)), 2000))
        assertFalse(ForecastRules.isSuggested(h, noon(dec(1)), 1999))
        assertFalse(ForecastRules.isSuggested(history(0, emptyList()), noon(dec(1)), 0))
        assertFalse(ForecastRules.isSuggested(history(null, emptyList()), noon(dec(1)), 2000))
    }
}
