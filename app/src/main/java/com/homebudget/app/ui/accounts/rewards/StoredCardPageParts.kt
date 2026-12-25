package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.statusWord
import com.homebudget.app.ui.theme.LocalFinanceColors

// The gift and reloadable card parts of the account page.

/** Type, state, remaining value and expiry; on a reloadable card also Due and Reload. [nameCut]: the top bar cut the name. */
@Composable
internal fun StoredCardHeader(state: StoredCardPageUiState, nameCut: Boolean, onReload: (cardId: Long) -> Unit) {
    if (state.error != null) {
        Text(state.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp).testTag("storedCardError"))
    }
    val card = state.card ?: return
    if (card.type == AccountType.RELOADABLE_CARD) {
        OutlinedCard(Modifier.fillMaxWidth().padding(16.dp).testTag("storedCardHeader")) {
            HeaderBody(state, nameCut, onReload)
        }
    } else {
        Column(Modifier.fillMaxWidth().testTag("storedCardHeader")) { HeaderBody(state, nameCut, onReload) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderBody(state: StoredCardPageUiState, nameCut: Boolean, onReload: (cardId: Long) -> Unit) {
    val card = state.card ?: return
    val reloadable = card.type == AccountType.RELOADABLE_CARD
    val word = when {
        card.archived -> "Archived"
        state.expired -> "Expired"
        else -> "Active"
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        if (nameCut) Text(card.name, style = MaterialTheme.typography.titleMedium)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "${if (reloadable) "Reloadable card" else "Gift card"} · $word",
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
                modifier = Modifier.padding(end = 8.dp),
            )
            state.due?.let { Pill("Due ${it.format(DateFormats.date)}") }
        }
        Column(Modifier.padding(top = 16.dp).semantics(mergeDescendants = true) {}) {
            Text("Remaining value", style = MaterialTheme.typography.labelLarge, color = muted)
            Text(
                LocalMoneyFormatter.current.format(state.remaining),
                style = MaterialTheme.typography.headlineMedium,
                color = if (state.remaining < 0) LocalFinanceColors.current.expense else MaterialTheme.colorScheme.onSurface,
            )
        }
        LabelledValue("Expiry date", card.expiresOn?.format(DateFormats.date) ?: "No expiry date")
        if (reloadable && !card.archived) {
            Button(
                onClick = { onReload(card.id) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp).testTag("reload"),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("Reload", Modifier.padding(start = 8.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabelledValue(label: String, value: String) {
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        Text(value)
    }
}

/** One row per repeating reload; nothing at all without one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RepeatingReloadSection(reloads: List<ReloadRuleRow>, onOpenRule: (ruleId: Long) -> Unit) {
    if (reloads.isEmpty()) return
    val fmt = LocalMoneyFormatter.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("repeatingReload"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Repeating reload", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        reloads.forEach { row ->
            OutlinedCard(
                onClick = { onOpenRule(row.ruleId) },
                modifier = Modifier.fillMaxWidth().testTag("reloadRule_${row.ruleId}"),
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            row.amount?.let { fmt.format(it) } ?: "Changes each time",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Pill(statusWord(row.status))
                    }
                    row.nextDate?.let { LabelledValue("Next date", it.format(DateFormats.date)) }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${row.frequency} · ${if (row.fromAccount) "From an account" else "From outside"}")
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
        }
    }
}

/** What the account page does for a gift or reloadable card. */
internal class StoredCardPageActions(
    val edit: (cardId: Long, type: AccountType) -> Unit = { _, _ -> },
    val reload: (cardId: Long) -> Unit = {},
    val openRule: (ruleId: Long) -> Unit = {},
    val archive: () -> Unit = {},
    val restore: () -> Unit = {},
    val askDelete: () -> Unit = {},
)

/** The page menu of a card, inside its `DropdownMenu`; every item closes the menu first. */
@Composable
internal fun StoredCardMenuItems(
    state: StoredCardPageUiState,
    onCloseMenu: () -> Unit,
    onEdit: (cardId: Long, type: AccountType) -> Unit,
    onArchive: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    val card = state.card ?: return
    DropdownMenuItem(text = { Text("Edit") }, onClick = { onCloseMenu(); onEdit(card.id, card.type) })
    if (card.archived) {
        DropdownMenuItem(text = { Text("Restore") }, onClick = { onCloseMenu(); onRestore() })
    } else {
        DropdownMenuItem(text = { Text("Archive") }, onClick = { onCloseMenu(); onArchive() })
    }
    if (state.canDelete) {
        DropdownMenuItem(text = { Text("Delete") }, onClick = { onCloseMenu(); onDelete() })
    }
}

/** The question before a delete; shows only while [StoredCardPageUiState.confirmingDelete]. */
@Composable
internal fun StoredCardDeleteDialog(state: StoredCardPageUiState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val card = state.card ?: return
    if (!state.confirmingDelete) return
    ConfirmDialog(
        title = "Delete card?",
        message = "${card.name} has no entries. Its History stays.",
        confirmLabel = "Delete",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
