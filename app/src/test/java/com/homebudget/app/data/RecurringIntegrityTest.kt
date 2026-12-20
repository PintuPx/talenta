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
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Repeating rules may not start using archived accounts or categories that are no longer used (0.5.0 Batch A, A6.1). */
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

    private val today = LocalDate.of(2026, 11, 20)

    private suspend fun expenseRule(accountId: Long, categoryId: Long) = RuleDraft(
        type = TransactionType.EXPENSE, amount = 1_000, accountId = accountId, categoryId = categoryId,
        frequency = Frequency.MONTHLY, firstDue = futureStart,
    )

    private fun transferRule(from: Long, to: Long) = RuleDraft(
        type = TransactionType.TRANSFER, amount = 1_000, accountId = from, toAccountId = to,
        frequency = Frequency.MONTHLY, firstDue = futureStart,
    )

    private suspend fun latest(id: Long) = recurring.observeRule(id).first()!!.versions.last()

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
        expectIntegrity("This account is archived") { recurring.saveRule(expenseRule(bank, cat("Groceries"))) }
    }

    @Test
    fun `new transfer rule to an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        accounts.setArchived(bank, true)
        expectIntegrity("This account is archived") { recurring.saveRule(transferRule(cashId(), bank)) }
    }

    @Test
    fun `new rule with an inactive category is refused`() = runTest {
        val groceries = cat("Groceries")
        categories.setActive(groceries, false)
        expectIntegrity("This category is no longer used") { recurring.saveRule(expenseRule(cashId(), groceries)) }
    }

    @Test
    fun `editing a rule that keeps its archived account and inactive category is allowed`() = runTest {
        val bank = newAccount("Bank")
        val groceries = cat("Groceries")
        val id = recurring.saveRule(expenseRule(bank, groceries))
        accounts.setArchived(bank, true)
        categories.setActive(groceries, false)

        recurring.editRule(id, RuleEdit(note = "Updated", amount = Change(2_000L)), today)

        val saved = latest(id)
        assertEquals("Updated", saved.note)
        assertEquals(2_000L, saved.amount)
        assertEquals(bank, saved.accountId)
        assertEquals(groceries, saved.categoryId)
    }

    @Test
    fun `editing a transfer rule that keeps its archived destination is allowed`() = runTest {
        val bank = newAccount("Bank")
        val id = recurring.saveRule(transferRule(cashId(), bank))
        accounts.setArchived(bank, true)

        recurring.editRule(id, RuleEdit(amount = Change(3_000L)), today)

        assertEquals(3_000L, latest(id).amount)
    }

    @Test
    fun `editing a rule to switch to an archived account is refused`() = runTest {
        val bank = newAccount("Bank")
        val id = recurring.saveRule(expenseRule(cashId(), cat("Groceries")))
        accounts.setArchived(bank, true)

        expectIntegrity("This account is archived") { recurring.editRule(id, RuleEdit(accountId = bank), today) }
        assertEquals(cashId(), latest(id).accountId)
    }

    @Test
    fun `editing a rule to switch to an inactive category is refused`() = runTest {
        val dining = cat("Dining")
        val id = recurring.saveRule(expenseRule(cashId(), cat("Groceries")))
        categories.setActive(dining, false)

        expectIntegrity("This category is no longer used") {
            recurring.editRule(id, RuleEdit(categoryId = Change(dining)), today)
        }
        assertEquals(cat("Groceries"), latest(id).categoryId)
    }

    @Test
    fun `new rule with active account and category is saved`() = runTest {
        val id = recurring.saveRule(expenseRule(cashId(), cat("Groceries")))
        assertNotNull(recurring.observeRule(id).first())
    }

    @Test
    fun `a rule never switches to an account of an investment type for income or expense`() = runTest {
        val fund = accounts.save(Account(name = "Fund", type = AccountType.INVESTMENT))
        expectIntegrity("Use a transfer to add or withdraw investment money.") {
            recurring.saveRule(expenseRule(fund, cat("Groceries")))
        }
    }
}
