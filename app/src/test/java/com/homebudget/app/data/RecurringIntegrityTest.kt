package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.RecurringRule
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Repeating rules may not start using archived accounts or categories that are no longer used. */
@RunWith(AndroidJUnit4::class)
class RecurringIntegrityTest {

    private lateinit var db: AppDatabase
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository
    private lateinit var recurring: RecurringRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    /** Starts after the fixed clock, so saving never posts an occurrence. */
    private val futureStart = LocalDateTime.parse("2026-12-05T09:00")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val repos = TestRepositories(db, clock)
        accounts = repos.accounts()
        categories = repos.categories()
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, monthLocks = repos.monthLocks)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun cat(name: String) = categories.observeCategories().first().first { it.name == name }.id
    private suspend fun cashId() = accounts.observeAccounts().first().first().id
    private suspend fun newAccount(name: String) = accounts.save(Account(name = name, type = AccountType.SAVINGS))

    private suspend fun expenseRule(accountId: Long, categoryId: Long) = RecurringRule(
        type = TransactionType.EXPENSE, amount = 1_000, accountId = accountId, categoryId = categoryId,
        frequency = Frequency.MONTHLY, startAt = futureStart,
    )

    private fun transferRule(from: Long, to: Long) = RecurringRule(
        type = TransactionType.TRANSFER, amount = 1_000, accountId = from, toAccountId = to,
        frequency = Frequency.MONTHLY, startAt = futureStart,
    )

    private suspend fun expectIntegrity(message: String, block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
    }

    @Test
    fun `new rule with an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        accounts.setArchived(bank, true)
        expectIntegrity("This account is archived") { recurring.save(expenseRule(bank, cat("Groceries"))) }
    }

    @Test
    fun `new transfer rule to an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        accounts.setArchived(bank, true)
        expectIntegrity("This account is archived") { recurring.save(transferRule(cashId(), bank)) }
    }

    @Test
    fun `new rule with an inactive category is refused`() = runTest {
        val groceries = cat("Groceries")
        categories.setActive(groceries, false)
        expectIntegrity("This category is no longer used") { recurring.save(expenseRule(cashId(), groceries)) }
    }

    @Test
    fun `editing a rule that keeps its archived account and inactive category is allowed`() = runTest {
        val bank = newAccount("Bank")
        val groceries = cat("Groceries")
        val id = recurring.save(expenseRule(bank, groceries))
        accounts.setArchived(bank, true)
        categories.setActive(groceries, false)

        val existing = recurring.get(id)!!
        recurring.save(existing.copy(note = "Updated", amount = 2_000))

        val saved = recurring.get(id)!!
        assertEquals("Updated", saved.note)
        assertEquals(2_000L, saved.amount)
        assertEquals(bank, saved.accountId)
        assertEquals(groceries, saved.categoryId)
    }

    @Test
    fun `editing a transfer rule that keeps its archived destination is allowed`() = runTest {
        val bank = newAccount("Bank")
        val id = recurring.save(transferRule(cashId(), bank))
        accounts.setArchived(bank, true)

        recurring.save(recurring.get(id)!!.copy(amount = 3_000))

        assertEquals(3_000L, recurring.get(id)!!.amount)
    }

    @Test
    fun `editing a rule to switch to an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        val id = recurring.save(expenseRule(cashId(), cat("Groceries")))
        accounts.setArchived(bank, true)

        expectIntegrity("This account is archived") { recurring.save(recurring.get(id)!!.copy(accountId = bank)) }
        assertEquals(cashId(), recurring.get(id)!!.accountId)
    }

    @Test
    fun `editing a rule to switch to an inactive category is refused`() = runTest {
        val dining = cat("Dining")
        val id = recurring.save(expenseRule(cashId(), cat("Groceries")))
        categories.setActive(dining, false)

        expectIntegrity("This category is no longer used") { recurring.save(recurring.get(id)!!.copy(categoryId = dining)) }
        assertEquals(cat("Groceries"), recurring.get(id)!!.categoryId)
    }

    @Test
    fun `new rule with active account and category is saved`() = runTest {
        val id = recurring.save(expenseRule(cashId(), cat("Groceries")))
        assertNotNull(recurring.get(id))
    }
}
