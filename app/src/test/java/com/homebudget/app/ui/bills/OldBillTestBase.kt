package com.homebudget.app.ui.bills

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.StockFormTools
import com.homebudget.app.ui.common.UserMessages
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
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/** A draft bill, a tracked group, and bill review with the stock tools. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class OldBillTestBase {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    protected val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    protected lateinit var db: AppDatabase
    protected lateinit var repos: TestRepositories
    protected lateinit var bills: BillRepository
    private val messages = UserMessages()
    protected val shown = CopyOnWriteArrayList<String>()
    protected var billId = 0L
    protected var pantry = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock, settings)
        bills = repos.bills()
        runBlocking {
            settings.setHouseholdStock(true)
            val accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            pantry = repos.categories().save(
                Category(0, "Made-up pantry", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = true),
            )
            billId = bills.createDraft(null, accountId)
        }
        listenerScope.launch { messages.messages.collect { shown += it.text } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        listenerScope.cancel()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    protected fun open(handle: SavedStateHandle = SavedStateHandle(mapOf("id" to billId))): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
            stockTools = StockFormTools(repos.stock(), repos.shopping(), settings, repos.monthLocks),
        ))
        await { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } }
        return vm
    }

    protected fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition())
    }

    protected fun listed(name: String) = runBlocking {
        repos.shopping().save(ShoppingEntry("", name, null, null, ShoppingPriority.NEEDED, null, null, pantry))
    }

    protected fun listNames() = runBlocking { repos.shopping().observeList().first().map { it.name } }
}
