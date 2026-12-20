package com.homebudget.app.ui.bugreport

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.BuildConfig
import com.homebudget.app.crash.BugReport
import com.homebudget.app.domain.AppVersionLabel
import com.homebudget.app.domain.bugreport.BugReportFormatter
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val dateFormat: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BugReportListScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    vm: BugReportListViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val issuesUrl = remember(BuildConfig.ISSUES_URL, BuildConfig.VERSION_NAME) {
        val version = AppVersionLabel.short(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
        BugReport.issueUrl(BuildConfig.ISSUES_URL, "Bug in ${BuildConfig.VERSION_NAME}", BugReport.body(version, null))
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Report a bug") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onNew) { Icon(Icons.Filled.Add, contentDescription = "New report") }
        },
    ) { padding ->
        if (state.loading) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Text(
                    "Write a report, save it and share it with the app you choose. Nothing is sent by this app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (issuesUrl != null) {
                item {
                    ListItem(
                        modifier = Modifier.clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, issuesUrl.toUri())) }
                        },
                        leadingContent = { Icon(Icons.Filled.BugReport, contentDescription = null) },
                        supportingContent = { Text("Opens the project's GitHub issues page") },
                    ) { Text("Open GitHub issues") }
                    HorizontalDivider()
                }
            }
            if (state.items.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Filled.BugReport,
                        title = "No saved reports",
                        message = "Tap New report to describe a problem. You can save it and finish later.",
                    )
                }
            }
            items(state.items, key = { it.id }) { item ->
                ListItem(
                    modifier = Modifier.clickable(onClickLabel = "Open report") { onOpen(item.id) },
                    supportingContent = { Text(dateFormat.format(Instant.ofEpochMilli(item.updatedAt))) },
                ) { Text(item.title, maxLines = 2) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BugReportEditScreen(
    onBack: () -> Unit,
    vm: BugReportEditViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is BugReportEvent.Share -> {
                    // No recipient, no file, no URI grant: plain text only.
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, event.subject)
                        .putExtra(Intent.EXTRA_TEXT, event.text)
                    runCatching { context.startActivity(Intent.createChooser(send, "Share bug report")) }
                }
                BugReportEvent.Closed -> onBack()
            }
        }
    }
    BugReportEditContent(
        state = state,
        onBack = onBack,
        onWhatHappened = vm::onWhatHappened,
        onSteps = vm::onSteps,
        onExpected = vm::onExpected,
        onIncludeCrash = vm::onIncludeCrash,
        onTogglePreview = vm::togglePreview,
        onSave = vm::save,
        onShare = vm::share,
        onAskDelete = vm::askDelete,
        onConfirmDelete = vm::confirmDelete,
        onDismissDelete = vm::dismissDelete,
        onConfirmRemoveOldest = vm::confirmRemoveOldest,
        onDismissRemoveOldest = vm::dismissRemoveOldest,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BugReportEditContent(
    state: BugReportEditState,
    onBack: () -> Unit,
    onWhatHappened: (String) -> Unit,
    onSteps: (String) -> Unit,
    onExpected: (String) -> Unit,
    onIncludeCrash: (Boolean) -> Unit,
    onTogglePreview: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onAskDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmRemoveOldest: () -> Unit,
    onDismissRemoveOldest: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.isNew) "New bug report" else "Bug report") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        if (!state.loaded) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    "Don't include amounts, account numbers or personal details.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            ReportField("What happened", state.whatHappened, onWhatHappened, minLines = 3)
            ReportField("Steps to reproduce", state.steps, onSteps, minLines = 3)
            ReportField("What you expected", state.expected, onExpected, minLines = 2)
            if (state.crashAvailable) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = state.includeCrashReport,
                        role = Role.Checkbox,
                        onValueChange = onIncludeCrash,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = state.includeCrashReport, onCheckedChange = null)
                    Text("Attach the last crash report", Modifier.padding(start = 8.dp))
                }
            }
            OutlinedButton(onClick = onTogglePreview, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (state.showPreview) "Hide preview" else "Preview what will be shared")
            }
            if (state.showPreview) {
                Text("This is exactly what Share sends:", style = MaterialTheme.typography.labelMedium)
                Text(
                    state.preview,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSave, enabled = !state.busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save") }
                OutlinedButton(onClick = onShare, enabled = !state.busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Share") }
            }
            if (!state.isNew) {
                OutlinedButton(onClick = onAskDelete, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Delete") }
            }
        }
    }
    if (state.confirmDelete) {
        ConfirmDialog(
            title = "Delete this report?",
            message = "The saved report is removed from this phone.",
            confirmLabel = "Delete",
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDelete,
        )
    }
    if (state.confirmRemoveOldest) {
        ConfirmDialog(
            title = "Too many saved reports",
            message = "You have ${BugReportFormatter.MAX_SAVED} saved reports. Saving this one removes the oldest.",
            confirmLabel = "Save and remove oldest",
            onConfirm = onConfirmRemoveOldest,
            onDismiss = onDismissRemoveOldest,
        )
    }
}

@Composable
private fun ReportField(label: String, value: String, onChange: (String) -> Unit, minLines: Int) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        minLines = minLines,
        modifier = Modifier.fillMaxWidth(),
        supportingText = {
            if (value.length >= BugReportFormatter.MAX_FIELD - 500) Text("${value.length} / ${BugReportFormatter.MAX_FIELD}")
        },
    )
}
