package com.homebudget.app.ui.recurring

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SnoozedChip
import com.homebudget.app.ui.common.StatusChip
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import java.time.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Repeating transactions calendar (row 256, M050-15..20), route `RecurringRoute`; replaces `RecurringScreen`.
 *
 * [onBack]: close the screen. [onAdd]: the Add FAB, a new transaction with Every month preselected.
 * [onEditRule]: Edit repeating transaction (rule id). [onRaise]: Raise transaction or Add to current month for
 * cycle `cycle` of rule `ruleId` (the entry screen works out the date, D3.11/Q5, and opens Record payment mode
 * for a card repayment, D2.7). [onOpenTransaction]: Open transaction of a Paid cycle (transaction id).
 */
@Composable
fun RepeatingCalendarScreen(
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEditRule: (ruleId: Long) -> Unit,
    onRaise: (ruleId: Long, cycle: Int) -> Unit,
    onOpenTransaction: (transactionId: Long) -> Unit,
    vm: RecurringCalendarViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // Only the calendar in front takes a tapped notification, never one further down the back stack.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(vm, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            vm.requestedCycle.collect { if (it != null) vm.openRequestedCycle() }
        }
    }
    val actions = CalendarActions(
        onBack = onBack,
        onAdd = onAdd,
        onToday = vm::goToToday,
        onPreviousMonth = vm::previousMonth,
        onNextMonth = vm::nextMonth,
        onSelectDate = vm::selectDate,
        onToggleGroup = vm::toggleGroup,
        onToggleFold = vm::toggleFold,
        onOpenRow = { row ->
            val cycle = row.cycle
            val tx = row.transactionId
            if (cycle != null) vm.openSheet(row.ruleId, cycle) else if (tx != null) onOpenTransaction(tx)
        },
        onRetry = vm::retry,
        sheet = CycleSheetActions(
            onDismiss = vm::closeSheet,
            onRaise = { rule, cycle -> vm.closeSheet(); onRaise(rule, cycle) },
            onSkip = vm::skip,
            onUndoSkip = vm::undoSkip,
            onOpenTransaction = { tx -> vm.closeSheet(); onOpenTransaction(tx) },
            onEditRule = { rule -> vm.closeSheet(); onEditRule(rule) },
            onSnooze = vm::snooze,
        ),
    )
    RepeatingCalendarContent(state, actions)
}

/** Everything the calendar content can ask for; the screen wires them to the view model and navigation. */
data class CalendarActions(
    val onBack: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onToday: () -> Unit = {},
    val onPreviousMonth: () -> Unit = {},
    val onNextMonth: () -> Unit = {},
    val onSelectDate: (java.time.LocalDate) -> Unit = {},
    val onToggleGroup: (CalendarGroupKind) -> Unit = {},
    val onToggleFold: (Long) -> Unit = {},
    val onOpenRow: (ItemRow) -> Unit = {},
    val onRetry: () -> Unit = {},
    val sheet: CycleSheetActions = CycleSheetActions({}, { _, _ -> }, { _, _ -> }, { _, _ -> }, {}, {}),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepeatingCalendarContent(
    state: CalendarUiState,
    actions: CalendarActions,
    firstDayOfWeek: DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Repeating transactions", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val enabled = state.phase != CalendarPhase.EMPTY && state.todayEnabled
                    TextButton(
                        onClick = actions.onToday,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("calendarToday"),
                    ) {
                        Icon(Icons.Filled.Today, contentDescription = null)
                        Text("  Today")
                    }
                    // One screen-level help action: the status labels (A13.2).
                    HelpIcon(HelpIds.CALENDAR_STATUS)
                },
            )
        },
        floatingActionButton = {
            if (state.phase != CalendarPhase.EMPTY) {
                ExtendedFloatingActionButton(
                    onClick = actions.onAdd,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Add") },
                    modifier = Modifier.testTag("calendarAdd"),
                )
            }
        },
    ) { padding ->
        if (state.phase == CalendarPhase.EMPTY) {
            EmptyState(
                icon = Icons.Filled.Repeat,
                title = "Nothing repeats yet",
                message = "Add a repeating transaction to see it here. You can also choose Repeat when adding a transaction.",
                modifier = Modifier.padding(padding),
                action = {
                    Button(onClick = actions.onAdd, modifier = Modifier.heightIn(min = 48.dp).testTag("calendarEmptyAdd")) {
                        Text("Add")
                    }
                },
            )
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize().testTag("calendarList"),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                item(key = "grid") {
                    CalendarGrid(
                        month = state.month,
                        firstDayOfWeek = firstDayOfWeek,
                        selected = state.selected,
                        today = state.today,
                        marks = state.marks,
                        onSelect = actions.onSelectDate,
                        onPreviousMonth = actions.onPreviousMonth,
                        onNextMonth = actions.onNextMonth,
                    )
                }
                when (state.phase) {
                    CalendarPhase.LOADING -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("calendarLoading"), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    CalendarPhase.ERROR -> item(key = "error") {
                        Column(
                            Modifier.fillMaxWidth().padding(24.dp).testTag("calendarError"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Couldn't load repeating transactions.", style = MaterialTheme.typography.titleMedium)
                            Button(onClick = actions.onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("calendarRetry")) {
                                Text("Try again")
                            }
                        }
                    }
                    else -> {
                        item(key = "heading") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Text(
                                    state.heading,
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.semantics { heading() }.testTag("calendarHeading"),
                                )
                                Text(
                                    state.headingSubtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("calendarSubtitle"),
                                )
                            }
                        }
                        state.groups.forEach { group ->
                            item(key = "group-${group.kind}") { GroupHeader(group, actions.onToggleGroup) }
                            if (group.expanded) {
                                if (group.rows.isEmpty()) {
                                    item(key = "empty-${group.kind}") {
                                        Text(
                                            group.emptyText,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                                .testTag("groupEmpty_${group.kind}"),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                group.rows.forEach { row ->
                                    when (row) {
                                        is ItemRow -> item(key = "row-${group.kind}-${row.key}") {
                                            ItemRowView(row) { actions.onOpenRow(row) }
                                        }
                                        is FoldedRow -> {
                                            item(key = "row-${group.kind}-${row.key}") {
                                                FoldedRowView(row) { actions.onToggleFold(row.ruleId) }
                                            }
                                            if (row.expanded) {
                                                row.subs.forEach { sub ->
                                                    item(key = "sub-${group.kind}-${sub.key}") {
                                                        SubRowView(sub) { actions.onOpenRow(sub) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        state.sheet?.let { CycleDetailsSheet(it, actions.sheet) }
    }
}

@Composable
private fun GroupHeader(group: GroupUi, onToggle: (CalendarGroupKind) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button) { onToggle(group.kind) }
            .padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) { stateDescription = if (group.expanded) "Expanded" else "Collapsed" }
            .testTag("group_${group.kind}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(group.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(group.rangeLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(group.countLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("groupCount_${group.kind}"))
        Icon(if (group.expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemRowView(row: ItemRow, onClick: () -> Unit) {
    val fmt = LocalMoneyFormatter.current
    RowShell(
        iconKey = row.iconKey,
        colorArgb = row.colorArgb,
        title = row.title,
        dateLine = row.dateLine,
        timeLabel = row.timeLabel?.let { CalendarText.timeLabelWord(it) },
        status = row.status,
        snoozed = row.snoozed,
        amount = amountText(row.amount, fmt),
        typeWord = CalendarText.typeWord(row.type),
        trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier.clickable(onClickLabel = "Open details", role = Role.Button, onClick = onClick)
            .testTag("row_${row.key}"),
    )
}

@Composable
private fun FoldedRowView(row: FoldedRow, onToggle: () -> Unit) {
    val fmt = LocalMoneyFormatter.current
    RowShell(
        iconKey = row.iconKey,
        colorArgb = row.colorArgb,
        title = row.title,
        dateLine = row.dateLine,
        timeLabel = null,
        status = row.status,
        snoozed = row.snoozed,
        amount = amountText(row.amount, fmt),
        typeWord = CalendarText.typeWord(row.type),
        trailing = { Icon(if (row.expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null) },
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (row.expanded) "Expanded" else "Collapsed" }
            .testTag("row_${row.key}"),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubRowView(row: ItemRow, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = "Open details", role = Role.Button, onClick = onClick)
            .padding(start = 72.dp, end = 16.dp)
            .testTag("row_${row.key}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(row.dateLine.substringBefore(" · "), style = MaterialTheme.typography.bodyMedium)
            StatusChip(row.status)
            if (row.snoozed) SnoozedChip()
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

/** One row: icon, name (2 lines, then ellipsis), date line, status in words, amount and type word. Wraps at the largest font. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowShell(
    iconKey: String?,
    colorArgb: Long?,
    title: String,
    dateLine: String,
    timeLabel: String?,
    status: CycleStatus,
    snoozed: Boolean,
    amount: String,
    typeWord: String,
    trailing: @Composable () -> Unit,
    modifier: Modifier,
) {
    val muted = status.isMuted
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryBadge(
            CategoryIcons.of(iconKey ?: "misc"),
            colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.secondary,
            null,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                (if (timeLabel != null) "$timeLabel · " else "") + dateLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StatusChip(status)
                if (snoozed) SnoozedChip()
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(amount, style = MaterialTheme.typography.bodyMedium, softWrap = true)
            Text(typeWord, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}
