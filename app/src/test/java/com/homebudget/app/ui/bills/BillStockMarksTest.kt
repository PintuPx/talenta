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
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.LineStock
import com.homebudget.app.ui.common.StockFormTools
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.pickedLink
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
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/** Stock marks and the Stock part of the item sheet in bill review (B16). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillStockMarksTest {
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

    private fun lines(vararg names: String, included: Boolean = true) = names.mapIndexed { i, name ->
        BillItem(position = i, description = name, amount = 1_000, categoryId = pantry, included = included)
    }

    private fun addItem(uid: String, name: String) = runBlocking {
        db.stockDao().insertItem(
            InventoryItemEntity(uid = uid, name = name, nameKey = name.lowercase(), unit = StockUnit.KG, createdAt = 1, updatedAt = 1),
        )
    }

    private fun draft(vararg names: String) = runBlocking { bills.saveDraft(bills.get(billId)!!, lines(*names)) }
    private fun BillReviewViewModel.key(i: Int = 0) = state.value.lines[i].key.toString()
    private fun BillReviewViewModel.part(i: Int = 0) = state.value.stock.parts[key(i)]
    private fun BillReviewViewModel.mark(i: Int = 0) = state.value.stock.marks[key(i)]
    private fun stockUids() = runBlocking { db.stockDao().getAllItems().map { it.uid } }

    /** Approved with Household stock off: no line has a link. */
    private fun approvedBeforeStock(date: LocalDateTime? = null) = runBlocking {
        settings.setHouseholdStock(false)
        val bill = bills.get(billId)!!
        bills.approve(if (date == null) bill else bill.copy(billDate = date), lines("Rice"))
        settings.setHouseholdStock(true)
    }

    @Test
    fun aDraftShowsWhatApproveWillLinkAndSkipsLinesLeftOut() {
        addItem("rice", "Rice")
        draft("Rice", "Sugar")
        val vm = open()
        await { vm.mark(0)?.itemUid == "rice" && vm.mark(1) != null }
        assertTrue(vm.part(1) is LineStock.NewItem)

        vm.setIncluded(vm.state.value.lines[1].key, false)
        await { vm.mark(1) == null }
        assertNull(vm.part(1))
        assertEquals("Marks write nothing", listOf("rice"), stockUids())
    }

    @Test
    fun aChosenItemIsStoredByApprove() {
        addItem("rice", "Rice")
        addItem("flour", "Flour")
        draft("Rice")
        val vm = open()
        vm.loadStockChoices()
        await { vm.state.value.stock.choices?.size == 2 }
        vm.chooseStockItem(vm.key(), "flour")
        await { (vm.part() as? LineStock.Linked)?.name == "Flour" }

        vm.approve()
        awaitDone(vm)
        assertEquals(pickedLink("flour"), runBlocking { bills.items(billId) }.single().link)
    }

    @Test
    fun anOldApprovedBillSaysNotInStockAndClosesUnchanged() {
        approvedBeforeStock()
        val vm = open()
        await { vm.part() == LineStock.NotInStock }
        assertNull(vm.mark())
        assertFalse(vm.state.value.dirty)
        assertTrue(stockUids().isEmpty())
        assertEquals(StockLink(null, false), runBlocking { bills.items(billId) }.single().link)

        runBlocking { settings.setHouseholdStock(false) }
        await { vm.part() == null }
        assertFalse(vm.state.value.dirty)
    }

    @Test
    fun addToStockLinksALineOfAnApprovedBill() {
        approvedBeforeStock()
        addItem("rice", "Rice")
        val vm = open()
        await { vm.part() == LineStock.NotInStock }
        vm.addLineToStock(vm.key())
        await { (vm.part() as? LineStock.Linked)?.name == "Rice" }
        assertEquals(pickedLink("rice"), vm.state.value.lines.single().link)
        assertTrue(vm.state.value.dirty)
        assertEquals("Only saving the bill links it", StockLink(null, false), runBlocking { bills.items(billId) }.single().link)
    }

    @Test
    fun aBillOfAClosedMonthOnlyInforms() {
        approvedBeforeStock(LocalDateTime.of(2026, 10, 10, 9, 0))
        runBlocking { repos.monthLocks.close(YearMonth.of(2026, 10)) }
        val vm = open()
        await { vm.state.value.stock.monthClosed && vm.part() == LineStock.NotInStock }
    }

    @Test
    fun theStockPartOpensAgainWhenTheDateLeavesTheClosedMonth() {
        draft("Rice")
        runBlocking { repos.monthLocks.close(YearMonth.of(2026, 10)) }
        val vm = open()
        await { vm.mark() != null && !vm.state.value.stock.monthClosed }
        vm.setDate(LocalDate.of(2026, 10, 10))
        await { vm.state.value.stock.monthClosed }
        vm.setDate(LocalDate.of(2026, 11, 10))
        await { !vm.state.value.stock.monthClosed }
    }
}
