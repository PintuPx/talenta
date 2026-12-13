package com.homebudget.app.ui.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.homebudget.app.ui.bills.billNumberLabel
import com.homebudget.app.ui.bills.keepLabel
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.quantitySuffix

/** How many bill lines the card shows before Show all. */
internal const val BILL_CARD_LINES = 5

/**
 * The bill an expense was made from (a scanned bill): who, when, how much, its included lines read-only, and
 * Edit bill. Lines of this expense's group carry a "this expense" marker (text, not colour alone).
 */
@Composable
internal fun BillCard(state: EditFormState, card: BillCardState, onEditBill: (Long) -> Unit) {
    val fmt = LocalMoneyFormatter.current
    var showAll by rememberSaveable { mutableStateOf(false) }
    val categories = state.allCategories.associateBy { it.id }
    val shown = if (showAll) card.lines else card.lines.take(BILL_CARD_LINES)
    Card(
        modifier = Modifier.fillMaxWidth().testTag("billCard"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(20.dp))
                Text("Bill", style = MaterialTheme.typography.titleSmall)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(card.merchant.ifBlank { "Bill" }, style = MaterialTheme.typography.titleMedium)
                    val account = state.allAccounts.firstOrNull { it.id == card.accountId }?.name
                    Text(
                        listOfNotNull(billNumberLabel(card.receiptNumber), card.date.format(DateFormats.date), account).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    card.keepUntil?.let { until ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(14.dp))
                            Text(keepLabel(until), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        "Linked to ${card.linkedExpenses} ${if (card.linkedExpenses == 1) "expense" else "expenses"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                card.total?.let {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmt.format(it), style = MaterialTheme.typography.titleMedium)
                        Text("bill total", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalDivider()
            shown.forEach { line ->
                val group = line.categoryId?.let(categories::get)?.name.orEmpty()
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (line.thisExpense) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
                        .padding(vertical = 2.dp)
                        .testTag("billCardLine"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOfNotNull(line.description.ifBlank { "Item" }, quantitySuffix(line.quantityMilli, line.unit)).joinToString(" "),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            if (line.thisExpense) "$group · this expense" else group,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(fmt.format(line.amount), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (card.lines.size > BILL_CARD_LINES) {
                TextButton(onClick = { showAll = !showAll }, modifier = Modifier.heightIn(min = 48.dp).testTag("billCardShowAll")) {
                    Text(if (showAll) "Show less" else "Show all")
                }
            }
            if (card.mismatch) {
                Text(
                    BILL_MISMATCH,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("billMismatch"),
                )
            }
            Text(
                BILL_FIELDS_FROM_BILL,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { stateDescription = BILL_FIELDS_FROM_BILL },
            )
            OutlinedButton(
                onClick = { onEditBill(card.billId) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("editBill"),
            ) { Text("Edit bill") }
        }
    }
}

/** Shown while the bill of a bill expense is being read. */
@Composable
internal fun BillCardPlaceholder() {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("billCardLoading"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Text("Loading the bill…", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
