package com.homebudget.app.ui.recurring

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.recurring.CalendarGroup
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarItem
import com.homebudget.app.domain.recurring.CalendarRanges
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.DotKind
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

/** Which part of the screen is drawn. */
enum class CalendarPhase { LOADING, ERROR, EMPTY, READY }

/** Everything the calendar screen shows (M050-15..19). */
data class CalendarUiState(
    val phase: CalendarPhase = CalendarPhase.LOADING,
    val today: LocalDate,
    val selected: LocalDate,
    val month: YearMonth,
    val view: CalendarView = CalendarView.UPCOMING,
    val heading: String = "",
    val headingSubtitle: String = "",
    val dots: Map<LocalDate, DotKind> = emptyMap(),
    val itemCounts: Map<LocalDate, Int> = emptyMap(),
    val groups: List<GroupUi> = emptyList(),
    val sheet: CycleSheetUi? = null,
) {
    /** The Today action does nothing when today and its month are already shown. */
    val todayEnabled: Boolean get() = selected != today || month != YearMonth.from(today)
}

/**
 * The repeating calendar (row 256). Browsing only reads: selecting a date, changing the month, opening groups and the
 * sheet change view state, never data (acceptance 4). The only writes are Skip and Undo skip on the cycle sheet, each
 * through [RecurringRepository]. The selected date, month, opened groups and the open sheet live in
 * [SavedStateHandle], so they survive recreation. No amounts, payees or notes are logged.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecurringCalendarViewModel @Inject constructor(
    private val recurring: RecurringRepository,
    accounts: AccountRepository,
    categories: CategoryRepository,
    family: ExpenseFamilyRepository,
    private val todayProvider: TodayProvider,
    spaceProvider: SpaceProvider,
    private val messages: UserMessages,
    private val saved: SavedStateHandle,
    navigationRequests: NavigationRequests,
) : ViewModel() {

    init {
        // The start-up snackbar's Review and the upgrade notice open the calendar on today (M050-22, D3.7), also when
        // it is already open on another date (launchSingleTop reuses it, so the arrival must move it).
        viewModelScope.launch {
            navigationRequests.requests.collect { if (it == NavigationRequest.RepeatingCalendar) goToToday() }
        }
    }

    private class Lookups(
        val accounts: Map<Long, Account>,
        val categories: Map<Long, Category>,
        val people: Map<String, String>,
    )

    private sealed interface Source {
        data object Loading : Source
        data object Failed : Source
        class Ready(val rules: List<RuleFacts>, val lookups: Lookups) : Source
    }

    private val retryTick = MutableStateFlow(0)

    private val source: StateFlow<Source> = combine(spaceProvider.current, retryTick) { space, _ -> space }
        .flatMapLatest { space ->
            val today = todayProvider.today.value
            val ready: Flow<Source> = combine(
                recurring.observeCalendar(space, today.minusYears(1), today.plusYears(2), today),
                accounts.observeAccounts(),
                categories.observeCategories(),
                family.observeAllPeople(),
            ) { rules, accs, cats, people ->
                Source.Ready(
                    rules,
                    Lookups(accs.associateBy { it.id }, cats.associateBy { it.id }, people.associate { it.uid to it.name }),
                )
            }
            ready.onStart { emit(Source.Loading) }.catch { emit(Source.Failed) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Source.Loading)

    private val selectedDay = saved.getStateFlow<Long?>(KEY_SELECTED, null)
    private val shownMonth = saved.getStateFlow<String?>(KEY_MONTH, null)
    private val toggledGroups = saved.getStateFlow(KEY_TOGGLED_GROUPS, ArrayList<String>())
    private val expandedRules = saved.getStateFlow(KEY_EXPANDED_RULES, ArrayList<String>())
    private val sheetKey = saved.getStateFlow<String?>(KEY_SHEET, null)

    private data class Browse(
        val selectedDay: Long?,
        val month: String?,
        val toggled: List<String>,
        val expandedRules: List<String>,
    )

    private val browse = combine(selectedDay, shownMonth, toggledGroups, expandedRules) { d, m, t, e ->
        Browse(d, m, t, e)
    }

    /** False for a Reviewer on shared repeating transactions (existing text, family flag off until 0.10.0). */
    private val canRecord: Flow<Boolean> = recurring.observeCanRecordDueInCurrentSpace().catch { emit(false) }

    private val sheet: Flow<CycleSheetUi?> = combine(sheetKey, source, todayProvider.today, canRecord) { k, s, t, c ->
        SheetInput(k, s, t, c)
    }.flatMapLatest { input ->
        val id = parseSheetKey(input.key)
        val ready = input.source as? Source.Ready
        if (id == null || ready == null) {
            flowOf(null)
        } else {
            recurring.cycleDetails(id.first, id.second, input.today)
                .map { details ->
                    details?.let {
                        buildCycleSheet(it, ready.lookups.categories, ready.lookups.accounts, ready.lookups.people, input.canRecord)
                    }
                }
                .catch { emit(null) }
        }
    }

    private class SheetInput(val key: String?, val source: Source, val today: LocalDate, val canRecord: Boolean)

    /** A refused or failed sheet action, shown inside the sheet (the global snackbar is hidden behind it). */
    private val sheetError = MutableStateFlow<String?>(null)

    val state: StateFlow<CalendarUiState> = combine(source, todayProvider.today, browse, sheet, sheetError) { src, today, b, sheetUi0, error ->
        val sheetUi = sheetUi0?.copy(error = error)
        val selected = b.selectedDay?.let(LocalDate::ofEpochDay) ?: today
        val month = b.month?.let(YearMonth::parse) ?: YearMonth.from(selected)
        buildState(src, today, selected, month, b, sheetUi)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialState())

    private fun initialState(): CalendarUiState {
        val today = todayProvider.today.value
        val selected = saved.get<Long?>(KEY_SELECTED)?.let(LocalDate::ofEpochDay) ?: today
        val month = saved.get<String?>(KEY_MONTH)?.let(YearMonth::parse) ?: YearMonth.from(selected)
        return CalendarUiState(today = today, selected = selected, month = month)
    }

    private fun buildState(
        src: Source,
        today: LocalDate,
        selected: LocalDate,
        month: YearMonth,
        b: Browse,
        sheetUi: CycleSheetUi?,
    ): CalendarUiState {
        val view = CalendarRanges.view(selected, today)
        val base = CalendarUiState(
            today = today,
            selected = selected,
            month = month,
            view = view,
            heading = CalendarText.heading(view, selected),
            headingSubtitle = CalendarText.headingSubtitle(view, today),
            sheet = sheetUi,
        )
        return when (src) {
            Source.Loading -> base.copy(phase = CalendarPhase.LOADING)
            Source.Failed -> base.copy(phase = CalendarPhase.ERROR)
            is Source.Ready -> {
                if (src.rules.isEmpty()) return base.copy(phase = CalendarPhase.EMPTY)
                val dots = CalendarRanges.dots(src.rules, month, today)
                val counts = LinkedHashMap<LocalDate, Int>()
                for (day in 1..month.lengthOfMonth()) {
                    val date = month.atDay(day)
                    val n = CalendarRanges.itemsOn(src.rules, date, today).size
                    if (n > 0) counts[date] = n
                }
                val groups = CalendarRanges.calendarGroups(src.rules, selected, today)
                    .map { buildGroup(it, src.lookups, today, b) }
                base.copy(phase = CalendarPhase.READY, dots = dots, itemCounts = counts, groups = groups)
            }
        }
    }

    private fun buildGroup(group: CalendarGroup, lookups: Lookups, today: LocalDate, b: Browse): GroupUi {
        val kind = group.range.kind
        val expanded = (kind in DEFAULT_EXPANDED) != (kind.name in b.toggled)
        val itemRows = group.items.map { toItemRow(it, lookups, today, group.showsTimeLabels) }
        val rows: List<CalendarRowUi> = if (kind == CalendarGroupKind.OVERDUE) {
            // Several overdue cycles of one rule are one row "N overdue", oldest first (D3.12); the group keeps item order.
            val byRule = LinkedHashMap<Long, MutableList<ItemRow>>()
            for (row in itemRows) byRule.getOrPut(row.ruleId) { ArrayList() } += row
            byRule.values.map { list -> if (list.size == 1) list.first() else fold(list, ruleOpen = list.first().ruleId.toString() in b.expandedRules) }
        } else {
            itemRows
        }
        return GroupUi(
            kind = kind,
            title = kind.title,
            rangeLine = CalendarText.rangeLine(group.range, today),
            itemCount = group.items.size,
            expanded = expanded,
            rows = rows,
        )
    }

    private fun fold(list: List<ItemRow>, ruleOpen: Boolean): FoldedRow {
        val first = list.first()
        val fixed = list.map { (it.amount as? AmountDisplay.Exact)?.minor }
        val amount = if (fixed.all { it != null && it == fixed.first() }) {
            AmountDisplay.Multiple(list.size, fixed.first()!!)
        } else {
            AmountDisplay.Count(list.size)
        }
        return FoldedRow(
            key = "fold:${first.ruleId}",
            ruleId = first.ruleId,
            title = first.title,
            iconKey = first.iconKey,
            colorArgb = first.colorArgb,
            type = first.type,
            status = first.status,
            amount = amount,
            dateLine = "${list.size} overdue · oldest ${first.dateLine.substringBefore(" · ").removePrefix("Due ")}",
            count = list.size,
            expanded = ruleOpen,
            subs = list,
        )
    }

    private fun toItemRow(item: CalendarItem, lookups: Lookups, today: LocalDate, timeLabels: Boolean): ItemRow {
        val v = item.version
        val category = v.categoryId?.let { lookups.categories[it] }
        val paidOn = item.linked?.date
        return ItemRow(
            key = "${item.ruleId}:${item.cycle ?: "t" + item.linked?.transactionId}",
            ruleId = item.ruleId,
            cycle = item.cycle,
            transactionId = item.linked?.transactionId,
            due = item.due,
            title = CalendarText.rowTitle(v, lookups.categories),
            iconKey = category?.iconKey,
            colorArgb = category?.colorArgb,
            type = v.type,
            status = item.status,
            amount = CalendarText.amountOf(v, item.linked?.amount),
            dateLine = if (item.cycle == null) {
                "Paid " + CalendarText.rowDate(item.due, today)
            } else {
                CalendarText.dateLine(item.due, item.billDate, item.status, v.type, v, paidOn, today)
            },
            timeLabel = if (timeLabels) CalendarRanges.timeLabel(item.due, today) else null,
        )
    }

    // ---- Browsing: view state only, never data. ----

    /** Selects [date] (today returns to the Upcoming view). The month stays; opened groups reset. */
    fun selectDate(date: LocalDate) {
        val today = todayProvider.today.value
        saved[KEY_SELECTED] = if (date == today) null else date.toEpochDay()
        saved[KEY_TOGGLED_GROUPS] = ArrayList<String>()
        saved[KEY_EXPANDED_RULES] = ArrayList<String>()
    }

    /** Back to today and its month. */
    fun goToToday() {
        saved[KEY_SELECTED] = null
        saved[KEY_MONTH] = null
        saved[KEY_TOGGLED_GROUPS] = ArrayList<String>()
        saved[KEY_EXPANDED_RULES] = ArrayList<String>()
    }

    fun previousMonth() = shiftMonth(-1)

    fun nextMonth() = shiftMonth(1)

    private fun shiftMonth(by: Long) {
        saved[KEY_MONTH] = currentMonth().plusMonths(by).toString()
    }

    private fun currentMonth(): YearMonth =
        saved.get<String?>(KEY_MONTH)?.let(YearMonth::parse)
            ?: YearMonth.from(saved.get<Long?>(KEY_SELECTED)?.let(LocalDate::ofEpochDay) ?: todayProvider.today.value)

    fun toggleGroup(kind: CalendarGroupKind) = toggle(KEY_TOGGLED_GROUPS, kind.name)

    fun toggleFold(ruleId: Long) = toggle(KEY_EXPANDED_RULES, ruleId.toString())

    private fun toggle(key: String, value: String) {
        val list = ArrayList(saved.get<ArrayList<String>>(key) ?: ArrayList())
        if (!list.remove(value)) list.add(value)
        saved[key] = list
    }

    fun retry() {
        retryTick.value += 1
    }

    fun openSheet(ruleId: Long, cycle: Int) {
        sheetError.value = null
        saved[KEY_SHEET] = "$ruleId:$cycle"
    }

    fun closeSheet() {
        sheetError.value = null
        saved[KEY_SHEET] = null
    }

    // ---- The only writes: Skip and Undo skip (no money). ----

    private var acting = false

    fun skip(ruleId: Long, cycle: Int) = act { recurring.skip(ruleId, cycle) }

    fun undoSkip(ruleId: Long, cycle: Int) = act { recurring.undoSkip(ruleId, cycle) }

    private fun act(block: suspend () -> Unit) {
        if (acting) return
        acting = true
        sheetError.value = null
        viewModelScope.launch {
            try {
                block()
                closeSheet()
            } catch (e: IntegrityException) {
                sheetError.value = e.message ?: "This could not be saved."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sheetError.value = "This could not be saved."
            } finally {
                acting = false
            }
        }
    }

    companion object {
        const val KEY_SELECTED = "selectedDay"
        const val KEY_MONTH = "month"
        const val KEY_TOGGLED_GROUPS = "toggledGroups"
        const val KEY_EXPANDED_RULES = "expandedRules"
        const val KEY_SHEET = "sheet"

        /** Groups open until tapped: Overdue (today view) and the first groups of a date view (M050-15, 17, 18). */
        val DEFAULT_EXPANDED = setOf(
            CalendarGroupKind.OVERDUE,
            CalendarGroupKind.ON_THIS_DATE,
            CalendarGroupKind.FOLLOWING_7_DAYS,
        )

        internal fun parseSheetKey(key: String?): Pair<Long, Int>? {
            val parts = key?.split(':') ?: return null
            if (parts.size != 2) return null
            val rule = parts[0].toLongOrNull() ?: return null
            val cycle = parts[1].toIntOrNull() ?: return null
            return rule to cycle
        }
    }
}
