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
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.ItemSheetResult
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import java.time.YearMonth
import java.time.ZoneOffset

/** Review fixes of the Expense screen's view model (locks, repeating entries, item lines, spaces, Edit bill). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionReviewFixesTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private class MutableSpace(initial: Space) : SpaceProvider {
        val flow = MutableStateFlow(initial)
        override val current: StateFlow<Space> = flow
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var groceries = 0L
    private var stationery = 0L
    private val messages = UserMessages()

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
    }

    @After
    fun tearDown() {
        viewModels.clear()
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

    private fun create(h: SavedStateHandle, space: SpaceProvider = SharedSpaceProvider, store: DiscardedEntryStore = DiscardedEntryStore()) =
        viewModels.track(EditTransactionViewModel(
            h, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, messages, repos.monthLocks, repos.expenseFamily, bills, store, space,
            methodRepository = repos.paymentMethods(space), purposeRepository = repos.purposes(space),
        ))

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun open(
        h: SavedStateHandle = handle(), space: SpaceProvider = SharedSpaceProvider, store: DiscardedEntryStore = DiscardedEntryStore(),
    ): EditTransactionViewModel {
        val vm = create(h, space, store)
        assertTrue(waitUntil { vm.state.value.let { !it.loading && !it.billLoading && it.allAccounts.isNotEmpty() && it.allCategories.size >= 2 } })
        return vm
    }

    private fun draft(
        note: String = "", amount: String = "5", date: String = "2026-11-20", lines: List<DraftLine> = emptyList(),
        sourceRecurringId: Long? = null, privateSpace: Boolean? = false, category: Long? = groceries,
    ) = EditFormDraft(
        type = "EXPENSE", amountText = amount, accountId = accountId, categoryId = if (lines.isEmpty()) category else null,
        date = date, time = "10:00", note = note, lines = lines, sourceRecurringId = sourceRecurringId, privateSpace = privateSpace,
    )

    private fun handleWith(d: EditFormDraft, baseline: EditFormDraft = d): SavedStateHandle = handle().also {
        it["editForm"] = d.encode()
        it["editFormBaseline"] = baseline.encode()
    }

    private val oneLine get() = listOf(DraftLine(uid = "l1", item = "Rice", amountText = "5", categoryId = groceries, groupPicked = true))

    private fun postedBill(): Long = runBlocking {
        val id = bills.createDraft("fake.jpg", accountId)
        bills.approve(
            Bill(id = id, merchant = "Fake Mart", billDate = LocalDateTime.of(2026, 11, 20, 10, 0), total = 1_000, accountId = accountId),
            listOf(
                BillItem(position = 0, description = "Rice", amount = 600, categoryId = groceries),
                BillItem(position = 1, description = "Pens", amount = 400, categoryId = stationery),
            ),
        )
        id
    }

    private fun expenseIn(group: Long) = runBlocking { repos.transactions().observeAll().first().first { it.categoryId == group } }

    // F1-2 read-only fields ignore input

    @Test
    fun setAmountOnABillLockedFormChangesNothing() {
        postedBill()
        val vm = open(handle(id = expenseIn(groceries).id))
        assertTrue(vm.state.value.billLocked)
        val before = vm.state.value.amountText
        vm.setAmount("999")
        assertEquals(before, vm.state.value.amountText)
    }

    @Test
    fun amountAndLineSettersOnAMonthLockedFormChangeNothing() {
        runBlocking { repos.monthLocks.close(YearMonth.of(2026, 10)) }
        val vm = open(handleWith(draft(date = "2026-10-05", amount = "5", lines = oneLine)))
        assertTrue(waitUntil { vm.state.value.monthLocked })
        val before = vm.state.value.toDraft()

        vm.setAmount("999")
        vm.setLineAmount("l1", "77")
        vm.setLineItem("l1", "Changed")
        vm.applyItemSheet("l1", ItemSheetResult("88", 2_000, null))
        vm.setLineCategory("l1", stationery)

        assertEquals(before, vm.state.value.toDraft())
    }

    @Test
    fun theSettersWorkOnAnOpenMonth() {
        val vm = open(handleWith(draft(amount = "5", lines = oneLine)))
        vm.setAmount("9")
        vm.setLineAmount("l1", "4")
        assertEquals("9", vm.state.value.amountText)
        assertEquals("4", vm.state.value.lines.single().amountText)
    }

    // F1-3 entries made by a repeating rule

    @Test
    fun anEntryMadeByARepeatingRuleOffersNoItemsAndAddItemsDoesNothing() {
        val vm = open(handleWith(draft(sourceRecurringId = 4)))
        val s = vm.state.value
        assertFalse(s.linesAllowed)
        assertTrue(s.linesUnavailableReason)

        vm.addItems()
        assertTrue(vm.state.value.lines.isEmpty())
    }

    @Test
    fun fiveTimesThirtyStaysASumOnAnEntryMadeByARepeatingRule() {
        val vm = open(handleWith(draft(sourceRecurringId = 4, amount = "5*30")))
        vm.commitAmount()
        assertTrue(vm.state.value.lines.isEmpty())
        assertEquals("150", vm.state.value.amountText)
    }

    // F1-4 Refund and Repeat wait for the item lines

    @Test
    fun refundAndRepeatAreRefusedWhileItemLinesExist() {
        val vm = open(handleWith(draft(lines = oneLine)))
        assertTrue(vm.state.value.refundBlockedByLines)
        assertTrue(vm.state.value.repeatBlockedByLines)

        vm.setRefund(true)
        vm.setRepeat(RepeatOption.MONTHLY)

        val s = vm.state.value
        assertFalse(s.isRefund)
        assertNull(s.repeat)
        assertEquals(1, s.lines.size)
    }

    @Test
    fun refundAndRepeatAreAllowedWithoutLinesAndAfterTheLinesAreRemoved() {
        val vm = open(handleWith(draft(lines = oneLine)))
        vm.removeLine("l1")
        assertTrue(vm.state.value.lines.isEmpty())
        assertFalse(vm.state.value.refundBlockedByLines)
        assertFalse(vm.state.value.repeatBlockedByLines)

        vm.setRefund(true)
        vm.setRepeat(RepeatOption.MONTHLY)
        assertTrue(vm.state.value.isRefund)
        assertEquals(RepeatOption.MONTHLY, vm.state.value.repeat)

        val plain = open()
        plain.setRefund(true)
        assertTrue(plain.state.value.isRefund)
    }

    @Test
    fun aSwitchThatIsAlreadyOnCanStillBeSwitchedOffWithLines() {
        val vm = open(handleWith(draft(lines = oneLine).copy(isRefund = true, repeat = RepeatOption.MONTHLY.name)))
        assertFalse(vm.state.value.refundBlockedByLines)
        assertFalse(vm.state.value.repeatBlockedByLines)
        vm.setRefund(false)
        assertFalse(vm.state.value.isRefund)

        // Repeat already set: it can be switched off even though lines exist (hidden while it is on).
        vm.setRepeat(null)
        assertNull(vm.state.value.repeat)
        assertEquals(1, vm.state.value.lines.size)
    }

    @Test
    fun repeatIsNotBlockedByLinesHiddenByAnotherType() {
        val vm = open(handleWith(draft(lines = oneLine)))
        assertTrue(vm.state.value.repeatBlockedByLines)

        vm.setType(TransactionType.INCOME)
        assertFalse(vm.state.value.showLines)
        assertFalse(vm.state.value.repeatBlockedByLines)
        assertFalse(vm.state.value.refundBlockedByLines)
        vm.setRepeat(RepeatOption.MONTHLY)
        assertEquals(RepeatOption.MONTHLY, vm.state.value.repeat)

        // Back to an Expense with lines and no repeat: blocked again.
        vm.setRepeat(null)
        vm.setType(TransactionType.EXPENSE)
        assertTrue(vm.state.value.showLines)
        assertTrue(vm.state.value.repeatBlockedByLines)
        vm.setRepeat(RepeatOption.MONTHLY)
        assertNull(vm.state.value.repeat)
    }

    // F1-5 drafts remember their space

    @Test
    fun theEditFormIsRestoredInTheSameSpace() {
        val space = MutableSpace(Space.PRIVATE)
        val h = handle()
        open(h, space).apply { setNote("Typed in private"); flushDraft() }
        val again = open(h, space)
        assertEquals("Typed in private", again.state.value.note)
    }

    @Test
    fun theEditFormIsDroppedWhenTheSpaceChanged() {
        val space = MutableSpace(Space.PRIVATE)
        val h = handle()
        open(h, space).apply { setNote("Typed in private"); flushDraft() }
        space.flow.value = Space.SHARED

        val again = open(h, space)

        assertEquals("", again.state.value.note)
        assertEquals(false, decodeEditFormDraft(h.get<String>("editForm"))!!.privateSpace)
    }

    @Test
    fun anEditFormSavedWithoutASpaceIsDropped() {
        val h = handleWith(draft(note = "Old draft", privateSpace = null))
        assertEquals("", open(h).state.value.note)
    }

    @Test
    fun aDiscardedEntryIsRestoredOnlyInTheSpaceItWasTypedIn() {
        val store = DiscardedEntryStore()
        val token = store.keep(draft(note = "Kept", privateSpace = true, category = null).copy(amountText = "5"))
        val space = MutableSpace(Space.PRIVATE)
        assertEquals("Kept", open(handle(restoreToken = token), space, store).state.value.note)

        val token2 = store.keep(draft(note = "Kept", privateSpace = true, category = null))
        space.flow.value = Space.SHARED
        assertEquals("", open(handle(restoreToken = token2), space, store).state.value.note)
    }

    @Test
    fun leavingAHalfFilledEntryKeepsItWithItsSpace() {
        val store = DiscardedEntryStore()
        val vm = open(handle(), MutableSpace(Space.PRIVATE), store)
        vm.setNote("Half done")
        assertEquals(BackDecision.LEAVE_AND_KEEP, vm.onBack())
        assertEquals(true, store.take(1)!!.privateSpace)
    }

    @Test
    fun aDraftOpenedInPrivateKeepsItsSpaceAfterTheSpaceChanges() {
        val space = MutableSpace(Space.PRIVATE)
        val h = handle()
        val vm = open(h, space)
        space.flow.value = Space.SHARED // the app went to the background and Private mode was turned off

        vm.setNote("Typed after the change")
        vm.flushDraft()

        assertEquals(true, decodeEditFormDraft(h.get<String>("editForm"))!!.privateSpace)
        assertEquals(true, decodeEditFormDraft(h.get<String>("editFormBaseline"))!!.privateSpace)
        // So it is still dropped, not restored, in the shared space.
        assertEquals("", open(h, space).state.value.note)
    }

    // F1-6 Edit bill finishing while the form is still loading

    @Test
    fun aBillChangeSeenWhileLoadingIsAppliedWhenLoadingEnds() {
        val billId = postedBill()
        val id = expenseIn(groceries).id
        val h = handle(id = id)
        val first = open(h)
        assertEquals(Money.toEditableText(600), first.state.value.amountText)

        // What Edit bill's Update expenses does, then the screen comes back with a recreated view model.
        runBlocking {
            val items = bills.items(billId).map { if (it.categoryId == groceries) it.copy(description = "Brown rice", amount = 700) else it }
            bills.approve(bills.get(billId)!!.copy(total = 1_100), items)
        }
        val recreated = create(h)
        assertTrue(recreated.state.value.loading)
        recreated.reloadAfterBillChange() // the screen's call, while load() is still running

        assertTrue(waitUntil { recreated.state.value.amountText == Money.toEditableText(700) && recreated.state.value.billCard != null })
        assertNotNull(recreated.state.value.billCard)
        assertFalse(recreated.state.value.billLoading)
    }
}
