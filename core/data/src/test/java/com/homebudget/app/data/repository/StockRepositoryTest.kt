package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.inventory.StockActivityKind
import com.homebudget.app.domain.inventory.StockItemSettings
import com.homebudget.app.domain.inventory.StockLineInput
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class StockRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var stock: RoomStockRepository
    private lateinit var settings: SettingsRepository
    private val clock = StockTestClock(Instant.parse("2026-12-01T10:00:00Z"))
    private var groceries = 0L
    private var account = 0L

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        settings = SettingsRepository(InMemoryPreferences())
        stock = repository()
        groceries = db.categoryDao().getAll().first { it.name == "Groceries" }.id
        account = db.accountDao().getAll().first().id
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun repository(space: SpaceProvider = SharedSpaceProvider, role: FamilyRole = FamilyRole.ADMIN): RoomStockRepository {
        val mode = if (role == FamilyRole.ADMIN) AppMode.PERSONAL else AppMode.SHARED
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", role, mode)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        return RoomStockRepository(db, clock, writer, space, TestTodayProvider(LocalDate.of(2026, 12, 10)), settings)
    }

    private suspend fun add(name: String, milli: Long, unit: StockUnit = StockUnit.KG): String =
        (stock.addItem(NewStockItem(name, unit, groceries, milli)) as AddStockResult.Added).uid

    private suspend fun row(uid: String) = stock.observeStock().first().single { it.entry.uid == uid }

    private suspend fun id(uid: String) = db.stockDao().getItemByUid(uid)!!.id

    private fun day(day: Int): LocalDateTime = LocalDateTime.of(2026, 12, day, 9, 0)

    private fun at(day: Int) {
        clock.now = Instant.parse("2026-12-%02dT10:00:00Z".format(day))
    }

    private suspend fun expense(day: Int, billId: Long? = null, refund: Boolean = false): Long =
        db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 1000, accountId = account, toAccountId = null,
                categoryId = if (billId == null) null else groceries, isRefund = refund,
                occurredAt = FloatingTime.toStored(day(day)), note = "", payee = "",
                createdAt = 0, updatedAt = 0, billId = billId,
            ),
        )

    private suspend fun expenseLine(
        day: Int,
        item: String,
        milli: Long,
        refund: Boolean = false,
        systemAdded: Boolean = false,
        unit: String = "KG",
    ): Long {
        val transaction = expense(day, refund = refund)
        db.expenseLineDao().insertAll(
            listOf(
                ExpenseLineEntity(
                    transactionId = transaction, position = 0, item = "Rice", categoryId = groceries, amount = 1000,
                    quantityMilli = milli, unit = unit, systemAdded = systemAdded, stockItemId = id(item),
                ),
            ),
        )
        return transaction
    }

    private fun lineInput(name: String, saved: SavedLine? = null) = StockLineInput(
        name, groceries, 1000, StockUnit.KG, null, StockLink(null, false), false, saved,
    )

    private suspend fun details(uid: String) = stock.observeItem(uid).first()!!

    private suspend fun suggested() = stock.observeSuggestions().first().map { it.uid }

    private suspend fun setLow(uid: String, milli: Long) {
        stock.saveSettings(uid, details(uid).settings.copy(lowStockMilli = milli))
    }

    private suspend fun dropCounts(uid: String) {
        val item = id(uid)
        db.stockDao().getAllEvents().filter { it.itemId == item }.forEach { db.stockDao().deleteEvent(it.id) }
    }

    private suspend fun uses(uid: String): List<Long> {
        val item = id(uid)
        return db.stockDao().getAllUse().filter { it.itemId == item }.map { it.quantityMilli }
    }

    private suspend fun billLine(item: String, milli: Long, status: BillStatus, included: Boolean = true): Long {
        val bill = db.billDao().insert(
            BillEntity(
                merchant = "Sample shop", billDate = FloatingTime.toStored(day(1)), total = null, accountId = account,
                imageFile = null, ocrText = null, status = status, createdAt = 0, updatedAt = 0,
            ),
        )
        db.billDao().insertItem(
            BillItemEntity(
                billId = bill, position = 0, description = "Rice", amount = 1000, categoryId = groceries,
                included = included, quantityMilli = milli, unit = "KG", stockItemId = id(item),
            ),
        )
        return bill
    }

    private suspend fun list(name: String, item: String?): Long = db.shoppingDao().insert(
        ShoppingItemEntity(
            name = name, quantityMilli = 2000, unit = StockUnit.KG, priority = ShoppingPriority.MUST_BUY,
            stockItemId = item?.let { id(it) }, createdAt = 0, updatedAt = 0,
        ),
    )

    private suspend fun refused(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected IntegrityException")
        } catch (_: IntegrityException) {
            // Expected.
        }
    }

    @Test
    fun addedItemHasItsFirstCountAndAnExistingNameWritesNothing() = runTest {
        val rice = add("Rice", 5000)
        assertEquals(5000L, row(rice).entry.quantityMilli)
        assertEquals(StockStatus.IN_STOCK, row(rice).entry.status)
        assertEquals(AddStockResult.Existing(rice), stock.addItem(NewStockItem("rice 1kg", StockUnit.KG, null, 9000)))
        assertEquals(1, db.stockDao().getAllEvents().size)
    }

    @Test
    fun onlyCountingPurchasesAdd() = runTest {
        val rice = add("Rice", 1000)
        at(10)
        expenseLine(2, rice, 2000)
        expenseLine(3, rice, 1000, refund = true)
        expenseLine(3, rice, 1000, systemAdded = true)
        billLine(rice, 7000, BillStatus.DRAFT)
        billLine(rice, 7000, BillStatus.POSTED, included = false)
        val bill = billLine(rice, 3000, BillStatus.POSTED)
        // Without a covering expense the bill line counts nothing: 1 + 2 = 3 kg.
        assertEquals(3000L, row(rice).entry.quantityMilli)
        val covering = expense(5, billId = bill)
        assertEquals(6000L, row(rice).entry.quantityMilli)
        db.transactionDao().delete(covering)
        assertEquals(3000L, row(rice).entry.quantityMilli)
    }

    @Test
    fun returnedIsTakenOffAndNeverMoreThanRecorded() = runTest {
        val rice = add("Rice", 5000)
        refused { stock.recordWasted(rice, Quantity(5001, StockUnit.KG)) }
        stock.recordReturned(rice, Quantity(5000, StockUnit.KG))
        assertEquals(0L, row(rice).entry.quantityMilli)
        assertEquals(StockStatus.OUT, row(rice).entry.status)
    }

    @Test
    fun skippedMergeUsesTheLatestCountAndNeverAdds() = runTest {
        val rice = add("Rice", 5000)
        at(5)
        val basmati = add("Basmati", 3000)
        assertTrue(stock.bothCounted(rice, basmati))
        stock.mergeInto(rice, basmati)
        assertEquals(3000L, row(basmati).entry.quantityMilli)
        assertEquals(AddStockResult.Existing(basmati), stock.addItem(NewStockItem("Rice", StockUnit.KG, null, 0)))
        assertEquals(1, stock.observeStock().first().size)
    }

    @Test
    fun skippedMergeWithTheOlderTargetKeepsTheSourceCount() = runTest {
        val basmati = add("Basmati", 3000)
        at(5)
        val rice = add("Rice", 5000)
        stock.mergeInto(rice, basmati)
        assertEquals(5000L, row(basmati).entry.quantityMilli)
    }

    @Test
    fun answeredMergeSetsTheAmountAndAMergedItemIsRefused() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        val sona = add("Sona", 1000)
        stock.mergeInto(rice, basmati, Quantity(6000, StockUnit.KG))
        assertEquals(6000L, row(basmati).entry.quantityMilli)
        refused { stock.mergeInto(sona, rice) }
        refused { stock.mergeInto(basmati, basmati) }
        refused { stock.mergeInto(add("Milk", 1000, StockUnit.L), basmati) }
    }

    @Test
    fun mergeKeepsBothListEntriesAndCopiesUseOnlyWhenTheMainItemHasNone() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.setUse(rice, Quantity(200, StockUnit.KG), 1)
        list("Rice", rice)
        list("Basmati", basmati)
        stock.mergeInto(rice, basmati)
        val entries = db.shoppingDao().getAll()
        assertEquals(listOf(null, id(basmati)), entries.map { it.stockItemId })
        assertEquals(listOf("Rice", "Basmati"), entries.map { it.name })
        assertEquals(listOf(200L), db.stockDao().getAllUse().filter { it.itemId == id(basmati) }.map { it.quantityMilli })
    }

    @Test
    fun onlyTheOldItemListedMovesItsEntry() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        list("Rice", rice)
        stock.mergeInto(rice, basmati)
        val entry = db.shoppingDao().getAll().single()
        assertEquals(id(basmati), entry.stockItemId)
        assertEquals("Rice", entry.name)
        assertEquals(ShoppingPriority.MUST_BUY, entry.priority)
        assertEquals(2000L, entry.quantityMilli)
    }

    @Test
    fun notAStockItemArchivesAReferencedItemAndPlusTakesItBack() = runTest {
        val rice = add("Rice", 5000)
        stock.rename(rice, "Basmati")
        stock.notAStockItem(rice)
        assertTrue(stock.observeStock().first().isEmpty())
        assertEquals(setOf("rice", "basmati"), db.stockDao().getAllNotStockNames().map { it.key }.toSet())
        assertEquals(AddStockResult.Existing(rice), stock.addItem(NewStockItem("Rice", StockUnit.KG, null, 0)))
        assertTrue(db.stockDao().getAllNotStockNames().isEmpty())
        assertEquals(5000L, row(rice).entry.quantityMilli)
    }

    @Test
    fun notAStockItemDeletesOnlyWhenNothingRefersToIt() = runTest {
        val rice = add("Rice", 5000)
        val drafted = add("Oats", 1000)
        val bare = add("Salt", 1000)
        db.stockDao().deleteAllEvents()
        billLine(drafted, 1000, BillStatus.DRAFT)
        stock.notAStockItem(drafted)
        stock.notAStockItem(bare)
        assertEquals(false, db.stockDao().getItemByUid(drafted)!!.active)
        assertNull(db.stockDao().getItemByUid(bare))
        assertEquals(true, db.stockDao().getItemByUid(rice)!!.active)
    }

    @Test
    fun oldNamesStillMatchAfterRenames() = runTest {
        val rice = add("Rice", 5000)
        add("Oats", 1000)
        stock.rename(rice, "RICE")
        assertTrue(db.stockDao().getAllAliases().isEmpty())
        stock.rename(rice, "Basmati")
        stock.rename(rice, "Sona")
        for (name in listOf("Rice", "Basmati")) {
            assertEquals(AddStockResult.Existing(rice), stock.addItem(NewStockItem(name, StockUnit.KG, null, 0)))
        }
        stock.rename(rice, "Rice")
        assertEquals(setOf("basmati", "sona"), db.stockDao().getAllAliases().map { it.key }.toSet())
        refused { stock.rename(rice, "Oats") }
    }

    @Test
    fun renamingToAMergedItemsNameIsAllowed() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        at(10)
        expenseLine(2, rice, 2000)
        expenseLine(3, basmati, 1000)
        stock.mergeInto(rice, basmati)
        // The later count (3 kg, entered last in the same minute) and both purchases: 3 + 2 + 1.
        assertEquals(6000L, row(basmati).entry.quantityMilli)
        stock.rename(basmati, "Rice")
        assertEquals("Rice", row(basmati).entry.name)
        assertEquals(6000L, row(basmati).entry.quantityMilli)
        assertEquals(setOf("rice", "basmati"), db.stockDao().getAllItems().map { it.nameKey }.toSet())
        settings.setHouseholdStock(true)
        val marks = stock.preview(listOf(lineInput("Rice"), lineInput("Basmati")))
        assertEquals(listOf(basmati, basmati), marks.map { it?.itemUid })
        for (name in listOf("Rice", "Basmati")) {
            assertEquals(AddStockResult.Existing(basmati), stock.addItem(NewStockItem(name, StockUnit.KG, null, 0)))
        }
        assertEquals("Basmati", db.stockDao().getItemByUid(rice)!!.name)
        assertEquals(listOf("basmati"), db.stockDao().getAllAliases().map { it.key })
    }

    @Test
    fun outOfStockAddsAListEntryAndUndoTakesBothBack() = runTest {
        val rice = add("Rice", 5000)
        val token = stock.markOutOfStock(rice)
        assertEquals(StockStatus.OUT, row(rice).entry.status)
        assertEquals(token.addedListUid, row(rice).onListUid)
        stock.undoOutOfStock(token)
        assertEquals(5000L, row(rice).entry.quantityMilli)
        assertTrue(db.shoppingDao().getAll().isEmpty())
    }

    @Test
    fun undoOfOutOfStockLeavesAnEntryItDidNotAdd() = runTest {
        val rice = add("Rice", 5000)
        list("Rice", rice)
        val token = stock.markOutOfStock(rice)
        assertNull(token.addedListUid)
        stock.undoOutOfStock(token)
        assertEquals(1, db.shoppingDao().getAll().size)
        refused { stock.undoOutOfStock(token) }
    }

    @Test
    fun unitChangeConvertsTheLowLevelAndStaysInItsFamily() = runTest {
        val rice = add("Rice", 5000)
        stock.saveSettings(rice, StockItemSettings(StockUnit.KG, groceries, null, 2000, null, ""))
        stock.saveSettings(rice, StockItemSettings(StockUnit.G, groceries, null, 2000, null, ""))
        assertEquals(2_000_000L, db.stockDao().getItemByUid(rice)!!.lowStockMilli)
        assertEquals(5_000_000L, row(rice).entry.quantityMilli)
        refused { stock.saveSettings(rice, StockItemSettings(StockUnit.L, groceries, null, 0, null, "")) }
    }

    @Test
    fun anUidOfTheOtherSpaceIsRefused() = runTest {
        val rice = add("Rice", 5000)
        val private = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val other = repository(private)
        refused { other.setStock(rice, Quantity(1000, StockUnit.KG)) }
        assertNull(other.observeItem(rice).first())
        assertTrue(other.observeStock().first().isEmpty())
    }

    @Test
    fun aReadOnlyMemberWritesNothing() = runTest {
        val rice = add("Rice", 5000)
        refused { repository(role = FamilyRole.READ_ONLY).setStock(rice, Quantity(1000, StockUnit.KG)) }
        assertEquals(1, db.stockDao().getAllEvents().size)
    }

    @Test
    fun previewMarksOnlyWithHouseholdStockOnAndCreatesNothing() = runTest {
        val rice = add("Rice", 5000)
        val lines = listOf("Rice", "Salt").map {
            StockLineInput(it, groceries, 1000, StockUnit.KG, null, StockLink(null, false), false)
        }
        assertEquals(listOf<StockMark?>(null, null), stock.preview(lines))
        settings.setHouseholdStock(true)
        assertEquals(listOf(StockMark(rice, "Rice", false), StockMark(null, null, false)), stock.preview(lines))
        assertEquals(1, db.stockDao().getAllItems().size)
    }

    @Test
    fun aGroupFollowsItsMainCategoryUnlessSet() = runTest {
        val group = db.categoryDao().getAll().first { it.parentId == groceries }.id
        refused { stock.setTracking(groceries, null) }
        stock.setTracking(groceries, false)
        suspend fun main() = stock.observeTracking().first().single { it.categoryId == groceries }
        assertEquals(false, main().groups.single { it.categoryId == group }.effective)
        stock.setTracking(group, true)
        assertEquals(true, main().groups.single { it.categoryId == group }.effective)
    }

    @Test
    fun archiveHidesTheItemAndUndoBringsItBack() = runTest {
        val rice = add("Rice", 5000)
        stock.archive(rice)
        assertTrue(stock.observeStock().first().isEmpty())
        assertTrue(details(rice).archived)
        stock.unarchive(rice)
        assertEquals(5000L, row(rice).entry.quantityMilli)
        assertEquals(3, db.entityVersionDao().getAll().count { it.entityUid == rice })
    }

    @Test
    fun verifyMarksAnUnverifiedItem() = runTest {
        val rice = add("Rice", 5000)
        db.stockDao().updateItem(db.stockDao().getItemByUid(rice)!!.copy(verified = false))
        assertEquals(false, details(rice).verified)
        stock.verify(rice)
        assertEquals(true, details(rice).verified)
    }

    @Test
    fun undoOfSetStockRemovesThatCountOnce() = runTest {
        val rice = add("Rice", 5000)
        at(2)
        val token = stock.setStock(rice, Quantity(3000, StockUnit.KG))
        assertEquals(3000L, row(rice).entry.quantityMilli)
        stock.removeCount(token)
        assertEquals(5000L, row(rice).entry.quantityMilli)
        refused { stock.removeCount(token) }
    }

    @Test
    fun notUsedRegularlyStopsTheForecastWithoutAJump() = runTest {
        val rice = add("Rice", 10_000)
        stock.setUse(rice, Quantity(500, StockUnit.KG), 1)
        at(3)
        stock.setUse(rice, Quantity(0, StockUnit.KG), 1)
        at(8)
        val item = details(rice)
        // Two days of 0.5 kg were used before the change.
        assertEquals(9000L, item.forecast.estimateMilli)
        assertEquals(10_000L, item.recorded.milli)
        assertNull(item.forecast.lastsDays)
        assertNull(item.forecast.buyBy)
        assertEquals(0L, item.use!!.quantity.milli)
        // A saved 0 is a use; the estimate still says what was used before it.
        assertEquals(true, row(rice).hasUse)
        assertEquals(true, row(rice).estimated)
    }

    @Test
    fun itemDetailsShowRecordedEstimateForecastAndWhatHappenedSinceTheCount() = runTest {
        val rice = add("Rice", 10_000)
        setLow(rice, 2000)
        stock.setUse(rice, Quantity(500, StockUnit.KG), 1)
        at(5)
        val bought = expenseLine(3, rice, 2000)
        val coming = expenseLine(8, rice, 1000)
        stock.recordWasted(rice, Quantity(1000, StockUnit.KG))

        val item = details(rice)
        // 10 + 2 - 1 = 11 kg recorded; less four days of 0.5 kg = 9 kg, 18 days, 14 to the low level.
        assertEquals(11_000L, item.recorded.milli)
        assertEquals(9000L, item.forecast.estimateMilli)
        assertEquals(18, item.forecast.lastsDays)
        assertEquals(LocalDate.of(2026, 12, 23), item.forecast.lastsUntil)
        assertEquals(LocalDate.of(2026, 12, 19), item.forecast.buyBy)
        assertEquals(LocalDateTime.of(2026, 12, 1, 10, 0), item.lastCountedAt)
        assertEquals(
            listOf(StockActivityKind.BOUGHT, StockActivityKind.WASTED, StockActivityKind.COMING),
            item.sinceCount.map { it.kind },
        )
        assertEquals(listOf(2000L, 1000L, 1000L), item.sinceCount.map { it.quantityMilli })
        assertEquals(
            listOf(PurchaseSource.Expense(bought), null, PurchaseSource.Expense(coming)),
            item.sinceCount.map { it.source },
        )
        assertNull(item.checkPurchase)
    }

    @Test
    fun checkQuantityLinksToThePurchaseThatCouldNotBeAdded() = runTest {
        val rice = add("Rice", 5000)
        at(5)
        val pieces = expenseLine(3, rice, 3000, unit = "PCS")
        val item = details(rice)
        assertEquals(5000L, item.recorded.milli)
        assertTrue(item.recorded.checkQuantity)
        assertEquals(PurchaseSource.Expense(pieces), item.checkPurchase)
    }

    @Test
    fun suggestionsLeaveOutListedArchivedUntrackedAndUnknownItems() = runTest {
        val fuel = db.categoryDao().getAll().first { it.name == "Fuel" }.id
        val low = add("Rice", 1000)
        val listed = add("Salt", 1000)
        val archived = add("Oats", 1000)
        val untracked = stock.addItem(NewStockItem("Gas", StockUnit.KG, fuel, 1000)) as AddStockResult.Added
        assertEquals(false, untracked.tracked)
        val unknown = add("Flour", 1000)
        listOf(low, listed, archived, untracked.uid, unknown).forEach { setLow(it, 2000) }
        list("Salt", listed)
        stock.archive(archived)
        dropCounts(unknown)

        assertEquals(listOf(low), suggested())
        assertNull(row(unknown).entry.quantityMilli)
        assertEquals(StockStatus.NOT_COUNTED, row(unknown).entry.status)
    }

    @Test
    fun theMainItemIsNotSuggestedOnceTheOldItemsEntryIsItsOwn() = runTest {
        val rice = add("Rice", 1000)
        val basmati = add("Basmati", 1000)
        setLow(rice, 2000)
        setLow(basmati, 2000)
        list("Rice", rice)
        assertEquals(listOf(basmati), suggested())
        stock.mergeInto(rice, basmati)
        assertTrue(suggested().isEmpty())
    }

    @Test
    fun mergeCandidatesAreUnmergedItemsOfTheSameUnitFamily() = runTest {
        val rice = add("Rice", 1000)
        add("Flour", 1000, StockUnit.G)
        add("Milk", 1000, StockUnit.L)
        val old = add("Basmati", 1000)
        val main = add("Atta", 1000)
        stock.mergeInto(old, main)
        assertEquals(listOf("Atta", "Flour"), stock.mergeCandidates(rice).map { it.name })
    }

    @Test
    fun bothCountedIsFalseWithOneCountOrNone() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        dropCounts(rice)
        assertEquals(false, stock.bothCounted(rice, basmati))
        assertEquals(false, stock.bothCounted(basmati, rice))
        dropCounts(basmati)
        assertEquals(false, stock.bothCounted(rice, basmati))
    }

    @Test
    fun theMainItemKeepsItsOwnUseAfterAMerge() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.setUse(rice, Quantity(200, StockUnit.KG), 1)
        stock.setUse(basmati, Quantity(500, StockUnit.KG), 1)
        stock.mergeInto(rice, basmati)
        assertEquals(500L, details(basmati).use!!.quantity.milli)
        assertEquals(listOf(500L), uses(basmati))
    }

    @Test
    fun aSavedZeroIsTheMainItemsUse() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.setUse(rice, Quantity(200, StockUnit.KG), 1)
        stock.setUse(basmati, Quantity(0, StockUnit.KG), 1)
        stock.mergeInto(rice, basmati)
        assertEquals(0L, details(basmati).use!!.quantity.milli)
        assertEquals(listOf(0L), uses(basmati))
    }

    @Test
    fun itemsMergedIntoTheOldOnePointAtTheNewMainItem() = runTest {
        val rice = add("Rice", 1000)
        val basmati = add("Basmati", 2000)
        val sona = add("Sona", 3000)
        stock.mergeInto(rice, basmati)
        stock.mergeInto(basmati, sona)
        val main = id(sona)
        assertEquals(main, db.stockDao().getItemByUid(rice)!!.mergedInto)
        assertEquals(main, db.stockDao().getItemByUid(basmati)!!.mergedInto)
        assertEquals(
            mapOf("rice" to main, "basmati" to main),
            db.stockDao().getAllAliases().associate { it.key to it.itemId },
        )
        assertEquals(AddStockResult.Existing(sona), stock.addItem(NewStockItem("Rice", StockUnit.KG, null, 0)))
    }

    @Test
    fun aMergeThatFailsAtItsLastStepChangesNothing() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.rename(rice, "Red rice")
        stock.setUse(rice, Quantity(200, StockUnit.KG), 1)
        list("Rice", rice)
        suspend fun everything(): List<Any> = listOf(
            db.stockDao().getAllItems(),
            db.stockDao().getAllAliases(),
            db.stockDao().getAllUse(),
            db.stockDao().getAllEvents(),
            db.shoppingDao().getAll(),
            db.entityVersionDao().getAll().map { it.eventUid },
        )
        val before = everything()
        // Copying the old item's use is the merge's last write.
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_use BEFORE INSERT ON stock_use BEGIN SELECT RAISE(ABORT, 'forced'); END",
        )
        try {
            stock.mergeInto(rice, basmati, Quantity(6000, StockUnit.KG))
            fail("Expected the forced failure")
        } catch (e: Exception) {
            assertTrue(e.message.orEmpty().contains("forced"))
        }
        assertEquals(before, everything())
    }

    @Test
    fun undoOfOutOfStockKeepsAnEntryChangedSinceThen() = runTest {
        val rice = add("Rice", 5000)
        val token = stock.markOutOfStock(rice)
        val entry = db.shoppingDao().getAll().single()
        db.shoppingDao().update(entry.copy(priority = ShoppingPriority.MUST_BUY, updatedAt = entry.updatedAt + 1))
        stock.undoOutOfStock(token)
        assertEquals(5000L, row(rice).entry.quantityMilli)
        assertEquals(ShoppingPriority.MUST_BUY, db.shoppingDao().getAll().single().priority)
    }

    @Test
    fun hasUseIsTrueForASavedZeroAndFalseWithoutAUse() = runTest {
        val rice = add("Rice", 1000)
        setLow(rice, 2000)
        assertEquals(false, row(rice).hasUse)
        assertEquals(false, stock.observeSuggestions().first().single().hasUse)
        stock.setUse(rice, Quantity(0, StockUnit.KG), 1)
        assertEquals(true, row(rice).hasUse)
        assertEquals(false, row(rice).estimated)
        assertEquals(true, stock.observeSuggestions().first().single().hasUse)
    }

    @Test
    fun aUsePeriodOfZeroDaysIsRefused() = runTest {
        val rice = add("Rice", 1000)
        refused { stock.setUse(rice, Quantity(0, StockUnit.KG), 0) }
        refused { stock.setUse(rice, Quantity(500, StockUnit.KG), 0) }
        refused { stock.setUse(rice, Quantity(500, StockUnit.KG), 3651) }
        assertTrue(db.stockDao().getAllUse().isEmpty())
    }

    @Test
    fun previewShowsNoMarkOnAnOldUnlinkedLineUntilItIsRenamed() = runTest {
        val rice = add("Rice", 5000)
        settings.setHouseholdStock(true)
        val unlinked = SavedLine("Rice", groceries, StockLink(null, false))
        assertEquals(listOf<StockMark?>(null), stock.preview(listOf(lineInput("Rice", unlinked))))
        val renamed = unlinked.copy(name = "Flour")
        assertEquals(listOf(StockMark(rice, "Rice", false)), stock.preview(listOf(lineInput("Rice", renamed))))
    }

    @Test
    fun previewOfAnApprovedBillMarksOnlyWhatTheSaveWouldLink() = runTest {
        val rice = add("Rice", 5000)
        val oats = add("Oats", 1000)
        settings.setHouseholdStock(true)
        val link = StockLink(rice, false)
        val counted = SavedLine("Rice", groceries, link)
        val new = lineInput("Rice")
        val lines = listOf(
            new,
            lineInput("Rice", SavedLine("Rice", groceries, StockLink(null, false))),
            lineInput("Rice", counted).copy(link = link),
            lineInput("Brand").copy(link = StockLink(rice, true)),
            lineInput("Oats", counted).copy(link = link),
            lineInput("Rice", counted.copy(included = false)).copy(link = link),
        )
        val riceMark = StockMark(rice, "Rice", false)

        assertEquals(
            listOf(null, null, riceMark, riceMark, StockMark(oats, "Oats", false), null),
            stock.preview(lines, approvedBill = true),
        )
        assertEquals(listOf(riceMark), stock.preview(listOf(new)))
    }

    @Test
    fun anotherUnitFamilyWithoutRecordsClearsTheLowLevel() = runTest {
        val rice = add("Rice", 5000)
        setLow(rice, 2000)
        dropCounts(rice)
        stock.saveSettings(rice, details(rice).settings.copy(unit = StockUnit.L))
        assertEquals(StockUnit.L, db.stockDao().getItemByUid(rice)!!.unit)
        assertEquals(0L, db.stockDao().getItemByUid(rice)!!.lowStockMilli)
    }

    @Test
    fun plusWithAnArchivedItemsNameBringsItBackWithoutACount() = runTest {
        val rice = add("Rice", 5000)
        stock.archive(rice)
        assertEquals(AddStockResult.Existing(rice), stock.addItem(NewStockItem("Rice", StockUnit.KG, null, 9000)))
        assertEquals(5000L, row(rice).entry.quantityMilli)
        assertEquals(1, db.stockDao().getAllEvents().size)
        // Added, archived, back again.
        assertEquals(3, db.entityVersionDao().getAll().count { it.entityUid == rice })
    }

    @Test
    fun plusWithAMergedItemsNameBringsBackTheArchivedMainItem() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.mergeInto(rice, basmati)
        stock.archive(basmati)
        assertEquals(AddStockResult.Existing(basmati), stock.addItem(NewStockItem("Rice", StockUnit.KG, null, 0)))
        assertEquals(basmati, stock.observeStock().first().single().entry.uid)
        assertEquals(2, db.stockDao().getAllEvents().size)
    }

    @Test
    fun anArchivedItemIsNeitherOfferedNorAcceptedAsMergeTarget() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.archive(basmati)
        assertTrue(stock.mergeCandidates(rice).isEmpty())
        refused { stock.mergeInto(rice, basmati) }
        assertNull(db.stockDao().getItemByUid(rice)!!.mergedInto)
        assertTrue(db.stockDao().getAllAliases().isEmpty())
    }

    @Test
    fun outOfStockLeavesAnUnlinkedEntryOfTheSameNameAsItIs() = runTest {
        val rice = add("Rice", 5000)
        list("rice", null)
        val before = db.shoppingDao().getAll()
        val token = stock.markOutOfStock(rice)
        assertNull(token.addedListUid)
        assertEquals(before, db.shoppingDao().getAll())
        stock.undoOutOfStock(token)
        assertEquals(before, db.shoppingDao().getAll())
    }

    /** Rice, once "Red rice", marked "Not a stock item" with both names; Oats marked too. */
    private suspend fun markedRice(): String {
        val rice = add("Red rice", 5000)
        stock.rename(rice, "Rice")
        stock.notAStockItem(rice)
        stock.notAStockItem(add("Oats", 1000))
        return rice
    }

    private suspend fun markedKeys() = db.stockDao().getAllNotStockNames().map { it.key }.toSet()

    @Test
    fun mergingAMarkedItemClearsTheMarksOfItsNamesOnly() = runTest {
        val rice = markedRice()
        val basmati = add("Basmati", 3000)
        stock.mergeInto(rice, basmati)
        assertEquals(setOf("oats"), markedKeys())
        settings.setHouseholdStock(true)
        val marks = stock.preview(listOf(lineInput("Rice"), lineInput("Red rice"), lineInput("Oats")))
        assertEquals(listOf(basmati, basmati, null), marks.map { it?.itemUid })
    }

    @Test
    fun aFailedMergeKeepsTheMarks() = runTest {
        val rice = markedRice()
        stock.setUse(rice, Quantity(200, StockUnit.KG), 1)
        val basmati = add("Basmati", 3000)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_use BEFORE INSERT ON stock_use BEGIN SELECT RAISE(ABORT, 'forced'); END",
        )
        try {
            stock.mergeInto(rice, basmati)
            fail("Expected the forced failure")
        } catch (e: Exception) {
            assertTrue(e.message.orEmpty().contains("forced"))
        }
        assertEquals(setOf("rice", "red rice", "oats"), markedKeys())
    }

    private suspend fun versions() = db.entityVersionDao().getAll().size

    @Test
    fun takingBackByAnAliasUnmarksEveryNameAndRestoresTheItem() = runTest {
        val rice = markedRice()
        val before = versions()
        assertEquals(rice, stock.takeBackNotStock("Red rice"))
        assertEquals(setOf("oats"), markedKeys())
        assertEquals(true, db.stockDao().getItemByUid(rice)!!.active)
        assertEquals(5000L, row(rice).entry.quantityMilli)
        assertEquals(2, db.stockDao().getAllEvents().size)
        assertEquals(before + 1, versions())
    }

    @Test
    fun takingBackTwiceWritesNothingTheSecondTime() = runTest {
        val rice = markedRice()
        assertEquals(rice, stock.takeBackNotStock("Rice"))
        val items = db.stockDao().getAllItems()
        val events = db.stockDao().getAllEvents()
        val before = versions()
        assertEquals(rice, stock.takeBackNotStock("Rice"))
        assertEquals(items, db.stockDao().getAllItems())
        assertEquals(events, db.stockDao().getAllEvents())
        assertEquals(setOf("oats"), markedKeys())
        assertEquals(before, versions())
    }

    @Test
    fun takingBackAMergedItemsNameReturnsTheMainItem() = runTest {
        val rice = add("Rice", 5000)
        val basmati = add("Basmati", 3000)
        stock.mergeInto(rice, basmati)
        stock.notAStockItem(basmati)
        assertEquals(basmati, stock.takeBackNotStock("Rice"))
        assertTrue(markedKeys().isEmpty())
        assertEquals(true, db.stockDao().getItemByUid(basmati)!!.active)
    }

    @Test
    fun takingBackWithoutAnItemKeepsTheMark() = runTest {
        val salt = add("Salt", 1000)
        db.stockDao().deleteAllEvents()
        stock.notAStockItem(salt)
        val before = versions()
        assertNull(stock.takeBackNotStock("Salt"))
        assertNull(stock.takeBackNotStock("1 kg"))
        assertEquals(setOf("salt"), markedKeys())
        assertTrue(db.stockDao().getAllItems().isEmpty())
        assertEquals(before, versions())
    }

    @Test
    fun takingBackLeavesTheShoppingListAsItIs() = runTest {
        val rice = add("Rice", 5000)
        list("Rice", rice)
        stock.notAStockItem(rice)
        val entries = db.shoppingDao().getAll()
        assertEquals(rice, stock.takeBackNotStock("Rice"))
        assertEquals(entries, db.shoppingDao().getAll())
    }

    @Test
    fun takingBackTouchesNeitherTheOtherSpaceNorForAReadOnlyMember() = runTest {
        markedRice()
        val private = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val items = db.stockDao().getAllItems()
        assertNull(repository(private).takeBackNotStock("Rice"))
        refused { repository(role = FamilyRole.READ_ONLY).takeBackNotStock("Rice") }
        assertEquals(items, db.stockDao().getAllItems())
        assertEquals(setOf("rice", "red rice", "oats"), markedKeys())
    }

    @Test
    fun markedNamesAreFoundByNameAndAliasInTheirOwnSpaceOnly() = runTest {
        markedRice()
        val before = versions()
        assertEquals(setOf(" RICE ", "Red rice"), stock.markedNotStock(listOf(" RICE ", "Red rice", "Milk", "", "1 kg")))
        assertTrue(stock.markedNotStock(emptyList()).isEmpty())
        val private = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        assertTrue(repository(private).markedNotStock(listOf("Rice")).isEmpty())
        assertEquals("Reading writes nothing", before, versions())

        stock.takeBackNotStock("Rice")
        assertTrue(stock.markedNotStock(listOf("Rice", "Red rice")).isEmpty())
    }

    private class StockTestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }
}
