package com.homebudget.app.ui.purposes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurposesScreen(
    onBack: () -> Unit,
    onOpenPurpose: (Long) -> Unit,
    viewModel: PurposesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var deleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Purposes") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    Button(onClick = viewModel::openNew, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Add")
                    }
                },
            )
        },
    ) { padding ->
        val content = Modifier.padding(padding)
        when {
            state.loading -> LoadingState(content)
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error!!, content)
            state.active.isEmpty() && state.inactive.isEmpty() -> EmptyState(
                Icons.Filled.Flag,
                "No purposes yet",
                "Group related expenses across categories, such as a trip, celebration, or project.",
                content,
            )
            else -> LazyColumn(content.fillMaxSize()) {
                fun LazyListScope.section(title: String, purposes: List<Purpose>) {
                    if (purposes.isEmpty()) return
                    item {
                        Text(
                            title,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                .semantics { heading() },
                        )
                    }
                    items(purposes, key = { it.id }) { purpose ->
                        PurposeListRow(
                            purpose = purpose,
                            dates = state.dates[purpose.id].orEmpty(),
                            onOpen = { onOpenPurpose(purpose.id) },
                            onRename = { viewModel.openRename(purpose) },
                            onSetActive = { viewModel.setActive(purpose.id, it) },
                            onDelete = { deleteId = purpose.id },
                        )
                        HorizontalDivider()
                    }
                }
                section("Active purposes", state.active)
                section("Inactive purposes", state.inactive)
                item {
                    Text(
                        "Purposes in use cannot be deleted. Make them inactive instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }

    state.editor?.let {
        PurposeNameDialog(it, viewModel::setName, viewModel::save, viewModel::makeMatchActive, viewModel::dismiss)
    }
    deleteId?.let { id ->
        (state.active + state.inactive).firstOrNull { it.id == id }?.let { purpose ->
            DeletePurposeDialog(
                purpose.name,
                onConfirm = { deleteId = null; viewModel.delete(id) },
                onDismiss = { deleteId = null },
            )
        }
    }
}

@Composable
private fun PurposeListRow(
    purpose: Purpose,
    dates: String,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onSetActive: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier
                .weight(1f)
                .clickable(onClickLabel = "Open purpose", onClick = onOpen)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("purposeRow_${purpose.id}"),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(purpose.name, style = MaterialTheme.typography.bodyLarge)
            Text(dates, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!purpose.active) {
                Text("Inactive", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        PurposeMenu(purpose, onRename, onSetActive, onDelete)
    }
}

/** The three-dot menu of one purpose. */
@Composable
internal fun PurposeMenu(purpose: Purpose, onRename: () -> Unit, onSetActive: (Boolean) -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More actions for ${purpose.name}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Rename") }, onClick = { open = false; onRename() })
            DropdownMenuItem(
                text = { Text(if (purpose.active) "Make inactive" else "Make active") },
                onClick = { open = false; onSetActive(!purpose.active) },
            )
            DropdownMenuItem(text = { Text("Delete") }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
internal fun PurposeNameDialog(
    editor: PurposeEditor,
    onName: (String) -> Unit,
    onSave: () -> Unit,
    onMakeActive: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editor.id == 0L) "Add purpose" else "Rename purpose") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = editor.name,
                    onValueChange = onName,
                    label = { Text("Name") },
                    isError = editor.error != null,
                    supportingText = editor.error?.let { error -> { Text(error) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (editor.inactiveMatchId != null) {
                    Text("That purpose is inactive.")
                    TextButton(onClick = onMakeActive) { Text("Make active") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun DeletePurposeDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = "Delete purpose?",
        message = "\"$name\" will be deleted. No expense is deleted.",
        confirmLabel = "Delete",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
