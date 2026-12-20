package com.homebudget.app.ui.reports

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** The item search box shows what was typed at once; the item list follows after typing settles. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ReportsViewModelTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val collectors = mutableListOf<Job>()

    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private val noStorage = object : BackupStorage {
        override suspend fun write(target: String, bytes: ByteArray) {}
        override suspend fun read(source: String): ByteArray = ByteArray(0)
        override suspend fun delete(target: String) {}
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        collectors.forEach { it.cancel() }
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle(), today: TestTodayProvider? = null): ReportsViewModel {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r${System.nanoTime()}.preferences_pb") }
        )
        val provider = today ?: TestTodayProvider(LocalDate.now())
        val vm = viewModels.track(ReportsViewModel(
            repos.transactions(), repos.accounts(), repos.categories(), PurchaseRepository(db), settings,
            noStorage, UserMessages(), repos.expenseFamily, SharedSpaceProvider, handle, provider,
        ))
        collectors += scope.launch { vm.state.collect { } }
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    /** Two approved bills with made-up items: "Tomato" and "Onion". */
    private fun seedItems() = runBlocking {
        val bills = BillRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noOcr, repos.writer, repos.expenseFamily)
        val cash = repos.accounts().observeAccounts().first().first().id
        val cat = repos.categories().observeCategories().first().first { it.kind == CategoryKind.EXPENSE }.id
        val date = LocalDateTime.of(2026, 11, 18, 19, 5)
        val id = bills.createDraft(null, cash)
        bills.approve(
            bills.get(id)!!.copy(merchant = "Test Mart", billDate = date),
            listOf(
                BillItem(position = 0, description = "Tomato", amount = 3_000, categoryId = cat),
                BillItem(position = 1, description = "Onion", amount = 2_000, categoryId = cat),
            ),
        )
    }

    @Test
    fun theItemBoxShowsEveryLetterAtOnce() {
        val vm = open()
        val shown = mutableListOf<String>()
        for (text in listOf("S", "Su", "Sug")) {
            vm.setItemQuery(text)
            shown += vm.itemSearchText
        }
        assertEquals(listOf("S", "Su", "Sug"), shown)
    }

    @Test
    fun theItemListFiltersAfterTheTypingPause() {
        seedItems()
        val vm = open()
        waitFor { vm.state.value.items.size == 2 }

        vm.setItemQuery("tom")
        waitFor { vm.state.value.items.map { it.label } == listOf("Tomato") }
        assertEquals("tom", vm.itemSearchText)

        vm.setItemQuery("")
        waitFor { vm.state.value.items.size == 2 }
        assertEquals("", vm.itemSearchText)
    }

    @Test
    fun theTextSurvivesRecreation() {
        val handle = SavedStateHandle()
        open(handle).setItemQuery("Onion")

        val again = open(handle)
        assertEquals("Onion", again.itemSearchText)
        waitFor { again.state.value.selection.itemQuery == "Onion" }
    }

    @Test
    fun theTextIsCappedAtFiftyCharacters() {
        val vm = open()
        vm.setItemQuery("x".repeat(80))
        assertEquals(50, vm.itemSearchText.length)
    }

    /** "Sugar" bought in kg, in pcs and with no quantity: three histories that share one key. */
    private fun seedSugar() = runBlocking {
        val bills = BillRepository(db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), noOcr, repos.writer, repos.expenseFamily)
        val cash = repos.accounts().observeAccounts().first().first().id
        val cat = repos.categories().observeCategories().first().first { it.kind == CategoryKind.EXPENSE }.id
        fun bill(day: Int, shop: String, item: BillItem) = runBlocking {
            val id = bills.createDraft(null, cash)
            bills.approve(bills.get(id)!!.copy(merchant = shop, billDate = LocalDateTime.of(2026, 11, day, 19, 5)), listOf(item))
        }
        bill(10, "Fresh Mart", BillItem(position = 0, description = "Sugar", amount = 9_600, categoryId = cat, quantityMilli = 2_000, unit = "KG"))
        bill(12, "Fresh Mart", BillItem(position = 0, description = "Sugar", amount = 9_000, categoryId = cat, quantityMilli = 2_000, unit = "KG"))
        bill(14, "Corner Shop", BillItem(position = 0, description = "Sugar", amount = 3_000, categoryId = cat, quantityMilli = 3_000, unit = "PCS"))
        bill(16, "Corner Shop", BillItem(position = 0, description = "Sugar", amount = 5_000, categoryId = cat))
    }

    @Test
    fun anItemIsSelectedByKeyAndUnit() {
        seedSugar()
        val vm = open()
        waitFor { vm.state.value.items.size == 3 }

        vm.selectItem("sugar", "PCS")
        waitFor { vm.state.value.selectedItem?.unit?.name == "PCS" }
        assertEquals(1_000L, vm.state.value.selectedItem!!.latest)

        vm.selectItem("sugar", "KG")
        waitFor { vm.state.value.selectedItem?.unit?.name == "KG" }
        // 9,600 for 2 kg and 9,000 for 2 kg: per kg 4,800 and 4,500; the line in pcs is not mixed in.
        assertEquals(listOf(4_800L, 4_500L), vm.state.value.selectedItem!!.points.map { it.price })

        vm.selectItem("sugar", null)
        waitFor { vm.state.value.selectedItem != null && vm.state.value.selectedItem!!.unit == null }
        assertEquals(5_000L, vm.state.value.selectedItem!!.latest)

        vm.selectItem(null)
        waitFor { vm.state.value.selectedItem == null }
    }

    @Test
    fun theSelectionSurvivesRecreationWithItsUnit() {
        seedSugar()
        val handle = SavedStateHandle()
        val vm = open(handle)
        waitFor { vm.state.value.items.size == 3 }
        vm.selectItem("sugar", "PCS")

        val again = open(handle)
        waitFor { again.state.value.selectedItem?.unit?.name == "PCS" }
    }

    @Test
    fun anOlderSavedKeyAloneSelectsTheNoUnitHistory() {
        seedSugar()
        val vm = open(SavedStateHandle(mapOf("reports_item_selected" to "sugar")))
        waitFor { vm.state.value.selectedItem != null }
        assertEquals(null, vm.state.value.selectedItem!!.unit)
    }

    @Test
    fun anOlderSavedKeyAloneSelectsTheFirstMatchWhenThereIsNoNoUnitHistory() {
        val histories = com.homebudget.app.domain.report.PriceHistory.build(
            listOf(
                com.homebudget.app.domain.report.PurchasedLine("Sugar", 9_600, java.time.LocalDate.of(2026, 11, 10), "A", 2_000, "KG"),
                com.homebudget.app.domain.report.PurchasedLine("Sugar", 3_000, java.time.LocalDate.of(2026, 11, 14), "B", 3_000, "PCS"),
            ),
        )
        assertEquals(histories.first(), histories.findSelected("sugar", null))
        assertEquals(null, histories.findSelected("sugar", "PACK"))
        assertEquals(null, histories.findSelected("rice", null))
    }

    @Test
    fun theSavedSelectionEncodesKeyAndUnit() {
        assertEquals("sugar" to null, decodeSelectedItem(encodeSelectedItem("sugar", null)))
        assertEquals("sugar" to "KG", decodeSelectedItem(encodeSelectedItem("sugar", "KG")))
        assertEquals(null to null, decodeSelectedItem(null))
        assertEquals(null to null, decodeSelectedItem(""))
    }

    @Test
    fun aPurchaseOpensItsBillOrItsExpense() {
        val opened = mutableListOf<String>()
        openPurchase(com.homebudget.app.domain.report.PurchaseSource.Bill(7), { opened += "bill $it" }, { opened += "expense $it" })
        openPurchase(com.homebudget.app.domain.report.PurchaseSource.Expense(9), { opened += "bill $it" }, { opened += "expense $it" })
        openPurchase(null, { opened += "bill $it" }, { opened += "expense $it" })
        assertEquals(listOf("bill 7", "expense 9"), opened)
    }

    @Test
    fun selectedPointsCarryTheBillTheyCameFrom() {
        seedSugar()
        val vm = open()
        waitFor { vm.state.value.items.size == 3 }
        vm.selectItem("sugar", "KG")
        waitFor { vm.state.value.selectedItem?.unit?.name == "KG" }

        val sources = vm.state.value.selectedItem!!.points.map { it.source }
        assertTrue(sources.all { it is com.homebudget.app.domain.report.PurchaseSource.Bill })
        assertEquals(2, sources.toSet().size)
    }

    @Test
    fun theMonthComesFromTheTodayProviderAndMovesOnAcrossTheFirst() {
        val today = TestTodayProvider(LocalDate.of(2026, 11, 30))
        val vm = open(today = today)
        assertEquals(YearMonth.of(2026, 11), vm.state.value.selection.month)

        today.set(LocalDate.of(2026, 12, 1))
        waitFor { vm.state.value.selection.month == YearMonth.of(2026, 12) }
    }

    @Test
    fun aMonthPickedOnPurposeStaysPickedAcrossTheFirst() {
        val today = TestTodayProvider(LocalDate.of(2026, 11, 30))
        val vm = open(today = today)
        vm.previous()
        // The report is built on another thread: wait for October, then let a wrongly moved month show up.
        waitFor { vm.state.value.selection.month == YearMonth.of(2026, 10) }
        today.set(LocalDate.of(2026, 12, 1))
        Thread.sleep(500)
        assertEquals(YearMonth.of(2026, 10), vm.state.value.selection.month)
    }

    @Test
    fun investedIsNotFilteredByPeopleAndTheTotalsAreUnchanged() = runBlocking {
        val bank = repos.accounts().save(Account(name = "Fake Bank", type = AccountType.CASH, openingBalance = 100_000))
        val fund = repos.accounts().save(Account(name = "Fake Fund", type = AccountType.INVESTMENT))
        val at = LocalDateTime.of(2026, 11, 10, 9, 0)
        repos.transactions().save(Transaction(type = TransactionType.TRANSFER, amount = 5_000, accountId = bank, toAccountId = fund, occurredAt = at))
        val vm = open(today = TestTodayProvider(LocalDate.of(2026, 11, 20)))
        assertEquals(5_000L, vm.state.value.investedThisPeriodMinor)

        // A person nobody is shared with: the people filter leaves no spending or income, yet Invested stays.
        vm.setFamilyFilter(FamilyReportFilter.Person("made-up-person-uid"))
        waitFor { vm.state.value.selection.familyFilter != FamilyReportFilter.None && !vm.state.value.loading }
        assertEquals(5_000L, vm.state.value.investedThisPeriodMinor)
        assertEquals(0L, vm.state.value.summary.netExpense)
        assertEquals(0L, vm.state.value.summary.income)
        assertEquals(0L, vm.state.value.averageMonthlyExpense)
    }
}
