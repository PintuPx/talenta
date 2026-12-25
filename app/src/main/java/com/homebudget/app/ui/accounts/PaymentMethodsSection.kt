package com.homebudget.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.BackGuard
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.label

private fun PaymentMethodType.icon(): ImageVector = when (this) {
    PaymentMethodType.UPI -> Icons.Filled.PhoneAndroid
    PaymentMethodType.CARD -> Icons.Filled.CreditCard
    PaymentMethodType.WALLET_APP -> Icons.Filled.AccountBalanceWallet
    PaymentMethodType.NET_BANKING -> Icons.Filled.Language
    PaymentMethodType.CASH -> Icons.Filled.Payments
    PaymentMethodType.OTHER -> Icons.Filled.MoreHoriz
}

/**
 * The "Payment methods" part of an account's page: the methods linked to [accountId], active first.
 * [canAdd] is false for an archived account.
 */
@Composable
fun PaymentMethodsSection(
    state: PaymentMethodsUiState,
    accountId: Long,
    canAdd: Boolean,
    onAdd: () -> Unit,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
    emptyText: String = "No payment methods yet.",
) {
    val methods = (state.active + state.inactive).filter { accountId in it.accountIds }
    Column(modifier.fillMaxWidth().testTag("paymentMethodsSection")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Payment methods",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            HelpIcon(HelpIds.PAYMENT_METHODS_ABOUT)
            if (canAdd) {
                TextButton(
                    onClick = onAdd,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "Add payment method" }
                        .testTag("addPaymentMethod"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("Add")
                }
            }
        }
        Text(
            "Methods used to pay from this account",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        when {
            state.loading -> CircularProgressIndicator(Modifier.padding(16.dp))
            state.error != null && state.editor == null -> ErrorLine(state.error, Modifier.padding(16.dp))
            methods.isEmpty() -> Text(emptyText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            else -> methods.forEach { m ->
                MethodRow(m, isDefault = accountId in m.defaultAccountIds, onClick = { onOpen(m.id) })
            }
        }
    }
}

/** Methods without any account, on the Accounts page; shows nothing when there is none (L6-5). */
@Composable
fun NotLinkedMethods(state: PaymentMethodsUiState, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) {
    val methods = (state.active + state.inactive).filter { it.accountIds.isEmpty() }
    if (methods.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Text(
            "Not linked to an account",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
        )
        methods.forEach { m -> MethodRow(m, isDefault = false, onClick = { onOpen(m.id) }) }
    }
}

/** One 48 dp target, read by TalkBack as one item; state and default are words. */
@Composable
private fun MethodRow(method: PaymentMethod, isDefault: Boolean, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier
            .clickable(role = Role.Button, onClickLabel = "Edit ${method.name}", onClick = onClick)
            .testTag("methodRow_${method.id}"),
        leadingContent = { Icon(method.type.icon(), contentDescription = null) },
        supportingContent = {
            Text(
                buildString {
                    append(method.type.label())
                    append(if (method.active) " · Active" else " · Inactive")
                    if (isDefault) append(" · Default")
                },
            )
        },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
    ) { Text(method.name) }
}

@Composable
private fun ErrorLine(message: String, modifier: Modifier = Modifier) {
    Row(
        modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Text(message, color = MaterialTheme.colorScheme.error)
    }
}

/** The Add payment method form, which is also the Edit form. Shows nothing while no form is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentMethodEditorScreen(state: PaymentMethodsUiState, viewModel: PaymentMethodsViewModel) {
    val form = state.editor ?: return
    val isNew = form.id == 0L
    var pickType by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val type = PaymentMethodType.entries.firstOrNull { it.name == form.type }
    val stored = (state.active + state.inactive).firstOrNull { it.id == form.id }
    // Investment accounts are never offered; an archived account only while it is already linked.
    val accounts = state.accounts.filter {
        PaymentMethodRules.isEligible(it.type) && (!it.archived || it.id in stored?.accountIds.orEmpty())
    }
    val mayHaveNone = !isNew && stored?.accountIds?.isEmpty() == true
    val opened = state.accounts.firstOrNull { it.id == form.openedFromAccountId && !it.archived }

    BackGuard(
        onBack = { if (viewModel.hasChanges()) BackDecision.ASK_DISCARD else BackDecision.LEAVE },
        onLeave = viewModel::dismiss,
    ) { requestBack ->
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (isNew) "Add payment method" else "Edit payment method") },
                    navigationIcon = {
                        IconButton(onClick = requestBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = { HelpIcon(HelpIds.PAYMENT_METHODS_CREATE) },
                )
            },
        ) { padding ->
            if (state.loading) {
                LoadingState(Modifier.padding(padding))
                return@Scaffold
            }
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Add a method you use to pay from your accounts.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = form.name,
                    onValueChange = viewModel::setName,
                    label = { Text("Name") },
                    placeholder = { Text("e.g. Google Pay, PhonePe, Cash") },
                    supportingText = { Text("Choose any name. You can add bank apps, cards, wallets or other methods.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("methodName"),
                )
                SelectField(
                    label = "Type",
                    value = type?.label().orEmpty(),
                    onClick = { focusManager.clearFocus(); pickType = true },
                    modifier = Modifier.testTag("methodType"),
                )
                Text(
                    "Available for accounts",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                )
                accounts.forEach { account ->
                    val checked = account.id in form.accountIds
                    CheckRow(
                        label = if (account.archived) "${account.name} (Archived)" else account.name,
                        checked = checked,
                        enabled = !(checked && form.accountIds.size == 1 && !mayHaveNone),
                        tag = "methodAccount_${account.id}",
                        onChange = { viewModel.toggleAccount(account.id) },
                    )
                }
                if (!mayHaveNone) {
                    Text("A method needs at least one account.", style = MaterialTheme.typography.bodySmall)
                }
                if (opened != null) {
                    CheckRow(
                        label = "Make default for ${opened.name}",
                        checked = form.makeDefault && form.active,
                        enabled = form.active && opened.id in form.accountIds,
                        tag = "methodDefault",
                        onChange = { viewModel.setDefault(it) },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Used as the suggested method when recording a payment from this account.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        HelpIcon(HelpIds.PAYMENT_METHODS_DEFAULT_ACCOUNT)
                    }
                }
                if (!isNew) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = form.active, role = Role.Switch, onValueChange = viewModel::setActive)
                            .testTag("methodActive"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Active", modifier = Modifier.weight(1f))
                        Switch(checked = form.active, onCheckedChange = null)
                    }
                }
                state.error?.let { ErrorLine(it) }
                Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Save payment method")
                }
                OutlinedButton(onClick = requestBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
                if (!isNew) {
                    TextButton(
                        onClick = { focusManager.clearFocus(); confirmDelete = true },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Delete payment method", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    if (pickType) {
        ChoiceDialog(
            title = "Payment method type",
            options = PaymentMethodType.entries.toList(),
            selected = type,
            label = { it.label() },
            onSelect = { viewModel.setType(it); pickType = false },
            onDismiss = { pickType = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete payment method?",
            message = "Only a method that no expense or bill has used can be deleted. Others can be made inactive instead.",
            confirmLabel = "Delete",
            onConfirm = { confirmDelete = false; viewModel.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, modifier = Modifier.weight(1f))
    }
}
