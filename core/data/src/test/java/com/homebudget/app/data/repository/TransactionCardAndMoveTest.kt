package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.CycleState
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
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** 0.5.0 A5.2: card payments, delete and Undo of a linked entry, Move entry, month counts (made-up data). */
@RunWith(AndroidJUnit4::class)
class TransactionCardAndMoveTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov10 = LocalDateTime.of(2026, 11, 10, 9, 30)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private var role = FamilyRole.ADMIN
    private var mode = AppMode.PERSONAL
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", role, mode)
    }

    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var family: RoomExpenseFamilyRepository
    private lateinit var accounts: AccountRepository
    private lateinit var txns: TransactionRepository
    private lateinit var locks: RoomMonthLockRepository
    private var cash = 0L
    private var category = 0L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        family = RoomExpenseFamilyRepository(db, clock, writer)
        accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
        txns = TransactionRepository(db, clock, writer, family, space)
        locks = RoomMonthLockRepository(db, clock, writer)
        kotlinx.coroutines.runBlocking {
            cash = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
            category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun expectRefused(contains: String? = null, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: IntegrityException) {
            if (contains != null) assertTrue(e.message ?: "", (e.message ?: "").contains(contains, ignoreCase = true))
            return
        }
        fail("expected an IntegrityException")
    }

    private fun transfer(from: Long, to: Long, amount: Long = 1_000, at: LocalDateTime = nov10) =
        Transaction(type = TransactionType.TRANSFER, amount = amount, accountId = from, toAccountId = to, occurredAt = at)

    private suspend fun entry(accountId: Long = cash, at: LocalDateTime = nov10, amount: Long = 1_000) =
        txns.save(Transaction(type = TransactionType.EXPENSE, amount = amount, accountId = accountId, categoryId = category, occurredAt = at))

    // ---- card payment (D2.8) ----

    @Test
    fun aCardPaymentFromAnActiveBankAccountToAnActiveCardIsSavedAsATransfer() = runTest {
        val bank = accounts.save(Account(name = "Fake bank", type = AccountType.CURRENT, openingBalance = 100_000))
        val card = accounts.save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, openingBalance = -50_000))

        val id = txns.save(transfer(bank, card, 20_000), cardPayment = true)

        assertEquals(TransactionType.TRANSFER, txns.get(id)!!.type)
        val balances = accounts.observeBalances().first()
        assertEquals(80_000L, balances[bank])
        assertEquals(-30_000L, balances[card])
    }

    @Test
    fun aCardPaymentRefusesEverySourceOrDestinationThatDoesNotQualify() = runTest {
        val bank = accounts.save(Account(name = "Fake bank", type = AccountType.CURRENT, openingBalance = 100_000))
        val fund = accounts.save(Account(name = "Fake fund", type = AccountType.INVESTMENT))
        val oldSavings = accounts.save(Account(name = "Fake old savings", type = AccountType.SAVINGS))
        val card = accounts.save(Account(name = "Fake card", type = AccountType.CREDIT_CARD))
        val otherCard = accounts.save(Account(name = "Fake other card", type = AccountType.CREDIT_CARD))
        val oldCard = accounts.save(Account(name = "Fake old card", type = AccountType.CREDIT_CARD))
        accounts.setArchived(oldSavings, true)
        accounts.setArchived(oldCard, true)

        expectRefused("Cash, Savings") { txns.save(transfer(fund, card), cardPayment = true) }
        expectRefused("Cash, Savings") { txns.save(transfer(otherCard, card), cardPayment = true) }
        expectRefused { txns.save(transfer(oldSavings, card), cardPayment = true) }
        expectRefused("credit card") { txns.save(transfer(bank, cash), cardPayment = true) }
        expectRefused { txns.save(transfer(bank, oldCard), cardPayment = true) }
        expectRefused("transfer") {
            txns.save(Transaction(type = TransactionType.EXPENSE, amount = 100, accountId = bank, categoryId = category, occurredAt = nov10), cardPayment = true)
        }
        assertTrue(txns.observeAll().first().isEmpty())
        // Only a Record payment is held to this rule: an ordinary transfer from an investment still saves.
        txns.save(transfer(fund, cash))
        assertEquals(1, txns.observeAll().first().size)
    }

    @Test
    fun aCardPaymentInAClosedMonthIsRefused() = runTest {
        val bank = accounts.save(Account(name = "Fake bank", type = AccountType.CURRENT, openingBalance = 100_000))
        val card = accounts.save(Account(name = "Fake card", type = AccountType.CREDIT_CARD))
        locks.close(YearMonth.of(2026, 11))
        expectRefused("closed") { txns.save(transfer(bank, card), cardPayment = true) }
        assertTrue(txns.observeAll().first().isEmpty())
    }

    // ---- delete and Undo of an entry of a repeating transaction (D3.9) ----

    private suspend fun linkedEntry(ruleId: Long, cycle: Int = 0) = txns.save(
        Transaction(
            type = TransactionType.EXPENSE, amount = 5_000, accountId = cash, categoryId = category,
            occurredAt = nov10, recurringId = ruleId, recurringCycle = cycle,
        ),
    )

    private suspend fun record(ruleId: Long, state: CycleState, cycle: Int = 0) =
        db.recurringDao().insertCycle(RecurringCycleEntity(ruleId = ruleId, cycle = cycle, state = state, createdAt = 1, updatedAt = 1))

    @Test
    fun deletingALinkedEntryKeepsTheRecordedCycleAndAnotherEntryForItIsRefused() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        record(rule.id, CycleState.RECORDED)
        val id = linkedEntry(rule.id)
        expectRefused("already has a transaction") { linkedEntry(rule.id) }

        txns.delete(id)

        assertNull(txns.get(id))
        assertEquals(CycleState.RECORDED, db.recurringDao().getCycle(rule.id, 0)!!.state)
    }

    @Test
    fun deletingALinkedEntryWritesTheRecordedCycleWhenNoneExists() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        val id = linkedEntry(rule.id)
        assertNull(db.recurringDao().getCycle(rule.id, 0))

        txns.delete(id)

        assertEquals(CycleState.RECORDED, db.recurringDao().getCycle(rule.id, 0)!!.state)
    }

    @Test
    fun undoRelinksWhenTheCycleIsFreeAndTheRuleIsLive() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        record(rule.id, CycleState.RECORDED)
        val removed = txns.delete(linkedEntry(rule.id))!!

        val note = txns.restore(removed)

        assertNull(note)
        val back = txns.get(removed.id)!!
        assertEquals(rule.id, back.recurringId)
        assertEquals(0, back.recurringCycle)
    }

    @Test
    fun undoWithTheCycleTakenRestoresUnlinkedWithTheDueDateInTheMessage() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        record(rule.id, CycleState.RECORDED)
        val removed = txns.delete(linkedEntry(rule.id))!!
        val other = linkedEntry(rule.id)

        val note = txns.restore(removed)

        assertEquals("Restored without its repeating link: Tue, 10 Nov 2026 already has a transaction.", note)
        val back = txns.get(removed.id)!!
        assertNull(back.recurringId)
        assertNull(back.recurringCycle)
        assertEquals(rule.id, txns.get(other)!!.recurringId)
    }

    @Test
    fun undoAfterTheRuleWasDeletedRestoresUnlinkedUnlessTheCycleIsKept() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        record(rule.id, CycleState.RECORDED)
        val removed = txns.delete(linkedEntry(rule.id))!!
        db.recurringDao().update(rule.copy(deletedAt = 9, endCycle = 1))

        val note = txns.restore(removed)

        assertEquals("Restored without its repeating link: its repeating transaction was deleted.", note)
        assertNull(txns.get(removed.id)!!.recurringId)

        // A kept cycle can still be raised, so the entry is linked again.
        val keptRule = db.insertRuleRows(listOf(cash), category, deletedAt = 9, endCycle = 1).rule
        record(keptRule.id, CycleState.KEPT)
        val raised = txns.delete(linkedEntry(keptRule.id))!!
        assertNull(txns.restore(raised))
        assertEquals(keptRule.id, txns.get(raised.id)!!.recurringId)
    }

    @Test
    fun undoWhenTheRuleRowIsGoneRestoresUnlinked() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        val removed = txns.delete(linkedEntry(rule.id))!!
        db.recurringDao().delete(rule.id)

        val note = txns.restore(removed)

        assertEquals("Restored without its repeating link: its repeating transaction was deleted.", note)
        assertNull(txns.get(removed.id)!!.recurringId)
    }

    @Test
    fun aCycleNumberNeedsItsRule() = runTest {
        expectRefused { txns.save(Transaction(type = TransactionType.EXPENSE, amount = 100, accountId = cash, categoryId = category, occurredAt = nov10, recurringCycle = 3)) }
    }

    // ---- Move entry (D3.13) ----

    private suspend fun personShares(entryId: Long) {
        val person = family.addPerson("Fake Person A")
        val uid = txns.uid(entryId)!!
        family.saveTransactionShares(uid, 1_000, setOf(person), privateSpace = false, month = 202611)
    }

    @Test
    fun anEntryMovesToPrivateAndBackWithItsPeopleAndHistory() = runTest {
        val id = entry(amount = 1_000)
        personShares(id)
        val uid = txns.uid(id)!!

        assertEquals(WriteResult.APPLIED, txns.moveSpace(id, toPrivate = true))

        assertTrue(db.transactionDao().getById(id)!!.isPrivate)
        assertTrue(db.familyAllocationDao().getTransactionMembers(uid).all { it.isPrivate })
        assertTrue(txns.observeAllInSpace(Space.SHARED).first().isEmpty())
        assertEquals(listOf(1_000L), txns.observeAllInSpace(Space.PRIVATE).first().map { it.amount })
        assertEquals(MonthEntryCounts(sharedCount = 0, privateCount = 1), txns.monthEntryCounts(YearMonth.of(2026, 11)))
        assertEquals("MAKE_PRIVATE", db.entityVersionDao().latestApprovedForSpace("transaction", uid, true)!!.kind)
        assertTrue(db.entityVersionDao().latestApprovedForSpace("transaction", uid, false)!!.deleted)

        spaceState.value = Space.PRIVATE
        assertEquals(WriteResult.APPLIED, txns.moveSpace(id, toPrivate = false))

        assertEquals(false, db.transactionDao().getById(id)!!.isPrivate)
        assertTrue(db.familyAllocationDao().getTransactionMembers(uid).none { it.isPrivate })
        assertEquals(MonthEntryCounts(sharedCount = 1, privateCount = 0), txns.monthEntryCounts(YearMonth.of(2026, 11)))
        assertTrue(db.entityVersionDao().getAll().any { it.entityUid == uid && it.kind == "MAKE_SHARED" })
    }

    @Test
    fun aBillMovesWithAllItsEntriesLinesItemsAndKeptBillData() = runTest {
        val person = family.addPerson("Fake Person A")
        val stored = FloatingTime.toStored(nov10)
        val keep = FloatingTime.toStored(LocalDateTime.of(2027, 11, 10, 0, 0))
        val billId = db.billDao().insert(
            BillEntity(
                merchant = "Fake Stationery", billDate = stored, total = 29_000, accountId = cash, imageFile = null,
                ocrText = null, status = BillStatus.POSTED, createdAt = 1, updatedAt = 1, scanned = true,
                receiptNumber = "R-100", keepUntil = keep,
            ),
        )
        db.billDao().insertItems(
            listOf(
                BillItemEntity(billId = billId, position = 0, description = "Fake pen", amount = 10_000, categoryId = category, included = true),
                BillItemEntity(billId = billId, position = 1, description = "Fake ink", amount = 19_000, categoryId = category, included = true),
            ),
        )
        fun row(amount: Long, categoryId: Long?) = TransactionEntity(
            type = TransactionType.EXPENSE, amount = amount, accountId = cash, toAccountId = null, categoryId = categoryId,
            isRefund = false, occurredAt = stored, note = "", payee = "Fake Stationery", createdAt = 1, updatedAt = 1, billId = billId,
        )
        val plain = db.transactionDao().insert(row(10_000, category))
        val withLines = db.transactionDao().insert(row(19_000, null))
        db.expenseLineDao().insertAll(listOf(ExpenseLineEntity(transactionId = withLines, position = 0, item = "Fake ink", categoryId = category, amount = 19_000)))
        val plainUid = db.transactionDao().getById(plain)!!.uid
        family.saveTransactionShares(plainUid, 10_000, setOf(person), privateSpace = false, month = 202611)

        assertEquals(WriteResult.APPLIED, txns.moveSpace(withLines, toPrivate = true))

        val bill = db.billDao().getById(billId)!!
        assertTrue(bill.isPrivate)
        assertEquals("R-100", bill.receiptNumber)
        assertEquals(keep, bill.keepUntil)
        assertTrue(bill.scanned)
        assertEquals(2, db.billDao().getItems(billId).size)
        assertTrue(db.transactionDao().getForBill(billId).all { it.isPrivate })
        assertEquals(2, db.transactionDao().getForBill(billId).size)
        assertEquals(1, db.expenseLineDao().getForTransaction(withLines).size)
        assertTrue(db.familyAllocationDao().getTransactionMembers(plainUid).all { it.isPrivate })
        assertEquals(MonthEntryCounts(sharedCount = 0, privateCount = 2), txns.monthEntryCounts(YearMonth.of(2026, 11)))
        assertEquals(
            29_000L,
            txns.observeAllInSpace(Space.PRIVATE).first().sumOf { it.amount },
        )
        assertTrue(txns.observeAllInSpace(Space.SHARED).first().isEmpty())
        assertEquals("MAKE_PRIVATE", db.entityVersionDao().latestApprovedForSpace("bill", bill.uid, true)!!.kind)
    }

    @Test
    fun moveRefusesAnEntryOfARepeatingTransaction() = runTest {
        val rule = db.insertRuleRows(listOf(cash), category).rule
        val id = linkedEntry(rule.id)
        expectRefused("repeating transaction") { txns.moveSpace(id, toPrivate = true) }
        assertEquals(false, db.transactionDao().getById(id)!!.isPrivate)
    }

    @Test
    fun moveRefusesAPrivateAccountWhenMovingToShared() = runTest {
        spaceState.value = Space.PRIVATE
        val vault = accounts.save(Account(name = "Fake vault", type = AccountType.CASH))
        val id = txns.save(Transaction(type = TransactionType.EXPENSE, amount = 500, accountId = vault, categoryId = category, occurredAt = nov10))

        expectRefused("private account (Fake vault)") { txns.moveSpace(id, toPrivate = false) }

        assertTrue(db.transactionDao().getById(id)!!.isPrivate)
    }

    @Test
    fun moveRefusesABillWhoseAccountIsPrivate() = runTest {
        spaceState.value = Space.PRIVATE
        val vault = accounts.save(Account(name = "Fake vault", type = AccountType.CASH))
        val stored = FloatingTime.toStored(nov10)
        val billId = db.billDao().insert(
            BillEntity(
                merchant = "Fake Shop", billDate = stored, total = 500, accountId = vault, imageFile = null, ocrText = null,
                status = BillStatus.POSTED, createdAt = 1, updatedAt = 1, isPrivate = true,
            ),
        )
        val id = db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 500, accountId = cash, toAccountId = null, categoryId = category,
                isRefund = false, occurredAt = stored, note = "", payee = "", createdAt = 1, updatedAt = 1, billId = billId,
                isPrivate = true,
            ),
        )
        expectRefused("private account (Fake vault)") { txns.moveSpace(id, toPrivate = false) }
        assertTrue(db.billDao().getById(billId)!!.isPrivate)
    }

    @Test
    fun moveRefusesABillThatIsNotInTheEntrysSpace() = runTest {
        val stored = FloatingTime.toStored(nov10)
        val billId = db.billDao().insert(
            BillEntity(
                merchant = "Fake Shop", billDate = stored, total = 500, accountId = null, imageFile = null, ocrText = null,
                status = BillStatus.POSTED, createdAt = 1, updatedAt = 1, isPrivate = true,
            ),
        )
        val id = db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 500, accountId = cash, toAccountId = null, categoryId = category,
                isRefund = false, occurredAt = stored, note = "", payee = "", createdAt = 1, updatedAt = 1, billId = billId,
            ),
        )
        expectRefused("not in this space") { txns.moveSpace(id, toPrivate = true) }
        assertEquals(false, db.transactionDao().getById(id)!!.isPrivate)
    }

    @Test
    fun moveRefusesAClosedMonthAndMissingOrAlreadyMovedEntries() = runTest {
        val id = entry()
        expectRefused("already shared") { txns.moveSpace(id, toPrivate = false) }
        expectRefused { txns.moveSpace(99_999, toPrivate = true) }
        locks.close(YearMonth.of(2026, 11))

        expectRefused("closed") { txns.moveSpace(id, toPrivate = true) }

        assertEquals(false, db.transactionDao().getById(id)!!.isPrivate)
    }

    @Test
    fun aReviewerMoveToPrivateWaitsForApprovalAndMovesNothing() = runTest {
        val id = entry()
        role = FamilyRole.REVIEWER
        mode = AppMode.SHARED

        assertEquals(WriteResult.PENDING_APPROVAL, txns.moveSpace(id, toPrivate = true))

        assertEquals(false, db.transactionDao().getById(id)!!.isPrivate)
        assertNotNull(db.entityVersionDao().getAll().firstOrNull { it.status == "PENDING" && it.kind == "MAKE_PRIVATE" })
    }

    @Test
    fun aReviewersMoveToSharedWaitsForApprovalAndMovesNothing() = runTest {
        spaceState.value = Space.PRIVATE
        val id = db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 500, accountId = cash, toAccountId = null, categoryId = category,
                isRefund = false, occurredAt = FloatingTime.toStored(nov10), note = "", payee = "", createdAt = 1, updatedAt = 1,
                isPrivate = true,
            ),
        )
        val uid = db.transactionDao().getById(id)!!.uid
        role = FamilyRole.REVIEWER
        mode = AppMode.SHARED

        assertEquals(WriteResult.PENDING_APPROVAL, txns.moveSpace(id, toPrivate = false))

        assertTrue("the entry is still private", db.transactionDao().getById(id)!!.isPrivate)
        assertNull("no shared row was written", db.entityVersionDao().latestApprovedForSpace("transaction", uid, false))
        assertNull(db.entityVersionDao().latestApprovedForSpace("transaction", uid, true))
        val pending = db.entityVersionDao().getAll().filter { it.entityUid == uid && it.status == "PENDING" }
        assertEquals(listOf("MAKE_SHARED"), pending.map { it.kind })
        assertEquals(MonthEntryCounts(sharedCount = 0, privateCount = 1), txns.monthEntryCounts(YearMonth.of(2026, 11)))
    }

    @Test
    fun anAdminsMoveToSharedWritesTheNextSharedVersionAfterTheTombstoneAndAPrivateTombstone() = runTest {
        val id = entry(amount = 1_000)
        val uid = txns.uid(id)!!
        role = FamilyRole.ADMIN
        mode = AppMode.SHARED
        assertEquals(WriteResult.APPLIED, txns.moveSpace(id, toPrivate = true))
        val sharedTombstone = db.entityVersionDao().latestApprovedForSpace("transaction", uid, false)!!
        assertTrue(sharedTombstone.deleted)

        spaceState.value = Space.PRIVATE
        assertEquals(WriteResult.APPLIED, txns.moveSpace(id, toPrivate = false))

        val rows = db.entityVersionDao().getAll().filter { it.entityUid == uid && it.status == "APPROVED" }
        val sharedMaxBefore = sharedTombstone.version
        val latestShared = db.entityVersionDao().latestApprovedForSpace("transaction", uid, false)!!
        assertEquals(sharedMaxBefore + 1, latestShared.version)
        assertEquals("the shared version is the newest shared row", rows.filter { !it.isPrivate }.maxOf { it.version }, latestShared.version)
        assertTrue("it is newer than the tombstone", latestShared.version > sharedTombstone.version)
        assertFalse(latestShared.deleted)
        assertEquals("MAKE_SHARED", latestShared.kind)
        val privateLatest = db.entityVersionDao().latestApprovedForSpace("transaction", uid, true)!!
        assertTrue("a private tombstone exists", privateLatest.deleted)
        assertEquals(false, db.transactionDao().getById(id)!!.isPrivate)
    }

    @Test
    fun aReadOnlyMemberCannotMoveAnEntryToShared() = runTest {
        spaceState.value = Space.PRIVATE
        val id = db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 500, accountId = cash, toAccountId = null, categoryId = category,
                isRefund = false, occurredAt = FloatingTime.toStored(nov10), note = "", payee = "", createdAt = 1, updatedAt = 1,
                isPrivate = true,
            ),
        )
        role = FamilyRole.READ_ONLY
        mode = AppMode.SHARED

        expectRefused("Read-only") { txns.moveSpace(id, toPrivate = false) }

        assertTrue(db.transactionDao().getById(id)!!.isPrivate)
    }

    // ---- month-close count of both spaces ----

    @Test
    fun monthEntryCountsCountEachSpaceAndOnlyThatMonth() = runTest {
        entry(at = nov10)
        entry(at = LocalDateTime.of(2026, 11, 30, 23, 59))
        entry(at = LocalDateTime.of(2026, 12, 1, 0, 0))
        entry(at = LocalDateTime.of(2026, 10, 31, 23, 59))
        db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 500, accountId = cash, toAccountId = null, categoryId = category,
                isRefund = false, occurredAt = FloatingTime.toStored(nov10), note = "", payee = "", createdAt = 1, updatedAt = 1,
                isPrivate = true,
            ),
        )

        assertEquals(MonthEntryCounts(sharedCount = 2, privateCount = 1), txns.monthEntryCounts(YearMonth.of(2026, 11)))
        // The count does not depend on the space selected now.
        spaceState.value = Space.PRIVATE
        assertEquals(MonthEntryCounts(sharedCount = 2, privateCount = 1), txns.monthEntryCounts(YearMonth.of(2026, 11)))
        assertEquals(MonthEntryCounts(sharedCount = 0, privateCount = 0), txns.monthEntryCounts(YearMonth.of(2027, 1)))
    }
}
