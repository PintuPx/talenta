package com.homebudget.app.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.PurchaseRepository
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
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupFile
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.backup.BackupValidator
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CalendarRanges
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.PostResult
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.recurring.ScheduleChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Budgets, repeating transactions, purchases and backup v3 against an in-memory Room database. */
@RunWith(AndroidJUnit4::class)
class PlanningRepositoryTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var images: BillImageStore
    private lateinit var transactions: TransactionRepository
    private lateinit var categories: CategoryRepository
    private lateinit var accounts: AccountRepository
    private lateinit var budgets: BudgetRepository
    private lateinit var recurring: RecurringRepository
    private lateinit var bills: BillRepository
    private lateinit var repos: TestRepositories
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files[source] ?: throw java.io.IOException("missing")
        override suspend fun delete(target: String) { files.remove(target) }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        images = BillImageStore(context)
        repos = TestRepositories(db, clock)
        transactions = repos.transactions()
        categories = repos.categories()
        accounts = repos.accounts()
        budgets = BudgetRepository(db, repos.writer)
        recurring = RecurringRepository(db, transactions, clock, repos.writer, monthLocks = repos.monthLocks)
        bills = BillRepository(db, clock, images, noOcr, repos.writer, repos.expenseFamily)
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    private suspend fun cat(name: String) = categories.observeCategories().first().first { it.name == name }.id
    private suspend fun cashId() = accounts.observeAccounts().first().first().id
    private suspend fun bankId() = accounts.save(Account(name = "Bank", type = AccountType.SAVINGS))
    private fun at(s: String) = LocalDateTime.parse(s)
    private fun later(iso: String) = Clock.fixed(Instant.parse(iso), ZoneOffset.UTC)
    private suspend fun expectIntegrity(block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) { /* expected */ }
    }

    private val nov = YearMonth.of(2026, 11)
    private val oct = YearMonth.of(2026, 10)

    // ---- Budgets ----

    @Test
    fun budgetSaveRejectsInvalidInput() = runTest {
        val groceries = cat("Groceries")
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 0)) }
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = -5)) }
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = Money.MAX_AMOUNT + 1)) }
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = cat("Salary"), limit = 1_000)) }
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = 99_999, limit = 1_000)) }
        assertTrue(budgets.observeForMonth(nov).first().isEmpty())
        // The maximum itself is allowed.
        budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = Money.MAX_AMOUNT))
        assertEquals(Money.MAX_AMOUNT, budgets.observeForMonth(nov).first().single().limit)
    }

    @Test
    fun budgetIsUniquePerMonthAndCategory() = runTest {
        val groceries = cat("Groceries")
        val id1 = budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 10_000))
        // A second Add for the same category is refused, never merged silently (D5.2).
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 20_000)) }
        assertEquals(listOf(10_000L), budgets.observeForMonth(nov).first().map { it.limit })
        // Only on purpose does it replace the other budget.
        val id2 = budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 20_000), replaceExisting = true)
        assertEquals(id1, id2)
        val list = budgets.observeForMonth(nov).first()
        assertEquals(1, list.size)
        assertEquals(20_000L, list.single().limit)

        // Another month or category is a separate budget.
        budgets.save(BudgetLimit(month = oct, categoryId = groceries, limit = 5_000))
        budgets.save(BudgetLimit(month = nov, categoryId = cat("Dining"), limit = 5_000))
        assertEquals(2, budgets.observeForMonth(nov).first().size)
        assertEquals(1, budgets.observeForMonth(oct).first().size)
    }

    @Test
    fun overallBudgetIsAlsoUniqueAndEditsKeepId() = runTest {
        val id1 = budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 100_000))
        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 120_000)) }
        val id2 = budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 120_000), replaceExisting = true)
        assertEquals(id1, id2)
        assertEquals(listOf(120_000L), budgets.observeForMonth(nov).first().map { it.limit })

        // Editing the budget itself is not a duplicate and needs no replace.
        val existing = budgets.observeForMonth(nov).first().single()
        budgets.save(existing.copy(limit = 130_000))
        assertEquals(listOf(130_000L), budgets.observeForMonth(nov).first().map { it.limit })
    }

    @Test
    fun findDuplicateReturnsTheOtherBudgetOfTheMonthAndCategoryOnly() = runTest {
        val groceries = cat("Groceries")
        budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 10_000))
        budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 50_000))
        val stored = budgets.observeForMonth(nov).first().first { it.categoryId == groceries }

        assertEquals(10_000L, budgets.findDuplicate(BudgetLimit(month = nov, categoryId = groceries, limit = 1))?.limit)
        assertEquals(50_000L, budgets.findDuplicate(BudgetLimit(month = nov, categoryId = null, limit = 1))?.limit)
        assertNull(budgets.findDuplicate(stored)) // the budget itself is not its duplicate
        assertNull(budgets.findDuplicate(BudgetLimit(month = oct, categoryId = groceries, limit = 1)))
        assertNull(budgets.findDuplicate(BudgetLimit(month = nov, categoryId = cat("Dining"), limit = 1)))
    }

    @Test
    fun editingABudgetOntoAnotherCategoryNeedsReplaceAndThenMerges() = runTest {
        val groceries = cat("Groceries")
        val dining = cat("Dining")
        budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 10_000))
        budgets.save(BudgetLimit(month = nov, categoryId = dining, limit = 3_000))
        val diningBudget = budgets.observeForMonth(nov).first().first { it.categoryId == dining }

        expectIntegrity { budgets.save(diningBudget.copy(categoryId = groceries, limit = 7_000)) }
        assertEquals(setOf(groceries to 10_000L, dining to 3_000L), budgets.observeForMonth(nov).first().map { it.categoryId!! to it.limit }.toSet())

        budgets.save(diningBudget.copy(categoryId = groceries, limit = 7_000), replaceExisting = true)
        val list = budgets.observeForMonth(nov).first()
        assertEquals(1, list.size)
        assertEquals(groceries, list.single().categoryId)
        assertEquals(7_000L, list.single().limit)
    }

    @Test
    fun inactiveCategoriesAreRefusedButExistingBudgetsStayEditable() = runTest {
        val dining = cat("Dining")
        val existingId = budgets.save(BudgetLimit(month = nov, categoryId = dining, limit = 3_000))
        categories.setActive(dining, false)

        expectIntegrity { budgets.save(BudgetLimit(month = oct, categoryId = dining, limit = 1_000)) }
        assertTrue(budgets.observeForMonth(oct).first().isEmpty())
        // The budget that already exists keeps its category and can still be edited (D5.8).
        budgets.save(BudgetLimit(id = existingId, month = nov, categoryId = dining, limit = 4_000))
        assertEquals(listOf(4_000L), budgets.observeForMonth(nov).first().map { it.limit })
    }

    @Test
    fun aGroupUnderAnInactiveMainGroupIsRefused() = runTest {
        // "Groceries" is a main group; the seeded group "Vegetables" sits inside it.
        val vegetables = cat("Vegetables")
        val parent = db.categoryDao().getById(vegetables)!!.parentId
        assertNotNull(parent)
        categories.setActive(parent!!, false)

        expectIntegrity { budgets.save(BudgetLimit(month = nov, categoryId = vegetables, limit = 1_000)) }
        assertTrue(budgets.observeForMonth(nov).first().isEmpty())
    }

    @Test
    fun budgetDelete() = runTest {
        val id = budgets.save(BudgetLimit(month = nov, categoryId = cat("Groceries"), limit = 10_000))
        budgets.delete(id)
        assertTrue(budgets.observeForMonth(nov).first().isEmpty())
    }

    @Test
    fun budgetCopyAddsMissingAndSkipsExisting() = runTest {
        val groceries = cat("Groceries")
        val dining = cat("Dining")
        budgets.save(BudgetLimit(month = oct, categoryId = groceries, limit = 10_000))
        budgets.save(BudgetLimit(month = oct, categoryId = dining, limit = 4_000))
        budgets.save(BudgetLimit(month = oct, categoryId = null, limit = 50_000))
        budgets.save(BudgetLimit(month = nov, categoryId = groceries, limit = 99_000)) // already budgeted

        assertEquals(2, budgets.copy(oct, nov))

        val byCat = budgets.observeForMonth(nov).first().associate { it.categoryId to it.limit }
        assertEquals(mapOf(groceries to 99_000L, dining to 4_000L, null to 50_000L), byCat)
        assertTrue(budgets.observeForMonth(nov).first().all { it.month == nov })
        assertEquals(0, budgets.copy(oct, nov)) // idempotent
    }

    @Test
    fun observeLatestMonthBefore() = runTest {
        assertNull(budgets.observeLatestMonthBefore(nov).first())
        budgets.save(BudgetLimit(month = YearMonth.of(2026, 8), categoryId = null, limit = 1_000))
        budgets.save(BudgetLimit(month = oct, categoryId = null, limit = 1_000))
        budgets.save(BudgetLimit(month = YearMonth.of(2026, 12), categoryId = null, limit = 1_000))
        assertEquals(oct, budgets.observeLatestMonthBefore(nov).first())
        assertEquals(YearMonth.of(2026, 8), budgets.observeLatestMonthBefore(oct).first())
        assertNull(budgets.observeLatestMonthBefore(YearMonth.of(2026, 8)).first())
    }

    // ---- Recurring (0.5.0 Batch A, A6.1): rules on v7, statuses and actions through the pure rules ----

    private val today = LocalDate.of(2026, 11, 20)

    private suspend fun rentDraft(
        first: String = "2026-09-20T09:00",
        amount: Long? = 50_000,
        mode: ExecutionMode = ExecutionMode.ASK,
        amountMode: AmountMode = AmountMode.FIXED,
    ) = RuleDraft(
        type = TransactionType.EXPENSE, amountMode = amountMode, amount = amount, accountId = cashId(),
        categoryId = cat("Groceries"), frequency = Frequency.MONTHLY, firstDue = at(first), mode = mode,
    )

    private suspend fun rentTxn(on: String, amount: Long = 50_000) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = cashId(), categoryId = cat("Groceries"),
        occurredAt = at(on),
    )

    private suspend fun facts(id: Long) = recurring.observeRule(id).first()!!

    private suspend fun calendar() = recurring.observeCalendar(Space.SHARED, today, today, today).first()

    private suspend fun versionCount() = db.entityVersionDao().getAll().size

    @Test
    fun ruleSaveValidatesLikeATransaction() = runTest {
        val base = rentDraft()
        expectIntegrity { recurring.saveRule(base.copy(categoryId = null)) }
        expectIntegrity { recurring.saveRule(base.copy(categoryId = cat("Salary"))) } // wrong kind
        expectIntegrity { recurring.saveRule(base.copy(categoryId = 99_999)) }
        expectIntegrity { recurring.saveRule(base.copy(amount = 0)) }
        expectIntegrity { recurring.saveRule(base.copy(amount = null)) } // fixed needs an amount
        expectIntegrity { recurring.saveRule(base.copy(amount = Money.MAX_AMOUNT + 1)) }
        expectIntegrity { recurring.saveRule(base.copy(accountId = 99_999)) }
        expectIntegrity { recurring.saveRule(base.copy(interval = 0)) }
        expectIntegrity { recurring.saveRule(base.copy(interval = 367)) }
        expectIntegrity { recurring.saveRule(base.copy(billOffsetDays = 28)) } // monthly: below 28 days only
        expectIntegrity { recurring.saveRule(base.copy(billOffsetDays = -1)) }
        expectIntegrity { // income has no bill date (V1)
            recurring.saveRule(base.copy(type = TransactionType.INCOME, categoryId = cat("Salary"), billOffsetDays = 3))
        }
        expectIntegrity { recurring.saveRule(base.copy(isRefund = true, amountMode = AmountMode.VARIABLE)) }
        expectIntegrity {
            recurring.saveRule(base.copy(type = TransactionType.TRANSFER, categoryId = null, toAccountId = cashId()))
        }
        expectIntegrity { recurring.saveRule(base.copy(type = TransactionType.TRANSFER, categoryId = null, toAccountId = null)) }
        assertTrue(calendar().isEmpty())
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun savingAPastRulePostsNothingAndStartsAsAskMeFirst() = runTest {
        val id = recurring.saveRule(rentDraft())
        assertTrue(id > 0)
        assertTrue(transactions.observeAll().first().isEmpty())
        val f = facts(id)
        assertEquals(ExecutionMode.ASK, f.mode)
        assertEquals(0, f.trackedFrom)
        assertNull(f.endCycle)
        assertEquals(1, f.versions.size)
        assertEquals(0, f.versions.single().anchorCycle)
        assertEquals(at("2026-09-20T09:00"), f.versions.single().startAt)
        assertEquals(listOf(0, 1, 2), CycleStatusRules.dueCycles(f, today))
        assertEquals(PostResult(posted = 0, due = 3), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun upgradedV6RulesAreAskAndNothingIsPosted() = runTest {
        // A v6 rule (3 posted, monthly from 20 Sep) and one paused rule, put on v7 through LegacyRuleMapping (D3.3).
        suspend fun insertLegacy(posted: Int, active: Boolean): Long {
            val m = com.homebudget.app.domain.recurring.LegacyRuleMapping.map(
                com.homebudget.app.domain.recurring.LegacyRule(
                    type = TransactionType.EXPENSE, amount = 50_000, accountId = cashId(), toAccountId = null,
                    categoryId = cat("Groceries"), isRefund = false, note = "", payee = "",
                    frequency = Frequency.MONTHLY, interval = 1, startAt = at("2026-09-20T09:00"),
                    postedCount = posted, active = active, amountChanges = false, updatedAt = 1,
                ),
            )
            val rule = com.homebudget.app.data.db.RecurringRuleEntity(
                createdAt = 1, updatedAt = 1, executionMode = m.mode, trackedFromCycle = m.trackedFrom,
            )
            val ruleId = db.recurringDao().insert(rule)
            val v = m.version
            db.recurringDao().insertVersion(
                com.homebudget.app.data.db.RecurringRuleVersionEntity(
                    ruleId = ruleId, effectiveFromCycle = v.effectiveFrom, anchorCycle = v.anchorCycle, type = v.type,
                    amountMode = v.amountMode, amount = v.amount, accountId = v.accountId, toAccountId = v.toAccountId,
                    categoryId = v.categoryId, isRefund = v.isRefund, note = v.note, payee = v.payee,
                    frequency = v.frequency, interval = v.interval,
                    startAt = com.homebudget.app.data.db.FloatingTime.toStored(v.startAt),
                    billOffsetDays = v.billOffsetDays, createdAt = 1,
                ),
            )
            m.pause?.let {
                db.recurringDao().insertPause(
                    com.homebudget.app.data.db.RecurringPauseEntity(
                        ruleId = ruleId, fromCycle = it.fromCycle, toCycle = null, pausedAt = it.pausedAt, resumedAt = null,
                    ),
                )
            }
            return ruleId
        }
        val caughtUp = insertLegacy(posted = 3, active = true) // next cycle 3 = 20 Dec
        val behind = insertLegacy(posted = 1, active = true) // cycles 1 (20 Oct) and 2 (20 Nov) were never posted
        val paused = insertLegacy(posted = 1, active = false)

        assertTrue(calendar().all { it.mode == ExecutionMode.ASK })
        assertEquals(PostResult(posted = 0, due = 2), recurring.postDue(today)) // only `behind` has due cycles
        assertTrue(transactions.observeAll().first().isEmpty())
        assertEquals(emptyList<Int>(), CycleStatusRules.dueCycles(facts(caughtUp), today))
        assertEquals(listOf(1, 2), CycleStatusRules.dueCycles(facts(behind), today))
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(facts(paused), 1, today))
        assertTrue(recurring.hasLiveRules())
    }

    @Test
    fun savingACycleTwiceCreatesOneTransactionAndKeepsTheLink() = runTest {
        val id = recurring.saveRule(rentDraft())
        val txnId = recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        assertTrue(txnId > 0)
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0) }

        val txns = transactions.observeAll().first()
        assertEquals(1, txns.size)
        assertEquals(id, txns.single().recurringId)
        assertEquals(0, txns.single().recurringCycle)
        val f = facts(id)
        assertEquals(CycleState.RECORDED, f.records[0])
        assertEquals(CycleStatus.PAID, CycleStatusRules.cycleStatus(f, 0, today))
        assertEquals(txnId, f.linked.getValue(0).transactionId)
    }

    @Test
    fun twoSavesOfTheSameCycleAtOnceCreateOneTransaction() = runTest {
        val id = recurring.saveRule(rentDraft())
        val results = coroutineScope {
            List(2) {
                async(Dispatchers.IO) { runCatching { recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0) } }
            }.awaitAll()
        }
        assertEquals(1, results.count { it.isSuccess })
        assertTrue(results.single { it.isFailure }.exceptionOrNull() is IntegrityException)
        assertEquals(1, transactions.observeAll().first().size)
    }

    @Test
    fun payingMoreThanTheEstimateKeepsTheEstimate() = runTest {
        val id = recurring.saveRule(rentDraft(amount = 8_000, amountMode = AmountMode.VARIABLE))
        recurring.saveForCycle(rentTxn("2026-09-20T09:00", amount = 9_250), id, 0)

        assertEquals(9_250L, transactions.observeAll().first().single().amount)
        assertEquals(8_000L, facts(id).versions.single().amount)
        // A variable rule is never added automatically.
        recurring.setMode(id, ExecutionMode.AUTO)
        assertEquals(0, recurring.postDue(today).posted)
    }

    @Test
    fun aVariableRuleWithoutAnEstimateIsAllowed() = runTest {
        val id = recurring.saveRule(rentDraft(amount = null, amountMode = AmountMode.VARIABLE))
        assertNull(facts(id).versions.single().amount)
    }

    @Test
    fun raisingChecksTheCycleAndTheType() = runTest {
        val id = recurring.saveRule(rentDraft())
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, -1) } // below trackedFrom: no such cycle
        // A type change is refused.
        expectIntegrity {
            recurring.saveForCycle(
                rentTxn("2026-09-20T09:00").copy(type = TransactionType.INCOME, categoryId = cat("Salary")), id, 0,
            )
        }
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-09-20T09:00"), 99_999, 0) }
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun automaticallyAddPostsTheOneDueCycleOnce() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        assertEquals(PostResult(posted = 1, due = 0), recurring.postDue(today))
        val txn = transactions.observeAll().first().single()
        assertEquals(at("2026-11-20T09:00"), txn.occurredAt)
        assertEquals(id, txn.recurringId)
        assertEquals(0, txn.recurringCycle)
        assertEquals(CycleState.RECORDED, facts(id).records[0])
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
        assertEquals(1, transactions.observeAll().first().size)
    }

    @Test
    fun automaticallyAddPostsNothingWhenTwoAreDue() = runTest {
        recurring.saveRule(rentDraft(first = "2026-10-20T09:00", mode = ExecutionMode.AUTO))
        assertEquals(PostResult(posted = 0, due = 2), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun askMeFirstRulesNeverPost() = runTest {
        recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.ASK))
        assertEquals(PostResult(posted = 0, due = 1), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun aDeletedTransactionIsOwedAgainButNeverAddedAutomatically() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        recurring.postDue(today)
        val txn = transactions.observeAll().first().single()
        transactions.delete(txn.id)

        val f = facts(id)
        assertEquals(CycleStatus.OPEN, CycleStatusRules.cycleStatus(f, 0, today))
        assertEquals(CycleState.RECORDED, f.records[0])
        assertEquals(PostResult(posted = 0, due = 1), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun aClosedMonthIsNeverReopenedAndNothingIsAddedToIt() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-05T09:00", mode = ExecutionMode.AUTO))
        repos.monthLocks.close(nov)

        assertEquals(PostResult(posted = 0, due = 1), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
        assertTrue(recurring.cycleDetails(id, 0, today).first()!!.dueMonthClosed)
        try {
            recurring.saveForCycle(rentTxn("2026-11-05T09:00"), id, 0)
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("November 2026 is closed. Reopen the month to make changes.", e.message)
        }
        assertTrue(repos.monthLocks.isClosed(nov))
        assertTrue(transactions.observeAll().first().isEmpty())

        // Add to current month: the entry is dated in an open month and still belongs to the cycle.
        recurring.saveForCycle(rentTxn("2026-12-01T09:00"), id, 0)
        assertEquals(CycleStatus.PAID, CycleStatusRules.cycleStatus(facts(id), 0, today))
        assertTrue(repos.monthLocks.isClosed(nov))
    }

    @Test
    fun skipAndUndoSkipWorkInAClosedMonth() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-05T09:00"))
        repos.monthLocks.close(nov)

        recurring.skip(id, 0)
        assertEquals(CycleState.SKIPPED, facts(id).records[0])
        assertEquals(CycleStatus.SKIPPED, CycleStatusRules.cycleStatus(facts(id), 0, today))
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-12-01T09:00"), id, 0) } // raise only after Undo skip
        recurring.undoSkip(id, 0)
        assertNull(facts(id).records[0])
        assertTrue(repos.monthLocks.isClosed(nov))
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun aPaidCycleCannotBeSkipped() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        expectIntegrity { recurring.skip(id, 0) }
        expectIntegrity { recurring.skip(id, -1) } // no such cycle
    }

    @Test
    fun aSkippedCycleThatWasNeverRecordedIsDueAgainAfterUndoSkipAndAutoPostsItOnce() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        recurring.skip(id, 0)
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today)) // skipped: nothing to post
        assertTrue(transactions.observeAll().first().isEmpty())

        recurring.undoSkip(id, 0)
        assertNull(facts(id).records[0])
        assertEquals(PostResult(posted = 1, due = 0), recurring.postDue(today))
        assertEquals(CycleState.RECORDED, facts(id).records[0])
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today)) // idempotent
        assertEquals(1, transactions.observeAll().first().size)
    }

    @Test
    fun aRecordedCycleWhoseEntryWasDeletedCannotBeSkippedSoItIsNeverPostedTwice() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        recurring.postDue(today)
        transactions.delete(transactions.observeAll().first().single().id)
        assertEquals(CycleState.RECORDED, facts(id).records[0])

        expectIntegrity { recurring.skip(id, 0) } // would overwrite the only proof that it was recorded
        assertEquals(CycleState.RECORDED, facts(id).records[0])
        recurring.undoSkip(id, 0) // nothing to undo
        assertEquals(CycleState.RECORDED, facts(id).records[0])
        assertEquals(PostResult(posted = 0, due = 1), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun undoSkipOfACycleThatHasAnEntryKeepsItRecordedAndNothingIsPostedTwice() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        recurring.saveForCycle(rentTxn("2026-11-20T09:00"), id, 0)
        // A skip record next to an existing entry (for example an entry restored after the skip).
        val stored = db.recurringDao().getCycle(id, 0)!!
        db.recurringDao().updateCycle(stored.copy(state = CycleState.SKIPPED))

        recurring.undoSkip(id, 0)
        assertEquals(CycleState.RECORDED, facts(id).records[0])
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-11-20T09:00"), id, 0) }
        assertEquals(1, transactions.observeAll().first().size)
        assertEquals(CycleStatus.PAID, CycleStatusRules.cycleStatus(facts(id), 0, today))
    }

    @Test
    fun peopleAreSavedWithTheRuleAndGetEqualSharesWhenAdded() = runTest {
        val family = repos.expenseFamily
        val a = family.addPerson("Fake Person A")
        val b = family.addPerson("Fake Person B")
        val id = recurring.saveRule(
            rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO).copy(memberUids = setOf(a, b)),
        )
        assertEquals(setOf(a, b), facts(id).memberUids)
        assertEquals(1, recurring.rulesForMember(a))

        recurring.postDue(today)
        val txn = transactions.observeAll().first().single()
        assertEquals(listOf(25_000L, 25_000L), transactions.memberShares(txn.id).map { it.amount })

        // Raise keeps them too.
        val id2 = recurring.saveRule(rentDraft(first = "2026-10-20T09:00").copy(memberUids = setOf(a, b)))
        recurring.saveForCycle(rentTxn("2026-10-20T09:00", 10_001), id2, 0, memberUids = setOf(a, b))
        val raised = transactions.observeAll().first().first { it.recurringId == id2 }
        assertEquals(setOf(a, b), transactions.memberShares(raised.id).map { it.personUid }.toSet())
    }

    @Test
    fun automaticPostingGivesTheExtraPaisaToTheFirstInMemberOrder() = runTest {
        val family = repos.expenseFamily
        val asha = family.addPerson("Asha")
        val kabir = family.addPerson("Kabir")
        recurring.saveRule(
            rentDraft(first = "2026-11-20T09:00", amount = 50_001, mode = ExecutionMode.AUTO)
                .copy(memberUids = setOf(asha, kabir)),
        )
        family.reorderPeople(listOf(kabir, asha))

        recurring.postDue(today)

        val txn = transactions.observeAll().first().single()
        assertEquals(
            mapOf(kabir to 25_001L, asha to 25_000L),
            transactions.memberShares(txn.id).associate { it.personUid to it.amount },
        )
    }

    @Test
    fun anInactivePersonIsLeftOutWhenAdded() = runTest {
        val family = repos.expenseFamily
        val a = family.addPerson("Fake Person A")
        val b = family.addPerson("Fake Person B")
        val id = recurring.saveRule(
            rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO).copy(memberUids = setOf(a, b)),
        )
        family.deactivatePerson(b)

        recurring.postDue(today)

        val txn = transactions.observeAll().first().single()
        assertEquals(listOf(a to 50_000L), transactions.memberShares(txn.id).map { it.personUid to it.amount })
        assertEquals(id, txn.recurringId)
        // An inactive person can't be chosen for a new rule, and only expenses have people.
        expectIntegrity { recurring.saveRule(rentDraft().copy(memberUids = setOf(b))) }
        expectIntegrity { recurring.saveRule(rentDraft().copy(memberUids = setOf("missing"))) }
        expectIntegrity {
            recurring.saveRule(
                rentDraft().copy(type = TransactionType.INCOME, categoryId = cat("Salary"), memberUids = setOf(a)),
            )
        }
    }

    @Test
    fun editingAmountKeepsEarlierCyclesAtTheOldAmount() = runTest {
        val id = recurring.saveRule(rentDraft())
        listOf("2026-09-20T09:00", "2026-10-20T09:00", "2026-11-20T09:00").forEachIndexed { n, on ->
            recurring.saveForCycle(rentTxn(on), id, n)
        }

        recurring.editRule(id, RuleEdit(amount = Change(60_000L)), today)

        val f = facts(id)
        assertEquals(2, f.versions.size)
        assertEquals(3, f.versions.last().effectiveFrom)
        assertEquals(0, f.versions.last().anchorCycle)
        assertEquals(60_000L, f.versions.last().amount)
        assertEquals(50_000L, CycleSchedule.versionFor(f, 2).amount) // earlier cycles keep the old amount
        assertEquals(60_000L, CycleSchedule.versionFor(f, 3).amount)
        assertTrue(transactions.observeAll().first().all { it.amount == 50_000L }) // history untouched
        assertEquals(at("2026-12-20T09:00"), CycleSchedule.dueAt(f, 3))
    }

    @Test
    fun editingBeforeAnyCycleStartedUpdatesTheVersionInPlace() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-12-05T09:00"))
        recurring.editRule(id, RuleEdit(amount = Change(70_000L), note = "Fake note"), today)
        val f = facts(id)
        assertEquals(1, f.versions.size)
        assertEquals(70_000L, f.versions.single().amount)
        assertEquals("Fake note", f.versions.single().note)
    }

    @Test
    fun anEditWithNoChangeWritesNothing() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        val before = versionCount()
        val unchanged = facts(id)

        recurring.editRule(id, RuleEdit(), today)
        recurring.editRule(id, RuleEdit(amount = Change(50_000L), payee = "", note = ""), today) // same values

        assertEquals(before, versionCount())
        assertEquals(unchanged, facts(id))
    }

    @Test
    fun anEditKeepsEveryFieldItDidNotChange() = runTest {
        val bank = bankId()
        val id = recurring.saveRule(
            rentDraft().copy(payee = "Fake Landlord", note = "Fake note", toAccountId = null, billOffsetDays = 5),
        )
        recurring.setMode(id, ExecutionMode.AUTO)
        recurring.pause(id, today)
        val before = facts(id)

        recurring.editRule(id, RuleEdit(accountId = bank), today)

        val after = facts(id)
        val latest = after.versions.last()
        assertEquals(bank, latest.accountId)
        assertEquals("Fake Landlord", latest.payee)
        assertEquals("Fake note", latest.note)
        assertEquals(5, latest.billOffsetDays)
        assertEquals(before.versions.last().categoryId, latest.categoryId)
        assertEquals(before.versions.last().startAt, latest.startAt)
        assertEquals(ExecutionMode.AUTO, after.mode)
        assertEquals(before.pauses, after.pauses) // an edit never writes pause state
        assertEquals(before.trackedFrom, after.trackedFrom)
        assertEquals(before.records, after.records)
    }

    @Test
    fun aPausedRuleStaysPausedAfterAnEdit() = runTest {
        val id = recurring.saveRule(rentDraft())
        listOf("2026-09-20T09:00", "2026-10-20T09:00", "2026-11-20T09:00").forEachIndexed { n, on ->
            recurring.saveForCycle(rentTxn(on), id, n)
        }
        recurring.pause(id, today)
        assertEquals(3, facts(id).pauses.single().fromCycle)

        recurring.editRule(id, RuleEdit(amount = Change(60_000L)), today)

        val f = facts(id)
        assertEquals(1, f.pauses.size)
        assertNull(f.pauses.single().toCycle)
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(f, 3, today))
        assertEquals(0, recurring.postDue(today).due)
    }

    @Test
    fun resumeNeverAddsMissedDatesAndDeletesAnEmptyPause() = runTest {
        val id = recurring.saveRule(rentDraft(mode = ExecutionMode.AUTO))
        listOf("2026-09-20T09:00", "2026-10-20T09:00", "2026-11-20T09:00").forEachIndexed { n, on ->
            recurring.saveForCycle(rentTxn(on), id, n)
        }
        recurring.pause(id, today)
        recurring.resume(id, today) // nothing was paused: the pause row goes
        assertTrue(facts(id).pauses.isEmpty())

        recurring.pause(id, today)
        val later = LocalDate.of(2027, 1, 20)
        recurring.resume(id, later)
        val f = facts(id)
        assertEquals(1, f.pauses.size)
        assertEquals(3, f.pauses.single().fromCycle)
        assertEquals(4, f.pauses.single().toCycle) // 20 Jan 2027 is cycle 4: owed again
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(f, 3, later))
        assertEquals(CycleStatus.OPEN, CycleStatusRules.cycleStatus(f, 4, later))
        assertEquals(PostResult(posted = 1, due = 0), recurring.postDue(later)) // only the cycle due that day
        assertEquals(4, transactions.observeAll().first().size)
    }

    @Test
    fun editingAMonthEndRuleKeepsTheDayAcrossVersions() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2027-01-31T09:00"))
        recurring.saveForCycle(rentTxn("2027-01-31T09:00"), id, 0)
        val feb1 = LocalDate.of(2027, 2, 1)

        recurring.editRule(id, RuleEdit(amount = Change(60_000L)), feb1)

        val f = facts(id)
        assertEquals(1, f.versions.last().effectiveFrom)
        assertEquals(0, f.versions.last().anchorCycle) // copied: the 31st is kept
        assertEquals(LocalDate.of(2027, 2, 28), CycleSchedule.due(f, 1))
        assertEquals(LocalDate.of(2027, 3, 31), CycleSchedule.due(f, 2))
    }

    @Test
    fun movingTheNextDateEarlierNeverPostsTwice() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-05T09:00"))
        recurring.saveForCycle(rentTxn("2026-11-05T09:00"), id, 0)
        val nov10 = LocalDate.of(2026, 11, 10)
        val versionsBefore = facts(id).versions

        try {
            recurring.editRule(
                id, RuleEdit(schedule = ScheduleChange(at("2026-11-01T09:00"), Frequency.MONTHLY, 1)), nov10,
            )
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("Pick a date after Tue, 10 Nov 2026.", e.message)
        }
        assertEquals(versionsBefore, facts(id).versions)

        recurring.editRule(id, RuleEdit(schedule = ScheduleChange(at("2026-12-01T09:00"), Frequency.MONTHLY, 1)), nov10)
        val f = facts(id)
        assertEquals(1, f.versions.last().effectiveFrom)
        assertEquals(1, f.versions.last().anchorCycle)
        assertEquals(at("2026-12-01T09:00"), CycleSchedule.dueAt(f, 1))
        assertEquals(1, transactions.observeAll().first().size) // November has one rent
    }

    @Test
    fun deleteKeepThemKeepsOutstandingCyclesRaisableAndTheHistory() = runTest {
        val id = recurring.saveRule(rentDraft(mode = ExecutionMode.AUTO))
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)

        recurring.delete(id, keepOutstanding = true, today = today)

        val f = facts(id)
        assertTrue(f.deleted)
        assertEquals(3, f.endCycle) // cycle 3 (20 Dec) is the first one that no longer exists
        assertEquals(CycleState.KEPT, f.records[1])
        assertEquals(CycleState.KEPT, f.records[2])
        assertEquals(CycleStatus.OVERDUE, CycleStatusRules.cycleStatus(f, 1, today))
        assertEquals(CycleStatus.OPEN, CycleStatusRules.cycleStatus(f, 2, today))
        assertEquals(1, calendar().size) // still shown: its kept cycles can be raised
        assertEquals(0, recurring.postDue(today).posted) // nothing is added automatically for a deleted rule
        assertEquals(setOf(id), transactions.observeAll().first().mapNotNull { it.recurringId }.toSet()) // link kept

        recurring.saveForCycle(rentTxn("2026-10-20T09:00"), id, 1)
        assertEquals(CycleStatus.PAID, CycleStatusRules.cycleStatus(facts(id), 1, today))
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-12-20T09:00"), id, 3) } // ended
        expectIntegrity { recurring.editRule(id, RuleEdit(amount = Change(1L)), today) }
    }

    @Test
    fun deleteSkipThemSkipsOutstandingCyclesAndKeepsTheSkippedDates() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.delete(id, keepOutstanding = false, today = today)

        val f = facts(id)
        assertEquals(setOf(CycleState.SKIPPED), f.records.values.toSet())
        assertEquals(3, f.records.size)
        assertEquals(listOf(id), calendar().map { it.ruleId }) // the skipped dates stay
        assertTrue(!recurring.hasLiveRules())
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-10-20T09:00"), id, 1) }
        recurring.delete(id, keepOutstanding = true, today = today) // deleting again changes nothing
        assertEquals(setOf(CycleState.SKIPPED), facts(id).records.values.toSet())
    }

    @Test
    fun deletingARuleKeepsItsTransactionsAndLinks() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00"))
        recurring.saveForCycle(rentTxn("2026-11-20T09:00"), id, 0)
        recurring.delete(id, keepOutstanding = false, today = today)
        val txns = transactions.observeAll().first()
        assertEquals(1, txns.size)
        assertEquals(id, txns.single().recurringId)
        assertEquals(0, txns.single().recurringCycle)
    }

    @Test
    fun aDeletedRuleKeepsItsPaidAndSkippedDates() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-10-05T09:00"))
        recurring.saveForCycle(rentTxn("2026-10-05T09:00"), id, 0)
        recurring.skip(id, 1)
        recurring.delete(id, keepOutstanding = false, today = today)

        val rules = calendar()
        assertEquals(CycleStatus.PAID, CalendarRanges.itemsOn(rules, LocalDate.of(2026, 10, 5), today).single().status)
        assertEquals(CycleStatus.SKIPPED, CalendarRanges.itemsOn(rules, LocalDate.of(2026, 11, 5), today).single().status)
        assertEquals(CycleStatus.PAID, recurring.cycleDetails(id, 0, today).first()!!.status)
        assertEquals(CycleStatus.SKIPPED, recurring.cycleDetails(id, 1, today).first()!!.status)
        assertNull(recurring.cycleDetails(id, 2, today).first())
        expectIntegrity { recurring.undoSkip(id, 1) }
        assertEquals(CycleState.SKIPPED, facts(id).records[1])
    }

    @Test
    fun aDeletedRuleDoesNotShowACycleWhoseEntryWasDeleted() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-05T09:00"))
        recurring.saveForCycle(rentTxn("2026-11-05T09:00"), id, 0)
        transactions.delete(transactions.observeAll().first().single().id)
        recurring.delete(id, keepOutstanding = false, today = today)

        assertTrue(calendar().isEmpty())
        assertNull(recurring.cycleDetails(id, 0, today).first())
    }

    @Test
    fun aDeletedRuleKeepsAnEntryFromBeforeCycleNumbers() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-12-05T09:00"))
        recurring.saveForCycle(rentTxn("2026-11-05T09:00"), id, 0)
        val row = db.transactionDao().getForRecurringCycle(id, 0)!!
        db.transactionDao().update(row.copy(recurringCycle = null))
        recurring.delete(id, keepOutstanding = false, today = today)

        val item = CalendarRanges.itemsOn(calendar(), LocalDate.of(2026, 11, 5), today).single()
        assertEquals(CycleStatus.PAID, item.status)
    }

    @Test
    fun aKeptCycleOfADeletedRuleCanBeSkipped() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.delete(id, keepOutstanding = true, today = today)

        recurring.skip(id, 1)

        assertEquals(CycleState.SKIPPED, facts(id).records[1])
        assertEquals(CycleState.KEPT, facts(id).records[2])
        assertEquals(CycleStatus.SKIPPED, recurring.cycleDetails(id, 1, today).first()!!.status)
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-10-20T09:00"), id, 1) }
    }

    @Test
    fun accountInUseByARuleCannotBeDeletedEvenAfterTheRuleIsDeleted() = runTest {
        val bank = bankId()
        val id = recurring.saveRule(rentDraft(first = "2026-12-01T09:00").copy(accountId = bank))
        assertFalse(accounts.deleteIfUnused(bank))
        recurring.delete(id, keepOutstanding = false, today = today)
        assertFalse(accounts.deleteIfUnused(bank)) // the deleted rule keeps its versions, which still use the account
    }

    @Test
    fun transferRuleCanBeRaisedAsATransfer() = runTest {
        val bank = bankId()
        val id = recurring.saveRule(
            RuleDraft(
                type = TransactionType.TRANSFER, amount = 1_000, accountId = cashId(), toAccountId = bank,
                frequency = Frequency.WEEKLY, firstDue = at("2026-11-06T08:00"),
            ),
        )
        val txn = Transaction(
            type = TransactionType.TRANSFER, amount = 1_000, accountId = cashId(), toAccountId = bank,
            occurredAt = at("2026-11-06T08:00"),
        )
        recurring.saveForCycle(txn, id, 0)
        val saved = transactions.observeAll().first().single()
        assertTrue(saved.type == TransactionType.TRANSFER && saved.toAccountId == bank && saved.categoryId == null)
        assertEquals(id, saved.recurringId)
    }

    @Test
    fun aRuleThatCanNoLongerBePostedStaysDueAndPostsNothing() = runTest {
        val id = recurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        // Expenses can't come out of an investment account. Set directly: saving the account refuses this change.
        val account = db.accountDao().getById(cashId())!!
        db.accountDao().update(account.copy(type = AccountType.INVESTMENT))

        assertEquals(PostResult(posted = 0, due = 1), recurring.postDue(today))
        assertTrue(transactions.observeAll().first().isEmpty())
        assertNull(facts(id).records[0])
    }

    @Test
    fun rulesStayInTheirOwnSpace() = runTest {
        // A shared rule is invisible and untouchable from Private mode, and the other way round.
        val spaceState = MutableStateFlow(Space.SHARED)
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = spaceState
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val spaceWriter = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, spaceWriter)
        val locks = RoomMonthLockRepository(db, clock, spaceWriter)
        val spaceTransactions = TransactionRepository(db, clock, spaceWriter, family, space)
        val spaceRecurring = RecurringRepository(db, spaceTransactions, clock, spaceWriter, space, locks)
        val spaceAccounts = AccountRepository(db, clock, spaceWriter, space, repos.defaultAccounts)

        val sharedId = spaceRecurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO))
        spaceState.value = Space.PRIVATE
        val wallet = spaceAccounts.save(Account(name = "Fake Wallet", type = AccountType.CASH))
        // A private rule can't use the shared account, and a shared rule can't use the private one.
        expectIntegrity { spaceRecurring.saveRule(rentDraft()) }
        val privateId = spaceRecurring.saveRule(rentDraft(first = "2026-11-20T09:00", mode = ExecutionMode.AUTO).copy(accountId = wallet))
        assertTrue(spaceRecurring.observeRule(privateId).first()!!.isPrivate)
        assertNull(spaceRecurring.observeRule(sharedId).first())
        assertEquals(listOf(privateId), spaceRecurring.observeCalendar(Space.PRIVATE, today, today, today).first().map { it.ruleId })
        expectIntegrity { spaceRecurring.skip(sharedId, 0) }

        // Private mode posts only the private rule.
        assertEquals(1, spaceRecurring.postDue(today).posted)
        assertEquals(privateId, spaceTransactions.observeAll().first().single().recurringId)
        spaceState.value = Space.SHARED
        assertNull(spaceRecurring.observeRule(privateId).first())
        assertEquals(1, spaceRecurring.postDue(today).posted)
        assertEquals(sharedId, spaceTransactions.observeAll().first().single().recurringId)
        expectIntegrity { spaceRecurring.saveRule(rentDraft().copy(accountId = wallet)) }
    }

    // ---- Data maintenance ----

    @Test
    fun clearAllDataDeletesRulesAndTheirTransactions() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        recurring.skip(id, 1)
        budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 1_000))
        repos.maintenance(images).clearAllData()
        assertTrue(calendar().isEmpty())
        assertFalse(recurring.hasLiveRules())
        assertTrue(db.recurringDao().getAllVersions().isEmpty())
        assertTrue(db.recurringDao().getAllCycles().isEmpty())
        assertTrue(transactions.observeAll().first().isEmpty())
        assertTrue(budgets.observeForMonth(nov).first().isEmpty())
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
        assertEquals(1, accounts.observeAccounts().first().size) // defaults restored
    }

    // ---- Purchases ----

    @Test
    fun purchasedLinesAreIncludedLinesOfPostedBillsOnly() = runTest {
        val veg = cat("Vegetables")
        val billDate = LocalDateTime.of(2026, 11, 18, 19, 5)

        val posted = bills.createDraft(null, cashId())
        bills.approve(
            bills.get(posted)!!.copy(merchant = "Fresh Mart", billDate = billDate),
            listOf(
                BillItem(position = 0, description = "Tomato", amount = 3_000, categoryId = veg),
                BillItem(position = 1, description = "Misread", amount = 99_900, categoryId = null, included = false),
            ),
        )
        val draft = bills.createDraft(null, cashId())
        bills.saveDraft(
            bills.get(draft)!!.copy(merchant = "Other", billDate = billDate),
            listOf(BillItem(position = 0, description = "Onion", amount = 2_000, categoryId = veg)),
        )
        assertEquals(1, bills.items(draft).size)

        val lines = PurchaseRepository(db).observePurchasedLines().first()
        assertEquals(1, lines.size)
        assertEquals("Tomato", lines.single().description)
        assertEquals(3_000L, lines.single().amount)
        assertEquals("Fresh Mart", lines.single().merchant)
        assertEquals(billDate.toLocalDate(), lines.single().date)
    }

    // ---- Backup ----

    private fun backupRepo(storage: BackupStorage = MemoryStorage(), name: String = "s.preferences_pb"): BackupRepository {
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, name) })
        return repos.backup(storage, settings, images)
    }

    @Test
    fun snapshotIncludesRulesAndTransactionLinks() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        recurring.skip(id, 1)
        val snapshot = backupRepo().createSnapshot()
        assertEquals(BackupFile.CURRENT_FORMAT_VERSION, snapshot.formatVersion)
        assertEquals(1, snapshot.recurringRules.size)
        val r = snapshot.recurringRules.single()
        assertEquals(id, r.id)
        assertEquals("ASK", r.executionMode)
        val v = r.versions.single()
        assertEquals("MONTHLY", v.frequency)
        assertEquals(50_000L, v.amount)
        assertEquals("2026-09-20T09:00", v.startAt)
        assertEquals(0, v.anchorCycle)
        assertEquals(setOf("RECORDED", "SKIPPED"), r.cycles.map { it.state }.toSet())
        assertEquals(1, snapshot.transactions.count { it.recurringId == id })
        assertNull(BackupValidator.validate(snapshot))
    }

    @Test
    fun restoreRoundTripKeepsRulesVersionsAndLinks() = runTest {
        val storage = MemoryStorage()
        val backup = backupRepo(storage)
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        recurring.saveForCycle(rentTxn("2026-10-20T09:00"), id, 1)
        recurring.saveForCycle(rentTxn("2026-11-20T09:00"), id, 2)
        recurring.editRule(id, RuleEdit(amount = Change(60_000L)), today)
        recurring.pause(id, today)
        val factsBefore = facts(id)
        val txBefore = transactions.observeAll().first()

        backup.exportTo("f")
        val file = (backup.inspect("f") as BackupDecodeResult.Valid).file
        assertEquals(1, file.recurringRules.size)
        assertEquals(2, file.recurringRules.single().versions.size)

        recurring.delete(id, keepOutstanding = false, today = today)
        backup.restore(file)

        assertEquals(factsBefore, facts(id))
        assertEquals(txBefore, transactions.observeAll().first())
        assertTrue(transactions.observeAll().first().all { it.recurringId == id })
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(facts(id), 3, today)) // still paused after restore
        assertEquals(PostResult(posted = 0, due = 0), recurring.postDue(today))
    }

    @Test
    fun backupRoundTripKeepsAVariableAmountRule() = runTest {
        val storage = MemoryStorage()
        val backup = backupRepo(storage)
        val id = recurring.saveRule(rentDraft(first = "2027-01-20T09:00", amount = 8_000, amountMode = AmountMode.VARIABLE))

        backup.exportTo("variable-bill")
        val file = (backup.inspect("variable-bill") as BackupDecodeResult.Valid).file
        assertEquals(BackupFile.CURRENT_FORMAT_VERSION, file.formatVersion)
        assertEquals("VARIABLE", file.recurringRules.single().versions.single().amountMode)

        recurring.delete(id, keepOutstanding = false, today = today)
        backup.restore(file)

        val restored = facts(id).versions.single()
        assertEquals(AmountMode.VARIABLE, restored.amountMode)
        assertEquals(8_000L, restored.amount)
    }

    @Test
    fun validatorRejectsDanglingRuleLinks() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        val snapshot = backupRepo().createSnapshot()
        assertNull(BackupValidator.validate(snapshot))
        assertNotNull(BackupValidator.validate(snapshot.copy(recurringRules = snapshot.recurringRules + snapshot.recurringRules))) // duplicate id
        assertNotNull(BackupValidator.validate(snapshot.copy(transactions = snapshot.transactions.map { it.copy(recurringId = 99_999) })))
        assertNotNull(BackupValidator.validate(snapshot.copy(recurringRules = emptyList()))) // transactions now dangle
    }

    @Test
    fun backupWithoutRulesStillRestoresAndClearsExistingRules() = runTest {
        val storage = MemoryStorage()
        val backup = backupRepo(storage)
        recurring.saveRule(rentDraft())
        val v2 = """
            {"format":"homebudget.backup","formatVersion":2,"exportedAtEpochMillis":1,"currencyCode":"INR",
             "accounts":[{"id":1,"name":"Cash","type":"CASH","openingBalance":0,"includeInTotal":true,"archived":false,"sortOrder":0,"createdAt":1,"updatedAt":1}],
             "categories":[{"id":1,"name":"Groceries","kind":"EXPENSE","iconKey":"groceries","colorArgb":4281236786,"sortOrder":0,"active":true,"createdAt":1,"updatedAt":1}],
             "transactions":[{"id":1,"type":"EXPENSE","amount":500,"accountId":1,"categoryId":1,"occurredAt":"2026-11-01T10:00:00","createdAt":1,"updatedAt":1}],
             "budgets":[],"bills":[],"billItems":[],"itemRules":[]}
        """.trimIndent()
        storage.files["v2"] = v2.toByteArray()
        val result = backup.inspect("v2")
        assertTrue(result.toString(), result is BackupDecodeResult.Valid)
        val file = (result as BackupDecodeResult.Valid).file
        assertTrue(file.recurringRules.isEmpty())

        backup.restore(file)

        assertTrue(calendar().isEmpty())
        assertEquals(listOf(500L), transactions.observeAll().first().map { it.amount })
        assertNull(transactions.observeAll().first().single().recurringId)
    }
}
