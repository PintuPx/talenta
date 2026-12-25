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
fun VoucherEditScreen(
    onDone: () -> Unit,
    vm: VoucherEditViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onDone() }
    VoucherEditContent(
        state,
        VoucherEditActions(
            setName = vm::setName, setShop = vm::setShop, setValue = vm::setValue, commitValue = vm::commitValue,
            valueWarning = vm::valueTypingWarning, setValidFrom = vm::setValidFrom, setExpiresOn = vm::setExpiresOn,
            setNote = vm::setNote, save = vm::save, cancel = onDone,
        ),
    )
}

internal class VoucherEditActions(
    val setName: (String) -> Unit,
    val setShop: (String) -> Unit,
    val setValue: (String) -> Unit,
    val commitValue: () -> Unit,
    val valueWarning: (String) -> String?,
    val setValidFrom: (LocalDate?) -> Unit,
    val setExpiresOn: (LocalDate?) -> Unit,
    val setNote: (String) -> Unit,
    val save: () -> Unit,
    val cancel: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoucherEditContent(state: VoucherEditUiState, actions: VoucherEditActions) {
    val form = state.form
    val amountInput = rememberAmountInputController()
    val money = LocalMoneyFormatter.current
    val focus = LocalFocusManager.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (form == null || form.isNew) "Add voucher" else "Edit voucher") },
                navigationIcon = {
                    IconButton(onClick = actions.cancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = { if (form != null) AmountOperatorRow(amountInput) },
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
                placeholder = { Text("Enter voucher name") },
                isError = form.nameError != null,
                supportingText = form.nameError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().testTag("voucherName"),
            )
            OutlinedTextField(
                value = form.shop,
                onValueChange = actions.setShop,
                label = { Text("Shop") },
                placeholder = { Text("Enter shop name") },
                modifier = Modifier.fillMaxWidth().testTag("voucherShop"),
            )
            AmountField(
                value = form.valueText,
                onValueChange = actions.setValue,
                onCommit = actions.commitValue,
                label = "Value (optional, ${money.symbol})",
                prefix = "",
                error = form.valueError ?: actions.valueWarning(form.valueText),
                preview = amountPreview(AmountExpression.evaluate(form.valueText, false, state.fractionDigits)) { money.format(it) },
                decimalKeyboard = state.fractionDigits > 0,
                controller = amountInput,
                modifier = Modifier.fillMaxWidth(),
                testTag = "voucherValue",
            )
            AmountOperatorRowUnderField(amountInput, "voucherValue")
            DateField(
                label = "Valid from", date = form.validFrom, today = state.today,
                onPick = { focus.clearFocus(); actions.setValidFrom(it) }, tag = "validFrom",
                onClear = { actions.setValidFrom(null) },
            )
            DateField(
                label = "Expiry date (optional)", date = form.expiresOn, today = state.today,
                onPick = { focus.clearFocus(); actions.setExpiresOn(it) }, tag = "expiresOn",
                onClear = { actions.setExpiresOn(null) }, error = form.expiryError,
            )
            OutlinedTextField(
                value = form.note,
                onValueChange = actions.setNote,
                label = { Text("Note (optional)") },
                placeholder = { Text("Add a note") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth().testTag("voucherNote"),
            )
            form.saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("saveError")) }
            FormButtons(onCancel = actions.cancel, onSave = { focus.clearFocus(); actions.save() }, saving = form.saving)
        }
    }
}
