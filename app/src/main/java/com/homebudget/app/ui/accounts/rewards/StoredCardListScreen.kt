package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.theme.LocalFinanceColors

/** The list of one card type: [type] is GIFT_CARD or RELOADABLE_CARD. */
@Composable
fun StoredCardListScreen(
    type: AccountType,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (Long) -> Unit,
    vm: StoredCardListViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    StoredCardListContent(type, state, onBack, onAdd, onOpen)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoredCardListContent(
    type: AccountType,
    state: StoredCardListUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (Long) -> Unit,
) {
    val reloadable = type == AccountType.RELOADABLE_CARD
    val kind = if (reloadable) "reloadable card" else "gift card"
    val icon = if (reloadable) Icons.Filled.AccountBalanceWallet else Icons.Filled.CardGiftcard
    val cards = state.cards(type)
    var archivedOpen by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.testTag("storedCardList"),
        topBar = {
            TopAppBar(
                title = { Text(if (reloadable) "Reloadable Cards" else "Gift Cards") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    HelpIcon(HelpIds.ACCOUNTS_GIFT_RELOADABLE)
                    IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = "Add $kind") }
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error, Modifier.padding(padding))
            else -> LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                if (cards.active.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            icon,
                            "No ${kind}s yet",
                            if (reloadable) {
                                "Add a reloadable card to track its balance and reloads."
                            } else {
                                "Add a gift card to track its remaining value and expiry date."
                            },
                            action = {
                                Button(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp).testTag("addCard")) {
                                    Text("Add $kind")
                                }
                            },
                        )
                    }
                }
                item(key = "total") { TotalCard(cards.total) }
                items(cards.active, key = { it.id }) { row ->
                    CardRow(row, icon) { onOpen(row.id) }
                    HorizontalDivider()
                }
                if (cards.archived.isNotEmpty()) {
                    item(key = "archivedHeading") {
                        GroupHeading(
                            "Archived", cards.archived.size, archivedOpen,
                            onToggle = { archivedOpen = !archivedOpen }, tag = "archivedCards",
                        )
                    }
                    if (archivedOpen) {
                        items(cards.archived, key = { it.id }) { row ->
                            ArchivedRow(row) { onOpen(row.id) }
                            HorizontalDivider()
                        }
                    }
                }
                if (cards.active.isNotEmpty()) {
                    item(key = "add") {
                        Button(
                            onClick = onAdd,
                            modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp).testTag("addCard"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text("Add $kind", Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TotalCard(total: Long) {
    Card(Modifier.fillMaxWidth().padding(16.dp).testTag("cardTotal")) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp)) {
            Text("Total remaining", style = MaterialTheme.typography.labelLarge)
            Text(LocalMoneyFormatter.current.format(total), style = MaterialTheme.typography.headlineMedium)
            Text("Includes expired cards until archived.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The amount moves under the name when both don't fit, so neither is cut at a large font. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardRow(row: StoredCardRow, icon: ImageVector, onOpen: () -> Unit) {
    val fmt = LocalMoneyFormatter.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 12.dp).testTag("cardRow_${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (row.expired) muted else MaterialTheme.colorScheme.primary)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.padding(end = 8.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium)
                Text(expiryText(row), style = MaterialTheme.typography.bodySmall, color = muted)
                if (row.expired) Pill("Expired")
                row.due?.let { Pill("Due ${it.format(DateFormats.date)}") }
            }
            Text(
                fmt.format(row.remaining),
                style = MaterialTheme.typography.titleMedium,
                color = if (row.remaining < 0) LocalFinanceColors.current.expense else MaterialTheme.colorScheme.onSurface,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

private fun expiryText(row: StoredCardRow): String {
    val date = row.expiresOn?.format(DateFormats.date) ?: return "No expiry date"
    return if (row.expired) "Expired $date" else "Expires $date"
}

@Composable
private fun ArchivedRow(row: StoredCardRow, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 8.dp).testTag("cardRow_${row.id}"),
    ) {
        Text(row.name, style = MaterialTheme.typography.titleSmall)
        Text(
            "${LocalMoneyFormatter.current.format(row.remaining)} · Archived",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A short state word in a box. */
@Composable
internal fun Pill(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}
