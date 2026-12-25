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
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.ui.common.ItemSheetResult
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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

/** `q × r` in the amount of a bill review line, and the item sheet's result. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewQuantityTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private var billId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        runBlocking {
            val accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            billId = bills.createDraft(null, accountId)
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(): BillReviewViewModel {
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)),
            bills, repos.accounts(), repos.categories(), settings, BillImageStore(ApplicationProvider.getApplicationContext()), UserMessages(),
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

    private fun BillReviewViewModel.addLineWith(text: String): Long {
        addLine("Rice")
        val key = state.value.lines.last().key
        setCategory(key, state.value.selectableCategories.first { it.parentId != null }.id)
        setAmount(key, text)
        return key
    }

    private fun BillReviewViewModel.line(key: Long) = state.value.lines.first { it.key == key }

    @Test
    fun fiveTimesThirtyOnALineSetsAmountAndQuantity() {
        val vm = open()
        val key = vm.addLineWith("5*30")
        vm.commitAmount(key)

        assertEquals("150", vm.line(key).amountText)
        assertEquals(5_000L, vm.line(key).quantityMilli)
        assertEquals("5*30", vm.line(key).typedText)
    }

    @Test
    fun theTypedTextComesBackOnFocus() {
        val vm = open()
        val key = vm.addLineWith("2.1*90")
        vm.commitAmount(key)
        assertEquals("189", vm.line(key).amountText)

        vm.onAmountFocus(key)
        assertEquals("2.1*90", vm.line(key).amountText)
        vm.setAmount(key, "190")
        assertNull(vm.line(key).typedText)
    }

    @Test
    fun aThreeDecimalQuantityOnALineShowsNoError() {
        val vm = open()
        val key = vm.addLineWith("0.125*400")

        assertNull(vm.state.value.amountError(vm.line(key)))
        assertEquals(5_000L, vm.state.value.amountOf(vm.line(key)))
    }

    @Test
    fun aPlainSumKeepsTheQuantity() {
        val vm = open()
        val key = vm.addLineWith("5*30")
        vm.commitAmount(key)
        vm.setAmount(key, "100+50")
        vm.commitAmount(key)

        assertEquals("150", vm.line(key).amountText)
        assertEquals(5_000L, vm.line(key).quantityMilli)
    }

    @Test
    fun approveStoresTheQuantityOfATypedProduct() {
        val vm = open()
        vm.addLineWith("5*30")

        runBlocking {
            vm.approve()
            withTimeout(10_000) { vm.done.first() }
        }

        val items = runBlocking { bills.items(billId) }
        assertEquals(1, items.size)
        assertEquals(15_000L, items[0].amount)
        assertEquals(5_000L, items[0].quantityMilli)
        assertEquals(BillStatus.POSTED, runBlocking { bills.get(billId)!!.status })
    }

    @Test
    fun aQuantityTheUnitDoesNotAllowBlocksApprove() {
        val vm = open()
        val key = vm.addLineWith("")
        vm.applyItemSheet(key, ItemSheetResult("100", 1_000, "PCS"))
        vm.setAmount(key, "2.1*90")
        vm.commitAmount(key)

        vm.approve()

        assertTrue(vm.state.value.showProblems)
        assertTrue(vm.state.value.problems.any { it.contains("pcs needs a whole number") })
        assertEquals(BillStatus.DRAFT, runBlocking { bills.get(billId)!!.status })
    }

    @Test
    fun theSheetResultReplacesAmountQuantityAndUnit() {
        val vm = open()
        val key = vm.addLineWith("150")
        vm.applyItemSheet(key, ItemSheetResult("82.5", 2_500, "KG"))

        val line = vm.line(key)
        assertEquals("82.5", line.amountText)
        assertEquals(2_500L, line.quantityMilli)
        assertEquals("KG", line.unit)
        assertTrue(vm.state.value.dirty)
    }
}
