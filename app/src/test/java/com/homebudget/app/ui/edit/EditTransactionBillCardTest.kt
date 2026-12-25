package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.money.Money
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The bill card, the read-only bill fields, the Delete message and the mismatch notice of an expense from a bill. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionBillCardTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var groceries = 0L
    private var stationery = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        bills = repos.bills()
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            groceries = repos.categories().save(Category(name = "Groceries", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
            stationery = repos.categories().save(Category(name = "Stationery", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
        }
        listenerScope.launch { messages.messages.collect { shown += it } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        listenerScope.cancel()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    /** Posts a bill with two groups (two expenses); [scanned] bills get a photo name, manual ones none. */
    private fun postedBill(scanned: Boolean, receipt: String? = null): Long = runBlocking {
        val id = bills.createDraft(if (scanned) "fake.jpg" else null, accountId)
        bills.approve(
            Bill(
                id = id, merchant = "Fake Mart", billDate = LocalDateTime.of(2026, 11, 20, 10, 0), total = 1_000, accountId = accountId,
                receiptNumber = receipt,
            ),
            listOf(
                BillItem(position = 0, description = "Rice", amount = 600, categoryId = groceries),
                BillItem(position = 1, description = "Pens", amount = 400, categoryId = stationery),
            ),
        )
        id
    }

    private fun expenseIn(group: Long) = runBlocking { repos.transactions().observeAll().first().first { it.categoryId == group } }

    private fun open(id: Long): EditTransactionViewModel {
        val handle = SavedStateHandle(
            mapOf("id" to id, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false, "restoreToken" to 0L),
        )
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, messages, repos.monthLocks, repos.expenseFamily, bills, DiscardedEntryStore(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && !s.billLoading && s.allAccounts.isNotEmpty() && s.allCategories.size >= 2) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    @Test
    fun aScannedBillGivesTheCardAndLocksTheBillFields() {
        val billId = postedBill(scanned = true, receipt = "1042")
        val vm = open(expenseIn(groceries).id)
        val s = vm.state.value

        val card = s.billCard!!
        assertEquals(billId, card.billId)
        assertEquals("Fake Mart", card.merchant)
        assertEquals("1042", card.receiptNumber)
        assertEquals(1_000L, card.total)
        assertEquals(2, card.linkedExpenses)
        assertEquals(listOf("Rice", "Pens"), card.lines.map { it.description })
        assertEquals(listOf(true, false), card.lines.map { it.thisExpense })
        assertFalse(card.mismatch)
        assertTrue(s.billLocked)
        assertFalse(s.billLoading)
    }

    @Test
    fun aBillFromEnterManuallyHasNoCardAndNothingIsLocked() {
        postedBill(scanned = false)
        val vm = open(expenseIn(groceries).id)
        assertNull(vm.state.value.billCard)
        assertFalse(vm.state.value.billLocked)
        assertFalse(vm.state.value.billMissing)
    }

    @Test
    fun aBillThatNoLongerExistsHidesTheCardAndUnlocksTheFields() {
        val billId = postedBill(scanned = true)
        val id = expenseIn(groceries).id
        // Take the bill away without the foreign key clearing the expense's link.
        db.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys=OFF")
        db.openHelper.writableDatabase.execSQL("DELETE FROM bills WHERE id = $billId")
        val vm = open(id)
        assertNull(vm.state.value.billCard)
        assertTrue(vm.state.value.billMissing)
        assertFalse(vm.state.value.billLocked)
    }

    @Test
    fun forAndNoteSaveButTheBillFieldsStayAsTheyWere() {
        postedBill(scanned = true)
        val before = expenseIn(groceries)
        val vm = open(before.id)
        vm.setNote("Typed note")
        runBlocking { vm.save(); withTimeout(10_000) { vm.done.first() } }

        val after = expenseIn(groceries)
        assertEquals("Typed note", after.note)
        assertEquals(before.amount, after.amount)
        assertEquals(before.categoryId, after.categoryId)
        assertEquals(before.accountId, after.accountId)
        assertEquals(before.occurredAt, after.occurredAt)
        assertEquals(before.payee, after.payee)
    }

    @Test
    fun deleteIsRefusedWithTheBillMessageAndNothingIsDeleted() {
        postedBill(scanned = true)
        val vm = open(expenseIn(groceries).id)
        vm.delete()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && shown.none { it.text == BillRepository.PART_OF_A_BILL }) Thread.sleep(10)
        assertTrue(shown.any { it.text == BillRepository.PART_OF_A_BILL })
        assertEquals(2, runBlocking { repos.transactions().observeAll().first() }.size)
    }

    @Test
    fun anExpenseThatDiffersFromItsBillShowsTheMismatchNoticeAndNothingChanges() {
        val billId = postedBill(scanned = true)
        val before = expenseIn(groceries)
        runBlocking { db.billDao().update(db.billDao().getById(billId)!!.copy(merchant = "Another Shop")) }
        val vm = open(before.id)
        assertTrue(vm.state.value.billCard!!.mismatch)
        assertEquals(before, expenseIn(groceries))
        assertEquals(BILL_MISMATCH, "This expense doesn't match its bill. Open Edit bill and tap Update expenses to match it.")
    }

    @Test
    fun onlyIncludedLinesAreOnTheCard() {
        val billId = postedBill(scanned = true)
        runBlocking {
            val pens = db.billDao().getItemsInSpace(billId, false).first { it.description == "Pens" }
            db.billDao().updateItem(pens.copy(included = false))
        }
        val vm = open(expenseIn(groceries).id)
        assertEquals(listOf("Rice"), vm.state.value.billCard!!.lines.map { it.description })
        assertNotNull(vm.state.value.billCard)
    }

    // ---- Reload after Edit bill ----

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    /** What Edit bill's Update expenses does: Rice becomes "Brown rice" at 700 (a new automatic note), Pens stay. */
    private fun editBillRice(billId: Long) = runBlocking {
        val items = bills.items(billId).map {
            if (it.categoryId == groceries) it.copy(description = "Brown rice", amount = 700) else it
        }
        bills.approve(bills.get(billId)!!.copy(total = 1_100), items)
    }

    @Test
    fun reloadAfterEditBillRefreshesTheLockedFieldsTheCardAndTheAutomaticNoteWithoutCountingAsAChange() {
        val billId = postedBill(scanned = true)
        val vm = open(expenseIn(groceries).id)
        assertEquals("Bill: Rice", vm.state.value.note)
        assertEquals(BackDecision.LEAVE, vm.onBack())

        editBillRice(billId)
        vm.reloadAfterBillChange()

        val expected = Money.toEditableText(700)
        assertTrue(waitUntil { vm.state.value.amountText == expected && vm.state.value.billCard?.total == 1_100L })
        val s = vm.state.value
        assertEquals("Bill: Brown rice", s.note)
        assertEquals(listOf("Brown rice", "Pens"), s.billCard!!.lines.map { it.description })
        assertFalse(s.billCard!!.mismatch)
        assertFalse(s.billLoading)
        assertEquals(BackDecision.LEAVE, vm.onBack())
    }

    @Test
    fun reloadAfterEditBillKeepsTheTypedForAndTheTypedNote() {
        val billId = postedBill(scanned = true)
        val person = runBlocking { repos.expenseFamily.addPerson("Fake Person A") }
        val vm = open(expenseIn(groceries).id)
        vm.toggleFamilyMember(person)
        vm.setNote("My own note")

        editBillRice(billId)
        vm.reloadAfterBillChange()

        assertTrue(waitUntil { vm.state.value.amountText == Money.toEditableText(700) })
        assertEquals(setOf(person), vm.state.value.selectedFamilyMemberUids)
        assertEquals("My own note", vm.state.value.note)
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())
    }

    @Test
    fun saveAfterReloadKeepsTheRefreshedNote() {
        val billId = postedBill(scanned = true)
        val vm = open(expenseIn(groceries).id)

        editBillRice(billId)
        vm.reloadAfterBillChange()
        assertTrue(waitUntil { vm.state.value.amountText == Money.toEditableText(700) })
        runBlocking { vm.save(); withTimeout(10_000) { vm.done.first() } }

        val after = expenseIn(groceries)
        assertEquals("Bill: Brown rice", after.note)
        assertEquals(700L, after.amount)
    }

    @Test
    fun reloadWhenEditBillRemovedTheEntryClosesTheScreenWithTheMessage() {
        val billId = postedBill(scanned = true)
        val vm = open(expenseIn(groceries).id)

        runBlocking {
            val items = bills.items(billId).filter { it.categoryId != groceries }
            bills.approve(bills.get(billId)!!.copy(total = 400), items)
        }
        vm.reloadAfterBillChange()

        runBlocking { withTimeout(10_000) { vm.done.first() } }
        assertTrue(waitUntil { shown.any { it.text == BILL_ENTRY_REMOVED } })
        assertEquals("This expense was removed by Edit bill.", BILL_ENTRY_REMOVED)
    }

    @Test
    fun aBillExpenseThatIsMarkedAsARefundShowsTheMismatchNotice() {
        postedBill(scanned = true)
        val tx = runBlocking { db.transactionDao().getAll().first { it.categoryId == groceries } }
        runBlocking { db.transactionDao().update(tx.copy(isRefund = true)) }

        val vm = open(tx.id)

        assertTrue(vm.state.value.isRefund)
        assertTrue(vm.state.value.billCard!!.mismatch)
    }
}
