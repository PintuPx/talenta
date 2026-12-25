package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import java.time.LocalDate

@Composable
fun RewardProgramScreen(
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onOpenHistory: (uid: String) -> Unit,
    vm: RewardProgramViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onBack() }
    RewardProgramContent(
        state,
        RewardProgramActions(
            edit = onEdit, openHistory = onOpenHistory, toggleActive = vm::toggleActive, delete = vm::delete,
            openPointsDialog = vm::openPointsDialog, setNewPoints = vm::setNewPoints, setNewPointsDate = vm::setNewPointsDate,
            dismissPointsDialog = vm::dismissPointsDialog, savePoints = vm::savePoints,
        ),
        onBack,
    )
}

internal class RewardProgramActions(
    val edit: (Long) -> Unit,
    val openHistory: (String) -> Unit,
    val toggleActive: () -> Unit,
    val delete: () -> Unit,
    val openPointsDialog: () -> Unit,
    val setNewPoints: (String) -> Unit,
    val setNewPointsDate: (LocalDate) -> Unit,
    val dismissPointsDialog: () -> Unit,
    val savePoints: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RewardProgramContent(state: RewardProgramUiState, actions: RewardProgramActions, onBack: () -> Unit) {
    val program = state.program
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var titleCut by remember(program?.name) { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        program?.name.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (it.hasVisualOverflow) titleCut = true },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    HelpIcon(HelpIds.ACCOUNTS_REWARD_POINTS)
                    if (program != null) {
                        RecordMenu(
                            listOf(
                                "Edit" to { actions.edit(program.id) },
                                (if (program.active) "Make inactive" else "Make active") to actions.toggleActive,
                                "Delete" to { confirmDelete = true },
                            ),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (program == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(Modifier.padding(padding).fillMaxWidth().verticalScroll(rememberScrollState())) {
            // A name too long for the top bar is shown here in full.
            if (titleCut) {
                Text(program.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Status", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (program.active) "Active" else "Inactive",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("programStatus"),
                )
            }
            val points = program.points
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(
                    points?.let(::pointsLabel) ?: "Not set",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.testTag("programPoints"),
                )
                Text(
                    if (points == null) "Points balance" else program.pointsAsOf?.let { "As of ${it.format(DateFormats.date)}" }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (points == null) DetailLine("Points as of", "Not set")
            DetailLine("Expiry date", program.expiresOn?.format(DateFormats.date) ?: "Not set")
            if (program.note.isNotBlank()) DetailLine("Note", program.note)
            Button(
                onClick = actions.openPointsDialog,
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp).testTag("updatePoints"),
            ) { Text("Update points") }
            state.uid?.let { uid ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("history")
                        .clickable(role = Role.Button) { actions.openHistory(uid) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("History", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Previous balances are available here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
                HorizontalDivider()
            }
        }
    }

    if (program == null) return
    state.pointsDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = actions.dismissPointsDialog,
            title = { Text("Update points") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(program.name)
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Text("Previous balance", style = MaterialTheme.typography.bodySmall)
                        Text(program.points?.let(::pointsLabel) ?: "Not set", style = MaterialTheme.typography.titleMedium)
                        program.pointsAsOf?.let { Text("As of ${it.format(DateFormats.date)}", style = MaterialTheme.typography.bodySmall) }
                    }
                    OutlinedTextField(
                        value = dialog.pointsText,
                        onValueChange = actions.setNewPoints,
                        label = { Text("New points balance *") },
                        placeholder = { Text("Enter new balance") },
                        isError = dialog.pointsError != null,
                        supportingText = dialog.pointsError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("newPoints"),
                    )
                    DateField(
                        label = "Points as of *", date = dialog.asOf, today = state.today, onPick = actions.setNewPointsDate,
                        tag = "newPointsAsOf", latest = state.today, error = dialog.dateError,
                    )
                    Text(
                        "The previous balance will remain in History, not as the current balance.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = actions.savePoints, enabled = !state.saving, modifier = Modifier.testTag("savePoints")) {
                    Text("Save balance")
                }
            },
            dismissButton = { TextButton(onClick = actions.dismissPointsDialog) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete reward program?",
            message = "No balance or entry changes. The program's History stays.",
            confirmLabel = "Delete",
            onConfirm = { confirmDelete = false; actions.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}
