package com.homebudget.app.data.bill

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.BillItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * Undo of Change past entries after one of its bills was changed again: nothing is undone and it says why.
 * Changes elsewhere don't matter. Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
class PastCategoryUndoLaterChangeTest {

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun cat(name: String) = repos.categories().observeCategories().first().first { it.name == name }.id

    private fun line(position: Int, description: String, amount: Long, categoryId: Long) =
        BillItem(position = position, description = description, amount = amount, categoryId = categoryId, included = true)

    private suspend fun post(repo: BillRepository, date: LocalDateTime, vararg lines: BillItem): Long {
        val cash = repos.accounts().observeAccounts().first().first().id
        val id = repo.createDraft(null, cash)
        repo.approve(repo.get(id)!!.copy(merchant = "Fake Mart", billDate = date), lines.toList())
        return id
    }

    /** A posted bill with one Veggie line (4,000, Vegetables) and one Milk line (5,600, Dairy & Eggs). */
    private suspend fun postedBill(date: LocalDateTime = nov18): Long = post(
        bills, date,
        line(0, "Veggie", 4_000, cat("Vegetables")),
        line(1, "Milk", 5_600, cat("Dairy & Eggs")),
    )

    /** Every row and History version Undo could write, in both spaces. */
    private suspend fun everything(): List<Any> = listOf(
        db.billDao().getAll(),
        db.billDao().getAllItems(),
        db.transactionDao().getAll(),
        db.familyAllocationDao().getAllTransactionMembersForBackup(),
        db.itemRuleDao().getAll(),
        db.entityVersionDao().getAll(),
    )

    private suspend fun assertRefused(
        bulkId: String,
        message: String = BillRepository.UNDO_REFUSED_CHANGED,
        repo: BillRepository = bills,
    ) {
        val before = everything()
        val refused = runCatching { repo.undoPastCategoryChange(bulkId) }.exceptionOrNull()
        assertTrue("expected a refusal, got $refused", refused is IntegrityException)
        assertEquals(message, refused?.message)
        assertEquals(before, everything())
    }

    private suspend fun expense(billId: Long, category: String) = cat(category).let { id ->
        db.transactionDao().getForBill(billId).single { it.categoryId == id }
    }

    @Test
    fun aLaterApprovalOfTheBillSurvivesUndo() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        bills.approve(
            bills.get(id)!!,
            bills.items(id).map { if (it.description == "Milk") it.copy(amount = 6_000) else it },
        )

        assertRefused(change.writeResult.bulkId)

        assertEquals(6_000L, bills.items(id).single { it.description == "Milk" }.amount)
        assertEquals(10_000L, db.transactionDao().getForBill(id).sumOf { it.amount })
    }

    @Test
    fun aLaterEditOfTheBillsExpenseSurvivesUndo() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        val transactions = repos.transactions()
        val expense = expense(id, "Dairy & Eggs")
        transactions.save(transactions.get(expense.id)!!.copy(note = "Fake later note"))

        assertRefused(change.writeResult.bulkId)

        assertTrue(db.transactionDao().getForBill(id).any { it.note == "Fake later note" })
    }

    @Test
    fun aLaterChangeOfForPeopleBlocksUndo() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        val person = repos.expenseFamily.addPerson("Fake Person A")
        val transactions = repos.transactions()
        transactions.save(transactions.get(expense(id, "Dairy & Eggs").id)!!, memberUids = setOf(person))

        assertRefused(change.writeResult.bulkId)
    }

    @Test
    fun aLaterDeleteOfTheExpenseBlocksUndo() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        repos.transactions().delete(expense(id, "Dairy & Eggs").id)

        assertRefused(change.writeResult.bulkId)

        assertTrue(db.transactionDao().getForBill(id).isEmpty())
    }

    @Test
    fun aLaterDeleteOfTheBillBlocksUndo() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        bills.delete(id)

        assertRefused(change.writeResult.bulkId)

        assertTrue(db.billDao().getAll().isEmpty())
    }

    @Test
    fun aLaterMoveToTheOtherSpaceBlocksUndo() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        repos.transactions().moveSpace(expense(id, "Dairy & Eggs").id, toPrivate = true)

        assertRefused(change.writeResult.bulkId)
    }

    @Test
    fun oneChangedBillStopsTheUndoOfEveryBill() = runTest {
        val first = postedBill()
        val second = postedBill(nov18.plusDays(1))
        val dairy = cat("Dairy & Eggs")
        val change = bills.changePastCategories("Veggie", dairy)
        bills.approve(bills.get(second)!!.copy(merchant = "Later Mart"), bills.items(second))

        assertRefused(change.writeResult.bulkId)

        assertTrue(bills.items(first).all { it.categoryId == dairy })
    }

    @Test
    fun aMonthClosedLaterBlocksTheWholeUndo() = runTest {
        postedBill(nov18.minusMonths(1))
        postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        repos.monthLocks.close(YearMonth.of(2026, 10))

        assertRefused(change.writeResult.bulkId, BillRepository.UNDO_REFUSED_MONTH_CLOSED)
    }

    @Test
    fun unrelatedChangesDoNotBlockUndo() = runTest {
        val id = postedBill()
        val dairy = cat("Dairy & Eggs")
        val veg = cat("Vegetables")
        val change = bills.changePastCategories("Veggie", dairy)

        // Another bill, a month without these bills, and writes to this one that change nothing Undo puts back.
        val other = post(bills, nov18, line(0, "Soap", 700, cat("Groceries")))
        bills.approve(bills.get(other)!!.copy(merchant = "Other Mart"), bills.items(other))
        repos.monthLocks.close(YearMonth.of(2026, 9))
        bills.rememberCategory("Veggie", cat("Dining"))
        val transactions = repos.transactions()
        transactions.save(transactions.get(expense(id, "Dairy & Eggs").id)!!)
        bills.setKeepUntil(id, nov18.plusYears(1))

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(listOf(veg, dairy), bills.items(id).map { it.categoryId })
        assertEquals(4_000L, expense(id, "Vegetables").amount)
        // The item rule saved later stays: Undo never writes rules.
        assertEquals(cat("Dining"), bills.learnedRules()["veggie"])
    }

    @Test
    fun undoWithNothingChangedPutsEveryBillBackAndASecondTapIsRefused() = runTest {
        val first = postedBill()
        val second = postedBill(nov18.plusDays(1))
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val change = bills.changePastCategories("Veggie", dairy)

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        listOf(first, second).forEach { id ->
            assertEquals(listOf(veg, dairy), bills.items(id).map { it.categoryId })
            assertEquals(4_000L, expense(id, "Vegetables").amount)
            assertEquals(5_600L, expense(id, "Dairy & Eggs").amount)
        }
        assertRefused(change.writeResult.bulkId, "Undo is no longer available.")
    }

    @Test
    fun aSecondTapAfterARefusalIsRefusedTheSameWay() = runTest {
        val id = postedBill()
        val change = bills.changePastCategories("Veggie", cat("Dairy & Eggs"))
        bills.approve(bills.get(id)!!.copy(merchant = "Later Mart"), bills.items(id))

        assertRefused(change.writeResult.bulkId)
        assertRefused(change.writeResult.bulkId)
    }

    @Test
    fun undoWorksInPrivateMode() = runTest {
        val spaceState = MutableStateFlow(Space.PRIVATE)
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = spaceState
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val privateBills = BillRepository(
            db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noOcr, writer,
            RoomExpenseFamilyRepository(db, clock, writer), space,
        )
        val wallet = AccountRepository(db, clock, writer, space).save(
            com.homebudget.app.domain.model.Account(
                name = "Fake Wallet", type = com.homebudget.app.domain.model.AccountType.CASH,
            ),
        )
        val id = privateBills.createDraft(null, wallet)
        val veg = cat("Vegetables")
        privateBills.approve(
            privateBills.get(id)!!.copy(merchant = "Fake Mart", billDate = nov18),
            listOf(line(0, "Veggie", 4_000, veg)),
        )
        val change = privateBills.changePastCategories("Veggie", cat("Dairy & Eggs"))

        privateBills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(listOf(veg), privateBills.items(id).map { it.categoryId })
        val expense = db.transactionDao().getForBill(id).single()
        assertEquals(veg, expense.categoryId)
        assertTrue(expense.isPrivate)
    }
}
