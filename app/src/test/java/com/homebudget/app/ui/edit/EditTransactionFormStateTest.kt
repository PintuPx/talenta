package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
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
import java.time.ZoneOffset

/** Form state kept across recreation, the Back rule, Restore and the refund rules of [EditTransactionViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionFormStateTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var categoryId = 0L

    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()
    private val store = DiscardedEntryStore()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            categoryId = repos.categories().save(
                Category(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699),
            )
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

    private fun handle(id: Long = 0, restoreToken: Long = 0) = SavedStateHandle(
        mapOf(
            "id" to id, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false,
            "restoreToken" to restoreToken,
        ),
    )

    private fun open(handle: SavedStateHandle = handle()): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, messages, repos.monthLocks, repos.expenseFamily, repos.bills(), store,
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

    private fun saveAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.save()
        withTimeout(10_000) { vm.done.first() }
    }

    private fun stored() = runBlocking { repos.transactions().observeAll().first() }

    /** Saves one expense and returns the id. */
    private fun saveEntry(note: String = ""): Long {
        val vm = open()
        vm.setCategory(categoryId)
        vm.setAmount("5")
        vm.setNote(note)
        saveAndWait(vm)
        return stored().maxOf { it.id }
    }

    // Saved state

    @Test
    fun theFormIsWrittenToTheSavedStateAndRestoredIncludingAnUncommittedSum() {
        val h = handle()
        val vm = open(h)
        vm.setCategory(categoryId)
        vm.setAmount("10+2")
        vm.setPayee("Shop A")
        vm.setOptionalExpanded(true)
        assertNotNull(h.get<String>("editForm"))
        assertNotNull(h.get<String>("editFormBaseline"))

        val restored = open(h) // a new view model from the same saved state, as after process death

        val s = restored.state.value
        assertEquals("10+2", s.amountText)
        assertEquals("Shop A", s.payee)
        assertEquals(categoryId, s.categoryId)
        assertEquals(accountId, s.accountId)
        assertTrue(s.optionalExpanded)
        assertEquals(vm.state.value.toDraft(), s.toDraft())
    }

    // Draft saved after a pause in typing

    private fun draftOf(h: SavedStateHandle) = decodeEditFormDraft(h.get<String>("editForm"))!!

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition())
    }

    /** A form with [count] item lines, each with a typed item and amount. */
    private fun withLines(vm: EditTransactionViewModel, count: Int) {
        vm.addItems()
        repeat(count - 1) { vm.addLine() }
        vm.state.value.lines.forEachIndexed { i, line ->
            vm.setLineItem(line.uid, "Item ${i + 1}")
            vm.setLineAmount(line.uid, "${i + 1}")
        }
    }

    @Test
    fun typedTextShowsAtOnceAndIsSavedAfterAPause() {
        val h = handle()
        val vm = open(h)

        vm.setNote("Made")
        vm.setNote("Made-up")

        assertEquals("Made-up", vm.state.value.note)
        assertEquals("", draftOf(h).note)
        waitFor { draftOf(h).note == "Made-up" }
    }

    @Test
    fun aPauseOfTheScreenSavesWaitingTypingOfManyLinesAndTheyAreRestored() {
        val h = handle()
        val vm = open(h)
        withLines(vm, 100)
        val last = vm.state.value.lines.last().uid
        vm.setLineAmount(last, "7+5")

        vm.flushDraft()
        val restored = open(h)

        assertEquals(100, restored.state.value.lines.size)
        assertEquals(vm.state.value.lines, restored.state.value.lines)
        assertEquals("7+5", restored.state.value.lines.last().amountText)
    }

    @Test
    fun aChoiceSavesWaitingTypingAtOnce() {
        val h = handle()
        val vm = open(h)
        vm.setPayee("Shop A")

        vm.setCategory(categoryId)

        assertEquals("Shop A", draftOf(h).payee)
        assertEquals(categoryId, draftOf(h).categoryId)
    }

    @Test
    fun backSavesWaitingTyping() {
        val h = handle()
        val vm = open(h)
        vm.setNote("Half done")

        vm.onBack()

        assertEquals("Half done", draftOf(h).note)
    }

    @Test
    fun saveStoresTextStillWaitingToBeSavedInTheDraft() {
        val h = handle()
        val vm = open(h)
        vm.setCategory(categoryId)
        vm.setAmount("5")
        vm.setNote("Typed last")

        saveAndWait(vm)

        assertEquals("Typed last", stored().single().note)
        assertEquals("Typed last", draftOf(h).note)
    }

    @Test
    fun aDamagedSavedFormFallsBackToOpeningNormally() {
        val h = handle().also { it["editForm"] = "{not json" }
        val vm = open(h)
        assertEquals("", vm.state.value.amountText)
    }

    @Test
    fun optionalInformationStartsOpenOnEveryEntry() {
        // Owner, 2026-12-08: expanded by default, new or edited, with or without optional values.
        assertTrue(open().state.value.optionalExpanded)

        val withNote = saveEntry(note = "Made-up note")
        assertTrue(open(handle(id = withNote)).state.value.optionalExpanded)

        val plain = saveEntry()
        assertTrue(open(handle(id = plain)).state.value.optionalExpanded)
    }

    // Back

    @Test
    fun backOnASavedEntryAsksOnlyWhenSomethingChanged() {
        val id = saveEntry(note = "Made-up note")
        shown.clear() // the "saved" message
        val vm = open(handle(id = id))
        assertEquals(BackDecision.LEAVE, vm.onBack())

        vm.setOptionalExpanded(false) // only the section's open state: not a change
        assertEquals(BackDecision.LEAVE, vm.onBack())

        vm.setNote("Changed")
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())

        vm.setNote("Made-up note") // changed back
        assertEquals(BackDecision.LEAVE, vm.onBack())
        assertTrue(shown.isEmpty())
    }

    @Test
    fun backOnAValidNewEntryAsksAndKeepsNothing() {
        val vm = open()
        vm.setCategory(categoryId)
        vm.setAmount("5")
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())
        assertTrue(shown.isEmpty())
    }

    @Test
    fun backOnAHalfFilledNewEntryLeavesAndOffersRestore() {
        val vm = open()
        vm.setAmount("10+2")
        assertEquals(BackDecision.LEAVE_AND_KEEP, vm.onBack())
        val message = shown.single()
        assertEquals("Entry discarded", message.text)
        assertEquals("Restore", message.actionLabel)
    }

    @Test
    fun backOnAHalfFilledNewEntryInAClosedMonthStillOffersRestore() {
        val closedMonth = java.time.YearMonth.now().minusMonths(1)
        runBlocking { repos.monthLocks.close(closedMonth) }
        val vm = open()
        // The amount is typed first; a locked month's amount is read-only, so the date moves into it afterwards.
        vm.setAmount("10+2")
        vm.setDate(closedMonth.atDay(1))
        val deadline = System.currentTimeMillis() + 10_000
        while (!vm.state.value.monthLocked && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(vm.state.value.monthLocked)
        assertEquals(BackDecision.LEAVE_AND_KEEP, vm.onBack())
        assertEquals("Entry discarded", shown.single().text)
    }

    @Test
    fun backOnAnUntouchedNewEntryLeavesSilently() {
        val vm = open()
        assertEquals(BackDecision.LEAVE, vm.onBack())
        assertTrue(shown.isEmpty())
    }

    // Restore

    @Test
    fun restoreReopensTheDiscardedEntryOnceAndAStaleTokenOpensEmpty() {
        val requests = mutableListOf<Long>()
        listenerScope.launch { store.restoreRequests.collect { requests += it } }

        val first = open()
        first.setAmount("10+2")
        first.setPayee("Shop A")
        first.onBack()
        runBlocking { shown.single().onAction!!.invoke() }
        val token = requests.single()
        assertTrue(token > 0)

        val restored = open(handle(restoreToken = token))
        assertEquals("10+2", restored.state.value.amountText)
        assertEquals("Shop A", restored.state.value.payee)
        assertEquals(0L, restored.state.value.editingId)
        // Restored but not saved: leaving again keeps it again, with a new token.
        assertEquals(BackDecision.LEAVE_AND_KEEP, restored.onBack())

        // The first token is used up.
        assertEquals("", open(handle(restoreToken = token)).state.value.amountText)
        assertEquals("", open(handle(restoreToken = 9_999)).state.value.amountText)
    }

    @Test
    fun anOlderDiscardCannotBeRestoredOnceANewerOneIsKept() {
        val requests = mutableListOf<Long>()
        listenerScope.launch { store.restoreRequests.collect { requests += it } }
        val a = open().also { it.setAmount("1+1") }
        a.onBack()
        val b = open().also { it.setAmount("2+2") }
        b.onBack()
        assertEquals(2, shown.size)

        runBlocking { shown[0].onAction!!.invoke() }
        assertTrue(requests.isEmpty())
        runBlocking { shown[1].onAction!!.invoke() }
        assertEquals(1, requests.size)
        assertTrue(requests.single() > 0)
    }

    // Refund

    @Test
    fun savingARefundAndSwitchingItOffAgain() {
        val refund = open()
        refund.setCategory(categoryId)
        refund.setAmount("5")
        refund.setRefund(true)
        saveAndWait(refund)
        assertTrue(stored().single().isRefund)

        val off = open()
        off.setCategory(categoryId)
        off.setAmount("6")
        off.setRefund(true)
        off.setRefund(false)
        assertFalse(off.state.value.isRefund)
        saveAndWait(off)
        assertEquals(listOf(true, false), stored().sortedBy { it.id }.map { it.isRefund })
    }

    private fun billHandle(refund: Boolean, baselineRefund: Boolean): SavedStateHandle {
        fun draft(isRefund: Boolean) = EditFormDraft(
            type = "EXPENSE", amountText = "5", accountId = accountId, categoryId = categoryId,
            date = "2026-11-20", time = "10:00", billId = 7, isRefund = isRefund, privateSpace = false,
        )
        return handle().also {
            it["editForm"] = draft(refund).encode()
            it["editFormBaseline"] = draft(baselineRefund).encode()
        }
    }

    @Test
    fun anExpenseFromABillCannotBecomeARefund() {
        val vm = open(billHandle(refund = false, baselineRefund = false))
        assertEquals(7L, vm.state.value.billId)
        vm.setRefund(true)
        assertFalse(vm.state.value.isRefund)
    }

    @Test
    fun savingABillExpenseAsARefundIsRefusedWithAFriendlyMessage() {
        val vm = open(billHandle(refund = true, baselineRefund = false))
        vm.save()
        assertEquals("An expense from a bill can't be a refund", vm.state.value.generalError)
        assertTrue(stored().isEmpty())
    }

    @Test
    fun aBillExpenseThatIsAlreadyARefundCanBeSwitchedOff() {
        val vm = open(billHandle(refund = true, baselineRefund = true))
        assertTrue(vm.state.value.isRefund)
        vm.setRefund(false)
        assertFalse(vm.state.value.isRefund)
        assertNull(vm.state.value.generalError)
    }
}
