package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.review.ApproveOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * 0.4.0 review fixes F2: Admin review of bills (kept bill delete asks first, checks run again, scanned is
 * kept) and Apply on a skipped bulk change, against an in-memory Room database with a switchable role.
 */
@RunWith(AndroidJUnit4::class)
class AdminReviewBillApprovalTest {

    private lateinit var context: Context
    private lateinit var family: RoomExpenseFamilyRepository
    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var bills: BillRepository
    private lateinit var review: RoomAdminReviewRepository
    private lateinit var monthLocks: RoomMonthLockRepository
    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        writer = VersionedWriter(db, clock, provider, SharedSpaceProvider, SnapshotJsonCodec(db))
        family = RoomExpenseFamilyRepository(db, clock, writer)
        bills = BillRepository(
            db, clock, BillImageStore(context),
            object : BillTextRecognizer {
                override suspend fun recognize(image: File): List<OcrLine> = emptyList()
            },
            writer, family,
        )
        review = RoomAdminReviewRepository(db, clock, writer, bills)
        monthLocks = RoomMonthLockRepository(db, clock, writer)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun asAdmin() { identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED) }
    private fun asMember() { identity = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED) }

    private suspend fun cat(name: String) = db.categoryDao().getAll().first { it.name == name }.id
    private suspend fun cashId() = db.accountDao().getAll().first().id

    /** A posted bill dated 18 Nov with one Veggie line; the Admin creates it. */
    private suspend fun postedBill(scanned: Boolean = false): Long {
        asAdmin()
        val id = bills.createDraft(if (scanned) "photo.jpg" else null, cashId())
        bills.approve(
            bills.get(id)!!.copy(merchant = "Fresh Mart", billDate = nov18),
            listOf(BillItem(position = 0, description = "Veggie", amount = 4_001, categoryId = cat("Vegetables"))),
        )
        return id
    }

    private suspend fun refusal(block: suspend () -> Unit): String {
        try {
            block()
        } catch (e: IntegrityException) {
            return e.message.orEmpty()
        }
        fail("expected IntegrityException")
        return ""
    }

    private suspend fun pendingCount(type: String, uid: String) =
        db.entityVersionDao().getPendingForEntity(type, uid).size

    // ---- F2-2: skipped bulk changes and closed months ----

    @Test
    fun applySkippedBulkChangeInStillClosedMonthIsRefusedAndKeepsTheNotice() = runTest {
        val id = postedBill()
        monthLocks.close(YearMonth.of(2026, 11))
        asMember()
        val result = bills.changePastCategories("Veggie", cat("Dining"))
        assertEquals(1, result.skippedClosedMonths)
        asAdmin()
        val notice = review.observeSkippedBulkChanges().first().single()
        val txBefore = db.transactionDao().getForBill(id)
        val versionsBefore = db.entityVersionDao().getAll().size

        val message = refusal { review.applySkippedBulkChange(notice.id) }

        assertEquals("Reopen the closed months and try again", message)
        assertEquals(listOf(notice), review.observeSkippedBulkChanges().first())
        assertNotNull(db.syncStateDao().get(ADMIN_SKIPPED_BULK_NOTICE_KEY))
        assertEquals(txBefore, db.transactionDao().getForBill(id))
        assertEquals(versionsBefore, db.entityVersionDao().getAll().size)
    }

    @Test
    fun applySkippedBulkChangeWorksAfterTheMonthIsReopened() = runTest {
        val id = postedBill()
        val dining = cat("Dining")
        monthLocks.close(YearMonth.of(2026, 11))
        asMember()
        bills.changePastCategories("Veggie", dining)
        asAdmin()
        val notice = review.observeSkippedBulkChanges().first().single()
        monthLocks.reopen(YearMonth.of(2026, 11))

        review.applySkippedBulkChange(notice.id)

        assertEquals(listOf<Long?>(dining), db.transactionDao().getForBill(id).map { it.categoryId })
        assertTrue(review.observeSkippedBulkChanges().first().isEmpty())
        assertNull(db.syncStateDao().get(ADMIN_SKIPPED_BULK_NOTICE_KEY))
    }

    @Test
    fun adminOwnSkippedEntriesDoNotCreateAnAdminNotice() = runTest {
        val id = postedBill()
        monthLocks.close(YearMonth.of(2026, 11))
        val txBefore = db.transactionDao().getForBill(id)

        val result = bills.changePastCategories("Veggie", cat("Dining"))

        assertEquals(1, result.skippedClosedMonths)
        assertEquals(0, result.changedEntries)
        assertTrue(review.observeSkippedBulkChanges().first().isEmpty())
        assertNull(db.syncStateDao().get(ADMIN_SKIPPED_BULK_NOTICE_KEY))
        assertEquals(txBefore, db.transactionDao().getForBill(id))
    }

    // ---- F2-4: scanned is kept when an older pending bill edit is approved ----

    @Test
    fun approvingAPreV6PendingBillEditKeepsScanned() = runTest {
        val id = postedBill(scanned = true)
        val bill = db.billDao().getById(id)!!
        assertTrue(bill.scanned)
        // The latest approved version and the member's edit are older snapshots without the scanned field.
        val codec = SnapshotJsonCodec(db)
        fun withoutScanned(json: String) = JsonObject(Json.parseToJsonElement(json).let { it as JsonObject } - "scanned").toString()
        val latest = db.entityVersionDao().latestApproved("bill", bill.uid)!!
        db.entityVersionDao().update(latest.copy(snapshot = withoutScanned(latest.snapshot)))
        asMember()
        writer.apply(
            writer.change(
                "bill", bill.uid, false, "EDIT", bill,
                snapshotOverride = withoutScanned(codec.encode(bill.copy(merchant = "Other Mart"))),
            ) { },
        )
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:${bill.uid}", emptyMap()))

        val stored = db.billDao().getById(id)!!
        assertEquals("Other Mart", stored.merchant)
        assertTrue(stored.scanned)
    }

    // ---- F2-5: a kept bill's deletion asks first; bill checks run again ----

    /** A member's delete of the bill: one request per expense and line, then the bill. */
    private suspend fun requestDelete(billId: Long): String {
        val bill = db.billDao().getById(billId)!!
        asMember()
        db.transactionDao().getForBill(billId).forEach {
            writer.apply(writer.change("transaction", it.uid, false, "DELETE", it, deleted = true) { })
        }
        db.billDao().getItems(billId).forEach {
            writer.apply(writer.change("bill_item", it.uid, false, "DELETE", it, deleted = true) { })
        }
        writer.apply(writer.change("bill", bill.uid, false, "DELETE", bill, deleted = true) { })
        asAdmin()
        return bill.uid
    }

    @Test
    fun approvingTheDeleteOfAKeptBillAsksFirstAndDeletesNothing() = runTest {
        val id = postedBill()
        bills.setKeepUntil(id, nov18.plusYears(2))
        val uid = requestDelete(id)
        val txBefore = db.transactionDao().getForBill(id)

        val outcome = review.approve("bill:$uid", emptyMap())

        assertEquals(ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION, outcome)
        assertNotNull(db.billDao().getById(id))
        assertEquals(txBefore, db.transactionDao().getForBill(id))
        assertEquals(1, pendingCount("bill", uid))
    }

    @Test
    fun approvingTheDeleteOfAKeptBillDeletesItOnceConfirmed() = runTest {
        val id = postedBill()
        bills.setKeepUntil(id, nov18.plusYears(2))
        val uid = requestDelete(id)

        val outcome = review.approve("bill:$uid", emptyMap(), confirmDeleteKeptBill = true)

        assertEquals(ApproveOutcome.APPROVED, outcome)
        assertNull(db.billDao().getById(id))
        assertEquals(0, pendingCount("bill", uid))
    }

    @Test
    fun approvingTheDeleteOfABillThatIsNotKeptDeletesAsBefore() = runTest {
        val id = postedBill()
        val uid = requestDelete(id)

        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:$uid", emptyMap()))

        assertNull(db.billDao().getById(id))
    }

    @Test
    fun rejectingTheDeleteOfAKeptBillAlwaysWorks() = runTest {
        val id = postedBill()
        bills.setKeepUntil(id, nov18.plusYears(2))
        val uid = requestDelete(id)

        review.reject("bill:$uid", null)

        assertNotNull(db.billDao().getById(id))
        assertEquals(0, pendingCount("bill", uid))
    }

    @Test
    fun approvingABillEditWithATooLongReceiptNumberIsRefused() = runTest {
        val id = postedBill()
        val bill = db.billDao().getById(id)!!
        asMember()
        writer.apply(writer.change("bill", bill.uid, false, "EDIT", bill.copy(receiptNumber = "R".repeat(31))) { })
        asAdmin()

        val message = refusal { review.approve("bill:${bill.uid}", emptyMap()) }

        assertEquals("A receipt number has at most 30 characters", message)
        assertEquals(bill, db.billDao().getById(id))
        assertEquals(1, pendingCount("bill", bill.uid))
    }

    @Test
    fun approvingABillEditWithKeepUntilBeforeTheBillDateIsRefused() = runTest {
        val id = postedBill()
        val bill = db.billDao().getById(id)!!
        val before = FloatingTime.toStored(nov18.minusDays(1))
        asMember()
        writer.apply(writer.change("bill", bill.uid, false, "EDIT", bill.copy(keepUntil = before)) { })
        asAdmin()

        val message = refusal { review.approve("bill:${bill.uid}", emptyMap()) }

        assertEquals("The keep-until date can't be before the bill date.", message)
        assertNull(db.billDao().getById(id)!!.keepUntil)
        assertFalse(pendingCount("bill", bill.uid) == 0)
    }

    // ---- F3: second-round fixes ----

    private fun asPersonal() { identity = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL) }

    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    @Test
    fun approvingTheDeleteOfAKeptBillsExpenseAsksFirst() = runTest {
        val id = postedBill()
        val billUid = db.billDao().getById(id)!!.uid
        val tx = db.transactionDao().getForBill(id).single()
        val item = db.billDao().getAllItems().single()
        // A Reviewer deletes the bill: one request per expense, line and the bill itself.
        asMember()
        assertEquals(1, bills.delete(id))
        asAdmin()
        bills.setKeepUntil(id, nov18.plusYears(2))

        assertEquals(ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION, review.approve("transaction:${tx.uid}", emptyMap()))
        assertEquals(ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION, review.approve("bill_item:${item.uid}", emptyMap()))
        assertEquals(listOf(tx), db.transactionDao().getForBill(id))
        assertNotNull(db.billDao().getAllItems().firstOrNull { it.uid == item.uid })
        assertEquals(1, pendingCount("transaction", tx.uid))

        assertEquals(ApproveOutcome.APPROVED, review.approve("transaction:${tx.uid}", emptyMap(), confirmDeleteKeptBill = true))
        // The kept bill goes as one: never left added with its expenses deleted.
        assertTrue(db.transactionDao().getForBill(id).isEmpty())
        assertNull(db.billDao().getById(id))
        assertEquals(0, pendingCount("bill", billUid))
    }

    @Test
    fun rejectingTheDeleteOfAKeptBillsExpenseAlwaysWorks() = runTest {
        val id = postedBill()
        val tx = db.transactionDao().getForBill(id).single()
        asMember()
        bills.delete(id)
        asAdmin()
        bills.setKeepUntil(id, nov18.plusYears(2))

        review.reject("transaction:${tx.uid}", null)

        assertEquals(listOf(tx), db.transactionDao().getForBill(id))
        assertEquals(0, pendingCount("transaction", tx.uid))
    }

    private fun photo(name: String) = File(File(context.filesDir, "bills").apply { mkdirs() }, name).apply { writeText("x") }

    @Test
    fun approvingABillDeleteRemovesItsPhoto() = runTest {
        val file = photo("photo.jpg")
        val id = postedBill(scanned = true)
        val uid = requestDelete(id)
        assertTrue(file.isFile)

        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:$uid", emptyMap()))

        assertNull(db.billDao().getById(id))
        assertFalse(file.exists())
    }

    @Test
    fun aKeptBillsPhotoStaysUntilTheDeleteIsConfirmed() = runTest {
        val file = photo("photo.jpg")
        val id = postedBill(scanned = true)
        bills.setKeepUntil(id, nov18.plusYears(2))
        val uid = requestDelete(id)

        assertEquals(ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION, review.approve("bill:$uid", emptyMap()))
        assertTrue(file.isFile)

        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:$uid", emptyMap(), confirmDeleteKeptBill = true))
        assertFalse(file.exists())
    }

    @Test
    fun applySkippedBulkChangeInPrivateModeNamesPrivateModeBeforeClosedMonths() = runTest {
        postedBill()
        monthLocks.close(YearMonth.of(2026, 11))
        asMember()
        bills.changePastCategories("Veggie", cat("Dining"))
        asAdmin()
        val notice = review.observeSkippedBulkChanges().first().single()
        val privateSpace = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val privateBills = BillRepository(db, clock, BillImageStore(context), noOcr, writer, family, privateSpace)
        val privateReview = RoomAdminReviewRepository(db, clock, writer, privateBills)

        val message = refusal { privateReview.applySkippedBulkChange(notice.id) }

        assertEquals("Switch off Private mode to apply the skipped family entries.", message)
        assertEquals(listOf(notice), review.observeSkippedBulkChanges().first())
    }

    @Test
    fun pendingRegroupShareWithoutItsExpenseIsRefused() = runTest {
        val share = TransactionMemberEntity(transactionUid = "missing-expense", personUid = "person-1", shareAmount = 100, isPrivate = false)
        asMember()
        writer.apply(writer.change("transaction_member", share.uid, false, "ADD", share) { })
        asAdmin()

        val message = refusal { review.approve("transaction_member:${share.uid}", emptyMap()) }

        assertEquals("Approve the new expense first.", message)
        assertNull(db.familyAllocationDao().getTransactionMember(share.uid))
        assertEquals(1, pendingCount("transaction_member", share.uid))
    }

    @Test
    fun approvingABillEditWithA30CharReceiptAndSpacesPasses() = runTest {
        val id = postedBill()
        val bill = db.billDao().getById(id)!!
        val receipt = "R".repeat(30)
        asMember()
        writer.apply(writer.change("bill", bill.uid, false, "EDIT", bill.copy(receiptNumber = "  $receipt  ")) { })
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:${bill.uid}", emptyMap()))

        assertEquals(receipt, db.billDao().getById(id)!!.receiptNumber)
        assertEquals(0, pendingCount("bill", bill.uid))
    }

    @Test
    fun approvingABillEditWithABlankReceiptStoresNone() = runTest {
        val id = postedBill()
        val bill = db.billDao().getById(id)!!
        asMember()
        writer.apply(writer.change("bill", bill.uid, false, "EDIT", bill.copy(receiptNumber = "   ")) { })
        asAdmin()

        review.approve("bill:${bill.uid}", emptyMap())

        assertNull(db.billDao().getById(id)!!.receiptNumber)
    }

    @Test
    fun individualModeSkippedEntriesRecordNoNotice() = runTest {
        asPersonal()
        val id = postedBill().also { asPersonal() }
        monthLocks.close(YearMonth.of(2026, 11))
        val txBefore = db.transactionDao().getForBill(id)

        val result = bills.changePastCategories("Veggie", cat("Dining"))

        assertEquals(1, result.skippedClosedMonths)
        assertTrue(result.authorCanReopenMonths)
        assertTrue(review.observeSkippedBulkChanges().first().isEmpty())
        assertNull(db.syncStateDao().get(ADMIN_SKIPPED_BULK_NOTICE_KEY))
        assertEquals(txBefore, db.transactionDao().getForBill(id))
    }

    @Test
    fun aReviewerResultSaysOnlyTheAdminCanReopenMonths() = runTest {
        postedBill()
        monthLocks.close(YearMonth.of(2026, 11))
        asMember()
        assertFalse(bills.changePastCategories("Veggie", cat("Dining")).authorCanReopenMonths)
        asAdmin()
        assertTrue(bills.changePastCategories("Veggie", cat("Dining")).authorCanReopenMonths)
    }

    @Test
    fun approvingDeleteAndEditOfAKeptBillTogetherKeepsTheBill() = runTest {
        val id = postedBill()
        bills.setKeepUntil(id, nov18.plusYears(2))
        val bill = db.billDao().getById(id)!!
        asMember()
        writer.apply(writer.change("bill", bill.uid, false, "EDIT", bill.copy(merchant = "Other Mart")) { })
        writer.apply(writer.change("bill", bill.uid, false, "DELETE", bill, deleted = true) { })
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:${bill.uid}", emptyMap()))

        val stored = db.billDao().getById(id)!!
        assertEquals("Other Mart", stored.merchant)
        assertNotNull(stored.keepUntil)
        assertEquals(0, pendingCount("bill", bill.uid))
        assertEquals(1, db.transactionDao().getForBill(id).size)
    }
}
