package com.homebudget.app.domain.finance

import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LineQuantityTest {

    @Test
    fun `q times r gives quantity and amount`() {
        assertEquals(LineQuantity.Typed(5_000, 3_000, 15_000), LineQuantity.parse("5*30"))
        assertEquals(LineQuantity.Typed(2_100, 9_000, 18_900), LineQuantity.parse("2.1*90"))
        assertEquals(LineQuantity.Typed(2_500, 3_300, 8_250), LineQuantity.parse("2.5 × ₹33"))
        assertEquals(LineQuantity.Typed(2_000, 4_000, 8_000), LineQuantity.parse("2x40"))
        assertEquals(LineQuantity.Typed(1_000, 100_000, 100_000), LineQuantity.parse("1*1,000"))
        assertEquals(LineQuantity.Typed(250, 12_050, 3_013), LineQuantity.parse(".25*120.50"))
    }

    @Test
    fun `other sums and plain numbers are not quantities`() {
        listOf("150", "150+50*2", "5*30+20", "5*30*2", "(5)*30", "5/30", "-5*30", "5*-30", "5*", "*30", "", "abc")
            .forEach { assertNull(it, LineQuantity.parse(it)) }
    }

    @Test
    fun `bad parts stay a plain sum`() {
        assertNull(LineQuantity.parse("0*30"))
        assertNull(LineQuantity.parse("5*0"))
        assertNull(LineQuantity.parse("1.2345*30")) // 4 quantity decimals
        assertNull(LineQuantity.parse("5*30.123")) // 3 rate decimals
        assertNull(LineQuantity.parse("5*30.5", fractionDigits = 0)) // currency without decimals
        assertNull(LineQuantity.parse("1000001*1")) // above the quantity limit
        assertNull(LineQuantity.parse("1000000*1000000000000")) // amount above Money.MAX_AMOUNT
        assertNull(LineQuantity.parse("0.001*0.01")) // rounds to 0
    }

    @Test
    fun `amount matches the calculator for the same text`() {
        listOf("5*30", "2.1*90", "2.5*33", "0.333*10", "1.005*0.99", "7*0.07", "999.999*12.34").forEach { text ->
            val calc = AmountExpression.evaluate(text) // 3-decimal quantities are refused there; only the others compare
            val typed = LineQuantity.parse(text)
            assertNotNull(text, typed)
            if (calc is ExpressionResult.Valid) assertEquals(text, calc.minor, typed!!.amount)
        }
    }

    @Test
    fun `lineAmount rounds half up and checks overflow`() {
        assertEquals(8_250L, FinanceRules.lineAmount(2_500, 3_300))
        assertEquals(1L, FinanceRules.lineAmount(500, 1)) // 0.5 paisa -> 1
        assertEquals(0L, FinanceRules.lineAmount(499, 1)) // 0.499 paisa -> 0
        assertEquals(333L, FinanceRules.lineAmount(333, 1_000)) // 0.333 × ₹10
        assertEquals(300L, FinanceRules.lineAmount(2_500, 110, fractionDigits = 0)) // ₹2.75 -> ₹3
        assertEquals(200L, FinanceRules.lineAmount(2_400, 100, fractionDigits = 0)) // ₹2.40 -> ₹2
        assertEquals(Money.MAX_AMOUNT, FinanceRules.lineAmount(1_000, Money.MAX_AMOUNT))
        assertNull(FinanceRules.lineAmount(1_001, Money.MAX_AMOUNT))
        assertNull(FinanceRules.lineAmount(LineQuantity.MAX_QUANTITY_MILLI, Money.MAX_AMOUNT))
    }

    @Test
    fun `unit price per own unit and per base unit`() {
        assertEquals(3_000L, FinanceRules.unitPrice(15_000, 5_000))
        assertEquals(15_000L, FinanceRules.unitPrice(15_000, null)) // no quantity counts as 1
        assertEquals(3_333L, FinanceRules.unitPrice(10_000, 3_000)) // 33.333 -> 33.33
        assertEquals(6_667L, FinanceRules.unitPrice(20_000, 3_000)) // 66.666 -> 66.67
        // 500 g for ₹30 = ₹60 per kg; 250 ml for ₹20 = ₹80 per L
        assertEquals(6_000L, FinanceRules.unitPriceInBase(3_000, 500_000, StockUnit.G))
        assertEquals(8_000L, FinanceRules.unitPriceInBase(2_000, 250_000, StockUnit.ML))
        assertEquals(6_000L, FinanceRules.unitPriceInBase(9_000, 1_500, StockUnit.KG))
        assertEquals(1_000L, FinanceRules.unitPriceInBase(6_000, 6_000, StockUnit.PCS))
        // largest values stay exact
        assertEquals(Money.MAX_AMOUNT, FinanceRules.unitPriceInBase(Money.MAX_AMOUNT, 1_000_000, StockUnit.G)) // 1000 g = 1 kg
        assertEquals(Money.MAX_AMOUNT * 1_000, FinanceRules.unitPriceInBase(Money.MAX_AMOUNT, 1_000, StockUnit.G)) // 1 g
    }

    @Test
    fun `unit families`() {
        assertEquals(UnitFamily.MASS, LineQuantity.family(StockUnit.KG))
        assertEquals(UnitFamily.MASS, LineQuantity.family(StockUnit.G))
        assertEquals(UnitFamily.VOLUME, LineQuantity.family(StockUnit.L))
        assertEquals(UnitFamily.VOLUME, LineQuantity.family(StockUnit.ML))
        assertEquals(UnitFamily.COUNT, LineQuantity.family(StockUnit.PCS))
        assertEquals(UnitFamily.PACK, LineQuantity.family(StockUnit.PACK))
        assertEquals(StockUnit.KG, LineQuantity.baseUnit(UnitFamily.MASS))
        assertEquals(StockUnit.L, LineQuantity.baseUnit(UnitFamily.VOLUME))
    }

    @Test
    fun `quantity and unit checks`() {
        assertNull(LineQuantity.problem(null, null))
        assertNull(LineQuantity.problem(2_100, null)) // quantity without a unit
        assertNull(LineQuantity.problem(2_125, "KG"))
        assertNull(LineQuantity.problem(5_000, "PCS"))
        assertEquals("Pick a unit from the list", LineQuantity.problem(1_000, "kg"))
        assertEquals("Pick a unit from the list", LineQuantity.problem(1_000, "box"))
        assertEquals("Enter a quantity for the unit", LineQuantity.problem(null, "KG"))
        assertEquals("Enter a quantity above 0", LineQuantity.problem(0, null))
        assertEquals("Quantity is too large", LineQuantity.problem(LineQuantity.MAX_QUANTITY_MILLI + 1, null))
        assertEquals("pcs needs a whole number", LineQuantity.problem(2_500, "PCS"))
        assertEquals("g needs a whole number", LineQuantity.problem(250_500, "G"))
    }

    @Test
    fun `labels, rate and reopened split text`() {
        assertEquals("5 pcs", LineQuantity.label(5_000, "PCS"))
        assertEquals("2.1", LineQuantity.label(2_100, null))
        assertEquals("0.25 kg", LineQuantity.label(250, "KG"))
        assertEquals(3_300L, LineQuantity.rate(8_250, 2_500))
        assertEquals(100L, LineQuantity.rate(250, 2_500, fractionDigits = 0)) // ₹1.00 whole units
        assertEquals("5×30", LineQuantity.typedText(15_000, 5_000))
        assertEquals("2.5×33", LineQuantity.typedText(8_250, 2_500))
        assertEquals("2.1×90", LineQuantity.typedText(18_900, 2_100))
        assertNull(LineQuantity.typedText(10_000, 3_000)) // ₹100 for 3: 3 × 33.33 = 99.99, not exact
        assertNull(LineQuantity.typedText(15_000, null))
        // the split text reads back to the same quantity and amount
        val typed = LineQuantity.parse(LineQuantity.typedText(8_250, 2_500)!!)
        assertEquals(LineQuantity.Typed(2_500, 3_300, 8_250), typed)
    }

    @Test
    fun `line totals, average price and price change stay exact`() {
        assertEquals(1_000L, FinanceRules.linesTotal(listOf(600L, 400L)))
        assertEquals(0L, FinanceRules.linesTotal(emptyList()))
        assertEquals(Money.MAX_AMOUNT * 200, FinanceRules.linesTotal(List(200) { Money.MAX_AMOUNT }))
        assertEquals(5_000L, FinanceRules.averagePrice(listOf(4_000L, 6_001L))) // 5000.5 -> 5000
        val huge = 9_000_000_000_000_000_000L / 1_000 * 1_000 // close to Long.MAX_VALUE
        assertEquals(huge, FinanceRules.averagePrice(List(100) { huge })) // the plain sum would wrap
        assertEquals(25, FinanceRules.priceChangePercent(4_000, 5_000))
        assertEquals(-50, FinanceRules.priceChangePercent(4_000, 2_000))
        assertEquals(null, FinanceRules.priceChangePercent(0, 2_000))
        assertEquals(Int.MAX_VALUE, FinanceRules.priceChangePercent(1, huge)) // capped, never wraps
    }
}
