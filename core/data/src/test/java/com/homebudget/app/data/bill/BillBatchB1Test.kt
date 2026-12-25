package com.homebudget.app.data.bill

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.BillLinks
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.domain.bill.BillSplit
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.first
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

/**
 * 0.4.0 batch B1: re-approve in place, For share rows, receipt number, keep for warranty, locks on a
 * scanned bill's expenses and the fixes in Change past entries, against an in-memory Room database.
 */
@RunWith(AndroidJUnit4::class)
class BillBatchB1Test {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var transactions: TransactionRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        transactions = repos.transactions()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)

    private suspend fun cats(): List<Category> = repos.categories().observeCategories().first()
    private suspend fun cat(name: String) = cats().first { it.name == name }.id
    private suspend fun cashId() = repos.accounts().observeAccounts().first().first().id

    private fun line(position: Int, description: String, amount: Long, categoryId: Long?) =
        BillItem(position = position, description = description, amount = amount, categoryId = categoryId)

    /** Posts a bill; [scanned] = created like Scan bill (with a photo name), else like Enter manually. */
    private suspend fun post(scanned: Boolean, vararg lines: BillItem, merchant: String = "Fresh Mart"): Long {
        val id = bills.createDraft(if (scanned) "photo.jpg" else null, cashId())
        bills.approve(bills.get(id)!!.copy(merchant = merchant, billDate = nov18), lines.toList())
        return id
    }

    private suspend fun txByCategory(billId: Long) = db.transactionDao().getForBill(billId).associateBy { it.categoryId }

    private suspend fun domainTx(billId: Long, categoryId: Long): Transaction =
        transactions.getForBill(billId).first { it.categoryId == categoryId }

    private suspend fun shareRows(uid: String) = db.familyAllocationDao().getTransactionMembers(uid)

    private suspend fun refusal(block: suspend () -> Unit): String {
        try {
            block()
        } catch (e: IntegrityException) {
            return e.message.orEmpty()
        }
        fail("expected IntegrityException")
        return ""
    }

    private suspend fun veggieAndMilk(scanned: Boolean = false): Long =
        post(scanned, line(0, "Veggie", 4_001, cat("Vegetables")), line(1, "Milk", 5_600, cat("Dairy & Eggs")))

    // ---- Re-approve in place ----

    @Test
    fun reApproveKeepsExpenseIdsAndUidsForUnchangedGroupsAndUpdatesAmounts() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val before = txByCategory(id)

        val changed = bills.items(id).map { if (it.categoryId == veg) it.copy(amount = 4_500) else it }
        assertEquals(2, bills.approve(bills.get(id)!!.copy(billDate = nov18), changed).count)

        val after = txByCategory(id)
        assertEquals(before.getValue(veg).id, after.getValue(veg).id)
        assertEquals(before.getValue(veg).uid, after.getValue(veg).uid)
        assertEquals(before.getValue(dairy).id, after.getValue(dairy).id)
        assertEquals(before.getValue(dairy).uid, after.getValue(dairy).uid)
        assertEquals(4_500L, after.getValue(veg).amount)
        assertEquals(5_600L, after.getValue(dairy).amount)
        assertEquals(2, db.transactionDao().getForBill(id).size)
    }

    @Test
    fun reApproveKeepsForPeopleAndRescalesTheirSharesToTheNewAmount() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(domainTx(id, veg), memberUids = setOf(a, b))
        val uid = txByCategory(id).getValue(veg).uid
        assertEquals(4_001L, shareRows(uid).sumOf { it.shareAmount })

        val changed = bills.items(id).map { if (it.categoryId == veg) it.copy(amount = 5_001) else it }
        bills.approve(bills.get(id)!!.copy(billDate = nov18), changed)

        val rows = shareRows(uid)
        assertEquals(setOf(a, b), rows.map { it.personUid }.toSet())
        assertEquals(5_001L, rows.sumOf { it.shareAmount })
        assertEquals(5_001L, txByCategory(id).getValue(veg).amount)
    }

    @Test
    fun reApproveKeepsATypedNote() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        transactions.save(domainTx(id, veg).copy(note = "Typed by me"))

        val changed = bills.items(id).map { if (it.categoryId == veg) it.copy(description = "Carrot", amount = 4_200) else it }
        bills.approve(bills.get(id)!!.copy(billDate = nov18), changed)

        assertEquals("Typed by me", txByCategory(id).getValue(veg).note)
        assertEquals(4_200L, txByCategory(id).getValue(veg).amount)
    }

    @Test
    fun reApproveRefreshesAnUntouchedAutomaticNote() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        assertEquals("Bill: Veggie", txByCategory(id).getValue(veg).note)

        val changed = bills.items(id).map { if (it.categoryId == veg) it.copy(description = "Carrot") else it }
        bills.approve(bills.get(id)!!.copy(billDate = nov18), changed)

        assertEquals("Bill: Carrot", txByCategory(id).getValue(veg).note)
    }

    @Test
    fun reApproveWithANewGroupAddsOneExpenseAndKeepsTheOthers() = runTest {
        val id = veggieAndMilk()
        val before = txByCategory(id)
        val dining = cat("Dining")

        val items = bills.items(id) + line(2, "Snack", 700, dining)
        assertEquals(3, bills.approve(bills.get(id)!!.copy(billDate = nov18), items).count)

        val after = txByCategory(id)
        assertEquals(3, after.size)
        assertEquals(700L, after.getValue(dining).amount)
        before.forEach { (category, old) -> assertEquals(old.id, after.getValue(category).id) }
    }

    @Test
    fun reApproveWithNoLinesLeftInAGroupDeletesItsExpenseAndShareRows() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val person = repos.expenseFamily.addPerson("Fake Person A")
        transactions.save(domainTx(id, dairy), memberUids = setOf(person))
        val dairyUid = txByCategory(id).getValue(dairy).uid
        val vegId = txByCategory(id).getValue(veg).id
        assertEquals(1, shareRows(dairyUid).size)

        val items = bills.items(id).filter { it.categoryId == veg }
        assertEquals(1, bills.approve(bills.get(id)!!.copy(billDate = nov18), items).count)

        val after = txByCategory(id)
        assertEquals(setOf<Long?>(veg), after.keys)
        assertEquals(vegId, after.getValue(veg).id)
        assertTrue(shareRows(dairyUid).isEmpty())
        val deletedShares = db.entityVersionDao().getAll()
            .filter { it.entityType == "transaction_member" && it.deleted }
        assertEquals(1, deletedShares.size)
    }

    @Test
    fun reApproveOfAScannedBillStillUpdatesItsLockedExpenses() = runTest {
        val id = veggieAndMilk(scanned = true)
        val veg = cat("Vegetables")
        val oldId = txByCategory(id).getValue(veg).id

        val changed = bills.items(id).map { if (it.categoryId == veg) it.copy(amount = 4_100) else it }
        bills.approve(bills.get(id)!!.copy(billDate = nov18), changed)

        assertEquals(oldId, txByCategory(id).getValue(veg).id)
        assertEquals(4_100L, txByCategory(id).getValue(veg).amount)
    }

    @Test
    fun savingADraftWithUnchangedLinesKeepsLineIdsAndHistoryHasNoDeleteOrAdd() = runTest {
        val id = bills.createDraft(null, cashId())
        val veg = cat("Vegetables")
        bills.saveDraft(bills.get(id)!!.copy(billDate = nov18), listOf(line(0, "Veggie", 4_000, veg), line(1, "Tomato", 3_000, veg)))
        val first = db.billDao().getItems(id)
        val versionsAfterFirst = db.entityVersionDao().getAll().count { it.entityType == "bill_item" }
        assertEquals(2, versionsAfterFirst)

        bills.saveDraft(bills.get(id)!!.copy(billDate = nov18), bills.items(id))

        val second = db.billDao().getItems(id)
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(first.map { it.uid }, second.map { it.uid })
        val itemVersions = db.entityVersionDao().getAll().filter { it.entityType == "bill_item" }
        assertTrue(itemVersions.none { it.deleted })
        assertEquals(2, itemVersions.map { it.entityUid }.toSet().size)
    }

    @Test
    fun billPaidFromAnInvestmentAccountIsRefused() = runTest {
        val investment = repos.accounts().save(Account(name = "Brokerage", type = AccountType.INVESTMENT))
        val id = bills.createDraft(null, investment)

        val message = refusal {
            bills.approve(bills.get(id)!!.copy(billDate = nov18), listOf(line(0, "Veggie", 4_000, cat("Vegetables"))))
        }

        assertEquals(BillSplit.INVESTMENT_ACCOUNT, message)
        assertTrue(transactions.getForBill(id).isEmpty())
        assertEquals(BillStatus.DRAFT, bills.get(id)!!.status)
    }

    // ---- Receipt number ----

    @Test
    fun receiptNumberIsTrimmedAndEmptyBecomesNull() = runTest {
        val id = bills.createDraft(null, cashId())
        val items = listOf(line(0, "Veggie", 4_000, cat("Vegetables")))

        bills.saveDraft(bills.get(id)!!.copy(billDate = nov18, receiptNumber = "  R-1042  "), items)
        assertEquals("R-1042", bills.get(id)!!.receiptNumber)

        bills.saveDraft(bills.get(id)!!.copy(receiptNumber = "   "), items)
        assertNull(bills.get(id)!!.receiptNumber)
    }

    @Test
    fun receiptNumberOf30CharactersIsKeptAnd31AreRefused() = runTest {
        val id = bills.createDraft(null, cashId())
        val items = listOf(line(0, "Veggie", 4_000, cat("Vegetables")))
        val ok = "N".repeat(30)

        bills.saveDraft(bills.get(id)!!.copy(billDate = nov18, receiptNumber = ok), items)
        assertEquals(ok, bills.get(id)!!.receiptNumber)

        val tooLong = bills.get(id)!!.copy(receiptNumber = "N".repeat(31))
        refusal { bills.saveDraft(tooLong, items) }
        refusal { bills.approve(tooLong, items) }
        assertEquals(ok, bills.get(id)!!.receiptNumber)
        assertEquals(BillStatus.DRAFT, bills.get(id)!!.status)
    }

    @Test
    fun twoBillsMayShareAReceiptNumber() = runTest {
        val items = listOf(line(0, "Veggie", 4_000, cat("Vegetables")))
        val one = bills.createDraft(null, cashId())
        val two = bills.createDraft(null, cashId())

        bills.saveDraft(bills.get(one)!!.copy(billDate = nov18, receiptNumber = "R-1"), items)
        bills.saveDraft(bills.get(two)!!.copy(billDate = nov18, receiptNumber = "R-1"), items)

        assertEquals("R-1", bills.get(one)!!.receiptNumber)
        assertEquals("R-1", bills.get(two)!!.receiptNumber)
    }

    @Test
    fun changingTheReceiptNumberKeepsBillIdsAndExpenseLinks() = runTest {
        val id = veggieAndMilk()
        val before = db.transactionDao().getForBill(id).map { it.id to it.uid }.sortedBy { it.first }

        bills.approve(bills.get(id)!!.copy(receiptNumber = "R-2"), bills.items(id))

        assertEquals("R-2", bills.get(id)!!.receiptNumber)
        assertEquals(id, bills.get(id)!!.id)
        val after = db.transactionDao().getForBill(id)
        assertEquals(before, after.map { it.id to it.uid }.sortedBy { it.first })
        assertTrue(after.all { it.billId == id })
    }

    // ---- Keep until, scanned, receipt survive Save and Approve ----

    @Test
    fun keepUntilBeforeTheBillDateIsRefusedAndSameDayIsAllowed() = runTest {
        val id = bills.createDraft(null, cashId())
        val items = listOf(line(0, "Veggie", 4_000, cat("Vegetables")))
        val draft = bills.get(id)!!.copy(billDate = nov18)

        refusal { bills.saveDraft(draft.copy(keepUntil = nov18.minusDays(1)), items) }
        refusal { bills.approve(draft.copy(keepUntil = nov18.minusDays(1)), items) }
        assertNull(bills.get(id)!!.keepUntil)

        bills.saveDraft(draft.copy(keepUntil = nov18.withHour(0).withMinute(0)), items)
        assertEquals(nov18.toLocalDate(), bills.get(id)!!.keepUntil!!.toLocalDate())
    }

    @Test
    fun scannedReceiptAndKeepUntilSurviveSaveDraftAndApprove() = runTest {
        val id = bills.createDraft("photo.jpg", cashId())
        val items = listOf(line(0, "Veggie", 4_000, cat("Vegetables")))
        val keep = nov18.plusYears(5)

        // The caller tries to clear `scanned`; it is set once at creation and never changes.
        bills.saveDraft(bills.get(id)!!.copy(billDate = nov18, receiptNumber = "R-7", keepUntil = keep, scanned = false), items)
        bills.get(id)!!.let {
            assertTrue(it.scanned)
            assertEquals("R-7", it.receiptNumber)
            assertEquals(keep, it.keepUntil)
        }

        bills.approve(bills.get(id)!!, bills.items(id))
        bills.get(id)!!.let {
            assertEquals(BillStatus.POSTED, it.status)
            assertTrue(it.scanned)
            assertEquals("R-7", it.receiptNumber)
            assertEquals(keep, it.keepUntil)
        }
    }

    @Test
    fun aBillFromEnterManuallyCannotBecomeScanned() = runTest {
        val id = bills.createDraft(null, cashId())

        bills.saveDraft(bills.get(id)!!.copy(billDate = nov18, scanned = true), emptyList())

        assertFalse(bills.get(id)!!.scanned)
    }

    // ---- Shares of a deleted entry ----

    private suspend fun plainExpense(): Transaction {
        transactions.save(
            Transaction(type = TransactionType.EXPENSE, amount = 1_001, accountId = cashId(), categoryId = cat("Dining"), occurredAt = nov18),
        )
        return transactions.observeAll().first().single()
    }

    @Test
    fun deletingAnEntryRemovesItsShareRows() = runTest {
        val tx = plainExpense()
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(tx, memberUids = setOf(a, b))
        val uid = db.transactionDao().getAll().single().uid
        assertEquals(2, shareRows(uid).size)

        transactions.delete(tx.id)

        assertTrue(db.transactionDao().getAll().isEmpty())
        assertTrue(shareRows(uid).isEmpty())
    }

    @Test
    fun undoBringsBackTheSameShareRows() = runTest {
        val tx = plainExpense()
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(tx, memberUids = setOf(a, b))
        val uid = db.transactionDao().getAll().single().uid
        val before = shareRows(uid).sortedBy { it.uid }

        val removed = transactions.delete(tx.id)!!
        transactions.restore(removed)

        val after = shareRows(uid).sortedBy { it.uid }
        assertEquals(2, after.size)
        assertEquals(before, after) // same uids, person and amounts
        assertEquals(1_001L, after.sumOf { it.shareAmount })
    }

    // ---- Locks on a scanned bill's expenses ----

    private suspend fun scannedExpense(): Transaction = domainTx(veggieAndMilk(scanned = true), cat("Vegetables"))

    @Test
    fun scannedBillExpenseAmountChangeIsRefused() = runTest {
        val tx = scannedExpense()
        assertEquals(BillLinks.CHANGE_IN_EDIT_BILL, refusal { transactions.save(tx.copy(amount = 4_100)) })
        assertEquals(4_001L, db.transactionDao().getById(tx.id)!!.amount)
    }

    @Test
    fun scannedBillExpenseGroupChangeIsRefused() = runTest {
        val tx = scannedExpense()
        assertEquals(BillLinks.CHANGE_IN_EDIT_BILL, refusal { transactions.save(tx.copy(categoryId = cat("Dining"))) })
    }

    @Test
    fun scannedBillExpenseAccountChangeIsRefused() = runTest {
        val tx = scannedExpense()
        val other = repos.accounts().save(Account(name = "Bank", type = AccountType.SAVINGS))
        assertEquals(BillLinks.CHANGE_IN_EDIT_BILL, refusal { transactions.save(tx.copy(accountId = other)) })
    }

    @Test
    fun scannedBillExpenseDateChangeIsRefused() = runTest {
        val tx = scannedExpense()
        assertEquals(BillLinks.CHANGE_IN_EDIT_BILL, refusal { transactions.save(tx.copy(occurredAt = tx.occurredAt.plusDays(1))) })
    }

    @Test
    fun scannedBillExpensePayeeChangeIsRefused() = runTest {
        val tx = scannedExpense()
        assertEquals(BillLinks.CHANGE_IN_EDIT_BILL, refusal { transactions.save(tx.copy(payee = "Other Shop")) })
    }

    @Test
    fun scannedBillExpenseNoteAndForPeopleStayEditableAndKeepTheBillLink() = runTest {
        val tx = scannedExpense()
        val person = repos.expenseFamily.addPerson("Fake Person A")

        transactions.save(tx.copy(note = "Typed by me"), memberUids = setOf(person))

        val saved = db.transactionDao().getById(tx.id)!!
        assertEquals("Typed by me", saved.note)
        assertEquals(tx.billId, saved.billId)
        assertEquals(1, shareRows(saved.uid).size)
    }

    @Test
    fun scannedBillExpenseDeleteIsRefused() = runTest {
        val tx = scannedExpense()
        assertEquals(BillRepository.PART_OF_A_BILL, refusal { transactions.delete(tx.id) })
        assertEquals(2, db.transactionDao().getForBill(tx.billId!!).size)
    }

    @Test
    fun aBillFromEnterManuallyIsNotLocked() = runTest {
        val id = veggieAndMilk(scanned = false)
        val veg = cat("Vegetables")
        val tx = domainTx(id, veg)

        transactions.save(tx.copy(amount = 4_100, payee = "Other Shop"))
        assertEquals(4_100L, db.transactionDao().getById(tx.id)!!.amount)

        transactions.delete(tx.id)
        assertNull(db.transactionDao().getById(tx.id))
    }

    // ---- Kept for warranty ----

    private suspend fun keep(id: Long, until: LocalDateTime?) =
        bills.approve(bills.get(id)!!.copy(keepUntil = until), bills.items(id))

    @Test
    fun stopKeepingAPostedBillOnItsOwnThenDeletingWorks() = runTest {
        val id = veggieAndMilk(scanned = true)
        keep(id, nov18.plusYears(5))
        val txBefore = db.transactionDao().getForBill(id)
        assertEquals(
            "The keep-until date can't be before the bill date.",
            refusal { bills.setKeepUntil(id, nov18.minusDays(1)) },
        )
        bills.setKeepUntil(id, null)
        assertNull(bills.get(id)!!.keepUntil)
        assertEquals(txBefore, db.transactionDao().getForBill(id)) // expenses untouched
        assertTrue(bills.delete(id) > 0)
    }

    @Test
    fun aKeptBillCannotBeDeletedAndItsExpenseCannotBeDeletedDirectly() = runTest {
        val id = veggieAndMilk(scanned = false) // a manual bill is protected too
        keep(id, nov18.plusYears(5))
        val txId = db.transactionDao().getForBill(id).first().id

        assertEquals(BillRepository.KEPT_FOR_WARRANTY, refusal { bills.delete(id) })
        assertEquals(BillRepository.KEPT_FOR_WARRANTY, refusal { transactions.delete(txId) })

        assertEquals(2, db.transactionDao().getForBill(id).size)
        assertEquals(id, bills.get(id)!!.id)
    }

    @Test
    fun scannedKeptBillExpenseDeleteSaysKeptForWarranty() = runTest {
        val id = veggieAndMilk(scanned = true)
        keep(id, nov18.plusYears(5))
        val txId = db.transactionDao().getForBill(id).first().id

        assertEquals(BillRepository.KEPT_FOR_WARRANTY, refusal { transactions.delete(txId) })
    }

    @Test
    fun afterStopKeepingTheBillCanBeDeleted() = runTest {
        val id = veggieAndMilk(scanned = false)
        keep(id, nov18.plusYears(5))
        refusal { bills.delete(id) }

        keep(id, null)

        assertNull(bills.get(id)!!.keepUntil)
        assertEquals(2, bills.delete(id))
        assertNull(bills.get(id))
        assertTrue(db.transactionDao().getForBill(id).isEmpty())
    }

    @Test
    fun editingALinesOfAKeptBillStillWorks() = runTest {
        val id = veggieAndMilk(scanned = false)
        keep(id, nov18.plusYears(5))
        val veg = cat("Vegetables")

        val changed = bills.items(id).map { if (it.categoryId == veg) it.copy(amount = 4_300) else it }
        bills.approve(bills.get(id)!!, changed)

        assertEquals(4_300L, txByCategory(id).getValue(veg).amount)
        assertEquals(nov18.plusYears(5), bills.get(id)!!.keepUntil)
    }

    // ---- Change past entries ----

    @Test
    fun changePastEntriesRefusesAnInactiveGroupAndChangesNothing() = runTest {
        val id = veggieAndMilk()
        val dining = cat("Dining")
        repos.categories().setActive(dining, false)
        val itemsBefore = db.billDao().getAllItems()
        val txBefore = db.transactionDao().getAll()

        val message = refusal { bills.changePastCategories("Veggie", dining) }

        assertEquals("This group is no longer used. Choose another", message)
        assertEquals(itemsBefore, db.billDao().getAllItems())
        assertEquals(txBefore, db.transactionDao().getAll())
        assertEquals(2, db.transactionDao().getForBill(id).size)
    }

    @Test
    fun anEntryInAClosedMonthSkipsTheWholeBillEvenWhenTheBillMonthIsOpen() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        // Move the Milk entry into October (the bill stays in November), then close October.
        val milk = domainTx(id, dairy)
        transactions.save(milk.copy(occurredAt = LocalDateTime.of(2026, 10, 30, 9, 0)))
        repos.monthLocks.close(YearMonth.of(2026, 10))
        val itemsBefore = db.billDao().getAllItems()
        val txBefore = db.transactionDao().getAll()

        val result = bills.changePastCategories("Veggie", cat("Dining"))

        assertEquals(1, result.foundEntries)
        assertEquals(0, result.changedEntries)
        assertEquals(1, result.skippedClosedMonths)
        assertEquals(itemsBefore, db.billDao().getAllItems())
        assertEquals(txBefore, db.transactionDao().getAll())
        assertEquals(setOf<Long?>(veg, dairy), txByCategory(id).keys)
    }

    @Test
    fun changePastEntriesKeepsATypedNoteOnTheRegroupedEntry() = runTest {
        val id = veggieAndMilk()
        val dairy = cat("Dairy & Eggs")
        transactions.save(domainTx(id, dairy).copy(note = "Typed by me"))

        bills.changePastCategories("Veggie", dairy) // Veggie joins the Dairy entry: 4_001 + 5_600

        val merged = txByCategory(id).getValue(dairy)
        assertEquals(9_601L, merged.amount)
        assertEquals("Typed by me", merged.note)
    }

    @Test
    fun emptiedEntryShareRowsAreDeletedAndUndoRestoresEntryAndShares() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(domainTx(id, veg), memberUids = setOf(a, b))
        val vegBefore = txByCategory(id).getValue(veg)
        val sharesBefore = shareRows(vegBefore.uid).sortedBy { it.uid }
        assertEquals(2, sharesBefore.size)

        val change = bills.changePastCategories("Veggie", dairy)

        assertNull(txByCategory(id)[veg])
        assertTrue(shareRows(vegBefore.uid).isEmpty())
        assertEquals(9_601L, txByCategory(id).getValue(dairy).amount)

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(vegBefore, txByCategory(id).getValue(veg))
        assertEquals(sharesBefore, shareRows(vegBefore.uid).sortedBy { it.uid })
        assertEquals(5_600L, txByCategory(id).getValue(dairy).amount)
    }

    @Test
    fun changePastEntriesNewGroupEntryKeepsForPeople() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = post(false, line(0, "Rice", 10_000, veg), line(1, "Soap", 5_000, veg))
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(domainTx(id, veg), memberUids = setOf(a, b))
        val oldTx = txByCategory(id).getValue(veg)
        assertEquals(15_000L, oldTx.amount)

        val change = bills.changePastCategories("Soap", dairy)

        val newTx = txByCategory(id).getValue(dairy)
        assertEquals(5_000L, newTx.amount)
        assertEquals(setOf(a, b), shareRows(newTx.uid).map { it.personUid }.toSet())
        assertEquals(5_000L, shareRows(newTx.uid).sumOf { it.shareAmount })
        assertEquals(10_000L, txByCategory(id).getValue(veg).amount)
        assertEquals(10_000L, shareRows(oldTx.uid).sumOf { it.shareAmount })

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertNull(txByCategory(id)[dairy])
        assertTrue(shareRows(newTx.uid).isEmpty())
        assertEquals(15_000L, txByCategory(id).getValue(veg).amount)
        assertEquals(15_000L, shareRows(oldTx.uid).sumOf { it.shareAmount })
        assertEquals(2, db.familyAllocationDao().getAllTransactionMembersForBackup().size)
    }

    @Test
    fun changePastEntriesNewGroupEntryKeepsForPeopleWhenAllLinesLeaveTheOldGroup() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(domainTx(id, veg), memberUids = setOf(a, b))
        val oldTx = txByCategory(id).getValue(veg)
        val sharesBefore = shareRows(oldTx.uid).sortedBy { it.uid }

        val change = bills.changePastCategories("Veggie", dining)

        assertNull(txByCategory(id)[veg])
        assertTrue(shareRows(oldTx.uid).isEmpty())
        val newTx = txByCategory(id).getValue(dining)
        assertEquals(4_001L, newTx.amount)
        assertEquals(setOf(a, b), shareRows(newTx.uid).map { it.personUid }.toSet())
        assertEquals(4_001L, shareRows(newTx.uid).sumOf { it.shareAmount })

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertNull(txByCategory(id)[dining])
        assertTrue(shareRows(newTx.uid).isEmpty())
        assertEquals(oldTx, txByCategory(id).getValue(veg))
        assertEquals(sharesBefore, shareRows(oldTx.uid).sortedBy { it.uid })
    }

    @Test
    fun aNewGroupsExpenseIsSplitInMemberOrder() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dining = cat("Dining")
        val asha = repos.expenseFamily.addPerson("Asha")
        val kabir = repos.expenseFamily.addPerson("Kabir")
        transactions.save(domainTx(id, veg), memberUids = setOf(asha, kabir))
        repos.expenseFamily.reorderPeople(listOf(kabir, asha))

        bills.changePastCategories("Veggie", dining) // 4_001 moves to a new group

        val shares = shareRows(txByCategory(id).getValue(dining).uid).associate { it.personUid to it.shareAmount }
        assertEquals(mapOf(kabir to 2_001L, asha to 2_000L), shares)
    }

    @Test
    fun undoAfterAReorderStillAddsUpForTheSamePeople() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val id = post(false, line(0, "Rice", 10_001, veg), line(1, "Soap", 5_000, veg))
        val asha = repos.expenseFamily.addPerson("Asha")
        val kabir = repos.expenseFamily.addPerson("Kabir")
        transactions.save(domainTx(id, veg), memberUids = setOf(asha, kabir))
        val uid = txByCategory(id).getValue(veg).uid
        suspend fun shares() = shareRows(uid).associate { it.personUid to it.shareAmount }
        assertEquals(mapOf(asha to 7_501L, kabir to 7_500L), shares())

        val change = bills.changePastCategories("Soap", dairy)
        val newUid = txByCategory(id).getValue(dairy).uid
        assertEquals(mapOf(asha to 5_001L, kabir to 5_000L), shares())
        repos.expenseFamily.reorderPeople(listOf(kabir, asha))
        bills.undoPastCategoryChange(change.writeResult.bulkId)

        // The amount went back, so it is worked out again in today's order: only the extra paisa moved.
        assertEquals(15_001L, txByCategory(id).getValue(veg).amount)
        assertEquals(mapOf(kabir to 7_501L, asha to 7_500L), shares())
        assertNull(txByCategory(id)[dairy])
        assertTrue(shareRows(newUid).isEmpty())
    }

    @Test
    fun changePastEntriesNewGroupUnionFromSeveralExpenses() = runTest {
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        val dining = cat("Dining")
        val id = post(false, line(0, "Rice", 6_000, veg), line(1, "Rice", 4_000, dairy))
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(domainTx(id, veg), memberUids = setOf(a))
        transactions.save(domainTx(id, dairy), memberUids = setOf(b))
        val vegTx = txByCategory(id).getValue(veg)
        val dairyTx = txByCategory(id).getValue(dairy)
        val vegShares = shareRows(vegTx.uid).sortedBy { it.uid }
        val dairyShares = shareRows(dairyTx.uid).sortedBy { it.uid }

        val change = bills.changePastCategories("Rice", dining)

        assertNull(txByCategory(id)[veg])
        assertNull(txByCategory(id)[dairy])
        val merged = txByCategory(id).getValue(dining)
        assertEquals(10_000L, merged.amount)
        assertEquals(setOf(a, b), shareRows(merged.uid).map { it.personUid }.toSet())
        assertEquals(10_000L, shareRows(merged.uid).sumOf { it.shareAmount })

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertNull(txByCategory(id)[dining])
        assertTrue(shareRows(merged.uid).isEmpty())
        assertEquals(vegTx, txByCategory(id).getValue(veg))
        assertEquals(dairyTx, txByCategory(id).getValue(dairy))
        assertEquals(vegShares, shareRows(vegTx.uid).sortedBy { it.uid })
        assertEquals(dairyShares, shareRows(dairyTx.uid).sortedBy { it.uid })
    }

    // ---- Review fixes (batch B) ----

    @Test
    fun reApproveClearsALegacyRefundFlagOnAMatchedExpense() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val legacy = db.transactionDao().getForBill(id).first { it.categoryId == veg }
        db.transactionDao().update(legacy.copy(isRefund = true))

        assertEquals(2, bills.approve(bills.get(id)!!.copy(billDate = nov18), bills.items(id)).count)

        val after = db.transactionDao().getForBill(id)
        assertEquals(legacy.id, after.first { it.categoryId == veg }.id)
        assertTrue(after.none { it.isRefund })
        assertTrue(after.all { it.type == TransactionType.EXPENSE })
        assertEquals(bills.items(id).filter { it.included }.sumOf { it.amount }, after.sumOf { it.amount })
    }

    @Test
    fun changePastEntriesNeverChangesABillPaidFromAnInvestmentAccount() = runTest {
        val id = veggieAndMilk()
        val investment = repos.accounts().save(Account(name = "Brokerage", type = AccountType.INVESTMENT))
        db.billDao().update(db.billDao().getById(id)!!.copy(accountId = investment))
        db.transactionDao().getForBill(id).forEach { db.transactionDao().update(it.copy(accountId = investment)) }
        val itemsBefore = db.billDao().getAllItems()
        val txBefore = db.transactionDao().getAll()
        val versionsBefore = db.entityVersionDao().getAll().size

        val result = bills.changePastCategories("Veggie", cat("Dining"))

        assertEquals(1, result.foundEntries)
        assertEquals(1, result.skippedInvestmentEntries)
        assertEquals(0, result.changedEntries)
        assertEquals(0, result.skippedClosedMonths)
        assertEquals(itemsBefore, db.billDao().getAllItems())
        assertEquals(txBefore, db.transactionDao().getAll())
        assertEquals(versionsBefore, db.entityVersionDao().getAll().size)
    }

    @Test
    fun changePastEntriesKeepsOneExpenseWhenTwoShareAGroupAndUndoRestoresBoth() = runTest {
        val id = veggieAndMilk()
        val veg = cat("Vegetables")
        val dairy = cat("Dairy & Eggs")
        // An older bill: the Milk expense was regrouped by hand into Vegetables.
        val milk = db.transactionDao().getForBill(id).first { it.categoryId == dairy }
        db.transactionDao().update(milk.copy(categoryId = veg))
        val both = db.transactionDao().getForBill(id)
        assertEquals(2, both.size)
        val keeper = both.first()
        val removedOne = both.last()
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.save(transactions.getForBill(id).first { it.id == removedOne.id }, memberUids = setOf(a, b))
        val sharesBefore = shareRows(removedOne.uid).sortedBy { it.uid }
        assertEquals(2, sharesBefore.size)
        val txBefore = db.transactionDao().getForBill(id)

        val change = bills.changePastCategories("Milk", veg) // Veggie 4_001 + Milk 5_600 now both in Vegetables

        val after = db.transactionDao().getForBill(id)
        assertEquals(listOf(keeper.id), after.map { it.id })
        assertEquals(9_601L, after.single().amount)
        assertTrue(shareRows(removedOne.uid).isEmpty())
        val deletedShares = db.entityVersionDao().getAll().filter { it.entityType == "transaction_member" && it.deleted }
        assertEquals(2, deletedShares.size)

        bills.undoPastCategoryChange(change.writeResult.bulkId)

        assertEquals(txBefore.map { it.id to it.amount }.toSet(), db.transactionDao().getForBill(id).map { it.id to it.amount }.toSet())
        assertEquals(sharesBefore, shareRows(removedOne.uid).sortedBy { it.uid })
    }

    @Test
    fun deletingABillRemovesEveryExpensesShareRowsAndRecordsDeleteEvents() = runTest {
        val id = veggieAndMilk()
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        transactions.getForBill(id).forEach { transactions.save(it, memberUids = setOf(a, b)) }
        val uids = db.transactionDao().getForBill(id).map { it.uid }
        assertEquals(listOf(2, 2), uids.map { shareRows(it).size })

        assertEquals(2, bills.delete(id))

        assertTrue(uids.all { shareRows(it).isEmpty() })
        val events = db.entityVersionDao().getAll().filter { it.entityType == "transaction_member" && it.deleted }
        assertEquals(4, events.size)
    }

    @Test
    fun reApproveMovingTheBillDateIntoAClosedMonthIsRefusedAndChangesNothing() = runTest {
        val id = veggieAndMilk()
        repos.monthLocks.close(YearMonth.of(2026, 10))
        val billBefore = db.billDao().getAll()
        val itemsBefore = db.billDao().getAllItems()
        val txBefore = db.transactionDao().getAll()

        val message = refusal {
            bills.approve(bills.get(id)!!.copy(billDate = LocalDateTime.of(2026, 10, 5, 9, 0)), bills.items(id))
        }

        assertTrue(message.contains("closed"))
        assertEquals(billBefore, db.billDao().getAll())
        assertEquals(itemsBefore, db.billDao().getAllItems())
        assertEquals(txBefore, db.transactionDao().getAll())
    }

    @Test
    fun reApproveMovingTheBillDateOutOfAClosedMonthIsRefusedAndChangesNothing() = runTest {
        val id = veggieAndMilk()
        repos.monthLocks.close(YearMonth.of(2026, 11))
        val billBefore = db.billDao().getAll()
        val itemsBefore = db.billDao().getAllItems()
        val txBefore = db.transactionDao().getAll()

        val message = refusal {
            bills.approve(bills.get(id)!!.copy(billDate = LocalDateTime.of(2026, 12, 3, 9, 0)), bills.items(id))
        }

        assertTrue(message.contains("closed"))
        assertEquals(billBefore, db.billDao().getAll())
        assertEquals(itemsBefore, db.billDao().getAllItems())
        assertEquals(txBefore, db.transactionDao().getAll())
    }

    @Test
    fun reApproveOfAnExistingBillOnAnInvestmentAccountIsRefusedUntilPaidFromChanges() = runTest {
        val id = veggieAndMilk()
        val investment = repos.accounts().save(Account(name = "Brokerage", type = AccountType.INVESTMENT))
        val txBefore = db.transactionDao().getAll()

        val message = refusal { bills.approve(bills.get(id)!!.copy(billDate = nov18, accountId = investment), bills.items(id)) }

        assertEquals(BillSplit.INVESTMENT_ACCOUNT, message)
        assertEquals(txBefore, db.transactionDao().getAll())
        assertEquals(cashId(), bills.get(id)!!.accountId)

        assertEquals(2, bills.approve(bills.get(id)!!.copy(billDate = nov18, accountId = cashId()), bills.items(id)).count)
    }

    @Test
    fun undoOfDeletingABillsLastExpenseRepostsTheBillAndRestoresTheShareRowsAfterTheEntry() = runTest {
        val id = post(false, line(0, "Veggie", 4_001, cat("Vegetables")))
        val a = repos.expenseFamily.addPerson("Fake Person A")
        val b = repos.expenseFamily.addPerson("Fake Person B")
        val tx = transactions.getForBill(id).single()
        transactions.save(tx, memberUids = setOf(a, b))
        val uid = db.transactionDao().getForBill(id).single().uid
        val sharesBefore = shareRows(uid).sortedBy { it.uid }
        assertEquals(2, sharesBefore.size)

        val removed = transactions.delete(tx.id)!!
        assertEquals(BillStatus.DRAFT, bills.get(id)!!.status)
        assertTrue(shareRows(uid).isEmpty())

        transactions.restore(removed)

        assertEquals(BillStatus.POSTED, bills.get(id)!!.status)
        assertEquals(tx.id, db.transactionDao().getForBill(id).single().id)
        assertEquals(sharesBefore, shareRows(uid).sortedBy { it.uid })
        val versions = db.entityVersionDao().getAll()
        val entryRestore = versions.last { it.entityType == "transaction" && it.kind == "RESTORE" }
        val shareRestores = versions.filter { it.entityType == "transaction_member" && it.kind == "RESTORE" }
        assertEquals(2, shareRestores.size)
        assertTrue(shareRestores.all { it.id > entryRestore.id })
    }
}
