package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.payment.AccountChoiceGroup

/**
 * The method an entry already has, when it can no longer be chosen; shown as an extra first row.
 * [mark] is "Inactive" or "Not linked".
 */
data class StoredChoice(val account: Account, val method: PaymentMethod, val mark: String)

/**
 * The Account field of an expense or a bill: its list also offers the payment methods of each account.
 * One tap records the account and the method together.
 */
@Composable
fun AccountMethodField(
    label: String,
    groups: List<AccountChoiceGroup>,
    selectedAccount: Account?,
    selectedMethod: PaymentMethod?,
    selectedMark: String?,
    storedChoice: StoredChoice?,
    isRefund: Boolean,
    error: String?,
    /** Why the field can't be changed (closed month, scanned bill); null = it can. TalkBack reads it. */
    readOnlyReason: String?,
    onPick: (accountId: Long, methodId: Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val value = selectedMethod?.name ?: selectedAccount?.name ?: ""
    val below = selectedMethod?.let {
        listOfNotNull(selectedAccount?.let { a -> "From ${a.name}" }, selectedMark).joinToString(" · ").ifEmpty { null }
    }
    SelectField(
        label = label,
        value = value,
        onClick = {
            // Ends amount typing first, as the other pickers of the form do.
            focusManager.clearFocus()
            open = true
        },
        error = error,
        supporting = below,
        leading = selectedAccount?.let { a -> { Icon(a.type.icon(), contentDescription = null) } },
        modifier = modifier,
        readOnlyReason = readOnlyReason,
        wrap = true,
        spokenValue = below?.let { "$value, ${it.replace(" · ", ", ").replaceFirst("From ", "from ")}" },
    )

    if (open && readOnlyReason == null) {
        fun pick(accountId: Long, methodId: Long?) {
            open = false
            onPick(accountId, methodId)
        }
        fun isSelected(accountId: Long, methodId: Long?) =
            selectedAccount?.id == accountId && selectedMethod?.id == methodId

        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                LazyColumn {
                    storedChoice?.let { stored ->
                        item {
                            ChoiceRow(
                                name = stored.method.name,
                                detail = "${stored.method.type.label()} · From ${stored.account.name} · ${stored.mark}",
                                spoken = "${stored.method.name}, ${stored.method.type.label()}, " +
                                    "from ${stored.account.name}, ${stored.mark}",
                                selected = isSelected(stored.account.id, stored.method.id),
                                indented = false,
                                tag = "accountChoice_${stored.account.id}_${stored.method.id}",
                                onClick = { pick(stored.account.id, stored.method.id) },
                            )
                        }
                    }
                    groups.forEach { group ->
                        val account = group.account
                        item {
                            // A refund can come back to any account, so none is only a heading then.
                            if (group.selectable || isRefund) {
                                ChoiceRow(
                                    name = account.name,
                                    detail = null,
                                    spoken = null,
                                    selected = isSelected(account.id, null),
                                    indented = false,
                                    tag = "accountChoice_${account.id}",
                                    onClick = { pick(account.id, null) },
                                )
                            } else if (group.methods.isNotEmpty()) {
                                Text(
                                    account.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 4.dp, top = 12.dp, bottom = 4.dp)
                                        .semantics { heading() }
                                        .testTag("accountChoice_${account.id}"),
                                )
                            }
                        }
                        group.methods.forEach { method ->
                            item {
                                val isDefault = method.id == group.defaultMethodId
                                val type = method.type.label()
                                ChoiceRow(
                                    name = method.name,
                                    detail = if (isDefault) "$type · Default" else type,
                                    spoken = listOfNotNull(
                                        method.name, type, "from ${account.name}", "default".takeIf { isDefault },
                                    ).joinToString(", "),
                                    selected = isSelected(account.id, method.id),
                                    indented = true,
                                    tag = "accountChoice_${account.id}_${method.id}",
                                    onClick = { pick(account.id, method.id) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        )
    }
}

/** One choice, read by TalkBack as one; [spoken] replaces the texts shown, and the selected state is added to it. */
@Composable
private fun ChoiceRow(
    name: String,
    detail: String?,
    spoken: String?,
    selected: Boolean,
    indented: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier)
            .testTag(tag)
            .padding(start = if (indented) 28.dp else 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(12.dp))
        Column {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
