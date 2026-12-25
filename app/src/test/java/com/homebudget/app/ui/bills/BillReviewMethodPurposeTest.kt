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
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.ui.common.UserMessage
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Payment method and purpose on the bill review (B11.md § 3.6). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewMethodPurposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private val executor = GateExecutor()

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()
    private var billId = 0L
    /** The bank account the draft starts with, and one without a method. */
    private var accountId = 0L
    private var cash = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries()
            .setQueryExecutor(executor).setTransactionExecutor(executor).build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Fake bank", type = AccountType.SAVINGS, openingBalance = 100_000))
            cash = repos.accounts().save(Account(name = "Fake cash", type = AccountType.CASH))
            billId = bills.createDraft(null, accountId)
        }
        listenerScope.launch { messages.messages.collect { shown += it } }
    }

    @After
    fun tearDown() {
        executor.release()
        viewModels.clear()
        listenerScope.cancel()
        db.close()
        executor.shutdown()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun open(
        handle: SavedStateHandle = SavedStateHandle(mapOf("id" to billId)),
        space: SpaceProvider = SharedSpaceProvider,
    ): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(space), repos.categories(space), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages, space,
            methodRepository = repos.paymentMethods(space), purposeRepository = repos.purposes(space),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allCategories.isNotEmpty() && s.allAccounts.isNotEmpty() && listsLoaded(s, space)) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    private fun listsLoaded(s: BillReviewState, space: SpaceProvider) = runBlocking {
        s.paymentMethods.size >= repos.paymentMethods(space).observeMethods().first().size &&
            s.purposes.size >= repos.purposes(space).observePurposes().first().size
    }

    /** The unsaved review as written to the saved state. */
    private fun savedDraft(handle: SavedStateHandle): BillReviewDraft? =
        handle.get<String>("billReviewDraft")?.let { Json.decodeFromString(BillReviewDraft.serializer(), it) }

    private fun waitForSavedPicks(handle: SavedStateHandle, method: Long, purpose: Long) = assertTrue(
        waitFor { savedDraft(handle)?.let { it.paymentMethodId == method && it.purposeId == purpose } == true },
    )

    private class MutableSpace(initial: Space) : SpaceProvider {
        val flow = MutableStateFlow(initial)
        override val current: StateFlow<Space> = flow
    }

    /** Runs database work straight away until [hold]; then keeps it back until [release]. */
    private class GateExecutor : Executor {
        private val delegate = Executors.newCachedThreadPool()
        private val held = mutableListOf<Runnable>()
        private var holding = false

        @Synchronized
        override fun execute(command: Runnable) {
            if (holding) held += command else delegate.execute(command)
        }

        @Synchronized
        fun hold() {
            holding = true
        }

        @Synchronized
        fun release() {
            holding = false
            held.forEach(delegate::execute)
            held.clear()
        }

        fun shutdown() {
            delegate.shutdown()
        }
    }

    private val methods get() = repos.paymentMethods()
    private val purposes get() = repos.purposes()

    private fun method(name: String, account: Long = accountId, default: Boolean = false): Long = runBlocking {
        methods.save(
            PaymentMethod(
                name = name, type = PaymentMethodType.UPI, accountIds = setOf(account),
                defaultAccountIds = if (default) setOf(account) else emptySet(),
            ),
        )
    }

    private fun purpose(name: String): Long = runBlocking { (purposes.create(name) as PurposeCreate.Created).id }

    private fun deactivate(method: Long, purpose: Long) = runBlocking {
        methods.setActive(method, false)
        purposes.setActive(purpose, false)
    }

    /** 290.00 in two groups, so approving makes two expenses. */
    private fun BillReviewViewModel.fill() {
        val (a, b) = groups().take(2)
        addLineIn(a, "100", "Rice")
        addLineIn(b, "190", "Pens")
        setTotal("290")
    }

    private fun choice(vm: BillReviewViewModel) = vm.state.value.let { it.accountId to it.paymentMethodId }

    private fun expenses() = runBlocking { db.transactionDao().getForBill(billId) }

    private fun saveDraftAndWait(vm: BillReviewViewModel) = runBlocking {
        vm.saveDraft(thenClose = true)
        withTimeout(10_000) { vm.done.first() }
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

    // ---- what a draft starts with ----

    @Test
    fun aDraftStartsWithTheDefaultOrTheOnlyMethod() {
        val upi = method("UPI app X")
        assertEquals(accountId to upi, choice(open()))

        val card = method("Card Y", default = true)
        val vm = open()
        assertEquals(accountId to card, choice(vm))
        assertFalse(vm.state.value.dirty)
    }

    @Test
    fun aDraftWithSeveralMethodsStartsEmptyAndIsApprovedOnlyAfterAChoice() {
        val upi = method("UPI app X")
        method("Card Y")
        val vm = open()
        assertEquals(null to null, choice(vm))
        vm.fill()

        vm.approve()
        assertTrue(vm.state.value.showProblems)
        assertEquals(BillStatus.DRAFT, storedBill().status)

        vm.pickAccount(accountId, upi)
        approveAndWait(vm)
        assertEquals(BillStatus.POSTED to upi, storedBill().let { it.status to it.paymentMethodId })
    }

    @Test
    fun anAccountWithoutAMethodIsKeptAsItIs() {
        val vm = open()
        assertEquals(accountId to null, choice(vm))
        vm.fill()
        approveAndWait(vm)
        assertNull(storedBill().paymentMethodId)
    }

    // ---- set, save, approve, clear ----

    @Test
    fun methodAndPurposeAreSavedOnTheDraftAndComeBack() {
        method("UPI app X", default = true)
        val card = method("Card Y")
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.pickAccount(accountId, card)
        vm.setPurpose(trip)
        saveDraftAndWait(vm)

        assertEquals(card to trip, storedBill().let { it.paymentMethodId to it.purposeId })
        val again = open().state.value
        assertEquals(listOf(accountId, card, trip), listOf(again.accountId, again.paymentMethodId, again.purposeId))
    }

    @Test
    fun approvingPutsBothOnEveryExpenseAndUpdateChangesThemAll() {
        val upi = method("UPI app X")
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.fill()
        vm.setPurpose(trip)
        approveAndWait(vm)

        assertEquals(List(2) { upi to trip }, expenses().map { it.paymentMethodId to it.purposeId })

        val again = open()
        again.pickAccount(cash, null)
        again.setPurpose(null)
        approveAndWait(again)

        assertEquals(List(2) { Triple(cash, null, null) }, expenses().map { Triple(it.accountId, it.paymentMethodId, it.purposeId) })
        assertEquals(29_000L, expenses().sumOf { it.amount })
    }

    @Test
    fun anApprovedBillWithoutAMethodStaysWithoutOne() {
        val vm = open()
        vm.fill()
        approveAndWait(vm)
        method("UPI app X", default = true)

        val again = open()
        assertEquals(accountId to null, choice(again))
        again.setMerchant("Fake Mart")
        approveAndWait(again)

        assertTrue(expenses().all { it.paymentMethodId == null })
    }

    // ---- inactive values ----

    @Test
    fun anApprovedBillKeepsAMethodAndPurposeThatBecameInactive() {
        val upi = method("UPI app X")
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.fill()
        vm.setPurpose(trip)
        approveAndWait(vm)
        deactivate(upi, trip)

        val again = open()
        assertNull(again.state.value.accountError)
        assertNull(again.state.value.purposeError)
        again.setMerchant("Fake Mart")
        approveAndWait(again)

        assertEquals(upi to trip, storedBill().let { it.paymentMethodId to it.purposeId })
    }

    @Test
    fun aDraftWithAMethodAndPurposeThatBecameInactiveNeedsOthers() {
        val upi = method("UPI app X")
        val trip = purpose("Fake Trip")
        val first = open()
        first.fill()
        first.setPurpose(trip)
        saveDraftAndWait(first)
        deactivate(upi, trip)

        val vm = open()
        assertEquals("This payment method is inactive. Choose another one.", vm.state.value.accountError)
        assertEquals("This purpose is inactive. Choose another one or clear it.", vm.state.value.purposeError)
        vm.approve()
        assertTrue(vm.state.value.showProblems)
        assertEquals(BillStatus.DRAFT, storedBill().status)

        vm.pickAccount(accountId, null)
        vm.setPurpose(null)
        approveAndWait(vm)
        assertEquals(null to null, storedBill().let { it.paymentMethodId to it.purposeId })
    }

    @Test
    fun aMethodOfAnotherAccountIsRefused() {
        val upi = method("UPI app X")
        val vm = open()
        vm.fill()
        vm.pickAccount(cash, upi)

        vm.approve()

        assertEquals("This payment method isn't linked to Fake cash. Choose another one.", vm.state.value.accountError)
        assertTrue(vm.state.value.showProblems)
        assertEquals(BillStatus.DRAFT, storedBill().status)
    }

    // ---- unsaved review ----

    @Test
    fun anUnsavedReviewComesBackWithItsChoice() {
        method("UPI app X", default = true)
        val card = method("Card Y")
        val trip = purpose("Fake Trip")
        val handle = SavedStateHandle(mapOf("id" to billId))
        open(handle).apply { pickAccount(accountId, card); setPurpose(trip) }
        waitForSavedPicks(handle, card, trip)

        val s = open(handle).state.value

        assertEquals(listOf(accountId, card, trip, true), listOf(s.accountId, s.paymentMethodId, s.purposeId, s.accountPicked))
        assertTrue(s.dirty)
    }

    @Test
    fun anUnsavedReviewTypedInOneSpaceIsNotShownInTheOther() {
        method("UPI app X", default = true)
        val card = method("Card Y")
        val trip = purpose("Fake Trip")
        val space = MutableSpace(Space.SHARED)
        val handle = SavedStateHandle(mapOf("id" to billId))
        open(handle, space).apply { pickAccount(accountId, card); setPurpose(trip) }
        waitForSavedPicks(handle, card, trip)

        space.flow.value = Space.PRIVATE
        val s = open(handle, space).state.value

        assertNull(s.paymentMethodId)
        assertNull(s.purposeId)
        assertFalse(s.accountPicked)
        assertFalse(s.dirty)
    }

    @Test
    fun aMethodDeletedMeanwhileIsClearedWithItsAccountAndADeletedPurposeToo() {
        val card = method("Card Y")
        val trip = purpose("Fake Trip")
        val handle = SavedStateHandle(mapOf("id" to billId))
        open(handle).apply { pickAccount(accountId, card); setPurpose(trip) }
        waitForSavedPicks(handle, card, trip)
        runBlocking {
            assertTrue(methods.deleteIfUnused(card))
            assertTrue(purposes.deleteIfUnused(trip))
        }

        val s = open(handle).state.value

        assertEquals(listOf(null, null, null), listOf(s.accountId, s.paymentMethodId, s.purposeId))
    }

    // ---- a bill moved to private ----

    @Test
    fun aPostedPrivateBillShowsAndKeepsItsSharedMethodAndPurpose() {
        val upi = method("UPI app X")
        val trip = purpose("Fake Trip")
        val shared = open()
        shared.fill()
        shared.setPurpose(trip)
        approveAndWait(shared)
        runBlocking { repos.transactions().moveSpace(expenses().first().id, toPrivate = true) }

        val space = MutableSpace(Space.PRIVATE)
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val privateBills = BillRepository(db, clock, BillImageStore(context), noOcr, writer, family, space)
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)), privateBills, AccountRepository(db, clock, writer, space),
            repos.categories(space), settings, BillImageStore(context), messages, space,
            methodRepository = repos.paymentMethods(space), purposeRepository = repos.purposes(space),
        ))
        assertTrue(
            waitFor {
                vm.state.value.let {
                    !it.loading && it.allCategories.isNotEmpty() && it.account != null &&
                        it.selectedMethod != null && it.purposes.any { p -> p.id == trip }
                }
            },
        )
        val s = vm.state.value
        assertEquals(listOf(accountId, upi, trip), listOf(s.accountId, s.paymentMethodId, s.purposeId))
        assertEquals("UPI app X", s.selectedMethod?.name)
        assertNull(s.accountError)
        assertNull(s.purposeError)

        vm.setMerchant("Fake Mart")
        approveAndWait(vm)

        val kept = runBlocking { privateBills.get(billId)!! } // the bill is private now
        assertEquals(upi to trip, kept.paymentMethodId to kept.purposeId)
        assertEquals(List(2) { Triple(true, upi, trip) }, expenses().map { Triple(it.isPrivate, it.paymentMethodId, it.purposeId) })
    }

    // ---- purposes ----

    @Test
    fun approveRightAfterCreatingAPurposeWaitsForIt() {
        val vm = open()
        vm.fill()
        executor.hold() // the new purpose can't be written until released

        vm.createPurpose("Fake Trip")
        assertTrue(vm.state.value.changingPurpose)
        vm.approve()
        vm.saveDraft()
        assertFalse("nothing is being saved without the purpose", vm.state.value.saving)

        executor.release()
        assertTrue(
            waitFor {
                vm.state.value.let { !it.changingPurpose && it.purposeId != null && it.purposes.any { p -> p.id == it.purposeId } }
            },
        )
        assertEquals(BillStatus.DRAFT, storedBill().status)
        assertTrue(expenses().isEmpty())

        val trip = vm.state.value.purposeId
        approveAndWait(vm)
        assertEquals(List(2) { trip }, expenses().map { it.purposeId })
    }

    @Test
    fun aNewPurposeIsSavedAtOnceAndPicked() {
        val vm = open()

        vm.createPurpose("Fake Trip")

        assertTrue(waitFor { vm.state.value.purposeId != null })
        assertEquals("Fake Trip", runBlocking { purposes.observePurposes().first().single().name })
        assertNull("the bill itself is not saved", storedBill().purposeId)
    }

    @Test
    fun makingAPurposeActivePicksIt() {
        val trip = purpose("Fake Trip")
        runBlocking { purposes.setActive(trip, false) }
        val vm = open()

        vm.makePurposeActive(trip)

        assertTrue(waitFor { vm.state.value.purposeId == trip })
    }
}
