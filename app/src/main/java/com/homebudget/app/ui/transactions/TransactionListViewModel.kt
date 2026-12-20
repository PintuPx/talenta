package com.homebudget.app.ui.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.TransactionFilter
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.TransactionSort
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.serialization.Serializable
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.PeriodSummary
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.mainGroupId
import com.homebudget.app.ui.common.TransactionRowModel
import com.homebudget.app.ui.navigation.TransactionsRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

/** User-controlled list filters. [month] == null means all time. */
data class ListFilters(
    val month: YearMonth? = YearMonth.now(),
    val type: TransactionType? = null,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val query: String = "",
    val sort: TransactionSort = TransactionSort.NEWEST,
) {
    val activeCount: Int get() = listOfNotNull(type, accountId, categoryId).size
}

/**
 * The list filter choices as saved state (the search text has its own key). [month] is "all" or ISO year-month
 * text; [privateSpace] is the space they were chosen in, and a draft from the other space is dropped.
 */
@Serializable
internal data class ListFiltersDraft(
    val month: String = "all",
    val type: String? = null,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val sort: String = TransactionSort.NEWEST.name,
    val privateSpace: Boolean = false,
)

internal fun ListFilters.toDraft(privateSpace: Boolean) = ListFiltersDraft(
    month = month?.toString() ?: "all",
    type = type?.name,
    accountId = accountId,
    categoryId = categoryId,
    sort = sort.name,
    privateSpace = privateSpace,
)

/** These filters with the saved choices put back; a value that cannot be read keeps the current one. */
internal fun ListFilters.restoreFrom(draft: ListFiltersDraft?): ListFilters =
    if (draft == null) this else copy(
        month = if (draft.month == "all") null else runCatching { YearMonth.parse(draft.month) }.getOrDefault(month),
        type = draft.type?.let { n -> TransactionType.entries.firstOrNull { it.name == n } },
        accountId = draft.accountId,
        categoryId = draft.categoryId,
        sort = TransactionSort.entries.firstOrNull { it.name == draft.sort } ?: sort,
    )

sealed interface ListItem {
    /** A day heading with that day's totals, from the rows shown under it. */
    data class Header(val date: LocalDate, val summary: PeriodSummary) : ListItem
    data class Row(val model: TransactionRowModel) : ListItem
}

data class TransactionListUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val filters: ListFilters = ListFilters(),
    val items: List<ListItem> = emptyList(),
    val count: Int = 0,
    val summary: PeriodSummary = PeriodSummary.ZERO,
    val accounts: List<Account> = emptyList(),
    val categories: List<Category> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TransactionListViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    accountRepository: AccountRepository,
    categoryRepository: CategoryRepository,
    transactionRepository: TransactionRepository,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private val initialAccount = savedStateHandle.toRoute<TransactionsRoute>().accountId.takeIf { it > 0 }

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the filters and search text belong to. */
    private var openedInPrivateSpace = inPrivateSpace()

    private val filters = MutableStateFlow(
        // Opening an account's history shows all of its transactions, not just this month.
        ListFilters(accountId = initialAccount, month = if (initialAccount != null) null else YearMonth.now())
            // After rotation or process death the chosen filters come back; ones from the other space are dropped.
            .restoreFrom(savedStateHandle.readDraft(FILTERS_KEY, ListFiltersDraft.serializer())?.takeIf { it.privateSpace == openedInPrivateSpace })
    )

    private fun updateFilters(transform: (ListFilters) -> ListFilters) {
        if (dropChoicesFromOtherSpace()) return
        filters.update(transform)
        savedStateHandle.writeDraft(FILTERS_KEY, ListFiltersDraft.serializer(), filters.value.toDraft(openedInPrivateSpace))
    }

    init {
        // Saved search text from the other space is dropped, before the search box reads it.
        val querySpace = savedStateHandle.get<Boolean>(QUERY_SPACE_KEY) ?: false
        if (querySpace != openedInPrivateSpace && savedStateHandle.contains(QUERY_KEY)) savedStateHandle[QUERY_KEY] = ""
    }

    /**
     * The text shown in the search box. Compose state, so each key press is in the box in the same
     * frame (a StateFlow collected by the screen arrives a frame later and can move the cursor), and
     * never taken from the results, so a slow search can't put an older text back.
     */
    var searchText by mutableStateOf(savedStateHandle.get<String>(QUERY_KEY) ?: "")
        private set

    /** The same text as saved state: survives process death and feeds the search. */
    val query: StateFlow<String> = savedStateHandle.getStateFlow(QUERY_KEY, "")

    /** The text the search runs on: typing settles for [SEARCH_DEBOUNCE_MS], clearing applies at once. */
    @OptIn(FlowPreview::class)
    private val searchQuery = query
        .debounce { if (it.isEmpty()) 0L else SEARCH_DEBOUNCE_MS }
        .distinctUntilChanged()

    private val results = combine(filters, searchQuery) { f, q -> f.copy(query = q) }.flatMapLatest { f ->
        transactionRepository.observeFiltered(
            TransactionFilter(
                range = f.month?.let(DateRange::month),
                type = f.type,
                accountId = f.accountId,
                categoryId = f.categoryId,
                query = f.query,
                sort = f.sort,
            )
        ).map { f to it }
    }

    val state: StateFlow<TransactionListUiState> = combine(
        accountRepository.observeAccounts(),
        categoryRepository.observeCategories(),
        results,
    ) { accounts, categories, (f, txns) ->
        val accountMap = accounts.associateBy { it.id }
        val categoryMap = categories.associateBy { it.id }
        // Under a group filter, totals and amount sorting count only an expense's lines in that group.
        // The rows themselves still show the whole transaction.
        val group = f.categoryId
        val counted = if (group == null) txns else txns.map { FinanceRules.withinGroups(it, setOf(group), categoryMap::mainGroupId) }
        val shown = if (group == null) txns else sortByCounted(txns, counted, f.sort)
        val rows = shown.map { TransactionRowModel.from(it, accountMap, categoryMap) }
        val grouped = f.sort == TransactionSort.NEWEST || f.sort == TransactionSort.OLDEST
        val items = if (grouped) {
            // Rows grouped by day once, so each header sums only its own day's rows (not every row per header).
            val byDay = counted.groupBy { it.occurredAt.toLocalDate() }
            buildList<ListItem> {
                var last: LocalDate? = null
                rows.forEach { r ->
                    val d = r.transaction.occurredAt.toLocalDate()
                    if (d != last) {
                        add(ListItem.Header(d, FinanceRules.summarize(byDay.getValue(d), DateRange.days(d, d))))
                        last = d
                    }
                    add(ListItem.Row(r))
                }
            }
        } else rows.map { ListItem.Row(it) }
        TransactionListUiState(
            loading = false,
            filters = f,
            items = items,
            count = txns.size,
            summary = FinanceRules.summarize(counted, DateRange.ALL),
            accounts = accounts,
            categories = categories,
        )
    }
        .catch { emit(TransactionListUiState(loading = false, error = "Could not load transactions")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionListUiState(filters = filters.value))

    init {
        viewModelScope.launch { spaceProvider.current.collect { dropChoicesFromOtherSpace() } }
    }

    /** Clears filters and search text chosen in the other space, with their saved copies; true when it did. */
    private fun dropChoicesFromOtherSpace(): Boolean {
        if (openedInPrivateSpace == inPrivateSpace()) return false
        openedInPrivateSpace = inPrivateSpace()
        searchText = ""
        // Set, not removed: removing would disconnect the [query] flow.
        savedStateHandle[QUERY_KEY] = ""
        savedStateHandle.remove<Boolean>(QUERY_SPACE_KEY)
        filters.value = ListFilters()
        // A screen opened for one account keeps the cleared choices, so that account is not applied again.
        savedStateHandle.writeDraft(
            FILTERS_KEY,
            ListFiltersDraft.serializer(),
            filters.value.toDraft(openedInPrivateSpace).takeIf { initialAccount != null },
        )
        return true
    }

    /** The database sorts by the full amount; this re-sorts the amount sorts by the counted one (ties: newest id). */
    private fun sortByCounted(txns: List<Transaction>, counted: List<Transaction>, sort: TransactionSort): List<Transaction> {
        if (sort != TransactionSort.LARGEST && sort != TransactionSort.SMALLEST) return txns
        val amounts = counted.associate { it.id to it.amount }
        val order = if (sort == TransactionSort.LARGEST) {
            compareByDescending<Transaction> { amounts.getValue(it.id) }
        } else {
            compareBy<Transaction> { amounts.getValue(it.id) }
        }
        return txns.sortedWith(order.thenByDescending { it.id })
    }

    fun setQuery(q: String) {
        if (dropChoicesFromOtherSpace()) return
        searchText = q
        savedStateHandle[QUERY_KEY] = q
        savedStateHandle[QUERY_SPACE_KEY] = openedInPrivateSpace
    }
    fun setType(t: TransactionType?) = updateFilters {
        // A category of the other kind would leave the list empty, so switching the type clears it.
        val kind = state.value.categories.firstOrNull { c -> c.id == it.categoryId }?.kind
        val keepCategory = when (t) {
            null -> true
            TransactionType.EXPENSE -> kind != CategoryKind.INCOME
            TransactionType.INCOME -> kind != CategoryKind.EXPENSE
            TransactionType.TRANSFER -> false
        }
        it.copy(type = t, categoryId = if (keepCategory) it.categoryId else null)
    }
    fun setAccount(id: Long?) = updateFilters { it.copy(accountId = id) }
    fun setCategory(id: Long?) = updateFilters { it.copy(categoryId = id) }
    fun setSort(s: TransactionSort) = updateFilters { it.copy(sort = s) }
    fun previousMonth() = updateFilters { it.copy(month = (it.month ?: YearMonth.now()).minusMonths(1)) }
    fun nextMonth() = updateFilters { it.copy(month = (it.month ?: YearMonth.now()).plusMonths(1)) }
    fun setAllTime(allTime: Boolean) = updateFilters { it.copy(month = if (allTime) null else YearMonth.now()) }
    fun clearFilters() {
        setQuery("")
        updateFilters { it.copy(type = null, accountId = null, categoryId = null) }
    }

    private companion object {
        const val FILTERS_KEY = "transactions_filters"
        const val QUERY_KEY = "transactions_query"
        const val QUERY_SPACE_KEY = "transactions_query_private"
        const val SEARCH_DEBOUNCE_MS = 250L
    }
}
