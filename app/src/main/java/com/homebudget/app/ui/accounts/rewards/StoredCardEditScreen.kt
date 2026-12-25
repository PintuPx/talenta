package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.AmountOperatorRowUnderField
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.rememberAmountInputController
import java.time.LocalDate

@Composable
fun StoredCardEditScreen(onDone: () -> Unit, vm: StoredCardEditViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onDone() }
    StoredCardEditContent(
        state,
        StoredCardEditActions(
            setName = { vm.setName(it) },
            setValue = { vm.setValue(it) },
            commitValue = { vm.commitValue() },
            valueWarning = vm::valueTypingWarning,
            setExpiresOn = { vm.setExpiresOn(it) },
            setIncludeInTotal = { vm.setIncludeInTotal(it) },
            save = vm::save,
            cancel = onDone,
        ),
    )
}

internal class StoredCardEditActions(
    val setName: (String) -> Unit,
    val setValue: (String) -> Unit,
    val commitValue: () -> Unit,
    val valueWarning: (String) -> String?,
    val setExpiresOn: (LocalDate?) -> Unit,
    val setIncludeInTotal: (Boolean) -> Unit,
    val save: () -> Unit,
    val cancel: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoredCardEditContent(state: StoredCardEditUiState, actions: StoredCardEditActions) {
    val form = state.form
    val amountInput = rememberAmountInputController()
    val fmt = LocalMoneyFormatter.current
    val focusManager = LocalFocusManager.current
    val kind = if (form?.type == AccountType.RELOADABLE_CARD) "reloadable card" else "gift card"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { if (form != null) Text(if (form.isNew) "Add $kind" else "Edit $kind") },
                navigationIcon = {
                    IconButton(onClick = actions.cancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = { AmountOperatorRow(amountInput) },
    ) { padding ->
        if (form == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = form.name,
                onValueChange = actions.setName,
                label = { Text("Name *") },
                isError = form.nameError != null,
                supportingText = form.nameError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().testTag("cardName"),
            )
            AmountField(
                value = form.valueText,
                onValueChange = actions.setValue,
                onCommit = actions.commitValue,
                label = if (form.isNew) "Remaining value" else "Starting value",
                prefix = "",
                error = form.valueError ?: actions.valueWarning(form.valueText),
                preview = AmountExpression.evaluate(form.valueText, true, state.fractionDigits)
                    .let { amountPreview(it) { m -> fmt.format(m) } },
                decimalKeyboard = state.fractionDigits > 0,
                controller = amountInput,
                modifier = Modifier.fillMaxWidth(),
                testTag = "cardValue",
            )
            AmountOperatorRowUnderField(amountInput, "cardValue")
            if (!form.isNew) {
                Column(Modifier.testTag("cardRemaining")) {
                    DetailLine("Remaining value", state.remaining?.let { fmt.format(it) }.orEmpty())
                }
            }
            DateField(
                label = "Expiry date (optional)",
                date = form.expiresOn,
                today = state.today,
                onPick = { focusManager.clearFocus(); actions.setExpiresOn(it) },
                tag = "cardExpiry",
                onClear = { actions.setExpiresOn(null) },
                supporting = "Leave blank if there is no known expiry date.",
            )
            SwitchRow(
                label = "Include in total balance",
                checked = form.includeInTotal,
                onChange = actions.setIncludeInTotal,
                tag = "cardIncludeInTotal",
                supporting = "Include this card's remaining value in Accounts total.",
            )
            form.saveError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("cardSaveError"))
            }
            FormButtons(
                onCancel = actions.cancel,
                onSave = { focusManager.clearFocus(); actions.save() },
                saving = form.saving,
            )
        }
    }
}
