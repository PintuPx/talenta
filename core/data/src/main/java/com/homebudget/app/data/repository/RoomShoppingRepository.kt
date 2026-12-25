package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.ShoppingItemSnapshot
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.finance.ExpenseLineRules
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.shopping.BoughtLine
import com.homebudget.app.domain.shopping.DeletedShoppingItem
import com.homebudget.app.domain.shopping.ExpensePrefill
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ListUpdate
import com.homebudget.app.domain.shopping.ListUpdateRules
import com.homebudget.app.domain.shopping.PrefillLine
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.domain.shopping.ShoppingRules
import com.homebudget.app.domain.shopping.SuggestionAdd
import com.homebudget.app.domain.shopping.TickedSuggestion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val SHOPPING_TYPE = "shopping_item"
private const val SHOPPING_GONE = "This item is no longer on the list."
private const val SHOPPING_STOCK_GONE = "This stock item is no longer available."
private const val SHOPPING_NO_UNDO = "Undo is no longer available."

@Singleton
class RoomShoppingRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider,
) : ShoppingRepository {
    private val dao get() = db.shoppingDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    override fun observeList(): Flow<List<ShoppingEntry>> =
        spaceProvider.current.flatMapLatest { space ->
            val inPrivate = space == Space.PRIVATE
            combine(dao.observeInSpace(inPrivate), db.stockDao().observeItemsInSpace(inPrivate)) { rows, items ->
                val itemUids = items.associate { it.id to it.uid }
                ShoppingRules.ordered(rows.map { row -> row.asEntry(row.stockItemId?.let { itemUids[it] }) })
            }
        }

    override suspend fun get(uid: String): ShoppingEntry? = db.withTransaction {
        row(uid)?.let { toEntry(it) }
    }

    override suspend fun forExpense(uids: Set<String>): ExpensePrefill = db.withTransaction {
        val chosen = entries().filter { it.uid in uids }
        val lines = ShoppingRules.ordered(chosen).map {
            PrefillLine(
                listUid = it.uid,
                name = it.name,
                categoryId = it.groupId?.takeIf { id -> isUsableGroup(id) },
                quantityMilli = it.quantityMilli,
                unit = it.unit,
                // From the list, so only a suggestion for the save: never a picked choice.
                link = StockLink(itemUid = it.stockItemUid, picked = false),
            )
        }
        ExpensePrefill(lines, uids.size - lines.size)
    }

    override suspend fun save(entry: ShoppingEntry): String = db.withTransaction {
        val existing = if (entry.uid.isBlank()) {
            null
        } else {
            row(entry.uid) ?: throw IntegrityException(SHOPPING_GONE)
        }
        val name = checkedName(entry.name)
        checkQuantity(entry.quantityMilli, entry.unit)
        checkGroup(entry.groupId, kept = existing?.categoryId)
        val item = entry.stockItemUid?.let { stockItem(it, keptId = existing?.stockItemId) }
        if (item != null) {
            val listed = listedRow(item.id)
            if (listed != null && listed.id != existing?.id) return@withTransaction listed.uid
        }
        val now = clock.millis()
        val entity = ShoppingItemEntity(
            id = existing?.id ?: 0,
            uid = existing?.uid ?: UUID.randomUUID().toString(),
            name = name,
            quantityMilli = entry.quantityMilli,
            unit = entry.unit,
            priority = entry.priority,
            categoryId = entry.groupId,
            buyBy = entry.buyBy?.let { FloatingTime.toStored(it.atStartOfDay()) },
            stockItemId = item?.id,
            isPrivate = existing?.isPrivate ?: privateSpace,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        if (existing == null) insert(entity) else update(entity)
        entity.uid
    }

    override suspend fun delete(uid: String): DeletedShoppingItem = db.withTransaction {
        val existing = row(uid) ?: throw IntegrityException(SHOPPING_GONE)
        val deleted = DeletedShoppingItem(toEntry(existing))
        remove(existing)
        deleted
    }

    override suspend fun restore(deleted: DeletedShoppingItem) {
        db.withTransaction {
            val entry = deleted.entry
            // Only an item deleted from this space, and not put back since, has a deletion as its latest version.
            val last = db.entityVersionDao().latestApprovedForSpace(SHOPPING_TYPE, entry.uid, privateSpace)
            if (last == null || !last.deleted || dao.getByUid(entry.uid) != null) {
                throw IntegrityException(SHOPPING_NO_UNDO)
            }
            // A stock item or group that is gone leaves no link, as their delete rule (SET NULL) does.
            val item = entry.stockItemUid?.let { db.stockDao().getItemByUid(it) }
            if (item != null &&
                (item.isPrivate != privateSpace || item.mergedInto != null || listedRow(item.id) != null)
            ) {
                throw IntegrityException(SHOPPING_NO_UNDO)
            }
            val now = clock.millis()
            val createdAt = runCatching {
                Json.decodeFromString<ShoppingItemSnapshot>(last.snapshot).createdAt
            }.getOrDefault(now)
            val entity = ShoppingItemEntity(
                uid = entry.uid,
                name = entry.name,
                quantityMilli = entry.quantityMilli,
                unit = entry.unit,
                priority = entry.priority,
                categoryId = entry.groupId?.takeIf { db.categoryDao().getById(it) != null },
                buyBy = entry.buyBy?.let { FloatingTime.toStored(it.atStartOfDay()) },
                stockItemId = item?.id,
                isPrivate = privateSpace,
                createdAt = createdAt,
                updatedAt = now,
            )
            writer.apply(
                writer.change(SHOPPING_TYPE, entity.uid, entity.isPrivate, "RESTORE", entity) { dao.insert(entity) },
            ).requireAccepted()
        }
    }

    override suspend fun addSuggestions(ticked: List<TickedSuggestion>): SuggestionAdd = db.withTransaction {
        val items = ticked.map { it.stockItemUid }.distinct().associateWith { stockItem(it) }
        val result = ShoppingRules.addSuggestions(entries(), ticked)
        val uids = result.added.map { it.uid }
        if (uids.any { it.isBlank() || dao.getByUid(it) != null } || uids.distinct().size != uids.size) {
            throw IntegrityException("These suggestions can't be added. Open Suggestions again.")
        }
        val now = clock.millis()
        val added = result.added.map { entry ->
            val name = checkedName(entry.name)
            checkQuantity(entry.quantityMilli, entry.unit)
            // A stock item keeps a group that is no longer in use, so its suggestion may carry one.
            checkGroup(entry.groupId, kept = items[entry.stockItemUid]?.categoryId)
            insert(
                ShoppingItemEntity(
                    uid = entry.uid,
                    name = name,
                    quantityMilli = entry.quantityMilli,
                    unit = entry.unit,
                    priority = entry.priority,
                    categoryId = entry.groupId,
                    buyBy = entry.buyBy?.let { FloatingTime.toStored(it.atStartOfDay()) },
                    stockItemId = items.getValue(checkNotNull(entry.stockItemUid)).id,
                    isPrivate = privateSpace,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            entry.copy(name = name)
        }
        SuggestionAdd(added, result.alreadyListed)
    }

    override suspend fun addStockItem(stockItemUid: String): String = db.withTransaction {
        val item = stockItem(stockItemUid)
        // Listed by its stock item, else by an unlinked entry of the same name; that entry is left as it is.
        val asLine = BoughtLine(item.name, null, null, null, listUid = null, stockItemUid = item.uid)
        ListUpdateRules.boughtOutsideList(entries(), listOf(asLine)).entries.firstOrNull()
            ?.let { return@withTransaction it.uid }
        val now = clock.millis()
        val entity = ShoppingItemEntity(
            name = item.name,
            priority = ShoppingPriority.NEEDED,
            categoryId = item.categoryId,
            stockItemId = item.id,
            isPrivate = item.isPrivate,
            createdAt = now,
            updatedAt = now,
        )
        insert(entity)
        entity.uid
    }

    override suspend fun takeOff(offer: ListOffer): ListUpdate = db.withTransaction {
        val result = ListUpdateRules.update(ShoppingRules.ordered(entries()), offer.lines)
        for (entry in result.removed) {
            remove(row(entry.uid) ?: throw IntegrityException(SHOPPING_GONE))
        }
        for (entry in result.reduced) {
            val existing = row(entry.uid) ?: throw IntegrityException(SHOPPING_GONE)
            update(existing.copy(quantityMilli = entry.quantityMilli, updatedAt = clock.millis()))
        }
        result
    }

    // ---- reading ----

    private suspend fun row(uid: String): ShoppingItemEntity? =
        dao.getByUid(uid)?.takeIf { it.isPrivate == privateSpace }

    internal suspend fun entries(): List<ShoppingEntry> =
        dao.getAll().filter { it.isPrivate == privateSpace }.map { toEntry(it) }

    private suspend fun listedRow(stockItemId: Long): ShoppingItemEntity? =
        dao.getAll().firstOrNull { it.stockItemId == stockItemId }

    private suspend fun toEntry(row: ShoppingItemEntity): ShoppingEntry =
        row.asEntry(row.stockItemId?.let { db.stockDao().getItemById(it)?.uid })

    private fun ShoppingItemEntity.asEntry(stockItemUid: String?) = ShoppingEntry(
        uid = uid,
        name = name,
        quantityMilli = quantityMilli,
        unit = unit,
        priority = priority,
        buyBy = buyBy?.let { FloatingTime.fromStored(it).toLocalDate() },
        stockItemUid = stockItemUid,
        groupId = categoryId,
    )

    // ---- checks ----

    /**
     * The stock item a list item may link to: in this space and not merged into another. The link an entry
     * already has ([keptId]) stays valid.
     */
    private suspend fun stockItem(uid: String, keptId: Long? = null): InventoryItemEntity {
        val item = db.stockDao().getItemByUid(uid)?.takeIf { it.isPrivate == privateSpace }
        if (item == null || (item.mergedInto != null && item.id != keptId)) {
            throw IntegrityException(SHOPPING_STOCK_GONE)
        }
        return item
    }

    private fun checkedName(raw: String): String {
        val name = raw.trim()
        if (name.isEmpty()) throw IntegrityException("Enter a name.")
        if (name.length > ExpenseLineRules.MAX_ITEM) {
            throw IntegrityException("The name can be at most ${ExpenseLineRules.MAX_ITEM} characters.")
        }
        return name
    }

    private fun checkQuantity(quantityMilli: Long?, unit: StockUnit?) {
        LineQuantity.problem(quantityMilli, unit?.name)?.let { throw IntegrityException(it) }
    }

    /** A group is an expense category; one that is no longer used is accepted only where it already was. */
    private suspend fun checkGroup(groupId: Long?, kept: Long?) {
        if (groupId == null) return
        val category = db.categoryDao().getById(groupId) ?: throw IntegrityException("Category not found")
        if (category.kind != CategoryKind.EXPENSE) throw IntegrityException("Choose an expense category.")
        if (groupId != kept && !isUsableGroup(groupId)) {
            throw IntegrityException("This category is no longer used")
        }
    }

    private suspend fun isUsableGroup(groupId: Long): Boolean {
        val category = db.categoryDao().getById(groupId) ?: return false
        if (category.kind != CategoryKind.EXPENSE || !category.active) return false
        // A group under a main group that is no longer used is hidden from pickers too.
        return category.parentId?.let { db.categoryDao().getById(it)?.active } != false
    }

    // ---- writing ----

    private suspend fun insert(entity: ShoppingItemEntity) {
        writer.apply(
            writer.change(SHOPPING_TYPE, entity.uid, entity.isPrivate, "ADD", entity) { dao.insert(entity) },
        ).requireAccepted()
    }

    private suspend fun update(entity: ShoppingItemEntity) {
        writer.apply(
            writer.change(SHOPPING_TYPE, entity.uid, entity.isPrivate, "EDIT", entity) { dao.update(entity) },
        ).requireAccepted()
    }

    private suspend fun remove(entity: ShoppingItemEntity) {
        writer.apply(
            writer.change(SHOPPING_TYPE, entity.uid, entity.isPrivate, "DELETE", entity, deleted = true) {
                dao.delete(entity.id)
            },
        ).requireAccepted()
    }
}
