package com.homebudget.app.ui.stock

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.inventory.StockListRules
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockRow
import com.homebudget.app.domain.inventory.StockSort
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.ui.common.MAX_ITEM_NAME
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.common.label
import com.homebudget.app.ui.common.quantityText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class StockFilter(val label: String) { ALL("All"), LOW("Low stock"), OUT("Out of stock") }

internal val StockSort.label: String
    get() = when (this) {
        StockSort.STOCK_HIGH_TO_LOW -> "Stock, high to low"
        StockSort.STOCK_LOW_TO_HIGH -> "Stock, low to high"
        StockSort.NAME_A_TO_Z -> "Name, A to Z"
        StockSort.NAME_Z_TO_A -> "Name, Z to A"
        StockSort.PRIORITY -> "Priority"
    }

data class StockListRow(
    val uid: String,
    val name: String,
    val iconKey: String?,
    val colorArgb: Long?,
    val secondLine: String,
    val quantity: String,
    val status: StockStatus,
    val checkQuantity: Boolean,
    val onListUid: String?,
)

data class StockListUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val rows: List<StockListRow> = emptyList(),
    val query: String = "",
    val filter: StockFilter = StockFilter.ALL,
    val sort: StockSort = StockSort.STOCK_HIGH_TO_LOW,
    val total: Int = 0,
    /** Ignores search and chips; the row is hidden at 0. */
    val suggestions: Int = 0,
) {
    val countText: String
        get() {
            val items = if (total == 1) "1 tracked item" else "$total tracked items"
            val filtering = query.isNotBlank() || filter != StockFilter.ALL
            return if (filtering) "${rows.size} of ${if (total == 1) "1 item" else "$total items"}" else items
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StockListViewModel @Inject constructor(
    private val stock: StockRepository,
    private val shopping: ShoppingRepository,
    categories: CategoryRepository,
    private val messages: UserMessages,
    spaceProvider: SpaceProvider,
    val todayProvider: TodayProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val setStock = SetStockController(savedStateHandle, stock, shopping, messages, spaceProvider, viewModelScope)

    /** The text in the search box: Compose state, set with each key press and never taken from the results. */
    var searchText by mutableStateOf(savedStateHandle.get<String>(QUERY_KEY) ?: "")
        private set

    private val query = savedStateHandle.getStateFlow(QUERY_KEY, "")
    private val filter = savedStateHandle.getStateFlow(FILTER_KEY, StockFilter.ALL.name)
    private val sort = savedStateHandle.getStateFlow(SORT_KEY, StockSort.STOCK_HIGH_TO_LOW.name)
    private val retry = MutableStateFlow(0)

    val state: StateFlow<StockListUiState> = retry.flatMapLatest {
        combine(
            combine(stock.observeStock(), stock.observeSuggestions(), categories.observeCategories(), ::Triple),
            query,
            filter,
            sort,
        ) { (rows, suggested, cats), q, f, s ->
            build(rows, suggested.size, cats, q, StockFilter.valueOf(f), StockSort.valueOf(s))
        }.catch { emit(StockListUiState(loading = false, error = "Could not load your stock")) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StockListUiState())

    private fun build(
        rows: List<StockRow>,
        suggestions: Int,
        categories: List<Category>,
        q: String,
        filter: StockFilter,
        sort: StockSort,
    ): StockListUiState {
        val byId = categories.associateBy { it.id }
        val needle = q.trim()
        val matching = rows.filter { row ->
            row.entry.name.contains(needle, ignoreCase = true) && when (filter) {
                StockFilter.ALL -> true
                StockFilter.LOW -> row.entry.status == StockStatus.LOW
                StockFilter.OUT -> row.entry.status == StockStatus.OUT
            }
        }
        val byUid = matching.associateBy { it.entry.uid }
        val ordered = StockListRules.sorted(matching.map { it.entry }, sort).map { byUid.getValue(it.uid) }
        return StockListUiState(
            loading = false,
            rows = ordered.map { row ->
                val category = row.categoryId?.let { byId[it] }
                StockListRow(
                    uid = row.entry.uid,
                    name = row.entry.name,
                    iconKey = category?.iconKey,
                    colorArgb = category?.colorArgb,
                    secondLine = secondLine(row, sort),
                    quantity = quantityText(row),
                    status = row.entry.status,
                    checkQuantity = row.checkQuantity,
                    onListUid = row.onListUid,
                )
            },
            query = q,
            filter = filter,
            sort = sort,
            total = rows.size,
            suggestions = suggestions,
        )
    }

    private fun secondLine(row: StockRow, sort: StockSort): String {
        val priority = row.entry.priority
        if (sort == StockSort.PRIORITY && priority != null) return priority.label
        val days = row.lastsDays
        return when {
            row.entry.status == StockStatus.OUT -> "Set stock to update quantity"
            row.mayHaveRunOut -> "May have run out"
            !row.hasUse -> "Add daily use to estimate"
            row.entry.quantityMilli == null -> "Set stock to start"
            days != null -> "About ${daysText(days)} left"
            else -> "Not used regularly"
        }
    }

    fun setQuery(text: String) {
        searchText = text.take(MAX_ITEM_NAME)
        savedStateHandle[QUERY_KEY] = searchText
    }

    fun setFilter(value: StockFilter) {
        savedStateHandle[FILTER_KEY] = value.name
    }

    fun setSort(value: StockSort) {
        savedStateHandle[SORT_KEY] = value.name
    }

    fun clearFilters() {
        setQuery("")
        setFilter(StockFilter.ALL)
    }

    fun tryAgain() = retry.update { it + 1 }

    fun addToList(uid: String) {
        viewModelScope.launch {
            attempt(messages::show) {
                shopping.addStockItem(uid)
                messages.show("On the shopping list")
            }
        }
    }

    fun markOutOfStock(uid: String) {
        viewModelScope.launch { markOutOfStockWithUndo(stock, messages, uid) }
    }

    private companion object {
        const val QUERY_KEY = "stock_query"
        const val FILTER_KEY = "stock_filter"
        const val SORT_KEY = "stock_sort"
    }
}
