package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.review.ApproveOutcome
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
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Admin review: kept bill deletes, For rows of a deleted expense and item lines. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class AdminReviewFixesTest {

    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var family: RoomExpenseFamilyRepository
    private lateinit var bills: BillRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var review: RoomAdminReviewRepository
    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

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
        writer = VersionedWriter(db, clock, provider, SharedSpaceProvider, SnapshotJsonCodec(db))
        family = RoomExpenseFamilyRepository(db, clock, writer)
        bills = BillRepository(
            db, clock, BillImageStore(context),
            object : BillTextRecognizer {
                override suspend fun recognize(image: File): List<OcrLine> = emptyList()
            },
            writer, family,
        )
        transactions = TransactionRepository(db, clock, writer, family)
        review = RoomAdminReviewRepository(db, clock, writer, bills)
    }

    @After
    fun tearDown() = db.close()

    private fun asAdmin() { identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED) }
    private fun asMember(id: String = "member-1") { identity = WriteIdentity(id, id, FamilyRole.REVIEWER, AppMode.SHARED) }

    private suspend fun cat(name: String) = db.categoryDao().getAll().first { it.name == name }.id
    private suspend fun cashId() = db.accountDao().getAll().first().id

    private suspend fun postedBill(): Long {
        asAdmin()
        val id = bills.createDraft(null, cashId())
        bills.approve(
            bills.get(id)!!.copy(merchant = "Fresh Mart", billDate = nov18),
            listOf(
                BillItem(position = 0, description = "Veggie", amount = 4_001, categoryId = cat("Vegetables")),
                BillItem(position = 1, description = "Milk", amount = 5_600, categoryId = cat("Dairy & Eggs")),
            ),
        )
        return id
    }

    private suspend fun shareFor(transactionUid: String, amount: Long): String {
        asAdmin()
        val person = family.addPerson("Fake Person A")
        family.saveTransactionShares(transactionUid, amount, setOf(person), false, 202611)
        return db.familyAllocationDao().getTransactionMembers(transactionUid).single().uid
    }

    private suspend fun pendingCount(type: String, uid: String) =
        db.entityVersionDao().getPendingForEntity(type, uid).size

    private suspend fun pendingTotal() = db.entityVersionDao().getAll().count { it.status == "PENDING" }

    @Test
    fun removingALineOrChangingForOfAKeptBillDoesNotAsk() = runTest {
        val id = postedBill()
        val tx = db.transactionDao().getForBill(id).first { it.categoryId == cat("Dairy & Eggs") }
        val item = db.billDao().getAllItems().first { it.description == "Milk" }
        val shareUid = shareFor(tx.uid, tx.amount)
        val share = db.familyAllocationDao().getTransactionMember(shareUid)!!
        bills.setKeepUntil(id, nov18.plusYears(2))
        asMember()
        writer.apply(writer.change("transaction_member", share.uid, false, "DELETE", share, deleted = true) { })
        writer.apply(writer.change("bill_item", item.uid, false, "DELETE", item, deleted = true) { })
        writer.apply(writer.change("transaction", tx.uid, false, "DELETE", tx, deleted = true) { })
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, review.approve("transaction_member:$shareUid", emptyMap()))
        assertEquals(ApproveOutcome.APPROVED, review.approve("bill_item:${item.uid}", emptyMap()))
        assertEquals(ApproveOutcome.APPROVED, review.approve("transaction:${tx.uid}", emptyMap()))

        assertNotNull(db.billDao().getById(id))
    }

    @Test
    fun cancellingAKeptBillsDeleteLeavesItWholeAndConfirmingDeletesItAll() = runTest {
        val id = postedBill()
        val expenses = db.transactionDao().getForBill(id)
        val shareUid = shareFor(expenses.first().uid, expenses.first().amount)
        asMember()
        bills.delete(id)
        asAdmin()
        bills.setKeepUntil(id, nov18.plusYears(2))

        // Asked once; not confirming (Cancel) writes nothing.
        assertEquals(
            ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION,
            review.approve("transaction:${expenses.first().uid}", emptyMap()),
        )
        assertEquals(expenses, db.transactionDao().getForBill(id))
        assertNotNull(db.familyAllocationDao().getTransactionMember(shareUid))

        assertEquals(
            ApproveOutcome.APPROVED,
            review.approve("transaction:${expenses.first().uid}", emptyMap(), confirmDeleteKeptBill = true),
        )

        assertNull(db.billDao().getById(id))
        assertTrue(db.transactionDao().getAll().isEmpty())
        assertTrue(db.billDao().getAllItems().isEmpty())
        assertNull(db.familyAllocationDao().getTransactionMember(shareUid))
        assertEquals(0, pendingTotal())
    }

    @Test
    fun rejectingOnePartOfAKeptBillsDeleteRejectsAllOfIt() = runTest {
        val id = postedBill()
        val item = db.billDao().getAllItems().first()
        val billUid = db.billDao().getById(id)!!.uid
        asMember()
        bills.delete(id)
        asAdmin()
        bills.setKeepUntil(id, nov18.plusYears(2))

        review.reject("bill_item:${item.uid}", null)

        assertEquals(0, pendingCount("bill", billUid))
        assertEquals(0, pendingTotal())
        assertEquals(2, db.transactionDao().getForBill(id).size)
    }

    @Test
    fun approvingAnExpenseDeleteRecordsItsForRowsAndSettlesTheirRequests() = runTest {
        val id = postedBill()
        val tx = db.transactionDao().getForBill(id).first()
        val shareUid = shareFor(tx.uid, tx.amount)
        val share = db.familyAllocationDao().getTransactionMember(shareUid)!!
        asMember()
        writer.apply(writer.change("transaction_member", share.uid, false, "DELETE", share, deleted = true) { })
        writer.apply(writer.change("transaction", tx.uid, false, "DELETE", tx, deleted = true) { })
        asAdmin()

        assertEquals(ApproveOutcome.APPROVED, review.approve("transaction:${tx.uid}", emptyMap()))

        assertNull(db.familyAllocationDao().getTransactionMember(shareUid))
        assertEquals(0, pendingCount("transaction_member", shareUid))
        val history = db.entityVersionDao().getAll().filter { it.entityUid == shareUid && it.status == "APPROVED" }
        assertTrue(history.any { it.deleted && it.kind == "DELETE" })
    }

    @Test
    fun aKeptBillDeleteThatLeavesAnEditedExpenseIsRefused() = runTest {
        val id = postedBill()
        val billUid = db.billDao().getById(id)!!.uid
        val expenses = db.transactionDao().getForBill(id)
        asMember()
        bills.delete(id)
        asMember("member-2")
        val edited = expenses.first()
        writer.apply(writer.change("transaction", edited.uid, false, "EDIT", edited.copy(note = "Other note")) { })
        asAdmin()
        bills.setKeepUntil(id, nov18.plusYears(2))
        val pendingBefore = pendingTotal()

        for (confirmed in listOf(false, true)) {
            assertEquals(
                "Review the other changes to this bill first",
                refusal { review.approve("bill:$billUid", emptyMap(), confirmDeleteKeptBill = confirmed) },
            )
        }

        assertNotNull(db.billDao().getById(id))
        assertEquals(expenses, db.transactionDao().getForBill(id))
        assertEquals(2, db.billDao().getItems(id).size)
        assertEquals(pendingBefore, pendingTotal())
    }

    @Test
    fun approvingAnExpenseDeleteWorksWhateverSpaceTheAdminIsIn() = runTest {
        val id = postedBill()
        val tx = db.transactionDao().getForBill(id).first()
        val shareUid = shareFor(tx.uid, tx.amount)
        asMember()
        writer.apply(writer.change("transaction", tx.uid, false, "DELETE", tx, deleted = true) { })
        asAdmin()
        val privateSpace = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        val privateWriter = VersionedWriter(db, clock, provider, privateSpace, SnapshotJsonCodec(db))
        val privateReview = RoomAdminReviewRepository(db, clock, privateWriter, bills)

        assertEquals(ApproveOutcome.APPROVED, privateReview.approve("transaction:${tx.uid}", emptyMap()))

        assertNull(db.familyAllocationDao().getTransactionMember(shareUid))
        val history = db.entityVersionDao().getAll().filter { it.entityUid == shareUid && it.status == "APPROVED" }
        assertTrue(history.any { it.deleted && it.kind == "DELETE" && !it.isPrivate })
    }

    @Test
    fun aBillDeleteWaitingForApprovalKeepsThePhotoUntilItIsApproved() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photo = File(File(context.filesDir, "bills").apply { mkdirs() }, "photo.jpg").apply { writeText("x") }
        asAdmin()
        val id = bills.createDraft("photo.jpg", cashId())
        val billUid = db.billDao().getById(id)!!.uid

        asMember()
        bills.delete(id)
        assertTrue(photo.isFile)
        asAdmin()
        review.reject("bill:$billUid", null)
        assertTrue(photo.isFile)
        assertNotNull(db.billDao().getById(id))

        asMember()
        bills.delete(id)
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, review.approve("bill:$billUid", emptyMap()))
        assertNull(db.billDao().getById(id))
        assertFalse(photo.exists())
    }

    // ---- item lines ----

    private fun line(item: String, categoryId: Long, amount: Long, quantityMilli: Long? = null, unit: String? = null) =
        ExpenseLine(item = item, categoryId = categoryId, amount = amount, quantityMilli = quantityMilli, unit = unit)

    private suspend fun expense(vararg lines: ExpenseLine) = Transaction(
        type = TransactionType.EXPENSE, amount = lines.sumOf { it.amount }, accountId = cashId(), categoryId = null,
        occurredAt = nov18, lines = lines.toList(),
    )

    /** An approved one-line expense: 1 kg of Tomato. */
    private suspend fun savedExpense(group: Long): Transaction {
        asAdmin()
        val id = transactions.save(expense(line("Tomato", group, 4_000, 1_000, "KG")))
        return transactions.get(id)!!
    }

    private suspend fun edit(member: String, saved: Transaction, change: (ExpenseLine) -> ExpenseLine) {
        asMember(member)
        transactions.save(saved.copy(lines = saved.lines.map(change)))
    }

    @Test
    fun twoQuantityOnlyEditsStayTwoOptionsAndTheChosenOneIsApplied() = runTest {
        val saved = savedExpense(cat("Vegetables"))
        edit("member-1", saved) { it.copy(quantityMilli = 2_000) }
        edit("member-2", saved) { it.copy(quantityMilli = 3_000) }
        asAdmin()
        val requests = review.observePending().first()
        val options = requests.flatMap { it.changes }.filter { it.fieldKey == "lines" }.map { it.newValue }
        assertEquals(2, options.distinct().size)
        assertTrue(options.all { "kg" in it })

        val uid = requests.first().entityUid
        val second = requests.first { it.memberLabel == "member-2" }.changes.single { it.fieldKey == "lines" }.newValue
        review.approve("transaction:$uid", mapOf("lines" to second))

        assertEquals(3_000L, db.expenseLineDao().getForTransaction(saved.id).single().quantityMilli)
    }

    @Test
    fun linesThatDifferOnlyInTheirIdsAreOneOption() = runTest {
        val saved = savedExpense(cat("Vegetables"))
        edit("member-1", saved) { it.copy(quantityMilli = 2_000) }
        edit("member-2", saved) { it.copy(id = 0, uid = "other-line", quantityMilli = 2_000) }
        asAdmin()
        val requests = review.observePending().first()
        assertEquals(1, requests.flatMap { it.changes }.filter { it.fieldKey == "lines" }.map { it.newValue }.distinct().size)

        review.approve("transaction:${requests.first().entityUid}", emptyMap())

        assertTrue(db.entityVersionDao().getAll().none { it.status == "REJECTED" || it.status == "PENDING" })
    }

    // ---- names in review ----

    private suspend fun account(uid: String, name: String, type: AccountType, isPrivate: Boolean = false): AccountEntity {
        val entity = AccountEntity(
            name = name, type = type, openingBalance = 0, includeInTotal = true, archived = false, sortOrder = 80,
            createdAt = 1, updatedAt = 1, uid = uid, isPrivate = isPrivate,
        )
        return entity.copy(id = db.accountDao().insert(entity))
    }

    private suspend fun rule(uid: String, payee: String, isPrivate: Boolean) {
        val ruleId = db.recurringDao().insert(
            RecurringRuleEntity(uid = uid, isPrivate = isPrivate, createdAt = 1, updatedAt = 1),
        )
        db.recurringDao().insertVersion(
            RecurringRuleVersionEntity(
                uid = "$uid-v0", ruleId = ruleId, effectiveFromCycle = 0, anchorCycle = 0,
                type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 5_000,
                accountId = cashId(), toAccountId = null, categoryId = cat("Vegetables"),
                isRefund = false, note = "", payee = payee, frequency = Frequency.MONTHLY, interval = 1,
                startAt = FloatingTime.toStored(nov18), billOffsetDays = null, createdAt = 1,
            ),
        )
    }

    private suspend fun pendingRow(type: String, uid: String, snapshot: String) {
        db.entityVersionDao().insert(
            EntityVersionEntity(
                entityType = type, entityUid = uid, version = 0, status = "PENDING", baseVersion = 0, kind = "ADD",
                deleted = false, snapshot = snapshot, snapshotFormat = 1, authorId = "member-1", authorName = "member-1",
                createdAt = clock.millis(), eventUid = "evt-$uid",
            ),
        )
    }

    @Test
    fun namesInReviewComeFromTheSharedSpace() = runTest {
        account("acc-two", "Fake Account Two", AccountType.SAVINGS, isPrivate = true)
        rule("rule-one", "Fake Rent One", isPrivate = false)
        rule("rule-two", "Fake Rent Two", isPrivate = true)
        fun cycle(uid: String, ruleUid: String) = """{"uid":"$uid","ruleUid":"$ruleUid","cycle":1,"state":"SKIPPED"}"""
        pendingRow("recurring_cycle", "cyc-one", cycle("cyc-one", "rule-one"))
        pendingRow("recurring_cycle", "cyc-two", cycle("cyc-two", "rule-two"))
        pendingRow("account", "card-one", """{"uid":"card-one","name":"Fake Card","defaultPaymentAccountUid":"acc-two"}""")

        val requests = review.observePending().first().associateBy { it.entityUid }

        assertEquals("Fake Rent One", requests.getValue("cyc-one").entryLabel)
        assertEquals("Linked entry rule-two", requests.getValue("cyc-two").entryLabel)
        assertEquals(
            "Linked entry rule-two",
            requests.getValue("cyc-two").changes.single { it.fieldKey == "ruleUid" }.newValue,
        )
        assertEquals(
            "Linked entry acc-two",
            requests.getValue("card-one").changes.single { it.fieldKey == "defaultPaymentAccountUid" }.newValue,
        )
    }

    @Test
    fun approveFindsTheChosenNameWhenTheOtherSpaceHasTheSameName() = runTest {
        asAdmin()
        account("acc-one", "Fake Account One", AccountType.SAVINGS)
        account("acc-two", "Fake Account Two", AccountType.SAVINGS)
        account("acc-other", "Fake Account Two", AccountType.SAVINGS, isPrivate = true)
        val card = account("card-one", "Fake Card", AccountType.CREDIT_CARD)
        writer.apply(writer.change("account", card.uid, false, "ADD", card) {})
        asMember("member-1")
        writer.apply(writer.change("account", card.uid, false, "EDIT", card.copy(defaultPaymentAccountUid = "acc-one")) {})
        asMember("member-2")
        writer.apply(writer.change("account", card.uid, false, "EDIT", card.copy(defaultPaymentAccountUid = "acc-two")) {})
        asAdmin()
        val chosen = review.observePending().first().first { it.memberLabel == "member-2" }
            .changes.single { it.fieldKey == "defaultPaymentAccountUid" }.newValue
        assertEquals("Fake Account Two", chosen)

        review.approve("account:${card.uid}", mapOf("defaultPaymentAccountUid" to chosen))

        assertEquals("acc-two", db.accountDao().getAll().single { it.uid == card.uid }.defaultPaymentAccountUid)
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

    @Test
    fun approvingItemLinesTrimsTheTextAndRefusesARetiredGroup() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        asMember()
        transactions.save(expense(line("Tomato", veg, 4_000, 1_000, "KG")))
        val request = db.entityVersionDao().getAll().single { it.status == "PENDING" }
        // A request that carries untrimmed text, as a member's own checks don't run again here.
        db.entityVersionDao().update(
            request.copy(
                snapshot = request.snapshot
                    .replace("\"item\":\"Tomato\"", "\"item\":\"  Tomato \"")
                    .replace("\"unit\":\"KG\"", "\"unit\":\" KG \""),
            ),
        )
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, review.approve("transaction:${request.entityUid}", emptyMap()))
        val stored = db.expenseLineDao().getForTransaction(db.transactionDao().getAll().single().id).single()
        assertEquals("Tomato", stored.item)
        assertEquals("KG", stored.unit)

        asMember()
        transactions.save(expense(line("Milk", dairy, 6_000)))
        val second = db.entityVersionDao().getAll().single { it.status == "PENDING" }
        asAdmin()
        CategoryRepository(db, clock, writer).setActive(dairy, false)

        assertEquals(
            "This category is no longer used",
            refusal { review.approve("transaction:${second.entityUid}", emptyMap()) },
        )
        assertEquals(1, db.transactionDao().getAll().size)
    }

    @Test
    fun aLineThatAlreadyHadARetiredGroupMayKeepItOnApproval() = runTest {
        val dairy = cat("Dairy & Eggs")
        val saved = savedExpense(dairy)
        CategoryRepository(db, clock, writer).setActive(dairy, false)
        edit("member-1", saved) { it.copy(quantityMilli = 2_000) }
        asAdmin()
        val uid = review.observePending().first().single().entityUid

        assertEquals(ApproveOutcome.APPROVED, review.approve("transaction:$uid", emptyMap()))

        assertEquals(2_000L, db.expenseLineDao().getForTransaction(saved.id).single().quantityMilli)
    }
}
