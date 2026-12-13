package com.homebudget.app.domain.finance

import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import java.math.BigInteger

/** Units that can be compared with each other: kg with g, L with ml; pcs and pack stay apart. */
enum class UnitFamily { MASS, VOLUME, COUNT, PACK }

/**
 * Quantities on item lines (expense lines and bill lines). Pure Kotlin.
 *
 * A quantity is stored as thousandths of its unit (`quantity_milli`, like stock), and the unit as the
 * [StockUnit] name ("KG"), so stock and lines share one unit list. No quantity means 1. The line's
 * amount is what was paid and is the only value any total uses; the rate is worked out, never stored.
 */
object LineQuantity {
    const val MAX_QUANTITY_MILLI = InventoryRules.MAX_QUANTITY_MILLI
    const val QUANTITY_DECIMALS = 3

    /** A typed `q × r`: [quantityMilli] thousandths, [rateMinor] per unit, [amount] = q × r rounded. */
    data class Typed(val quantityMilli: Long, val rateMinor: Long, val amount: Long)

    private val qTimesR = Regex("^([0-9]+(?:\\.[0-9]{1,3})?|\\.[0-9]{1,3})\\*([0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)$")

    private val waitingForRate = Regex("^([0-9]+(?:\\.[0-9]{1,3})?|\\.[0-9]{1,3})\\*$")

    /**
     * Reads exactly `quantity × rate` (`*`, `×` or `x`; currency signs, spaces and digit grouping as in
     * [AmountExpression.clean]). The quantity is above 0 with at most 3 decimals and at most
     * [MAX_QUANTITY_MILLI]; the rate is a money amount above 0 with at most [fractionDigits] decimals.
     * The amount is [FinanceRules.lineAmount], which matches what [AmountExpression.evaluate] gives
     * for the same text. Anything else (another sum, a plain number, a bad part) returns null, and the
     * text stays an ordinary amount with no quantity.
     */
    fun parse(input: String, fractionDigits: Int = Money.MAX_FRACTION_DIGITS): Typed? {
        require(fractionDigits in 0..Money.MAX_FRACTION_DIGITS) { "fractionDigits must be 0..${Money.MAX_FRACTION_DIGITS}" }
        val s = AmountExpression.clean(input)
        if (s.length > AmountExpression.MAX_LENGTH) return null
        val m = qTimesR.matchEntire(s) ?: return null
        val quantityMilli = toScaled(m.groupValues[1], QUANTITY_DECIMALS) ?: return null
        if (quantityMilli <= 0 || quantityMilli > MAX_QUANTITY_MILLI) return null
        val rateText = m.groupValues[2].trimEnd('.')
        val rateDecimals = rateText.substringAfter('.', "").length
        if (rateDecimals > fractionDigits) return null
        val rateMinor = toScaled(rateText, Money.MAX_FRACTION_DIGITS) ?: return null
        if (rateMinor <= 0 || rateMinor > Money.MAX_AMOUNT) return null
        val amount = FinanceRules.lineAmount(quantityMilli, rateMinor, fractionDigits) ?: return null
        if (amount <= 0) return null
        return Typed(quantityMilli, rateMinor, amount)
    }

    /**
     * What a line's amount field holds. A `quantity × rate` is read by [parse], so the quantity may have
     * 3 decimals whatever the currency has; any other text is an ordinary amount for
     * [AmountExpression.evaluate], where money keeps the currency's decimals. A 3-decimal quantity with
     * nothing after the `×` yet is still being typed, and a product above the limit is too large.
     */
    fun evaluate(input: String, fractionDigits: Int = Money.MAX_FRACTION_DIGITS): ExpressionResult {
        val typed = parse(input, fractionDigits)
        if (typed == null) {
            val s = AmountExpression.clean(input)
            if (waitingForRate.matches(s)) return ExpressionResult.Unfinished
            if (isTooLarge(s, fractionDigits)) return ExpressionResult.TooLarge
            return AmountExpression.evaluate(input, allowNegative = false, maxFractionDigits = fractionDigits)
        }
        val exact = BigInteger.valueOf(typed.quantityMilli).multiply(BigInteger.valueOf(typed.rateMinor))
        val rounded = exact != BigInteger.valueOf(typed.amount).multiply(BigInteger.valueOf(1000))
        return ExpressionResult.Valid(typed.amount, rounded = rounded, wasExpression = true)
    }

    /** A well-formed `q × r` whose rate or product is above the money limit. */
    private fun isTooLarge(s: String, fractionDigits: Int): Boolean {
        if (s.length > AmountExpression.MAX_LENGTH) return false
        val m = qTimesR.matchEntire(s) ?: return false
        val quantityMilli = toScaled(m.groupValues[1], QUANTITY_DECIMALS) ?: return false
        if (quantityMilli <= 0 || quantityMilli > MAX_QUANTITY_MILLI) return false
        val rateText = m.groupValues[2].trimEnd('.')
        if (rateText.substringAfter('.', "").length > fractionDigits) return false
        val rateMinor = toScaled(rateText, Money.MAX_FRACTION_DIGITS) ?: return true
        if (rateMinor > Money.MAX_AMOUNT) return true
        return rateMinor > 0 && FinanceRules.lineAmount(quantityMilli, rateMinor, fractionDigits) == null
    }

    /**
     * The rate of a line: [amount] ÷ quantity rounded half-up to the currency's [fractionDigits]
     * (minor units). Shown in the item sheet; never stored.
     */
    fun rate(amount: Long, quantityMilli: Long, fractionDigits: Int = Money.MAX_FRACTION_DIGITS): Long {
        require(amount >= 0 && quantityMilli > 0) { "Invalid amount or quantity" }
        val step = pow10(Money.MAX_FRACTION_DIGITS - fractionDigits)
        val n = java.math.BigInteger.valueOf(amount).multiply(java.math.BigInteger.valueOf(1000))
        val d = java.math.BigInteger.valueOf(quantityMilli).multiply(java.math.BigInteger.valueOf(step))
        return n.add(d.shiftRight(1)).divide(d).toLong() * step
    }

    /**
     * Editable text "5×30" for a saved line whose [amount] is exactly quantity × rate (M040 change 4),
     * so reopening it shows the split; null when the amount isn't a whole quantity × rate (a discount
     * or a rounded total), and the amount is then shown as it is.
     */
    fun typedText(amount: Long, quantityMilli: Long?, fractionDigits: Int = Money.MAX_FRACTION_DIGITS): String? {
        if (quantityMilli == null || quantityMilli <= 0 || amount <= 0) return null
        val rate = rate(amount, quantityMilli, fractionDigits)
        if (rate <= 0 || FinanceRules.lineAmount(quantityMilli, rate, fractionDigits) != amount) return null
        return "${formatQuantity(quantityMilli)}×${Money.toEditableText(rate)}"
    }

    /** "2.5" -> 2500 at 3 decimals; null when it has more decimals than [decimals] or is too long. */
    private fun toScaled(text: String, decimals: Int): Long? {
        val whole = text.substringBefore('.').ifEmpty { "0" }
        val frac = text.substringAfter('.', "")
        if (frac.length > decimals || whole.length > 15) return null
        val factor = pow10(decimals)
        val w = whole.toLongOrNull() ?: return null
        if (w > Long.MAX_VALUE / factor - 1) return null
        return w * factor + (frac.padEnd(decimals, '0').ifEmpty { "0" }.toLong())
    }

    private fun pow10(n: Int): Long {
        var r = 1L
        repeat(n) { r *= 10 }
        return r
    }

    /** The unit stored for [name], or null for no unit or a name that isn't on the list. */
    fun unitOf(name: String?): StockUnit? = name?.let { n -> StockUnit.entries.firstOrNull { it.name == n } }

    fun family(unit: StockUnit): UnitFamily = when (unit) {
        StockUnit.KG, StockUnit.G -> UnitFamily.MASS
        StockUnit.L, StockUnit.ML -> UnitFamily.VOLUME
        StockUnit.PCS -> UnitFamily.COUNT
        StockUnit.PACK -> UnitFamily.PACK
    }

    /** The unit prices are shown per: kg, L, pcs, pack. */
    fun baseUnit(family: UnitFamily): StockUnit = when (family) {
        UnitFamily.MASS -> StockUnit.KG
        UnitFamily.VOLUME -> StockUnit.L
        UnitFamily.COUNT -> StockUnit.PCS
        UnitFamily.PACK -> StockUnit.PACK
    }

    /** How many of [unit] make one base unit: 1000 for g and ml, else 1. */
    fun perBase(unit: StockUnit): Long = when (unit) {
        StockUnit.G, StockUnit.ML -> 1000L
        else -> 1L
    }

    /**
     * Checks a line's quantity and unit; returns a problem message or null. A unit needs a quantity
     * (a unit on its own means nothing); a quantity may have no unit. With a unit, the quantity's
     * decimals must fit it (kg and L up to 3, the others whole numbers).
     */
    fun problem(quantityMilli: Long?, unit: String?): String? {
        if (unit != null && unitOf(unit) == null) return "Pick a unit from the list"
        if (quantityMilli == null) return if (unit != null) "Enter a quantity for the unit" else null
        if (quantityMilli <= 0) return "Enter a quantity above 0"
        if (quantityMilli > MAX_QUANTITY_MILLI) return "Quantity is too large"
        val u = unitOf(unit)
        if (u != null && u.decimals == 0 && quantityMilli % 1000 != 0L) return "${u.label} needs a whole number"
        return null
    }

    /** "5", "2.1", "0.25"; trailing zeros trimmed. */
    fun formatQuantity(quantityMilli: Long): String {
        val whole = quantityMilli / 1000
        val frac = quantityMilli % 1000
        return if (frac == 0L) whole.toString() else "$whole.${frac.toString().padStart(3, '0').trimEnd('0')}"
    }

    /** "5 pcs", "2.1" (no unit), "1.5 kg". */
    fun label(quantityMilli: Long, unit: String?): String {
        val u = unitOf(unit)
        return if (u == null) formatQuantity(quantityMilli) else "${formatQuantity(quantityMilli)} ${u.label}"
    }
}
