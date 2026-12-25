package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.finance.UnitFamily

/** Exact conversion between stock units. Whole-number arithmetic; a result is never rounded. */
object UnitConversion {
    /**
     * [quantityMilli] thousandths of [from] as thousandths of [to], or null when it can't be converted:
     * no unit, units of different kinds, a pack without a usable size, a result that isn't exact, a negative
     * quantity, or a result above [InventoryRules.MAX_QUANTITY_MILLI].
     */
    fun convert(quantityMilli: Long, from: StockUnit?, pack: PackSize?, to: StockUnit): Long? {
        if (from == null || quantityMilli < 0) return null
        var numerator = quantityMilli.toBigInteger()
        var denominator = 1L.toBigInteger()
        var unit: StockUnit = from
        if (from == StockUnit.PACK && to != StockUnit.PACK) {
            if (pack == null || pack.milli <= 0 || !isMeasure(pack.unit) || !isMeasure(to)) return null
            numerator *= pack.milli.toBigInteger()
            denominator = 1000L.toBigInteger()
            unit = pack.unit
        }
        if (LineQuantity.family(unit) != LineQuantity.family(to)) return null
        numerator *= size(unit).toBigInteger()
        denominator *= size(to).toBigInteger()
        val parts = numerator.divideAndRemainder(denominator)
        if (parts[1].signum() != 0) return null
        if (parts[0] > InventoryRules.MAX_QUANTITY_MILLI.toBigInteger()) return null
        return parts[0].toLong()
    }

    /** Size of [unit] in the smallest unit of its kind (kg = 1000 g). Only comparable within one family. */
    internal fun size(unit: StockUnit): Long = 1000L / LineQuantity.perBase(unit)

    private fun isMeasure(unit: StockUnit): Boolean =
        LineQuantity.family(unit).let { it == UnitFamily.MASS || it == UnitFamily.VOLUME }
}
