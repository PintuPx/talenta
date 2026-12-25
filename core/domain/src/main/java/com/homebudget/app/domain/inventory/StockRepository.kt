package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.report.PurchaseSource
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Household stock of the current space. Items are named by uid. Stock is worked out from counts and
 * purchases, never stored; unknown stock is null. Every write throws with a message that can be shown.
 */
interface StockRepository {
    // Stock list and Suggestions. Search, chips and sort are the screen's: StockListRules.sorted.
    fun observeStock(): Flow<List<StockRow>>                     // archived and merged items left out
    fun observeSuggestions(): Flow<List<StockSuggestion>>        // tracked, not listed, not archived

    // Item details; null when the item is gone or in the other space
    fun observeItem(uid: String): Flow<StockItemDetails?>
    suspend fun mergeCandidates(uid: String): List<StockItemRef> // same unit family, not itself, merged or archived

    /**
     * Title-bar + : item and first count. An existing name or alias returns that item with no new count; an
     * archived one goes back on the Stock list. A name marked "Not a stock item" also loses its marks.
     */
    suspend fun addItem(item: NewStockItem): AddStockResult

    /**
     * Takes back "Not a stock item" for the item with this name or alias: all its names lose their marks and an
     * archived one goes back on the Stock list, with no new count. Returns the main item's uid. No such item, or a
     * name with no key: nothing is written and null is returned.
     */
    suspend fun takeBackNotStock(name: String): String?
    suspend fun saveSettings(uid: String, settings: StockItemSettings)
    suspend fun rename(uid: String, name: String)
    suspend fun setStock(uid: String, amount: Quantity): StockEventToken   // unit of the item's family; 0 allowed
    suspend fun removeCount(token: StockEventToken)                        // Undo of Set stock
    suspend fun recordWasted(uid: String, amount: Quantity)                // at most the recorded stock
    suspend fun recordReturned(uid: String, amount: Quantity)
    suspend fun setUse(uid: String, quantity: Quantity, days: Int)         // from today; quantity 0 = "Not used regularly"; days 1..3650
    suspend fun markOutOfStock(uid: String): OutOfStockToken               // count 0 + list entry, together
    suspend fun undoOutOfStock(token: OutOfStockToken)                     // list entry only if added and unchanged
    suspend fun verify(uid: String)
    suspend fun bothCounted(uid: String, targetUid: String): Boolean        // the merge then asks for the amount

    /** [countNow]: the answer to "How much do you have now?"; null = skipped, or not asked. */
    suspend fun mergeInto(uid: String, targetUid: String, countNow: Quantity? = null)
    suspend fun notAStockItem(uid: String)
    suspend fun archive(uid: String)
    suspend fun unarchive(uid: String)                                     // Undo of Archive

    // Track stock
    fun observeTracking(): Flow<List<TrackedCategory>>           // active expense main categories with their groups
    suspend fun setTracking(categoryId: Long, track: Boolean?)   // null = same as main group; not null on a main one

    // Line mark: read only, nothing created
    /** With [approvedBill], a line that the save would only ask about, or leave without a link, has no mark. */
    suspend fun preview(lines: List<StockLineInput>, approvedBill: Boolean = false): List<StockMark?> // null = no mark

    /** Those of [names] that are marked "Not a stock item" in this space. */
    suspend fun markedNotStock(names: List<String>): Set<String>
}

data class StockItemRef(val uid: String, val name: String, val unit: StockUnit)

data class StockRow(
    val entry: StockListEntry,            // uid, name, unit, shown quantity, status, priority
    val categoryId: Long?,
    val estimated: Boolean,
    val lastsDays: Int?,
    val hasUse: Boolean,
    val checkQuantity: Boolean,
    val mayHaveRunOut: Boolean,
    val onListUid: String?,
)

data class StockSuggestion(
    val uid: String,
    val name: String,
    val unit: StockUnit,
    val categoryId: Long?,
    val shownMilli: Long?,
    val estimated: Boolean,
    val lowStockMilli: Long,
    val lastsDays: Int?,
    val hasUse: Boolean,
    val buyBy: LocalDate?,
    val suggestion: Suggestion,
)

data class StockItemDetails(
    val ref: StockItemRef,
    val categoryId: Long?,
    val verified: Boolean,
    val archived: Boolean,
    val tracked: Boolean,
    val status: StockStatus,
    val recorded: RecordedStock,
    val forecast: Forecast,
    val suggestion: Suggestion,
    val lastCountedAt: LocalDateTime?,
    val use: UseRate?,
    val settings: StockItemSettings,
    val sinceCount: List<StockActivity>,  // purchases, coming, wasted, returned
    val checkPurchase: PurchaseSource?,   // what "Check quantity" links to
    val onListUid: String?,
)

data class StockItemSettings(
    val unit: StockUnit,
    val categoryId: Long?,
    val pack: PackSize?,
    val lowStockMilli: Long,
    val keepDays: Int?,
    val note: String,
)

data class NewStockItem(val name: String, val unit: StockUnit, val categoryId: Long?, val quantityMilli: Long)

sealed interface AddStockResult {
    /** [tracked] false: the item's category is not tracked, so purchases don't update it. */
    data class Added(val uid: String, val tracked: Boolean) : AddStockResult
    data class Existing(val uid: String) : AddStockResult
}

enum class StockActivityKind { BOUGHT, COMING, WASTED, RETURNED }

data class StockActivity(
    val kind: StockActivityKind,
    val at: LocalDateTime,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val source: PurchaseSource?,          // null for wasted and returned
)

data class StockEventToken(val eventUid: String)

data class OutOfStockToken(val eventUid: String, val addedListUid: String?)

data class TrackedCategory(
    val categoryId: Long,
    val name: String,
    val iconKey: String,
    val colorArgb: Long,
    val track: Boolean?,
    val effective: Boolean,
    val groups: List<TrackedCategory>,
)

data class StockLineInput(
    val name: String,
    val categoryId: Long?,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val pack: PackSize?,
    val link: StockLink,
    val systemAdded: Boolean,
    val saved: SavedLine? = null,         // as stored on this saved entry; null for a new line
)

data class StockMark(val itemUid: String?, val itemName: String?, val checkQuantity: Boolean) // null uid = "New item"
