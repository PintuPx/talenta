package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.PostResult
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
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
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * A saved repeating transaction keeps posting to an account archived, or a category no longer used, after it was set
 * up: by Automatically add and by Raise. Nothing else may newly use one of these. Made-up data.
 */
@RunWith(AndroidJUnit4::class)
class RepeatingArchivedAccountTest {

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 11, 20)

    /** Cycle 0 is due on [today]; it is the only due cycle. */
    private val due = LocalDateTime.parse("2026-11-20T09:00")

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var recurring: RecurringRepository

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
        recurring = RecurringRepository(db, transactions, clock, repos.writer, monthLocks = repos.monthLocks)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun cat(name: String) = categories.observeCategories().first().first { it.name == name }.id
    private suspend fun newAccount(name: String) = accounts.save(Account(name = name, type = AccountType.SAVINGS))
    private suspend fun facts(id: Long) = recurring.observeRule(id).first()!!
    private suspend fun entries() = transactions.observeAll().first()

    /** A saved rule and the entry its cycle 0 must produce. */
    private data class Saved(val ruleId: Long, val expected: Transaction)

    private suspend fun expense(account: Long, category: Long) = Transaction(
        type = TransactionType.EXPENSE, amount = 12_345, accountId = account, categoryId = category,
        occurredAt = due, payee = "Sample Shop", note = "Monthly sample",
    )

    private suspend fun income(account: Long) = Transaction(
        type = TransactionType.INCOME, amount = 250_075, accountId = account, categoryId = cat("Salary"),
        occurredAt = due, payee = "Sample Payer", note = "Sample pay",
    )

    private fun transfer(from: Long, to: Long) = Transaction(
        type = TransactionType.TRANSFER, amount = 7_001, accountId = from, toAccountId = to,
        occurredAt = due, note = "Sample move",
    )

    private fun draft(t: Transaction) = RuleDraft(
        type = t.type, amount = t.amount, accountId = t.accountId, toAccountId = t.toAccountId,
        categoryId = t.categoryId, payee = t.payee, note = t.note, frequency = Frequency.MONTHLY,
        firstDue = due, mode = ExecutionMode.AUTO,
    )

    private suspend fun save(t: Transaction) = Saved(recurring.saveRule(draft(t)), t)

    // ---- The cases: the rule is saved first, then the account is archived or the category retired. ----

    private suspend fun expenseWithArchivedAccount(): Saved {
        val bank = newAccount("Sample Bank")
        val saved = save(expense(bank, cat("Groceries")))
        accounts.setArchived(bank, true)
        return saved
    }

    private suspend fun incomeWithArchivedAccount(): Saved {
        val bank = newAccount("Sample Bank")
        val saved = save(income(bank))
        accounts.setArchived(bank, true)
        return saved
    }

    private suspend fun transferWithArchivedSource(): Saved {
        val from = newAccount("Sample Bank")
        val to = newAccount("Sample Pot")
        val saved = save(transfer(from, to))
        accounts.setArchived(from, true)
        return saved
    }

    private suspend fun transferWithArchivedTarget(): Saved {
        val from = newAccount("Sample Bank")
        val to = newAccount("Sample Pot")
        val saved = save(transfer(from, to))
        accounts.setArchived(to, true)
        return saved
    }

    private suspend fun expenseWithRetiredMainCategory(): Saved {
        val dining = cat("Dining")
        val saved = save(expense(newAccount("Sample Bank"), dining))
        categories.setActive(dining, false)
        return saved
    }

    private suspend fun expenseWithRetiredGroup(): Saved {
        val vegetables = cat("Vegetables")
        val saved = save(expense(newAccount("Sample Bank"), vegetables))
        categories.setActive(vegetables, false)
        return saved
    }

    private suspend fun expenseInGroupOfRetiredMainCategory(): Saved {
        val groceries = cat("Groceries")
        val saved = save(expense(newAccount("Sample Bank"), cat("Vegetables")))
        categories.setActive(groceries, false)
        return saved
    }

    // ---- Checks ----

    private fun assertEntry(saved: Saved, actual: Transaction) {
        val expected = saved.expected
        assertEquals(expected.type, actual.type)
        assertEquals(expected.amount, actual.amount)
        assertEquals(expected.accountId, actual.accountId)
        assertEquals(expected.toAccountId, actual.toAccountId)
        assertEquals(expected.categoryId, actual.categoryId)
        assertEquals(false, actual.isRefund)
        assertEquals(expected.occurredAt, actual.occurredAt)
        assertEquals(expected.payee, actual.payee)
        assertEquals(expected.note, actual.note)
        assertEquals(saved.ruleId, actual.recurringId)
        assertEquals(0, actual.recurringCycle)
        assertNull(actual.billId)
    }

    private suspend fun assertRecorded(saved: Saved) {
        assertEntry(saved, entries().single())
        val f = facts(saved.ruleId)
        assertEquals(CycleState.RECORDED, f.records[0])
        val added = if (saved.expected.type == TransactionType.INCOME) CycleStatus.RECEIVED else CycleStatus.PAID
        assertEquals(added, CycleStatusRules.cycleStatus(f, 0, today))
    }

    private suspend fun assertAutomaticallyAdded(saved: Saved) {
        assertEquals(PostResult(posted = 1, due = 0), recurring.postDue(today))
        assertRecorded(saved)
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
        assertEquals(1, entries().size)
    }

    private suspend fun assertRaised(saved: Saved) {
        val id = recurring.saveForCycle(saved.expected, saved.ruleId, 0)
        assertTrue(id > 0)
        assertRecorded(saved)
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
        assertEquals(1, entries().size)
    }

    private suspend fun expectIntegrity(message: String, block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
    }

    private suspend fun assertRaiseRefused(message: String, ruleId: Long, txn: Transaction) {
        expectIntegrity(message) { recurring.saveForCycle(txn, ruleId, 0) }
        assertTrue(entries().isEmpty())
        assertNull(facts(ruleId).records[0])
    }

    // ---- Automatically add ----

    @Test
    fun `automatically add posts an expense whose account was archived`() = runTest {
        assertAutomaticallyAdded(expenseWithArchivedAccount())
    }

    @Test
    fun `automatically add posts an income whose account was archived`() = runTest {
        assertAutomaticallyAdded(incomeWithArchivedAccount())
    }

    @Test
    fun `automatically add posts a transfer whose source was archived`() = runTest {
        assertAutomaticallyAdded(transferWithArchivedSource())
    }

    @Test
    fun `automatically add posts a transfer whose destination was archived`() = runTest {
        assertAutomaticallyAdded(transferWithArchivedTarget())
    }

    @Test
    fun `automatically add posts an expense whose main category is no longer used`() = runTest {
        assertAutomaticallyAdded(expenseWithRetiredMainCategory())
    }

    @Test
    fun `automatically add posts an expense whose group is no longer used`() = runTest {
        assertAutomaticallyAdded(expenseWithRetiredGroup())
    }

    @Test
    fun `automatically add posts an expense in a group of a main category no longer used`() = runTest {
        assertAutomaticallyAdded(expenseInGroupOfRetiredMainCategory())
    }

    @Test
    fun `automatically add posts a private rule whose account was archived`() = runTest {
        val spaceState = MutableStateFlow(Space.PRIVATE)
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = spaceState
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val locks = RoomMonthLockRepository(db, clock, writer)
        val privateTransactions = TransactionRepository(db, clock, writer, family, space)
        val privateRecurring = RecurringRepository(db, privateTransactions, clock, writer, space, locks)
        val privateAccounts = AccountRepository(db, clock, writer, space, repos.defaultAccounts)

        val wallet = privateAccounts.save(Account(name = "Sample Wallet", type = AccountType.CASH))
        val expected = expense(wallet, cat("Groceries"))
        val saved = Saved(privateRecurring.saveRule(draft(expected)), expected)
        privateAccounts.setArchived(wallet, true)

        assertEquals(PostResult(posted = 1, due = 0), privateRecurring.postDue(today))
        assertEntry(saved, privateTransactions.observeAll().first().single())
        assertTrue(db.transactionDao().getAll().single().isPrivate)
        assertEquals(CycleState.RECORDED, privateRecurring.observeRule(saved.ruleId).first()!!.records[0])
        assertEquals(PostResult(posted = 0, due = 0), privateRecurring.postDue(today))
        assertEquals(1, privateTransactions.observeAll().first().size)
    }

    // ---- Raise ----

    @Test
    fun `raise saves an expense whose account was archived`() = runTest {
        assertRaised(expenseWithArchivedAccount())
    }

    @Test
    fun `raise saves an income whose account was archived`() = runTest {
        assertRaised(incomeWithArchivedAccount())
    }

    @Test
    fun `raise saves a transfer whose source was archived`() = runTest {
        assertRaised(transferWithArchivedSource())
    }

    @Test
    fun `raise saves a transfer whose destination was archived`() = runTest {
        assertRaised(transferWithArchivedTarget())
    }

    @Test
    fun `raise saves an expense whose main category is no longer used`() = runTest {
        assertRaised(expenseWithRetiredMainCategory())
    }

    @Test
    fun `raise saves an expense whose group is no longer used`() = runTest {
        assertRaised(expenseWithRetiredGroup())
    }

    @Test
    fun `raise saves an expense in a group of a main category no longer used`() = runTest {
        assertRaised(expenseInGroupOfRetiredMainCategory())
    }

    @Test
    fun `raise saves a private rule whose account was archived`() = runTest {
        val spaceState = MutableStateFlow(Space.PRIVATE)
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = spaceState
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val locks = RoomMonthLockRepository(db, clock, writer)
        val privateTransactions = TransactionRepository(db, clock, writer, family, space)
        val privateRecurring = RecurringRepository(db, privateTransactions, clock, writer, space, locks)
        val privateAccounts = AccountRepository(db, clock, writer, space, repos.defaultAccounts)

        val wallet = privateAccounts.save(Account(name = "Sample Wallet", type = AccountType.CASH))
        val expected = expense(wallet, cat("Groceries"))
        val saved = Saved(privateRecurring.saveRule(draft(expected)), expected)
        privateAccounts.setArchived(wallet, true)

        assertTrue(privateRecurring.saveForCycle(expected, saved.ruleId, 0) > 0)
        assertEntry(saved, privateTransactions.observeAll().first().single())
        assertTrue(db.transactionDao().getAll().single().isPrivate)
        assertEquals(CycleState.RECORDED, privateRecurring.observeRule(saved.ruleId).first()!!.records[0])
    }

    // ---- The cycle's own version decides what is kept ----

    /** Cycle 0 keeps [old]; the version from cycle 1 uses another account. */
    private suspend fun accountChangedFromTheNextCycle(): Pair<Saved, Long> {
        val old = newAccount("Sample Bank")
        val next = newAccount("Sample Pot")
        val saved = save(expense(old, cat("Groceries")))
        recurring.editRule(saved.ruleId, RuleEdit(accountId = next), today)
        assertEquals(listOf(0, 1), facts(saved.ruleId).versions.map { it.effectiveFrom })
        return saved to next
    }

    /** Cycle 0 keeps Dining; the version from cycle 1 uses Fuel. */
    private suspend fun categoryChangedFromTheNextCycle(): Pair<Saved, Long> {
        val fuel = cat("Fuel")
        val saved = save(expense(newAccount("Sample Bank"), cat("Dining")))
        recurring.editRule(saved.ruleId, RuleEdit(categoryId = Change(fuel)), today)
        assertEquals(listOf(0, 1), facts(saved.ruleId).versions.map { it.effectiveFrom })
        return saved to fuel
    }

    @Test
    fun `automatically add keeps the archived account of the cycle's own version`() = runTest {
        val (saved, _) = accountChangedFromTheNextCycle()
        accounts.setArchived(saved.expected.accountId, true)

        assertAutomaticallyAdded(saved)
    }

    @Test
    fun `raise keeps the archived account of the cycle's own version`() = runTest {
        val (saved, _) = accountChangedFromTheNextCycle()
        accounts.setArchived(saved.expected.accountId, true)

        assertRaised(saved)
    }

    @Test
    fun `automatically add keeps the retired category of the cycle's own version`() = runTest {
        val (saved, _) = categoryChangedFromTheNextCycle()
        categories.setActive(saved.expected.categoryId!!, false)

        assertAutomaticallyAdded(saved)
    }

    @Test
    fun `raise keeps the retired category of the cycle's own version`() = runTest {
        val (saved, _) = categoryChangedFromTheNextCycle()
        categories.setActive(saved.expected.categoryId!!, false)

        assertRaised(saved)
    }

    @Test
    fun `raise refuses the archived account of a later version`() = runTest {
        val (saved, next) = accountChangedFromTheNextCycle()
        accounts.setArchived(next, true)

        assertRaiseRefused("This account is archived", saved.ruleId, saved.expected.copy(accountId = next))
    }

    @Test
    fun `raise refuses the retired category of a later version`() = runTest {
        val (saved, fuel) = categoryChangedFromTheNextCycle()
        categories.setActive(fuel, false)

        assertRaiseRefused("This category is no longer used", saved.ruleId, saved.expected.copy(categoryId = fuel))
    }

    // ---- Still refused ----

    @Test
    fun `raise refuses a change to another archived account`() = runTest {
        val saved = expenseWithArchivedAccount()
        val other = newAccount("Sample Other")
        accounts.setArchived(other, true)

        assertRaiseRefused("This account is archived", saved.ruleId, saved.expected.copy(accountId = other))
    }

    @Test
    fun `raise refuses a change of a transfer source to another archived account`() = runTest {
        val saved = transferWithArchivedSource()
        val other = newAccount("Sample Other")
        accounts.setArchived(other, true)

        assertRaiseRefused("This account is archived", saved.ruleId, saved.expected.copy(accountId = other))
    }

    @Test
    fun `raise refuses a change of a transfer destination to another archived account`() = runTest {
        val saved = transferWithArchivedTarget()
        val other = newAccount("Sample Other")
        accounts.setArchived(other, true)

        assertRaiseRefused("This account is archived", saved.ruleId, saved.expected.copy(toAccountId = other))
    }

    @Test
    fun `raise refuses a change to another retired category`() = runTest {
        val saved = expenseWithRetiredMainCategory()
        val fuel = cat("Fuel")
        categories.setActive(fuel, false)

        assertRaiseRefused("This category is no longer used", saved.ruleId, saved.expected.copy(categoryId = fuel))
    }

    @Test
    fun `an ordinary new entry can't use the archived account of a rule`() = runTest {
        val saved = expenseWithArchivedAccount()

        expectIntegrity("This account is archived") { transactions.save(saved.expected) }
        assertTrue(entries().isEmpty())
    }

    @Test
    fun `an ordinary new entry can't use the retired category of a rule`() = runTest {
        val saved = expenseWithRetiredMainCategory()

        expectIntegrity("This category is no longer used") { transactions.save(saved.expected) }
        assertTrue(entries().isEmpty())
    }

    @Test
    fun `a closed month takes nothing from a rule with an archived account`() = runTest {
        val saved = expenseWithArchivedAccount()
        repos.monthLocks.close(YearMonth.of(2026, 11))

        assertEquals(PostResult(posted = 0, due = 1), recurring.postDue(today))
        assertRaiseRefused(
            "November 2026 is closed. Reopen the month to make changes.", saved.ruleId, saved.expected,
        )
    }

    @Test
    fun `a paused rule with an archived account adds nothing`() = runTest {
        val saved = expenseWithArchivedAccount()
        recurring.pause(saved.ruleId, today)
        val open = db.recurringDao().getOpenPause(saved.ruleId)!!
        db.recurringDao().updatePause(open.copy(fromCycle = 0))

        assertEquals(0, recurring.postDue(today).posted)
        assertRaiseRefused("Paused. Resume the repeating transaction first.", saved.ruleId, saved.expected)
    }

    @Test
    fun `a skipped cycle of a rule with an archived account adds nothing`() = runTest {
        val saved = expenseWithArchivedAccount()
        recurring.skip(saved.ruleId, 0)

        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
        expectIntegrity("This item was skipped. Undo the skip first.") {
            recurring.saveForCycle(saved.expected, saved.ruleId, 0)
        }
        assertTrue(entries().isEmpty())
        assertEquals(CycleState.SKIPPED, facts(saved.ruleId).records[0])
    }
}
