package com.homebudget.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.homebudget.app.R

/**
 * "Choose another item" (layout 10, list B): one item for one line. [choices] null while loading; [linkedUid] starts ticked.
 * Only an item that is in view can be selected, so a search never leaves a hidden one ticked for the button.
 */
@Composable
fun StockItemPicker(
    choices: List<StockChoice>?,
    linkedUid: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    error: String? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(linkedUid) }
    val shown = choices.orEmpty().filter { it.name.contains(query.trim(), ignoreCase = true) }
    val choice = shown.firstOrNull { it.uid == selected }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    Text(
                        "Choose another item",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(MAX_ITEM_NAME) },
                    placeholder = { Text("Search items...") },
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_search), contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                        choices == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        choices.isEmpty() -> Text("No stock items yet")
                        shown.isEmpty() -> Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        ) {
                            Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("No items match", color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        else -> LazyColumn(Modifier.selectableGroup()) {
                            items(shown, key = { it.uid }) { item ->
                                ChoiceRow(item, item.uid == selected) { selected = item.uid }
                                HorizontalDivider()
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                    Button(
                        onClick = { choice?.let { onSelect(it.uid) } },
                        enabled = choice != null && error == null,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("Select item") }
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(item: StockChoice, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (selected) Icons.Filled.CheckCircle else Icons.Outlined.CheckBoxOutlineBlank,
            contentDescription = null,
            tint = if (selected) scheme.primary else scheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(item.name)
            Text(item.quantity, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
    }
}
