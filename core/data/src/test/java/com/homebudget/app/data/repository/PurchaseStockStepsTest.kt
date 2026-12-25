package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.MatchReason
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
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
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class PurchaseStockStepsTest {
    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var stock: RoomStockRepository
    private lateinit var steps: PurchaseStockSteps
    private lateinit var settings: SettingsRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC)
    private var groceries = 0L
    private var untracked = 0L

    private val privateOnly = object : SpaceProvider {
        override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
    }

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        settings = SettingsRepository(InMemoryPreferences())
        settings.setHouseholdStock(true)
        writer = VersionedWriter(db, clock, identity, SharedSpaceProvider, SnapshotJsonCodec(db))
        val today = TestTodayProvider(LocalDate.of(2026, 12, 1))
        stock = RoomStockRepository(db, clock, writer, SharedSpaceProvider, today, settings)
        val shopping = RoomShoppingRepository(db, clock, writer, SharedSpaceProvider)
        steps = PurchaseStockSteps(db, stock, shopping, settings)
        val categories = db.categoryDao().getAll()
        groceries = categories.first { it.name == "Groceries" }.id
        untracked = categories.first {
            it.kind == CategoryKind.EXPENSE && it.parentId == null && it.trackStock != true
        }.id
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity(
            "me", "You", com.homebudget.app.domain.family.FamilyRole.ADMIN,
            com.homebudget.app.data.settings.AppMode.PERSONAL,
        )
    }

    private fun line(
        name: String,
        milli: Long? = null,
        unit: StockUnit? = null,
        link: StockLink = NONE,
        category: Long = groceries,
        systemAdded: Boolean = false,
        excluded: Boolean = false,
        saved: SavedLine? = null,
        listUid: String? = null,
    ) = PurchaseLine(name, category, milli, unit, null, link, systemAdded, excluded, saved, listUid)

    private suspend fun link(
        vararg lines: PurchaseLine,
        reason: MatchReason = MatchReason.NEW_ENTRY,
        refund: Boolean = false,
    ) = steps.link(lines.toList(), isPrivate = false, reason = reason, refund = refund)

    private suspend fun add(name: String): String =
        (stock.addItem(NewStockItem(name, StockUnit.KG, groceries, 1_000)) as AddStockResult.Added).uid

    private suspend fun items() = db.stockDao().getAllItems()

    private suspend fun versions(uid: String, isPrivate: Boolean = false) =
        db.entityVersionDao().observeForEntityInSpace("stock_item", uid, isPrivate).first()

    private suspend fun listItem(name: String, milli: Long? = null, unit: StockUnit? = null): String {
        val entity = ShoppingItemEntity(
            name = name, quantityMilli = milli, unit = unit, priority = ShoppingPriority.NEEDED,
            createdAt = 0, updatedAt = 0,
        )
        db.shoppingDao().insert(entity)
        return entity.uid
    }

    private suspend fun listed(uid: String) = db.shoppingDao().getByUid(uid)

    @Test
    fun linesWithOneNewNameMakeOneUnverifiedItemWithoutACount() = runTest {
        val result = link(line("Rice", 2_000, StockUnit.KG), line(" rice "))

        val item = items().single()
        assertEquals("Rice", item.name)
        assertEquals(StockUnit.KG, item.unit)
        assertEquals(false, item.verified)
        assertEquals(groceries, item.categoryId)
        assertEquals(listOf(item.id, item.id), result.map { it.itemId })
        assertEquals(listOf(StockLink(item.uid, false), StockLink(item.uid, false)), result.map { it.link })
        assertEquals(0, db.stockDao().getAllEvents().size)
        assertEquals(listOf("ADD"), versions(item.uid).map { it.kind })

        link(line("RICE"))
        assertEquals(1, items().size)
    }

    @Test
    fun nothingIsLinkedWhenHouseholdStockIsOffOrTheLineDoesNotCount() = runTest {
        val skipped = link(
            line("Soap", category = untracked),
            line("Missed item", systemAdded = true),
            line("Oil", excluded = true),
        )
        assertEquals(listOf(null, null, null), skipped.map { it.itemId })
        assertNull(link(line("Milk"), refund = true).single().itemId)

        settings.setHouseholdStock(false)
        assertNull(link(line("Milk")).single().itemId)
        assertEquals(0, items().size)
    }

    @Test
    fun aWriteThatWaitsForApprovalMakesNothingAndKeepsOnlyWhatTheLineHad() = runTest {
        val rice = add("Rice")
        stock.archive(rice)
        val entry = listItem("Milk", 1_000, StockUnit.L)
        val lines = listOf(
            line("Rice", link = StockLink(rice, picked = true)),
            line("Dal", link = StockLink(rice, picked = false)),
            line("Milk", listUid = entry),
        )

        val links = steps.link(lines, isPrivate = false, reason = MatchReason.NEW_ENTRY, waitsForApproval = true)
        val list = steps.updateList(lines, links, MatchReason.NEW_ENTRY, waitsForApproval = true)

        assertEquals(listOf(StockLink(rice, true), NONE, NONE), links.map { it.link })
        assertEquals(ListResult(null, null), list)
        assertEquals(1, items().size)
        assertEquals(false, items().single().active)
        assertEquals(1_000L, listed(entry)?.quantityMilli)
    }

    @Test
    fun aNewLinkRestoresAnArchivedItemOnceAndUndoDoesNot() = runTest {
        val rice = add("Rice")
        stock.archive(rice)

        link(
            line("Rice", saved = SavedLine("Rice", groceries, StockLink(rice, false)), link = StockLink(rice, false)),
            reason = MatchReason.UNDO,
        )
        assertEquals(false, items().single().active)

        link(line("Rice"), line("rice"))
        assertEquals(true, items().single().active)
        // Added, archived, restored.
        assertEquals(listOf("ADD", "EDIT", "EDIT"), versions(rice).sortedBy { it.version }.map { it.kind })
        assertEquals(1, db.stockDao().getAllEvents().size)
    }

    @Test
    fun aMoveMakesTheItemInTheOtherSpaceOnlyAndMovingBackAddsNothing() = runTest {
        val rice = add("Rice")

        val moved = steps.link(
            listOf(line("Rice", link = StockLink(rice, picked = true))),
            isPrivate = true, reason = MatchReason.MOVE, moveBulkId = "bulk-1",
        ).single()

        val made = items().single { it.isPrivate }
        assertEquals(StoredLink(StockLink(made.uid, false), made.id), moved)
        val version = versions(made.uid, isPrivate = true).single()
        assertEquals("ADD_FROM_MOVE", version.kind)
        assertEquals("bulk-1", version.bulkId)
        assertTrue(versions(made.uid, isPrivate = false).isEmpty())
        val history = RoomHistoryRepository(db, privateOnly).observeEntity("stock_item", made.uid).first()
        assertEquals(HistoryMarker.ADDED_BY_MOVE, history?.versions?.single()?.marker)

        val back = steps.link(
            listOf(line("Rice", link = StockLink(made.uid, picked = false))),
            isPrivate = false, reason = MatchReason.MOVE, moveBulkId = "bulk-2",
        ).single()
        assertEquals(rice, back.link.itemUid)
        assertEquals(2, items().size)
        assertEquals(1, versions(rice).size)
    }

    @Test
    fun aMoveKeepsNotAStockItemAndClearsTheLinkOfAnExcludedLine() = runTest {
        val rice = add("Rice")

        val result = steps.link(
            listOf(
                line("Gift", link = StockLink(null, picked = true)),
                line("Rice", link = StockLink(rice, picked = true), excluded = true),
            ),
            isPrivate = true, reason = MatchReason.MOVE, moveBulkId = "bulk-1",
        )

        assertEquals(listOf(StockLink(null, true), NONE), result.map { it.link })
        assertEquals(listOf(null, null), result.map { it.itemId })
        assertEquals(1, items().size)
    }

    @Test
    fun onlyAStockItemMadeByAMoveMayBeWrittenToTheOtherSpace() = runTest {
        val item = com.homebudget.app.data.db.InventoryItemEntity(
            name = "Rice", nameKey = "rice", unit = StockUnit.KG, isPrivate = true, createdAt = 0, updatedAt = 0,
        )
        val entry = ShoppingItemEntity(
            name = "Rice", priority = ShoppingPriority.NEEDED, isPrivate = true, createdAt = 0, updatedAt = 0,
        )
        suspend fun refused(type: String, uid: String, kind: String, entity: Any) {
            try {
                writer.apply(writer.change(type, uid, true, kind, entity) { fail("Written") })
                fail("Accepted")
            } catch (expected: IntegrityException) {
                assertEquals("This entry is not in the currently selected space.", expected.message)
            }
        }

        refused("stock_item", item.uid, "ADD", item)
        refused("shopping_item", entry.uid, "ADD_FROM_MOVE", entry)

        val result = writer.applyBulk(
            listOf(
                writer.change("stock_item", item.uid, true, "ADD_FROM_MOVE", item) { db.stockDao().insertItem(item) },
            ),
        )
        assertEquals(1, result.applied)
        assertEquals("ADD_FROM_MOVE", versions(item.uid, isPrivate = true).single().kind)
    }

    @Test
    fun aLaterFailureUndoesTheItemsAndTheListUpdate() = runTest {
        val entry = listItem("Milk")
        val lines = listOf(line("Milk", listUid = entry))

        try {
            db.withTransaction {
                val links = steps.link(lines, isPrivate = false, reason = MatchReason.NEW_ENTRY)
                steps.updateList(lines, links, MatchReason.NEW_ENTRY)
                throw IntegrityException("stop")
            }
        } catch (expected: IntegrityException) {
            assertEquals("stop", expected.message)
        }

        assertTrue(items().isEmpty())
        assertEquals("Milk", listed(entry)?.name)
    }

    @Test
    fun aNewExpenseUpdatesItsListItemsAndOffersTheOthers() = runTest {
        settings.setHouseholdStock(false)
        val rice = listItem("Rice", 5_000, StockUnit.KG)
        val bread = listItem("Bread")
        val milk = listItem("Milk", 2_000, StockUnit.L)
        val lines = listOf(
            line("Basmati", 2_000, StockUnit.KG, listUid = rice),
            line("Bread", listUid = bread),
            line("milk", 1_000, StockUnit.L),
        )
        val links = steps.link(lines, isPrivate = false, reason = MatchReason.NEW_ENTRY)

        val result = steps.updateList(lines, links, MatchReason.NEW_ENTRY)

        assertEquals(listOf(bread), result.update?.removed?.map { it.uid })
        // 5 kg planned, 2 kg bought.
        assertEquals(listOf(3_000L), result.update?.reduced?.map { it.quantityMilli })
        assertEquals(3_000L, listed(rice)?.quantityMilli)
        assertNull(listed(bread))
        assertEquals(listOf(milk), result.offer?.entries?.map { it.uid })
        assertEquals(2_000L, listed(milk)?.quantityMilli)
    }

    @Test
    fun editsRefundsAndUndoLeaveTheListAlone() = runTest {
        val rice = listItem("Rice", 5_000, StockUnit.KG)
        val lines = listOf(line("Rice", 5_000, StockUnit.KG, listUid = rice))
        val links = steps.stored(listOf(NONE), isPrivate = false)

        for (reason in listOf(MatchReason.EDIT, MatchReason.UNDO, MatchReason.MOVE)) {
            assertEquals(ListResult(null, null), steps.updateList(lines, links, reason))
        }
        assertEquals(ListResult(null, null), steps.updateList(lines, links, MatchReason.NEW_ENTRY, refund = true))
        assertEquals(5_000L, listed(rice)?.quantityMilli)
    }

    @Test
    fun anUnknownPickedItemIsMatchedByNameAndAStoredDraftLinkIsCleared() = runTest {
        val rice = add("Rice")
        val gone = StockLink("gone", picked = true)

        assertEquals(StockLink(rice, false), link(line("Rice", link = gone)).single().link)
        assertEquals(
            listOf(NONE, StockLink(null, true), StockLink(rice, true)),
            steps.stored(listOf(gone, StockLink(null, true), StockLink(rice, true)), isPrivate = false).map { it.link },
        )
        assertEquals(listOf(NONE), steps.stored(listOf(StockLink(rice, true)), isPrivate = true).map { it.link })
    }

    @Test
    fun aBillEditListsWhatItAsksAboutAndLinksOnlyTheTickedLines() = runTest {
        add("Rice")
        val lines = listOf(line("Rice"), line("Oil", excluded = true), line("Salt", 2_000, StockUnit.KG))
        val at = LocalDateTime.of(2026, 12, 2, 10, 0)

        assertEquals(
            listOf(StockQuestionLine(0, "Rice", null, null), StockQuestionLine(2, "Salt", 2_000, StockUnit.KG)),
            steps.question(lines, isPrivate = false, purchaseAt = at),
        )
        assertEquals(1, items().size)
        // The count of Rice is of 1 December 10:00, the minute of this purchase.
        assertEquals(
            listOf(2),
            steps.question(lines, false, LocalDateTime.of(2026, 12, 1, 10, 0)).map { it.index },
        )

        val result = steps.link(
            lines, isPrivate = false, reason = MatchReason.BILL_EDIT, addToStock = setOf(1, 2), purchaseAt = at,
        )

        val salt = items().single { it.name == "Salt" }
        assertEquals(listOf(NONE, NONE, StockLink(salt.uid, false)), result.map { it.link })
        assertEquals(2, items().size)

        settings.setHouseholdStock(false)
        assertEquals(emptyList<StockQuestionLine>(), steps.question(lines, false, at))
    }

    @Test
    fun aBillEditThatWaitsForApprovalKeepsNoOldLinkOfALeftOutLine() = runTest {
        val rice = add("Rice")
        val link = StockLink(rice, picked = false)
        val lines = listOf(
            line("Rice", link = link, saved = SavedLine("Rice", groceries, link, included = false)),
            line("Rice", link = link, saved = SavedLine("Rice", groceries, link)),
            line("Gift", saved = SavedLine("Gift", groceries, StockLink(null, true))),
            line("Rice", link = link, saved = SavedLine("Rice", groceries, link, hasExpense = false)),
        )

        val result = steps.link(
            lines, isPrivate = false, reason = MatchReason.BILL_EDIT, waitsForApproval = true,
            addToStock = setOf(0), purchaseAt = LocalDateTime.of(2026, 12, 2, 10, 0),
        )

        assertEquals(listOf(NONE, link, StockLink(null, true), NONE), result.map { it.link })
        assertEquals(1, items().size)
    }

    private companion object {
        val NONE = StockLink(itemUid = null, picked = false)
    }
}
