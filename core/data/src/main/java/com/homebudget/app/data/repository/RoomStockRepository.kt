package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.CategoryEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.ItemAliasEntity
import com.homebudget.app.data.db.NotStockNameEntity
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.StockEventEntity
import com.homebudget.app.data.db.StockPurchaseRow
import com.homebudget.app.data.db.StockUseEntity
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.ForecastRules
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.LineMatch
import com.homebudget.app.domain.inventory.MatchContext
import com.homebudget.app.domain.inventory.MatchItem
import com.homebudget.app.domain.inventory.MatchLine
import com.homebudget.app.domain.inventory.MatchReason
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.OutOfStockToken
import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.RecordedStockRules
import com.homebudget.app.domain.inventory.StockActivity
import com.homebudget.app.domain.inventory.StockActivityKind
import com.homebudget.app.domain.inventory.StockEvent
import com.homebudget.app.domain.inventory.StockEventKind
import com.homebudget.app.domain.inventory.StockEventToken
import com.homebudget.app.domain.inventory.StockHistory
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockItemRef
import com.homebudget.app.domain.inventory.StockItemSettings
import com.homebudget.app.domain.inventory.StockLineInput
import com.homebudget.app.domain.inventory.StockListEntry
import com.homebudget.app.domain.inventory.StockListRules
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockMatching
import com.homebudget.app.domain.inventory.StockPurchase
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockRow
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockSuggestion
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.TrackedCategory
import com.homebudget.app.domain.inventory.UnitConversion
import com.homebudget.app.domain.inventory.UseRate
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.report.ItemNameKey
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.ShoppingRules
import com.homebudget.app.domain.shopping.TickedSuggestion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.IdentityHashMap
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val STOCK_ITEM_ENTITY = "stock_item"
private const val STOCK_LIST_ENTITY = "shopping_item"

private const val ITEM_GONE = "This stock item is no longer available."
private const val ITEM_MERGED = "This item was merged into another one."
private const val STOCK_UNDO_GONE = "Undo is no longer available."
private const val STOCK_NAME_TAKEN = "Another stock item already has this name."

/** The stock records of one space, as read together. */
private class StockRecords(
    val items: List<InventoryItemEntity>,
    val uses: List<StockUseEntity>,
    val events: List<StockEventEntity>,
    val purchases: List<StockPurchaseRow>,
) {
    /** The item and the items merged into it: their purchases and events count as its own. */
    fun group(item: InventoryItemEntity): Set<Long> =
        items.filter { it.mergedInto == item.id }.mapTo(hashSetOf(item.id)) { it.id }
}

private class StockScreenData(
    val records: StockRecords,
    val categories: Map<Long, Category>,
    val listed: List<ShoppingItemEntity>,
)

/** One item worked out at [now]. */
private class StockReading(
    val item: InventoryItemEntity,
    val history: StockHistory,
    val sources: IdentityHashMap<StockPurchase, PurchaseSource>,
    val now: LocalDateTime,
) {
    val recorded = RecordedStockRules.recorded(history, now)
    val forecast = ForecastRules.forecast(history, now, item.lowStockMilli)
    val status: StockStatus = StockListRules.status(recorded.milli, forecast.estimateMilli, item.lowStockMilli)
    val lastCount: StockEvent? = history.events.filter { it.kind == StockEventKind.COUNT }
        .maxWithOrNull(compareBy<StockEvent> { it.at.truncatedTo(ChronoUnit.MINUTES) }.thenBy { it.sequence })
    val use: UseRate? = history.uses.sortedBy { it.from }
        .let { uses -> uses.lastOrNull { !it.from.isAfter(now.toLocalDate()) } ?: uses.firstOrNull() }
    /** A use is saved, also a 0 ("Not used regularly"). */
    val hasUse: Boolean = use != null
    private val isUsed: Boolean = (use?.quantity?.milli ?: 0L) > 0L

    /** Today's estimate; the recorded stock when there is no use. */
    val shown: Long? = forecast.estimateMilli

    /** A count of today with nothing used since is shown as it is, not as an estimate. */
    val estimated: Boolean = shown != null &&
        !(lastCount?.at?.toLocalDate() == now.toLocalDate() && shown == recorded.milli) &&
        (isUsed || shown != recorded.milli)
    val mayHaveRunOut: Boolean = shown == 0L && (recorded.milli ?: 0L) > 0L
    fun suggestion() = ForecastRules.suggestion(history, now, item.lowStockMilli, item.keepDays)
}

@Singleton
// REVIEW: stock records follow the space of their item and are derived from purchases.
class RoomStockRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider,
    private val todayProvider: TodayProvider,
    private val settingsRepository: SettingsRepository,
) : StockRepository {
    private val dao get() = db.stockDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    // ---- reading ----

    private fun observeData(): Flow<StockScreenData> = spaceProvider.current.flatMapLatest { space ->
        val private = space == Space.PRIVATE
        val records = combine(
            dao.observeItemsInSpace(private),
            dao.observeUseInSpace(private),
            dao.observeEventsInSpace(private),
            dao.observePurchases(private),
        ) { items, uses, events, purchases -> StockRecords(items, uses, events, purchases) }
        combine(
            records,
            db.categoryDao().observeAll(),
            db.shoppingDao().observeInSpace(private),
            todayProvider.today,
        ) { stock, categories, listed, _ -> StockScreenData(stock, categoryMap(categories), listed) }
    }

    private fun categoryMap(rows: List<CategoryEntity>): Map<Long, Category> =
        rows.associate { it.id to it.toDomain() }

    /** A stock item without a category is treated as tracked. */
    private fun itemTracked(item: InventoryItemEntity, categories: Map<Long, Category>): Boolean =
        item.categoryId == null || StockMatching.isTracked(item.categoryId, categories)

    private fun reading(item: InventoryItemEntity, records: StockRecords): StockReading {
        val group = records.group(item)
        val events = records.events.filter { it.itemId in group }.map {
            StockEvent(it.kind, Quantity(it.quantityMilli, it.unit), FloatingTime.fromStored(it.at), it.id)
        }
        val sources = IdentityHashMap<StockPurchase, PurchaseSource>()
        val purchases = records.purchases.filter { it.itemId in group }.map { row ->
            val packMilli = row.packMilli
            val packUnit = row.packUnit
            val purchase = StockPurchase(
                quantityMilli = row.quantityMilli,
                unit = LineQuantity.unitOf(row.unit),
                pack = if (packMilli != null && packUnit != null) PackSize(packMilli, packUnit) else null,
                at = FloatingTime.fromStored(row.at),
            )
            val transactionId = row.transactionId
            sources[purchase] = if (transactionId != null) {
                PurchaseSource.Expense(transactionId)
            } else {
                PurchaseSource.Bill(checkNotNull(row.billId))
            }
            purchase
        }
        // Only the item's own use: after a merge the old item's rows are not read.
        val uses = records.uses.filter { it.itemId == item.id }.map {
            UseRate(FloatingTime.fromStored(it.fromDate).toLocalDate(), Quantity(it.quantityMilli, it.unit), it.days)
        }
        val history = StockHistory(item.unit, events, purchases, uses)
        return StockReading(item, history, sources, LocalDateTime.now(clock))
    }

    private fun listUid(item: InventoryItemEntity, listed: List<ShoppingItemEntity>): String? =
        listed.firstOrNull { it.stockItemId == item.id }?.uid

    private fun listPriority(item: InventoryItemEntity, listed: List<ShoppingItemEntity>) =
        listed.firstOrNull { it.stockItemId == item.id }?.priority

    private fun visibleReadings(data: StockScreenData): List<StockReading> =
        data.records.items.filter { it.active && it.mergedInto == null }.map { reading(it, data.records) }

    override fun observeStock(): Flow<List<StockRow>> = observeData().map { data ->
        visibleReadings(data).map { r ->
            val item = r.item
            StockRow(
                entry = StockListEntry(
                    item.uid, item.name, item.unit, r.shown, r.status, listPriority(item, data.listed),
                ),
                categoryId = item.categoryId,
                estimated = r.estimated,
                lastsDays = r.forecast.lastsDays,
                hasUse = r.hasUse,
                checkQuantity = r.recorded.checkQuantity,
                mayHaveRunOut = r.mayHaveRunOut,
                onListUid = listUid(item, data.listed),
            )
        }
    }

    override fun observeSuggestions(): Flow<List<StockSuggestion>> = observeData().map { data ->
        visibleReadings(data)
            .filter { r ->
                itemTracked(r.item, data.categories) && listUid(r.item, data.listed) == null &&
                    ForecastRules.isSuggested(r.history, r.now, r.item.lowStockMilli)
            }
            .map { r ->
                val item = r.item
                StockSuggestion(
                    uid = item.uid,
                    name = item.name,
                    unit = item.unit,
                    categoryId = item.categoryId,
                    shownMilli = r.shown,
                    estimated = r.estimated,
                    lowStockMilli = item.lowStockMilli,
                    lastsDays = r.forecast.lastsDays,
                    hasUse = r.hasUse,
                    buyBy = r.forecast.buyBy,
                    suggestion = r.suggestion(),
                )
            }
            .sortedWith(
                compareBy<StockSuggestion> { it.buyBy ?: LocalDate.MAX }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.uid },
            )
    }

    override fun observeItem(uid: String): Flow<StockItemDetails?> = observeData().map { data ->
        val item = data.records.items.firstOrNull { it.uid == uid && it.mergedInto == null }
        item?.let { details(reading(it, data.records), data) }
    }

    private fun details(r: StockReading, data: StockScreenData): StockItemDetails {
        val item = r.item
        val packMilli = item.packMilli
        val packUnit = item.packUnit
        val unreadable = r.recorded.sinceCount.lastOrNull { convertPurchase(it, item.unit) == null }
        return StockItemDetails(
            ref = StockItemRef(item.uid, item.name, item.unit),
            categoryId = item.categoryId,
            verified = item.verified,
            archived = !item.active,
            tracked = itemTracked(item, data.categories),
            status = r.status,
            recorded = r.recorded,
            forecast = r.forecast,
            suggestion = r.suggestion(),
            lastCountedAt = r.lastCount?.at,
            use = r.use,
            settings = StockItemSettings(
                unit = item.unit,
                categoryId = item.categoryId,
                pack = if (packMilli != null && packUnit != null) PackSize(packMilli, packUnit) else null,
                lowStockMilli = item.lowStockMilli,
                keepDays = item.keepDays,
                note = item.note,
            ),
            sinceCount = activities(r),
            checkPurchase = unreadable?.let { r.sources[it] },
            onListUid = listUid(item, data.listed),
        )
    }

    private fun convertPurchase(purchase: StockPurchase, unit: StockUnit): Long? =
        purchase.quantityMilli?.let { UnitConversion.convert(it, purchase.unit, purchase.pack, unit) }

    /** Purchases since the count, those still coming, and what was wasted or returned since, oldest first. */
    private fun activities(r: StockReading): List<StockActivity> {
        fun bought(kind: StockActivityKind, p: StockPurchase) =
            StockActivity(kind, p.at, p.quantityMilli, p.unit, r.sources[p])
        val count = r.lastCount
        val countAt = count?.at?.truncatedTo(ChronoUnit.MINUTES)
        val firstPurchaseAt = r.recorded.sinceCount
            .filter { convertPurchase(it, r.item.unit) != null }
            .minOfOrNull { it.at.truncatedTo(ChronoUnit.MINUTES) }
        // The same events RecordedStockRules applies.
        val removed = r.history.events.filter { event ->
            if (event.kind == StockEventKind.COUNT) return@filter false
            val at = event.at.truncatedTo(ChronoUnit.MINUTES)
            if (count != null && countAt != null) {
                at > countAt || (at == countAt && event.sequence > count.sequence)
            } else {
                firstPurchaseAt != null && at >= firstPurchaseAt
            }
        }.map {
            val kind = if (it.kind == StockEventKind.WASTED) StockActivityKind.WASTED else StockActivityKind.RETURNED
            StockActivity(kind, it.at, it.quantity.milli, it.quantity.unit, null)
        }
        val purchases = r.recorded.sinceCount.map { bought(StockActivityKind.BOUGHT, it) } +
            r.recorded.coming.map { bought(StockActivityKind.COMING, it) }
        return (purchases + removed).sortedBy { it.at }
    }

    override suspend fun mergeCandidates(uid: String): List<StockItemRef> = db.withTransaction {
        val private = privateSpace
        val item = requireItem(uid, private)
        itemsOf(private)
            .filter { it.id != item.id && it.active && it.mergedInto == null && sameFamily(it.unit, item.unit) }
            .sortedWith(compareBy<InventoryItemEntity, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.uid })
            .map { StockItemRef(it.uid, it.name, it.unit) }
    }

    // ---- common checks and writes ----

    internal suspend fun itemsOf(private: Boolean): List<InventoryItemEntity> =
        dao.getAllItems().filter { it.isPrivate == private }

    /** What [StockMatching] reads of one space. */
    internal suspend fun matchContext(
        private: Boolean,
        items: List<InventoryItemEntity>,
        householdStock: Boolean,
        refund: Boolean,
        reason: MatchReason,
    ): MatchContext {
        val byId = items.associateBy { it.id }
        return MatchContext(
            items = items.map {
                MatchItem(it.uid, it.nameKey, it.unit, !it.active, it.mergedInto?.let(byId::get)?.uid)
            },
            aliases = aliasesOf(private).mapNotNull { a -> byId[a.itemId]?.let { a.key to it.uid } }.toMap(),
            notStockKeys = notStockKeysOf(private),
            householdStock = householdStock,
            refund = refund,
            reason = reason,
        )
    }

    private suspend fun aliasesOf(private: Boolean): List<ItemAliasEntity> =
        dao.getAllAliases().filter { it.isPrivate == private }

    private suspend fun notStockKeysOf(private: Boolean): Set<String> =
        dao.getAllNotStockNames().filter { it.isPrivate == private }.mapTo(HashSet()) { it.key }

    private suspend fun listedOf(private: Boolean): List<ShoppingItemEntity> =
        db.shoppingDao().getAll().filter { it.isPrivate == private }

    private suspend fun recordsOf(private: Boolean) = StockRecords(
        items = itemsOf(private),
        uses = dao.getAllUse().filter { it.isPrivate == private },
        events = dao.getAllEvents().filter { it.isPrivate == private },
        purchases = dao.getPurchases(private),
    )

    private suspend fun requireItem(uid: String, private: Boolean): InventoryItemEntity =
        dao.getItemByUid(uid)?.takeIf { it.isPrivate == private } ?: throw IntegrityException(ITEM_GONE)

    private suspend fun requireMain(uid: String, private: Boolean): InventoryItemEntity =
        requireItem(uid, private).also { if (it.mergedInto != null) throw IntegrityException(ITEM_MERGED) }

    /** Refuses before anything is written; only the Admin changes shared stock in a family. */
    private suspend fun <T> change(block: suspend (private: Boolean) -> T): T = db.withTransaction {
        val private = privateSpace
        val identity = writer.currentIdentity()
        if (!private && identity.appMode == AppMode.SHARED && identity.role != FamilyRole.ADMIN) {
            throw IntegrityException(
                if (identity.role == FamilyRole.READ_ONLY) {
                    "Read-only family members cannot change shared entries."
                } else {
                    "Only the Family Admin can change shared stock."
                },
            )
        }
        block(private)
    }

    internal suspend fun insertItem(item: InventoryItemEntity, kind: String = "ADD", bulkId: String? = null): Long {
        var id = 0L
        val change = writer.change(STOCK_ITEM_ENTITY, item.uid, item.isPrivate, kind, item) { id = dao.insertItem(item) }
        writer.apply(change.copy(event = change.event.copy(bulkId = bulkId))).requireAccepted()
        return id
    }

    internal fun now(): Long = clock.millis()

    internal suspend fun updateItem(item: InventoryItemEntity) {
        val updated = item.copy(updatedAt = clock.millis())
        writer.apply(
            writer.change(STOCK_ITEM_ENTITY, updated.uid, updated.isPrivate, "EDIT", updated) { dao.updateItem(updated) },
        ).requireAccepted()
    }

    private suspend fun updateListed(entry: ShoppingItemEntity) {
        val updated = entry.copy(updatedAt = clock.millis())
        writer.apply(
            writer.change(STOCK_LIST_ENTITY, updated.uid, updated.isPrivate, "EDIT", updated) {
                db.shoppingDao().update(updated)
            },
        ).requireAccepted()
    }

    private fun sameFamily(a: StockUnit, b: StockUnit) = LineQuantity.family(a) == LineQuantity.family(b)

    private fun checkAmount(milli: Long, unit: StockUnit, least: Long = 0L) {
        if (milli < least) throw IntegrityException("Enter a quantity above 0.")
        if (milli > InventoryRules.MAX_QUANTITY_MILLI) throw IntegrityException("Quantity is too large.")
        if (unit.decimals == 0 && milli % 1000 != 0L) throw IntegrityException("${unit.label} needs a whole number.")
    }

    private fun checkQuantity(amount: Quantity, itemUnit: StockUnit, least: Long = 0L) {
        if (!sameFamily(amount.unit, itemUnit)) throw IntegrityException("Choose a unit that matches the item's unit.")
        checkAmount(amount.milli, amount.unit, least)
    }

    private fun checkName(name: String): Pair<String, String> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw IntegrityException("Enter a name.")
        if (trimmed.length > StockMatching.MAX_ITEM_NAME) {
            throw IntegrityException("Name must be at most ${StockMatching.MAX_ITEM_NAME} characters.")
        }
        val key = ItemNameKey.of(trimmed)
        if (key.isEmpty()) throw IntegrityException("Enter a name with letters.")
        return trimmed to key
    }

    private suspend fun checkCategory(categoryId: Long?) {
        if (categoryId == null) return
        val category = db.categoryDao().getById(categoryId)
        if (category == null || category.kind != CategoryKind.EXPENSE) {
            throw IntegrityException("Choose an expense category.")
        }
    }

    private fun minuteNow(): Long = FloatingTime.toStored(LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES))

    private suspend fun addEvent(item: InventoryItemEntity, kind: StockEventKind, amount: Quantity): String {
        val event = StockEventEntity(
            itemId = item.id,
            kind = kind,
            quantityMilli = amount.milli,
            unit = amount.unit,
            at = minuteNow(),
            isPrivate = item.isPrivate,
        )
        dao.insertEvents(listOf(event))
        return event.uid
    }

    /** The item an alias or a name belongs to, merged items followed to their main item. */
    private fun itemNamed(
        key: String,
        items: List<InventoryItemEntity>,
        aliases: List<ItemAliasEntity>,
    ): InventoryItemEntity? {
        val byId = items.associateBy { it.id }
        var item = aliases.firstOrNull { it.key == key }?.let { byId[it.itemId] }
            ?: items.firstOrNull { it.nameKey == key }
            ?: return null
        val seen = HashSet<Long>()
        while (seen.add(item.id)) {
            item = item.mergedInto?.let(byId::get) ?: break
        }
        return item
    }

    // ---- item actions ----

    override suspend fun addItem(item: NewStockItem): AddStockResult = change<AddStockResult> { private ->
        val (name, key) = checkName(item.name)
        val items = itemsOf(private)
        val aliases = aliasesOf(private)
        val existing = itemNamed(key, items, aliases)
        val marked = notStockKeysOf(private)
        if (existing != null) {
            takeBack(existing, key, aliases, marked, private)
            return@change AddStockResult.Existing(existing.uid)
        }
        checkAmount(item.quantityMilli, item.unit)
        checkCategory(item.categoryId)
        if (key in marked) dao.deleteNotStockName(key, private)
        val now = clock.millis()
        val entity = InventoryItemEntity(
            name = name,
            nameKey = key,
            unit = item.unit,
            categoryId = item.categoryId,
            verified = true,
            isPrivate = private,
            createdAt = now,
            updatedAt = now,
        )
        val id = insertItem(entity)
        addEvent(entity.copy(id = id), StockEventKind.COUNT, Quantity(item.quantityMilli, item.unit))
        AddStockResult.Added(entity.uid, itemTracked(entity, categoryMap(db.categoryDao().getAll())))
    }

    override suspend fun takeBackNotStock(name: String): String? = change<String?> { private ->
        // The name is cut as line matching cuts it, so a long line name finds its item.
        val key = ItemNameKey.of(StockMatching.itemName(name))
        if (key.isEmpty()) return@change null
        val aliases = aliasesOf(private)
        val item = itemNamed(key, itemsOf(private), aliases) ?: return@change null
        takeBack(item, key, aliases, notStockKeysOf(private), private)
        item.uid
    }

    /** [item] was found by [key]: its names lose their marks, and an archived one is active again. */
    private suspend fun takeBack(
        item: InventoryItemEntity,
        key: String,
        aliases: List<ItemAliasEntity>,
        marked: Set<String>,
        private: Boolean,
    ) {
        val names = listOf(item.nameKey) + aliases.filter { it.itemId == item.id }.map { it.key }
        // Taking back "Not a stock item": every name of the item loses its mark.
        if (key in marked || names.any { it in marked }) {
            names.forEach { dao.deleteNotStockName(it, private) }
            dao.deleteNotStockName(key, private)
        }
        // An archived item goes back on the Stock list, records kept and no new count.
        if (!item.active) updateItem(item.copy(active = true))
    }

    override suspend fun saveSettings(uid: String, settings: StockItemSettings) = change<Unit> { private ->
        val item = requireMain(uid, private)
        if (settings.categoryId != item.categoryId) checkCategory(settings.categoryId)
        var low = settings.lowStockMilli
        if (settings.unit != item.unit) {
            if (!sameFamily(settings.unit, item.unit)) {
                if (hasHistory(item, private)) {
                    throw IntegrityException("This item has records, so its unit can only change to a similar unit.")
                }
                // A level in one kind of unit means nothing in another.
                low = 0
            } else if (low == item.lowStockMilli) {
                // The level wasn't retyped: it keeps its meaning in the new unit.
                low = UnitConversion.convert(low, item.unit, null, settings.unit)
                    ?: throw IntegrityException("Enter the low stock level in the new unit.")
            }
        }
        checkAmount(low, settings.unit)
        val pack = settings.pack
        if (pack != null) {
            if (pack.unit == StockUnit.PACK) throw IntegrityException("Choose a unit for the pack size.")
            checkAmount(pack.milli, pack.unit, least = 1L)
        }
        if (settings.keepDays != null && settings.keepDays !in 1..ForecastRules.MAX_DAYS) {
            throw IntegrityException("Enter from 1 to ${ForecastRules.MAX_DAYS} days.")
        }
        val note = settings.note.trim()
        if (note.length > InventoryRules.MAX_NOTE) {
            throw IntegrityException("Note must be at most ${InventoryRules.MAX_NOTE} characters.")
        }
        updateItem(
            item.copy(
                unit = settings.unit,
                categoryId = settings.categoryId,
                packMilli = pack?.milli,
                packUnit = pack?.unit,
                lowStockMilli = low,
                keepDays = settings.keepDays,
                note = note,
            ),
        )
    }

    private suspend fun hasHistory(item: InventoryItemEntity, private: Boolean): Boolean =
        itemsOf(private).any { it.mergedInto == item.id } ||
            dao.countLinesForItem(item.id) > 0 ||
            dao.getAllEvents().any { it.itemId == item.id } ||
            dao.getAllUse().any { it.itemId == item.id }

    override suspend fun rename(uid: String, name: String) = change<Unit> { private ->
        val item = requireMain(uid, private)
        val (newName, newKey) = checkName(name)
        if (newKey == item.nameKey) {
            updateItem(item.copy(name = newName))
            return@change
        }
        val items = itemsOf(private)
        val aliases = aliasesOf(private)
        val merged = items.firstOrNull { it.nameKey == newKey && it.mergedInto == item.id }
        if (items.any { it.id != item.id && it.id != merged?.id && it.nameKey == newKey } ||
            aliases.any { it.key == newKey && it.itemId != item.id }
        ) {
            throw IntegrityException(STOCK_NAME_TAKEN)
        }
        aliases.filter { it.key == newKey }.forEach { dao.deleteAlias(it.id) }
        if (aliases.none { it.key == item.nameKey }) {
            dao.insertAliases(listOf(ItemAliasEntity(key = item.nameKey, itemId = item.id, isPrivate = private)))
        }
        dao.deleteNotStockName(newKey, private)
        if (merged == null) {
            updateItem(item.copy(name = newName, nameKey = newKey))
        } else {
            // A name key is unique in a space, so the merged item takes the old name in exchange.
            dao.updateItem(merged.copy(nameKey = "~${merged.uid}"))
            updateItem(item.copy(name = newName, nameKey = newKey))
            updateItem(merged.copy(name = item.name, nameKey = item.nameKey))
        }
    }

    override suspend fun setStock(uid: String, amount: Quantity): StockEventToken = change { private ->
        val item = requireMain(uid, private)
        checkQuantity(amount, item.unit)
        StockEventToken(addEvent(item, StockEventKind.COUNT, amount))
    }

    private suspend fun requireCount(eventUid: String, private: Boolean): StockEventEntity =
        dao.getAllEvents().firstOrNull {
            it.uid == eventUid && it.isPrivate == private && it.kind == StockEventKind.COUNT
        } ?: throw IntegrityException(STOCK_UNDO_GONE)

    override suspend fun removeCount(token: StockEventToken) = change<Unit> { private ->
        dao.deleteEvent(requireCount(token.eventUid, private).id)
    }

    override suspend fun recordWasted(uid: String, amount: Quantity) =
        takeOff(uid, StockEventKind.WASTED, amount)

    override suspend fun recordReturned(uid: String, amount: Quantity) =
        takeOff(uid, StockEventKind.RETURNED, amount)

    private suspend fun takeOff(uid: String, kind: StockEventKind, amount: Quantity) = change<Unit> { private ->
        val item = requireMain(uid, private)
        checkQuantity(amount, item.unit, least = 1L)
        val recorded = reading(item, recordsOf(private)).recorded.milli
            ?: throw IntegrityException("Set stock first.")
        val inItemUnit = UnitConversion.convert(amount.milli, amount.unit, null, item.unit)
            ?: throw IntegrityException("This quantity can't be expressed in the item's unit.")
        if (inItemUnit > recorded) throw IntegrityException("That is more than the recorded stock.")
        addEvent(item, kind, amount)
        Unit
    }

    override suspend fun setUse(uid: String, quantity: Quantity, days: Int) = change<Unit> { private ->
        val item = requireMain(uid, private)
        checkQuantity(quantity, item.unit)
        // A quantity of 0 is "Not used regularly".
        if (days !in 1..ForecastRules.MAX_DAYS) {
            throw IntegrityException("Enter from 1 to ${ForecastRules.MAX_DAYS} days.")
        }
        val today = FloatingTime.toStored(LocalDate.now(clock).atStartOfDay())
        val stored = dao.getAllUse().firstOrNull { it.itemId == item.id && it.fromDate == today }
        val row = StockUseEntity(
            id = stored?.id ?: 0,
            itemId = item.id,
            fromDate = today,
            quantityMilli = quantity.milli,
            unit = quantity.unit,
            days = days,
            isPrivate = private,
        )
        if (stored == null) dao.insertUse(listOf(row)) else dao.updateUse(row)
    }

    override suspend fun markOutOfStock(uid: String): OutOfStockToken = change { private ->
        val item = requireMain(uid, private)
        val eventUid = addEvent(item, StockEventKind.COUNT, Quantity(0, item.unit))
        val uidsById = itemsOf(private).associate { it.id to it.uid }
        val entries = listedOf(private).map {
            ShoppingEntry(
                uid = it.uid,
                name = it.name,
                quantityMilli = it.quantityMilli,
                unit = it.unit,
                priority = it.priority,
                buyBy = it.buyBy?.let { day -> FloatingTime.fromStored(day).toLocalDate() },
                stockItemUid = it.stockItemId?.let(uidsById::get),
                groupId = it.categoryId,
            )
        }
        val ticked = TickedSuggestion(
            uid = UUID.randomUUID().toString(),
            name = item.name,
            quantityMilli = null,
            unit = null,
            groupId = item.categoryId,
            stockItemUid = item.uid,
            buyBy = null,
        )
        val added = ShoppingRules.addSuggestions(entries, listOf(ticked)).added.singleOrNull()
        if (added != null) {
            val now = clock.millis()
            val row = ShoppingItemEntity(
                uid = added.uid,
                name = added.name,
                priority = added.priority,
                categoryId = added.groupId,
                stockItemId = item.id,
                isPrivate = private,
                createdAt = now,
                updatedAt = now,
            )
            writer.apply(
                writer.change(STOCK_LIST_ENTITY, row.uid, private, "ADD", row) { db.shoppingDao().insert(row) },
            ).requireAccepted()
        }
        OutOfStockToken(eventUid, added?.uid)
    }

    override suspend fun undoOutOfStock(token: OutOfStockToken) = change<Unit> { private ->
        val event = requireCount(token.eventUid, private)
        dao.deleteEvent(event.id)
        val row = token.addedListUid?.let { db.shoppingDao().getByUid(it) }?.takeIf { it.isPrivate == private }
            ?: return@change
        val item = dao.getItemById(event.itemId) ?: return@change
        val unchanged = row.updatedAt == row.createdAt && row.name == item.name && row.stockItemId == item.id &&
            row.categoryId == item.categoryId && row.quantityMilli == null && row.unit == null && row.buyBy == null &&
            row.priority == ShoppingPriority.NEEDED
        if (unchanged) {
            writer.apply(
                writer.change(STOCK_LIST_ENTITY, row.uid, private, "DELETE", row, deleted = true) {
                    db.shoppingDao().delete(row.id)
                },
            ).requireAccepted()
        }
    }

    override suspend fun verify(uid: String) = change<Unit> { private ->
        val item = requireMain(uid, private)
        if (!item.verified) updateItem(item.copy(verified = true))
    }

    override suspend fun bothCounted(uid: String, targetUid: String): Boolean = db.withTransaction {
        val private = privateSpace
        val item = requireItem(uid, private)
        val target = requireItem(targetUid, private)
        val records = recordsOf(private)
        listOf(item, target).all { one ->
            val group = records.group(one)
            records.events.any { it.itemId in group && it.kind == StockEventKind.COUNT }
        }
    }

    override suspend fun mergeInto(uid: String, targetUid: String, countNow: Quantity?) = change<Unit> { private ->
        val source = requireMain(uid, private)
        val target = requireMain(targetUid, private)
        if (source.id == target.id) throw IntegrityException("Choose a different item.")
        if (!target.active) throw IntegrityException("That item is archived. Choose an item on the Stock list.")
        if (!sameFamily(source.unit, target.unit)) {
            throw IntegrityException("These items use units that can't be combined.")
        }
        countNow?.let { checkQuantity(it, target.unit) }
        val items = itemsOf(private)
        val aliases = aliasesOf(private)
        updateItem(source.copy(mergedInto = target.id))
        items.filter { it.mergedInto == source.id }.forEach { updateItem(it.copy(mergedInto = target.id)) }

        aliases.filter { it.itemId == source.id }.forEach { dao.updateAlias(it.copy(itemId = target.id)) }
        val old = aliases.firstOrNull { it.key == source.nameKey }
        if (old == null) {
            dao.insertAliases(listOf(ItemAliasEntity(key = source.nameKey, itemId = target.id, isPrivate = private)))
        } else {
            dao.updateAlias(old.copy(itemId = target.id))
        }
        // The old names now belong to the main item, so "Not a stock item" no longer applies to them.
        (aliases.filter { it.itemId == source.id }.map { it.key } + source.nameKey)
            .forEach { dao.deleteNotStockName(it, private) }

        if (countNow != null) addEvent(target, StockEventKind.COUNT, countNow)

        // Both listed: the old item's entry loses its link. Only the old one listed: it moves to the main item.
        val listed = listedOf(private)
        listed.firstOrNull { it.stockItemId == source.id }?.let { entry ->
            val link = if (listed.any { it.stockItemId == target.id }) null else target.id
            updateListed(entry.copy(stockItemId = link))
        }

        val uses = dao.getAllUse()
        if (uses.none { it.itemId == target.id }) {
            val copies = uses.filter { it.itemId == source.id }.map { it.copy(id = 0, itemId = target.id) }
            if (copies.isNotEmpty()) dao.insertUse(copies)
        }
    }

    override suspend fun notAStockItem(uid: String) = change<Unit> { private ->
        val item = requireMain(uid, private)
        val marked = notStockKeysOf(private)
        val names = (listOf(item.nameKey) + aliasesOf(private).filter { it.itemId == item.id }.map { it.key })
            .distinct()
            .filter { it !in marked }
        dao.insertNotStockNames(names.map { NotStockNameEntity(key = it, isPrivate = private) })
        val referenced = dao.countLinesForItem(item.id) > 0 ||
            dao.getAllEvents().any { it.itemId == item.id } ||
            itemsOf(private).any { it.mergedInto == item.id }
        if (referenced) {
            if (item.active) updateItem(item.copy(active = false))
        } else {
            listedOf(private).filter { it.stockItemId == item.id }.forEach { updateListed(it.copy(stockItemId = null)) }
            writer.apply(
                writer.change(STOCK_ITEM_ENTITY, item.uid, private, "DELETE", item, deleted = true) {
                    dao.deleteItem(item.id)
                },
            ).requireAccepted()
        }
    }

    override suspend fun archive(uid: String) = setActive(uid, false)

    override suspend fun unarchive(uid: String) = setActive(uid, true)

    private suspend fun setActive(uid: String, active: Boolean) = change<Unit> { private ->
        val item = requireMain(uid, private)
        if (item.active != active) updateItem(item.copy(active = active))
    }

    // ---- tracking ----

    override fun observeTracking(): Flow<List<TrackedCategory>> = db.categoryDao().observeAll().map { rows ->
        val shown = rows.filter { it.kind == CategoryKind.EXPENSE && it.active }
            .sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val all = categoryMap(rows)
        fun tracked(row: CategoryEntity, groups: List<TrackedCategory>) = TrackedCategory(
            categoryId = row.id,
            name = row.name,
            iconKey = row.iconKey,
            colorArgb = row.colorArgb,
            track = row.trackStock,
            effective = StockMatching.isTracked(row.id, all),
            groups = groups,
        )
        shown.filter { it.parentId == null }.map { main ->
            tracked(main, shown.filter { it.parentId == main.id }.map { tracked(it, emptyList()) })
        }
    }

    override suspend fun setTracking(categoryId: Long, track: Boolean?) = db.withTransaction {
        val category = db.categoryDao().getById(categoryId)
        if (category == null || category.kind != CategoryKind.EXPENSE) {
            throw IntegrityException("Choose an expense category.")
        }
        if (category.parentId == null && track == null) {
            throw IntegrityException("Turn tracking on or off for this category.")
        }
        val updated = category.copy(trackStock = track, updatedAt = clock.millis())
        // Categories are shared and only the Admin changes them; the writer checks both.
        writer.apply(
            writer.change("category", updated.uid, false, "EDIT", updated) { db.categoryDao().update(updated) },
        ).requireAccepted()
    }

    // ---- line mark ----

    override suspend fun preview(lines: List<StockLineInput>, approvedBill: Boolean): List<StockMark?> {
        if (!settingsRepository.settings.first().householdStock) return lines.map { null }
        return db.withTransaction {
            val private = privateSpace
            val items = itemsOf(private)
            val byId = items.associateBy { it.id }
            val byUid = items.associateBy { it.uid }
            val categories = categoryMap(db.categoryDao().getAll())
            val tracked = lines.map { StockMatching.isTracked(it.categoryId, categories) }
            // A bill edit with nothing ticked. No count dates: an asked and a covered line both have no link.
            val reason = if (approvedBill) MatchReason.BILL_EDIT else MatchReason.EDIT
            val matches = StockMatching.match(
                lines.mapIndexed { i, line ->
                    MatchLine(
                        line.name, line.categoryId, line.unit, line.link, line.systemAdded, tracked[i], line.saved,
                    )
                },
                matchContext(private, items, householdStock = true, refund = false, reason = reason),
            )
            lines.mapIndexed { i, line ->
                // No mark on an untracked, unnamed or app-added line, whatever link it keeps.
                if (!tracked[i] || line.systemAdded || ItemNameKey.of(line.name).isEmpty()) {
                    null
                } else {
                    mark(line, matches[i], byUid, byId)
                }
            }
        }
    }

    override suspend fun markedNotStock(names: List<String>): Set<String> = db.withTransaction {
        val marked = notStockKeysOf(privateSpace)
        // Cut as line matching cuts it, so a long line name finds its mark.
        names.filterTo(LinkedHashSet()) { ItemNameKey.of(StockMatching.itemName(it)) in marked }
    }

    private fun mark(
        line: StockLineInput,
        match: LineMatch,
        byUid: Map<String, InventoryItemEntity>,
        byId: Map<Long, InventoryItemEntity>,
    ): StockMark? {
        fun unreadable(unit: StockUnit): Boolean = line.quantityMilli
            ?.let { UnitConversion.convert(it, line.unit, line.pack, unit) } == null
        val uid = when (match) {
            is LineMatch.Keep -> match.link.itemUid
            is LineMatch.Link -> match.itemUid
            is LineMatch.NewItem -> return StockMark(null, null, unreadable(match.unit))
            LineMatch.NoLink -> null
        }
        var item = uid?.let(byUid::get) ?: return null
        item = item.mergedInto?.let(byId::get) ?: item
        return StockMark(item.uid, item.name, unreadable(item.unit))
    }
}
