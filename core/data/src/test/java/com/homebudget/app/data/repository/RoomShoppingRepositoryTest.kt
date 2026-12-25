package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.shopping.BoughtLine
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.TickedSuggestion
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
import java.time.ZoneOffset

/** The shopping list repository. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class RoomShoppingRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var shopping: RoomShoppingRepository

    private var identity = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val writer = VersionedWriter(
            db, clock,
            object : IdentityProvider {
                override suspend fun current() = identity
            },
            space, SnapshotJsonCodec(db),
        )
        shopping = RoomShoppingRepository(db, clock, writer, space)
    }

    @After
    fun tearDown() = db.close()

    private fun entry(
        name: String,
        quantityMilli: Long? = null,
        unit: StockUnit? = null,
        priority: ShoppingPriority = ShoppingPriority.NEEDED,
        buyBy: LocalDate? = null,
        stockItemUid: String? = null,
        groupId: Long? = null,
    ) = ShoppingEntry("", name, quantityMilli, unit, priority, buyBy, stockItemUid, groupId)

    private suspend fun stockItem(name: String, isPrivate: Boolean = false, categoryId: Long? = null): String {
        val item = InventoryItemEntity(
            name = name, nameKey = name.lowercase(), unit = StockUnit.KG, categoryId = categoryId,
            isPrivate = isPrivate, createdAt = 1, updatedAt = 1,
        )
        db.stockDao().insertItem(item)
        return item.uid
    }

    private fun ticked(uid: String, name: String, stockItemUid: String) =
        TickedSuggestion(uid, name, 2_000, StockUnit.KG, null, stockItemUid, LocalDate.of(2026, 11, 25))

    private fun bought(listUid: String, quantityMilli: Long?, unit: StockUnit?) =
        BoughtLine("Test line", quantityMilli, unit, null, listUid, null)

    private suspend fun list(): List<ShoppingEntry> = shopping.observeList().first()

    private suspend fun versions() = db.entityVersionDao().getAll().filter { it.entityType == "shopping_item" }

    private suspend fun expectRefusal(message: String, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected refusal: $message")
        } catch (expected: IntegrityException) {
            assertEquals(message, expected.message)
        }
    }

    private fun failOn(event: String, name: String) {
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER forced_failure BEFORE $event ON shopping_items WHEN NEW.name = '$name' " +
                "BEGIN SELECT RAISE(ABORT, 'forced'); END",
        )
    }

    private suspend fun expectFailure(block: suspend () -> Unit) {
        val failed = runCatching { block() }.isFailure
        assertTrue("expected the forced failure", failed)
    }

    @Test
    fun savedItemKeepsItsValuesAndTheListIsOrdered() = runTest {
        shopping.save(entry("Soap"))
        val rice = shopping.save(
            entry("  Rice  ", 5_000, StockUnit.KG, ShoppingPriority.MUST_BUY, LocalDate.of(2026, 11, 22)),
        )

        assertEquals(listOf("Rice", "Soap"), list().map { it.name })
        val stored = shopping.get(rice)!!
        assertEquals(5_000L, stored.quantityMilli)
        assertEquals(StockUnit.KG, stored.unit)
        assertEquals(LocalDate.of(2026, 11, 22), stored.buyBy)
    }

    @Test
    fun editKeepsTheUid() = runTest {
        val uid = shopping.save(entry("Rice"))

        assertEquals(uid, shopping.save(shopping.get(uid)!!.copy(name = "Brown rice")))

        assertEquals("Brown rice", list().single().name)
        assertEquals(listOf("ADD", "EDIT"), versions().sortedBy { it.version }.map { it.kind })
    }

    @Test
    fun invalidValuesAreRefused() = runTest {
        expectRefusal("Enter a name.") { shopping.save(entry("  ")) }
        expectRefusal("Enter a quantity for the unit") { shopping.save(entry("Rice", unit = StockUnit.KG)) }
        expectRefusal("Enter a quantity above 0") { shopping.save(entry("Rice", 0)) }
        expectRefusal("pcs needs a whole number") { shopping.save(entry("Eggs", 1_500, StockUnit.PCS)) }
        assertTrue(list().isEmpty())
    }

    @Test
    fun listedStockItemReturnsItsEntryAndWritesNothing() = runTest {
        val item = stockItem("Rice")
        val first = shopping.addStockItem(item)

        assertEquals(first, shopping.addStockItem(item))
        assertEquals(first, shopping.save(entry("Other name", stockItemUid = item)))

        assertEquals("Rice", list().single().name)
        assertEquals(1, versions().size)
    }

    @Test
    fun anUnlinkedEntryWithTheSameNameCountsAsListedAndStaysAsItIs() = runTest {
        val item = stockItem("Rice")
        val uid = shopping.save(entry("rICE", 2_000, StockUnit.KG, ShoppingPriority.MUST_BUY))
        val before = shopping.get(uid)

        assertEquals(uid, shopping.addStockItem(item))

        assertEquals(before, list().single())
        assertEquals(1, versions().size)
    }

    @Test
    fun theSameNameLinkedToAnotherStockItemIsNotAMatch() = runTest {
        val other = stockItem("Basmati")
        val item = stockItem("Rice")
        val linked = shopping.save(entry("Rice", stockItemUid = other))

        val added = shopping.addStockItem(item)

        assertEquals(setOf(linked, added), list().map { it.uid }.toSet())
        assertEquals(other, shopping.get(linked)!!.stockItemUid)
        assertEquals(item, shopping.get(added)!!.stockItemUid)
    }

    @Test
    fun prefillCountsMissingItemsAndDropsAGroupNoLongerUsed() = runTest {
        val categories = db.categoryDao().getAll()
        val vegetables = categories.first { it.name == "Vegetables" }
        val item = stockItem("Beans")
        val listed = shopping.save(
            entry("Beans", 1_000, StockUnit.KG, stockItemUid = item, groupId = vegetables.id),
        )
        db.openHelper.writableDatabase.execSQL("UPDATE categories SET active = 0 WHERE id = ${vegetables.id}")

        val prefill = shopping.forExpense(setOf(listed, "made-up-uid"))

        assertEquals(1, prefill.missing)
        val line = prefill.lines.single()
        assertNull(line.categoryId)
        assertEquals(StockLink(item, picked = false), line.link)
        assertEquals(1_000L, line.quantityMilli)
    }

    @Test
    fun deleteAndUndoKeepUidAndValues() = runTest {
        val item = stockItem("Rice")
        val uid = shopping.save(entry("Rice", 5_000, StockUnit.KG, stockItemUid = item))
        val before = shopping.get(uid)

        val deleted = shopping.delete(uid)
        assertTrue(list().isEmpty())
        shopping.restore(deleted)

        assertEquals(before, shopping.get(uid))
        expectRefusal("Undo is no longer available.") { shopping.restore(deleted) }
    }

    @Test
    fun undoIsRefusedWhenTheStockItemIsListedAgain() = runTest {
        val item = stockItem("Rice")
        val deleted = shopping.delete(shopping.addStockItem(item))
        val again = shopping.addStockItem(item)

        expectRefusal("Undo is no longer available.") { shopping.restore(deleted) }

        assertEquals(again, list().single().uid)
    }

    @Test
    fun suggestionsAreAddedAndListedOnesCounted() = runTest {
        val rice = stockItem("Rice")
        val oil = stockItem("Oil")
        shopping.addStockItem(oil)

        val result = shopping.addSuggestions(listOf(ticked("new-rice", "Rice", rice), ticked("new-oil", "Oil", oil)))

        assertEquals(listOf("new-rice"), result.added.map { it.uid })
        assertEquals(1, result.alreadyListed)
        assertEquals(2, list().size)
    }

    @Test
    fun aFailureWhileAddingSuggestionsAddsNone() = runTest {
        val rice = stockItem("Rice")
        val oil = stockItem("Oil")
        failOn("INSERT", "Oil")

        expectFailure {
            shopping.addSuggestions(listOf(ticked("new-rice", "Rice", rice), ticked("new-oil", "Oil", oil)))
        }

        assertTrue(list().isEmpty())
        assertTrue(versions().isEmpty())
    }

    @Test
    fun takeOffUsesTheListAsItIsNow() = runTest {
        val rice = shopping.save(entry("Rice", 5_000, StockUnit.KG))
        val soap = shopping.save(entry("Soap"))
        val salt = shopping.save(entry("Salt", 1_000, StockUnit.KG))
        val offer = ListOffer(
            list(),
            listOf(bought(rice, 3_000, StockUnit.KG), bought(soap, null, null), bought(salt, null, null)),
        )

        val update = shopping.takeOff(offer)

        assertEquals(listOf(soap), update.removed.map { it.uid })
        assertEquals(listOf(rice), update.reduced.map { it.uid })
        assertEquals(listOf(salt), update.unchanged.map { it.uid })
        assertEquals(2_000L, shopping.get(rice)!!.quantityMilli)
        assertNull(shopping.get(soap))
        assertEquals(1_000L, shopping.get(salt)!!.quantityMilli)
    }

    @Test
    fun aFailureWhileTakingOffLeavesTheListAsItWas() = runTest {
        val rice = shopping.save(entry("Rice", 5_000, StockUnit.KG))
        val soap = shopping.save(entry("Soap"))
        val before = list()
        val written = versions().size
        failOn("UPDATE", "Rice")

        expectFailure {
            shopping.takeOff(ListOffer(before, listOf(bought(soap, null, null), bought(rice, 3_000, StockUnit.KG))))
        }

        assertEquals(before, list())
        assertEquals(written, versions().size)
    }

    @Test
    fun theOtherSpaceIsNeverReadOrChanged() = runTest {
        val privateItem = stockItem("Tea", isPrivate = true)
        spaceState.value = Space.PRIVATE
        val secret = shopping.save(entry("Coffee", 1_000, StockUnit.KG))
        val deleted = shopping.delete(shopping.save(entry("Sugar")))
        spaceState.value = Space.SHARED

        assertNull(shopping.get(secret))
        assertEquals(1, shopping.forExpense(setOf(secret)).missing)
        expectRefusal("This item is no longer on the list.") { shopping.delete(secret) }
        expectRefusal("This item is no longer on the list.") {
            shopping.save(entry("Coffee").copy(uid = secret))
        }
        expectRefusal("This stock item is no longer available.") { shopping.addStockItem(privateItem) }
        expectRefusal("This stock item is no longer available.") {
            shopping.save(entry("Tea", stockItemUid = privateItem))
        }
        expectRefusal("This stock item is no longer available.") {
            shopping.addSuggestions(listOf(ticked("new-tea", "Tea", privateItem)))
        }
        expectRefusal("Undo is no longer available.") { shopping.restore(deleted) }
        val update = shopping.takeOff(ListOffer(emptyList(), listOf(bought(secret, null, null))))
        assertTrue(update.removed.isEmpty())
        assertTrue(list().isEmpty())

        spaceState.value = Space.PRIVATE
        assertEquals(listOf(secret), list().map { it.uid })
    }

    @Test
    fun aReadOnlyMemberCannotChangeTheSharedList() = runTest {
        val item = stockItem("Rice")
        val uid = shopping.save(entry("Soap"))
        val deleted = shopping.delete(shopping.save(entry("Salt")))
        val written = versions().size
        identity = WriteIdentity("reader", "Reader", FamilyRole.READ_ONLY, AppMode.SHARED)
        val message = "Read-only family members cannot change shared entries."

        expectRefusal(message) { shopping.save(entry("Tea")) }
        expectRefusal(message) { shopping.save(shopping.get(uid)!!.copy(name = "Bar soap")) }
        expectRefusal(message) { shopping.delete(uid) }
        expectRefusal(message) { shopping.restore(deleted) }
        expectRefusal(message) { shopping.addStockItem(item) }
        expectRefusal(message) { shopping.addSuggestions(listOf(ticked("new-rice", "Rice", item))) }
        expectRefusal(message) { shopping.takeOff(ListOffer(list(), listOf(bought(uid, null, null)))) }

        assertEquals(listOf("Soap"), list().map { it.name })
        assertEquals(written, versions().size)
    }
}
