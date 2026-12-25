package com.homebudget.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** What + on the Accounts page can add, in the order shown. */
enum class AddNewKind(val title: String, val description: String, val icon: ImageVector) {
    BANK("Bank or cash account", "Track money held in a bank or as cash.", Icons.Filled.AccountBalance),
    CREDIT_CARD("Credit card", "Track a credit account.", Icons.Filled.CreditCard),
    GIFT_CARD("Gift card", "Track a gift card and any remaining value.", Icons.Filled.CardGiftcard),
    RELOADABLE_CARD("Reloadable card", "Track a card that can be topped up.", Icons.Filled.AccountBalanceWallet),
    VOUCHER("Voucher", "Track validity and whether it has been used.", Icons.Filled.ConfirmationNumber),
    REWARD_PROGRAM("Reward program", "Track points and program details.", Icons.Filled.WorkspacePremium),
}

/** The choice of record type. It holds no state and saves nothing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddNewScreen(onBack: () -> Unit, onPick: (AddNewKind) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add new") },
                actions = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(
                "Choose what you want to add",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            AddNewKind.entries.forEach { kind ->
                HorizontalDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .testTag("addNew_${kind.name}")
                        .clickable(role = Role.Button) { onPick(kind) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(kind.icon, contentDescription = null)
                    Column(Modifier.weight(1f)) {
                        Text(kind.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            kind.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }
        }
    }
}
