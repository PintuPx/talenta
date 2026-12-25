package com.homebudget.app.ui.recurring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.SnoozeOption
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SnoozedChip
import com.homebudget.app.ui.common.StatusChip

/** What the sheet's buttons do. The screen closes the sheet before it navigates. */
data class CycleSheetActions(
    val onDismiss: () -> Unit,
    val onRaise: (ruleId: Long, cycle: Int) -> Unit,
    val onSkip: (ruleId: Long, cycle: Int) -> Unit,
    val onUndoSkip: (ruleId: Long, cycle: Int) -> Unit,
    val onOpenTransaction: (transactionId: Long) -> Unit,
    val onEditRule: (ruleId: Long) -> Unit,
    val onSnooze: (ruleId: Long, cycle: Int, option: SnoozeOption) -> Unit = { _, _, _ -> },
)

/** "₹15,000.00", "about ₹4,500.00", "Variable amount", "2 × ₹15,000.00", "3 overdue" (income: "3 late"). */
fun amountText(amount: AmountDisplay, fmt: MoneyFormatter): String = when (amount) {
    is AmountDisplay.Exact -> fmt.format(amount.minor)
    is AmountDisplay.Estimate -> "about " + fmt.format(amount.minor)
    AmountDisplay.Variable -> "Variable amount"
    is AmountDisplay.Multiple -> "${amount.count} × " + fmt.format(amount.minor)
    is AmountDisplay.Count -> "${amount.count} " + if (amount.late) "late" else "overdue"
}

/**
 * Cycle details (M050-20, § 3.4): name, status in words, the cycle's facts and the actions of its status. Closed due
 * month: only Add to current month. Never writes by itself; Skip, Undo skip and Snooze go to the view model.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CycleDetailsSheet(sheet: CycleSheetUi, actions: CycleSheetActions) {
    val fmt = LocalMoneyFormatter.current
    val a = sheet.actions
    ModalBottomSheet(onDismissRequest = actions.onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())
                .testTag("cycleSheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                sheet.title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }.testTag("cycleSheetTitle"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusChip(sheet.status, Modifier.testTag("cycleSheetStatus"))
                if (sheet.snoozed) SnoozedChip(Modifier.testTag("cycleSheetSnoozed"))
            }
            sheet.remindsAgain?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("cycleSheetRemindsAgain"))
            }
            sheet.rows.forEach { row ->
                val value = listOfNotNull(row.text, row.amount?.let { amountText(it, fmt) }).joinToString(" · ")
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(row.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            a.pausedText?.let { Text(it, modifier = Modifier.testTag("cycleSheetPaused")) }
            a.closedText?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("cycleSheetClosed"))
            }
            a.reviewerText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cycleSheetReviewer"))
            }
            sheet.error?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("cycleSheetError"),
                )
            }
            if (sheet.snoozeOptions.isNotEmpty()) {
                Text("Snooze", style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("sheetSnoozeCaption"))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sheet.snoozeOptions.forEach { option ->
                        OutlinedButton(
                            onClick = { actions.onSnooze(sheet.ruleId, sheet.cycle, option) },
                            modifier = Modifier.heightIn(min = 48.dp)
                                // TalkBack: "Tomorrow, button, double tap to snooze".
                                .semantics { onClick(label = "snooze", action = null) }
                                .testTag("sheetSnooze_$option"),
                        ) { Text(CalendarText.snoozeWord(option)) }
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.raise != RaiseKind.NONE) {
                    Button(
                        onClick = { actions.onRaise(sheet.ruleId, sheet.cycle) },
                        enabled = a.raiseEnabled,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("sheetRaise"),
                    ) { Text(a.raise.label) }
                }
                if (a.skip) {
                    OutlinedButton(
                        onClick = { actions.onSkip(sheet.ruleId, sheet.cycle) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("sheetSkip"),
                    ) { Text("Skip") }
                }
                if (a.undoSkip) {
                    OutlinedButton(
                        onClick = { actions.onUndoSkip(sheet.ruleId, sheet.cycle) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("sheetUndoSkip"),
                    ) { Text("Undo skip") }
                }
                val tx = sheet.transactionId
                if (a.openTransaction && tx != null) {
                    OutlinedButton(
                        onClick = { actions.onOpenTransaction(tx) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("sheetOpen"),
                    ) { Text("Open transaction") }
                }
            }
            if (a.edit) {
                Row {
                    TextButton(
                        onClick = { actions.onEditRule(sheet.ruleId) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("sheetEdit"),
                    ) { Text("Edit repeating transaction") }
                }
            }
        }
    }
}
