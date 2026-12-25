package com.homebudget.app.ui.history

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.EntryHistory
import com.homebudget.app.domain.history.HISTORY_PAGE_SIZE
import com.homebudget.app.domain.history.HistoryFilter
import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.domain.history.HistoryList
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.history.HistoryMember
import com.homebudget.app.domain.history.HistoryRepository
import com.homebudget.app.ui.TestViewModels
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class HistoryViewModelTest {
    private class FakeHistory : HistoryRepository {
        val list = MutableStateFlow(HistoryList(loading = false))
        val asked = mutableListOf<HistoryFilter>()
        lateinit var pages: StateFlow<Int>

        override fun observeEntity(entityType: String, entityUid: String): Flow<EntryHistory?> = flowOf(null)

        override fun observeList(filter: HistoryFilter, pages: Flow<Int>): Flow<HistoryList> {
            asked += filter
            this.pages = pages as StateFlow<Int>
            return list
        }

        override fun observeMembers(): Flow<List<HistoryMember>> = flowOf(emptyList())
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private val viewModels = TestViewModels()
    private val history = FakeHistory()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private fun TestScope.viewModel(): HistoryViewModel {
        val viewModel = viewModels.track(HistoryViewModel(history))
        backgroundScope.launch { viewModel.state.collect() }
        return viewModel
    }

    private fun rows(count: Int) = List(count) {
        AdminHistoryRow(
            id = it + 1L, entityType = "account", entityUid = "acc-$it", entryLabel = "Fake", member = "You",
            whenLabel = "", dateKey = "2026-12-23", version = 1, changes = emptyList(), marker = HistoryMarker.NORMAL,
            status = "APPROVED",
        )
    }

    @Test
    fun aFilterChangeGoesBackToOnePage() = runTest(dispatcher) {
        history.list.value = HistoryList(rows(HISTORY_PAGE_SIZE), hasMore = true, loading = false)
        val viewModel = viewModel()
        viewModel.loadMore()
        assertEquals(2, history.pages.value)

        viewModel.setKind(HistoryKind.ACCOUNT)

        assertEquals(1, history.pages.value)
        assertEquals(HistoryKind.ACCOUNT, history.asked.last().kind)
    }

    @Test
    fun loadMoreAsksForOneMorePageAndIsIgnoredWhileLoadingAndAtTheEnd() = runTest(dispatcher) {
        history.list.value = HistoryList(rows(HISTORY_PAGE_SIZE), hasMore = true, loading = false)
        val viewModel = viewModel()

        viewModel.loadMore()
        viewModel.loadMore()
        assertEquals(2, history.pages.value)

        history.list.value = HistoryList(rows(2 * HISTORY_PAGE_SIZE), hasMore = true, loading = true)
        viewModel.loadMore()
        assertEquals(2, history.pages.value)

        history.list.value = HistoryList(rows(2 * HISTORY_PAGE_SIZE), hasMore = false, loading = false)
        viewModel.loadMore()
        assertEquals(2, history.pages.value)
    }

    @Test
    fun theBadgeCountsMemberAndDatesAndClearKeepsTheKind() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.setKind(HistoryKind.BILL)
        assertEquals(0, viewModel.state.value.activeSheetFilters)

        viewModel.setSheetFilter("one", null, null)
        assertEquals(1, viewModel.state.value.activeSheetFilters)

        viewModel.setSheetFilter("one", LocalDate.of(2026, 12, 1), null)
        assertEquals(2, viewModel.state.value.activeSheetFilters)

        viewModel.clearFilters()
        assertEquals(0, viewModel.state.value.activeSheetFilters)
        assertEquals(HistoryFilter(kind = HistoryKind.BILL), viewModel.state.value.filter)
    }

    @Test
    fun aChangeOfSpaceClearsTheFiltersAndTheRows() = runTest(dispatcher) {
        history.list.value = HistoryList(rows(HISTORY_PAGE_SIZE), hasMore = true, loading = false, privateSpace = true)
        val viewModel = viewModel()
        viewModel.setKind(HistoryKind.ACCOUNT)
        viewModel.setSheetFilter("one", null, null)

        history.list.value = HistoryList(loading = true, privateSpace = false)

        assertEquals(HistoryFilter(), viewModel.state.value.filter)
        assertEquals(emptyList<AdminHistoryRow>(), viewModel.state.value.list.rows)
        assertEquals(1, history.pages.value)
    }
}
