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
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.family.ReportAllocation
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.FakeSpaceProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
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
import java.util.concurrent.atomic.AtomicInteger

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

    /**
     * How often all entries of a space were read, counted by the one query for their expense lines: Room runs the
     * query of the entries itself twice in a single read (first for the ids, then for the rows).
     */
    private val entryReads = AtomicInteger()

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
            .setQueryCallback(
                { sql, _ -> if ("FROM `expense_lines` WHERE `transaction_id` IN (" in sql) entryReads.incrementAndGet() },
                Runnable::run,
            )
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

    private fun open(
        handle: SavedStateHandle = SavedStateHandle(),
        today: TestTodayProvider? = null,
        family: ExpenseFamilyRepository = repos.expenseFamily,
        space: SpaceProvider = SharedSpaceProvider,
    ): ReportsViewModel {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r${System.nanoTime()}.preferences_pb") }
        )
        val provider = today ?: TestTodayProvider(LocalDate.now())
        val vm = viewModels.track(ReportsViewModel(
            repos.transactions(space), repos.accounts(space), repos.categories(space), PurchaseRepository(db), repos.paymentMethods(space), settings,
            noStorage, UserMessages(), family, space, handle, provider,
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

    // ---- Member order and the family filter (made-up members and amounts) ----

    @Test
    fun thePersonFilterListsMembersInMemberOrder() {
        val (asha, kabir, riya) = runBlocking {
            val family = repos.expenseFamily
            val ids = listOf(family.addPerson("Asha"), family.addPerson("Kabir"), family.addPerson("Riya"))
            family.reorderPeople(listOf(ids[2], ids[0], ids[1]))
            ids
        }
        val vm = open()
        waitFor { vm.state.value.familyPeople.size == 3 }
        assertEquals(listOf(riya, asha, kabir), vm.state.value.familyPeople.map { it.uid })
    }

    private fun rangeOfDays(from: LocalDate, endExclusive: LocalDate) =
        DateRange(from.atStartOfDay(), endExclusive.atStartOfDay())

    @Test
    fun theReportDataRangeForAMonthCoversTheSixTrendMonths() {
        assertEquals(
            rangeOfDays(LocalDate.of(2025, 8, 1), LocalDate.of(2026, 2, 1)),
            reportDataRange(ReportPeriod.MONTH, YearMonth.of(2026, 1)),
        )
        assertEquals(
            rangeOfDays(LocalDate.of(2026, 7, 1), LocalDate.of(2027, 1, 1)),
            reportDataRange(ReportPeriod.MONTH, YearMonth.of(2026, 12)),
        )
        // A leap year February ends on 1 March, so 29 February is inside.
        assertEquals(
            rangeOfDays(LocalDate.of(2027, 9, 1), LocalDate.of(2028, 3, 1)),
            reportDataRange(ReportPeriod.MONTH, YearMonth.of(2028, 2)),
        )
    }

    @Test
    fun theReportDataRangeForAYearCoversTheYearBefore() {
        assertEquals(
            rangeOfDays(LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1)),
            reportDataRange(ReportPeriod.YEAR, YearMonth.of(2026, 5)),
        )
        assertEquals(
            rangeOfDays(LocalDate.of(2027, 1, 1), LocalDate.of(2029, 1, 1)),
            reportDataRange(ReportPeriod.YEAR, YearMonth.of(2028, 12)),
        )
    }

    private class Spending(val asha: String, val kabir: String, val tag: String, val account: Long, val groups: List<Long>)

    /** Asha and Kabir, a tag holding Asha, one account and two expense main groups. */
    private fun spendingSetUp(): Spending = runBlocking {
        val family = repos.expenseFamily
        val asha = family.addPerson("Asha")
        val kabir = family.addPerson("Kabir")
        val tag = family.addTag("Fam")
        family.setTagMember(tag, asha, true)
        val account = repos.accounts().observeAccounts().first().first().id
        val groups = repos.categories().observeCategories().first()
            .filter { it.kind == CategoryKind.EXPENSE && it.parentId == null }.map { it.id }
        Spending(asha, kabir, tag, account, groups.take(2))
    }

    private fun Spending.spend(amount: Long, on: LocalDate, shared: Boolean = true) = runBlocking {
        repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = amount, accountId = account, categoryId = groups[0],
                occurredAt = on.atTime(9, 0),
            ),
            memberUids = if (shared) setOf(asha, kabir) else emptySet(),
        )
    }

    private fun nov20() = TestTodayProvider(LocalDate.of(2026, 11, 20))

    @Test
    fun comparisonAndTrendWithAFilterByMonthAndByYear() {
        val s = spendingSetUp()
        s.spend(600, LocalDate.of(2025, 12, 10)) // Asha 300
        s.spend(998, LocalDate.of(2026, 5, 10)) // Asha 499, before the month view's trend
        s.spend(400, LocalDate.of(2026, 6, 10)) // Asha 200
        s.spend(2_000, LocalDate.of(2026, 10, 10)) // Asha 1000
        s.spend(1_001, LocalDate.of(2026, 11, 10)) // Asha 501
        s.spend(70, LocalDate.of(2026, 10, 11), shared = false)
        s.spend(80, LocalDate.of(2026, 11, 11), shared = false)
        val vm = open(today = nov20())
        fun trend() = vm.state.value.trend.map { it.expense }

        for (filter in listOf(FamilyReportFilter.Person(s.asha), FamilyReportFilter.Tag(s.tag))) {
            vm.setPeriod(ReportPeriod.MONTH)
            vm.setFamilyFilter(filter)
            waitFor { vm.state.value.selection.familyFilter == filter && vm.state.value.selection.period == ReportPeriod.MONTH }
            assertEquals(501L, vm.state.value.summary.netExpense)
            assertEquals(1_000L, vm.state.value.previousExpense)
            assertEquals(listOf(200L, 0L, 0L, 0L, 1_000L, 501L), trend())
            assertEquals(567L, vm.state.value.averageMonthlyExpense)
            assertEquals(listOf(501L), vm.state.value.breakdown.map { it.amount })

            vm.setPeriod(ReportPeriod.YEAR)
            waitFor { vm.state.value.selection.period == ReportPeriod.YEAR }
            assertEquals(2_200L, vm.state.value.summary.netExpense)
            assertEquals(300L, vm.state.value.previousExpense)
            assertEquals(listOf(0L, 0L, 0L, 0L, 499L, 200L, 0L, 0L, 0L, 1_000L, 501L, 0L), trend())
            assertEquals(550L, vm.state.value.averageMonthlyExpense)
        }

        vm.setPeriod(ReportPeriod.MONTH)
        vm.setFamilyFilter(FamilyReportFilter.Unassigned)
        waitFor {
            vm.state.value.selection.familyFilter == FamilyReportFilter.Unassigned &&
                vm.state.value.selection.period == ReportPeriod.MONTH
        }
        assertEquals(80L, vm.state.value.summary.netExpense)
        assertEquals(70L, vm.state.value.previousExpense)
        assertEquals(listOf(0L, 0L, 0L, 0L, 70L, 80L), trend())
        assertEquals(75L, vm.state.value.averageMonthlyExpense)
    }

    /** Counts the share queries started; while [gate] is set, a query started then gives nothing until it opens. */
    private class CountingFamily(private val real: ExpenseFamilyRepository) : ExpenseFamilyRepository by real {
        @Volatile var starts = 0
        @Volatile var gate: CompletableDeferred<Unit>? = null

        override fun observeReportAllocations(
            filter: FamilyReportFilter,
            privateSpace: Boolean,
            range: DateRange,
        ): Flow<List<ReportAllocation>> {
            starts++
            val held = gate
            return real.observeReportAllocations(filter, privateSpace, range).onStart { held?.await() }
        }
    }

    @Test
    fun theShareQueryRestartsOnlyForTheFilterTheRangeOrTheEntries() {
        val s = spendingSetUp()
        s.spend(1_001, LocalDate.of(2026, 11, 10))
        val family = CountingFamily(repos.expenseFamily)
        val vm = open(today = nov20(), family = family)

        // Without a filter the shares are never asked for.
        s.spend(200, LocalDate.of(2026, 11, 11))
        waitFor { vm.state.value.summary.netExpense == 1_201L }
        vm.previous()
        waitFor { vm.state.value.selection.month == YearMonth.of(2026, 10) }
        vm.next()
        waitFor { vm.state.value.selection.month == YearMonth.of(2026, 11) }
        assertEquals(0, family.starts)

        vm.setFamilyFilter(FamilyReportFilter.Person(s.asha))
        waitFor { vm.state.value.summary.netExpense == 601L } // 501 + 100
        assertEquals(1, family.starts)

        vm.setItemQuery("x")
        waitFor { vm.state.value.selection.itemQuery == "x" }
        vm.drillInto(s.groups[0])
        waitFor { vm.state.value.selection.drillMainGroupId == s.groups[0] }
        vm.selectTrend(1)
        waitFor { vm.state.value.selection.trendSelected == 1 }
        runBlocking {
            repos.accounts().save(Account(name = "Fake Fund", type = AccountType.INVESTMENT))
            val group = repos.categories().observeCategories().first().first { it.id == s.groups[1] }
            repos.categories().save(group.copy(name = "Fake Group"))
        }
        waitFor { vm.state.value.investmentAccountCount == 1 }
        Thread.sleep(500)
        assertEquals(1, family.starts)

        s.spend(400, LocalDate.of(2026, 11, 12))
        waitFor { vm.state.value.summary.netExpense == 801L }
        assertEquals(2, family.starts)

        vm.previous()
        waitFor { vm.state.value.selection.month == YearMonth.of(2026, 10) }
        assertEquals(3, family.starts)

        vm.setPeriod(ReportPeriod.YEAR)
        waitFor { vm.state.value.selection.period == ReportPeriod.YEAR }
        assertEquals(4, family.starts)

        vm.setFamilyFilter(FamilyReportFilter.Unassigned)
        waitFor { vm.state.value.selection.familyFilter == FamilyReportFilter.Unassigned }
        assertEquals(5, family.starts)

        vm.setFamilyFilter(FamilyReportFilter.None)
        waitFor { vm.state.value.selection.familyFilter == FamilyReportFilter.None }
        assertEquals(5, family.starts)
    }

    /** Group and amount of each line of a report: enough to tell an entry's old version from its new one. */
    private fun ReportsUiState.lines() = breakdown.map { it.categoryId to it.amount }

    /**
     * With a person filter, changes an entry's amount and group together and returns every report emitted from
     * the change on. A report mixing the changed entry with its old share would show the new group with 501.
     */
    private fun reportsWhileAnEntryChanges(holdShares: Boolean) {
        val s = spendingSetUp()
        s.spend(1_001, LocalDate.of(2026, 11, 10))
        val family = CountingFamily(repos.expenseFamily)
        val vm = open(today = nov20(), family = family)
        vm.setFamilyFilter(FamilyReportFilter.Person(s.asha))
        val before = listOf<Pair<Long?, Long>>(s.groups[0] to 501L)
        val after = listOf<Pair<Long?, Long>>(s.groups[1] to 1_501L)
        waitFor { vm.state.value.selection.familyFilter != FamilyReportFilter.None }
        assertEquals(before, vm.state.value.lines())

        val seen = java.util.concurrent.CopyOnWriteArrayList<ReportsUiState>()
        collectors += scope.launch { vm.state.collect { seen += it } }
        val gate = if (holdShares) CompletableDeferred<Unit>() else null
        family.gate = gate
        runBlocking {
            val saved = repos.transactions().observeAll().first().single()
            repos.transactions().save(
                saved.copy(amount = 3_001, categoryId = s.groups[1]),
                memberUids = setOf(s.asha, s.kabir),
            )
        }
        if (gate != null) {
            // The changed entry is here, its share is not: the old report stays as a whole.
            waitFor { family.starts == 2 }
            Thread.sleep(500)
            assertEquals(before, vm.state.value.lines())
            gate.complete(Unit)
        }
        waitFor { vm.state.value.lines() == after }

        seen.forEach { report ->
            val lines = report.lines()
            assertTrue("mixed report: $lines", lines == before || lines == after)
        }
    }

    @Test
    fun noReportMixesAChangedAmountWithItsOldShare() = reportsWhileAnEntryChanges(holdShares = false)

    @Test
    fun theOldReportStaysWhileTheSharesOfAChangedEntryAreStillBeingRead() = reportsWhileAnEntryChanges(holdShares = true)

    @Test
    fun aMonthChangeNeverShowsTotalsMadeFromAnotherMonthsShares() {
        val s = spendingSetUp()
        s.spend(2_000, LocalDate.of(2026, 10, 10))
        s.spend(1_001, LocalDate.of(2026, 11, 10))
        val family = CountingFamily(repos.expenseFamily)
        val vm = open(today = nov20(), family = family)
        vm.setFamilyFilter(FamilyReportFilter.Person(s.asha))
        waitFor { vm.state.value.summary.netExpense == 501L }

        val seen = java.util.concurrent.CopyOnWriteArrayList<ReportsUiState>()
        collectors += scope.launch { vm.state.collect { seen += it } }
        val gate = CompletableDeferred<Unit>()
        family.gate = gate
        vm.previous()
        waitFor { family.starts == 2 }
        Thread.sleep(500)
        assertEquals(YearMonth.of(2026, 11), vm.state.value.selection.month)
        assertEquals(501L, vm.state.value.summary.netExpense)

        gate.complete(Unit)
        waitFor { vm.state.value.selection.month == YearMonth.of(2026, 10) }
        assertEquals(1_000L, vm.state.value.summary.netExpense)
        seen.forEach { report ->
            val expected = if (report.selection.month == YearMonth.of(2026, 10)) 1_000L else 501L
            assertEquals(expected, report.summary.netExpense)
        }
    }

    // ---- Reads of all entries, and switching space with a filter ----

    /** The reads of all entries made by [change], waiting for [done] and a moment more. */
    private fun entryReadsFor(change: () -> Unit, done: () -> Boolean): Int {
        val before = entryReads.get()
        change()
        waitFor(done)
        Thread.sleep(500)
        return entryReads.get() - before
    }

    /** A November report filtered to Asha, whose part of the only entry is 501. */
    private fun openFiltered(s: Spending): ReportsViewModel {
        s.spend(1_001, LocalDate.of(2026, 11, 10))
        val vm = open(today = nov20())
        vm.setFamilyFilter(FamilyReportFilter.Person(s.asha))
        waitFor { vm.state.value.summary.netExpense == 501L }
        Thread.sleep(500)
        // The counter does see the read.
        assertTrue(entryReads.get() > 0)
        return vm
    }

    @Test
    fun changingTheMonthWithAFilterDoesNotReadAllEntriesAgain() {
        val vm = openFiltered(spendingSetUp())
        assertEquals(0, entryReadsFor({ vm.previous() }) { vm.state.value.selection.month == YearMonth.of(2026, 10) })
        assertEquals(0, entryReadsFor({ vm.next() }) { vm.state.value.summary.netExpense == 501L })
    }

    @Test
    fun changingTheFilterDoesNotReadAllEntriesAgain() {
        val s = spendingSetUp()
        val vm = openFiltered(s)
        for (filter in listOf(
            FamilyReportFilter.Tag(s.tag),
            FamilyReportFilter.Unassigned,
            FamilyReportFilter.None,
            FamilyReportFilter.Person(s.kabir),
        )) {
            assertEquals(0, entryReadsFor({ vm.setFamilyFilter(filter) }) { vm.state.value.selection.familyFilter == filter })
        }
    }

    @Test
    fun changingThePeriodWithAFilterDoesNotReadAllEntriesAgain() {
        val vm = openFiltered(spendingSetUp())
        for (period in listOf(ReportPeriod.YEAR, ReportPeriod.MONTH)) {
            assertEquals(0, entryReadsFor({ vm.setPeriod(period) }) { vm.state.value.selection.period == period })
        }
    }

    @Test
    fun aSavedEntryReadsAllEntriesOnce() {
        val s = spendingSetUp()
        val vm = openFiltered(s)
        assertEquals(
            1,
            entryReadsFor({ s.spend(400, LocalDate.of(2026, 11, 12)) }) { vm.state.value.summary.netExpense == 701L },
        )
        vm.setFamilyFilter(FamilyReportFilter.None)
        waitFor { vm.state.value.summary.netExpense == 1_401L }
        assertEquals(
            1,
            entryReadsFor({ s.spend(100, LocalDate.of(2026, 11, 13)) }) { vm.state.value.summary.netExpense == 1_501L },
        )
    }

    /** Proves the counter: with a second reader of all entries it says two. */
    @Test
    fun aSecondReaderOfAllEntriesIsCounted() {
        val s = spendingSetUp()
        val vm = openFiltered(s)
        collectors += scope.launch { repos.transactions().observeAllInSpace(Space.SHARED).collect { } }
        Thread.sleep(500)
        assertEquals(
            2,
            entryReadsFor({ s.spend(400, LocalDate.of(2026, 11, 12)) }) { vm.state.value.summary.netExpense == 701L },
        )
    }

    @Test
    fun switchingSpaceWithAFilterNeverShowsTheOtherSpacesShares() {
        val s = spendingSetUp()
        s.spend(1_001, LocalDate.of(2026, 11, 10)) // Asha 501
        val space = FakeSpaceProvider(Space.PRIVATE)
        runBlocking {
            val identity = object : IdentityProvider {
                override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
            }
            val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
            val account = AccountRepository(db, clock, writer, space, repos.defaultAccounts)
                .save(Account(name = "Fake Private Cash", type = AccountType.CASH))
            TransactionRepository(db, clock, writer, RoomExpenseFamilyRepository(db, clock, writer), space).save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 3_000, accountId = account, categoryId = s.groups[0],
                    occurredAt = LocalDate.of(2026, 11, 11).atTime(9, 0),
                ),
                memberUids = setOf(s.asha, s.kabir), // Asha 1500
            )
        }
        space.switchTo(Space.SHARED)
        val vm = open(today = nov20(), space = space)
        val seen = java.util.concurrent.CopyOnWriteArrayList<ReportsUiState>()
        collectors += scope.launch { vm.state.collect { seen += it } }
        val filter = FamilyReportFilter.Person(s.asha)
        fun shows(chosen: FamilyReportFilter, amount: Long) = waitFor {
            vm.state.value.selection.familyFilter == chosen && vm.state.value.summary.netExpense == amount
        }

        vm.setFamilyFilter(filter)
        shows(filter, 501)
        space.switchTo(Space.PRIVATE)
        shows(FamilyReportFilter.None, 3_000)
        vm.setFamilyFilter(filter)
        shows(filter, 1_500)
        space.switchTo(Space.SHARED)
        shows(FamilyReportFilter.None, 1_001)
        vm.setFamilyFilter(filter)
        shows(filter, 501)

        seen.filter { !it.loading }.forEach { report ->
            val allowed = if (report.selection.familyFilter == filter) listOf(501L, 1_500L) else listOf(1_001L, 3_000L)
            assertTrue("mixed report: ${report.summary.netExpense}", report.summary.netExpense in allowed)
        }
    }
}
