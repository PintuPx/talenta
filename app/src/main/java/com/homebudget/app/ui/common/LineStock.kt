package com.homebudget.app.ui.common

import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockRow
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.model.StockLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

// Stock on one expense or bill line, shared by both forms: what the item sheet says and what its actions do.

/** What saving does with the line's stock, as the item sheet's Stock part says it. */
sealed interface LineStock {
    data class Linked(val name: String, val checkQuantity: Boolean) : LineStock
    data class NewItem(val checkQuantity: Boolean) : LineStock

    /** "Not a stock item", picked on the line or remembered for its name. */
    data object NotStock : LineStock

    /** An approved bill's line that was left out of stock. */
    data object NotInStock : LineStock
}

/**
 * What the form knows about a line, for [lineStock].
 * [offered]: Household stock is on, and the line is in a purchase, not in a refund, not added by the app and not left out.
 * [tracked]: its category is tracked and it has a name. [checked]: the preview has answered for it.
 * [savedUnlinked]: stored without a link or mark, name and category unchanged, and its name isn't marked "Not a stock item";
 * the save leaves such a line alone.
 */
data class LineStockFacts(
    val offered: Boolean,
    val tracked: Boolean,
    val checked: Boolean,
    val approvedBill: Boolean = false,
    val savedUnlinked: Boolean = false,
)

/** The state of the Stock part, or null when the sheet has none. */
fun lineStock(link: StockLink, mark: StockMark?, facts: LineStockFacts): LineStock? = when {
    !facts.offered -> null
    link.picked && link.itemUid == null -> LineStock.NotStock
    !facts.checked -> null
    mark != null && mark.itemUid != null -> LineStock.Linked(mark.itemName.orEmpty(), mark.checkQuantity)
    mark != null -> LineStock.NewItem(mark.checkQuantity)
    !facts.tracked -> null
    facts.approvedBill -> LineStock.NotInStock
    // Stored before stock was used for it: the save doesn't link it, and nobody said it is not a stock item.
    facts.savedUnlinked -> null
    // A tracked, named line that gets no link: its name is marked "Not a stock item".
    else -> LineStock.NotStock
}

/** The link of a line after "Not a stock item". */
val NOT_STOCK_LINK = StockLink(itemUid = null, picked = true)

/** The link of a line after an item was chosen by hand. */
fun pickedLink(itemUid: String) = StockLink(itemUid = itemUid, picked = true)

/** What the form does after "Add to stock". */
sealed interface AddToStock {
    /** Put [link] on the line; [name] is the item's. [needsCount]: open Set stock for the item. [untracked]: its purchases don't update it. */
    data class Linked(val link: StockLink, val name: String, val needsCount: Boolean, val untracked: Boolean) : AddToStock

    /** No item has this name: open Add stock item with the line's name, unit and category. The line stays as it is. */
    data object SetUpItem : AddToStock
}

/** "Add to stock" for a line with [name]. Null when it was refused; [onError] then has the message. */
suspend fun addLineToStock(stock: StockRepository, name: String, onError: (String) -> Unit): AddToStock? {
    var uid: String? = null
    if (!attempt(onError) { uid = stock.takeBackNotStock(name.trim()) }) return null
    val found = uid ?: return AddToStock.SetUpItem
    // The item is back already, so a failed read only skips the count.
    val item = itemOrNull(stock, found)
    return AddToStock.Linked(
        link = pickedLink(found),
        name = item?.ref?.name ?: name.trim(),
        needsCount = item != null && item.lastCountedAt == null,
        untracked = item?.tracked == false,
    )
}

/** The item, or null when it is gone or can't be read. */
internal suspend fun itemOrNull(stock: StockRepository, uid: String): StockItemDetails? = try {
    stock.observeItem(uid).first()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** One row of the "Choose another item" list. */
data class StockChoice(val uid: String, val name: String, val quantity: String)

/** The items a line can be linked to, by name. Archived and merged ones are not in the Stock list's rows. */
fun stockChoices(rows: List<StockRow>): List<StockChoice> =
    rows.map { StockChoice(it.entry.uid, it.entry.name, quantityText(it)) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, StockChoice::name).thenBy(StockChoice::uid))

/** The amount on a row of stock items. Unknown is never 0. */
internal fun quantityText(row: StockRow): String {
    val milli = row.entry.quantityMilli ?: return "Unknown"
    val amount = InventoryRules.formatQuantity(milli, row.entry.unit)
    return when {
        row.entry.status == StockStatus.OUT -> "0"
        row.estimated -> "About $amount"
        else -> amount
    }
}
