package com.homebudget.app.ui.recurring

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.CycleReminder
import com.homebudget.app.data.repository.ReminderRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.CalendarGroup
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarItem
import com.homebudget.app.domain.recurring.CalendarRanges
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.DayMark
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.SnoozeOption
import com.homebudget.app.reminder.ReminderRunner
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.navigation.CycleToOpen
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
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
    /** The badges of [month]; a date without items has no entry. */
    val marks: Map<LocalDate, DayMark> = emptyMap(),
    val groups: List<GroupUi> = emptyList(),
    val sheet: CycleSheetUi? = null,
) {
    /** The Today action does nothing when today and its month are already shown. */
    val todayEnabled: Boolean get() = selected != today || month != YearMonth.from(today)
}

/**
 * The repeating calendar (row 256). Browsing only reads: selecting a date, changing the month, opening groups and the
 * sheet change view state, never data (acceptance 4). The only writes are Skip, Undo skip and Snooze on the cycle
 * sheet, each through a repository; a notification tap only opens details. The selected date, month, opened groups and the open sheet live in
 * [SavedStateHandle], so they survive recreation. No amounts, payees or notes are logged.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecurringCalendarViewModel @Inject constructor(
    private val recurring: RecurringRepository,
    accounts: AccountRepository,
    categories: CategoryRepository,
    family: ExpenseFamilyRepository,
    private val reminders: ReminderRepository,
    private val reminderRunner: ReminderRunner,
    private val todayProvider: TodayProvider,
    spaceProvider: SpaceProvider,
    private val messages: UserMessages,
    private val saved: SavedStateHandle,
    private val navigationRequests: NavigationRequests,
) : ViewModel() {

    init {
        // The start-up snackbar's Review and the upgrade notice open the calendar on today (M050-22, D3.7), also when
        // it is already open on another date (launchSingleTop reuses it, so the arrival must move it). A request for
        // the calendar alone also closes open details; one for a tapped item leaves them to openRequestedCycle.
        viewModelScope.launch {
            navigationRequests.requests.collect { request ->
                when (request) {
                    NavigationRequest.RepeatingCalendar -> {
                        closeSheet()
                        goToToday()
                    }
                    NavigationRequest.RepeatingCalendarItem -> goToToday()
                }
            }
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

    /** The space and retry count whose data [source] last showed. Used only by the flow of [source]. */
    @Volatile
    private var loadedKey: Pair<Space, Int>? = null

    private val source: StateFlow<Source> = combine(spaceProvider.current, retryTick) { space, tick -> space to tick }
        .flatMapLatest { key ->
            val space = key.first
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
            // Coming back after the flows stopped keeps the shown content while the same data loads again, so no
            // loading circle and no lost scroll position. Another space or a retry shows loading.
            ready.onEach { loadedKey = key }
                .onStart { if (loadedKey != key) emit(Source.Loading) }
                .catch {
                    loadedKey = null
                    emit(Source.Failed)
                }
        }
        // Years of cycles are worked out here, off the main thread.
        .flowOn(Dispatchers.Default)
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

    /** False for a Reviewer on shared repeating transactions (existing text, family flag off until 0.11.0). */
    private val canRecord: Flow<Boolean> = recurring.observeCanRecordDueInCurrentSpace().catch { emit(false) }

    private val sheet: Flow<CycleSheetUi?> = combine(sheetKey, source, todayProvider.today, canRecord) { k, s, t, c ->
        SheetInput(k, s, t, c)
    }.flatMapLatest { input ->
        val id = parseSheetKey(input.key)
        val ready = input.source as? Source.Ready
        if (id == null || ready == null) {
            flowOf(null)
        } else {
            val reminder = reminders.observeCycleReminder(id.first, id.second, input.today)
                .catch { emit(CycleReminder()) }
            combine(recurring.cycleDetails(id.first, id.second, input.today), reminder) { details, r ->
                details?.let {
                    buildCycleSheet(it, ready.lookups.categories, ready.lookups.accounts, ready.lookups.people, input.canRecord)
                        .copy(
                            snoozeOptions = r.options,
                            remindsAgain = r.snoozedUntil?.let { date -> CalendarText.remindsAgain(date, input.today) },
                        )
                }
            }
                .catch { emit(null) }
        }
    }

    private class SheetInput(val key: String?, val source: Source, val today: LocalDate, val canRecord: Boolean)

    /** A refused or failed sheet action, shown inside the sheet (the global snackbar is hidden behind it). */
    private val sheetError = MutableStateFlow<String?>(null)

    /** The cycles (rule id to cycle) with a snoozed reminder waiting. */
    private val snoozed: StateFlow<Set<Pair<Long, Int>>> =
        combine(spaceProvider.current, todayProvider.today) { space, today -> space to today }
            .flatMapLatest { (space, today) ->
                reminders.observeSnoozed(space, today)
                    .map { records -> records.mapTo(HashSet()) { it.ruleId to it.cycle }.toSet() }
                    .catch { emit(emptySet()) }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val browsed = combine(browse, snoozed) { b, s -> b to s }

    /** Built off the main thread: it works out every date of the shown ranges. */
    val state: StateFlow<CalendarUiState> =
        combine(source, todayProvider.today, browsed, sheet, sheetError) { src, today, (b, snoozedCycles), sheetUi0, error ->
            val sheetUi = sheetUi0?.copy(error = error)
            val selected = b.selectedDay?.let(LocalDate::ofEpochDay) ?: today
            val month = b.month?.let(YearMonth::parse) ?: YearMonth.from(selected)
            buildState(src, today, selected, month, b, sheetUi, snoozedCycles)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialState())

    private class Marks(
        val rules: List<RuleFacts>,
        val month: YearMonth,
        val today: LocalDate,
        val byDate: Map<LocalDate, DayMark>,
    )

    @Volatile
    private var lastMarks: Marks? = null

    /** The badges of [month], worked out once for the same data, month and day, however often dates are tapped. */
    private fun marksOf(rules: List<RuleFacts>, month: YearMonth, today: LocalDate): Map<LocalDate, DayMark> {
        lastMarks?.let { if (it.rules === rules && it.month == month && it.today == today) return it.byDate }
        return CalendarRanges.monthMarks(rules, month, today).also { lastMarks = Marks(rules, month, today, it) }
    }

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
        snoozedCycles: Set<Pair<Long, Int>>,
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
                val groups = CalendarRanges.calendarGroups(src.rules, selected, today)
                    .map { buildGroup(it, src.lookups, today, b, snoozedCycles) }
                base.copy(phase = CalendarPhase.READY, marks = marksOf(src.rules, month, today), groups = groups)
            }
        }
    }

    private fun buildGroup(
        group: CalendarGroup,
        lookups: Lookups,
        today: LocalDate,
        b: Browse,
        snoozedCycles: Set<Pair<Long, Int>>,
    ): GroupUi {
        val kind = group.range.kind
        val expanded = (kind in DEFAULT_EXPANDED) != (kind.name in b.toggled)
        val itemRows = group.items.map { toItemRow(it, lookups, today, group.showsTimeLabels, snoozedCycles) }
        val rows: List<CalendarRowUi> = if (kind == CalendarGroupKind.OVERDUE) {
            // Several overdue cycles of one rule are one row "N overdue" ("N late" for income), oldest first (D3.12); the group keeps item order.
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
        val income = first.type == TransactionType.INCOME
        val fixed = list.map { (it.amount as? AmountDisplay.Exact)?.minor }
        val amount = if (fixed.all { it != null && it == fixed.first() }) {
            AmountDisplay.Multiple(list.size, fixed.first()!!)
        } else {
            AmountDisplay.Count(list.size, late = income)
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
            dateLine = "${list.size} ${if (income) "late" else "overdue"} · oldest " +
                first.dateLine.substringBefore(" · ").removePrefix("Due "),
            count = list.size,
            expanded = ruleOpen,
            subs = list,
            snoozed = list.any { it.snoozed },
        )
    }

    private fun toItemRow(
        item: CalendarItem,
        lookups: Lookups,
        today: LocalDate,
        timeLabels: Boolean,
        snoozedCycles: Set<Pair<Long, Int>>,
    ): ItemRow {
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
                (if (v.type == TransactionType.INCOME) "Received " else "Paid ") + CalendarText.rowDate(item.due, today)
            } else {
                CalendarText.dateLine(item.due, item.billDate, item.status, v.type, v, paidOn, today)
            },
            timeLabel = if (timeLabels) CalendarRanges.timeLabel(item.due, today) else null,
            snoozed = item.cycle?.let { (item.ruleId to it) in snoozedCycles } == true,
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

    // ---- A tapped notification. ----

    /** The item a tapped notification asked for, until [openRequestedCycle] takes it. */
    val requestedCycle: StateFlow<CycleToOpen?> get() = navigationRequests.cycleToOpen

    /**
     * Takes the requested item once and opens its details over the calendar on today. An item that doesn't exist or
     * isn't shown in this space leaves the calendar on today, without a message.
     */
    fun openRequestedCycle() {
        val request = navigationRequests.takeCycleToOpen() ?: return
        closeSheet()
        goToToday()
        viewModelScope.launch {
            val shown = try {
                recurring.cycleDetails(request.ruleId, request.cycle, todayProvider.today.value).first() != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (shown) openSheet(request.ruleId, request.cycle)
        }
    }

    // ---- The only writes: Skip, Undo skip and Snooze (no money). ----

    private var acting = false

    fun skip(ruleId: Long, cycle: Int) = act { recurring.skip(ruleId, cycle) }

    /** Undo skip can bring back a reminder of today, so what was due before is dealt with first. */
    fun undoSkip(ruleId: Long, cycle: Int) = act { reminderRunner.changingRules { recurring.undoSkip(ruleId, cycle) } }

    /** The details stay open and show when the reminder comes again. */
    fun snooze(ruleId: Long, cycle: Int, option: SnoozeOption) = act(closes = false) {
        reminders.snooze(ruleId, cycle, option, todayProvider.today.value)
    }

    private fun act(closes: Boolean = true, block: suspend () -> Unit) {
        if (acting) return
        acting = true
        sheetError.value = null
        viewModelScope.launch {
            try {
                block()
                if (closes) closeSheet()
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
