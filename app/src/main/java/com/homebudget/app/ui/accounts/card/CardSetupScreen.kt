package com.homebudget.app.ui.accounts.card

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.FeatureFlags
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.AmountOperatorRowUnderField
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.label
import com.homebudget.app.ui.common.rememberAmountInputController
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Credit card setup screen (row 226, M050-09), route `CardSetupRoute(id, handoff)`.
 *
 * [onDone]: close the screen (after Save, Delete, or Back).
 * [onTypeChanged]: another type was picked in the Type field; called with the [com.homebudget.app.ui.accounts.AccountEditorHandoff]
 * JSON, and the caller hands it to the Accounts screen below (back-stack key ACCOUNT_HANDOFF) and closes this one.
 */
@Composable
fun CardSetupScreen(
    onDone: () -> Unit,
    onTypeChanged: (String) -> Unit,
    vm: CardSetupViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onDone() }
    CardSetupContent(state, vm.actions(onTypeChanged), onBack = onDone)
}

/** What the card form can do; the screen body knows nothing else about the view model. */
internal class CardSetupActions(
    val setName: (String) -> Unit,
    val setLimit: (String) -> Unit,
    val commitLimit: () -> Unit,
    val limitWarning: (String) -> String?,
    val setOpening: (String) -> Unit,
    val commitOpening: () -> Unit,
    val openingWarning: (String) -> String?,
    val setBalanceDate: (LocalDate?) -> Unit,
    val setStatementDay: (Int?) -> Unit,
    val setDueAfterDays: (Int?) -> Unit,
    val setDefaultPaymentAccount: (Long?) -> Unit,
    val setIncludeInTotal: (Boolean) -> Unit,
    val setArchived: (Boolean) -> Unit,
    val setPaymentExpanded: (Boolean) -> Unit,
    val changeType: (AccountType) -> Unit,
    val save: () -> Unit,
    val delete: () -> Unit,
)

internal fun CardSetupViewModel.actions(onTypeChanged: (String) -> Unit) = CardSetupActions(
    setName = ::setName, setLimit = ::setLimit, commitLimit = ::commitLimit, limitWarning = ::limitTypingWarning,
    setOpening = ::setOpening, commitOpening = ::commitOpening, openingWarning = ::openingTypingWarning,
    setBalanceDate = ::setBalanceDate, setStatementDay = ::setStatementDay, setDueAfterDays = ::setDueAfterDays,
    setDefaultPaymentAccount = ::setDefaultPaymentAccount, setIncludeInTotal = ::setIncludeInTotal,
    setArchived = ::setArchived, setPaymentExpanded = ::setPaymentExpanded,
    changeType = { type -> changeType(type)?.let(onTypeChanged) },
    save = ::save, delete = ::deleteEditing,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CardSetupContent(state: CardSetupUiState, actions: CardSetupActions, onBack: () -> Unit) {
    val form = state.form
    val amountInput = rememberAmountInputController()
    val fmt = LocalMoneyFormatter.current
    val focusManager = LocalFocusManager.current
    var pickType by rememberSaveable { mutableStateOf(false) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickStatementDay by rememberSaveable { mutableStateOf(false) }
    var pickDueAfter by rememberSaveable { mutableStateOf(false) }
    var pickPayment by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (form == null || form.isNew) "Add credit card" else "Edit credit card") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = {
            if (form != null) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AmountOperatorRow(amountInput)
                        form.saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("cardSaveError")) }
                        Button(
                            onClick = { focusManager.clearFocus(); actions.save() },
                            enabled = !form.saving,
                            modifier = Modifier.fillMaxWidth().testTag("saveCard"),
                        ) { Text("Save Credit Card") }
                    }
                }
            }
        },
    ) { padding ->
        if (form == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Section("Card details")
            OutlinedTextField(
                value = form.name,
                onValueChange = actions.setName,
                label = { Text("Name") },
                isError = form.nameError != null,
                supportingText = form.nameError?.let { { Text(it) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("cardName"),
            )
            AmountField(
                value = form.limitText,
                onValueChange = actions.setLimit,
                onCommit = actions.commitLimit,
                label = "Credit limit (optional)",
                prefix = "",
                error = form.limitError ?: actions.limitWarning(form.limitText),
                preview = AmountExpression.evaluate(form.limitText, false, state.fractionDigits)
                    .let { amountPreview(it) { m -> fmt.format(m) } },
                decimalKeyboard = state.fractionDigits > 0,
                controller = amountInput,
                modifier = Modifier.fillMaxWidth(),
                testTag = "creditLimit",
            )
            AmountOperatorRowUnderField(amountInput, "creditLimit")
            SelectField(
                label = "Type",
                value = AccountType.CREDIT_CARD.label(),
                onClick = { focusManager.clearFocus(); pickType = true },
                modifier = Modifier.testTag("cardType"),
            )

            Section("Opening balance")
            AmountField(
                value = form.openingText,
                onValueChange = actions.setOpening,
                onCommit = actions.commitOpening,
                label = "Amount owed when you started",
                prefix = "",
                error = form.openingError ?: actions.openingWarning(form.openingText),
                preview = AmountExpression.evaluate(form.openingText, true, state.fractionDigits)
                    .let { amountPreview(it) { m -> fmt.format(m) } },
                supporting = "Enter what you owed on the card (0 if nothing). Not counted as an expense.",
                decimalKeyboard = state.fractionDigits > 0,
                controller = amountInput,
                modifier = Modifier.fillMaxWidth(),
                testTag = "openingBalance",
            )
            AmountOperatorRowUnderField(amountInput, "openingBalance")
            Row(verticalAlignment = Alignment.Top) {
                SelectField(
                    label = "Balance date",
                    value = form.balanceDate?.format(DateFormats.date).orEmpty(),
                    onClick = { focusManager.clearFocus(); pickDate = true },
                    modifier = Modifier.weight(1f).testTag("balanceDate"),
                    error = form.balanceDateError,
                    supporting = if (form.balanceDateRequired) "Starting debt only; not counted as an expense."
                    else "Optional for cards you already have. With a date, an entry dated earlier shows a warning.",
                )
                HelpIcon(HelpIds.CARD_BALANCE_DATE)
            }

            Section("Billing cycle", hint = "Optional")
            Row(verticalAlignment = Alignment.Top) {
                SelectField(
                    label = "Statement day",
                    value = form.statementDay?.let { statementDayLabel(it) }.orEmpty(),
                    onClick = { focusManager.clearFocus(); pickStatementDay = true },
                    modifier = Modifier.weight(1f).testTag("statementDay"),
                    error = form.statementDayError,
                )
                HelpIcon(HelpIds.CARD_STATEMENT_DAY)
            }
            Row(verticalAlignment = Alignment.Top) {
                SelectField(
                    label = "Payment due after",
                    value = form.dueAfterDays?.let { dueAfterLabel(it) }.orEmpty(),
                    onClick = { focusManager.clearFocus(); pickDueAfter = true },
                    modifier = Modifier.weight(1f).testTag("dueAfter"),
                    error = form.dueAfterError,
                )
                HelpIcon(HelpIds.CARD_DUE_AFTER)
            }
            if (form.statementDayError == null && form.dueAfterError == null) {
                Text(
                    "Optional. Set both the statement day and the payment due days, or leave both empty.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            val selectedSource = state.paymentSources.firstOrNull { it.id == form.defaultPaymentAccountId }
            val paymentName = selectedSource?.name
                ?: if (form.defaultPaymentAccountId != null) "Unavailable account" else null
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (form.paymentExpanded) "Collapse" else "Expand") {
                    actions.setPaymentExpanded(!form.paymentExpanded)
                }.padding(vertical = 8.dp).testTag("paymentPreferences"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Payment preferences", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text("Optional · ${paymentName ?: "Default payment account"}", style = MaterialTheme.typography.bodySmall)
                }
                Icon(if (form.paymentExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
            }
            if (form.paymentExpanded) {
                if (state.paymentSources.isEmpty()) {
                    SelectField(
                        label = "Default payment account",
                        value = "No eligible account",
                        onClick = {},
                        showArrow = false,
                        readOnlyReason = "No eligible account",
                        supporting = "Add a Cash, Savings, Current or Other account to choose one here.",
                        wrap = true,
                        modifier = Modifier.testTag("defaultPayment"),
                        error = form.paymentError,
                    )
                } else {
                    SelectField(
                        label = "Default payment account",
                        value = paymentName ?: "None",
                        onClick = { focusManager.clearFocus(); pickPayment = true },
                        supporting = "You can choose a different eligible account when recording a payment.",
                        wrap = true,
                        modifier = Modifier.testTag("defaultPayment"),
                        error = form.paymentError,
                    )
                }
            }

            ToggleRow("Include in total balance", form.includeInTotal, actions.setIncludeInTotal)
            if (!form.isNew) {
                ToggleRow("Archived (hidden from pickers)", form.archived, actions.setArchived)
                TextButton(onClick = { focusManager.clearFocus(); confirmDelete = true }) {
                    Text("Delete account", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (form == null) return
    if (pickType) {
        ChoiceDialog(
            title = "Account type",
            options = AccountType.entries.filter { FeatureFlags.INVESTMENTS || it != AccountType.INVESTMENT },
            selected = AccountType.CREDIT_CARD,
            label = { it.label() },
            onSelect = { t -> pickType = false; actions.changeType(t) },
            onDismiss = { pickType = false },
        )
    }
    if (pickStatementDay) {
        ChoiceDialog(
            title = "Statement day",
            options = listOf<Int?>(null) + (1..31).toList(),
            selected = form.statementDay,
            label = { it?.let(::statementDayLabel) ?: "None" },
            onSelect = { d -> pickStatementDay = false; actions.setStatementDay(d) },
            onDismiss = { pickStatementDay = false },
        )
    }
    if (pickDueAfter) {
        ChoiceDialog(
            title = "Payment due after",
            options = listOf<Int?>(null) + (0..60).toList(),
            selected = form.dueAfterDays,
            label = { it?.let(::dueAfterLabel) ?: "None" },
            onSelect = { d -> pickDueAfter = false; actions.setDueAfterDays(d) },
            onDismiss = { pickDueAfter = false },
        )
    }
    if (pickPayment) {
        ChoiceDialog(
            title = "Default payment account",
            options = listOf<Account?>(null) + state.paymentSources,
            selected = state.paymentSources.firstOrNull { it.id == form.defaultPaymentAccountId },
            label = { it?.name ?: "None" },
            onSelect = { a -> pickPayment = false; actions.setDefaultPaymentAccount(a?.id) },
            onDismiss = { pickPayment = false },
        )
    }
    if (pickDate) {
        BalanceDatePicker(
            initial = form.balanceDate ?: state.today,
            today = state.today,
            optional = !form.balanceDateRequired,
            onPick = { actions.setBalanceDate(it) },
            onClear = { actions.setBalanceDate(null) },
            onDismiss = { pickDate = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete account?",
            message = "Only accounts without saved records can be deleted. Accounts with history can be archived instead.",
            confirmLabel = "Delete",
            onConfirm = { confirmDelete = false; actions.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BalanceDatePicker(
    initial: LocalDate,
    today: LocalDate,
    optional: Boolean,
    onPick: (LocalDate) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            // The balance date is never after today.
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayMillis
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = {
            Row {
                if (optional) TextButton(onClick = { onClear(); onDismiss() }) { Text("No date") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    ) { DatePicker(state = picker) }
}

@Composable
private fun Section(title: String, hint: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        if (hint != null) Text(" · $hint", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

internal fun statementDayLabel(day: Int): String {
    val suffix = if (day % 100 in 11..13) "th" else when (day % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$day$suffix of every month"
}

internal fun dueAfterLabel(days: Int): String = when (days) {
    0 -> "On the statement day"
    1 -> "1 day after statement"
    else -> "$days days after statement"
}
