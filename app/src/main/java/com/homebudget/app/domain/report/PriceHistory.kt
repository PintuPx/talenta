package com.homebudget.app.domain.report

import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.finance.UnitFamily
import com.homebudget.app.domain.inventory.StockUnit
import java.time.LocalDate

/** Where a purchased line came from, so Item prices can open it. */
sealed interface PurchaseSource {
    data class Bill(val billId: Long) : PurchaseSource
    data class Expense(val transactionId: Long) : PurchaseSource
}

/**
 * One purchased line: an included line of an approved bill or an item line of an expense, e.g.
 * "Sugar" ₹96 for 2 kg at Fresh Mart on 18 Nov. [quantityMilli] null means 1; [unit] is a
 * [StockUnit] name or null.
 */
data class PurchasedLine(
    val description: String,
    val amount: Long,
    val date: LocalDate,
    val merchant: String,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val source: PurchaseSource? = null,
)

/**
 * One purchase on an item's chart. [amount] is what was paid; [price] is the price per unit of the
 * history's [ItemPriceHistory.unit] (per kg for lines in g, per L for ml), or per purchase when the
 * history has no unit.
 */
data class PricePoint(
    val date: LocalDate,
    val amount: Long,
    val merchant: String,
    val description: String,
    val price: Long = amount,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val source: PurchaseSource? = null,
)

/**
 * Price history of one item in one unit family, oldest purchase first. [unit] is the base unit the
 * prices are per (kg, L, pcs, pack), or null for lines with no unit (a quantity without a unit
 * counts per 1; no quantity counts as 1). Statistics use [PricePoint.price].
 */
data class ItemPriceHistory(
    val key: String,
    val label: String,
    val points: List<PricePoint>,
    val unit: StockUnit? = null,
) {
    val latest: Long get() = points.last().price
    val lowest: Long get() = points.minOf { it.price }
    val highest: Long get() = points.maxOf { it.price }

    /** Mean price, rounded down to whole minor units. */
    val average: Long get() = FinanceRules.averagePrice(points.map { it.price })

    /** Change from the first to the latest purchase in whole percent, or null with fewer than 2 purchases. */
    val changePercent: Int?
        get() {
            if (points.size < 2) return null
            return FinanceRules.priceChangePercent(points.first().price, latest)
        }
}

/**
 * Item price trends built from approved bill lines and expense item lines. Lines are matched by the
 * same normalised name [ItemNameKey] makes ("Sugar 1 kg" and "SUGAR" the same item), in any script.
 *
 * Prices are per unit through [FinanceRules.unitPriceInBase]: lines are compared only within one unit
 * family (kg with g, L with ml; pcs and pack apart), so an item bought in kg and in pcs gets one
 * history per family. Lines without a unit form their own history, priced per 1.
 */
object PriceHistory {

    fun build(lines: List<PurchasedLine>): List<ItemPriceHistory> = lines
        .mapNotNull { l -> ItemNameKey.of(l.description).takeIf { it.isNotEmpty() }?.let { it to l } }
        .groupBy({ it.first to family(it.second) }, { it.second })
        .map { (keyAndFamily, group) ->
            val (key, family) = keyAndFamily
            val sorted = group.sortedBy { it.date }
            ItemPriceHistory(
                key = key,
                label = label(sorted.last().description, key),
                points = sorted.map { point(it) },
                unit = family?.let { LineQuantity.baseUnit(it) },
            )
        }
        .sortedWith(
            compareByDescending<ItemPriceHistory> { it.points.size }
                .thenBy { it.label }
                .thenBy { it.unit?.ordinal ?: -1 },
        )

    /** Items whose name contains [query] (case-insensitive). */
    fun search(items: List<ItemPriceHistory>, query: String): List<ItemPriceHistory> {
        val q = ItemNameKey.of(query)
        if (q.isEmpty()) return items
        return items.filter { it.key.contains(q) }
    }

    /** A line's unit family; null when it has no (known) unit or no quantity. */
    private fun family(l: PurchasedLine): UnitFamily? {
        if (l.quantityMilli == null || l.quantityMilli <= 0) return null
        return LineQuantity.unitOf(l.unit)?.let { LineQuantity.family(it) }
    }

    private fun point(l: PurchasedLine): PricePoint {
        val quantity = l.quantityMilli?.takeIf { it > 0 }
        val unit = if (quantity != null) LineQuantity.unitOf(l.unit) else null
        return PricePoint(
            date = l.date,
            amount = l.amount,
            merchant = l.merchant,
            description = l.description,
            price = FinanceRules.unitPriceInBase(l.amount, quantity, unit),
            quantityMilli = quantity,
            unit = unit?.name,
            source = l.source,
        )
    }

    private fun label(latestDescription: String, key: String): String {
        val words = key.split(' ')
        return words.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }.ifEmpty { latestDescription.trim() }
    }
}
