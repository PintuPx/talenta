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
import com.homebudget.app.domain.finance.MissedItemGroupReason
import com.homebudget.app.domain.finance.MissedItemResult
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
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
import org.junit.Assert.assertFalse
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

/** The Missed item check on Approve of a bill, and the v6 line fields carried through review. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewMissedItemTest {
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

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun open(): BillReviewViewModel {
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

    private fun groups() = runBlocking {
        db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE && it.parentId != null }.map { it.id }
    }

    private fun BillReviewViewModel.addLineIn(group: Long, amount: String, included: Boolean = true): Long {
        addLine("Item")
        val key = state.value.lines.last().key
        setCategory(key, group)
        setAmount(key, amount)
        if (!included) setIncluded(key, false)
        return key
    }

    private fun status() = runBlocking { bills.get(billId)!!.status }

    private fun approveAndWait(vm: BillReviewViewModel) = runBlocking {
        vm.approve()
        withTimeout(10_000) { vm.done.first() }
    }

    @Test
    fun shortOffersAMissedItemWithTheGroupOfTheMostLines() {
        val (a, b) = groups().take(2)
        val vm = open()
        vm.addLineIn(a, "10")
        vm.addLineIn(a, "20")
        vm.addLineIn(b, "5")
        vm.setTotal("45")

        vm.approve()

        val s = vm.state.value
        assertTrue(s.missedItemDialog)
        assertEquals(BillStatus.DRAFT, status())
        val offer = s.missedItemCheck() as MissedItemResult.Short
        assertEquals(1_000L, offer.difference)
        assertEquals(a, offer.categoryId)
        assertEquals(MissedItemGroupReason.MOST_LINES, offer.reason)
    }

    @Test
    fun shortCancelChangesNothing() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("12")
        vm.approve()

        vm.dismissMissedItem()

        assertFalse(vm.state.value.missedItemDialog)
        assertEquals(1, vm.state.value.lines.size)
        assertEquals(BillStatus.DRAFT, status())
    }

    @Test
    fun shortAddAppendsTheSystemLineAndStaysOpen() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("12.5")
        vm.approve()

        vm.addMissedItem()

        val s = vm.state.value
        assertFalse(s.missedItemDialog)
        assertEquals(BillStatus.DRAFT, status())
        assertEquals(2, s.lines.size)
        val added = s.lines.last()
        assertEquals("Missed item", added.description)
        assertEquals(250L, s.amountOf(added))
        assertEquals(a, added.categoryId)
        assertTrue(added.included)
        assertTrue(added.systemAdded)
        assertFalse(added.suggested)
        assertEquals(1_250L, s.itemsTotal)
    }

    @Test
    fun shortAddAndApproveAddsTheLineThenPostsTheBill() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("12")
        vm.approve()

        runBlocking {
            vm.addMissedItemAndApprove()
            withTimeout(10_000) { vm.done.first() }
        }

        assertEquals(BillStatus.POSTED, status())
        val items = runBlocking { bills.items(billId) }
        assertEquals(listOf("Item", "Missed item"), items.map { it.description })
        assertEquals(listOf(false, true), items.map { it.systemAdded })
        assertEquals(1_200L, runBlocking { repos.transactions().observeAll().first().sumOf { it.amount } })
    }

    @Test
    fun overOffersTheLinesTotalAndCancelChangesNothing() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "30")
        vm.setTotal("25")

        vm.approve()

        assertTrue(vm.state.value.missedItemDialog)
        assertEquals(500L, (vm.state.value.missedItemCheck() as MissedItemResult.Over).difference)
        vm.dismissMissedItem()
        assertFalse(vm.state.value.missedItemDialog)
        assertEquals("25", vm.state.value.totalText)
        assertEquals(BillStatus.DRAFT, status())
    }

    @Test
    fun overUseTheLinesTotalSetsTheTotalAndPosts() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "30")
        vm.setTotal("25")
        vm.approve()

        runBlocking {
            vm.useLinesTotal()
            withTimeout(10_000) { vm.done.first() }
        }

        assertEquals(BillStatus.POSTED, status())
        assertEquals(3_000L, runBlocking { bills.get(billId)!!.total })
    }

    @Test
    fun excludedLinesDoNotCount() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.addLineIn(a, "50", included = false)
        vm.setTotal("10")

        approveAndWait(vm)

        assertFalse(vm.state.value.missedItemDialog)
        assertEquals(BillStatus.POSTED, status())
    }

    @Test
    fun noBillTotalMeansNoCheck() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")

        approveAndWait(vm)

        assertEquals(BillStatus.POSTED, status())
    }

    @Test
    fun aPostedBillIsCheckedAgainOnReApprove() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("10")
        approveAndWait(vm)

        val again = open()
        again.setAmount(again.state.value.lines.first().key, "8")
        again.approve()

        assertTrue(again.state.value.missedItemDialog)
        assertEquals(200L, (again.state.value.missedItemCheck() as MissedItemResult.Short).difference)
    }

    @Test
    fun aRenamedOrReAmountedSystemLineStaysSystemAdded() {
        val (a) = groups()
        val vm = open()
        vm.addLineIn(a, "10")
        vm.setTotal("12")
        vm.approve()
        vm.addMissedItem()
        val key = vm.state.value.lines.last().key

        vm.setDescription(key, "Other")
        vm.setAmount(key, "3")

        assertTrue(vm.state.value.lines.last().systemAdded)
    }

    @Test
    fun quantityUnitAndSystemAddedSurviveSaveDraftAndApprove() {
        val (a) = groups()
        runBlocking {
            val bill = bills.get(billId)!!
            bills.saveDraft(
                bill,
                listOf(
                    BillItem(
                        billId = billId, position = 0, description = "Rice", amount = 1_000, categoryId = a,
                        quantityMilli = 2_500, unit = "KG", systemAdded = true,
                    ),
                ),
            )
        }
        val vm = open()
        val line = vm.state.value.lines.single()
        assertEquals(2_500L, line.quantityMilli)
        assertEquals("KG", line.unit)
        assertTrue(line.systemAdded)

        vm.saveDraft(thenClose = false)
        // The save runs in the background and Approve is ignored while it runs, so wait for it to finish.
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.state.value.saving && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse(vm.state.value.saving)
        fun assertKept() {
            val item = runBlocking { bills.items(billId) }.single()
            assertEquals(2_500L, item.quantityMilli)
            assertEquals("KG", item.unit)
            assertTrue(item.systemAdded)
        }
        assertKept()
        assertEquals(BillStatus.DRAFT, status())

        approveAndWait(vm)
        assertEquals(BillStatus.POSTED, status())
        assertKept()
    }
}
