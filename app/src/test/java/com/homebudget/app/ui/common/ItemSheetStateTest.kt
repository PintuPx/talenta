package com.homebudget.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The item sheet's arithmetic and checks, without Compose. Made-up numbers only. */
class ItemSheetStateTest {
    private val fmt: (Long) -> String = { "₹" + "%d.%02d".format(it / 100, it % 100) }

    @Test
    fun aLineWithAQuantityShowsItsRateWorkedOutFromTheAmount() {
        val s = ItemSheetState.forLine("150", 5_000, "PCS", 2)
        assertEquals("5", s.quantityText)
        assertEquals("30", s.rateText)
        assertEquals("150", s.amountText)
        assertEquals("5 × ₹30.00 = ₹150.00", s.equation(fmt))
    }

    @Test
    fun aLineWithoutAQuantityStartsEmpty() {
        val s = ItemSheetState.forLine("150", null, null, 2)
        assertEquals("", s.quantityText)
        assertEquals("", s.rateText)
        assertNull(s.equation(fmt))
    }

    @Test
    fun anEditedQuantityWorksOutTheAmountFromTheRate() {
        val s = ItemSheetState.forLine("150", 5_000, "PCS", 2).withQuantity("6")
        assertEquals("180", s.amountText)
        assertEquals("30", s.rateText)
    }

    @Test
    fun aQuantityOnALineWithOnlyAnAmountWorksOutTheRateAndKeepsTheAmount() {
        val s = ItemSheetState.forLine("150", null, null, 2).withQuantity("5")
        assertEquals("150", s.amountText)
        assertEquals("30", s.rateText)
    }

    @Test
    fun anEditedRateWorksOutTheAmount() {
        val s = ItemSheetState.forLine("150", 5_000, "PCS", 2).withRate("32.5")
        assertEquals("162.5", s.amountText)
        assertEquals(16_250L, s.amountMinor)
    }

    @Test
    fun anEditedAmountWorksOutTheRateAndKeepsTheQuantity() {
        val s = ItemSheetState.forLine("150", 4_000, "PCS", 2).withAmount("140")
        assertEquals("4", s.quantityText)
        assertEquals("35", s.rateText)
    }

    @Test
    fun aTypedQuantityTimesRateInTheAmountFillsQuantityAndRate() {
        val s = ItemSheetState(fractionDigits = 2).withAmount("2.5*33")
        assertEquals("2.5", s.quantityText)
        assertEquals("33", s.rateText)
        assertEquals(8_250L, s.amountMinor)
        // Leaving the field turns the typed text into its result.
        assertEquals("82.5", s.commitAmount().amountText)
    }

    @Test
    fun aFractionalQuantityRoundsHalfUpAndSaysSo() {
        val s = ItemSheetState(fractionDigits = 2).withRate("33.33").withQuantity("2.5")
        // 2.5 x 33.33 = 83.325 -> 83.33
        assertEquals(8_333L, s.amountMinor)
        assertTrue(s.rounded)
        assertEquals("2.5 × ₹33.33 = ₹83.33 · rounded", s.equation(fmt))
    }

    @Test
    fun anExactProductIsNotMarkedRounded() {
        val s = ItemSheetState(fractionDigits = 2).withRate("33").withQuantity("2.5")
        assertEquals(8_250L, s.amountMinor)
        assertFalse(s.rounded)
        assertEquals("2.5 × ₹33.00 = ₹82.50", s.equation(fmt))
    }

    @Test
    fun anAmountThatIsNotTheProductOfTheRoundedRateIsMarkedRounded() {
        // 100 for 3 -> rate 33.33, and 3 x 33.33 is 99.99, not 100.
        val s = ItemSheetState.forLine("100", 3_000, null, 2)
        assertEquals("33.33", s.rateText)
        assertTrue(s.rounded)
    }

    @Test
    fun withoutDecimalsTheProductRoundsToWholeUnits() {
        val s = ItemSheetState(fractionDigits = 0).withRate("33").withQuantity("2.5")
        // 82.5 -> 83
        assertEquals(8_300L, s.amountMinor)
        assertTrue(s.rounded)
    }

    @Test
    fun quantityErrorsUseTheFriendlyMessages() {
        val base = ItemSheetState(amountText = "150")
        assertNull(base.quantityError)
        assertEquals("Use a quantity above 0, up to 3 decimals", base.withQuantity("0").quantityError)
        assertEquals("Use a quantity above 0, up to 3 decimals", base.withQuantity("abc").quantityError)
        assertEquals("Use a quantity above 0, up to 3 decimals", base.withQuantity("1.2345").quantityError)
        assertNull(base.withQuantity("2.125").quantityError)
    }

    @Test
    fun aUnitChecksTheQuantity() {
        val pcs = ItemSheetState(amountText = "150").withQuantity("2.5").withUnit("PCS")
        assertEquals("pcs needs a whole number", pcs.quantityError)
        assertFalse(pcs.canApply)
        assertNull(pcs.withUnit("KG").quantityError)
        assertTrue(pcs.withUnit("KG").canApply)
        // A unit with no quantity means nothing.
        assertEquals("Enter a quantity for the unit", ItemSheetState(amountText = "150").withUnit("KG").quantityError)
    }

    @Test
    fun tappingTheSelectedUnitAgainMeansNoUnit() {
        val s = ItemSheetState().withUnit("KG")
        assertEquals("KG", s.unit)
        assertNull(s.withUnit("KG").unit)
        assertEquals("G", s.withUnit("G").unit)
    }

    @Test
    fun clearQuantityKeepsTheAmountAndDropsQuantityRateAndUnit() {
        val s = ItemSheetState.forLine("150", 5_000, "PCS", 2).cleared()
        assertEquals("", s.quantityText)
        assertEquals("", s.rateText)
        assertNull(s.unit)
        assertEquals("150", s.amountText)
        val r = s.result()!!
        assertEquals("150", r.amountText)
        assertNull(r.quantityMilli)
        assertNull(r.unit)
    }

    @Test
    fun doneGivesThePlainAmountQuantityAndUnit() {
        val r = ItemSheetState(fractionDigits = 2).withAmount("2.1*90").withUnit("KG").result()!!
        assertEquals("189", r.amountText)
        assertEquals(2_100L, r.quantityMilli)
        assertEquals("KG", r.unit)
    }

    @Test
    fun doneIsRefusedWhileSomethingIsWrong() {
        assertNull(ItemSheetState(amountText = "").result())
        assertNull(ItemSheetState(amountText = "150").withQuantity("0").result())
        assertNull(ItemSheetState(amountText = "150").withQuantity("2.5").withUnit("PCS").result())
    }

    @Test
    fun theSheetSurvivesRotationThroughItsSaver() {
        val s = ItemSheetState.forLine("150", 5_000, "KG", 2)
        assertEquals(s, ItemSheetState.Saver.restore(listOf("5", "30", "KG", "150", "2")))
    }

    @Test
    fun titleAndSuffixText() {
        assertEquals("Rice · line 2", itemSheetTitle("Rice", 2))
        assertEquals("Item · line 1", itemSheetTitle("  ", 1))
        assertEquals("· 5 pcs", quantitySuffix(5_000, "PCS"))
        assertEquals("· 2.1", quantitySuffix(2_100, null))
        assertNull(quantitySuffix(null, null))
        assertEquals("Item details for line 3", itemIconDescription(3))
    }
}
