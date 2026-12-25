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

/** Typing sums in the line amounts and the total of the bill review page. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewAmountSumTest {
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
    private var accountId = 0L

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
            accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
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

    private fun BillReviewViewModel.addSumLine(text: String): Long {
        addLine("Item")
        val key = state.value.lines.last().key
        val group = state.value.selectableCategories.first { it.parentId != null }
        setCategory(key, group.id)
        setAmount(key, text)
        return key
    }

    @Test
    fun aSumCountsInTheLineTheItemsTotalAndTheBillTotal() {
        val vm = open()
        val key = vm.addSumLine("45*2")
        vm.setTotal("50+50")

        val s = vm.state.value
        assertEquals(9_000L, s.amountOf(s.lines.first { it.key == key }))
        assertEquals(9_000L, s.itemsTotal)
        assertEquals(10_000L, s.total)
        assertEquals(1_000L, s.difference)
        assertNull(s.amountError(s.lines.first { it.key == key }))
    }

    @Test
    fun committingReplacesASumByItsResult() {
        val vm = open()
        val key = vm.addSumLine("45*2")
        vm.setTotal("50+50")

        vm.commitAmount(key)
        vm.commitTotal()

        assertEquals("90", vm.state.value.lines.first { it.key == key }.amountText)
        assertEquals("100", vm.state.value.totalText)
    }

    @Test
    fun plainMessagesStayShortAndSumProblemsUseTheWarning() {
        val vm = open()
        val key = vm.addSumLine("")
        fun error(text: String): String? {
            vm.setAmount(key, text)
            val s = vm.state.value
            return s.amountError(s.lines.first { it.key == key })
        }
        assertEquals("Required", error(""))
        assertEquals("Must be > 0", error("0"))
        assertEquals("Too many decimals", error("1.234"))
        assertEquals("Finish the sum, for example 150+50", error("45+"))
        assertEquals("Can't divide by zero", error("5/0"))
    }

    @Test
    fun anUnfinishedSumBlocksApprove() {
        val vm = open()
        vm.addSumLine("45+")

        vm.approve()

        assertTrue(vm.state.value.showProblems)
        assertEquals(BillStatus.DRAFT, runBlocking { bills.get(billId)!!.status })
    }

    @Test
    fun approveStoresTheSumResult() {
        val vm = open()
        vm.addSumLine("45*2")

        runBlocking {
            vm.approve()
            withTimeout(10_000) { vm.done.first() }
        }

        val amounts = runBlocking { repos.transactions().observeAll().first().map { it.amount } }
        assertEquals(listOf(9_000L), amounts)
    }
}
