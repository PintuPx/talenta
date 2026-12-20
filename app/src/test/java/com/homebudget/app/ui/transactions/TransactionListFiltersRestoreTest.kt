package com.homebudget.app.ui.transactions

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.TransactionSort
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

/** The Transactions filter choices come back from the saved state. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TransactionListFiltersRestoreTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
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

    private fun open(
        handle: SavedStateHandle = SavedStateHandle(mapOf("accountId" to 0L)),
        space: SpaceProvider = SharedSpaceProvider,
    ): TransactionListViewModel {
        val vm = viewModels.track(TransactionListViewModel(handle, repos.accounts(), repos.categories(), repos.transactions(), space))
        collectors += scope.launch { vm.state.collect { } }
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun handle() = SavedStateHandle(mapOf("accountId" to 0L))

    @Test
    fun typeAccountCategorySortAndMonthComeBack() {
        val handle = handle()
        val first = open(handle)
        first.setType(TransactionType.EXPENSE)
        first.setAccount(11)
        first.setCategory(12)
        first.setSort(TransactionSort.OLDEST)
        first.previousMonth()

        val f = open(handle).state.value.filters
        assertEquals(TransactionType.EXPENSE, f.type)
        assertEquals(11L, f.accountId)
        assertEquals(12L, f.categoryId)
        assertEquals(TransactionSort.OLDEST, f.sort)
        assertEquals(YearMonth.now().minusMonths(1), f.month)
    }

    @Test
    fun allTimeComesBack() {
        val handle = handle()
        open(handle).setAllTime(true)
        assertNull(open(handle).state.value.filters.month)
    }

    @Test
    fun clearedFiltersStayCleared() {
        val handle = handle()
        val first = open(handle)
        first.setType(TransactionType.INCOME)
        first.clearFilters()
        assertNull(open(handle).state.value.filters.type)
    }

    @Test
    fun filtersFromThePrivateSpaceAreNotRestoredIntoTheSharedSpace() {
        val handle = handle()
        val privateVm = open(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.setAccount(11)
        privateVm.setType(TransactionType.INCOME)

        val f = open(handle, FakeSpaceProvider(Space.SHARED)).state.value.filters
        assertNull(f.accountId)
        assertNull(f.type)
    }

    @Test
    fun anUnreadableSavedFilterIsIgnored() {
        val handle = SavedStateHandle(mapOf("accountId" to 0L, "transactions_filters" to "not json"))
        val f = open(handle).state.value.filters
        assertEquals(YearMonth.now(), f.month)
        assertNull(f.type)
    }

    @Test
    fun whenTheSpaceChangesWhileOpenFiltersSearchTextAndDraftAreCleared() {
        listOf(Space.PRIVATE to Space.SHARED, Space.SHARED to Space.PRIVATE).forEach { (from, to) ->
            val handle = handle()
            val space = FakeSpaceProvider(from)
            val screen = open(handle, space)
            screen.setType(TransactionType.INCOME)
            screen.setAccount(11)
            screen.setQuery("Test text")

            space.switchTo(to)

            assertEquals("", screen.searchText)
            assertEquals("", screen.query.value)
            waitFor { screen.state.value.filters == ListFilters() }
            assertNull(handle.get<String>("transactions_filters"))
            val again = open(handle, FakeSpaceProvider(from))
            assertEquals("", again.searchText)
            assertNull(again.state.value.filters.type)
            assertNull(again.state.value.filters.accountId)
        }
    }
}
