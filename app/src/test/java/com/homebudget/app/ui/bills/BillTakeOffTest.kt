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
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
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
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.concurrent.CopyOnWriteArrayList

/** "Take N bought items off the list?" after a bill is approved (B17 part c). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillTakeOffTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val messages = UserMessages()
    private val shown = CopyOnWriteArrayList<String>()
    private var billId = 0L
    private var pantry = 0L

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

    private fun open(handle: SavedStateHandle = SavedStateHandle(mapOf("id" to billId))): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
            stockTools = StockFormTools(repos.stock(), repos.shopping(), settings, repos.monthLocks),
        ))
        await { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } }
        return vm
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun awaitDone(vm: BillReviewViewModel) = runBlocking { withTimeout(10_000) { vm.done.first() } }

    private fun listed(name: String) = runBlocking {
        repos.shopping().save(ShoppingEntry("", name, null, null, ShoppingPriority.NEEDED, null, null, pantry))
    }

    private fun listNames() = runBlocking { repos.shopping().observeList().first().map { it.name } }
    private fun expenses() = runBlocking { bills.transactionCount(billId) }

    private fun draftWithRice() = runBlocking {
        bills.saveDraft(
            bills.get(billId)!!,
            listOf(BillItem(position = 0, description = "Rice", amount = 1_000, categoryId = pantry)),
        )
    }

    private fun approveUntilAsked(): BillReviewViewModel {
        draftWithRice()
        val vm = open()
        vm.approve()
        await { vm.state.value.takeOffOffer != null }
        return vm
    }

    @Test
    fun yesTakesTheBoughtItemOffAfterTheBillIsSaved() {
        listed("Rice")
        listed("Milk")
        val vm = approveUntilAsked()
        assertEquals(listOf("Rice"), vm.state.value.takeOffOffer!!.entries.map { it.name })
        assertEquals("Saved before the question", 1, expenses())
        assertEquals(2, listNames().size)

        vm.takeBoughtItemsOff()
        awaitDone(vm)
        assertEquals(listOf("Milk"), listNames())
        await { "Added 1 expense from the bill" in shown }
        assertNull(vm.state.value.takeOffOffer)
    }

    @Test
    fun noLeavesTheListAlone() {
        listed("Rice")
        val vm = approveUntilAsked()
        vm.keepListAsItIs()
        awaitDone(vm)
        assertEquals(listOf("Rice"), listNames())
        assertEquals(1, expenses())
    }

    @Test
    fun aFailedListUpdateKeepsTheApprovedBill() {
        listed("Rice")
        val vm = approveUntilAsked()
        listOf("UPDATE", "DELETE").forEach { write ->
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER forced_$write BEFORE $write ON shopping_items BEGIN SELECT RAISE(ABORT, 'forced'); END",
            )
        }
        vm.takeBoughtItemsOff()
        awaitDone(vm)
        await { "Couldn't update the shopping list." in shown }
        assertEquals(1, expenses())
        assertEquals(listOf("Rice"), listNames())
    }

    @Test
    fun nothingIsAskedWithoutAMatchOrWhenAnApprovedBillIsUpdated() {
        draftWithRice()
        listed("Milk")
        val first = open()
        first.approve()
        awaitDone(first)

        listed("Rice")
        val again = open()
        again.setMerchant("Made-up Mart")
        again.approve()
        awaitDone(again)
        await { "Bill updated: 1 expense" in shown }
        assertNull(again.state.value.takeOffOffer)
        assertEquals(setOf("Milk", "Rice"), listNames().toSet())
    }

    @Test
    fun aRefusedApproveAsksNothingAndKeepsTheList() {
        listed("Rice")
        draftWithRice()
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER forced_expense BEFORE INSERT ON transactions BEGIN SELECT RAISE(ABORT, 'forced'); END",
        )
        val vm = open()
        vm.approve()
        await { shown.isNotEmpty() && !vm.state.value.saving }
        assertNull(vm.state.value.takeOffOffer)
        assertEquals(0, expenses())
        assertEquals(listOf("Rice"), listNames())
    }

    @Test
    fun twoQuickTapsOnApproveMakeOnePurchase() {
        listed("Rice")
        draftWithRice()
        val vm = open()
        vm.approve()
        vm.approve()
        await { vm.state.value.takeOffOffer != null }
        vm.approve()
        vm.takeBoughtItemsOff()
        awaitDone(vm)
        assertEquals(1, expenses())
        assertEquals(1, runBlocking { db.stockDao().getAllItems().size })
        assertTrue(listNames().isEmpty())
    }
}
