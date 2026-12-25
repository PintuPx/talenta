package com.homebudget.app.domain.shopping

import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.StockLink
import kotlinx.coroutines.flow.Flow

/**
 * The shopping list of the current space. Items are named by uid, never by row id. Every write throws with a
 * message that can be shown.
 */
interface ShoppingRepository {
    /** In the order of [ShoppingRules.ordered]; search and chips are the screen's. */
    fun observeList(): Flow<List<ShoppingEntry>>

    /** Null when the item is gone or in the other space. */
    suspend fun get(uid: String): ShoppingEntry?

    /** Create expense prefill. Uids that are not in this space are counted, not prefilled. */
    suspend fun forExpense(uids: Set<String>): ExpensePrefill

    /**
     * Add item (blank uid) and Edit; returns the item's uid. A stock item already listed returns that entry's
     * uid and writes nothing.
     */
    suspend fun save(entry: ShoppingEntry): String

    suspend fun delete(uid: String): DeletedShoppingItem

    /** Undo of [delete]: the same uid and values, or "Undo is no longer available.". */
    suspend fun restore(deleted: DeletedShoppingItem)

    /** The ticked suggestions, all or none. */
    suspend fun addSuggestions(ticked: List<TickedSuggestion>): SuggestionAdd

    /** Item page and menu; returns the existing entry's uid when the stock item is already listed. */
    suspend fun addStockItem(stockItemUid: String): String

    /** The yes to "Take N bought items off the list?", applied to the list as it is now. */
    suspend fun takeOff(offer: ListOffer): ListUpdate
}

/** [missing] counts the chosen items that are no longer on this space's list. */
data class ExpensePrefill(val lines: List<PrefillLine>, val missing: Int)

/** One expense line made from a list item. [categoryId] is null when the group is no longer used. */
data class PrefillLine(
    val listUid: String,
    val name: String,
    val categoryId: Long?,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val link: StockLink,
)

/** What Undo needs to put a deleted item back. */
data class DeletedShoppingItem(val entry: ShoppingEntry)
