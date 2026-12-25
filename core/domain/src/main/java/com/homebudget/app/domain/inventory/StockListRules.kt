package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.shopping.ShoppingPriority

enum class StockSort { STOCK_HIGH_TO_LOW, STOCK_LOW_TO_HIGH, NAME_A_TO_Z, NAME_Z_TO_A, PRIORITY }

/**
 * One row of the Stock list. [quantityMilli] is the quantity shown (today's estimate when there is a use, else
 * the recorded stock), null when unknown. [priority] is that of the item's shopping list entry, if it has one.
 */
data class StockListEntry(
    val uid: String,
    val name: String,
    val unit: StockUnit,
    val quantityMilli: Long?,
    val status: StockStatus,
    val priority: ShoppingPriority?,
)

/** Status and order of the Stock list. */
object StockListRules {
    /**
     * Out of stock is a recorded 0. An estimate of 0 is only Low, because nobody has confirmed it.
     * [lowStockMilli] 0 means no low level.
     */
    fun status(recordedMilli: Long?, estimateMilli: Long?, lowStockMilli: Long): StockStatus {
        if (recordedMilli == null) return StockStatus.NOT_COUNTED
        if (recordedMilli == 0L) return StockStatus.OUT
        val shown = estimateMilli ?: recordedMilli
        val low = shown == 0L || (lowStockMilli > 0 && shown <= lowStockMilli)
        return if (low) StockStatus.LOW else StockStatus.IN_STOCK
    }

    fun sorted(entries: List<StockListEntry>, sort: StockSort): List<StockListEntry> {
        val byName = compareBy<StockListEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.uid }
        val comparator: Comparator<StockListEntry> = when (sort) {
            StockSort.NAME_A_TO_Z -> byName
            StockSort.NAME_Z_TO_A ->
                compareByDescending<StockListEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.uid }
            StockSort.PRIORITY ->
                compareBy<StockListEntry> { it.priority?.ordinal ?: ShoppingPriority.entries.size }.then(byName)
            StockSort.STOCK_LOW_TO_HIGH ->
                compareBy<StockListEntry> { rank(it, outFirst = true) }
                    .thenBy { group(it) }
                    .thenBy { amount(it) }
                    .then(byName)
            StockSort.STOCK_HIGH_TO_LOW ->
                compareBy<StockListEntry> { rank(it, outFirst = false) }
                    .thenBy { group(it) }
                    .thenByDescending { amount(it) }
                    .then(byName)
        }
        return entries.sortedWith(comparator)
    }

    private fun isUnknown(e: StockListEntry) = e.quantityMilli == null || e.status == StockStatus.NOT_COUNTED

    /** Unknown is always last; out of stock is at the low end of the known ones. */
    private fun rank(e: StockListEntry, outFirst: Boolean): Int = when {
        isUnknown(e) -> 2
        e.status == StockStatus.OUT -> if (outFirst) 0 else 1
        else -> if (outFirst) 1 else 0
    }

    /** Weight, volume, pieces, packs: amounts of different kinds are never compared. */
    private fun group(e: StockListEntry): Int =
        if (isUnknown(e) || e.status == StockStatus.OUT) 0 else LineQuantity.family(e.unit).ordinal

    private fun amount(e: StockListEntry): Long =
        if (isUnknown(e) || e.status == StockStatus.OUT) 0L else (e.quantityMilli ?: 0L) * UnitConversion.size(e.unit)
}
