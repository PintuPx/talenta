package com.homebudget.app.domain.inventory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnitConversionTest {
    private fun convert(milli: Long, from: StockUnit?, to: StockUnit, pack: PackSize? = null) =
        UnitConversion.convert(milli, from, pack, to)

    @Test fun kilogramsAndGramsConvertBothWays() {
        assertEquals(1_500_000L, convert(1500, StockUnit.KG, StockUnit.G))
        assertEquals(500L, convert(500_000, StockUnit.G, StockUnit.KG))
    }

    @Test fun litresAndMillilitresConvertBothWays() {
        assertEquals(2_000_000L, convert(2000, StockUnit.L, StockUnit.ML))
        assertEquals(750L, convert(750_000, StockUnit.ML, StockUnit.L))
    }

    @Test fun sameUnitIsUnchanged() {
        assertEquals(3000L, convert(3000, StockUnit.PCS, StockUnit.PCS))
        assertEquals(0L, convert(0, StockUnit.KG, StockUnit.KG))
    }

    @Test fun packConvertsThroughItsSize() {
        val halfKilo = PackSize(500_000, StockUnit.G)
        assertEquals(1500L, convert(3000, StockUnit.PACK, StockUnit.KG, halfKilo))
        assertEquals(1_500_000L, convert(3000, StockUnit.PACK, StockUnit.G, halfKilo))
        assertEquals(2000L, convert(4000, StockUnit.PACK, StockUnit.L, PackSize(500_000, StockUnit.ML)))
    }

    @Test fun packIntoPackNeedsNoSize() {
        assertEquals(2000L, convert(2000, StockUnit.PACK, StockUnit.PACK))
    }

    @Test fun packWithoutUsableSizeIsNull() {
        assertNull(convert(1000, StockUnit.PACK, StockUnit.KG))
        assertNull(convert(1000, StockUnit.PACK, StockUnit.KG, PackSize(1000, StockUnit.L)))
        assertNull(convert(1000, StockUnit.PACK, StockUnit.PCS, PackSize(6000, StockUnit.PCS)))
        assertNull(convert(1000, StockUnit.PACK, StockUnit.KG, PackSize(0, StockUnit.KG)))
    }

    @Test fun differentKindsAreNull() {
        assertNull(convert(1000, StockUnit.KG, StockUnit.L))
        assertNull(convert(1000, StockUnit.PCS, StockUnit.PACK))
        assertNull(convert(1000, StockUnit.KG, StockUnit.PACK))
    }

    @Test fun noUnitIsNull() {
        assertNull(convert(1000, null, StockUnit.PCS))
    }

    @Test fun inexactResultIsNull() {
        assertNull(convert(1500, StockUnit.G, StockUnit.KG))
        assertNull(convert(1, StockUnit.PACK, StockUnit.KG, PackSize(1, StockUnit.KG)))
    }

    @Test fun resultAboveTheLimitIsNull() {
        assertEquals(1_000_000_000L, convert(1_000_000, StockUnit.KG, StockUnit.G))
        assertNull(convert(1_000_001, StockUnit.KG, StockUnit.G))
        assertNull(convert(1_000_000_000, StockUnit.PACK, StockUnit.G, PackSize(1_000_000_000, StockUnit.KG)))
    }

    @Test fun negativeQuantityIsNull() {
        assertNull(convert(-1000, StockUnit.KG, StockUnit.KG))
    }
}
