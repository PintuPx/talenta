package com.homebudget.app.domain.shopping

import com.homebudget.app.domain.inventory.UnitConversion
import com.homebudget.app.domain.report.ItemNameKey

/**
 * What a saved purchase does to the list. [reduced] entries carry the rest still to buy. [unchanged]
 * entries were bought but the amount couldn't be worked out, so the user is told. Entries that no line
 * matched are in none of the three.
 */
data class ListUpdate(
    val removed: List<ShoppingEntry>,
    val reduced: List<ShoppingEntry>,
    val unchanged: List<ShoppingEntry>,
)

/**
 * Items to offer to take off the list. [lines] are the matching bought lines with their list uid set:
 * on a yes, pass both to [ListUpdateRules.update].
 */
data class ListOffer(
    val entries: List<ShoppingEntry>,
    val lines: List<BoughtLine>,
)

object ListUpdateRules {

    /** Applies the lines to the entries they name by list uid; two lines for one entry add up. */
    fun update(entries: List<ShoppingEntry>, lines: List<BoughtLine>): ListUpdate {
        val removed = ArrayList<ShoppingEntry>()
        val reduced = ArrayList<ShoppingEntry>()
        val unchanged = ArrayList<ShoppingEntry>()
        val linesByUid = lines.filter { it.listUid != null }.groupBy { it.listUid }

        for (entry in entries) {
            val bought = linesByUid[entry.uid] ?: continue
            val planned = entry.quantityMilli
            if (planned == null) {
                removed.add(entry)
                continue
            }
            val amounts = bought.map { amountIn(entry, it) }
            val known = amounts.filterNotNull().sum()
            when {
                known >= planned -> removed.add(entry)
                amounts.any { it == null } -> unchanged.add(entry)
                else -> reduced.add(entry.copy(quantityMilli = planned - known))
            }
        }
        return ListUpdate(removed, reduced, unchanged)
    }

    /**
     * Entries matched by lines that didn't come from the list: by stock item, else by name key. Each
     * line goes to one entry at most, the first in list order.
     */
    fun boughtOutsideList(entries: List<ShoppingEntry>, lines: List<BoughtLine>): ListOffer {
        val inOrder = ShoppingRules.ordered(entries)
        val matched = lines.filter { it.listUid == null }.mapNotNull { line ->
            val entry = match(inOrder, line.stockItemUid, line.name) ?: return@mapNotNull null
            line.copy(listUid = entry.uid)
        }
        val uids = matched.mapTo(HashSet()) { it.listUid }
        return ListOffer(inOrder.filter { it.uid in uids }, matched)
    }

    /** The entry for an item: by stock item, else by name key. */
    internal fun match(entries: List<ShoppingEntry>, stockItemUid: String?, name: String): ShoppingEntry? {
        if (stockItemUid != null) {
            entries.firstOrNull { it.stockItemUid == stockItemUid }?.let { return it }
        }
        val key = ItemNameKey.of(name)
        if (key.isEmpty()) return null
        return entries.firstOrNull {
            // Two different stock items are different things, whatever their names say.
            (stockItemUid == null || it.stockItemUid == null) && ItemNameKey.of(it.name) == key
        }
    }

    /** The line's quantity in the entry's unit, or null when it is missing or can't be converted. */
    private fun amountIn(entry: ShoppingEntry, line: BoughtLine): Long? {
        val quantity = line.quantityMilli ?: return null
        val unit = entry.unit ?: return if (line.unit == null) quantity else null
        return UnitConversion.convert(quantity, line.unit, line.pack, unit)
    }
}
