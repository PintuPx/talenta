package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Transactions may not start using archived accounts or categories that are no longer used, and
 * deleting the transactions of a posted bill keeps the bill status honest (including Undo).
 */
@RunWith(AndroidJUnit4::class)
class TransactionIntegrityTest {

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var bills: BillRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov10 = LocalDateTime.of(2026, 11, 10, 9, 0)
    private val billDate = LocalDateTime.of(2026, 11, 18, 19, 5)

    private val noRecognizer = object : BillTextRecognizer {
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
        accounts = repos.accounts()
        categories = repos.categories()
        transactions = repos.transactions()
        bills = BillRepository(db, clock, BillImageStore(context), noRecognizer, repos.writer, repos.expenseFamily)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun cat(name: String) = categories.observeCategories().first().first { it.name == name }.id
    private suspend fun cashId() = accounts.observeAccounts().first().first().id
    private suspend fun newAccount(name: String) = accounts.save(Account(name = name, type = AccountType.SAVINGS))

    private fun expense(accountId: Long, categoryId: Long, amount: Long = 1_000) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = accountId, categoryId = categoryId, occurredAt = nov10,
    )

    private suspend fun expectIntegrity(message: String, block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
    }

    private suspend fun billVersions(billId: Long): Int {
        val uid = db.billDao().getByIdInSpace(billId, false)!!.uid
        return db.entityVersionDao().latestApprovedForSpace("bill", uid, false)?.version ?: 0
    }

    /** Posts a bill with one line per category given; returns the bill id. */
    private suspend fun postedBill(vararg categoryIds: Long): Long {
        val id = bills.createDraft(null, cashId())
        val bill = bills.get(id)!!.copy(merchant = "Fresh Mart", billDate = billDate)
        val items = categoryIds.mapIndexed { i, c -> BillItem(position = i, description = "Item $i", amount = 1_000L + i, categoryId = c) }
        bills.approve(bill, items)
        return id
    }

    // --- Archived accounts and categories that are no longer used ---

    @Test
    fun `new transaction on an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        accounts.setArchived(bank, true)
        expectIntegrity("This account is archived") { transactions.save(expense(bank, cat("Groceries"))) }
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun `new transfer to an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        accounts.setArchived(bank, true)
        expectIntegrity("This account is archived") {
            transactions.save(
                Transaction(type = TransactionType.TRANSFER, amount = 500, accountId = cashId(), toAccountId = bank, occurredAt = nov10),
            )
        }
    }

    @Test
    fun `new transaction with an inactive category is refused`() = runTest {
        val groceries = cat("Groceries")
        categories.setActive(groceries, false)
        expectIntegrity("This category is no longer used") { transactions.save(expense(cashId(), groceries)) }
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun `editing an old transaction that keeps its archived account and inactive category works`() = runTest {
        val bank = newAccount("Bank")
        val groceries = cat("Groceries")
        val id = transactions.save(expense(bank, groceries))
        accounts.setArchived(bank, true)
        categories.setActive(groceries, false)

        transactions.save(transactions.get(id)!!.copy(amount = 2_500, note = "Corrected"))

        val saved = transactions.get(id)!!
        assertEquals(2_500L, saved.amount)
        assertEquals("Corrected", saved.note)
        assertEquals(bank, saved.accountId)
        assertEquals(groceries, saved.categoryId)
    }

    @Test
    fun `changing a transaction to an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        val id = transactions.save(expense(cashId(), cat("Groceries")))
        accounts.setArchived(bank, true)

        expectIntegrity("This account is archived") { transactions.save(transactions.get(id)!!.copy(accountId = bank)) }
        assertEquals(cashId(), transactions.get(id)!!.accountId)
    }

    @Test
    fun `changing a transaction to an inactive category is refused`() = runTest {
        val dining = cat("Dining")
        val id = transactions.save(expense(cashId(), cat("Groceries")))
        categories.setActive(dining, false)

        expectIntegrity("This category is no longer used") { transactions.save(transactions.get(id)!!.copy(categoryId = dining)) }
        assertEquals(cat("Groceries"), transactions.get(id)!!.categoryId)
    }

    @Test
    fun `undo of a deleted transaction on an archived account still works`() = runTest {
        val bank = newAccount("Bank")
        val id = transactions.save(expense(bank, cat("Groceries")))
        accounts.setArchived(bank, true)

        val removed = transactions.delete(id)!!
        transactions.restore(removed)

        assertNotNull(transactions.get(id))
    }

    // --- Posted bills and deleting their transactions ---

    @Test
    fun `deleting the only transaction of a posted bill sets the bill back to draft`() = runTest {
        val billId = postedBill(cat("Vegetables"))
        val before = billVersions(billId)
        val tx = transactions.getForBill(billId).single()

        transactions.delete(tx.id)

        assertEquals(BillStatus.DRAFT, bills.get(billId)!!.status)
        assertEquals(before + 1, billVersions(billId)) // the status change is recorded in history
    }

    @Test
    fun `deleting one of two transactions of a posted bill keeps it posted`() = runTest {
        val billId = postedBill(cat("Vegetables"), cat("Dairy & Eggs"))
        val txns = transactions.getForBill(billId)
        assertEquals(2, txns.size)

        transactions.delete(txns.first().id)

        assertEquals(BillStatus.POSTED, bills.get(billId)!!.status)
        assertEquals(1, transactions.getForBill(billId).size)
    }

    @Test
    fun `undo after deleting one of two transactions restores it and keeps the bill posted`() = runTest {
        val billId = postedBill(cat("Vegetables"), cat("Dairy & Eggs"))
        val removed = transactions.delete(transactions.getForBill(billId).first().id)!!

        transactions.restore(removed)

        assertEquals(BillStatus.POSTED, bills.get(billId)!!.status)
        assertEquals(2, transactions.getForBill(billId).size)
    }

    @Test
    fun `undo of the only transaction marks the bill posted again`() = runTest {
        val billId = postedBill(cat("Vegetables"))
        val removed = transactions.delete(transactions.getForBill(billId).single().id)!!
        assertEquals(BillStatus.DRAFT, bills.get(billId)!!.status)
        val afterDelete = billVersions(billId)

        transactions.restore(removed)

        assertEquals(BillStatus.POSTED, bills.get(billId)!!.status)
        assertEquals(listOf(removed.id), transactions.getForBill(billId).map { it.id })
        assertEquals(afterDelete + 1, billVersions(billId))
    }

    @Test
    fun `undo after the bill was posted again is refused`() = runTest {
        val veg = cat("Vegetables")
        val billId = postedBill(veg)
        val removed = transactions.delete(transactions.getForBill(billId).single().id)!!
        val draft = bills.get(billId)!!
        assertEquals(BillStatus.DRAFT, draft.status)
        bills.approve(draft, bills.items(billId))
        val reposted = transactions.getForBill(billId)
        assertEquals(1, reposted.size)

        expectIntegrity("This bill was posted again, so undo is no longer possible.") { transactions.restore(removed) }

        assertEquals(BillStatus.POSTED, bills.get(billId)!!.status)
        assertEquals(reposted.map { it.id }, transactions.getForBill(billId).map { it.id })
    }

    @Test
    fun `undo after the posted bill was posted again with the same line is refused`() = runTest {
        val billId = postedBill(cat("Vegetables"), cat("Dairy & Eggs"))
        val removed = transactions.delete(transactions.getForBill(billId).first().id)!!
        bills.approve(bills.get(billId)!!, bills.items(billId))
        assertEquals(2, transactions.getForBill(billId).size)

        expectIntegrity("This bill was posted again, so undo is no longer possible.") { transactions.restore(removed) }
        assertEquals(2, transactions.getForBill(billId).size)
    }

    // --- Refund on an expense from a bill (0.4.0 refund row bug) ---

    @Test
    fun `an expense from a bill can't be turned into a refund`() = runTest {
        val billId = postedBill(cat("Vegetables"))
        val tx = transactions.getForBill(billId).single()
        expectIntegrity("An expense from a bill can't be a refund") { transactions.save(tx.copy(isRefund = true)) }
        assertEquals(false, transactions.getForBill(billId).single().isRefund)
    }

    @Test
    fun `a new refund linked to a bill is refused`() = runTest {
        val billId = postedBill(cat("Vegetables"))
        expectIntegrity("An expense from a bill can't be a refund") {
            transactions.save(expense(cashId(), cat("Vegetables")).copy(isRefund = true, billId = billId))
        }
        assertEquals(1, transactions.getForBill(billId).size)
    }

    @Test
    fun `an old bill expense that is already a refund can be saved unchanged and switched off`() = runTest {
        val billId = postedBill(cat("Vegetables"))
        val id = transactions.getForBill(billId).single().id
        // Data saved before the rule existed: written straight to the table.
        db.transactionDao().update(db.transactionDao().getById(id)!!.copy(isRefund = true))
        val old = transactions.get(id)!!
        assertTrue(old.isRefund)

        transactions.save(old.copy(note = "kept"))
        assertTrue(transactions.get(id)!!.isRefund)
        transactions.save(transactions.get(id)!!.copy(isRefund = false))
        assertEquals(false, transactions.get(id)!!.isRefund)
    }

    @Test
    fun `undo restores an old bill refund unchanged`() = runTest {
        val billId = postedBill(cat("Vegetables"))
        val id = transactions.getForBill(billId).single().id
        db.transactionDao().update(db.transactionDao().getById(id)!!.copy(isRefund = true))
        val removed = transactions.delete(id)!!
        transactions.restore(removed)
        assertTrue(transactions.getForBill(billId).single().isRefund)
    }

    @Test
    fun `a refund not linked to a bill is still allowed`() = runTest {
        val id = transactions.save(expense(cashId(), cat("Groceries")).copy(isRefund = true))
        assertTrue(transactions.get(id)!!.isRefund)
    }
}
