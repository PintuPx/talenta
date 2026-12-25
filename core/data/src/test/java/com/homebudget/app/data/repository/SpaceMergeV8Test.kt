package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.ItemAliasEntity
import com.homebudget.app.data.db.NotStockNameEntity
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.StockEventEntity
import com.homebudget.app.data.db.StockUseEntity
import com.homebudget.app.domain.inventory.StockEventKind
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** Making the shared space private merges what both spaces have under the same name (B7.md 3.9). Made-up data only. */
@RunWith(AndroidJUnit4::class)
class SpaceMergeV8Test {

    private lateinit var f: V8Fixture
    private val day1 = FloatingTime.toStored(LocalDateTime.of(2026, 11, 1, 0, 0))
    private val day2 = FloatingTime.toStored(LocalDateTime.of(2026, 11, 2, 0, 0))

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    private suspend fun rice(isPrivate: Boolean) = f.db.stockDao().insertItem(
        InventoryItemEntity(
            name = "Rice", nameKey = "rice", unit = StockUnit.KG, isPrivate = isPrivate, createdAt = 1, updatedAt = 1,
        ),
    )

    private fun use(item: Long, from: Long, quantity: Long, isPrivate: Boolean) = StockUseEntity(
        itemId = item, fromDate = from, quantityMilli = quantity, unit = StockUnit.G, days = 1, isPrivate = isPrivate,
    )

    private fun count(item: Long, quantity: Long, isPrivate: Boolean) = StockEventEntity(
        itemId = item, kind = StockEventKind.COUNT, quantityMilli = quantity, unit = StockUnit.KG, at = day1,
        isPrivate = isPrivate,
    )

    private fun listEntry(item: Long, name: String, isPrivate: Boolean) = ShoppingItemEntity(
        name = name, priority = ShoppingPriority.NEEDED, stockItemId = item, isPrivate = isPrivate,
        createdAt = 1, updatedAt = 1,
    )

    @Test
    fun riceInBothSpacesBecomesOnePrivateItemWithBothSetsOfRecords() = runTest {
        val db = f.db
        val stock = db.stockDao()
        val shared = rice(isPrivate = false)
        val own = rice(isPrivate = true)
        // Both have a use from day 1 and are on the list: the private row stays. Day 2 exists on the shared side only.
        stock.insertUse(
            listOf(
                use(own, day1, 500_000, true),
                use(shared, day1, 900_000, false),
                use(shared, day2, 700_000, false),
            ),
        )
        stock.insertAliases(
            listOf(
                ItemAliasEntity(key = "fake grain", itemId = own, isPrivate = true),
                ItemAliasEntity(key = "fake grain", itemId = shared),
                ItemAliasEntity(key = "fake basmati", itemId = shared),
            ),
        )
        stock.insertNotStockNames(
            listOf(NotStockNameEntity("fake bag", true), NotStockNameEntity("fake bag", false)),
        )
        stock.insertEvents(listOf(count(own, 10_000, true), count(shared, 4_000, false)))
        db.shoppingDao().insert(listEntry(own, "Own rice", true))
        db.shoppingDao().insert(listEntry(shared, "Shared rice", false))
        val cash = db.accountDao().getAll().first().id
        val vegetables = f.categoryId("Vegetables")
        val expense = f.expenseRow(cash)
        db.expenseLineDao().insertAll(
            listOf(
                ExpenseLineEntity(
                    transactionId = expense, position = 0, item = "Fake rice", categoryId = vegetables, amount = 1_000,
                    stockItemId = shared, stockPicked = true,
                ),
            ),
        )
        val bill = f.draftBillRow(cash)
        db.billDao().insertItem(
            BillItemEntity(
                billId = bill, position = 0, description = "Fake rice", amount = 1_000, categoryId = vegetables,
                included = true, stockItemId = shared, stockPicked = true,
            ),
        )

        SpaceTransitionRepository(db, f.writer).makeExistingSharedRowsPrivate()

        assertEquals(listOf(own), stock.getAllItems().map { it.id })
        assertTrue(stock.getAllItems().single().isPrivate)
        assertEquals(
            listOf(day1 to 500_000L, day2 to 700_000L),
            stock.getAllUse().sortedBy { it.fromDate }.map { it.fromDate to it.quantityMilli },
        )
        assertTrue(stock.getAllUse().all { it.itemId == own && it.isPrivate })
        assertEquals(listOf("fake basmati", "fake grain"), stock.getAllAliases().map { it.key }.sorted())
        assertTrue(stock.getAllAliases().all { it.itemId == own && it.isPrivate })
        assertEquals(listOf(NotStockNameEntity("fake bag", true)), stock.getAllNotStockNames())
        assertEquals(listOf(4_000L, 10_000L), stock.getAllEvents().map { it.quantityMilli }.sorted())
        assertTrue(stock.getAllEvents().all { it.itemId == own && it.isPrivate })
        assertEquals(listOf("Own rice"), db.shoppingDao().getAll().map { it.name })
        assertEquals(listOf<Long?>(own), db.expenseLineDao().getAll().map { it.stockItemId })
        assertEquals(listOf<Long?>(own), db.billDao().getAllItems().map { it.stockItemId })
    }

    @Test
    fun aPurposeWithTheSameNameIgnoringCaseBecomesThePrivateOne() = runTest {
        val db = f.db
        val own = db.purposeDao().insert(PurposeEntity(name = "Trip", isPrivate = true, createdAt = 1, updatedAt = 1))
        val shared = db.purposeDao().insert(PurposeEntity(name = "trip", createdAt = 1, updatedAt = 1))
        val other = db.purposeDao().insert(PurposeEntity(name = "Fake Repair", createdAt = 1, updatedAt = 1))
        val cash = db.accountDao().getAll().first().id
        val expense = f.expenseRow(cash)
        db.transactionDao().update(db.transactionDao().getById(expense)!!.copy(purposeId = shared))
        f.draftBillRow(cash)
        db.billDao().update(db.billDao().getAll().single().copy(purposeId = shared))

        SpaceTransitionRepository(db, f.writer).makeExistingSharedRowsPrivate()

        val purposes = db.purposeDao().getAll()
        assertEquals(listOf(own, other), purposes.map { it.id })
        assertTrue(purposes.all { it.isPrivate })
        assertEquals(own, db.transactionDao().getById(expense)!!.purposeId)
        assertEquals(own, db.billDao().getAll().single().purposeId)
    }
}
