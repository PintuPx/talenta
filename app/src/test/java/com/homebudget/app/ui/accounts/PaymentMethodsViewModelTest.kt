package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/** The Add and Edit payment method form: defaults, account ticks, saved draft and delete (made-up data). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class PaymentMethodsViewModelTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val messages = CopyOnWriteArrayList<String>()
    private val userMessages = UserMessages()
    private val collector = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories

    private var savings = 0L
    private var current = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        savings = account("Test savings", AccountType.SAVINGS)
        current = account("Test current", AccountType.CURRENT)
        collector.launch { userMessages.messages.collect { messages.add(it.text) } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        collector.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun account(name: String, type: AccountType): Long =
        runBlocking { repos.accounts().save(Account(name = name, type = type)) }

    private fun methods(space: SpaceProvider = SharedSpaceProvider) =
        PaymentMethodRepository(db, clock, repos.writer, space)

    private fun vm(handle: SavedStateHandle = SavedStateHandle(), space: SpaceProvider = SharedSpaceProvider) =
        viewModels.track(
            PaymentMethodsViewModel(methods(space), repos.accounts(space), userMessages, handle, space),
        ).also { vm -> waitFor { !vm.state.value.loading } }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun add(
        name: String,
        accounts: Set<Long>,
        defaults: Set<Long> = emptySet(),
        type: PaymentMethodType = PaymentMethodType.UPI,
    ): Long = runBlocking {
        methods().save(PaymentMethod(name = name, type = type, accountIds = accounts, defaultAccountIds = defaults))
    }

    private fun stored(): List<PaymentMethod> = runBlocking { methods().observeMethods().first() }

    private fun PaymentMethodsViewModel.waitForMethod(id: Long) =
        waitFor { (state.value.active + state.value.inactive).any { it.id == id } }

    private fun PaymentMethodsViewModel.waitForClose() = waitFor { state.value.editor == null }

    private fun PaymentMethodsViewModel.form(): PaymentMethodEditor {
        waitFor { state.value.editor != null }
        return state.value.editor!!
    }

    private fun PaymentMethodsViewModel.open(id: Long, from: Long? = null) {
        waitForMethod(id)
        openEdit(id, from)
    }

    // ---- states ----

    @Test
    fun withoutMethodsBothListsAreEmptyAndNoFormIsOpen() {
        val vm = vm()
        assertTrue(vm.state.value.active.isEmpty())
        assertTrue(vm.state.value.inactive.isEmpty())
        assertNull(vm.state.value.error)
        assertNull(vm.state.value.editor)
        assertEquals(setOf("Test savings", "Test current"), vm.state.value.accounts.map { it.name }.toSet() - "Cash")
    }

    @Test
    fun inactiveMethodsAreListedApartFromActiveOnes() {
        val on = add("UPI app X", setOf(savings))
        val off = add("Card Y", setOf(savings), type = PaymentMethodType.CARD)
        runBlocking { methods().setActive(off, false) }

        val vm = vm()
        vm.waitForMethod(off)
        assertEquals(listOf(on), vm.state.value.active.map { it.id })
        assertEquals(listOf(off), vm.state.value.inactive.map { it.id })
    }

    // ---- add ----

    @Test
    fun aFormOpenedFromAnAccountStartsWithThatAccountTicked() {
        val vm = vm()
        vm.openNew(savings)
        assertEquals(setOf(savings), vm.form().accountIds)
        assertEquals(savings, vm.form().openedFromAccountId)
        assertFalse(vm.form().makeDefault)
        assertFalse(vm.hasChanges())
    }

    @Test
    fun savingStoresNameTypeAccountsAndTheDefaultOfTheAccountItWasOpenedFrom() {
        val vm = vm()
        vm.openNew(savings)
        vm.setName("  UPI app X ")
        vm.setType(PaymentMethodType.WALLET_APP)
        vm.toggleAccount(current)
        vm.setDefault(true)
        assertTrue(vm.hasChanges())
        vm.save()
        vm.waitForClose()

        val saved = stored().single()
        assertEquals("UPI app X", saved.name)
        assertEquals(PaymentMethodType.WALLET_APP, saved.type)
        assertEquals(setOf(savings, current), saved.accountIds)
        assertEquals(setOf(savings), saved.defaultAccountIds)
        assertTrue(saved.active)
        waitFor { "Payment method added" in messages }
    }

    @Test
    fun aNameOf60CharactersIsSavedWhole() {
        val name = "n".repeat(60)
        val vm = vm()
        vm.openNew(savings)
        vm.setName(name)
        vm.setType(PaymentMethodType.OTHER)
        vm.save()
        vm.waitForClose()

        assertEquals(name, stored().single().name)
    }

    @Test
    fun aBlankNameAMissingTypeOrNoAccountKeepsTheFormOpenWithAMessage() {
        val vm = vm()
        vm.openNew()
        vm.setName("   ")
        vm.setType(PaymentMethodType.UPI)
        vm.toggleAccount(savings)
        vm.save()
        waitFor { vm.state.value.error != null }
        assertNotNull(vm.state.value.editor)

        vm.dismiss()
        vm.openNew(savings)
        vm.setName("UPI app X")
        vm.save()
        waitFor { vm.state.value.error != null }
        assertNotNull(vm.state.value.editor)

        vm.dismiss()
        vm.openNew()
        vm.setName("UPI app X")
        vm.setType(PaymentMethodType.UPI)
        vm.save()
        waitFor { vm.state.value.error != null }
        assertNotNull(vm.state.value.editor)

        assertTrue(stored().isEmpty())
    }

    // ---- account ticks and defaults ----

    @Test
    fun theLastTickedAccountCannotBeUntickedOnANewOrLinkedMethod() {
        val id = add("UPI app X", setOf(savings))
        val vm = vm()
        vm.openNew(savings)
        vm.toggleAccount(savings)
        assertEquals(setOf(savings), vm.form().accountIds)

        vm.dismiss()
        vm.open(id)
        vm.toggleAccount(savings)
        assertEquals(setOf(savings), vm.form().accountIds)
    }

    @Test
    fun aMethodThatAlreadyHasNoAccountMayBeSavedWithNone() {
        val id = add("UPI app X", setOf(savings))
        runBlocking { db.paymentMethodDao().deleteLinksForMethod(id) }
        val vm = vm()
        waitFor { vm.state.value.active.singleOrNull()?.accountIds?.isEmpty() == true }
        vm.openEdit(id)
        vm.toggleAccount(current)
        vm.toggleAccount(current)
        assertTrue(vm.form().accountIds.isEmpty())
        vm.setName("UPI app Z")
        vm.save()
        vm.waitForClose()

        assertEquals("UPI app Z", stored().single().name)
        assertTrue(stored().single().accountIds.isEmpty())
    }

    @Test
    fun unlinkingTheAccountClearsItsDefaultAndTickingItAgainDoesNotBringItBack() {
        val id = add("UPI app X", setOf(savings, current), defaults = setOf(savings))
        val vm = vm()
        vm.open(id, savings)
        assertTrue(vm.form().makeDefault)

        vm.toggleAccount(savings)
        assertFalse(vm.form().makeDefault)
        vm.toggleAccount(savings)
        assertFalse(vm.form().makeDefault)
        vm.toggleAccount(savings)
        vm.save()
        vm.waitForClose()

        assertEquals(setOf(current), stored().single().accountIds)
        assertTrue(stored().single().defaultAccountIds.isEmpty())
    }

    @Test
    fun unlinkingAnotherAccountClearsItsDefaultAndKeepsTheRest() {
        val id = add("UPI app X", setOf(savings, current), defaults = setOf(savings, current))
        val vm = vm()
        vm.open(id, savings)
        vm.toggleAccount(current)
        vm.save()
        vm.waitForClose()

        assertEquals(setOf(savings), stored().single().accountIds)
        assertEquals(setOf(savings), stored().single().defaultAccountIds)
        waitFor { "Payment method updated" in messages }
    }

    @Test
    fun makingTheMethodInactiveClearsEveryDefaultAndActivatingItRestoresNone() {
        val id = add("UPI app X", setOf(savings, current), defaults = setOf(savings, current))
        val vm = vm()
        vm.open(id, savings)
        vm.setActive(false)
        vm.save()
        vm.waitForClose()
        assertFalse(stored().single().active)
        assertTrue(stored().single().defaultAccountIds.isEmpty())

        waitFor { vm.state.value.inactive.any { it.id == id } }
        vm.openEdit(id, savings)
        assertFalse(vm.form().makeDefault)
        vm.setActive(true)
        vm.save()
        vm.waitForClose()
        assertTrue(stored().single().active)
        assertTrue(stored().single().defaultAccountIds.isEmpty())
    }

    // ---- delete ----

    @Test
    fun deletingAnUnusedMethodRemovesItAndClosesTheForm() {
        val id = add("UPI app X", setOf(savings))
        val vm = vm()
        vm.open(id)
        vm.delete()
        vm.waitForClose()

        assertTrue(stored().isEmpty())
        waitFor { "Payment method deleted" in messages }
    }

    @Test
    fun deletingAUsedMethodIsRefusedAndTheFormStaysOpen() {
        val id = add("UPI app X", setOf(savings))
        runBlocking {
            val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
            db.transactionDao().insert(
                TransactionEntity(
                    type = TransactionType.EXPENSE, amount = 45_000, accountId = savings, toAccountId = null,
                    categoryId = category, isRefund = false, occurredAt = 0, note = "", payee = "", createdAt = 0,
                    updatedAt = 0, paymentMethodId = id,
                ),
            )
        }
        val vm = vm()
        vm.open(id)
        vm.delete()

        waitFor { vm.state.value.error != null }
        assertEquals(
            "This is used by an expense or bill, now or in History. Make it inactive instead.",
            vm.state.value.error,
        )
        assertNotNull(vm.state.value.editor)
        assertEquals(listOf(id), stored().map { it.id })
    }

    // ---- saved draft ----

    @Test
    fun aNewFormComesBackWithWhatWasTyped() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.openNew(savings)
        first.setName("UPI app X")
        first.setType(PaymentMethodType.NET_BANKING)
        first.toggleAccount(current)
        first.setDefault(true)

        val second = vm(handle)
        val form = second.form()
        assertEquals(0L, form.id)
        assertEquals("UPI app X", form.name)
        assertEquals("NET_BANKING", form.type)
        assertEquals(setOf(savings, current), form.accountIds)
        assertEquals(savings, form.openedFromAccountId)
        assertTrue(form.makeDefault)
        assertTrue("a restored change still asks before leaving", second.hasChanges())
    }

    @Test
    fun anEditedFormComesBackWithItsIdAndChange() {
        val id = add("UPI app X", setOf(savings))
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.open(id, savings)
        first.setName("UPI app Y")
        first.setActive(false)

        val second = vm(handle)
        assertEquals(id, second.form().id)
        assertEquals("UPI app Y", second.form().name)
        assertFalse(second.form().active)
    }

    @Test
    fun aClosedFormStaysClosed() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.openNew(savings)
        first.dismiss()

        assertNull(vm(handle).state.value.editor)
    }

    @Test
    fun aDraftOfAMethodThatNoLongerExistsClosesQuietly() {
        val id = add("UPI app X", setOf(savings))
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.open(id)
        runBlocking { methods().deleteIfUnused(id) }

        val second = vm(handle)
        second.waitForClose()
        assertNull(second.state.value.error)
    }

    @Test
    fun aDraftOfThePrivateSpaceIsDroppedInTheSharedSpace() {
        val handle = SavedStateHandle()
        val privateVm = vm(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.openNew()
        privateVm.setName("Private app")

        assertNull(vm(handle, FakeSpaceProvider(Space.SHARED)).state.value.editor)
        assertNull("the draft is removed, not only hidden", vm(handle, FakeSpaceProvider(Space.PRIVATE)).state.value.editor)
    }

    @Test
    fun aDraftOfThePrivateSpaceIsRestoredInThePrivateSpace() {
        val handle = SavedStateHandle()
        val privateVm = vm(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.openNew()
        privateVm.setName("Private app")

        assertEquals("Private app", vm(handle, FakeSpaceProvider(Space.PRIVATE)).form().name)
    }

    @Test
    fun whenTheSpaceChangesWhileTheFormIsOpenItClosesAndNothingIsSaved() {
        val space = FakeSpaceProvider(Space.SHARED)
        val vm = vm(space = space)
        vm.openNew(savings)
        vm.setName("UPI app X")
        vm.setType(PaymentMethodType.UPI)

        space.switchTo(Space.PRIVATE)
        vm.save()

        vm.waitForClose()
        assertTrue(runBlocking { db.paymentMethodDao().getAll() }.isEmpty())
    }
}
