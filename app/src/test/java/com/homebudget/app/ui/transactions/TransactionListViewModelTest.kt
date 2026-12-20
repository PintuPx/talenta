package com.homebudget.app.ui.transactions

import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.data.repository.TransactionSort
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

/** The search box text is independent of the search results and the search waits for typing to settle. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TransactionListViewModelTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    /** Counts how often the transaction repository starts a search (it reads the space once per search). */
    private class CountingSpaceProvider : SpaceProvider {
        val reads = AtomicInteger()
        private val flow = MutableStateFlow(Space.SHARED)
        override val current: StateFlow<Space> get() { reads.incrementAndGet(); return flow }
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val space = CountingSpaceProvider()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val collectors = mutableListOf<Job>()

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
        Dispatchers.resetMain()
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle(mapOf("accountId" to 0L))): TransactionListViewModel {
        val transactions = TransactionRepository(db, clock, repos.writer, repos.expenseFamily, space)
        val vm = viewModels.track(TransactionListViewModel(handle, repos.accounts(), repos.categories(), transactions))
        collectors += scope.launch { vm.state.collect { } }
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test
    fun theBoxShowsEveryLetterAtOnce() {
        val vm = open()
        val shown = mutableListOf<String>()
        for (text in listOf("P", "Pe", "Pet")) {
            vm.setQuery(text)
            shown += vm.searchText
        }
        assertEquals(listOf("P", "Pe", "Pet"), shown)
    }

    @Test
    fun fastTypingRunsTheSearchOnceAfterTheDebounce() {
        val vm = open()
        val before = space.reads.get()
        vm.setQuery("P"); vm.setQuery("Pe"); vm.setQuery("Pet")

        waitFor { vm.state.value.filters.query == "Pet" }
        Thread.sleep(400)

        assertEquals(1, space.reads.get() - before)
        assertEquals("Pet", vm.searchText)
    }

    @Test
    fun clearResetsTheTextAndTheSearch() {
        val vm = open()
        vm.setQuery("Pet")
        waitFor { vm.state.value.filters.query == "Pet" }

        vm.setQuery("")
        assertEquals("", vm.searchText)
        waitFor { vm.state.value.filters.query == "" }

        vm.setQuery("Pet")
        waitFor { vm.state.value.filters.query == "Pet" }
        vm.clearFilters()
        assertEquals("", vm.searchText)
        waitFor { vm.state.value.filters.query == "" }
    }

    @Test
    fun theTextSurvivesRecreation() {
        val handle = SavedStateHandle(mapOf("accountId" to 0L))
        open(handle).setQuery("Pet")

        val again = open(handle)
        assertEquals("Pet", again.searchText)
        waitFor { again.state.value.filters.query == "Pet" }
    }

    private fun at(day: Int, hour: Int = 9): LocalDateTime = LocalDateTime.of(2026, 11, day, hour, 0)

    /** Day 19: spent 700 (500+200), refund 150, transfer 900. Day 20: income 3000, spent 1250. */
    private fun seedTwoDays(): Pair<Long, Long> = runBlocking {
        val cash = repos.accounts().observeAccounts().first().first().id
        val other = repos.accounts().save(Account(name = "Test savings", type = AccountType.SAVINGS))
        val expenseCat = repos.categories().observeCategories().first().first { it.kind == CategoryKind.EXPENSE }.id
        val incomeCat = repos.categories().observeCategories().first().first { it.kind == CategoryKind.INCOME }.id
        val tx = repos.transactions()
        tx.save(Transaction(type = TransactionType.EXPENSE, amount = 500_00, accountId = cash, categoryId = expenseCat, occurredAt = at(19)))
        tx.save(Transaction(type = TransactionType.EXPENSE, amount = 200_00, accountId = cash, categoryId = expenseCat, occurredAt = at(19, 11), note = "alpha"))
        tx.save(Transaction(type = TransactionType.EXPENSE, amount = 150_00, accountId = cash, categoryId = expenseCat, isRefund = true, occurredAt = at(19, 12)))
        tx.save(Transaction(type = TransactionType.TRANSFER, amount = 900_00, accountId = cash, toAccountId = other, occurredAt = at(19, 13)))
        tx.save(Transaction(type = TransactionType.INCOME, amount = 3000_00, accountId = cash, categoryId = incomeCat, occurredAt = at(20)))
        tx.save(Transaction(type = TransactionType.EXPENSE, amount = 1250_00, accountId = cash, categoryId = expenseCat, occurredAt = at(20, 11)))
        cash to expenseCat
    }

    private fun headers(vm: TransactionListViewModel) =
        vm.state.value.items.filterIsInstance<ListItem.Header>().associate { it.date to it.summary }

    @Test
    fun eachDayHeaderCarriesThatDaysTotals() {
        seedTwoDays()
        val vm = open()
        vm.setAllTime(true)
        waitFor { vm.state.value.count == 6 }

        val h = headers(vm)
        val d19 = h.getValue(LocalDate.of(2026, 11, 19))
        assertEquals(700_00L, d19.grossExpense)
        assertEquals(150_00L, d19.refunds)
        assertEquals(550_00L, d19.netExpense) // the refund reduces spent
        assertEquals(0L, d19.income) // the transfer counts nowhere
        val d20 = h.getValue(LocalDate.of(2026, 11, 20))
        assertEquals(1250_00L, d20.netExpense)
        assertEquals(3000_00L, d20.income)
        assertEquals(vm.state.value.summary.netExpense, h.values.sumOf { it.netExpense })
        assertEquals(vm.state.value.summary.income, h.values.sumOf { it.income })
    }

    @Test
    fun aFilterOrSearchOnlyCountsTheShownRows() {
        seedTwoDays()
        val vm = open()
        vm.setAllTime(true)
        vm.setType(TransactionType.EXPENSE)
        waitFor { vm.state.value.count == 4 }
        val d20 = headers(vm).getValue(LocalDate.of(2026, 11, 20))
        assertEquals(0L, d20.income)
        assertEquals(1250_00L, d20.netExpense)
        assertEquals(vm.state.value.summary.netExpense, headers(vm).values.sumOf { it.netExpense })

        vm.setType(null)
        vm.setQuery("alpha")
        waitFor { vm.state.value.count == 1 }
        val only = headers(vm)
        assertEquals(setOf(LocalDate.of(2026, 11, 19)), only.keys)
        assertEquals(200_00L, only.getValue(LocalDate.of(2026, 11, 19)).netExpense)
    }

    @Test
    fun aPrivateRowIsNotInTheSharedDayTotals() {
        val (_, cat) = seedTwoDays()
        runBlocking {
            val privateSpace = object : SpaceProvider {
                override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
            }
            val identity = object : IdentityProvider {
                override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
            }
            val writer = VersionedWriter(db, clock, identity, privateSpace, SnapshotJsonCodec(db))
            val family = RoomExpenseFamilyRepository(db, clock, writer)
            val privateAccount = AccountRepository(db, clock, writer, privateSpace, repos.defaultAccounts)
                .save(Account(name = "Test private", type = AccountType.CASH))
            TransactionRepository(db, clock, writer, family, privateSpace).save(
                Transaction(type = TransactionType.EXPENSE, amount = 999_00, accountId = privateAccount, categoryId = cat, occurredAt = at(20, 15)),
            )
        }
        val vm = open()
        vm.setAllTime(true)
        waitFor { vm.state.value.count == 6 }
        assertEquals(1250_00L, headers(vm).getValue(LocalDate.of(2026, 11, 20)).netExpense)
    }

    @Test
    fun theAccountFromTheRouteIsStillTheInitialFilter() {
        val vm = open(SavedStateHandle(mapOf("accountId" to 7L)))
        assertEquals(7L, vm.state.value.filters.accountId)
        assertEquals(null, vm.state.value.filters.month)
    }

    /** A mixed expense (Vegetables 300, Cleaning 200) and a plain Vegetables expense of 400, same day. */
    private fun seedMixedGroups(): Triple<Long, Long, Long> = runBlocking {
        val cash = repos.accounts().observeAccounts().first().first().id
        val categories = repos.categories().observeCategories().first()
        val vegetables = categories.first { it.name == "Vegetables" }
        val other = categories.first { it.kind == CategoryKind.EXPENSE && it.parentId == null && it.id != vegetables.parentId }.id
        val mixed = repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 500_00, accountId = cash, categoryId = null, occurredAt = at(19),
                lines = listOf(
                    ExpenseLine(item = "Tomato", categoryId = vegetables.id, amount = 300_00),
                    ExpenseLine(item = "Soap", categoryId = other, amount = 200_00),
                ),
            ),
        )
        val plain = repos.transactions().save(
            Transaction(type = TransactionType.EXPENSE, amount = 400_00, accountId = cash, categoryId = vegetables.id, occurredAt = at(19, 11)),
        )
        Triple(vegetables.id, mixed, plain)
    }

    private fun shownIds(vm: TransactionListViewModel) =
        vm.state.value.items.filterIsInstance<ListItem.Row>().map { it.model.transaction.id }

    @Test
    fun aGroupFilterAddsOnlyTheMatchingLinesToTheTotals() {
        val (vegetables, mixed, _) = seedMixedGroups()
        val vm = open()
        vm.setAllTime(true)
        vm.setCategory(vegetables)
        waitFor { vm.state.value.filters.categoryId == vegetables && vm.state.value.count == 2 }

        assertEquals(700_00L, vm.state.value.summary.netExpense)
        assertEquals(700_00L, headers(vm).getValue(LocalDate.of(2026, 11, 19)).netExpense)
        // The row still shows the whole expense.
        val row = vm.state.value.items.filterIsInstance<ListItem.Row>().first { it.model.transaction.id == mixed }
        assertEquals(500_00L, row.model.transaction.amount)

        val main = runBlocking { repos.categories().observeCategories().first().first { it.id == vegetables }.parentId!! }
        vm.setCategory(main)
        waitFor { vm.state.value.filters.categoryId == main }
        assertEquals(700_00L, vm.state.value.summary.netExpense)
    }

    @Test
    fun switchingTheTypeClearsACategoryOfTheOtherKind() {
        val vm = open()
        waitFor { vm.state.value.categories.isNotEmpty() }
        val expense = vm.state.value.categories.first { it.kind == CategoryKind.EXPENSE }.id
        val income = vm.state.value.categories.first { it.kind == CategoryKind.INCOME }.id
        fun categoryAfter(category: Long, type: TransactionType?): Long? {
            vm.setType(null)
            vm.setCategory(category)
            waitFor { vm.state.value.filters.categoryId == category && vm.state.value.filters.type == null }
            vm.setType(type)
            waitFor { vm.state.value.filters.type == type }
            return vm.state.value.filters.categoryId
        }

        assertEquals(expense, categoryAfter(expense, TransactionType.EXPENSE))
        assertEquals(null, categoryAfter(expense, TransactionType.INCOME))
        assertEquals(income, categoryAfter(income, TransactionType.INCOME))
        assertEquals(null, categoryAfter(income, TransactionType.EXPENSE))
        assertEquals(null, categoryAfter(expense, TransactionType.TRANSFER))
        assertEquals(income, categoryAfter(income, null))
    }

    @Test
    fun amountSortingUnderAGroupFilterUsesTheMatchingAmount() {
        val (vegetables, mixed, plain) = seedMixedGroups()
        val vm = open()
        vm.setAllTime(true)
        vm.setCategory(vegetables)
        vm.setSort(TransactionSort.LARGEST)
        waitFor { vm.state.value.filters.sort == TransactionSort.LARGEST && vm.state.value.count == 2 }
        assertEquals(listOf(plain, mixed), shownIds(vm))

        vm.setSort(TransactionSort.SMALLEST)
        waitFor { vm.state.value.filters.sort == TransactionSort.SMALLEST }
        assertEquals(listOf(mixed, plain), shownIds(vm))
    }
}
