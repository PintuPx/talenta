package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.rewards.StoredValueRules
import com.homebudget.app.domain.rewards.VoucherGroup
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import java.time.LocalDate

@Composable
fun VouchersScreen(
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (Long) -> Unit,
    vm: VouchersViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    VouchersContent(state, onBack, onAdd, onOpen)
}

internal fun voucherGroupTitle(group: VoucherGroup): String = when (group) {
    VoucherGroup.ACTIVE -> "Active"
    VoucherGroup.USED -> "Used"
    VoucherGroup.EXPIRED -> "Expired"
    VoucherGroup.ARCHIVED -> "Archived"
}

/** The line under a voucher's name: its shop and the date that matters now. */
internal fun voucherRowText(voucher: Voucher, today: LocalDate): String {
    fun day(date: LocalDate) = date.format(DateFormats.date)
    val used = voucher.usedOn?.takeIf { voucher.state == VoucherState.USED }
    val expiry = voucher.expiresOn
    val dates = when {
        used != null -> listOf("Used on ${day(used)}")
        expiry != null && StoredValueRules.isExpired(expiry, today) -> listOf("Expired ${day(expiry)}")
        else -> listOfNotNull(
            voucher.validFrom?.takeIf { it.isAfter(today) }?.let { "Valid from ${day(it)}" },
            expiry?.let { "Expires ${day(it)}" },
        )
    }
    return (listOf(voucher.merchant).filter { it.isNotBlank() } + dates).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VouchersContent(state: VouchersUiState, onBack: () -> Unit, onAdd: () -> Unit, onOpen: (Long) -> Unit) {
    var archivedOpen by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vouchers") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    HelpIcon(HelpIds.ACCOUNTS_VOUCHERS)
                    IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = "Add voucher") }
                },
            )
        },
    ) { padding ->
        if (state.loading) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        if (state.error != null) {
            EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error, Modifier.padding(padding))
            return@Scaffold
        }
        val nothingCurrent = state.groups.keys.all { it == VoucherGroup.ARCHIVED }
        LazyColumn(Modifier.padding(padding).fillMaxWidth()) {
            if (nothingCurrent) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Filled.ConfirmationNumber,
                        title = "No vouchers yet",
                        message = "Add vouchers to keep track of their value and expiry dates.",
                        action = { AddVoucherButton(onAdd) },
                    )
                }
            }
            state.groups.forEach { (group, vouchers) ->
                val archived = group == VoucherGroup.ARCHIVED
                val open = !archived || archivedOpen
                item(key = "group_$group") {
                    GroupHeading(
                        title = voucherGroupTitle(group),
                        count = vouchers.size,
                        open = open,
                        onToggle = if (archived) ({ archivedOpen = !archivedOpen }) else null,
                        tag = "group_${group.name.lowercase()}",
                    )
                }
                if (open) {
                    items(vouchers, key = { it.id }) { voucher ->
                        VoucherRow(voucher, state.today, showValue = group == VoucherGroup.ACTIVE, onOpen = onOpen)
                    }
                }
            }
            if (!nothingCurrent) {
                item(key = "add") {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) { AddVoucherButton(onAdd, Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun AddVoucherButton(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onAdd, modifier = modifier.heightIn(min = 48.dp).testTag("addVoucher")) { Text("Add voucher") }
}

@Composable
private fun VoucherRow(voucher: Voucher, today: LocalDate, showValue: Boolean, onOpen: (Long) -> Unit) {
    val money = LocalMoneyFormatter.current
    val detail = voucherRowText(voucher, today)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("voucher_${voucher.id}")
            .clickable(role = Role.Button) { onOpen(voucher.id) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ConfirmationNumber, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(voucher.name, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (showValue) voucher.valueMinor?.let { Text(money.format(it), style = MaterialTheme.typography.titleSmall) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
    HorizontalDivider()
}
