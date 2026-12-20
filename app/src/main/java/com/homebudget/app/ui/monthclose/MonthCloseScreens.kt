package com.homebudget.app.ui.monthclose

import com.homebudget.app.FeatureFlags
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.AppSettings
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.PeriodSummary
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.homebudget.app.data.time.TodayProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import java.time.Clock
import java.time.LocalDate
import java.time.Duration
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** The month's entries as the confirmation shows them: the count and the [FinanceRules] totals. */
data class MonthSummary(
    val entryCount: Int = 0,
    val totals: PeriodSummary = PeriodSummary(income = 0, grossExpense = 0, refunds = 0),
    /** Entries of the month in the private space, counted only while Private mode is off ("+ N private", D5.3). */
    val privateCount: Int = 0,
)

data class MonthCloseState(
    val month: YearMonth,
    val showReminder: Boolean = false,
    val closed: Boolean = false,
    val summary: MonthSummary = MonthSummary(),
    /** [summary] was worked out for [month]; it is read only when the close dialog opens (row 250). */
    val summaryReady: Boolean = false,
    /** Family sharing is on: only the Admin can reopen a closed month. */
    val familyMode: Boolean = false,
) {
    val monthLabel: String get() = month.format(MONTH_LABEL_FORMAT)

    companion object {
        val MONTH_LABEL_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy")
    }
}

/**
 * Month-close state for [month]. The reminder shows only when the month is still open, has at least
 * one transaction in the current space (so a fresh install is not nagged) and is not snoozed.
 */
internal fun monthCloseStateFlow(
    month: YearMonth,
    closed: Flow<Boolean>,
    hasTransactions: Flow<Boolean>,
    settings: Flow<AppSettings>,
    clockTicks: Flow<Long>,
): Flow<MonthCloseState> =
    combine(closed, hasTransactions, settings, clockTicks) { isClosed, hasAny, prefs, now ->
        MonthCloseState(
            month = month,
            showReminder = !isClosed && hasAny && now >= prefs.monthCloseReminderUntil,
            closed = isClosed,
        )
    }

@HiltViewModel
class MonthCloseViewModel @Inject constructor(
    private val repository: MonthLockRepository,
    private val settings: SettingsRepository,
    private val transactions: TransactionRepository,
    private val clock: Clock,
    private val messages: UserMessages,
    private val todayProvider: TodayProvider,
) : ViewModel() {
    /** The month to close: the one before today's, following the date after midnight and on the 1st (row 233). */
    private fun monthOf(today: LocalDate): YearMonth = YearMonth.from(today).minusMonths(1)
    private val currentMonth get() = monthOf(todayProvider.today.value)

    private data class Loaded(val month: YearMonth, val summary: MonthSummary)

    private val loaded = MutableStateFlow<Loaded?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<MonthCloseState> = todayProvider.today
        .map(::monthOf)
        .distinctUntilChanged()
        .flatMapLatest { month ->
            // The reminder re-checks the snooze every minute; a new month restarts the loop.
            val clockTicks = flow {
                while (true) {
                    emit(clock.millis())
                    delay(60_000)
                }
            }
            combine(
                monthCloseStateFlow(
                    month = month,
                    closed = repository.observeClosed(month),
                    hasTransactions = transactions.observeHasAnyInRange(DateRange.month(month)),
                    settings = settings.settings,
                    clockTicks = clockTicks,
                ),
                loaded,
                settings.settings,
            ) { base, sum, prefs ->
                val ready = sum?.takeIf { it.month == month }
                base.copy(
                    summary = ready?.summary ?: MonthSummary(),
                    summaryReady = ready != null,
                    familyMode = prefs.appMode == AppMode.SHARED,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MonthCloseState(currentMonth))

    /**
     * Works out the close dialog's summary; call when the dialog opens. Nothing about the month is read before (row 250:
     * Home used to load last month's entries on every visit). Totals are of the current space; while Private mode is
     * off the confirmation adds the private entries as a count only (D5.3).
     */
    fun loadSummary() {
        val month = currentMonth
        loaded.value = null
        viewModelScope.launch {
            val range = DateRange.month(month)
            val entries = transactions.observeRange(range).first()
            val privateCount =
                if (settings.settings.first().privateMode) 0 else transactions.monthEntryCounts(month).privateCount
            loaded.value = Loaded(month, MonthSummary(entries.size, FinanceRules.summarize(entries, range), privateCount))
        }
    }

    fun isClosed(month: YearMonth) = repository.observeClosed(month)

    fun closeNow() {
        viewModelScope.launch { change(currentMonth, close = true, offerUndo = true) }
    }

    fun remindLater() {
        viewModelScope.launch {
            settings.setMonthCloseReminderUntil(clock.millis() + Duration.ofDays(3).toMillis())
        }
    }

    fun reopen() {
        viewModelScope.launch { change(currentMonth, close = false, offerUndo = true) }
    }

    /** Closes or reopens the month, tells the user, and offers Undo (which is the opposite change). */
    private suspend fun change(month: YearMonth, close: Boolean, offerUndo: Boolean) {
        val label = month.format(MonthCloseState.MONTH_LABEL_FORMAT)
        try {
            if (close) repository.close(month) else repository.reopen(month)
            settings.setMonthCloseReminderUntil(0)
            if (offerUndo) {
                messages.show(
                    UserMessage("$label ${if (close) "closed" else "reopened"}", actionLabel = "Undo") {
                        change(month, close = !close, offerUndo = false)
                    },
                )
            }
        } catch (e: IntegrityException) {
            messages.show(e.message ?: "Could not ${if (close) "close" else "reopen"} $label.")
        }
    }
}

enum class MonthCloseAction { CLOSE, REOPEN }

/** One confirmation for closing or reopening the month, used by the Month close screen and the Home banner. */
@Composable
fun MonthCloseConfirmDialog(
    action: MonthCloseAction,
    state: MonthCloseState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fmt = LocalMoneyFormatter.current
    when (action) {
        MonthCloseAction.CLOSE -> {
            val totals = state.summary.totals
            val count = state.summary.entryCount
            ConfirmDialog(
                title = "Close ${state.monthLabel}?",
                message = listOf(
                    (if (count == 1) "1 entry" else "$count entries") +
                        (if (state.summary.privateCount > 0) " + ${state.summary.privateCount} private" else ""),
                    "Income: ${fmt.format(totals.income)}",
                    "Spent: ${fmt.format(totals.netExpense)}",
                    "Net: ${fmt.formatSigned(totals.netSavings)}",
                ).joinToString("\n"),
                confirmLabel = "Close month",
                onConfirm = onConfirm,
                onDismiss = onDismiss,
                destructive = false,
                extraContent = {
                    Text(
                        if (state.familyMode) "Nobody can change it while it's closed. Only the Admin can reopen it."
                        else "Nobody can change it while it's closed. Reopen the month to make changes.",
                    )
                },
            )
        }
        MonthCloseAction.REOPEN -> ConfirmDialog(
            title = "Reopen ${state.monthLabel}?",
            message = "Its entries can be changed again.",
            confirmLabel = "Reopen",
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            destructive = false,
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun MonthCloseScreen(onBack: () -> Unit = {}, viewModel: MonthCloseViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<MonthCloseAction?>(null) }
    pending?.takeIf { it == MonthCloseAction.REOPEN || state.summaryReady }?.let { action ->
        MonthCloseConfirmDialog(
            action = action,
            state = state,
            onConfirm = {
                pending = null
                if (action == MonthCloseAction.CLOSE) viewModel.closeNow() else viewModel.reopen()
            },
            onDismiss = { pending = null },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Month close") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.monthLabel, style = MaterialTheme.typography.titleMedium)
            if (state.closed) {
                LockedMonthNotice(monthLabel = state.monthLabel)
                OutlinedButton(onClick = { pending = MonthCloseAction.REOPEN }) { Text("Reopen month") }
            } else {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Close ${state.monthLabel} now?", style = MaterialTheme.typography.titleMedium)
                        Text("Closing is optional and does not happen automatically.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { viewModel.loadSummary(); pending = MonthCloseAction.CLOSE }) { Text("Close now") }
                            OutlinedButton(onClick = viewModel::remindLater) { Text("Remind me later") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MonthCloseReminderBanner(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MonthCloseViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    if (confirming && state.summaryReady) {
        MonthCloseConfirmDialog(
            action = MonthCloseAction.CLOSE,
            state = state,
            onConfirm = {
                confirming = false
                viewModel.closeNow()
            },
            onDismiss = { confirming = false },
        )
    }
    if (!state.showReminder || state.closed) return
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Close ${state.monthLabel} now?", style = MaterialTheme.typography.titleMedium)
            Text("Closing is optional and does not happen automatically.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { viewModel.loadSummary(); confirming = true }) { Text("Close now") }
                TextButton(onClick = viewModel::remindLater) { Text("Remind me later") }
            }
        }
    }
}

@Composable
fun LockedMonthNotice(modifier: Modifier = Modifier, monthLabel: String? = null, advice: String? = null) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Text(
            // A closed month is locked for everyone, the Admin included; only the Admin reopens it.
            (if (monthLabel == null) "This month is closed." else "$monthLabel is closed.") +
                (advice?.let { " $it" }
                    ?: if (FeatureFlags.FAMILY_SHARING) " Ask the Admin to reopen it to make changes." else " Reopen the month to make changes."),
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(16.dp),
        )
    }
}
