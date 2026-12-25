package com.homebudget.app.data.repository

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
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.accounts.AccountsViewModel
import com.homebudget.app.ui.bills.BillReviewViewModel
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.edit.EditTransactionViewModel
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The default account: repository rules, preselection in the transaction and bill forms, and the accounts screen logic. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DefaultAccountTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var accounts: AccountRepository
    private lateinit var settings: SettingsRepository
    private var cash = 0L
    private var bank = 0L
    private var invest = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val spaceWriter = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        accounts = AccountRepository(db, clock, spaceWriter, space, repos.defaultAccounts)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        runBlocking {
            // The seeded Cash account is shared; clear it so list order is known.
            db.accountDao().deleteAll()
            cash = accounts.save(Account(name = "Cash", type = AccountType.CASH))
            bank = accounts.save(Account(name = "Bank", type = AccountType.CURRENT))
            invest = accounts.save(Account(name = "Fund", type = AccountType.INVESTMENT))
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun effective() = runBlocking { accounts.defaultAccountId().first() }
    private fun stored() = runBlocking { accounts.storedDefaultAccountId().first() }

    @Test
    fun withoutAChoiceTheFirstActiveNonInvestmentAccountIsUsed() {
        assertEquals(cash, effective())
        assertNull(stored())
    }

    @Test
    fun setAndChangeTheDefault() = runBlocking {
        accounts.setDefaultAccount(bank)
        assertEquals(bank, effective())
        assertEquals(bank, stored())
        accounts.setDefaultAccount(cash)
        assertEquals(cash, stored())
        accounts.clearDefaultAccount()
        assertNull(stored())
        assertEquals(cash, effective())
    }

    @Test
    fun refusesArchivedInvestmentAndMissingAccounts() = runBlocking {
        accounts.setArchived(bank, true)
        for (id in listOf(bank, invest, 9_999L)) {
            try {
                accounts.setDefaultAccount(id)
                fail("should refuse $id")
            } catch (_: IntegrityException) {
            }
        }
        assertNull(stored())
    }

    @Test
    fun refusesAnAccountFromTheOtherSpace() = runBlocking {
        spaceState.value = Space.PRIVATE
        val mine = accounts.save(Account(name = "Mine", type = AccountType.CASH))
        spaceState.value = Space.SHARED
        try {
            accounts.setDefaultAccount(mine)
            fail("should refuse")
        } catch (_: IntegrityException) {
        }
        assertNull(stored())
    }

    @Test
    fun archivingTheDefaultFallsBack() = runBlocking {
        accounts.setDefaultAccount(bank)
        accounts.setArchived(bank, true)
        assertNull(stored())
        assertEquals(cash, effective())
    }

    @Test
    fun sharedAndPrivateDefaultsAreIndependent() = runBlocking {
        spaceState.value = Space.PRIVATE
        val mine = accounts.save(Account(name = "Mine", type = AccountType.CASH))
        val mine2 = accounts.save(Account(name = "Mine 2", type = AccountType.CASH))
        accounts.setDefaultAccount(mine2)
        assertEquals(mine2, effective())

        spaceState.value = Space.SHARED
        assertNull(stored())
        assertEquals(cash, effective())
        accounts.setDefaultAccount(bank)

        spaceState.value = Space.PRIVATE
        assertEquals(mine2, stored())
        assertTrue(mine != mine2)
        spaceState.value = Space.SHARED
        assertEquals(bank, stored())
    }

    @Test
    fun settingsStoreKeepsEachSpaceAndClearsBoth() = runBlocking {
        settings.setUid(Space.SHARED, "a")
        settings.setUid(Space.PRIVATE, "b")
        assertEquals("a", settings.uid(Space.SHARED).first())
        assertEquals("b", settings.uid(Space.PRIVATE).first())
        settings.clearDefaultAccounts()
        assertNull(settings.uid(Space.SHARED).first())
        assertNull(settings.uid(Space.PRIVATE).first())
    }

    private fun openTransaction(): EditTransactionViewModel {
        runBlocking {
            repos.categories().save(Category(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
        }
        val recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        val handle = SavedStateHandle(
            mapOf("id" to 0L, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false),
        )
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, accounts, repos.categories(),
            settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && vm.state.value.loading) Thread.sleep(10)
        assertFalse(vm.state.value.loading)
        return vm
    }

    @Test
    fun aNewExpensePreselectsTheDefault() {
        runBlocking { accounts.setDefaultAccount(bank) }
        assertEquals(bank, openTransaction().state.value.accountId)
    }

    @Test
    fun aNewExpenseWithoutAChoiceKeepsTheOldRule() {
        assertEquals(cash, openTransaction().state.value.accountId)
    }

    private fun openBill(accountId: Long?): BillReviewViewModel {
        val bills = BillRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noOcr, repos.writer, repos.expenseFamily)
        val billId = runBlocking { bills.createDraft(null, accountId) }
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)),
            bills, accounts, repos.categories(), settings, BillImageStore(ApplicationProvider.getApplicationContext()), UserMessages(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && vm.state.value.loading) Thread.sleep(10)
        assertFalse(vm.state.value.loading)
        return vm
    }

    @Test
    fun aBillWithoutAnAccountPreselectsTheDefault() {
        runBlocking { accounts.setDefaultAccount(bank) }
        assertEquals(bank, openBill(null).state.value.accountId)
    }

    @Test
    fun aBillKeepsItsSavedAccount() {
        runBlocking { accounts.setDefaultAccount(bank) }
        assertEquals(cash, openBill(cash).state.value.accountId)
    }

    private fun accountsViewModel() = viewModels.track(AccountsViewModel(
        accounts,
        RoomInvestmentRepository(db, clock, repos.writer, space),
        UserMessages(),
    )).also { vm -> CoroutineScope(Dispatchers.Unconfined + SupervisorJob()).launch { vm.state.collect {} } }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test
    fun accountsScreenSetsTheDefaultAndShowsItAsStored() {
        val vm = accountsViewModel()
        vm.setDefault(bank)
        waitFor { vm.state.value.defaultAccountId == bank }
    }

    @Test
    fun archivingTheDefaultAsksForANewOneAndSkipClearsIt() {
        val vm = accountsViewModel()
        vm.setDefault(bank)
        waitFor { vm.state.value.defaultAccountId == bank }

        vm.startEdit(vm.state.value.active.first { it.account.id == bank }.account)
        vm.updateEditor { it.copy(archived = true) }
        vm.saveEditor()
        waitFor { vm.choosingNewDefault.value }

        vm.skipNewDefault()
        assertFalse(vm.choosingNewDefault.value)
        assertNull(stored())
        assertNull(vm.state.value.defaultAccountId)
        assertEquals(cash, effective())
    }

    @Test
    fun archivingTheDefaultThenChoosingAnotherStoresIt() {
        val vm = accountsViewModel()
        vm.setDefault(bank)
        waitFor { vm.state.value.defaultAccountId == bank }

        vm.startEdit(vm.state.value.active.first { it.account.id == bank }.account)
        vm.updateEditor { it.copy(archived = true) }
        vm.saveEditor()
        waitFor { vm.choosingNewDefault.value }

        vm.setDefault(cash)
        waitFor { vm.state.value.defaultAccountId == cash }
        assertFalse(vm.choosingNewDefault.value)
    }

    @Test
    fun archivingANonDefaultAccountDoesNotAsk() {
        val vm = accountsViewModel()
        vm.setDefault(cash)
        waitFor { vm.state.value.defaultAccountId == cash }

        vm.startEdit(vm.state.value.active.first { it.account.id == bank }.account)
        vm.updateEditor { it.copy(archived = true) }
        vm.saveEditor()
        waitFor { vm.editor.value == null }
        assertFalse(vm.choosingNewDefault.value)
    }
}
