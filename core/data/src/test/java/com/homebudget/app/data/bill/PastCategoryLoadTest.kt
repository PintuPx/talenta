package com.homebudget.app.data.bill

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.SnapshotReferences
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.toSnapshot
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.domain.bill.CategorySuggester
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * Change past entries reads only the lines that may match. Its results are compared with a plain reference
 * that loads every bill and line and lets [CategorySuggester.key] decide.
 */
@RunWith(AndroidJUnit4::class)
class PastCategoryLoadTest {

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    private var veg = 0L
    private var dairy = 0L
    private var dining = 0L
    private var cash = 0L

    private val october = LocalDateTime.of(2026, 10, 12, 9, 0)
    private val november = LocalDateTime.of(2026, 11, 18, 19, 0)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = repos.bills()
        val categories = repos.categories().observeCategories().first()
        veg = categories.first { it.name == "Vegetables" }.id
        dairy = categories.first { it.name == "Dairy & Eggs" }.id
        dining = categories.first { it.name == "Dining" }.id
        cash = repos.accounts().observeAccounts().first().first().id
    }

    @After
    fun tearDown() = db.close()

    private suspend fun bill(
        date: LocalDateTime,
        status: BillStatus = BillStatus.POSTED,
        isPrivate: Boolean = false,
    ): Long = db.billDao().insert(
        BillEntity(
            merchant = "Test Mart",
            billDate = FloatingTime.toStored(date),
            total = null,
            accountId = cash,
            imageFile = null,
            ocrText = null,
            status = status,
            createdAt = 0,
            updatedAt = 0,
            isPrivate = isPrivate,
        ),
    )

    private suspend fun line(
        billId: Long,
        position: Int,
        description: String,
        categoryId: Long?,
        included: Boolean = true,
        systemAdded: Boolean = false,
    ) {
        db.billDao().insertItem(
            BillItemEntity(
                billId = billId,
                position = position,
                description = description,
                amount = 1_000L + position,
                categoryId = categoryId,
                included = included,
                systemAdded = systemAdded,
            ),
        )
    }

    /** Returns the first bill, used as the excluded one. */
    private suspend fun mixedData(): Long {
        val first = bill(november)
        // Positions are inserted out of order, so line order differs from id order.
        line(first, 3, "Milk-Shake", dairy)
        line(first, 0, "Veggie 1kg", veg)
        line(first, 1, "TOMATO-RED 500 g", veg)
        line(first, 2, "Price", veg)
        line(first, 4, "rice", null)
        line(first, 5, "veggie", null)
        val second = bill(november)
        listOf(
            "Tomato red", "red tomato", "milk 2 shake", "Rice 5kg", "R\u0130CE", "r\u0130 ce", "ri ce",
            "\u212Aiwi", "KIWI 6 pcs", "\u00C9CLAIR", "caf\u00E9 au lait", "Cafe\u0301 au lait", "Tom4to",
            "50% off_", "x\u0000Veggie", "", "v", "123", "Bread",
        ).forEachIndexed { i, description -> line(second, i, description, veg) }
        line(second, 40, "Veggie", veg, included = false)
        line(second, 41, "Veggie", veg, systemAdded = true)
        line(second, 42, "Veggie", dairy)
        val closed = bill(october)
        line(closed, 0, "Veggie", veg)
        line(closed, 1, "rice", veg)
        line(bill(november, status = BillStatus.DRAFT), 0, "Veggie", veg)
        line(bill(november, isPrivate = true), 0, "Veggie", veg)
        repos.monthLocks.close(YearMonth.of(2026, 10))
        return first
    }

    /** As before: everything loaded, then filtered in Kotlin. Shared space. */
    private suspend fun referenceLines(description: String, categoryId: Long, excludeBillId: Long?): List<BillItemEntity> {
        val key = CategorySuggester.key(description)
        if (key.length < 2) return emptyList()
        val posted = db.billDao().getAll()
            .filter { !it.isPrivate && it.status == BillStatus.POSTED && it.id != excludeBillId }
            .mapTo(HashSet()) { it.id }
        return db.billDao().getAllItems().filter {
            it.billId in posted && it.included && !it.systemAdded && it.categoryId != categoryId &&
                CategorySuggester.key(it.description) == key
        }
    }

    private suspend fun isClosedBill(billId: Long): Boolean {
        val dates = db.transactionDao().getAll().filter { it.billId == billId }.map { it.occurredAt } +
            db.billDao().getById(billId)!!.billDate
        return dates.any { repos.monthLocks.isClosed(YearMonth.from(FloatingTime.fromStored(it))) }
    }

    @Test
    fun countAndClosedMonthCheckGiveTheSameResultsAsLoadingEverything() = runTest {
        val first = mixedData()
        val queries = listOf(
            "Veggie 1kg", "veggie", "TOMATO-RED 500 g", "Tomato Red", "Milk-Shake", "rice", "Price", "ri ce",
            "Kiwi", "\u212Aiwi", "\u00C9CLAIR", "caf au lait", "cafe au lait", "tom to", "50% off_", "Bread",
            "Nothing here", "123", "v", "", "x 1 kg",
        )
        for (query in queries) for (category in listOf(veg, dairy, dining)) for (exclude in listOf(null, first)) {
            val expected = referenceLines(query, category, exclude)
            val label = "$query / $category / $exclude"
            assertEquals(label, expected.size, bills.countPastCategoryMatches(query, category, exclude))
            val expectedClosed = expected.map { it.billId }.distinct().any { isClosedBill(it) }
            assertEquals(label, expectedClosed, bills.hasClosedMonthMatches(query, category, exclude))
        }
        // The cases that SQL's own case folding would miss are really in the data.
        assertEquals(3, bills.countPastCategoryMatches("ri ce", dining))
        assertEquals(2, bills.countPastCategoryMatches("Kiwi", dining))
    }

    @Test
    fun onlyLinesThatMayMatchAreRead() = runTest {
        mixedData()

        val read = db.billDao().getPastCategoryCandidates(false, dining, null, "%bread%")

        // Besides the match, only the lines SQL cannot judge: U+0130, U+212A and a zero character.
        assertTrue(read.any { it.description == "Bread" })
        assertTrue(
            read.all { line ->
                line.description == "Bread" || line.description.any { it == '\u0130' || it == '\u212A' || it == '\u0000' }
            },
        )
    }

    @Test
    fun changeAndUndoGiveTheSameLinesAndHistoryOrderAsLoadingEverything() = runTest {
        mixedData()
        val itemsBefore = db.billDao().getAllItems()
        val matches = referenceLines("Veggie", dining, null)
        val expected = matches.filterNot { isClosedBill(it.billId) }
        val expectedIds = expected.mapTo(HashSet()) { it.id }

        val result = bills.changePastCategories("Veggie", dining)

        assertEquals(matches.size, result.foundEntries)
        assertEquals(matches.size - expected.size, result.skippedClosedMonths)
        assertEquals(
            itemsBefore.map { if (it.id in expectedIds) it.copy(categoryId = dining) else it },
            db.billDao().getAllItems(),
        )
        val versions = db.entityVersionDao().getForBulk(result.writeResult.bulkId)
        assertEquals(expected.map { it.uid }, versions.filter { it.entityType == "bill_item" }.map { it.entityUid })
        assertTrue(db.transactionDao().getAll().isNotEmpty())

        bills.undoPastCategoryChange(result.writeResult.bulkId)

        assertEquals(itemsBefore, db.billDao().getAllItems())
        // These bills had no expense before the change, so Undo removes every one the change added.
        assertTrue(db.transactionDao().getAll().isEmpty())
    }

    @Test
    fun aLargeChangeAndItsUndoKeepEveryRowAndSnapshotRight() = runTest {
        db.withTransaction {
            repeat(150) {
                val id = bill(november)
                line(id, 0, "Veggie", veg)
                line(id, 1, "Tomato", veg)
                db.transactionDao().insert(
                    TransactionEntity(
                        type = TransactionType.EXPENSE, amount = 2_001, accountId = cash, toAccountId = null,
                        categoryId = veg, isRefund = false, occurredAt = FloatingTime.toStored(november), note = "typed",
                        payee = "Test Mart", createdAt = 0, updatedAt = 0, billId = id,
                    ),
                )
            }
        }
        val itemsBefore = db.billDao().getAllItems()
        val transactionsBefore = db.transactionDao().getAll()

        val change = bills.changePastCategories("Veggie", dining)

        assertEquals(150, change.changedEntries)
        val codec = SnapshotJsonCodec(db)
        val json = Json { encodeDefaults = true }
        val references = SnapshotReferences(
            accountUidsById = db.accountDao().getAll().associate { it.id to it.uid },
            categoryUidsById = db.categoryDao().getAll().associate { it.id to it.uid },
            billUidsById = db.billDao().getAll().associate { it.id to it.uid },
        )
        val items = db.billDao().getAllItems().associateBy { it.uid }
        val transactions = db.transactionDao().getAll().associateBy { it.uid }
        assertEquals(300, transactions.size)
        db.entityVersionDao().getForBulk(change.writeResult.bulkId).forEach { version ->
            val expected = if (version.entityType == "bill_item") {
                json.encodeToString(items.getValue(version.entityUid).toSnapshot(references))
            } else {
                json.encodeToString(transactions.getValue(version.entityUid).toSnapshot(references))
            }
            assertEquals(expected, version.snapshot)
            assertEquals(expected, codec.current(version.entityType, version.entityUid))
        }

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(itemsBefore, db.billDao().getAllItems())
        assertEquals(transactionsBefore, db.transactionDao().getAll())
    }

    @Test
    fun moreMatchesThanOneStatementTakesAreAllFound() = runTest {
        db.withTransaction {
            repeat(1_001) { line(bill(october), 0, "Veggie", veg) }
        }
        // Closed, so the change reads every bill and line but writes none.
        repos.monthLocks.close(YearMonth.of(2026, 10))

        assertEquals(1_001, bills.countPastCategoryMatches("Veggie", dining))
        assertTrue(bills.hasClosedMonthMatches("Veggie", dining))
        val result = bills.changePastCategories("Veggie", dining)

        assertEquals(1_001, result.foundEntries)
        assertEquals(1_001, result.skippedClosedMonths)
        assertEquals(0, result.changedEntries)
    }
}
