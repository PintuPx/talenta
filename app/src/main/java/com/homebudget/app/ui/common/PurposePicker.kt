package com.homebudget.app.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.purpose.PurposeRules

/**
 * The optional Purpose row of an expense or a bill. [onCreate] saves a new purpose and picks it;
 * [onMakeActive] makes an inactive one active and picks it.
 */
@Composable
fun PurposeField(
    purposes: List<Purpose>,
    selectedId: Long?,
    /** Why the field can't be changed (closed month, scanned bill); null = it can. TalkBack reads it. */
    readOnlyReason: String?,
    error: String?,
    onSelect: (Long?) -> Unit,
    onCreate: (String) -> Unit,
    onMakeActive: (Long) -> Unit,
    /** The purpose the saved entry has: it can be picked again after Clear, also when inactive. */
    keptId: Long? = null,
    tag: String = "purpose",
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // The inactive purpose the "Make active?" question is about.
    var askId by rememberSaveable { mutableStateOf<Long?>(null) }
    val focusManager = LocalFocusManager.current
    val selected = purposes.firstOrNull { it.id == selectedId }
    val inactive = selected != null && !selected.active

    fun close() {
        open = false
        query = ""
    }

    SelectField(
        label = "Purpose (optional)",
        value = selected?.name ?: "",
        onClick = {
            focusManager.clearFocus()
            query = ""
            open = true
        },
        error = error,
        supporting = if (inactive) "Inactive" else null,
        modifier = modifier.testTag(tag),
        readOnlyReason = readOnlyReason,
        wrap = true,
        spokenValue = if (inactive) "${selected?.name}, Inactive" else null,
    )

    if (open && readOnlyReason == null) {
        PurposeChooser(
            purposes = purposes,
            selectedId = selectedId,
            query = query,
            onQueryChange = { query = it },
            askId = askId,
            onAskChange = { askId = it },
            onClose = { close() },
            onSelect = onSelect,
            onCreate = onCreate,
            onMakeActive = onMakeActive,
            keptId = keptId,
        ) { body, closeButton, clearButton ->
            AlertDialog(
                onDismissRequest = { close() },
                title = { Text("Purpose") },
                text = body,
                confirmButton = closeButton,
                dismissButton = clearButton,
            )
        }
    }
}

/**
 * The open Purpose list: its search field, rows, buttons and the "Make active?" question. [frame] places
 * the body and the buttons; [PurposeField] puts them in a dialog.
 */
@Composable
internal fun PurposeChooser(
    purposes: List<Purpose>,
    selectedId: Long?,
    query: String,
    onQueryChange: (String) -> Unit,
    askId: Long?,
    onAskChange: (Long?) -> Unit,
    onClose: () -> Unit,
    onSelect: (Long?) -> Unit,
    onCreate: (String) -> Unit,
    onMakeActive: (Long) -> Unit,
    keptId: Long? = null,
    frame: @Composable (
        body: @Composable () -> Unit,
        closeButton: @Composable () -> Unit,
        clearButton: (@Composable () -> Unit)?,
    ) -> Unit,
) {
    val typed = PurposeRules.normalize(query)
    val same = if (typed.isEmpty()) null else PurposeRules.findSame(purposes, typed)
    // Inactive purposes are not offered, except the one on this entry now or as saved.
    val offered = purposes.filter { it.active || it.id == selectedId || it.id == keptId }
    val found = if (typed.isEmpty()) offered else PurposeRules.search(offered, query)
    // An equal name is always listed, an inactive one too, so it is picked instead of added twice.
    val shown = if (same == null) found else listOf(same) + found.filter { it.id != same.id }
    val canCreate = typed.isNotEmpty() && same == null && PurposeRules.nameProblem(typed) == null
    val queryProblem = if (typed.isEmpty() || same != null) null else PurposeRules.nameProblem(typed)

    fun choose(purpose: Purpose) {
        if (purpose.active || purpose.id == selectedId || purpose.id == keptId) {
            onClose()
            onSelect(purpose.id)
        } else {
            onAskChange(purpose.id)
        }
    }
    fun create() {
        onClose()
        onCreate(typed)
    }

    frame(
        {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    label = { Text("Search or add a purpose") },
                    singleLine = true,
                    isError = queryProblem != null,
                    supportingText = queryProblem?.let { { Text(it) } },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                            }
                        }
                    } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (same != null) choose(same) else if (canCreate) create()
                        },
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("purposeSearch"),
                )
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    if (canCreate) {
                        item {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) { create() }
                                    .testTag("purposeCreate")
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                                Spacer(Modifier.size(12.dp))
                                Text("Create \"$typed\"", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    items(shown) { purpose ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(selected = purpose.id == selectedId, role = Role.RadioButton) { choose(purpose) }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = purpose.id == selectedId, onClick = null)
                            Spacer(Modifier.size(12.dp))
                            Column {
                                Text(purpose.name, style = MaterialTheme.typography.bodyLarge)
                                if (!purpose.active) {
                                    Text(
                                        "Inactive",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        { TextButton(onClick = onClose) { Text("Close") } },
        if (selectedId != null) {
            { TextButton(onClick = { onClose(); onSelect(null) }) { Text("Clear") } }
        } else null,
    )

    val asked = askId?.let { id -> purposes.firstOrNull { it.id == id } }
    if (asked != null) {
        AlertDialog(
            onDismissRequest = { onAskChange(null) },
            title = { Text("Make active?") },
            text = { Text("\"${asked.name}\" is inactive.") },
            confirmButton = {
                TextButton(onClick = { onAskChange(null); onClose(); onMakeActive(asked.id) }) { Text("Make active") }
            },
            dismissButton = { TextButton(onClick = { onAskChange(null) }) { Text("Cancel") } },
        )
    }
}
