package com.homebudget.app.ui.household

import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.Forecast
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.OutOfStockToken
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.RecordedStock
import com.homebudget.app.domain.inventory.StockEventToken
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockItemRef
import com.homebudget.app.domain.inventory.StockItemSettings
import com.homebudget.app.domain.inventory.StockLineInput
import com.homebudget.app.domain.inventory.StockListEntry
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockRow
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockSuggestion
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.Suggestion
import com.homebudget.app.domain.inventory.TrackedCategory
import com.homebudget.app.domain.inventory.UseRate
import com.homebudget.app.domain.shopping.DeletedShoppingItem
import com.homebudget.app.domain.shopping.ExpensePrefill
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ListUpdate
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.domain.shopping.ShoppingRules
import com.homebudget.app.domain.shopping.SuggestionAdd
import com.homebudget.app.domain.shopping.TickedSuggestion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.LocalDateTime

// Made-up data and in-memory repositories for the stock and shopping view model tests.

class TestSpace(start: Space = Space.SHARED) : SpaceProvider {
    override val current = MutableStateFlow(start)
}

/** What the two fakes share: a refusal, a gate that holds a write open, and a read that fails. */
abstract class FakeWrites {
    /** Every write is refused with this message. */
    var refusal: String? = null

    /** Writes wait here until it is completed. */
    var gate: CompletableDeferred<Unit>? = null

    /** While true every read fails, also one that is already open. */
    var failReads: Boolean
        get() = failing.value
        set(value) {
            failing.value = value
        }
    private val failing = MutableStateFlow(false)

    /** One line per write that went through, in order. */
    val calls = mutableListOf<String>()

    protected suspend fun write(call: String) {
        gate?.await()
        refusal?.let { throw IntegrityException(it) }
        calls += call
    }

    protected fun <T> read(source: Flow<T>): Flow<T> = combine(source, failing) { value, fails ->
        check(!fails) { "made-up read failure" }
        value
    }
}

class FakeShoppingRepository : FakeWrites(), ShoppingRepository {
    val list = MutableStateFlow<List<ShoppingEntry>>(emptyList())
    val saved = mutableListOf<ShoppingEntry>()
    val ticked = mutableListOf<List<TickedSuggestion>>()
    var alreadyListed = 0

    override fun observeList(): Flow<List<ShoppingEntry>> = read(list.map { ShoppingRules.ordered(it) })

    override suspend fun get(uid: String): ShoppingEntry? {
        check(!failReads) { "made-up read failure" }
        return list.value.firstOrNull { it.uid == uid }
    }

    override suspend fun forExpense(uids: Set<String>): ExpensePrefill = throw UnsupportedOperationException()

    override suspend fun save(entry: ShoppingEntry): String {
        write("save")
        val stored = if (entry.uid.isBlank()) entry.copy(uid = "new-${saved.size}") else entry
        saved += entry
        list.value = list.value.filter { it.uid != stored.uid } + stored
        return stored.uid
    }

    override suspend fun delete(uid: String): DeletedShoppingItem {
        write("delete $uid")
        val entry = list.value.first { it.uid == uid }
        list.value = list.value - entry
        return DeletedShoppingItem(entry)
    }

    override suspend fun restore(deleted: DeletedShoppingItem) {
        write("restore ${deleted.entry.uid}")
        list.value = list.value + deleted.entry
    }

    override suspend fun addSuggestions(ticked: List<TickedSuggestion>): SuggestionAdd {
        write("addSuggestions")
        this.ticked += ticked
        val added = ShoppingRules.addSuggestions(emptyList(), ticked).added
        return SuggestionAdd(added.drop(alreadyListed), alreadyListed)
    }

    override suspend fun addStockItem(stockItemUid: String): String {
        write("addStockItem $stockItemUid")
        return "listed-$stockItemUid"
    }

    /** What [takeOff] returns; null = a storage error. */
    var taken: ListUpdate? = null

    override suspend fun takeOff(offer: ListOffer): ListUpdate {
        write("takeOff " + offer.entries.joinToString(",") { it.uid })
        return checkNotNull(taken) { "made-up storage error" }
    }
}

class FakeStockRepository : FakeWrites(), StockRepository {
    val rows = MutableStateFlow<List<StockRow>>(emptyList())
    val suggestions = MutableStateFlow<List<StockSuggestion>>(emptyList())
    val items = MutableStateFlow<Map<String, StockItemDetails>>(emptyMap())
    val tracking = MutableStateFlow<List<TrackedCategory>>(emptyList())

    var candidates: List<StockItemRef> = emptyList()
    var bothCounted = false

    /** Holds the "were both counted" check open. */
    var countedGate: CompletableDeferred<Unit>? = null
    var addResult: AddStockResult = AddStockResult.Added("new", tracked = true)
    var outOfStockAdds = true

    val added = mutableListOf<NewStockItem>()
    val settings = mutableListOf<StockItemSettings>()
    val counts = mutableListOf<Quantity>()
    val removals = mutableListOf<Quantity>()
    val uses = mutableListOf<Pair<Quantity, Int>>()
    val merges = mutableListOf<Pair<String, Quantity?>>()

    fun put(item: StockItemDetails) {
        items.value = items.value + (item.ref.uid to item)
    }

    override fun observeStock(): Flow<List<StockRow>> = read(rows)
    override fun observeSuggestions(): Flow<List<StockSuggestion>> = read(suggestions)
    override fun observeItem(uid: String): Flow<StockItemDetails?> = read(items.map { it[uid] })
    override suspend fun mergeCandidates(uid: String): List<StockItemRef> = candidates

    override suspend fun addItem(item: NewStockItem): AddStockResult {
        write("addItem")
        added += item
        return addResult
    }

    /** What [takeBackNotStock] finds; null = no item with that name. */
    var takenBack: String? = null

    override suspend fun takeBackNotStock(name: String): String? {
        write("takeBackNotStock $name")
        return takenBack
    }

    override suspend fun saveSettings(uid: String, settings: StockItemSettings) {
        write("saveSettings $uid")
        this.settings += settings
    }

    override suspend fun rename(uid: String, name: String) = write("rename $uid $name")

    override suspend fun setStock(uid: String, amount: Quantity): StockEventToken {
        write("setStock $uid")
        counts += amount
        return StockEventToken("count-$uid")
    }

    override suspend fun removeCount(token: StockEventToken) = write("removeCount ${token.eventUid}")

    override suspend fun recordWasted(uid: String, amount: Quantity) {
        write("wasted $uid")
        removals += amount
    }

    override suspend fun recordReturned(uid: String, amount: Quantity) {
        write("returned $uid")
        removals += amount
    }

    override suspend fun setUse(uid: String, quantity: Quantity, days: Int) {
        write("setUse $uid")
        uses += quantity to days
    }

    override suspend fun markOutOfStock(uid: String): OutOfStockToken {
        write("outOfStock $uid")
        return OutOfStockToken("count-$uid", if (outOfStockAdds) "listed-$uid" else null)
    }

    override suspend fun undoOutOfStock(token: OutOfStockToken) = write("undoOutOfStock ${token.eventUid}")
    override suspend fun verify(uid: String) = write("verify $uid")

    override suspend fun bothCounted(uid: String, targetUid: String): Boolean {
        countedGate?.await()
        return bothCounted
    }

    override suspend fun mergeInto(uid: String, targetUid: String, countNow: Quantity?) {
        write("merge $uid")
        merges += targetUid to countNow
    }

    override suspend fun notAStockItem(uid: String) = write("notAStockItem $uid")
    override suspend fun archive(uid: String) = write("archive $uid")
    override suspend fun unarchive(uid: String) = write("unarchive $uid")
    override fun observeTracking(): Flow<List<TrackedCategory>> = read(tracking)
    override suspend fun setTracking(categoryId: Long, track: Boolean?) = write("setTracking $categoryId $track")

    /** Every preview asked for: its lines and whether it was for an approved bill. */
    val previews = mutableListOf<Pair<List<StockLineInput>, Boolean>>()
    var onPreview: (List<StockLineInput>) -> List<StockMark?> = { lines -> lines.map { null } }
    var previewGate: CompletableDeferred<Unit>? = null

    override suspend fun preview(lines: List<StockLineInput>, approvedBill: Boolean): List<StockMark?> {
        previews += lines to approvedBill
        previewGate?.await()
        return onPreview(lines)
    }

    /** Names marked "Not a stock item", and every question about them. */
    var marked: Set<String> = emptySet()
    val markedAsked = mutableListOf<List<String>>()

    override suspend fun markedNotStock(names: List<String>): Set<String> {
        markedAsked += names
        return names.filterTo(HashSet()) { it in marked }
    }
}

fun entry(
    uid: String,
    name: String = "Fake $uid",
    quantityMilli: Long? = null,
    unit: StockUnit? = null,
    priority: ShoppingPriority = ShoppingPriority.NEEDED,
    buyBy: LocalDate? = null,
    stockItemUid: String? = null,
    groupId: Long? = null,
) = ShoppingEntry(uid, name, quantityMilli, unit, priority, buyBy, stockItemUid, groupId)

fun stockRow(
    uid: String,
    name: String = "Fake $uid",
    unit: StockUnit = StockUnit.KG,
    milli: Long? = 5_000,
    status: StockStatus = StockStatus.IN_STOCK,
    priority: ShoppingPriority? = null,
    categoryId: Long? = null,
    estimated: Boolean = false,
    lastsDays: Int? = null,
    hasUse: Boolean = false,
    mayHaveRunOut: Boolean = false,
    onListUid: String? = null,
) = StockRow(
    StockListEntry(uid, name, unit, milli, status, priority),
    categoryId, estimated, lastsDays, hasUse, checkQuantity = false, mayHaveRunOut, onListUid,
)

fun suggestion(
    uid: String,
    name: String = "Fake $uid",
    unit: StockUnit = StockUnit.KG,
    shownMilli: Long? = 1_500,
    estimated: Boolean = true,
    lowStockMilli: Long = 2_000,
    lastsDays: Int? = 3,
    hasUse: Boolean = true,
    buyBy: LocalDate? = null,
    quantityMilli: Long? = 13_000,
    categoryId: Long? = null,
) = StockSuggestion(
    uid, name, unit, categoryId, shownMilli, estimated, lowStockMilli, lastsDays, hasUse, buyBy,
    quantityMilli?.let { Suggestion.Amount(Quantity(it, unit)) } ?: Suggestion.NotAvailable,
)

fun stockItem(
    uid: String,
    name: String = "Fake $uid",
    unit: StockUnit = StockUnit.KG,
    recordedMilli: Long? = 5_000,
    estimateMilli: Long? = recordedMilli,
    use: UseRate? = null,
    lastCountedAt: LocalDateTime? = null,
    lowStockMilli: Long = 0,
    keepDays: Int? = null,
    onListUid: String? = null,
) = StockItemDetails(
    ref = StockItemRef(uid, name, unit),
    categoryId = null,
    verified = true,
    archived = false,
    tracked = true,
    status = if (recordedMilli == 0L) StockStatus.OUT else StockStatus.IN_STOCK,
    recorded = RecordedStock(recordedMilli, lastCountedAt != null, false, emptyList(), emptyList()),
    forecast = Forecast(estimateMilli, null, null, null),
    suggestion = Suggestion.NotAvailable,
    lastCountedAt = lastCountedAt,
    use = use,
    settings = StockItemSettings(unit, null, null, lowStockMilli, keepDays, ""),
    sinceCount = emptyList(),
    checkPurchase = null,
    onListUid = onListUid,
)
