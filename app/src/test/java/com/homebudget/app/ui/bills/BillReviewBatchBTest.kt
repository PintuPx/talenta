package com.homebudget.app.ui.bills

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.bill.BillSplit
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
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
import java.time.LocalDate
import java.time.ZoneOffset

/** Batch B on the bill review: line ids, receipt number, Keep for warranty, investment Paid from, Undo, saved state. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewBatchBTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()
    private var billId = 0L
    private var accountId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            billId = bills.createDraft(null, accountId)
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

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle(mapOf("id" to billId))): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.isNotEmpty()) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    private fun groups() = runBlocking {
        db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE && it.parentId != null }.map { it.id }
    }

    private fun BillReviewViewModel.addLineIn(group: Long, amount: String, name: String = "Item"): Long {
        addLine(name)
        val key = state.value.lines.last().key
        setCategory(key, group)
        setAmount(key, amount)
        return key
    }

    private fun approveAndWait(vm: BillReviewViewModel) = runBlocking {
        vm.approve()
        withTimeout(10_000) { vm.done.first() }
    }

    /** Waits for work that finishes on the database thread; true when [condition] held in time. */
    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun storedBill() = runBlocking { bills.get(billId)!! }
    private fun storedItems() = runBlocking { db.billDao().getItemsInSpace(billId, false) }

    @Test
    fun linesKeepTheirIdsThroughSaveAndApprove() {
        val (a, b) = groups().take(2)
        val vm = open()
        vm.addLineIn(a, "10", "Rice")
        vm.addLineIn(b, "20", "Milk")
        vm.setTotal("30")
        approveAndWait(vm)
        val before = storedItems().map { it.id to it.uid }
        assertTrue(before.all { it.first > 0 })

        val again = open()
        assertEquals(before.map { it.first }, again.state.value.lines.map { it.id })
        again.setAmount(again.state.value.lines.first().key, "11")
        again.setTotal("31")
        approveAndWait(again)

        assertEquals(before.map { it.first }, storedItems().map { it.id })
        assertEquals(before.map { it.second }, storedItems().map { it.uid })
    }

    @Test
    fun receiptNumberAndKeepUntilSurviveSaveAndApprove() {
        val a = groups().first()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("10")
        vm.setReceiptNumber("  A-2291 ")
        vm.startKeeping()
        val date = vm.state.value.date
        assertEquals(date.plusYears(5), vm.state.value.keepUntil)
        approveAndWait(vm)

        assertEquals("A-2291", storedBill().receiptNumber)
        assertEquals(date.plusYears(5), storedBill().keepUntil!!.toLocalDate())

        // Open again and update without touching either field: they must not be cleared.
        val again = open()
        assertEquals("A-2291", again.state.value.receiptNumber)
        assertTrue(again.state.value.keepEnabled)
        assertTrue(again.state.value.storedKept)
        again.setMerchant("Fake Shop")
        approveAndWait(again)
        assertEquals("A-2291", storedBill().receiptNumber)
        assertNotNull(storedBill().keepUntil)
        assertEquals(BillStatus.POSTED, storedBill().status)
    }

    @Test
    fun saveDraftKeepsReceiptAndKeepUntilToo() {
        val vm = open()
        vm.setReceiptNumber("R-7")
        vm.startKeeping()
        runBlocking {
            vm.saveDraft(thenClose = true)
            withTimeout(10_000) { vm.done.first() }
        }
        assertEquals("R-7", storedBill().receiptNumber)
        assertNotNull(storedBill().keepUntil)
    }

    @Test
    fun aReceiptNumberOf31CharactersIsRefusedAnd30IsFine() {
        val vm = open()
        vm.setReceiptNumber("x".repeat(30))
        assertNull(vm.state.value.receiptError)
        vm.setReceiptNumber("x".repeat(31))
        assertEquals("A receipt number has at most 30 characters", vm.state.value.receiptError)
        assertTrue(vm.state.value.problems.contains(vm.state.value.receiptError))

        vm.saveDraft(thenClose = false)
        assertNull(storedBill().receiptNumber)
        assertTrue(shown.any { it.text == "A receipt number has at most 30 characters" })
    }

    @Test
    fun aKeepUntilDateBeforeTheBillDateIsRefused() {
        val a = groups().first()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("10")
        vm.startKeeping()
        vm.setKeepUntil(vm.state.value.date.minusDays(1))
        assertEquals("The keep-until date can't be before the bill date.", vm.state.value.keepError)

        vm.approve()
        assertTrue(vm.state.value.showProblems)
        assertEquals(BillStatus.DRAFT, storedBill().status)
        assertNull(storedBill().keepUntil)

        vm.setKeepUntil(vm.state.value.date)
        assertNull(vm.state.value.keepError)
    }

    @Test
    fun stopKeepingUnlocksTheSavedBillAtOnceWithoutSavingTheForm() {
        val a = groups().first()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("10")
        vm.startKeeping()
        approveAndWait(vm)

        val again = open()
        assertTrue(again.state.value.storedKept)
        again.stopKeeping()
        assertFalse(again.state.value.keepEnabled)
        assertNull(again.state.value.keepUntil)
        // Saved at once (a posted bill can then be deleted), and the form is not marked changed.
        assertTrue(waitFor { storedBill().keepUntil == null && !again.state.value.storedKept })
        assertFalse(again.state.value.dirty)
    }

    @Test
    fun investmentAccountsAreNotOfferedAndAnExistingOneBlocksApprove() {
        val fund = runBlocking { repos.accounts().save(Account(name = "Fund", type = AccountType.INVESTMENT)) }
        val a = groups().first()
        val vm = open()
        assertTrue(vm.state.value.selectableAccounts.none { it.type == AccountType.INVESTMENT })
        assertFalse(vm.state.value.accountIsInvestment)

        // A bill saved before 0.4.0 can already point at an investment account.
        runBlocking { db.billDao().update(db.billDao().getById(billId)!!.copy(accountId = fund)) }
        val old = open()
        assertTrue(old.state.value.accountIsInvestment)
        assertTrue(old.state.value.selectableAccounts.none { it.type == AccountType.INVESTMENT })
        old.addLineIn(a, "10")
        old.setTotal("10")
        old.approve()
        assertTrue(old.state.value.showProblems)
        assertTrue(old.state.value.problems.contains(BillSplit.INVESTMENT_ACCOUNT))
        assertEquals(BillStatus.DRAFT, storedBill().status)

        old.pickAccount(accountId, null)
        assertFalse(old.state.value.accountIsInvestment)
        approveAndWait(old)
        assertEquals(BillStatus.POSTED, storedBill().status)
    }

    @Test
    fun deletingAKeptBillShowsTheRepositoryMessageAndKeepsTheBill() {
        val a = groups().first()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("10")
        vm.startKeeping()
        approveAndWait(vm)

        val again = open()
        again.delete()

        assertTrue(waitFor { shown.any { it.text == BillRepository.KEPT_FOR_WARRANTY } })
        assertNotNull(runBlocking { bills.get(billId) })
    }

    @Test
    fun undoAfterChangePastEntriesThatFailsSaysItIsNoLongerAvailable() {
        val (a, b) = groups().take(2)
        // An earlier posted bill teaches Milk -> a and leaves one past entry.
        val firstId = runBlocking { bills.createDraft(null, accountId) }
        val first = open(SavedStateHandle(mapOf("id" to firstId)))
        first.addLineIn(a, "10", "Milk")
        first.setTotal("10")
        runBlocking { first.approve(); withTimeout(10_000) { first.done.first() } }

        val vm = open()
        val key = vm.addLineIn(a, "5", "Milk")
        vm.setCategory(key, b)
        assertNotNull(vm.state.value.pendingCategoryChange)
        vm.resolveCategoryChange(always = true)
        assertTrue(waitFor { vm.state.value.pendingPastCategoryChange != null })
        shown.clear()
        vm.resolvePastCategoryChange()

        assertTrue(waitFor { shown.any { it.actionLabel == "Undo" } })
        val undo = shown.last { it.actionLabel == "Undo" }
        runBlocking { undo.onAction!!.invoke() }
        // The second Undo has nothing left to undo: it must not crash and must say so.
        runBlocking { undo.onAction!!.invoke() }
        assertTrue(shown.any { it.text == "Undo is no longer available." })
    }

    @Test
    fun theWholeReviewComesBackFromTheSavedStateWithKeysAndIds() {
        val (a, b) = groups().take(2)
        val handle = SavedStateHandle(mapOf("id" to billId))
        val vm = open(handle)
        val k1 = vm.addLineIn(a, "10", "Rice")
        val k2 = vm.addLineIn(b, "5*30", "Pens")
        vm.commitAmount(k2)
        vm.setMerchant("Fake Shop")
        vm.setReceiptNumber("Z9")
        vm.startKeeping()
        vm.setTotal("160")
        vm.setIncluded(k1, false)
        vm.rememberCategoryLine(k2)

        val back = open(handle)
        val s = back.state.value
        assertEquals("Fake Shop", s.merchant)
        assertEquals("Z9", s.receiptNumber)
        assertTrue(s.keepEnabled)
        assertEquals("160", s.totalText)
        assertEquals(listOf(k1, k2), s.lines.map { it.key })
        assertEquals(listOf("Rice", "Pens"), s.lines.map { it.description })
        assertFalse(s.lines[0].included)
        assertEquals("150", s.lines[1].amountText)
        assertEquals("5*30", s.lines[1].typedText)
        assertEquals(5_000L, s.lines[1].quantityMilli)
        assertTrue(s.dirty)

        // A new line never reuses a restored key, and the line that asked for a new group is still named by its key.
        back.addLine("New")
        assertTrue(back.state.value.lines.last().key > k2)
        back.onCategoryCreated(a)
        assertEquals(a, back.state.value.lines.first { it.key == k2 }.categoryId)
    }

    @Test
    fun aRestoredDraftKeepsLineIdsAndTakesStoredKeptFromTheDatabaseSoStopKeepingWorks() {
        val (a, b) = groups().take(2)
        val vm = open()
        vm.addLineIn(a, "10", "Rice")
        vm.addLineIn(b, "20", "Milk")
        vm.setTotal("30")
        vm.startKeeping()
        approveAndWait(vm)
        val dbIds = storedItems().map { it.id }
        assertTrue(dbIds.all { it > 0 })
        assertTrue(storedBill().keepUntil != null)

        // A new visit (its own saved state) loads the lines with their ids; an edit writes the draft, which is then restored.
        val handle = SavedStateHandle(mapOf("id" to billId))
        val again = open(handle)
        again.setMerchant("Fake Shop")
        val restored = open(handle)

        assertEquals(dbIds, restored.state.value.lines.map { it.id })
        assertTrue(restored.state.value.storedKept)
        restored.stopKeeping()
        assertTrue(waitFor { storedBill().keepUntil == null && !restored.state.value.storedKept })
        assertFalse(restored.state.value.keepEnabled)
        assertEquals("Fake Shop", restored.state.value.merchant)
    }

    @Test
    fun changePastEntriesSaysHowManyEntriesOnInvestmentBillsWereLeftUnchanged() {
        val (a, b) = groups().take(2)
        val firstId = runBlocking { bills.createDraft(null, accountId) }
        val first = open(SavedStateHandle(mapOf("id" to firstId)))
        first.addLineIn(a, "10", "Milk")
        first.setTotal("10")
        runBlocking { first.approve(); withTimeout(10_000) { first.done.first() } }
        // The earlier bill is now on an investment account (older data the app no longer allows).
        runBlocking {
            val fund = repos.accounts().save(Account(name = "Fund", type = AccountType.INVESTMENT))
            db.billDao().update(db.billDao().getById(firstId)!!.copy(accountId = fund))
            db.transactionDao().getForBill(firstId).forEach { db.transactionDao().update(it.copy(accountId = fund)) }
        }
        val txBefore = runBlocking { db.transactionDao().getAll() }

        val vm = open()
        val key = vm.addLineIn(a, "5", "Milk")
        vm.setCategory(key, b)
        vm.resolveCategoryChange(always = true)
        assertTrue(waitFor { vm.state.value.pendingPastCategoryChange != null })
        shown.clear()
        vm.resolvePastCategoryChange()

        assertTrue(waitFor { shown.isNotEmpty() })
        assertEquals(
            "Changed 0 past entries. 1 entry on a bill paid from an investment account was left unchanged. Change its Paid from first.",
            shown.last().text,
        )
        assertEquals(txBefore, runBlocking { db.transactionDao().getAll() })
    }

    @Test
    fun keepLabelSaysWarrantyEndedOncePassed() {
        val date = LocalDate.of(2031, 3, 12)
        assertTrue(keepLabel(date, today = LocalDate.of(2026, 12, 9)).startsWith("Kept until "))
        assertEquals("Warranty ended " + date.format(com.homebudget.app.ui.common.DateFormats.date), keepLabel(date, today = date.plusDays(1)))
        assertTrue(keepLabel(date, today = date).startsWith("Kept until "))
        assertEquals("Bill No. 1042", billNumberLabel(" 1042 "))
        assertNull(billNumberLabel("  "))
    }
}
