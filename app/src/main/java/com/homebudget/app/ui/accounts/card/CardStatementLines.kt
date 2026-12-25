package com.homebudget.app.ui.accounts.card

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.ui.accounts.AccountWithBalance
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.icon
import com.homebudget.app.ui.common.label
import java.time.format.DateTimeFormatter

private val dayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")

/** What a card's row says: [status] and the two optional amounts on the left, [amount] with [label] on the right. */
internal data class CardRowText(
    val status: String,
    val overdue: Boolean = false,
    val statementBalance: Long? = null,
    /** Shown on the left only when it differs from the amount on the right. */
    val owedNow: Long? = null,
    val amount: Long,
    val label: String,
)

/** The state table of B9 (first match wins); null when the row has no statement figures (not an active card). */
internal fun cardRowText(row: AccountWithBalance): CardRowText? {
    val figures = row.statement ?: return null
    row.inCredit?.let { return CardRowText(status = "In credit", amount = it, label = "Credit amount") }
    return when (figures) {
        is CardStatementFigures.Unavailable ->
            CardRowText(status = figures.reason.label(), amount = figures.outstanding, label = "Amount owed")
        is CardStatementFigures.Available -> if (figures.covered) {
            CardRowText(status = "No balance due", statementBalance = figures.statementAmount, amount = 0L, label = "Left to pay")
        } else if (figures.leftToPay > 0L) {
            val wasDue = row.wasDue
            CardRowText(
                status = if (wasDue != null) "Was due ${dayMonth.format(wasDue)}" else "Statement due · ${dayMonth.format(figures.dueDate)}",
                overdue = wasDue != null,
                statementBalance = figures.statementAmount,
                owedNow = figures.outstanding.takeIf { it != figures.leftToPay },
                amount = figures.leftToPay,
                label = "Left to pay",
            )
        } else {
            // Nothing is left on the statement; newer purchases that are owed stay visible.
            val newer = figures.outstanding > 0L
            CardRowText(
                status = if (figures.nothingDue) "No balance due" else "Statement paid",
                statementBalance = if (figures.nothingDue) 0L else null,
                amount = if (newer) figures.outstanding else 0L,
                label = if (newer) "Owed now" else "Left to pay",
            )
        }
    }
}

/** The row of an active credit card (layout B9-3): a tap opens [onOpen], the buttons don't. */
@Composable
internal fun CardAccountRow(
    row: AccountWithBalance,
    text: CardRowText,
    isDefault: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onSetDefault: (() -> Unit)?,
    onRecordPayment: (() -> Unit)?,
) {
    val fmt = LocalMoneyFormatter.current
    val a = row.account
    var menuOpen by remember { mutableStateOf(false) }
    // At the largest font the amount moves under the name so no figure is cut.
    val large = LocalDensity.current.fontScale >= 1.5f
    val notes = listOfNotNull("Not in total".takeIf { !a.includeInTotal }, "Default".takeIf { isDefault })

    ListItem(
        modifier = Modifier.clickable(onClickLabel = "Open ${a.name}", onClick = onOpen),
        leadingContent = { Icon(a.type.icon(), contentDescription = null) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (large) CardAmount(row, text, Alignment.Start)
                Column(Modifier.testTag("cardStatement_${a.id}").semantics(mergeDescendants = true) {}) {
                    Text(
                        text.status,
                        color = if (text.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = if (text.overdue) Modifier.testTag("cardWasDue_${a.id}") else Modifier,
                    )
                    text.statementBalance?.let { Text("Statement balance · ${fmt.format(it)}") }
                    text.owedNow?.let { Text("Owed now · ${fmt.format(it)}") }
                    if (notes.isNotEmpty()) Text(notes.joinToString(" · "))
                }
                if (onRecordPayment != null) {
                    TextButton(
                        onClick = onRecordPayment,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Record payment, ${a.name}" },
                    ) { Text("Record payment") }
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!large) CardAmount(row, text, Alignment.End)
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("cardMenu_${a.id}")) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More actions, ${a.name}")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Edit") },
                            onClick = { menuOpen = false; onEdit() },
                        )
                        if (onSetDefault != null && !isDefault) {
                            DropdownMenuItem(
                                text = { Text("Set as default") },
                                onClick = { menuOpen = false; onSetDefault() },
                            )
                        }
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        },
    ) { Text(a.name) }
}

@Composable
private fun CardAmount(row: AccountWithBalance, text: CardRowText, align: Alignment.Horizontal) {
    val amount = LocalMoneyFormatter.current.format(text.amount)
    Column(
        horizontalAlignment = align,
        modifier = Modifier.testTag("cardAmount_${row.account.id}").semantics(mergeDescendants = true) {
            contentDescription = "${text.label} $amount"
        },
    ) {
        Text(amount, style = MaterialTheme.typography.titleMedium)
        Text(text.label, style = MaterialTheme.typography.bodySmall)
    }
}
