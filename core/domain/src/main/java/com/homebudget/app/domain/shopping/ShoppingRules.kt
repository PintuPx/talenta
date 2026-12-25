package com.homebudget.app.domain.shopping

import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockUnit
import java.time.LocalDate

/** Shown on a list row, from the item's own Buy by date only. */
enum class TimingLabel { TODAY, THIS_WEEK }

/** A ticked row of the Suggestions screen; [uid] is the new list item's. */
data class TickedSuggestion(
    val uid: String,
    val name: String,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val groupId: Long?,
    val stockItemUid: String,
    val buyBy: LocalDate?,
)

/** The entries to insert, and how many ticked items the list already had. */
data class SuggestionAdd(val added: List<ShoppingEntry>, val alreadyListed: Int)

/** Order, timing label, quantity steps and adding suggestions to the shopping list. */
object ShoppingRules {

    private const val WEEK_DAYS = 7L

    private val listOrder: Comparator<ShoppingEntry> =
        compareBy<ShoppingEntry> { it.buyBy ?: LocalDate.MAX }
            .thenBy { it.priority }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.uid }

    /** Buy by date (none last), then priority, then name. */
    fun ordered(entries: List<ShoppingEntry>): List<ShoppingEntry> = entries.sortedWith(listOrder)

    /** Today for today or earlier, This week for 1 to 7 days ahead, otherwise no label. */
    fun timingLabel(buyBy: LocalDate?, today: LocalDate): TimingLabel? = when {
        buyBy == null -> null
        !buyBy.isAfter(today) -> TimingLabel.TODAY
        !buyBy.isAfter(today.plusDays(WEEK_DAYS)) -> TimingLabel.THIS_WEEK
        else -> null
    }

    /** One step in thousandths of [unit]; a quantity without a unit counts like pieces. */
    fun step(unit: StockUnit?): Long = when (unit) {
        StockUnit.KG, StockUnit.L -> 500L
        StockUnit.G, StockUnit.ML -> 100_000L
        StockUnit.PCS, StockUnit.PACK, null -> 1_000L
    }

    /** The next step above; one step when there is no quantity yet. Never above the quantity limit. */
    fun more(quantityMilli: Long?, unit: StockUnit?): Long {
        val step = step(unit)
        val next = ((quantityMilli ?: 0L) / step + 1) * step
        return next.coerceAtMost(InventoryRules.MAX_QUANTITY_MILLI)
    }

    /** The next step below, or null when minus is off (no quantity, or at or below the smallest step). */
    fun less(quantityMilli: Long?, unit: StockUnit?): Long? {
        val step = step(unit)
        if (quantityMilli == null || quantityMilli <= step) return null
        return (quantityMilli - 1) / step * step
    }

    /**
     * New entries for the ticked suggestions, priority Needed. An item already on the list (by stock
     * item, else name key) is left as it is and counted. One stock item gives one entry at most.
     */
    fun addSuggestions(entries: List<ShoppingEntry>, ticked: List<TickedSuggestion>): SuggestionAdd {
        val (listed, fresh) = ticked.distinctBy { it.stockItemUid }
            .partition { ListUpdateRules.match(entries, it.stockItemUid, it.name) != null }
        val added = fresh.map {
            ShoppingEntry(
                uid = it.uid,
                name = it.name,
                quantityMilli = it.quantityMilli,
                // A list item has a unit only with a quantity.
                unit = if (it.quantityMilli == null) null else it.unit,
                priority = ShoppingPriority.NEEDED,
                buyBy = it.buyBy,
                stockItemUid = it.stockItemUid,
                groupId = it.groupId,
            )
        }
        return SuggestionAdd(added, listed.size)
    }
}
