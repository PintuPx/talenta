package com.homebudget.app.ui.reports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.EntryStamp
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.family.ExpensePerson
import com.homebudget.app.domain.family.ExpenseTag
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.family.ReportAllocation
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.export.CsvExporter
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.PeriodSummary
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.mainGroupId
import com.homebudget.app.domain.report.ItemPriceHistory
import com.homebudget.app.domain.report.MonthTotals
import com.homebudget.app.domain.report.PriceHistory
import com.homebudget.app.domain.report.Reports
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.serialization.Serializable
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.YearMonth
import javax.inject.Inject

enum class ReportPeriod { MONTH, YEAR }

data class ReportSelection(
    val period: ReportPeriod = ReportPeriod.MONTH,
    val month: YearMonth = YearMonth.now(),
    /** Main group being drilled into (its groups are shown), or null for all main groups. */
    val drillMainGroupId: Long? = null,
    val trendSelected: Int? = null,
    val itemQuery: String = "",
    val selectedItemKey: String? = null,
    /** [com.homebudget.app.domain.inventory.StockUnit] name of the selected history (two histories can share a key); null = no unit. */
    val selectedItemUnit: String? = null,
    val pricePointSelected: Int? = null,
    val familyFilter: FamilyReportFilter = FamilyReportFilter.None,
)

data class SpendShare(val categoryId: Long?, val category: Category?, val label: String, val amount: Long, val share: Float, val hasGroups: Boolean)

data class ReportsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val selection: ReportSelection = ReportSelection(),
    val range: DateRange? = null,
    val summary: PeriodSummary = PeriodSummary.ZERO,
    val savingsRate: Int? = null,
    /** Net spending in the previous period (previous month or year) for comparison. */
    val previousExpense: Long = 0,
    /** Average monthly net spending over the trend months that have any activity. */
    val averageMonthlyExpense: Long = 0,
    val trend: List<MonthTotals> = emptyList(),
    val breakdown: List<SpendShare> = emptyList(),
    val drillLabel: String? = null,
    val items: List<ItemPriceHistory> = emptyList(),
    val selectedItem: ItemPriceHistory? = null,
    val periodTransactionCount: Int = 0,
    val familyPeople: List<ExpensePerson> = emptyList(),
    val familyTags: List<ExpenseTag> = emptyList(),
    val investedThisPeriodMinor: Long = 0,
    val investmentAccountCount: Int = 0,
    /** The payment method report of the period, "Not set" last. */
    val methodLines: List<MethodLine> = emptyList(),
)

/** The date used when a caller passes no [TodayProvider] (older tests): the system date, read once. The app always injects the real one. */
private object SystemToday : TodayProvider {
    override val today: StateFlow<java.time.LocalDate> = MutableStateFlow(java.time.LocalDate.now())
    override fun tick() = Unit
}

@HiltViewModel
class ReportsViewModel @Inject constructor(
    private val transactionRepository: TransactionRepository,
    private val accountRepository: AccountRepository,
    private val categoryRepository: CategoryRepository,
    purchases: PurchaseRepository,
    private val methodRepository: PaymentMethodRepository,
    private val settings: SettingsRepository,
    private val storage: BackupStorage,
    private val messages: UserMessages,
    private val expenseFamily: ExpenseFamilyRepository,
    private val spaceProvider: SpaceProvider,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider = SystemToday,
) : ViewModel() {

    private fun thisMonth(): YearMonth = YearMonth.from(todayProvider.today.value)

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the filters, item search and picked item belong to. */
    private var openedInPrivateSpace = inPrivateSpace()

    private val selection = MutableStateFlow(
        // An item name belongs to the space it was picked in, so it is dropped in the other one.
        decodeSelectedItem(
            savedStateHandle.get<String>(ITEM_SELECTED_KEY)
                ?.takeIf { (savedStateHandle.get<Boolean>(ITEM_SELECTED_SPACE_KEY) ?: false) == openedInPrivateSpace },
        ).let { (key, unit) ->
            ReportSelection(month = thisMonth(), selectedItemKey = key, selectedItemUnit = unit)
        }.restoreFilters(
            savedStateHandle.readDraft(FILTERS_KEY, ReportFiltersDraft.serializer())
                ?.takeIf { it.privateSpace == openedInPrivateSpace },
        ),
    )

    /** True once the person moved the month (or restored a month other than today's); the screen then stays on it after midnight. */
    private var monthPicked = selection.value.month != thisMonth()

    init {
        viewModelScope.launch {
            todayProvider.today.map { YearMonth.from(it) }.distinctUntilChanged().collect { ym ->
                if (!monthPicked) selection.update { it.copy(month = ym) }
            }
        }
    }

    /** Keeps the period, month, drilled group and family share in the saved state (small, ids and text only). */
    private fun updateSelection(transform: (ReportSelection) -> ReportSelection) {
        if (dropChoicesFromOtherSpace()) return
        selection.update(transform)
        val s = selection.value
        savedStateHandle.writeDraft(
            FILTERS_KEY,
            ReportFiltersDraft.serializer(),
            ReportFiltersDraft(
                period = s.period.name,
                month = s.month.toString(),
                drillMainGroupId = s.drillMainGroupId,
                familyFilter = s.familyFilter.encode(),
                privateSpace = openedInPrivateSpace,
            ),
        )
    }

    init {
        // Saved item search text from the other space is dropped, before the search box reads it.
        val querySpace = savedStateHandle.get<Boolean>(ITEM_QUERY_SPACE_KEY) ?: false
        if (querySpace != openedInPrivateSpace && savedStateHandle.contains(ITEM_QUERY_KEY)) savedStateHandle[ITEM_QUERY_KEY] = ""
    }

    /**
     * The text shown in the item search box. Compose state, so each key press is in the box in the
     * same frame and never comes back through the report (a slow rebuild can't put an older text back).
     */
    var itemSearchText by mutableStateOf(savedStateHandle.get<String>(ITEM_QUERY_KEY) ?: "")
        private set

    /** The same text as saved state: survives process death and feeds the item search. */
    private val itemQuery: StateFlow<String> = savedStateHandle.getStateFlow(ITEM_QUERY_KEY, "")

    /** The text the item list filters on: typing settles for [SEARCH_DEBOUNCE_MS], clearing applies at once. */
    @OptIn(FlowPreview::class)
    private val itemSearchQuery = itemQuery
        .debounce { if (it.isEmpty()) 0L else SEARCH_DEBOUNCE_MS }
        .distinctUntilChanged()

    /** The selection with the settled item query; the item query is the only part that waits for typing. */
    private val effectiveSelection = combine(selection, itemSearchQuery) { sel, q -> sel.copy(itemQuery = q) }

    init {
        viewModelScope.launch { spaceProvider.current.collect { dropChoicesFromOtherSpace() } }
    }

    /** Clears filters, item search and picked item from the other space, with their saved copies; true when it did. */
    private fun dropChoicesFromOtherSpace(): Boolean {
        if (openedInPrivateSpace == inPrivateSpace()) return false
        openedInPrivateSpace = inPrivateSpace()
        itemSearchText = ""
        // Set, not removed: removing would disconnect the [itemQuery] flow.
        savedStateHandle[ITEM_QUERY_KEY] = ""
        savedStateHandle.remove<Boolean>(ITEM_QUERY_SPACE_KEY)
        savedStateHandle.remove<String>(ITEM_SELECTED_KEY)
        savedStateHandle.remove<Boolean>(ITEM_SELECTED_SPACE_KEY)
        savedStateHandle.remove<String>(FILTERS_KEY)
        selection.value = ReportSelection(month = if (monthPicked) selection.value.month else thisMonth())
        return true
    }

    private data class ReportInputs(
        val selection: ReportSelection,
        val transactions: List<Transaction>,
        val categories: List<Category>,
        val priceLines: List<com.homebudget.app.domain.report.PurchasedLine>,
        val privateSpace: Boolean,
        val accounts: List<Account> = emptyList(),
        val methods: List<PaymentMethod> = emptyList(),
    )

    /** The entries of one space, so entries kept from the other space are never used. */
    private data class SpaceEntries(val privateSpace: Boolean, val list: List<Transaction>)

    /**
     * The one read of all entries, shared by the report and the share query: a month, period or filter change
     * reads nothing again. Nothing is kept once nobody listens.
     */
    private val spaceEntries: Flow<SpaceEntries> = spaceProvider.current
        .flatMapLatest { space ->
            transactionRepository.observeAllInSpace(space).map { SpaceEntries(space == Space.PRIVATE, it) }
        }
        // A failed read travels as a value, so it reaches the error state below.
        .map { Result.success(it) }
        .catch { emit(Result.failure(it)) }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
        .map { it.getOrThrow() }

    private val baseInputs = combine(
        effectiveSelection,
        spaceEntries,
        categoryRepository.observeCategories(),
        purchases.observePurchasedLines(),
        spaceProvider.current,
    ) { sel, entries, cats, lines, space ->
        // Right after a switch the entries in hand are still the other space's: nothing is built from them.
        if (entries.privateSpace != (space == Space.PRIVATE)) null
        else ReportInputs(sel, entries.list, cats, lines, entries.privateSpace)
    }.filterNotNull()
    private val inputs = combine(
        baseInputs,
        accountRepository.observeAccounts(),
        methodRepository.observeMethods(),
    ) { input, accounts, methods ->
        input.copy(accounts = accounts, methods = methods)
    }

    /** What a share query is made for. A report is only built from shares read for its own selection. */
    private data class ShareKey(val filter: FamilyReportFilter, val privateSpace: Boolean, val range: DateRange)

    /** The shares [rows] read for [key] and [entries]. Without a family filter [key] is null and nothing is read. */
    private data class Shares(val key: ShareKey?, val entries: List<Transaction>, val rows: List<ReportAllocation>)

    private fun shareKeyOf(sel: ReportSelection, privateSpace: Boolean): ShareKey? =
        if (sel.familyFilter == FamilyReportFilter.None) null
        else ShareKey(sel.familyFilter, privateSpace, reportDataRange(sel.period, sel.month))

    /** Restarts only when the filter, the space, the range or the entries change. */
    private val shares: Flow<Shares> =
        combine(selection, spaceProvider.current) { sel, space -> shareKeyOf(sel, space == Space.PRIVATE) }
            .distinctUntilChanged()
            .flatMapLatest { key ->
                if (key == null) {
                    flowOf(Shares(null, emptyList(), emptyList()))
                } else {
                    spaceEntries.filter { it.privateSpace == key.privateSpace }
                        .map { it.list }
                        .distinctUntilChanged()
                        .flatMapLatest { entries -> sharesOf(key, entries) }
                }
            }
            .distinctUntilChanged()

    /**
     * The shares can change before the changed entries arrive. So each result is kept only if the stored entries
     * of the range, checked after it, are still the versions in [entries]; if not, the newer entries follow and
     * the shares are read for those.
     */
    private fun sharesOf(key: ShareKey, entries: List<Transaction>): Flow<Shares> {
        val space = if (key.privateSpace) Space.PRIVATE else Space.SHARED
        val inHand = entries.filter { it.occurredAt in key.range }
            .mapTo(HashSet()) { EntryStamp(it.id, it.updatedAt, it.amount) }
        return expenseFamily.observeReportAllocations(key.filter, key.privateSpace, key.range)
            .filter { transactionRepository.entryStamps(space, key.range) == inHand }
            .map { Shares(key, entries, it) }
    }

    val state: StateFlow<ReportsUiState> = combine(
        inputs,
        shares,
        expenseFamily.observeAllPeople(),
        expenseFamily.observeActiveTags(),
    ) { input, read, people, tags ->
        // The shares of this selection and these entries are not here yet: the report on screen stays.
        val key = shareKeyOf(input.selection, input.privateSpace)
        if (read.key != key || (key != null && read.entries != input.transactions)) {
            null
        } else {
            build(
                input.selection,
                input.transactions,
                input.categories,
                PriceHistory.build(input.priceLines),
                read.rows,
                people,
                tags,
                input.accounts,
                input.methods,
            )
        }
    }
        .filterNotNull()
        .catch { emit(ReportsUiState(loading = false, error = "Could not load reports")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportsUiState())

    private fun build(
        sel: ReportSelection,
        txns: List<Transaction>,
        cats: List<Category>,
        items: List<ItemPriceHistory>,
        allocations: List<ReportAllocation>,
        people: List<ExpensePerson>,
        tags: List<ExpenseTag>,
        accounts: List<Account>,
        methods: List<PaymentMethod>,
    ): ReportsUiState {
        val filteredTransactions = txns.atShares(sel.familyFilter, allocations)
        val byId = cats.associateBy { it.id }
        val rollUp: (Long?) -> Long? = { byId.mainGroupId(it) }
        val range = periodRangeOf(sel.period, sel.month)
        val investmentAccountIds = accounts
            .filter { it.type == AccountType.INVESTMENT }
            .mapTo(HashSet()) { it.id }
        val summary = FinanceRules.summarize(filteredTransactions, range)
        val previousRange = previousRangeOf(sel.period, sel.month)
        val trend = Reports.monthlyTotals(filteredTransactions, trendMonthsOf(sel.period, sel.month))
        val active = trend.filter { it.income != 0L || it.expense != 0L }

        val parents = cats.mapNotNullTo(HashSet()) { it.parentId }
        val drill = sel.drillMainGroupId?.takeIf { byId.containsKey(it) }
        val spends = if (drill == null) FinanceRules.spendingByCategory(filteredTransactions, range, rollUp)
        else Reports.spendingWithin(filteredTransactions, range, drill, rollUp)
        val total = spends.sumOf { it.amount }
        val breakdown = spends.map { s ->
            val c = s.categoryId?.let(byId::get)
            val label = when {
                c == null -> "Uncategorised"
                drill != null && c.id == drill -> "${c.name} (not in a group)"
                else -> c.name
            }
            SpendShare(s.categoryId, c, label, s.amount, if (total > 0) s.amount.toFloat() / total else 0f,
                hasGroups = drill == null && s.categoryId in parents)
        }

        val filteredItems = PriceHistory.search(items, sel.itemQuery)
        return ReportsUiState(
            loading = false,
            selection = sel.copy(drillMainGroupId = drill),
            range = range,
            summary = summary,
            savingsRate = FinanceRules.savingsRatePercent(summary.income, summary.netExpense),
            previousExpense = FinanceRules.summarize(filteredTransactions, previousRange).netExpense,
            averageMonthlyExpense = FinanceRules.averageMonthlySpending(active.map { it.expense }),
            trend = trend,
            breakdown = breakdown,
            drillLabel = drill?.let { byId[it]?.name },
            items = filteredItems,
            selectedItem = sel.selectedItemKey?.let { k -> items.findSelected(k, sel.selectedItemUnit) },
            periodTransactionCount = filteredTransactions.count { it.occurredAt in range },
            familyPeople = people,
            familyTags = tags,
            investedThisPeriodMinor = FinanceRules.investedThisPeriod(txns, investmentAccountIds, range),
            investmentAccountCount = investmentAccountIds.size,
            methodLines = toMethodLines(
                FinanceRules.spendingByMethod(filteredTransactions, range, directAccountIds(accounts)),
                methods,
                accounts,
            ),
        )
    }

    fun setPeriod(p: ReportPeriod) = updateSelection { it.copy(period = p, drillMainGroupId = null, trendSelected = null) }
    fun previous() = updateSelection {
        monthPicked = true
        it.copy(month = if (it.period == ReportPeriod.MONTH) it.month.minusMonths(1) else it.month.minusYears(1), trendSelected = null)
    }
    fun next() = updateSelection {
        monthPicked = true
        it.copy(month = if (it.period == ReportPeriod.MONTH) it.month.plusMonths(1) else it.month.plusYears(1), trendSelected = null)
    }
    fun selectTrend(i: Int) = selection.update { it.copy(trendSelected = if (it.trendSelected == i) null else i) }
    fun drillInto(mainGroupId: Long?) = updateSelection { it.copy(drillMainGroupId = mainGroupId) }
    fun setItemQuery(q: String) {
        if (dropChoicesFromOtherSpace()) return
        val capped = q.take(MAX_ITEM_QUERY)
        itemSearchText = capped
        savedStateHandle[ITEM_QUERY_KEY] = capped
        savedStateHandle[ITEM_QUERY_SPACE_KEY] = openedInPrivateSpace
    }
    /** Selects an item's history: an item is identified by its key and its unit (null = no unit). Kept as saved state. */
    fun selectItem(key: String?, unit: String? = null) {
        if (dropChoicesFromOtherSpace()) return
        if (key == null) {
            savedStateHandle.remove<String>(ITEM_SELECTED_KEY)
        } else {
            savedStateHandle[ITEM_SELECTED_KEY] = encodeSelectedItem(key, unit)
            savedStateHandle[ITEM_SELECTED_SPACE_KEY] = openedInPrivateSpace
        }
        selection.update { it.copy(selectedItemKey = key, selectedItemUnit = if (key == null) null else unit, pricePointSelected = null) }
    }
    fun selectPricePoint(i: Int) = selection.update { it.copy(pricePointSelected = i) }
    fun setFamilyFilter(filter: FamilyReportFilter) =
        updateSelection { it.copy(familyFilter = filter, drillMainGroupId = null, trendSelected = null) }

    private companion object {
        const val FILTERS_KEY = "reports_filters"
        const val ITEM_QUERY_KEY = "reports_item_query"
        const val ITEM_QUERY_SPACE_KEY = "reports_item_query_private"
        const val ITEM_SELECTED_KEY = "reports_item_selected"
        const val ITEM_SELECTED_SPACE_KEY = "reports_item_selected_private"
        const val EXPORT_SPACE_KEY = "reports_export_space"
        const val SEARCH_DEBOUNCE_MS = 250L
        const val MAX_ITEM_QUERY = 50
    }

    /** The space now, read from the settings so a Private mode change is seen at once. */
    private fun currentSpaceNow(): Space = if (settings.isPrivateModeOn) Space.PRIVATE else Space.SHARED

    /**
     * Called just before the file picker opens: notes the space the export starts in (kept in the saved
     * state, so it is still known if the app is recreated while the picker is open).
     */
    fun startCsvExport() {
        savedStateHandle[EXPORT_SPACE_KEY] = currentSpaceNow().name
    }

    /** The picker was closed without a file, or could not open ([pickerMissing]): the started export is dropped. */
    fun cancelCsvExport(pickerMissing: Boolean = false) {
        savedStateHandle.remove<String>(EXPORT_SPACE_KEY)
        if (pickerMissing) messages.show("No app was found to save the file.")
    }

    /**
     * Writes transactions as CSV to [uri]. [allTime] false = only the selected period. The file holds the
     * space the export started in; if another space is selected by now, nothing is written.
     */
    fun exportCsv(uri: String, allTime: Boolean) {
        val started = savedStateHandle.remove<String>(EXPORT_SPACE_KEY)
            ?.let { name -> Space.entries.firstOrNull { it.name == name } }
        viewModelScope.launch {
            if (started == null || started != currentSpaceNow()) {
                messages.show(EXPORT_SPACE_CHANGED)
                return@launch
            }
            val range = state.value.range
            if (!allTime && range == null) {
                // The period is not loaded yet (for example right after the app was recreated): nothing is exported.
                messages.show(EXPORT_PERIOD_NOT_READY)
                return@launch
            }
            try {
                val txns = transactionRepository.observeAllInSpace(started).first()
                    .filter { allTime || (range != null && it.occurredAt in range) }
                val accounts = accountRepository.observeAccountsInSpace(started).first().associateBy { it.id }
                val categories = categoryRepository.observeCategories().first().associateBy { it.id }
                val csv = CsvExporter.export(txns, accounts, categories, settings.settings.first().currencyCode)
                if (started != currentSpaceNow()) {
                    messages.show(EXPORT_SPACE_CHANGED)
                    return@launch
                }
                storage.write(uri, csv.toByteArray(Charsets.UTF_8))
                messages.show("Exported ${txns.size} transactions")
            } catch (e: IOException) {
                messages.show("Export failed: ${e.message ?: "could not write the file"}")
            } catch (e: SecurityException) {
                messages.show("Export failed: permission denied")
            }
        }
    }
}

private const val TREND_MONTHS = 6

/** The period on screen. */
internal fun periodRangeOf(period: ReportPeriod, month: YearMonth): DateRange = when (period) {
    ReportPeriod.MONTH -> DateRange.month(month)
    ReportPeriod.YEAR -> DateRange(
        month.withMonth(1).atDay(1).atStartOfDay(),
        month.withMonth(1).plusYears(1).atDay(1).atStartOfDay(),
    )
}

/** The period before the one on screen, for the comparison. */
internal fun previousRangeOf(period: ReportPeriod, month: YearMonth): DateRange = when (period) {
    ReportPeriod.MONTH -> periodRangeOf(period, month.minusMonths(1))
    ReportPeriod.YEAR -> periodRangeOf(period, month.minusYears(1))
}

/** The months of the trend. */
internal fun trendMonthsOf(period: ReportPeriod, month: YearMonth): List<YearMonth> = when (period) {
    ReportPeriod.MONTH -> Reports.monthsEnding(month, TREND_MONTHS)
    ReportPeriod.YEAR -> Reports.monthsOf(month.year)
}

/** Everything a report calculates from: the period, the one before it and the trend months. The end is exclusive. */
internal fun reportDataRange(period: ReportPeriod, month: YearMonth): DateRange {
    val trend = trendMonthsOf(period, month)
    return DateRange(
        minOf(previousRangeOf(period, month).start, DateRange.month(trend.first()).start),
        maxOf(periodRangeOf(period, month).endExclusive, DateRange.month(trend.last()).endExclusive),
    )
}

/** The transactions as counted under the people filter: each at its share, those without one left out. */
internal fun List<Transaction>.atShares(filter: FamilyReportFilter, allocations: List<ReportAllocation>): List<Transaction> {
    if (filter == FamilyReportFilter.None) return this
    val amounts = allocations.associate { it.transactionId to it.amount }
    return mapNotNull { transaction -> amounts[transaction.id]?.let { FinanceRules.withAmount(transaction, it) } }
}

internal const val EXPORT_SPACE_CHANGED = "Not exported: Private mode changed while the file was being chosen. Please export again."

internal const val EXPORT_PERIOD_NOT_READY = "Not exported: the report is still loading. Please try again in a moment."

private const val SELECTED_ITEM_SEPARATOR =''

/**
 * The Reports filter choices as saved state. [familyFilter] is "none", "unassigned", "person:<uid>" or
 * "tag:<uid>"; [privateSpace] is the space they were chosen in (dropped when it differs).
 */
@Serializable
internal data class ReportFiltersDraft(
    val period: String = ReportPeriod.MONTH.name,
    val month: String = "",
    val drillMainGroupId: Long? = null,
    val familyFilter: String = "none",
    val privateSpace: Boolean = false,
)

internal fun FamilyReportFilter.encode(): String = when (this) {
    FamilyReportFilter.None -> "none"
    FamilyReportFilter.Unassigned -> "unassigned"
    is FamilyReportFilter.Person -> "person:$uid"
    is FamilyReportFilter.Tag -> "tag:$uid"
}

internal fun decodeFamilyFilter(text: String): FamilyReportFilter = when {
    text == "unassigned" -> FamilyReportFilter.Unassigned
    text.startsWith("person:") && text.length > 7 -> FamilyReportFilter.Person(text.substring(7))
    text.startsWith("tag:") && text.length > 4 -> FamilyReportFilter.Tag(text.substring(4))
    else -> FamilyReportFilter.None
}

/** This selection with the saved filter choices put back; anything that cannot be read keeps the current value. */
internal fun ReportSelection.restoreFilters(draft: ReportFiltersDraft?): ReportSelection =
    if (draft == null) this else copy(
        period = ReportPeriod.entries.firstOrNull { it.name == draft.period } ?: period,
        month = runCatching { YearMonth.parse(draft.month) }.getOrDefault(month),
        drillMainGroupId = draft.drillMainGroupId,
        familyFilter = decodeFamilyFilter(draft.familyFilter),
    )

internal fun encodeSelectedItem(key: String, unit: String?): String = if (unit == null) key else key + SELECTED_ITEM_SEPARATOR + unit

/** Reads the saved selection; a value saved before units existed is a key alone (no unit). */
internal fun decodeSelectedItem(saved: String?): Pair<String?, String?> {
    if (saved.isNullOrEmpty()) return null to null
    val key = saved.substringBefore(SELECTED_ITEM_SEPARATOR)
    val unit = if (saved.contains(SELECTED_ITEM_SEPARATOR)) saved.substringAfter(SELECTED_ITEM_SEPARATOR).ifEmpty { null } else null
    return key to unit
}

/** The history with this key and unit; with no unit, the no-unit history, else the first with the key (an older saved key alone). */
internal fun List<ItemPriceHistory>.findSelected(key: String, unit: String?): ItemPriceHistory? =
    firstOrNull { it.key == key && it.unit?.name == unit } ?: if (unit == null) firstOrNull { it.key == key } else null

/** Opens the bill or the expense a purchase came from; does nothing when the source is unknown. */
fun openPurchase(source: com.homebudget.app.domain.report.PurchaseSource?, onOpenBill: (Long) -> Unit, onOpenExpense: (Long) -> Unit) {
    when (source) {
        is com.homebudget.app.domain.report.PurchaseSource.Bill -> onOpenBill(source.billId)
        is com.homebudget.app.domain.report.PurchaseSource.Expense -> onOpenExpense(source.transactionId)
        null -> Unit
    }
}
