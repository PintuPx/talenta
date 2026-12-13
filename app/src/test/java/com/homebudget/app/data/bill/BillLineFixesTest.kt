package com.homebudget.app.data.bill

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.model.BillItem
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Missed item lines and learning, For people on re-approve, and Undo across closed months. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class BillLineFixesTest {

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val oct18 = LocalDateTime.of(2026, 10, 18, 19, 5)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = repos.bills()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun cat(name: String) = db.categoryDao().getAll().first { it.name == name }.id
    private suspend fun cashId() = db.accountDao().getAll().first().id

    private fun line(position: Int, description: String, amount: Long, categoryId: Long, systemAdded: Boolean = false) =
        BillItem(
            position = position, description = description, amount = amount, categoryId = categoryId,
            systemAdded = systemAdded,
        )

    private suspend fun post(date: LocalDateTime, vararg lines: BillItem): Long {
        val id = bills.createDraft(null, cashId())
        bills.approve(bills.get(id)!!.copy(merchant = "Fresh Mart", billDate = date), lines.toList())
        return id
    }

    private suspend fun expense(billId: Long, categoryId: Long) =
        db.transactionDao().getForBill(billId).firstOrNull { it.categoryId == categoryId }

    private suspend fun shares(transactionUid: String) = db.familyAllocationDao().getTransactionMembers(transactionUid)

    private suspend fun setFor(billId: Long, categoryId: Long, people: Set<String>) {
        val transactions = repos.transactions()
        transactions.save(
            transactions.getForBill(billId).first { it.categoryId == categoryId },
            memberUids = people,
        )
    }

    /** Re-approves the saved bill with the line named [description] moved to [categoryId]. */
    private suspend fun moveLine(billId: Long, description: String, categoryId: Long) {
        val items = bills.items(billId).map {
            if (it.description == description) it.copy(categoryId = categoryId) else it
        }
        bills.approve(bills.get(billId)!!, items)
    }

    @Test
    fun theMissedItemLineIsNeverLearnedOrMatched() = runTest {
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val id = post(nov18, line(0, "Rice", 1_000, veg), line(1, "Missed item", 200, veg, systemAdded = true))

        assertNull(bills.learnedRules()["missed item"])
        assertEquals(veg, bills.learnedRules()["rice"])
        assertEquals(0, bills.countPastCategoryMatches("Missed item", dining))
        val before = bills.items(id)

        val result = bills.changePastCategories("Missed item", dining)

        assertEquals(0, result.foundEntries)
        assertEquals(before, bills.items(id))
        repos.monthLocks.close(YearMonth.of(2026, 11))
        assertFalse(bills.hasClosedMonthMatches("Missed item", dining))
    }

    @Test
    fun reApproveCarriesForPeopleToTheNewGroupsExpense() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = post(nov18, line(0, "Rice", 10_000, veg), line(1, "Soap", 5_001, veg))
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        setFor(id, veg, setOf(a, b))

        moveLine(id, "Soap", dairy)

        val moved = expense(id, dairy)!!
        assertEquals(setOf(a, b), shares(moved.uid).map { it.personUid }.toSet())
        assertEquals(5_001L, shares(moved.uid).sumOf { it.shareAmount })
        assertEquals(10_000L, shares(expense(id, veg)!!.uid).sumOf { it.shareAmount })
    }

    @Test
    fun reApproveCarriesForPeopleWhenTheOldGroupIsEmptied() = runTest {
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val id = post(nov18, line(0, "Rice", 4_001, veg))
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        setFor(id, veg, setOf(a, b))
        val oldUid = expense(id, veg)!!.uid

        moveLine(id, "Rice", dining)

        assertNull(expense(id, veg))
        assertTrue(shares(oldUid).isEmpty())
        val moved = expense(id, dining)!!
        assertEquals(setOf(a, b), shares(moved.uid).map { it.personUid }.toSet())
        assertEquals(4_001L, shares(moved.uid).sumOf { it.shareAmount })
    }

    @Test
    fun reApproveKeepsTheTargetExpensesOwnForPeople() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = post(nov18, line(0, "Rice", 6_000, veg), line(1, "Soap", 1_000, veg), line(2, "Milk", 4_000, dairy))
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        setFor(id, veg, setOf(a))
        setFor(id, dairy, setOf(b))

        moveLine(id, "Soap", dairy)

        val target = expense(id, dairy)!!
        assertEquals(listOf(b), shares(target.uid).map { it.personUid })
        assertEquals(5_000L, shares(target.uid).sumOf { it.shareAmount })
    }

    @Test
    fun undoAfterAMonthWasClosedLeavesThatBillWholeAndReportsIt() = runTest {
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val october = post(oct18, line(0, "Rice", 1_000, veg))
        val november = post(nov18, line(0, "Rice", 2_000, veg))
        val change = bills.changePastCategories("Rice", dining)
        val octoberItems = bills.items(october)
        val octoberExpenses = db.transactionDao().getForBill(october)
        repos.monthLocks.close(YearMonth.of(2026, 10))

        val undo = bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(1, undo.skippedClosedMonths)
        assertTrue(undo.applied > 0)
        assertEquals(octoberItems, bills.items(october))
        assertEquals(octoberExpenses, db.transactionDao().getForBill(october))
        assertEquals(veg, bills.items(november).single().categoryId)
        assertEquals(listOf<Long?>(veg), db.transactionDao().getForBill(november).map { it.categoryId })
    }

    @Test
    fun undoIsRefusedAfterTheDataWasReplaced() = runTest {
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val id = post(nov18, line(0, "Rice", 2_000, veg))
        val change = bills.changePastCategories("Rice", dining)
        DataMaintenanceRepository.markDataReplaced(db)
        val items = bills.items(id)
        val expenses = db.transactionDao().getForBill(id)

        val refused = runCatching { bills.undoPastCategoryChange(change.writeResult.bulkId) }

        assertTrue(refused.exceptionOrNull() is IntegrityException)
        assertEquals(items, bills.items(id))
        assertEquals(expenses, db.transactionDao().getForBill(id))
    }

    @Test
    fun undoWithEveryMonthClosedChangesNothing() = runTest {
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val id = post(nov18, line(0, "Rice", 2_000, veg))
        val change = bills.changePastCategories("Rice", dining)
        repos.monthLocks.close(YearMonth.of(2026, 11))

        val undo = bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(1, undo.skippedClosedMonths)
        assertEquals(0, undo.applied)
        assertEquals(dining, bills.items(id).single().categoryId)
    }
}
