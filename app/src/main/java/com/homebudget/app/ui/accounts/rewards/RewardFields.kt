package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.SelectField
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// Shared by the forms and pages of cards, reloads, vouchers and reward programs.

/** A date that opens a picker. [onClear] not null = the date is optional; [latest] = the last day that can be picked. */
@Composable
internal fun DateField(
    label: String,
    date: LocalDate?,
    today: LocalDate,
    onPick: (LocalDate) -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    latest: LocalDate? = null,
    error: String? = null,
    supporting: String? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SelectField(
        label = label, value = date?.format(DateFormats.date) ?: "No date", onClick = { open = true },
        modifier = modifier.fillMaxWidth().testTag(tag), error = error, supporting = supporting,
    )
    if (open) DatePickerPopup(date ?: today, latest, onPick, onClear, onDismiss = { open = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatePickerPopup(
    initial: LocalDate,
    latest: LocalDate?,
    onPick: (LocalDate) -> Unit,
    onClear: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    fun millis(day: LocalDate) = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val last = latest?.let(::millis) ?: Long.MAX_VALUE
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = millis(initial),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= last
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = {
            Row {
                if (onClear != null) TextButton(onClick = { onClear(); onDismiss() }) { Text("No date") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    ) { DatePicker(state = picker) }
}

/** A labelled switch; the whole row toggles it. */
@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, tag: String, supporting: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
            .clickable(role = Role.Switch) { onChange(!checked) }
            .semantics(mergeDescendants = true) { stateDescription = if (checked) "On" else "Off" }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (supporting != null) {
                Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Cancel and Save; they wrap below each other at a large font. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormButtons(onCancel: () -> Unit, onSave: () -> Unit, saving: Boolean, saveLabel: String = "Save") {
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        Button(onClick = onSave, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp).testTag("save")) { Text(saveLabel) }
    }
}

/** One labelled value of a detail page, read as one piece by TalkBack. */
@Composable
internal fun DetailLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
    HorizontalDivider()
}

/** The heading of a list group. [onToggle] not null = it opens and closes (Archived): down closed, up open. */
@Composable
internal fun GroupHeading(title: String, count: Int, open: Boolean = true, onToggle: (() -> Unit)? = null, tag: String) {
    val toggle = if (onToggle == null) {
        Modifier.semantics { heading() }
    } else {
        Modifier.clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open", onClick = onToggle)
            .semantics(mergeDescendants = true) { stateDescription = if (open) "Open" else "Closed" }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).then(toggle).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$title · $count", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (onToggle != null) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
}
