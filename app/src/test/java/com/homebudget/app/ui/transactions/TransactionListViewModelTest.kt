package com.homebudget.app.ui.transactions

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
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
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

/** The search box text is independent of the search results and the search waits for typing to settle. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TransactionListViewModelTest {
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
        collectors.forEach { it.cancel() }
        db.close()
        Dispatchers.resetMain()
    }

    private fun open(handle: SavedStateHandle = SavedStateHandle(mapOf("accountId" to 0L))): TransactionListViewModel {
        val transactions = TransactionRepository(db, clock, repos.writer, repos.expenseFamily, space)
        val vm = TransactionListViewModel(handle, repos.accounts(), repos.categories(), transactions)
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

    @Test
    fun theAccountFromTheRouteIsStillTheInitialFilter() {
        val vm = open(SavedStateHandle(mapOf("accountId" to 7L)))
        assertEquals(7L, vm.state.value.filters.accountId)
        assertEquals(null, vm.state.value.filters.month)
    }
}
