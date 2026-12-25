package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.inventory.LineMatch
import com.homebudget.app.domain.inventory.MatchContext
import com.homebudget.app.domain.inventory.MatchLine
import com.homebudget.app.domain.inventory.MatchReason
import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.inventory.StockEventKind
import com.homebudget.app.domain.inventory.StockMatching
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.shopping.BoughtLine
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ListUpdate
import com.homebudget.app.domain.shopping.ListUpdateRules
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton
import com.homebudget.app.domain.finance.LineQuantity

/**
 * One expense or bill line as the stock and list steps see it.
 *
 * [link] is what the line carries now, by item uid. [saved] is the line as stored on this same saved entry,
 * null for a new line. [excluded] is a bill line left out of the expenses. [listUid] is the list item the
 * line was made from.
 */
data class PurchaseLine(
    val name: String,
    val categoryId: Long?,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val pack: PackSize?,
    val link: StockLink,
    val systemAdded: Boolean = false,
    val excluded: Boolean = false,
    val saved: SavedLine? = null,
    val listUid: String? = null,
)

/** What to store on one line: the link, and the row id of its item in the entry's space. */
data class StoredLink(val link: StockLink, val itemId: Long?)

/** [update] is null when no list item was bought from the list; [offer] when there is nothing to ask. */
data class ListResult(val update: ListUpdate?, val offer: ListOffer?)

/**
 * The stock and shopping list work of saving a purchase. Every call joins the caller's transaction, so a
 * later failure there undoes it. The caller says whether the write will wait for approval: nothing is
 * written then.
 */
@Singleton
class PurchaseStockSteps @Inject constructor(
    private val db: AppDatabase,
    private val stock: RoomStockRepository,
    private val shopping: RoomShoppingRepository,
    private val settingsRepository: SettingsRepository,
) {
    /**
     * The link of each of [lines], in the same order, for an entry in the space [isPrivate]. Creates the
     * items the lines need and puts archived items with a new link back on the Stock list. A move passes
     * the lines with the destination as [isPrivate] and the bulk id of the move.
     *
     * [MatchReason.BILL_EDIT] needs [purchaseAt], the bill's date and time. A line that [question] would
     * return is linked only when its index is in [addToStock]; other indexes there change nothing.
     */
    suspend fun link(
        lines: List<PurchaseLine>,
        isPrivate: Boolean,
        reason: MatchReason,
        refund: Boolean = false,
        waitsForApproval: Boolean = false,
        moveBulkId: String? = null,
        addToStock: Set<Int> = emptySet(),
        purchaseAt: LocalDateTime? = null,
    ): List<StoredLink> = db.withTransaction {
        require(reason != MatchReason.MOVE || moveBulkId != null) { "A move needs its bulk id." }
        require(reason != MatchReason.BILL_EDIT || purchaseAt != null) { "A bill edit needs the bill date." }
        val items = stock.itemsOf(isPrivate)
        val byUid = items.associateBy { it.uid }
        val result = lines.mapTo(ArrayList()) { heldLink(it, byUid) }
        if (waitsForApproval) {
            if (reason == MatchReason.BILL_EDIT) dropOldLinks(lines, result, byUid)
            return@withTransaction result
        }

        val matched = lines.indices.filter { !lines[it].excluded }
        if (matched.isEmpty()) return@withTransaction result
        val matchLines = matchLines(lines, matched)
        val householdStock = settingsRepository.settings.first().householdStock
        val context = stock.matchContext(isPrivate, items, householdStock, refund, reason)
        val matches = if (reason == MatchReason.BILL_EDIT) {
            val ticked = matched.indices.filterTo(HashSet()) { matched[it] in addToStock }
            StockMatching.billEdit(matchLines, billEditContext(context, isPrivate, items, purchaseAt), ticked).decisions
        } else {
            StockMatching.match(matchLines, context)
        }

        val created = HashMap<Int, StoredLink>()
        val restored = HashSet<String>()
        matches.forEachIndexed { position, match ->
            result[matched[position]] = when (match) {
                is LineMatch.Keep -> storedLink(match.link, byUid)
                is LineMatch.Link -> {
                    val item = byUid.getValue(match.itemUid)
                    if (match.restoresArchived && restored.add(item.uid)) stock.updateItem(item.copy(active = true))
                    StoredLink(StockLink(item.uid, match.picked), item.id)
                }
                is LineMatch.NewItem -> created.getOrPut(match.firstLine) {
                    create(match, isPrivate, if (reason == MatchReason.MOVE) moveBulkId else null)
                }
                LineMatch.NoLink -> NOTHING
            }
        }
        result
    }

    /**
     * The lines of an edited approved bill to ask about before they go to stock, in the order of [lines];
     * [StockQuestionLine.index] is the position in [lines]. [purchaseAt] is the bill's date and time. It
     * writes nothing.
     */
    suspend fun question(
        lines: List<PurchaseLine>,
        isPrivate: Boolean,
        purchaseAt: LocalDateTime,
    ): List<StockQuestionLine> = db.withTransaction {
        val matched = lines.indices.filter { !lines[it].excluded }
        if (matched.isEmpty()) return@withTransaction emptyList<StockQuestionLine>()
        val items = stock.itemsOf(isPrivate)
        val householdStock = settingsRepository.settings.first().householdStock
        val context = stock.matchContext(isPrivate, items, householdStock, false, MatchReason.BILL_EDIT)
        val edit = StockMatching.billEdit(
            matchLines(lines, matched),
            billEditContext(context, isPrivate, items, purchaseAt),
        )
        edit.asked.map { position ->
            val index = matched[position]
            val line = lines[index]
            StockQuestionLine(index, line.name, line.quantityMilli, line.unit)
        }
    }

    /** The [lines] at [matched] as [StockMatching] reads them. */
    private suspend fun matchLines(lines: List<PurchaseLine>, matched: List<Int>): List<MatchLine> {
        val categories = db.categoryDao().getAll().associate { it.id to it.toDomain() }
        return matched.map { index ->
            val line = lines[index]
            MatchLine(
                line.name, line.categoryId, line.unit, line.link, line.systemAdded,
                StockMatching.isTracked(line.categoryId, categories), line.saved,
            )
        }
    }

    /** [context] with what only a bill edit reads: the bill date and each item's last count. */
    private suspend fun billEditContext(
        context: MatchContext,
        isPrivate: Boolean,
        items: List<InventoryItemEntity>,
        purchaseAt: LocalDateTime?,
    ): MatchContext {
        val lastCounts = db.stockDao().getAllEvents()
            .filter { it.isPrivate == isPrivate && it.kind == StockEventKind.COUNT }
            .groupBy { it.itemId }
            .mapValues { (_, counts) -> counts.maxOf { it.at } }
        val ids = items.associate { it.uid to it.id }
        return context.copy(
            purchaseAt = purchaseAt,
            items = context.items.map { item ->
                item.copy(lastCountAt = lastCounts[ids[item.uid]]?.let { FloatingTime.fromStored(it) })
            },
        )
    }

    /**
     * A bill edit that waits for approval: an included line that did not count before keeps no old link. A
     * choice made in this edit and "Not a stock item" stay.
     */
    private fun dropOldLinks(
        lines: List<PurchaseLine>,
        result: MutableList<StoredLink>,
        byUid: Map<String, InventoryItemEntity>,
    ) {
        lines.forEachIndexed { index, line ->
            val saved = line.saved
            val counted = saved != null && saved.counted && saved.link.itemUid in byUid
            if (line.excluded || counted || (line.link.picked && line.link != saved?.link)) return@forEachIndexed
            val notStock = saved != null && saved.link.picked && saved.link.itemUid == null
            result[index] = if (notStock) StoredLink(checkNotNull(saved).link, null) else NOTHING
        }
    }

    /**
     * Updates the list for a new expense and offers the items bought outside it, for a new expense or the
     * first approval of a bill. [links] is the result of [link] for the same [lines]. The space is the
     * current one. Any other [reason], a refund or a write that waits for approval changes nothing.
     */
    suspend fun updateList(
        lines: List<PurchaseLine>,
        links: List<StoredLink>,
        reason: MatchReason,
        refund: Boolean = false,
        waitsForApproval: Boolean = false,
    ): ListResult = db.withTransaction {
        require(lines.size == links.size) { "One link for each line." }
        val asked = reason == MatchReason.NEW_ENTRY || reason == MatchReason.BILL_APPROVAL
        if (!asked || refund || waitsForApproval) return@withTransaction ListResult(null, null)
        val bought = lines.indices.filter { !lines[it].excluded && !lines[it].systemAdded }.map { index ->
            val line = lines[index]
            BoughtLine(
                name = line.name.trim(),
                quantityMilli = line.quantityMilli,
                unit = line.unit,
                pack = line.pack,
                listUid = line.listUid,
                stockItemUid = links[index].link.itemUid,
            )
        }
        val fromList = bought.filter { it.listUid != null }
        // Applies the lines to the list as it is now; the entries of the argument are not read.
        val update = if (fromList.isEmpty()) {
            null
        } else {
            shopping.takeOff(ListOffer(emptyList(), fromList))
                .takeIf { it.removed.isNotEmpty() || it.reduced.isNotEmpty() || it.unchanged.isNotEmpty() }
        }
        // After the update, so an item that just left the list is not offered.
        val offer = ListUpdateRules.boughtOutsideList(shopping.entries(), bought)
        ListResult(update, offer.takeIf { it.entries.isNotEmpty() })
    }

    /**
     * The link as it can be stored without matching (a draft bill): an item that is not in the space
     * [isPrivate] clears the item and the picked mark together.
     */
    suspend fun stored(links: List<StockLink>, isPrivate: Boolean): List<StoredLink> =
        db.storedStockLinks(links, isPrivate)

    /** An Unverified item with no count. [moveBulkId] is set when a move makes it. */
    private suspend fun create(match: LineMatch.NewItem, isPrivate: Boolean, moveBulkId: String?): StoredLink {
        val now = stock.now()
        val item = InventoryItemEntity(
            name = match.name,
            nameKey = match.nameKey,
            unit = match.unit,
            categoryId = match.categoryId,
            verified = false,
            isPrivate = isPrivate,
            createdAt = now,
            updatedAt = now,
        )
        val id = if (moveBulkId == null) {
            stock.insertItem(item)
        } else {
            stock.insertItem(item, kind = "ADD_FROM_MOVE", bulkId = moveBulkId)
        }
        return StoredLink(StockLink(item.uid, picked = false), id)
    }

}

private val NOTHING = StoredLink(StockLink(itemUid = null, picked = false), null)

/** What a line keeps when it isn't matched: a picked choice, or the stored link of an unchanged line. */
private fun heldLink(line: PurchaseLine, byUid: Map<String, InventoryItemEntity>): StoredLink {
    if (line.link.picked) return storedLink(line.link, byUid)
    val saved = line.saved ?: return NOTHING
    val unchanged = saved.name.trim() == line.name.trim() && saved.categoryId == line.categoryId
    return if (unchanged) storedLink(saved.link, byUid) else NOTHING
}

private fun storedLink(link: StockLink, byUid: Map<String, InventoryItemEntity>): StoredLink {
    val uid = link.itemUid ?: return StoredLink(link, null)
    val item = byUid[uid] ?: return NOTHING
    return StoredLink(link, item.id)
}

private suspend fun AppDatabase.stockItemsByUid(isPrivate: Boolean): Map<String, InventoryItemEntity> =
    stockDao().getAllItems().filter { it.isPrivate == isPrivate }.associateBy { it.uid }

/** [PurchaseStockSteps.stored]. */
internal suspend fun AppDatabase.storedStockLinks(links: List<StockLink>, isPrivate: Boolean): List<StoredLink> {
    val byUid = stockItemsByUid(isPrivate)
    return links.map { storedLink(it, byUid) }
}

/** The links of [lines] without any matching: what a write that waits for approval keeps. */
internal suspend fun AppDatabase.heldStockLinks(lines: List<PurchaseLine>, isPrivate: Boolean): List<StoredLink> {
    val byUid = stockItemsByUid(isPrivate)
    return lines.map { heldLink(it, byUid) }
}

/** Uid of each stock item of the space [isPrivate] that [ids] name; an item that is gone is left out. */
internal suspend fun AppDatabase.stockItemUids(ids: List<Long?>, isPrivate: Boolean): Map<Long, String> =
    ids.filterNotNull().distinct()
        .mapNotNull { stockDao().getItemById(it) }
        .filter { it.isPrivate == isPrivate }
        .associate { it.id to it.uid }

/** A line's pack size is above 0 with a unit other than Pack, or neither is given. */
internal fun requirePackSize(milli: Long?, unit: String?) {
    if (milli == null && unit == null) return
    val valid = milli != null && LineQuantity.unitOf(unit).let { it != null && it != StockUnit.PACK }
    if (!valid) throw IntegrityException("Choose a unit for the pack size.")
    LineQuantity.problem(milli, unit)?.let { throw IntegrityException(it) }
}

internal fun packOf(milli: Long?, unit: String?): PackSize? {
    val packUnit = LineQuantity.unitOf(unit)
    return if (milli != null && packUnit != null) PackSize(milli, packUnit) else null
}
