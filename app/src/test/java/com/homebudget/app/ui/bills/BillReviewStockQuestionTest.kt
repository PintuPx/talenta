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
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessage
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

/** The stock question when an approved bill is edited. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewStockQuestionTest {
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
    private val shown = mutableListOf<UserMessage>()
    private var billId = 0L
    private var group = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock, settings)
        bills = repos.bills()
        runBlocking {
            settings.setHouseholdStock(true)
            val accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            group = repos.categories().save(
                Category(0, "Made-up pantry", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = true),
            )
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

    private fun handle() = SavedStateHandle(mapOf("id" to billId))

    private fun open(handle: SavedStateHandle = handle()): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        return vm
    }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun lines(included: Boolean) = listOf(
        BillItem(position = 0, description = "Rice", amount = 1_000, categoryId = group),
        BillItem(position = 1, description = "Sugar", amount = 2_000, categoryId = group, included = included),
        BillItem(position = 2, description = "Salt", amount = 300, categoryId = group, included = included),
    )

    /** An approved bill: Rice went to stock, Sugar and Salt were left out. */
    private fun approvedWithLinesLeftOut() = runBlocking { bills.approve(bills.get(billId)!!, lines(included = false)) }

    /** Opens the approved bill, includes both left-out lines and changes the shop name. */
    private fun includeLeftOut(handle: SavedStateHandle = handle()): BillReviewViewModel {
        val vm = open(handle)
        vm.state.value.lines.drop(1).forEach { vm.setIncluded(it.key, true) }
        vm.setMerchant("Made-up Mart")
        return vm
    }

    private fun ask(vm: BillReviewViewModel) {
        vm.approve()
        assertTrue(waitFor { vm.state.value.stockQuestion != null && !vm.state.value.saving })
    }

    private fun awaitDone(vm: BillReviewViewModel) = runBlocking { withTimeout(10_000) { vm.done.first() } }

    private fun stored() = runBlocking { bills.items(billId) }
    private fun merchant() = runBlocking { bills.get(billId)!!.merchant }
    private fun stockNames() = runBlocking { db.stockDao().getAllItems().map { it.name }.sorted() }

    private fun assertNothingSaved() {
        assertEquals("", merchant())
        assertEquals(listOf(true, false, false), stored().map { it.included })
        assertEquals(listOf("Rice"), stockNames())
    }

    @Test
    fun includingALeftOutLineAsksFirstAndSavesNothingYet() {
        approvedWithLinesLeftOut()
        val vm = includeLeftOut()

        ask(vm)

        val question = vm.state.value.stockQuestion!!
        assertEquals(listOf(1, 2), question.lines.map { it.index })
        assertEquals(listOf("Sugar", "Salt"), question.lines.map { it.name })
        assertEquals(emptySet<Int>(), question.ticked)
        assertNothingSaved()
    }

    @Test
    fun addToStockSavesTheEditsAndAddsExactlyTheTickedLines() {
        approvedWithLinesLeftOut()
        val vm = includeLeftOut()
        ask(vm)

        vm.toggleStockLine(1)
        vm.addToStockAndSave()
        awaitDone(vm)

        assertEquals("Made-up Mart", merchant())
        assertEquals(listOf(true, true, true), stored().map { it.included })
        assertNotNull(stored()[1].link.itemUid)
        assertNull(stored()[2].link.itemUid)
        assertEquals(listOf("Rice", "Sugar"), stockNames())
    }

    @Test
    fun saveWithoutAddingSavesTheSameEditsAndAddsNothing() {
        approvedWithLinesLeftOut()
        val vm = includeLeftOut()
        ask(vm)

        vm.selectAllStockLines()
        vm.saveWithoutAdding()
        awaitDone(vm)

        assertEquals("Made-up Mart", merchant())
        assertEquals(listOf(true, true, true), stored().map { it.included })
        assertNull(stored()[1].link.itemUid)
        assertNull(stored()[2].link.itemUid)
        assertEquals(listOf("Rice"), stockNames())
    }

    @Test
    fun aDoubleTapSavesOnceAndMakesOneItem() {
        approvedWithLinesLeftOut()
        val vm = includeLeftOut()
        vm.approve()
        vm.approve()
        assertTrue(waitFor { vm.state.value.stockQuestion != null && !vm.state.value.saving })
        vm.toggleStockLine(1)

        vm.addToStockAndSave()
        vm.addToStockAndSave()
        vm.approve()
        awaitDone(vm)

        assertTrue(waitFor { !vm.state.value.saving })
        assertEquals(1, shown.count { it.text.startsWith("Bill updated") })
        assertEquals(listOf("Rice", "Sugar"), stockNames())
        assertEquals(1, runBlocking { db.transactionDao().getForBill(billId) }.size)
    }

    @Test
    fun closingSavesNothingKeepsTheEditsAndAsksAgainWithNothingTicked() {
        approvedWithLinesLeftOut()
        val vm = includeLeftOut()
        ask(vm)
        vm.selectAllStockLines()

        vm.dismissStockQuestion()

        assertNull(vm.state.value.stockQuestion)
        assertEquals("Made-up Mart", vm.state.value.merchant)
        assertTrue(vm.state.value.lines.all { it.included })
        assertTrue(vm.state.value.dirty)
        assertNothingSaved()

        ask(vm)
        assertEquals(emptySet<Int>(), vm.state.value.stockQuestion!!.ticked)
    }

    @Test
    fun noEligibleLineSavesWithoutAsking() {
        approvedWithLinesLeftOut()
        val vm = open()
        vm.setMerchant("Made-up Mart")

        vm.approve()
        awaitDone(vm)

        assertNull(vm.state.value.stockQuestion)
        assertEquals("Made-up Mart", merchant())
    }

    @Test
    fun theFirstApprovalNeverAsks() {
        runBlocking { bills.saveDraft(bills.get(billId)!!, lines(included = true)) }
        val vm = open()

        vm.approve()
        awaitDone(vm)

        assertNull(vm.state.value.stockQuestion)
        assertEquals(listOf("Rice", "Salt", "Sugar"), stockNames())
    }

    @Test
    fun aStorageErrorKeepsTheFormAndASecondTryAsksAgainAndAddsOnce() {
        approvedWithLinesLeftOut()
        val vm = includeLeftOut()
        ask(vm)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER forced BEFORE UPDATE ON bills BEGIN SELECT RAISE(ABORT, 'forced'); END",
        )

        vm.toggleStockLine(1)
        vm.addToStockAndSave()

        assertTrue(waitFor { shown.any { it.text == BILL_STORAGE_ERROR } && !vm.state.value.saving })
        assertNull(vm.state.value.stockQuestion)
        assertEquals("Made-up Mart", vm.state.value.merchant)
        assertTrue(vm.state.value.dirty)
        assertNothingSaved()

        db.openHelper.writableDatabase.execSQL("DROP TRIGGER forced")
        ask(vm)
        vm.toggleStockLine(1)
        vm.addToStockAndSave()
        awaitDone(vm)

        assertEquals(listOf("Rice", "Sugar"), stockNames())
    }

    @Test
    fun afterProcessDeathTheDialogIsClosedAndTheChangesAreKept() {
        approvedWithLinesLeftOut()
        val handle = handle()
        ask(includeLeftOut(handle))

        val back = open(handle)

        assertNull(back.state.value.stockQuestion)
        assertEquals("Made-up Mart", back.state.value.merchant)
        assertTrue(back.state.value.lines.all { it.included })
        assertNothingSaved()
        ask(back)
    }
}
