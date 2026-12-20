package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.backup.ExportResult
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RuleDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.time.ZoneOffset

/**
 * Fixes of the Opus review of 0.5.0 Batch A (F1 edit keeps the cycle link, F2 delete closes a pause and export
 * validates, F3 Investment move covers deleted rules, F4/F7 RECORDED cycles, F6 no skip on a deleted rule).
 * Made-up data; every round trip exports, validates and restores.
 */
@RunWith(AndroidJUnit4::class)
class RecurringReviewFixesTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 11, 20)

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var transactions: TransactionRepository
    private lateinit var categories: CategoryRepository
    private lateinit var accounts: AccountRepository
    private lateinit var recurring: RecurringRepository
    private lateinit var backup: BackupRepository
    private val storage = MemoryStorage()

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files[source] ?: throw java.io.IOException("missing")
        override suspend fun delete(target: String) { files.remove(target) }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        transactions = repos.transactions()
        categories = repos.categories()
        accounts = repos.accounts()
        recurring = RecurringRepository(db, transactions, clock, repos.writer, monthLocks = repos.monthLocks)
        backup = repos.backup(storage, SettingsRepository(InMemoryPreferences()), BillImageStore(context))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun cat(name: String) = categories.observeCategories().first().first { it.name == name }.id
    private suspend fun cashId() = accounts.observeAccounts().first().first().id
    private fun at(s: String) = LocalDateTime.parse(s)
    private suspend fun facts(id: Long) = recurring.observeRule(id).first()!!

    private suspend fun rentDraft(accountId: Long? = null) = RuleDraft(
        type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 50_000, accountId = accountId ?: cashId(),
        categoryId = cat("Groceries"), frequency = Frequency.MONTHLY, firstDue = at("2026-09-20T09:00"),
        mode = ExecutionMode.ASK,
    )

    private suspend fun rentTxn(on: String, amount: Long = 50_000) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = cashId(), categoryId = cat("Groceries"),
        occurredAt = at(on),
    )

    private suspend fun expectIntegrity(block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) { /* expected */ }
    }

    /** Exports (which validates the snapshot), reads the file back through the validator and restores it. */
    private suspend fun exportAndRestore() {
        val result = backup.exportTo("f")
        assertTrue("export: $result", result is ExportResult.Saved)
        val file = (backup.inspect("f") as BackupDecodeResult.Valid).file
        backup.restore(file)
    }

    // ---- F1 ----

    @Test
    fun editingARaisedEntryKeepsItsCycleLinkAndTheCycleStaysPaid() = runTest {
        val id = recurring.saveRule(rentDraft())
        val txnId = recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        val stored = transactions.get(txnId)!!

        // What the editor sends: the rule id, but no cycle.
        transactions.save(stored.copy(amount = 60_000, recurringCycle = null))
        // And with nothing at all.
        transactions.save(transactions.get(txnId)!!.copy(amount = 61_000, recurringId = null, recurringCycle = null))

        val after = transactions.get(txnId)!!
        assertEquals(61_000L, after.amount)
        assertEquals(id, after.recurringId)
        assertEquals(0, after.recurringCycle)
        val f = facts(id)
        assertEquals(CycleStatus.PAID, CycleStatusRules.cycleStatus(f, 0, today))
        assertEquals(txnId, f.linked.getValue(0).transactionId)
        assertEquals(CycleState.RECORDED, f.records[0])
        expectIntegrity { recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0) }
        assertEquals(1, transactions.observeAll().first().size)
    }

    @Test
    fun editingAnEntryNeverChangesItsLinkToAnotherRuleOrCycle() = runTest {
        val id = recurring.saveRule(rentDraft())
        val txnId = recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        val stored = transactions.get(txnId)!!
        expectIntegrity { transactions.save(stored.copy(recurringCycle = 1)) }
        expectIntegrity { transactions.save(stored.copy(recurringId = id + 100)) }
        // An ordinary entry can't be linked by an edit either.
        val plain = transactions.save(rentTxn("2026-10-01T09:00"))
        expectIntegrity { transactions.save(transactions.get(plain)!!.copy(recurringId = id, recurringCycle = 1)) }
        assertNull(transactions.get(plain)!!.recurringId)
    }

    // ---- F2 ----

    @Test
    fun deletingAPausedRuleDropsAnEmptyPauseAndTheBackupRestores() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.saveForCycle(rentTxn("2026-09-20T09:00"), id, 0)
        recurring.pause(id, today)
        assertNotNull(db.recurringDao().getOpenPause(id))

        recurring.delete(id, keepOutstanding = true, today = today)

        assertNull(db.recurringDao().getOpenPause(id))
        assertTrue(db.recurringDao().getPauses(id).isEmpty()) // fromCycle == endCycle: nothing was paused
        exportAndRestore()
        assertTrue(facts(id).deleted)
    }

    @Test
    fun deletingAPausedRuleClosesAPauseThatCoveredCyclesAtEndCycle() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.pause(id, today)
        val open = db.recurringDao().getOpenPause(id)!!
        db.recurringDao().updatePause(open.copy(fromCycle = 1)) // paused since cycle 1

        recurring.delete(id, keepOutstanding = true, today = today)

        val pause = db.recurringDao().getPauses(id).single()
        assertEquals(1, pause.fromCycle)
        assertEquals(facts(id).endCycle, pause.toCycle)
        assertNotNull(pause.resumedAt)
        exportAndRestore()
        assertEquals(pause.toCycle, facts(id).pauses.single().toCycle)
    }

    @Test
    fun exportOfASnapshotTheValidatorRefusesWritesNothing() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.pause(id, today)
        // A state the app itself no longer creates: deleted but still paused.
        val rule = db.recurringDao().getById(id)!!
        db.recurringDao().update(rule.copy(deletedAt = 5, endCycle = 3))

        val result = backup.exportTo("f")

        assertTrue("expected Failed, was $result", result is ExportResult.Failed)
        assertTrue(storage.files.isEmpty())
    }

    // ---- F3 ----

    @Test
    fun aDeletedRuleBlocksInvestmentAndItsVersionsMoveWithTheBackupRestoring() = runTest {
        val bank = accounts.save(Account(name = "Fake Savings", type = AccountType.SAVINGS))
        val cash = cashId()
        val id = recurring.saveRule(rentDraft(accountId = bank))
        recurring.delete(id, keepOutstanding = false, today = today) // no KEPT cycle
        val savings = accounts.observeAccounts().first().first { it.id == bank }

        assertEquals(listOf(id), accounts.rulesBlockingInvestment(bank).map { it.ruleId })
        assertTrue(accounts.rulesBlockingInvestment(bank).single().deleted)
        expectIntegrity { accounts.save(savings.copy(type = AccountType.INVESTMENT)) }
        assertEquals(AccountType.SAVINGS, db.accountDao().getById(bank)!!.type)

        accounts.save(savings.copy(type = AccountType.INVESTMENT), moveRulesTo = cash)

        assertEquals(AccountType.INVESTMENT, db.accountDao().getById(bank)!!.type)
        assertEquals(listOf(cash), db.recurringDao().getVersions(id).map { it.accountId })
        exportAndRestore()
        assertEquals(AccountType.INVESTMENT, db.accountDao().getById(bank)!!.type)
    }

    // ---- F4 and F7 ----

    @Test
    fun aRecordedCycleWhoseEntryWasDeletedKeepsItsRecordAndTheDeleteRestores() = runTest {
        val id = recurring.saveRule(rentDraft())
        val early = recurring.saveForCycle(rentTxn("2026-12-20T09:00"), id, 3) // next month's forecast cycle
        transactions.delete(early)
        assertEquals(CycleState.RECORDED, facts(id).records[3])

        recurring.delete(id, keepOutstanding = false, today = today)

        val f = facts(id)
        assertEquals(4, f.endCycle) // above the RECORDED cycle
        assertEquals(CycleState.RECORDED, f.records[3]) // never overwritten (F7)
        assertEquals(CycleState.SKIPPED, f.records[0])
        exportAndRestore()
        assertEquals(CycleState.RECORDED, facts(id).records[3])
    }

    @Test
    fun keepThemNeverTurnsARecordedCycleIntoKept() = runTest {
        val id = recurring.saveRule(rentDraft())
        val early = recurring.saveForCycle(rentTxn("2026-12-20T09:00"), id, 3)
        transactions.delete(early)

        recurring.delete(id, keepOutstanding = true, today = today)

        assertEquals(CycleState.RECORDED, facts(id).records[3])
        assertEquals(CycleState.KEPT, facts(id).records[2])
        exportAndRestore()
    }

    // ---- F6 ----

    @Test
    fun aDeletedRuleCannotBeSkippedAndKeptCyclesSurviveUndoSkip() = runTest {
        val id = recurring.saveRule(rentDraft())
        recurring.delete(id, keepOutstanding = true, today = today)
        assertEquals(CycleState.KEPT, facts(id).records[1])

        expectIntegrity { recurring.skip(id, 1) }
        assertEquals(CycleState.KEPT, facts(id).records[1])

        // Defence: a SKIPPED record on a deleted rule without an entry goes back to KEPT, not to nothing.
        val stored = db.recurringDao().getCycle(id, 1)!!
        db.recurringDao().updateCycle(stored.copy(state = CycleState.SKIPPED))
        recurring.undoSkip(id, 1)
        assertEquals(CycleState.KEPT, facts(id).records[1])
    }
}
