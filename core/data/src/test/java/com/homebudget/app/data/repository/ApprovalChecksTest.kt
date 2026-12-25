package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.PaymentMethodAccountEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.review.ApproveOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Approving a pending change makes the same checks as saving it. Made-up data only; amounts are minor units. */
@RunWith(AndroidJUnit4::class)
class ApprovalChecksTest {

    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var family: RoomExpenseFamilyRepository
    private lateinit var bills: BillRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var accounts: AccountRepository
    private lateinit var review: RoomAdminReviewRepository
    private lateinit var monthLocks: RoomMonthLockRepository
    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov10 = LocalDateTime.of(2026, 11, 10, 9, 30)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)
    private val oct18 = LocalDateTime.of(2026, 10, 18, 19, 5)
    private val november = YearMonth.of(2026, 11)
    private val october = YearMonth.of(2026, 10)
    private val monthClosed = "This month is closed. Reopen the month to make changes."

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        writer = VersionedWriter(db, clock, provider, space, SnapshotJsonCodec(db))
        family = RoomExpenseFamilyRepository(db, clock, writer)
        bills = BillRepository(
            db, clock, BillImageStore(context),
            object : BillTextRecognizer {
                override suspend fun recognize(image: File): List<OcrLine> = emptyList()
            },
            writer, family, space,
        )
        transactions = TransactionRepository(db, clock, writer, family, space)
        accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
        review = RoomAdminReviewRepository(db, clock, writer, bills)
        monthLocks = RoomMonthLockRepository(db, clock, writer)
    }

    @After
    fun tearDown() = db.close()

    // ---- helpers ----

    private fun asAdmin(inSpace: Space = Space.SHARED) {
        identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
        spaceState.value = inSpace
    }

    private fun asMember(id: String = "member-1", inSpace: Space = Space.SHARED) {
        identity = WriteIdentity(id, id, FamilyRole.REVIEWER, AppMode.SHARED)
        spaceState.value = inSpace
    }

    private suspend fun cat(name: String) = db.categoryDao().getAll().first { it.name == name }.id
    private suspend fun cashId() = db.accountDao().getAll().first().id

    private suspend fun account(name: String, type: AccountType = AccountType.SAVINGS): Long =
        db.accountDao().insert(
            AccountEntity(
                name = name, type = type, openingBalance = 0, includeInTotal = true, archived = false,
                sortOrder = 80, createdAt = 1, updatedAt = 1,
            ),
        )

    private suspend fun storedAccount(id: Long) = db.accountDao().getById(id)!!

    private suspend fun setPrivate(accountId: Long, inPrivate: Boolean) =
        db.accountDao().update(storedAccount(accountId).copy(isPrivate = inPrivate))

    private suspend fun row(id: Long) = db.transactionDao().getById(id)!!

    /** A shared expense the Admin saves. */
    private suspend fun savedExpense(amount: Long = 1_000, at: LocalDateTime = nov10, accountId: Long? = null): Long {
        asAdmin()
        return transactions.save(expense(amount, at, accountId))
    }

    private suspend fun expense(amount: Long, at: LocalDateTime, accountId: Long? = null) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = accountId ?: cashId(),
        categoryId = cat("Vegetables"), occurredAt = at,
    )

    /** A private expense on a shared account: saved as shared, then made private by the Admin. */
    private suspend fun privateExpense(accountId: Long? = null): Long {
        val id = savedExpense(accountId = accountId)
        transactions.moveSpace(id, toPrivate = true)
        return id
    }

    private suspend fun requestShare(id: Long) {
        asMember(inSpace = Space.PRIVATE)
        assertEquals(WriteResult.PENDING_APPROVAL, transactions.moveSpace(id, toPrivate = false))
        asAdmin()
    }

    private suspend fun requestPrivate(id: Long) {
        asMember()
        assertEquals(WriteResult.PENDING_APPROVAL, transactions.moveSpace(id, toPrivate = true))
        asAdmin()
    }

    /** A member's edit of a saved entry. */
    private suspend fun requestEdit(id: Long, member: String = "member-1", change: (Transaction) -> Transaction) {
        asAdmin()
        val saved = transactions.get(id)!!
        asMember(member)
        transactions.save(change(saved))
        asAdmin()
    }

    private suspend fun requestNew(transaction: Transaction): String {
        asMember()
        transactions.save(transaction)
        asAdmin()
        return db.entityVersionDao().getAll().last { it.status == "PENDING" && it.entityType == "transaction" }.entityUid
    }

    private data class Bill29(
        val billId: Long,
        val billUid: String,
        val first: TransactionEntity,
        val second: TransactionEntity,
        val shareUid: String,
    )

    /**
     * "Fake Stationery", 10 Nov, total 29,000: expenses of 10,000 and 19,000 and one For row of 10,000, so a
     * move of it has 4 requests. [secondAccount] is used by the 19,000 expense.
     */
    private suspend fun bill29(secondAccount: Long? = null): Bill29 {
        asAdmin()
        val id = bills.createDraft(null, cashId())
        bills.approve(
            bills.get(id)!!.copy(merchant = "Fake Stationery", billDate = nov10, total = 29_000),
            listOf(
                BillItem(position = 0, description = "Fake paper", amount = 10_000, categoryId = cat("Vegetables")),
                BillItem(position = 1, description = "Fake pens", amount = 19_000, categoryId = cat("Dairy & Eggs")),
            ),
        )
        val expenses = db.transactionDao().getForBill(id)
        val first = expenses.single { it.amount == 10_000L }
        val second = expenses.single { it.amount == 19_000L }
        if (secondAccount != null) db.transactionDao().update(second.copy(accountId = secondAccount))
        val person = family.addPerson("Fake Person A")
        family.saveTransactionShares(first.uid, 10_000, setOf(person), false, 202611)
        val shareUid = db.familyAllocationDao().getTransactionMembers(first.uid).single().uid
        return Bill29(id, db.billDao().getById(id)!!.uid, first, row(second.id), shareUid)
    }

    /** Makes the bill private as the Admin, then a member asks to share it. */
    private suspend fun requestBillShare(bill: Bill29) {
        asAdmin()
        transactions.moveSpace(bill.first.id, toPrivate = true)
        requestShare(bill.first.id)
        assertEquals(4, pendingTotal())
    }

    private suspend fun requestBillPrivate(bill: Bill29) {
        requestPrivate(bill.first.id)
        assertEquals(4, pendingTotal())
    }

    private suspend fun assertBillSpace(bill: Bill29, inPrivate: Boolean) {
        assertEquals(inPrivate, db.billDao().getById(bill.billId)!!.isPrivate)
        val expenses = db.transactionDao().getForBill(bill.billId)
        assertEquals(29_000L, expenses.sumOf { it.amount })
        assertTrue(expenses.all { it.isPrivate == inPrivate })
        assertEquals(inPrivate, db.familyAllocationDao().getTransactionMember(bill.shareUid)!!.isPrivate)
    }

    private suspend fun pendingTotal() = db.entityVersionDao().getAll().count { it.status == "PENDING" }

    private suspend fun approve(type: String, uid: String, resolutions: Map<String, String> = emptyMap()) =
        review.approve("$type:$uid", resolutions)

    /** Transactions, bills, bill lines, For rows, accounts and History with its requests. */
    private suspend fun everything(): List<Any> = listOf(
        db.transactionDao().getAll(),
        db.billDao().getAll(),
        db.billDao().getAllItems(),
        db.familyAllocationDao().getAllTransactionMembersForBackup(),
        db.accountDao().getAll(),
        db.entityVersionDao().getAll(),
    )

    private suspend fun refusal(block: suspend () -> Unit): String {
        try {
            block()
        } catch (e: IntegrityException) {
            return e.message.orEmpty()
        }
        fail("expected IntegrityException")
        return ""
    }

    /** [block] is refused with [message] and nothing is written. */
    private suspend fun assertRefused(message: String, block: suspend () -> Unit) {
        val before = everything()
        assertEquals(message, refusal(block))
        assertEquals(before, everything())
    }

    private suspend fun latest(type: String, uid: String, inPrivate: Boolean) =
        db.entityVersionDao().latestApprovedForSpace(type, uid, inPrivate)!!

    // ---- moves ----

    @Test
    fun aMoveIsApprovedOnlyWhileItsMonthIsOpen() = runTest {
        val id = privateExpense()
        requestShare(id)
        monthLocks.close(november)

        assertRefused(monthClosed) { approve("transaction", row(id).uid) }
        assertTrue(row(id).isPrivate)
    }

    @Test
    fun aMoveCanBeApprovedOnceItsMonthIsReopened() = runTest {
        val id = privateExpense()
        requestShare(id)
        monthLocks.close(november)
        refusal { approve("transaction", row(id).uid) }
        monthLocks.reopen(november)

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", row(id).uid))

        val stored = row(id)
        assertFalse(stored.isPrivate)
        assertEquals(1_000L, stored.amount)
        assertEquals("MAKE_SHARED", latest("transaction", stored.uid, inPrivate = false).kind)
        assertTrue(latest("transaction", stored.uid, inPrivate = true).deleted)
        assertEquals(0, pendingTotal())
    }

    @Test
    fun aMoveToPrivateIsApprovedOnlyWhileItsMonthIsOpen() = runTest {
        val id = savedExpense()
        requestPrivate(id)
        monthLocks.close(november)

        assertRefused(monthClosed) { approve("transaction", row(id).uid) }
        assertFalse(row(id).isPrivate)
    }

    @Test
    fun aMoveToSharedIsRefusedWhenTheEntryChangedSinceTheRequest() = runTest {
        val id = privateExpense()
        requestShare(id)
        asMember(inSpace = Space.PRIVATE)
        val edited = row(id).copy(amount = 1_500)
        writer.apply(writer.change("transaction", edited.uid, true, "EDIT", edited) { db.transactionDao().update(edited) })
        asAdmin()

        assertRefused(ApprovalChecks.ENTRY_CHANGED) { approve("transaction", edited.uid) }
        assertTrue(row(id).isPrivate)
        assertEquals(1_500L, row(id).amount)
    }

    @Test
    fun aMoveToPrivateIsRefusedWhenTheEntryChangedSinceTheRequest() = runTest {
        val id = savedExpense()
        requestPrivate(id)
        transactions.save(transactions.get(id)!!.copy(amount = 1_500))

        assertRefused(ApprovalChecks.ENTRY_CHANGED) { approve("transaction", row(id).uid) }
        assertFalse(row(id).isPrivate)
        assertEquals(1_500L, row(id).amount)
    }

    @Test
    fun aMoveToSharedNeedsASharedAccount() = runTest {
        val accountId = account("Fake Account One")
        val id = privateExpense(accountId)
        requestShare(id)
        setPrivate(accountId, true)

        assertRefused(ApprovalChecks.ACCOUNT_NOT_SHARED) { approve("transaction", row(id).uid) }
        assertFalse(ApprovalChecks.ACCOUNT_NOT_SHARED.contains("Fake Account One"))

        setPrivate(accountId, false)
        assertEquals(ApproveOutcome.APPROVED, approve("transaction", row(id).uid))
        assertFalse(row(id).isPrivate)
    }

    @Test
    fun aBillMovesAsOneWhenApproved() = runTest {
        val bill = bill29()
        requestBillShare(bill)

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", bill.second.uid))

        assertBillSpace(bill, inPrivate = false)
        assertEquals(0, pendingTotal())
    }

    @Test
    fun approvingTheBillOfAMoveToPrivateMovesEverything() = runTest {
        val bill = bill29()
        requestBillPrivate(bill)

        assertEquals(ApproveOutcome.APPROVED, approve("bill", bill.billUid))

        assertBillSpace(bill, inPrivate = true)
        assertEquals(0, pendingTotal())
    }

    @Test
    fun aBillDoesNotMoveWhenOneExpenseCannot() = runTest {
        val accountId = account("Fake Account Two")
        val bill = bill29(secondAccount = accountId)
        requestBillShare(bill)
        setPrivate(accountId, true)

        assertRefused(ApprovalChecks.ACCOUNT_NOT_SHARED) { approve("bill", bill.billUid) }
        assertEquals(4, pendingTotal())
    }

    @Test
    fun aBillMoveIsRefusedWhenTheBillGotAnotherExpense() = runTest {
        val bill = bill29()
        requestBillShare(bill)
        db.transactionDao().insert(row(bill.first.id).copy(id = 0, uid = "fake-third-expense", amount = 500))

        assertRefused(ApprovalChecks.ENTRY_CHANGED) { approve("bill", bill.billUid) }
    }

    @Test
    fun anExpenseMoveIsRefusedWhenItGotAForRow() = runTest {
        val id = savedExpense()
        requestPrivate(id)
        val person = family.addPerson("Fake Person B")
        family.saveTransactionShares(row(id).uid, 1_000, setOf(person), false, 202611)

        assertRefused(ApprovalChecks.ENTRY_CHANGED) { approve("transaction", row(id).uid) }
    }

    @Test
    fun rejectingOnePartOfAMoveRejectsAllOfIt() = runTest {
        val bill = bill29()
        requestBillShare(bill)
        monthLocks.close(november)

        review.reject("transaction_member:${bill.shareUid}", null)

        assertEquals(0, pendingTotal())
        assertEquals(4, db.entityVersionDao().getAll().count { it.status == "REJECTED" })
        assertBillSpace(bill, inPrivate = true)
    }

    // ---- closed months ----

    @Test
    fun anEditIsNotApprovedInAClosedMonthButCanBeRejected() = runTest {
        val id = savedExpense(4_000, nov18)
        requestEdit(id) { it.copy(amount = 5_000) }
        monthLocks.close(november)

        assertRefused(monthClosed) { approve("transaction", row(id).uid) }
        assertEquals(4_000L, row(id).amount)

        review.reject("transaction:${row(id).uid}", null)
        assertEquals(0, pendingTotal())
    }

    @Test
    fun aDateChangeNeedsBothMonthsOpen() = runTest {
        val id = savedExpense(4_000, nov18)
        requestEdit(id) { it.copy(occurredAt = oct18) }

        monthLocks.close(october)
        assertRefused(monthClosed) { approve("transaction", row(id).uid) }
        monthLocks.reopen(october)
        monthLocks.close(november)
        assertRefused(monthClosed) { approve("transaction", row(id).uid) }

        assertEquals(FloatingTime.toStored(nov18), row(id).occurredAt)
    }

    @Test
    fun aNewEntryIsNotApprovedInAClosedMonth() = runTest {
        val uid = requestNew(expense(2_500, nov18))
        monthLocks.close(november)

        assertRefused(monthClosed) { approve("transaction", uid) }
        assertTrue(db.transactionDao().getAll().isEmpty())
    }

    @Test
    fun deletesAreNotApprovedInAClosedMonth() = runTest {
        val bill = bill29()
        val item = db.billDao().getAllItems().first()
        val share = db.familyAllocationDao().getTransactionMember(bill.shareUid)!!
        asMember()
        writer.apply(writer.change("transaction_member", share.uid, false, "DELETE", share, deleted = true) { })
        writer.apply(writer.change("bill_item", item.uid, false, "DELETE", item, deleted = true) { })
        writer.apply(writer.change("transaction", bill.second.uid, false, "DELETE", bill.second, deleted = true) { })
        asAdmin()
        monthLocks.close(november)

        assertRefused(monthClosed) { approve("transaction", bill.second.uid) }
        assertRefused(monthClosed) { approve("transaction_member", share.uid) }
        assertRefused(monthClosed) { approve("bill_item", item.uid) }
    }

    @Test
    fun aKeptBillsDeleteInAClosedMonthIsRefusedBeforeAsking() = runTest {
        val bill = bill29()
        asMember()
        bills.delete(bill.billId)
        asAdmin()
        bills.setKeepUntil(bill.billId, nov18.plusYears(2))
        monthLocks.close(november)

        assertRefused(monthClosed) { approve("bill", bill.billUid) }
    }

    // ---- accounts that are not shared ----

    @Test
    fun anEditNeedsASharedAccount() = runTest {
        val accountId = account("Fake Account One")
        val id = savedExpense(4_000, nov18, accountId)
        requestEdit(id) { it.copy(amount = 5_000) }
        setPrivate(accountId, true)

        assertRefused(ApprovalChecks.ACCOUNT_NOT_SHARED) { approve("transaction", row(id).uid) }
        assertEquals(4_000L, row(id).amount)
    }

    @Test
    fun aNewTransferNeedsASharedDestination() = runTest {
        val destination = account("Fake Account Two")
        val uid = requestNew(
            Transaction(
                type = TransactionType.TRANSFER, amount = 3_000, accountId = cashId(), toAccountId = destination,
                occurredAt = nov18,
            ),
        )
        setPrivate(destination, true)

        assertRefused(ApprovalChecks.ACCOUNT_NOT_SHARED) { approve("transaction", uid) }
        assertTrue(db.transactionDao().getAll().isEmpty())
    }

    @Test
    fun aBillEditNeedsASharedPaymentAccount() = runTest {
        val bill = bill29()
        val accountId = account("Fake Account One")
        val stored = db.billDao().getById(bill.billId)!!
        asMember()
        writer.apply(writer.change("bill", stored.uid, false, "EDIT", stored.copy(accountId = accountId)) { })
        asAdmin()
        setPrivate(accountId, true)

        assertRefused(ApprovalChecks.ACCOUNT_NOT_SHARED) { approve("bill", stored.uid) }
    }

    @Test
    fun anEditOfAnEntryThatIsNowPrivateIsRefused() = runTest {
        val id = savedExpense(4_000, nov18)
        requestEdit(id) { it.copy(amount = 5_000) }
        transactions.moveSpace(id, toPrivate = true)

        assertRefused(ApprovalChecks.ENTRY_CHANGED) { approve("transaction", row(id).uid) }
        assertTrue(row(id).isPrivate)
        assertEquals(4_000L, row(id).amount)
    }

    // ---- the same checks as saving ----

    @Test
    fun anAmountTheAdminTypesIsChecked() = runTest {
        val id = savedExpense(4_000, nov18)
        requestEdit(id) { it.copy(amount = 5_000) }
        val uid = row(id).uid

        listOf(
            "0" to "Amount must be greater than zero",
            "-500" to "Amount must be greater than zero",
            "100000000000001" to "Amount is too large",
        ).forEach { (typed, message) ->
            assertRefused(message) { approve("transaction", uid, mapOf("amount" to typed)) }
        }
        assertEquals(4_000L, row(id).amount)
    }

    @Test
    fun aValidAmountTheAdminTypesIsStored() = runTest {
        val id = savedExpense(4_000, nov18)
        requestEdit(id) { it.copy(amount = 5_000) }

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", row(id).uid, mapOf("amount" to "4500")))

        assertEquals(4_500L, row(id).amount)
    }

    @Test
    fun anArchivedAccountTakesNoNewEntryButKeepsItsOwn() = runTest {
        val accountId = account("Fake Account One")
        val old = savedExpense(4_000, nov18, accountId)
        val uid = requestNew(expense(2_500, nov18, accountId))
        db.accountDao().update(storedAccount(accountId).copy(archived = true))

        assertRefused("This account is archived") { approve("transaction", uid) }

        requestEdit(old) { it.copy(note = "Fake note") }
        assertEquals(ApproveOutcome.APPROVED, approve("transaction", row(old).uid))
        assertEquals("Fake note", row(old).note)
    }

    @Test
    fun aRetiredGroupTakesNoNewEntry() = runTest {
        val uid = requestNew(expense(2_500, nov18))
        CategoryRepository(db, clock, writer).setActive(cat("Vegetables"), false)

        assertRefused("This category is no longer used") { approve("transaction", uid) }
    }

    @Test
    fun aGroupOfTheWrongKindAndATransferToItselfAreRefused() = runTest {
        val income = db.categoryDao().getAll().first { it.kind == CategoryKind.INCOME }.id
        val wrongGroup = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 2_500, accountId = cashId(), toAccountId = null,
            categoryId = income, isRefund = false, occurredAt = FloatingTime.toStored(nov18), note = "", payee = "",
            createdAt = 1, updatedAt = 1,
        )
        val toItself = wrongGroup.copy(
            uid = "fake-transfer", type = TransactionType.TRANSFER, toAccountId = cashId(), categoryId = null,
        )
        asMember()
        writer.apply(writer.change("transaction", wrongGroup.uid, false, "ADD", wrongGroup) { })
        writer.apply(writer.change("transaction", toItself.uid, false, "ADD", toItself) { })
        asAdmin()

        assertRefused("Category does not match the transaction type") { approve("transaction", wrongGroup.uid) }
        assertRefused("Source and destination must be different") { approve("transaction", toItself.uid) }
    }

    @Test
    fun amountsOfABillItsLinesAndForRowsAreChecked() = runTest {
        val bill = bill29()
        val stored = db.billDao().getById(bill.billId)!!
        val item = db.billDao().getAllItems().first()
        val share = db.familyAllocationDao().getTransactionMember(bill.shareUid)!!
        asMember()
        writer.apply(writer.change("bill", stored.uid, false, "EDIT", stored.copy(total = -1)) { })
        writer.apply(writer.change("bill_item", item.uid, false, "EDIT", item.copy(amount = -1)) { })
        writer.apply(writer.change("transaction_member", share.uid, false, "EDIT", share.copy(shareAmount = -1)) { })
        asAdmin()

        assertRefused("The bill total is out of range.") { approve("bill", stored.uid) }
        assertRefused("The line amount is out of range.") { approve("bill_item", item.uid) }
        assertRefused("Transaction members are invalid.") { approve("transaction_member", share.uid) }
    }

    @Test
    fun anAccountUsedBySharedEntriesStaysShared() = runTest {
        val accountId = account("Fake Account One")
        savedExpense(4_000, nov18, accountId)
        val entity = storedAccount(accountId)
        asMember()
        writer.apply(writer.change("account", entity.uid, false, "MAKE_PRIVATE", entity.copy(isPrivate = true)) { })
        asAdmin()

        assertRefused(ApprovalChecks.ACCOUNT_IN_USE) { approve("account", entity.uid) }
        assertFalse(storedAccount(accountId).isPrivate)
    }

    @Test
    fun editsOfDifferentFieldsByTwoMembersAreStillMerged() = runTest {
        val id = savedExpense(4_000, nov18)
        val saved = transactions.get(id)!!
        asMember("member-1")
        transactions.save(saved.copy(amount = 5_000))
        asMember("member-2")
        transactions.save(saved.copy(note = "Fake note"))
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", row(id).uid))

        assertEquals(5_000L, row(id).amount)
        assertEquals("Fake note", row(id).note)
        assertNull(db.entityVersionDao().getAll().firstOrNull { it.status == "PENDING" })
    }

    // ---- what else uses an account ----

    private suspend fun requestAccount(id: Long, change: (AccountEntity) -> AccountEntity): String {
        val changed = change(storedAccount(id))
        asMember()
        writer.apply(writer.change("account", changed.uid, false, "EDIT", changed) { db.accountDao().update(changed) })
        asAdmin()
        return changed.uid
    }

    private suspend fun rule(
        uid: String,
        accountId: Long = 0,
        categoryId: Long = 0,
        withVersion: Boolean = true,
    ): RecurringRuleVersionEntity {
        val ruleId = db.recurringDao().insert(
            RecurringRuleEntity(uid = uid, isPrivate = false, createdAt = 1, updatedAt = 1),
        )
        val version = RecurringRuleVersionEntity(
            uid = "$uid-v0", ruleId = ruleId, effectiveFromCycle = 0, anchorCycle = 0,
            type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 5_000,
            accountId = if (accountId == 0L) cashId() else accountId, toAccountId = null,
            categoryId = if (categoryId == 0L) cat("Vegetables") else categoryId,
            isRefund = false, note = "", payee = "Fake Payee", frequency = Frequency.MONTHLY, interval = 1,
            startAt = FloatingTime.toStored(nov18), billOffsetDays = null, createdAt = 1,
        )
        if (withVersion) db.recurringDao().insertVersion(version)
        return db.recurringDao().getVersionByUid(version.uid) ?: version
    }

    private suspend fun requestVersion(version: RecurringRuleVersionEntity, kind: String = "EDIT") {
        asMember()
        writer.apply(writer.change("recurring_rule_version", version.uid, false, kind, version) { })
        asAdmin()
    }

    @Test
    fun anAccountUsedByARepeatingExpenseCannotBecomeAnInvestment() = runTest {
        val accountId = account("Fake Account One")
        val version = rule("fake-rule", accountId)
        val uid = requestAccount(accountId) { it.copy(type = AccountType.INVESTMENT) }

        assertRefused(ApprovalChecks.ACCOUNT_USED_BY_REPEATING) { approve("account", uid) }

        requestVersion(version.copy(accountId = cashId()))
        assertEquals(ApproveOutcome.APPROVED, approve("recurring_rule_version", version.uid))
        assertEquals(ApproveOutcome.APPROVED, approve("account", uid))
        assertEquals(AccountType.INVESTMENT, storedAccount(accountId).type)
    }

    @Test
    fun anAccountACardPaysFromIsArchivedOnlyAfterTheCardChanged() = runTest {
        suspend fun cardPaidFrom(name: String): Pair<Long, Long> {
            asAdmin()
            val bank = accounts.save(Account(name = "$name bank", type = AccountType.SAVINGS))
            val card = accounts.save(
                Account(
                    name = "$name card", type = AccountType.CREDIT_CARD,
                    card = CardDetails(defaultPaymentAccountId = bank),
                ),
            )
            return bank to card
        }
        val (archivedBank, firstCard) = cardPaidFrom("Fake first")
        val (deletedBank, secondCard) = cardPaidFrom("Fake second")
        asMember()
        accounts.setArchived(archivedBank, true)
        assertTrue(accounts.deleteIfUnused(deletedBank))
        asAdmin()
        val archivedUid = storedAccount(archivedBank).uid
        val deletedUid = storedAccount(deletedBank).uid

        assertRefused(ApprovalChecks.ACCOUNT_PAYS_A_CARD) { approve("account", archivedUid) }
        assertRefused(ApprovalChecks.ACCOUNT_PAYS_A_CARD) { approve("account", deletedUid) }

        assertEquals(ApproveOutcome.APPROVED, approve("account", storedAccount(firstCard).uid))
        assertEquals(ApproveOutcome.APPROVED, approve("account", archivedUid))
        assertRefused(ApprovalChecks.ACCOUNT_PAYS_A_CARD) { approve("account", deletedUid) }
        assertEquals(ApproveOutcome.APPROVED, approve("account", storedAccount(secondCard).uid))
        assertEquals(ApproveOutcome.APPROVED, approve("account", deletedUid))

        assertTrue(storedAccount(archivedBank).archived)
        assertNull(db.accountDao().getById(deletedBank))
    }

    @Test
    fun aCardNeedsAnActivePaymentAccount() = runTest {
        val archived = account("Fake archived")
        db.accountDao().update(storedAccount(archived).copy(archived = true))
        val investment = account("Fake fund", AccountType.INVESTMENT)
        val message = "Choose an active Cash, Savings, Current or Other account to pay this card from."

        listOf(archived, investment).forEach { source ->
            val card = account("Fake card $source", AccountType.CREDIT_CARD)
            val sourceUid = storedAccount(source).uid
            val uid = requestAccount(card) { it.copy(defaultPaymentAccountUid = sourceUid) }
            assertRefused(message) { approve("account", uid) }
        }
    }

    @Test
    fun deletingAnAccountInUseIsRefusedWithAMessage() = runTest {
        val accountId = account("Fake Account One")
        val uid = storedAccount(accountId).uid
        asMember()
        assertTrue(accounts.deleteIfUnused(accountId))
        savedExpense(4_000, nov18, accountId)

        assertRefused(ApprovalChecks.ACCOUNT_HAS_RECORDS) { approve("account", uid) }
    }

    // ---- values ----

    @Test
    fun aTypedValueThatIsNotValidIsRefused() = runTest {
        val id = savedExpense(4_000, oct18)
        requestEdit(id) { it.copy(amount = 5_000, occurredAt = oct18.plusDays(1)) }
        val uid = row(id).uid

        listOf("abc", "45.5").forEach { typed ->
            assertRefused(ApprovalChecks.INVALID_VALUE) { approve("transaction", uid, mapOf("amount" to typed)) }
        }

        monthLocks.close(november)
        // The same moment in November, written with an exponent.
        val typed = "${FloatingTime.toStored(nov18) / 10}e1"
        assertRefused(monthClosed) { approve("transaction", uid, mapOf("occurredAt" to typed)) }
    }

    @Test
    fun aBillLineChangedAfterTheMoveRequestAsksForItAgain() = runTest {
        val bill = bill29()
        requestBillShare(bill)
        val line = db.billDao().getAllItems().first()
        asMember(inSpace = Space.PRIVATE)
        val changed = line.copy(quantityMilli = 2_000)
        writer.apply(writer.change("bill_item", line.uid, true, "EDIT", changed) { db.billDao().updateItem(changed) })
        asAdmin()

        assertRefused(ApprovalChecks.ENTRY_CHANGED) { approve("bill", bill.billUid) }
    }

    // ---- repeating ----

    @Test
    fun aRepeatingCycleTakesOneEntry() = runTest {
        rule("fake-rule")
        val ruleId = db.recurringDao().getByUid("fake-rule")!!.id
        val first = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 5_000, accountId = cashId(), toAccountId = null,
            categoryId = cat("Vegetables"), isRefund = false, occurredAt = FloatingTime.toStored(nov18), note = "",
            payee = "", createdAt = 1, updatedAt = 1, recurringId = ruleId, recurringCycle = 0,
        )
        val second = first.copy(uid = "fake-second-entry")
        asMember()
        writer.apply(writer.change("transaction", first.uid, false, "ADD", first) { })
        writer.apply(writer.change("transaction", second.uid, false, "ADD", second) { })
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, approve("transaction", first.uid))

        assertRefused("This item already has a transaction.") { approve("transaction", second.uid) }
    }

    @Test
    fun aRepeatingVersionIsCheckedLikeSaving() = runTest {
        val accountId = account("Fake Account One")
        val noAmount = rule("fake-rule-one")
        val retiredGroup = rule("fake-rule-two")
        val kept = rule("fake-rule-three", accountId)
        val new = rule("fake-rule-four", accountId, withVersion = false)
        requestVersion(noAmount.copy(amount = 0))
        requestVersion(retiredGroup.copy(categoryId = cat("Dairy & Eggs")))
        requestVersion(kept.copy(note = "Fake note"))
        requestVersion(new, kind = "ADD")
        CategoryRepository(db, clock, writer).setActive(cat("Dairy & Eggs"), false)
        db.accountDao().update(storedAccount(accountId).copy(archived = true))

        assertRefused("Amount must be greater than zero") { approve("recurring_rule_version", noAmount.uid) }
        assertRefused("This category is no longer used") { approve("recurring_rule_version", retiredGroup.uid) }
        assertRefused("This account is archived") { approve("recurring_rule_version", new.uid) }
        assertEquals(ApproveOutcome.APPROVED, approve("recurring_rule_version", kept.uid))
        assertEquals("Fake note", db.recurringDao().getVersionByUid(kept.uid)!!.note)
    }

    /** A member's new expense in Vegetables, waiting for approval; returns its uid. */
    private suspend fun requestExpense(
        accountId: Long,
        ruleUid: String? = null,
        billId: Long? = null,
    ): String {
        val ruleId = ruleUid?.let { db.recurringDao().getByUid(it)!!.id }
        val entry = TransactionEntity(
            type = TransactionType.EXPENSE, amount = 5_000, accountId = accountId, toAccountId = null,
            categoryId = cat("Vegetables"), isRefund = false, occurredAt = FloatingTime.toStored(nov18), note = "",
            payee = "", createdAt = 1, updatedAt = 1, billId = billId, recurringId = ruleId,
            recurringCycle = ruleId?.let { 0 },
        )
        asMember()
        writer.apply(writer.change("transaction", entry.uid, false, "ADD", entry) { })
        asAdmin()
        return entry.uid
    }

    private suspend fun archive(accountId: Long) =
        db.accountDao().update(storedAccount(accountId).copy(archived = true))

    @Test
    fun anEntryOfARuleKeepsTheRulesArchivedAccount() = runTest {
        val accountId = account("Fake Account One")
        rule("fake-rule", accountId)
        val uid = requestExpense(accountId, ruleUid = "fake-rule")
        archive(accountId)

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", uid))
        assertEquals(accountId, db.transactionDao().getAll().single { it.uid == uid }.accountId)
    }

    @Test
    fun anEntryOfARuleKeepsTheRulesRetiredGroup() = runTest {
        rule("fake-rule")
        val uid = requestExpense(cashId(), ruleUid = "fake-rule")
        CategoryRepository(db, clock, writer).setActive(cat("Vegetables"), false)

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", uid))
        assertEquals(cat("Vegetables"), db.transactionDao().getAll().single { it.uid == uid }.categoryId)
    }

    @Test
    fun anExpenseOfABillKeepsTheBillsArchivedAccount() = runTest {
        val accountId = account("Fake Account One")
        asAdmin()
        val billId = bills.createDraft(null, accountId)
        val uid = requestExpense(accountId, billId = billId)
        archive(accountId)

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", uid))
        assertEquals(accountId, db.transactionDao().getAll().single { it.uid == uid }.accountId)
    }

    @Test
    fun anEntryOfARuleOrBillCannotUseAnotherArchivedAccount() = runTest {
        val kept = account("Fake Account One")
        val other = account("Fake Account Two")
        rule("fake-rule", kept)
        asAdmin()
        val billId = bills.createDraft(null, kept)
        val ofRule = requestExpense(other, ruleUid = "fake-rule")
        val ofBill = requestExpense(other, billId = billId)
        archive(other)

        assertRefused("This account is archived") { approve("transaction", ofRule) }
        assertRefused("This account is archived") { approve("transaction", ofBill) }
    }

    @Test
    fun aBillExpenseCannotBecomeARefundUnlessItWasOne() = runTest {
        val bill = bill29()
        asMember()
        val refund = bill.first.copy(isRefund = true)
        writer.apply(writer.change("transaction", refund.uid, false, "EDIT", refund) { })
        asAdmin()

        assertRefused("An expense from a bill can't be a refund") { approve("transaction", refund.uid) }

        // An entry stored as a refund before this rule may stay one.
        db.transactionDao().update(bill.second.copy(isRefund = true))
        asMember()
        val noted = bill.second.copy(isRefund = true, note = "Fake note")
        writer.apply(writer.change("transaction", noted.uid, false, "EDIT", noted) { })
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, approve("transaction", noted.uid))
    }

    // ---- payment method, purpose and stock item of an entry ----

    private suspend fun method(isPrivate: Boolean = false): PaymentMethodEntity {
        val entity = PaymentMethodEntity(
            name = "Fake Pay", type = PaymentMethodType.UPI, isPrivate = isPrivate, createdAt = 1, updatedAt = 1,
        )
        return entity.copy(id = db.paymentMethodDao().insert(entity))
    }

    private suspend fun stockItem(isPrivate: Boolean = false): InventoryItemEntity {
        val entity = InventoryItemEntity(
            name = "Rice", nameKey = "rice", unit = StockUnit.KG, isPrivate = isPrivate, createdAt = 1, updatedAt = 1,
        )
        return entity.copy(id = db.stockDao().insertItem(entity))
    }

    /** A member's edit of the stored row, for fields the screens don't write yet. */
    private suspend fun requestRow(id: Long, change: (TransactionEntity) -> TransactionEntity): String {
        val stored = row(id)
        asMember()
        writer.apply(writer.change("transaction", stored.uid, false, "EDIT", change(stored)) { })
        asAdmin()
        return stored.uid
    }

    @Test
    fun aSharedExpenseNeedsASharedPaymentMethodThatStillExists() = runTest {
        val id = savedExpense(4_000, nov18)
        val method = method()
        val uid = requestRow(id) { it.copy(paymentMethodId = method.id) }

        db.paymentMethodDao().update(method.copy(isPrivate = true))
        assertRefused(ApprovalChecks.METHOD_NOT_SHARED) { approve("transaction", uid) }
        db.paymentMethodDao().delete(method.id)
        assertRefused(ApprovalChecks.METHOD_MISSING) { approve("transaction", uid) }
    }

    @Test
    fun aSharedExpenseNeedsASharedPurposeThatStillExists() = runTest {
        val id = savedExpense(4_000, nov18)
        val purpose = PurposeEntity(name = "Trip", createdAt = 1, updatedAt = 1).let {
            it.copy(id = db.purposeDao().insert(it))
        }
        val uid = requestRow(id) { it.copy(purposeId = purpose.id) }

        db.purposeDao().update(purpose.copy(isPrivate = true))
        assertRefused(ApprovalChecks.PURPOSE_NOT_SHARED) { approve("transaction", uid) }
        db.purposeDao().delete(purpose.id)
        assertRefused(ApprovalChecks.PURPOSE_MISSING) { approve("transaction", uid) }
    }

    @Test
    fun onlyAnExpenseIsApprovedWithAPaymentMethod() = runTest {
        val id = savedExpense(4_000, nov18)
        val method = method()
        val uid = requestRow(id) { it.copy(type = TransactionType.INCOME, paymentMethodId = method.id) }

        assertRefused(ApprovalChecks.ONLY_AN_EXPENSE) { approve("transaction", uid) }
    }

    @Test
    fun aSharedExpensesItemsNeedASharedStockItem() = runTest {
        val id = savedExpense(4_000, nov18)
        val item = stockItem()
        db.expenseLineDao().insertAll(
            listOf(
                ExpenseLineEntity(
                    transactionId = id, position = 0, item = "Rice", categoryId = cat("Vegetables"), amount = 4_000,
                    stockItemId = item.id,
                ),
            ),
        )
        val uid = requestRow(id) { it.copy(note = "Fake note") }

        db.stockDao().updateItem(item.copy(isPrivate = true))
        assertRefused(ApprovalChecks.STOCK_ITEM_NOT_SHARED) { approve("transaction", uid) }
    }

    @Test
    fun aMoveToSharedNeedsASharedPaymentMethod() = runTest {
        val id = privateExpense()
        val method = method()
        db.transactionDao().update(row(id).copy(paymentMethodId = method.id))
        requestShare(id)
        // Made private after the request: moveSpace itself refuses to ask for a move with a private method.
        db.paymentMethodDao().update(method.copy(isPrivate = true))

        assertRefused(ApprovalChecks.METHOD_NOT_SHARED) { approve("transaction", row(id).uid) }
        assertTrue(row(id).isPrivate)
    }

    @Test
    fun aBillsMoveToSharedNeedsSharedStockItemsOnItsLines() = runTest {
        val bill = bill29()
        requestBillShare(bill)
        val line = db.billDao().getItems(bill.billId).first()
        db.billDao().updateItem(line.copy(stockItemId = stockItem(isPrivate = true).id))

        assertRefused(ApprovalChecks.STOCK_ITEM_NOT_SHARED) { approve("bill", bill.billUid) }
        assertBillSpace(bill, inPrivate = true)
    }

    @Test
    fun aSharedBillLineNeedsASharedStockItem() = runTest {
        val bill = bill29()
        val line = db.billDao().getItems(bill.billId).first()
        val changed = line.copy(stockItemId = stockItem(isPrivate = true).id)
        asMember()
        writer.apply(writer.change("bill_item", line.uid, false, "EDIT", changed) { })
        asAdmin()

        assertRefused(ApprovalChecks.STOCK_ITEM_NOT_SHARED) { approve("bill_item", line.uid) }
    }

    @Test
    fun aSharedBillNeedsASharedPaymentMethod() = runTest {
        val bill = bill29()
        val stored = db.billDao().getById(bill.billId)!!
        val method = method()
        asMember()
        writer.apply(writer.change("bill", stored.uid, false, "EDIT", stored.copy(paymentMethodId = method.id)) { })
        asAdmin()
        db.paymentMethodDao().update(method.copy(isPrivate = true))

        assertRefused(ApprovalChecks.METHOD_NOT_SHARED) { approve("bill", stored.uid) }
    }

    // ---- payment methods and purposes ----

    private suspend fun method(vararg accountIds: Long, active: Boolean = true): PaymentMethodEntity {
        val dao = db.paymentMethodDao()
        val id = dao.insert(
            PaymentMethodEntity(
                name = "Fake Pay", type = PaymentMethodType.UPI, active = active, createdAt = 1, updatedAt = 1,
            ),
        )
        dao.insertLinks(accountIds.map { PaymentMethodAccountEntity(methodId = id, accountId = it) })
        return dao.getById(id)!!
    }

    private suspend fun purpose(active: Boolean = true): PurposeEntity {
        val id = db.purposeDao().insert(
            PurposeEntity(name = "Fake Trip", active = active, createdAt = 1, updatedAt = 1),
        )
        return db.purposeDao().getById(id)!!
    }

    @Test
    fun aMethodAndAPurposeThatFitAreApproved() = runTest {
        val id = savedExpense()
        val pay = method(cashId())
        val trip = purpose()
        val uid = requestRow(id) { it.copy(paymentMethodId = pay.id, purposeId = trip.id) }

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", uid))

        assertEquals(pay.id, row(id).paymentMethodId)
        assertEquals(trip.id, row(id).purposeId)
    }

    @Test
    fun aMissingMethodOrPurposeIsRefused() = runTest {
        val first = savedExpense()
        val second = savedExpense()
        val pay = method(cashId())
        val trip = purpose()
        val withMethod = requestRow(first) { it.copy(paymentMethodId = pay.id) }
        val withPurpose = requestRow(second) { it.copy(purposeId = trip.id) }
        db.paymentMethodDao().delete(pay.id)
        db.purposeDao().delete(trip.id)

        assertRefused(ApprovalChecks.METHOD_MISSING) { approve("transaction", withMethod) }
        assertRefused(ApprovalChecks.PURPOSE_MISSING) { approve("transaction", withPurpose) }
    }

    @Test
    fun aMethodOrPurposeThatIsNotSharedIsRefused() = runTest {
        val first = savedExpense()
        val second = savedExpense()
        val pay = method(cashId())
        val trip = purpose()
        val withMethod = requestRow(first) { it.copy(paymentMethodId = pay.id) }
        val withPurpose = requestRow(second) { it.copy(purposeId = trip.id) }
        db.paymentMethodDao().update(pay.copy(isPrivate = true))
        db.purposeDao().update(trip.copy(isPrivate = true))

        assertRefused(ApprovalChecks.METHOD_NOT_SHARED) { approve("transaction", withMethod) }
        assertRefused(ApprovalChecks.PURPOSE_NOT_SHARED) { approve("transaction", withPurpose) }
    }

    @Test
    fun anInactiveMethodOrPurposeIsNotNewOnAnEntry() = runTest {
        val first = savedExpense()
        val second = savedExpense()
        val pay = method(cashId(), active = false)
        val trip = purpose(active = false)
        val withMethod = requestRow(first) { it.copy(paymentMethodId = pay.id) }
        val withPurpose = requestRow(second) { it.copy(purposeId = trip.id) }

        assertRefused("This payment method is inactive. Choose another one.") { approve("transaction", withMethod) }
        assertRefused("This purpose is inactive. Choose another one or clear it.") {
            approve("transaction", withPurpose)
        }
    }

    @Test
    fun anInactiveMethodAndPurposeStayWhereTheEntryHasThem() = runTest {
        val id = savedExpense()
        val pay = method(cashId(), active = false)
        val trip = purpose(active = false)
        db.transactionDao().update(row(id).copy(paymentMethodId = pay.id, purposeId = trip.id))
        val uid = requestRow(id) { it.copy(note = "Fake note") }

        assertEquals(ApproveOutcome.APPROVED, approve("transaction", uid))

        assertEquals(pay.id, row(id).paymentMethodId)
        assertEquals(trip.id, row(id).purposeId)
    }

    @Test
    fun aMethodThatIsNotLinkedIsRefused() = runTest {
        val accountId = account("Fake Account One")
        val other = account("Fake Account Two")
        val id = savedExpense(accountId = accountId)
        val pay = method(other)
        val uid = requestRow(id) { it.copy(paymentMethodId = pay.id) }

        assertRefused("This payment method isn't linked to Fake Account One. Choose another one.") {
            approve("transaction", uid)
        }
    }

    @Test
    fun aKeptMethodMustBeLinkedToAChangedAccount() = runTest {
        val accountId = account("Fake Account One")
        val other = account("Fake Account Two")
        val id = savedExpense(accountId = accountId)
        val pay = method(accountId)
        db.transactionDao().update(row(id).copy(paymentMethodId = pay.id))
        val uid = requestRow(id) { it.copy(accountId = other) }

        assertRefused("This payment method isn't linked to Fake Account Two. Choose another one.") {
            approve("transaction", uid)
        }
    }

    @Test
    fun anIncomeTakesNoMethodOrPurpose() = runTest {
        val pay = method(cashId())
        val income = TransactionEntity(
            type = TransactionType.INCOME, amount = 2_500, accountId = cashId(), toAccountId = null,
            categoryId = db.categoryDao().getAll().first { it.kind == CategoryKind.INCOME }.id, isRefund = false,
            occurredAt = FloatingTime.toStored(nov18), note = "", payee = "", createdAt = 1, updatedAt = 1,
            paymentMethodId = pay.id,
        )
        asMember()
        writer.apply(writer.change("transaction", income.uid, false, "ADD", income) { })
        asAdmin()

        assertRefused(ApprovalChecks.ONLY_AN_EXPENSE) { approve("transaction", income.uid) }
    }

    @Test
    fun aBillsMethodAndPurposeAreChecked() = runTest {
        val bill = bill29()
        val elsewhere = method(account("Fake Account One"))
        val trip = purpose(active = false)
        val stored = db.billDao().getById(bill.billId)!!
        asMember()
        writer.apply(writer.change("bill", stored.uid, false, "EDIT", stored.copy(paymentMethodId = elsewhere.id)) { })
        asAdmin()
        val cash = storedAccount(cashId()).name

        assertRefused("This payment method isn't linked to $cash. Choose another one.") {
            approve("bill", stored.uid)
        }

        review.reject("bill:${stored.uid}", null)
        asMember()
        writer.apply(writer.change("bill", stored.uid, false, "EDIT", stored.copy(purposeId = trip.id)) { })
        asAdmin()
        assertRefused("This purpose is inactive. Choose another one or clear it.") { approve("bill", stored.uid) }
    }

    /** The bill of [bill29], approved, with a method and purpose that became inactive; a member asks for one more expense of it. */
    private suspend fun requestExpenseOfBill(linked: Boolean, active: Boolean): Triple<String, Long, Long> {
        val bill = db.billDao().getById(bill29().billId)!!
        val accountId = bill.accountId!!
        val pay = if (linked) method(accountId, active = active) else method(account("Fake Account One"), active = active)
        val trip = purpose(active = active)
        db.billDao().update(bill.copy(status = BillStatus.POSTED, paymentMethodId = pay.id, purposeId = trip.id))
        val added = row(savedExpense(accountId = accountId)).copy(
            id = 0, uid = "fake-new-expense", billId = bill.id, paymentMethodId = pay.id, purposeId = trip.id,
        )
        asMember()
        writer.apply(writer.change("transaction", added.uid, false, "ADD", added) { })
        asAdmin()
        return Triple(added.uid, pay.id, trip.id)
    }

    private suspend fun assertExpenseOfBillApproved(request: Triple<String, Long, Long>) {
        assertEquals(ApproveOutcome.APPROVED, approve("transaction", request.first))
        val stored = db.transactionDao().getAll().first { it.uid == request.first }
        assertEquals(request.second, stored.paymentMethodId)
        assertEquals(request.third, stored.purposeId)
    }

    @Test
    fun aNewExpenseOfABillKeepsTheBillsInactiveMethodAndPurpose() = runTest {
        assertExpenseOfBillApproved(requestExpenseOfBill(linked = true, active = false))
    }

    @Test
    fun aNewExpenseOfABillKeepsTheBillsMethodThatIsNoLongerLinked() = runTest {
        assertExpenseOfBillApproved(requestExpenseOfBill(linked = false, active = true))
    }

    @Test
    fun aDraftBillWithAnInactiveMethodOrPurposeIsNotApproved() = runTest {
        val stored = db.billDao().getById(bill29().billId)!!
        val pay = method(stored.accountId!!, active = false)
        val trip = purpose(active = false)
        for ((methodId, purposeId, text) in listOf(
            Triple(pay.id, null, "This payment method is inactive. Choose another one."),
            Triple(null, trip.id, "This purpose is inactive. Choose another one or clear it."),
        )) {
            val draft = stored.copy(status = BillStatus.DRAFT, paymentMethodId = methodId, purposeId = purposeId)
            db.billDao().update(draft)
            asMember()
            writer.apply(writer.change("bill", stored.uid, false, "EDIT", draft.copy(status = BillStatus.POSTED)) { })
            asAdmin()
            assertRefused(text) { approve("bill", stored.uid) }
            review.reject("bill:${stored.uid}", null)
        }
    }

    @Test
    fun aNewExpenseOfADraftBillTakesNoInactiveMethod() = runTest {
        val request = requestExpenseOfBill(linked = true, active = false)
        val bill = db.billDao().getAll().single()
        db.billDao().update(bill.copy(status = BillStatus.DRAFT))

        assertRefused("This payment method is inactive. Choose another one.") { approve("transaction", request.first) }
    }

    @Test
    fun aDeletedDraftComingBackApprovedNeedsActiveValues() = runTest {
        asAdmin()
        val pay = method(cashId())
        val id = bills.createDraft(null, cashId())
        bills.saveDraft(bills.get(id)!!.copy(billDate = nov10, paymentMethodId = pay.id), emptyList())
        val draft = db.billDao().getById(id)!!
        asMember()
        writer.apply(writer.change("bill", draft.uid, false, "EDIT", draft.copy(status = BillStatus.POSTED)) { })
        asAdmin()
        bills.delete(id)
        db.paymentMethodDao().update(pay.copy(active = false))

        assertRefused("This payment method is inactive. Choose another one.") { approve("bill", draft.uid) }
    }

    @Test
    fun aMoveToSharedNeedsASharedMethod() = runTest {
        val id = privateExpense()
        val pay = method(cashId())
        db.transactionDao().update(row(id).copy(paymentMethodId = pay.id))
        requestShare(id)
        db.paymentMethodDao().update(pay.copy(isPrivate = true))

        assertRefused(ApprovalChecks.METHOD_NOT_SHARED) { approve("transaction", row(id).uid) }
        assertTrue(row(id).isPrivate)
    }
}
