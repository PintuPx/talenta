package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import java.time.LocalDate

@Composable
fun VoucherScreen(
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    vm: VoucherViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onBack() }
    VoucherContent(
        state,
        VoucherActions(
            edit = onEdit, toggleArchived = vm::toggleArchived, delete = vm::delete,
            openUsedDialog = vm::openUsedDialog, setUsedDate = vm::setUsedDate,
            dismissUsedDialog = vm::dismissUsedDialog, markUsed = vm::markUsed, markActive = vm::markActive,
        ),
        onBack,
    )
}

internal class VoucherActions(
    val edit: (Long) -> Unit,
    val toggleArchived: () -> Unit,
    val delete: () -> Unit,
    val openUsedDialog: () -> Unit,
    val setUsedDate: (LocalDate) -> Unit,
    val dismissUsedDialog: () -> Unit,
    val markUsed: () -> Unit,
    val markActive: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoucherContent(state: VoucherUiState, actions: VoucherActions, onBack: () -> Unit) {
    val voucher = state.voucher
    val money = LocalMoneyFormatter.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var titleCut by remember(voucher?.name) { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        voucher?.name.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (it.hasVisualOverflow) titleCut = true },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (voucher != null) {
                        RecordMenu(
                            listOf(
                                "Edit" to { actions.edit(voucher.id) },
                                (if (voucher.archived) "Restore" else "Archive") to actions.toggleArchived,
                                "Delete" to { confirmDelete = true },
                            ),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (voucher == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(Modifier.padding(padding).fillMaxWidth().verticalScroll(rememberScrollState())) {
            // A name too long for the top bar is shown here in full.
            if (titleCut) {
                Text(voucher.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Status", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(voucherGroupTitle(state.group), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("voucherStatus"))
            }
            voucher.valueMinor?.let {
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(money.format(it), style = MaterialTheme.typography.headlineMedium)
                    Text("Voucher value", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            DetailLine("Shop", voucher.merchant.ifBlank { "Not set" })
            DetailLine("Valid from", voucher.validFrom?.format(DateFormats.date) ?: "Not set")
            DetailLine("Expiry date", voucher.expiresOn?.format(DateFormats.date) ?: "Not set")
            voucher.usedOn?.let { DetailLine("Used on", it.format(DateFormats.date)) }
            if (voucher.note.isNotBlank()) DetailLine("Note", voucher.note)
            val button = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp)
            if (voucher.state == VoucherState.USED) {
                OutlinedButton(onClick = actions.markActive, enabled = !state.saving, modifier = button.testTag("markActive")) {
                    Text("Mark as active")
                }
            } else {
                Button(onClick = actions.openUsedDialog, enabled = !state.saving, modifier = button.testTag("markUsed")) {
                    Text("Mark as used")
                }
            }
        }
    }

    if (voucher == null) return
    state.usedDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = actions.dismissUsedDialog,
            title = { Text("Mark as used") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("When was this voucher used? Today is selected by default.")
                    DateField(
                        label = "Used on *", date = dialog.date, today = state.today, onPick = actions.setUsedDate,
                        tag = "usedOn", latest = state.today, error = dialog.error,
                    )
                    Text("Choose today or an earlier date.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = actions.markUsed, enabled = !state.saving, modifier = Modifier.testTag("confirmUsed")) {
                    Text("Mark as used")
                }
            },
            dismissButton = { TextButton(onClick = actions.dismissUsedDialog) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete voucher?",
            message = "No balance or entry changes. The voucher's History stays.",
            confirmLabel = "Delete",
            onConfirm = { confirmDelete = false; actions.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** The three-dot menu of a voucher or reward program page. */
@Composable
internal fun RecordMenu(items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("menu")) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { (label, onClick) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onClick() })
            }
        }
    }
}
