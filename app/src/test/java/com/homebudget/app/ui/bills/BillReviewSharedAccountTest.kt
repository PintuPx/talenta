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
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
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
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Edit bill for a bill moved to private: its shared account is shown and kept. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewSharedAccountTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private val messages = UserMessages()

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var accounts: AccountRepository
    private lateinit var transactions: TransactionRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, writer, family, space)
        accounts = AccountRepository(db, clock, writer, space)
        transactions = TransactionRepository(db, clock, writer, family, space)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun cashId() = runBlocking { accounts.observeAccountsInSpace(Space.SHARED).first().first().id }

    private fun movedBill(): Long = runBlocking {
        val group = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId != null }.id
        val id = bills.createDraft(null, cashId())
        bills.approve(
            bills.get(id)!!.copy(merchant = "Fake Mart", billDate = LocalDateTime.of(2026, 11, 18, 19, 5)),
            listOf(BillItem(position = 0, description = "Milk", amount = 1_000, categoryId = group)),
        )
        transactions.moveSpace(db.transactionDao().getForBill(id).single().id, toPrivate = true)
        spaceState.value = Space.PRIVATE
        id
    }

    private fun open(billId: Long): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)), bills, accounts, repos.categories(space), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages, space,
            methodRepository = repos.paymentMethods(space), purposeRepository = repos.purposes(space),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allCategories.isNotEmpty() } })
        return vm
    }

    @Test
    fun editBillShowsTheSharedAccountAndSavingKeepsIt() {
        val cash = cashId()
        val id = movedBill()
        val vm = open(id)
        assertTrue("Paid from is empty", waitFor { vm.state.value.account?.id == cash })
        assertTrue(vm.state.value.selectableAccounts.any { it.id == cash })

        vm.setMerchant("New Mart")
        vm.approve()
        runBlocking { withTimeout(10_000) { vm.done.first() } }

        val expense = runBlocking { db.transactionDao().getForBill(id).single() }
        assertEquals(cash, expense.accountId)
        assertEquals("New Mart", expense.payee)
        assertTrue(expense.isPrivate)
    }

    @Test
    fun editBillOffersNoOtherSharedAccount() {
        val other = runBlocking { accounts.save(Account(name = "Fake Other", type = AccountType.CASH)) }
        val vm = open(movedBill())

        assertTrue(vm.state.value.selectableAccounts.none { it.id == other })
    }
}
