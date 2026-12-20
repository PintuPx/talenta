package com.homebudget.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpMasterState
import com.homebudget.app.domain.help.HelpSelection

/**
 * "Show contextual help": master checkbox, title with a one-line summary, count and a chevron. The checkbox and
 * the chevron are separate controls (the checkbox never expands the list, the chevron never changes the choice).
 * Collapsed by default; the expanded state is not touched by selection changes. The five stored values are the
 * only source of the master state, count and summary.
 */
@Composable
internal fun HelpPreferencesRow(
    enabled: Set<HelpCategory>,
    onToggleCategory: (HelpCategory) -> Unit,
    onToggleAll: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val count = HelpSelection.count(enabled)
    val total = HelpCategory.entries.size
    val master = when (HelpSelection.masterState(enabled)) {
        HelpMasterState.NONE -> ToggleableState.Off
        HelpMasterState.SOME -> ToggleableState.Indeterminate
        HelpMasterState.ALL -> ToggleableState.On
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TriStateCheckbox(
                state = master,
                onClick = onToggleAll,
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        contentDescription = "Show contextual help"
                        stateDescription = "$count of $total selected"
                    }
                    .testTag("helpMasterCheckbox"),
            )
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .testTag("helpHeader"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text("Show contextual help", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        HelpSelection.summary(enabled),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("helpSummary"),
                    )
                }
                Text(
                    "$count/$total",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp).testTag("helpCount"),
                )
            }
            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(48.dp).testTag("helpChevron")) {
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Hide help categories" else "Show help categories",
                )
            }
        }
        if (expanded) {
            HelpCategory.entries.forEach { category ->
                val checked = category in enabled
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(value = checked, role = Role.Checkbox) { onToggleCategory(category) }
                        .padding(start = 16.dp, end = 16.dp)
                        .testTag("helpCategory_${category.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(category.displayName, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            category.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
