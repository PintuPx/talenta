package com.homebudget.app.ui.bills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.ui.common.quantitySuffix

internal const val STOCK_QUESTION_ADD = "Add to stock"
internal const val STOCK_QUESTION_SKIP = "Save without adding"

/** Asked when an approved bill is edited: which lines to add to stock. [ticked] holds line indexes. */
@Composable
internal fun BillStockQuestionDialog(
    lines: List<StockQuestionLine>,
    ticked: Set<Int>,
    onToggle: (Int) -> Unit,
    onSelectNone: () -> Unit,
    onSelectAll: () -> Unit,
    onAdd: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add items to stock?") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "You've included items that may not have been added to stock when this bill was approved. " +
                        "Select the items you want to add.",
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Items to add", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        "${lines.count { it.index in ticked }} of ${lines.size} selected",
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("stockQuestionCount"),
                    )
                }
                Column {
                    lines.forEach { line -> StockQuestionRow(line, line.index in ticked) { onToggle(line.index) } }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSelectNone,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("stockQuestionSelectNone"),
                    ) { Text("Select none", textAlign = TextAlign.Center) }
                    OutlinedButton(
                        onClick = onSelectAll,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("stockQuestionSelectAll"),
                    ) { Text("Select all", textAlign = TextAlign.Center) }
                }
            }
            // Outside the scrolled part, so it is always seen above the buttons.
            Text("Both buttons save your bill changes.", style = MaterialTheme.typography.bodySmall)
          }
        },
        confirmButton = {
            TextButton(
                onClick = onAdd,
                enabled = ticked.isNotEmpty(),
                modifier = Modifier
                    .semantics { if (ticked.isEmpty()) stateDescription = "Tick at least one item first" }
                    .testTag("stockQuestionAdd"),
            ) { Text(STOCK_QUESTION_ADD) }
        },
        dismissButton = {
            TextButton(onClick = onSkip, modifier = Modifier.testTag("stockQuestionSkip")) { Text(STOCK_QUESTION_SKIP) }
        },
    )
}

/** The whole row is one checkbox for touch and TalkBack. */
@Composable
private fun StockQuestionRow(line: StockQuestionLine, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .testTag("stockQuestionLine-${line.index}")
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.name) }
                quantitySuffix(line.quantityMilli, line.unit?.name)?.let { append(" $it") }
            },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
    }
}
