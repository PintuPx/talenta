package com.homebudget.app.ui.shopping

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.domain.shopping.ShoppingRules
import com.homebudget.app.domain.shopping.TimingLabel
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
import java.time.LocalDate
import javax.inject.Inject

data class ShoppingRow(
    val uid: String,
    val name: String,
    /** "2 L, Dairy" parts joined; empty when there is neither a quantity nor a category. */
    val details: String,
    /** Null: no category, the basket is shown. */
    val iconKey: String?,
    val colorArgb: Long?,
    val priority: ShoppingPriority,
    val timing: TimingLabel?,
    val selected: Boolean,
)

data class ShoppingListUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val rows: List<ShoppingRow> = emptyList(),
    val query: String = "",
    /** Null = All. */
    val filter: ShoppingPriority? = null,
    val total: Int = 0,
    val selected: Set<String> = emptySet(),
) {
    val filtering: Boolean get() = query.isNotBlank() || filter != null
    val countText: String
        get() = if (filtering) "${rows.size} of ${items(total)}" else items(total)

    private fun items(n: Int) = if (n == 1) "1 item" else "$n items"
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ShoppingListViewModel @Inject constructor(
    private val shopping: ShoppingRepository,
    categories: CategoryRepository,
    todayProvider: TodayProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** The text in the search box: Compose state, set with each key press and never taken from the results. */
    var searchText by mutableStateOf(savedStateHandle.get<String>(QUERY_KEY) ?: "")
        private set

    private val query = savedStateHandle.getStateFlow(QUERY_KEY, "")
    private val filter = savedStateHandle.getStateFlow(FILTER_KEY, "")
    private val selected = savedStateHandle.getStateFlow(SELECTED_KEY, ArrayList<String>())
    private val retry = MutableStateFlow(0)

    val state: StateFlow<ShoppingListUiState> = retry.flatMapLatest {
        combine(
            combine(shopping.observeList(), categories.observeCategories(), todayProvider.today, ::Triple),
            query,
            filter,
            selected,
        ) { (entries, cats, today), q, f, sel -> build(entries, cats, today, q, f, sel.toSet()) }
            .catch { emit(ShoppingListUiState(loading = false, error = "Could not load the shopping list")) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShoppingListUiState())

    init {
        // A ticked item that disappears is unticked for good, so an Undo brings it back unticked. Starts again with
        // Try again, because a failed read ends the flow.
        viewModelScope.launch {
            retry.flatMapLatest { shopping.observeList().catch { } }.collect { entries ->
                val present = entries.mapTo(HashSet()) { it.uid }
                val kept = selected.value.filter { it in present }
                if (kept.size != selected.value.size) savedStateHandle[SELECTED_KEY] = ArrayList(kept)
            }
        }
    }

    private fun build(
        entries: List<ShoppingEntry>,
        categories: List<Category>,
        today: LocalDate,
        q: String,
        f: String,
        sel: Set<String>,
    ): ShoppingListUiState {
        val priority = ShoppingPriority.entries.firstOrNull { it.name == f }
        val byId = categories.associateBy { it.id }
        val needle = q.trim()
        val present = sel.intersect(entries.mapTo(HashSet()) { it.uid })
        val rows = entries
            .filter { (priority == null || it.priority == priority) && it.name.contains(needle, ignoreCase = true) }
            .map { e ->
                val category = e.groupId?.let { byId[it] }
                val quantity = e.quantityMilli?.let { LineQuantity.label(it, e.unit?.name) }
                ShoppingRow(
                    uid = e.uid,
                    name = e.name,
                    details = listOfNotNull(quantity, category?.name).joinToString(" · "),
                    iconKey = category?.iconKey,
                    colorArgb = category?.colorArgb,
                    priority = e.priority,
                    timing = ShoppingRules.timingLabel(e.buyBy, today),
                    selected = e.uid in present,
                )
            }
        return ShoppingListUiState(
            loading = false,
            rows = rows,
            query = q,
            filter = priority,
            total = entries.size,
            selected = present,
        )
    }

    fun setQuery(text: String) {
        searchText = text.take(80)
        savedStateHandle[QUERY_KEY] = searchText
    }

    fun setFilter(priority: ShoppingPriority?) {
        savedStateHandle[FILTER_KEY] = priority?.name.orEmpty()
    }

    fun clearFilters() {
        setQuery("")
        setFilter(null)
    }

    fun toggle(uid: String) {
        val current = selected.value
        savedStateHandle[SELECTED_KEY] = ArrayList(if (uid in current) current - uid else current + uid)
    }

    fun tryAgain() = retry.update { it + 1 }

    private companion object {
        const val QUERY_KEY = "shopping_query"
        const val FILTER_KEY = "shopping_filter"
        const val SELECTED_KEY = "shopping_selected"
    }
}
