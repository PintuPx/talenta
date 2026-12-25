package com.homebudget.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.EntryHistory
import com.homebudget.app.domain.history.HISTORY_PAGE_SIZE
import com.homebudget.app.domain.history.HistoryFilter
import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.domain.history.HistoryList
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.history.HistoryMember
import com.homebudget.app.domain.history.HistoryRepository
import com.homebudget.app.domain.history.HistoryVersion
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform

data class HistoryState(
    val list: HistoryList = HistoryList(),
    val filter: HistoryFilter = HistoryFilter(),
    val members: List<HistoryMember> = emptyList(),
) {
    /** Member and dates, set in the filter sheet; the kind chip is not counted. */
    val activeSheetFilters: Int
        get() = (if (filter.memberId != null) 1 else 0) + (if (filter.from != null || filter.to != null) 1 else 0)
}

@HiltViewModel
class HistoryViewModel @Inject constructor(private val repository: HistoryRepository) : ViewModel() {
    private val filter = MutableStateFlow(HistoryFilter())
    private val pages = MutableStateFlow(1)
    private var privateSpace: Boolean? = null

    private val lists = filter
        .flatMapLatest { applied -> repository.observeList(applied, pages).map { applied to it } }
        .transform { (applied, list) ->
            val spaceChanged = privateSpace != null && privateSpace != list.privateSpace
            privateSpace = list.privateSpace
            if (spaceChanged) {
                // A member of one space may not exist in the other.
                pages.value = 1
                emit(HistoryFilter() to list)
                filter.value = HistoryFilter()
            } else {
                emit(applied to list)
            }
        }

    /** Kept while the screen is on the back stack, so loaded pages stay and rows of a left space never wait to be replaced. */
    val state: StateFlow<HistoryState> = combine(
        lists,
        repository.observeMembers().onStart { emit(emptyList()) },
    ) { (applied, list), members ->
        HistoryState(list, applied, members)
    }.stateIn(viewModelScope, SharingStarted.Lazily, HistoryState())

    fun observeEntity(entityType: String, entityUid: String) = repository.observeEntity(entityType, entityUid)

    fun setKind(kind: HistoryKind?) = show(filter.value.copy(kind = kind))

    fun setSheetFilter(memberId: String?, from: LocalDate?, to: LocalDate?) =
        show(filter.value.copy(memberId = memberId, from = from, to = to))

    fun clearFilters() = setSheetFilter(null, null, null)

    fun loadMore() {
        val current = state.value
        if (current.filter != filter.value || current.list.loading || !current.list.hasMore) return
        pages.value = current.list.rows.size / HISTORY_PAGE_SIZE + 1
    }

    private fun show(next: HistoryFilter) {
        if (next == filter.value) return
        pages.value = 1
        filter.value = next
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
        actions = actions,
    )
}

@Composable
fun EntryHistoryScreen(
    entityType: String,
    entityUid: String,
    onBack: () -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    // Another entry starts from loading, never from the earlier entry's rows.
    key(entityType, entityUid) {
        val historyFlow = androidx.compose.runtime.remember { viewModel.observeEntity(entityType, entityUid) }
        val entry by historyFlow.collectAsState(
            initial = EntryHistory(entityType, entityUid, label = "", versions = emptyList(), loading = true),
        )
        EntryHistoryContent(entry, onBack)
    }
}

/** [entry] null = loaded, and the entry has no history. */
@Composable
internal fun EntryHistoryContent(entry: EntryHistory?, onBack: () -> Unit) {
    val loading = entry?.loading == true
    val label = entry?.takeUnless { it.loading }?.label ?: "Entry"
    Scaffold(topBar = { HistoryTopBar("History · $label", onBack) }) { padding ->
        if (loading) {
            Box(Modifier.padding(padding)) { HistorySkeleton() }
        } else {
            val versions = entry?.versions.orEmpty()
            LazyColumn(
                Modifier.padding(padding).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (versions.isEmpty()) item { Text("No history is available.") }
                items(versions, key = { it.id }) { version ->
                    HistoryVersionCard(version)
                }
            }
        }
    }
}

@Composable
fun AdminHistoryScreen(
    onBack: () -> Unit,
    onOpenEntry: (entityType: String, entityUid: String) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    HistoryContent(
        state = state,
        onBack = onBack,
        onOpenEntry = onOpenEntry,
        onKind = viewModel::setKind,
        onApplyFilter = viewModel::setSheetFilter,
        onClearFilters = viewModel::clearFilters,
        onLoadMore = viewModel::loadMore,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryContent(
    state: HistoryState,
    onBack: () -> Unit,
    onOpenEntry: (entityType: String, entityUid: String) -> Unit,
    onKind: (HistoryKind?) -> Unit,
    onApplyFilter: (memberId: String?, from: LocalDate?, to: LocalDate?) -> Unit,
    onClearFilters: () -> Unit,
    onLoadMore: () -> Unit,
    today: LocalDate = LocalDate.now(),
) {
    // The sheet and its choices belong to the space they were opened in.
    val privateSpace = state.list.privateSpace
    var sheetOpen by rememberSaveable(privateSpace) { mutableStateOf(false) }
    Scaffold(
        topBar = {
            HistoryTopBar("History", onBack) { FilterButton(state.activeSheetFilters) { sheetOpen = true } }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            KindChips(state.filter.kind, onKind)
            val list = state.list
            when {
                list.rows.isNotEmpty() -> HistoryRows(list, today, onOpenEntry, onLoadMore)
                list.loading -> HistorySkeleton()
                else -> HistoryEmpty(state, onClearFilters)
            }
        }
    }
    key(privateSpace) {
        if (sheetOpen) {
            ModalBottomSheet(
                onDismissRequest = { sheetOpen = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                HistoryFilterSheetContent(
                    members = state.members,
                    memberId = state.filter.memberId,
                    from = state.filter.from,
                    to = state.filter.to,
                    today = today,
                    onApply = { memberId, from, to ->
                        onApplyFilter(memberId, from, to)
                        sheetOpen = false
                    },
                    onClose = { sheetOpen = false },
                )
            }
        }
    }
}

@Composable
private fun FilterButton(active: Int, onClick: () -> Unit) {
    val spoken = when (active) {
        0 -> "Filter history"
        1 -> "Filter history, 1 filter active"
        else -> "Filter history, $active filters active"
    }
    IconButton(
        onClick = onClick,
        modifier = Modifier.testTag("history_filter_button").semantics { contentDescription = spoken },
    ) {
        BadgedBox(badge = { if (active > 0) Badge { Text("$active") } }) {
            Icon(Icons.Filled.Tune, contentDescription = null)
        }
    }
}

@Composable
private fun KindChips(selected: HistoryKind?, onKind: (HistoryKind?) -> Unit) {
    LazyRow(
        modifier = Modifier.testTag("history_kinds"),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onKind(null) },
                label = { Text("All") },
                modifier = Modifier.testTag("history_kind_ALL"),
            )
        }
        items(HistoryKind.entries.filter { it != HistoryKind.OTHER }) { kind ->
            FilterChip(
                selected = selected == kind,
                onClick = { onKind(kind) },
                label = { Text(if (kind == HistoryKind.MEMBER) "Members" else historyKindLabel(kind)) },
                modifier = Modifier.testTag("history_kind_${kind.name}"),
            )
        }
    }
}

@Composable
private fun HistoryRows(
    list: HistoryList,
    today: LocalDate,
    onOpenEntry: (entityType: String, entityUid: String) -> Unit,
    onLoadMore: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().testTag("history_list"), state = rememberLazyListState()) {
        var day: String? = null
        list.rows.forEach { row ->
            if (row.dateKey != day) {
                day = row.dateKey
                item(key = "day_${row.dateKey}") {
                    Text(
                        DateFormats.dayLabel(LocalDate.parse(row.dateKey), today),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                            .semantics { heading() },
                    )
                }
            }
            item(key = row.id) {
                HistoryRow(row) { onOpenEntry(row.entityType, row.entityUid) }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
        }
        if (list.hasMore) {
            item(key = "more") {
                LaunchedEffect(list.rows.size, list.loading) { onLoadMore() }
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Loading more history...", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** What changed, as one line; null when the row's state already says it. */
private fun changeSummary(row: AdminHistoryRow): String? {
    if (row.changes.isEmpty()) {
        return when {
            row.kind == HistoryKind.OTHER -> "Details unavailable"
            row.marker != HistoryMarker.NORMAL -> null
            row.version == 1 -> "Entry created"
            else -> "No changes to show"
        }
    }
    // Repeating dates and pauses are already worded as what happened ("Skipped ...", "Paused").
    val worded = row.entityType == RepeatingHistoryTypes.CYCLE || row.entityType == RepeatingHistoryTypes.PAUSE
    val shown = row.changes.take(2).map { if (worded) it.field else "${it.field} changed" }
    val more = row.changes.size - shown.size
    val rest = when {
        more <= 0 -> null
        more == 1 -> "+1 more change"
        else -> "+$more more changes"
    }
    return (shown + listOfNotNull(rest)).joinToString(" · ")
}

private fun stateText(row: AdminHistoryRow): String? {
    val marker = when (row.marker) {
        HistoryMarker.NORMAL -> null
        HistoryMarker.DELETED -> "Deleted"
        HistoryMarker.RESTORED -> "Restored after deletion"
        HistoryMarker.ADDED_BY_MOVE -> "Added when an entry was moved here"
    }
    val status = if (row.status != "APPROVED") row.status.lowercase().replaceFirstChar { it.uppercase() } else null
    return listOfNotNull(marker, status).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun HistoryRow(row: AdminHistoryRow, onClick: () -> Unit) {
    val kind = historyKindLabel(row.kind)
    val state = stateText(row)
    val name = listOfNotNull(row.entryLabel, row.amount).joinToString(" · ")
    val changes = changeSummary(row)
    val time = Instant.ofEpochMilli(row.createdAt).atZone(ZoneId.systemDefault()).toLocalTime().format(DateFormats.time)
    val spoken = listOfNotNull(kind, state, row.entryLabel, row.amount, changes, row.member, time).joinToString(", ")
    Box(Modifier.fillMaxWidth().clickable(onClickLabel = "Open history", onClick = onClick).testTag("history_row_${row.id}")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                .clearAndSetSemantics { contentDescription = spoken },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CategoryBadge(historyKindIcon(row.kind), historyKindColor(row.kind), contentDescription = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(kind, style = MaterialTheme.typography.titleSmall)
                    if (state != null) {
                        Text(
                            "· $state",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(name, style = MaterialTheme.typography.bodyLarge)
                if (changes != null) {
                    Text(changes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "${row.member} · $time",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Placeholder rows shown while the first page loads. */
@Composable
private fun HistorySkeleton() {
    val shade = MaterialTheme.colorScheme.surfaceContainer
    Column(
        Modifier.fillMaxWidth().testTag("history_loading")
            .clearAndSetSemantics { contentDescription = "Loading history" },
    ) {
        repeat(4) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(shade, RoundedCornerShape(8.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.4f, 0.65f, 0.85f).forEach { width ->
                        Box(Modifier.fillMaxWidth(width).height(10.dp).background(shade, RoundedCornerShape(5.dp)))
                    }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun HistoryEmpty(state: HistoryState, onClearFilters: () -> Unit) {
    val modifier = Modifier.verticalScroll(rememberScrollState()).testTag("history_empty")
    when {
        state.activeSheetFilters > 0 -> EmptyState(
            icon = Icons.Filled.SearchOff,
            title = "No matching history",
            message = "Try changing the member or date range.",
            modifier = modifier,
            action = { OutlinedButton(onClick = onClearFilters) { Text("Clear filters") } },
        )
        state.filter.kind != null -> EmptyState(
            icon = Icons.Filled.SearchOff,
            title = "No matching history",
            message = "Try another type.",
            modifier = modifier,
        )
        else -> EmptyState(
            icon = Icons.Filled.History,
            title = "No history yet",
            message = "Changes to your accounts and transactions will appear here.",
            modifier = modifier,
        )
    }
}

private enum class DateChoice(val label: String) {
    ANY("Any date"),
    LAST_7("Last 7 days"),
    LAST_30("Last 30 days"),
    CUSTOM("Custom range"),
}

/** The last days, today included, have no end so that later changes of the day still show. */
private fun dateChoiceOf(from: LocalDate?, to: LocalDate?, today: LocalDate): DateChoice = when {
    from == null && to == null -> DateChoice.ANY
    to == null && from == today.minusDays(6) -> DateChoice.LAST_7
    to == null && from == today.minusDays(29) -> DateChoice.LAST_30
    else -> DateChoice.CUSTOM
}

/** The sheet's choices are its own until Apply filters; closing it drops them. */
@Composable
internal fun HistoryFilterSheetContent(
    members: List<HistoryMember>,
    memberId: String?,
    from: LocalDate?,
    to: LocalDate?,
    today: LocalDate,
    onApply: (memberId: String?, from: LocalDate?, to: LocalDate?) -> Unit,
    onClose: () -> Unit,
) {
    var member by rememberSaveable { mutableStateOf(memberId) }
    var choice by rememberSaveable { mutableStateOf(dateChoiceOf(from, to, today)) }
    var customFrom by rememberSaveable { mutableStateOf(from) }
    var customTo by rememberSaveable { mutableStateOf(to) }
    var picking by rememberSaveable { mutableStateOf(false) }
    // With fewer than two people there is nothing to choose.
    val showMembers = members.size > 1

    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 16.dp).testTag("history_filter_sheet"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Filter history",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
        }
        HorizontalDivider()
        if (showMembers) {
            SheetHeading("Member")
            ChoiceRow("All members", member == null) { member = null }
            members.forEach { person -> ChoiceRow(person.name, member == person.id) { member = person.id } }
            HorizontalDivider()
        }
        SheetHeading("Date range")
        DateChoice.entries.forEach { option ->
            ChoiceRow(option.label, choice == option) {
                if (option == DateChoice.CUSTOM) picking = true else choice = option
            }
        }
        val start = customFrom
        if (choice == DateChoice.CUSTOM && start != null) {
            Text(
                "${start.format(DateFormats.date)} – ${(customTo ?: today).format(DateFormats.date)}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 40.dp, bottom = 8.dp),
            )
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    member = null
                    choice = DateChoice.ANY
                    customFrom = null
                    customTo = null
                },
                modifier = Modifier.testTag("history_filter_clear"),
            ) { Text("Clear") }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = {
                    val (since, until) = when (choice) {
                        DateChoice.ANY -> null to null
                        DateChoice.LAST_7 -> today.minusDays(6) to null
                        DateChoice.LAST_30 -> today.minusDays(29) to null
                        DateChoice.CUSTOM -> customFrom to customTo
                    }
                    onApply(member.takeIf { showMembers }, since, until)
                },
            ) { Text("Apply filters") }
        }
    }

    if (picking) {
        CustomRangeDialog(
            from = customFrom,
            to = customTo,
            onPick = { start, end ->
                customFrom = start
                customTo = end
                choice = DateChoice.CUSTOM
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun SheetHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The picker works in UTC days, whatever the phone's zone. One chosen day is a range of that day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomRangeDialog(
    from: LocalDate?,
    to: LocalDate?,
    onPick: (from: LocalDate, to: LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    fun millis(date: LocalDate) = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = from?.let(::millis),
        initialSelectedEndDateMillis = to?.let(::millis),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = picker.selectedStartDateMillis != null,
                onClick = {
                    picker.selectedStartDateMillis?.let { start ->
                        onPick(day(start), day(picker.selectedEndDateMillis ?: start))
                    }
                },
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DateRangePicker(state = picker, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun HistoryVersionCard(version: HistoryVersion) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (version.changes.isNotEmpty()) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Version ${version.version} · ${version.member} · ${version.whenLabel}", style = MaterialTheme.typography.titleSmall)
            HistoryMarkerText(version.marker)
            version.changes.forEach { change ->
                Row {
                    Text("${change.field}: ", style = MaterialTheme.typography.labelLarge)
                    Text("${change.before} → ${change.after}")
                }
            }
            if (version.status != "APPROVED") Text(version.status.lowercase().replaceFirstChar { it.uppercase() })
            if (version.changes.isEmpty() && version.marker == HistoryMarker.NORMAL) {
                // Only the first version is a create; a later one with nothing to show (written before 0.5.0) is not.
                Text(if (version.version == 1) "Entry created" else "No changes to show")
            }
        }
    }
}

@Composable
private fun HistoryMarkerText(marker: HistoryMarker) {
    when (marker) {
        HistoryMarker.NORMAL -> Unit
        HistoryMarker.DELETED -> Text("Deleted", color = MaterialTheme.colorScheme.error)
        HistoryMarker.RESTORED -> Text("Restored after deletion")
        HistoryMarker.ADDED_BY_MOVE -> Text("Added when an entry was moved here")
    }
}

