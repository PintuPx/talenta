package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.AmountOperatorRowUnderField
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.rememberAmountInputController
import java.time.LocalDate

/** The Reload form of a reloadable card, route `ReloadRoute(cardId)`. [onRepeat] opens the one repeat form. */
@Composable
fun ReloadScreen(
    onDone: () -> Unit,
    onRepeat: (ReloadRepeat) -> Unit,
    vm: ReloadViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onDone() }
    ReloadContent(
        state,
        ReloadCallbacks(
            back = onDone,
            setSource = vm::setSource,
            setAmount = vm::setAmount,
            commitAmount = { vm.commitAmount() },
            setDate = vm::setDate,
            setAccount = vm::setAccount,
            setCategory = vm::setCategory,
            setNote = vm::setNote,
            setRecordDifferent = vm::setRecordDifferent,
            repeat = onRepeat,
            save = vm::save,
        ),
    )
}

internal class ReloadCallbacks(
    val back: () -> Unit,
    val setSource: (ReloadSource) -> Unit,
    val setAmount: (String) -> Unit,
    val commitAmount: () -> Unit,
    val setDate: (LocalDate) -> Unit,
    val setAccount: (Long) -> Unit,
    val setCategory: (Long) -> Unit,
    val setNote: (String) -> Unit,
    val setRecordDifferent: (Boolean) -> Unit,
    val repeat: (ReloadRepeat) -> Unit,
    val save: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ReloadContent(state: ReloadUiState, callbacks: ReloadCallbacks) {
    val form = state.form
    val fmt = LocalMoneyFormatter.current
    val focusManager = LocalFocusManager.current
    val amountInput = rememberAmountInputController()
    var pickAccount by rememberSaveable { mutableStateOf(false) }
    var pickCategory by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (form == null) "Reload" else "Reload ${form.cardName}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = callbacks.back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = { HelpIcon(HelpIds.ACCOUNTS_RELOAD) },
            )
        },
        bottomBar = {
            if (form != null) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        AmountOperatorRow(amountInput)
                        form.errors[ReloadField.FORM]?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("reloadSaveError"))
                        }
                        FormButtons(
                            onCancel = callbacks.back,
                            onSave = { focusManager.clearFocus(); callbacks.save() },
                            saving = form.saving,
                            saveLabel = "Save reload",
                        )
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
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.semantics(mergeDescendants = true) {}.padding(16.dp).testTag("reloadRemaining")) {
                    // The top bar may shorten a long name; here it wraps.
                    Text(form.cardName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Current remaining value",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(fmt.format(form.remaining), style = MaterialTheme.typography.headlineMedium)
                }
            }

            form.due?.let { due ->
                val date = due.due.format(DateFormats.date)
                Text(
                    if (form.recordDifferent) "An extra reload. The reload due $date stays due." else "For the reload due $date",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("reloadDueLine"),
                )
                TextButton(
                    onClick = { focusManager.clearFocus(); callbacks.setRecordDifferent(!form.recordDifferent) },
                    enabled = !form.saving,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("reloadDifferent"),
                ) { Text(if (form.recordDifferent) "Record the due reload" else "Record a different reload") }
            }
            state.notice?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("reloadNotice"))
            }

            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SourceChoice("From an account", ReloadSource.ACCOUNT, form, callbacks, "reloadSourceAccount")
                SourceChoice("From outside", ReloadSource.OUTSIDE, form, callbacks, "reloadSourceOutside")
            }
            if (form.sourceLocked) {
                Text("Set by the scheduled reload.", style = MaterialTheme.typography.bodySmall)
            }

            AmountField(
                value = form.amountText,
                onValueChange = callbacks.setAmount,
                onCommit = callbacks.commitAmount,
                label = "Reload amount *",
                prefix = fmt.symbol,
                error = form.errors[ReloadField.AMOUNT] ?: typingWarning(form.amountText, state.fractionDigits),
                preview = AmountExpression.evaluate(form.amountText, false, state.fractionDigits)
                    .let { amountPreview(it) { m -> fmt.format(m) } },
                decimalKeyboard = state.fractionDigits > 0,
                controller = amountInput,
                modifier = Modifier.fillMaxWidth(),
                testTag = "reloadAmount",
            )
            AmountOperatorRowUnderField(amountInput, "reloadAmount")

            DateField(
                label = "Date *",
                date = form.date,
                today = state.today,
                onPick = callbacks.setDate,
                tag = "reloadDate",
                latest = state.today,
                error = form.errors[ReloadField.DATE],
            )

            if (form.source == ReloadSource.ACCOUNT) {
                SelectField(
                    label = "From an account *",
                    value = state.accounts.firstOrNull { it.id == form.accountId }?.name.orEmpty(),
                    onClick = { focusManager.clearFocus(); pickAccount = true },
                    modifier = Modifier.fillMaxWidth().testTag("reloadAccount"),
                    error = form.errors[ReloadField.ACCOUNT],
                    wrap = true,
                )
                Text("Amount is transferred from the selected account to this card.", style = MaterialTheme.typography.bodySmall)
            } else {
                SelectField(
                    label = "Income category *",
                    value = form.categoryId?.let { state.categoryNames[it] }.orEmpty(),
                    onClick = { focusManager.clearFocus(); pickCategory = true },
                    modifier = Modifier.fillMaxWidth().testTag("reloadCategory"),
                    error = form.errors[ReloadField.CATEGORY],
                    wrap = true,
                )
                Text("Records the incoming funds without debiting another account.", style = MaterialTheme.typography.bodySmall)
            }

            state.repeat?.let { repeat ->
                OutlinedCard(
                    onClick = { focusManager.clearFocus(); callbacks.repeat(repeat) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reloadRepeat"),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Repeat this reload", style = MaterialTheme.typography.titleSmall)
                            Text("Schedule future reloads", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            OutlinedTextField(
                value = form.note,
                onValueChange = callbacks.setNote,
                label = { Text("Note (optional)") },
                placeholder = {
                    Text(if (form.source == ReloadSource.ACCOUNT) "Add a note" else "e.g. Monthly employer allowance")
                },
                modifier = Modifier.fillMaxWidth().testTag("reloadNote"),
            )
        }
    }

    if (form == null) return
    if (pickAccount) {
        ChoiceDialog(
            title = "From an account",
            options = state.accounts,
            selected = state.accounts.firstOrNull { it.id == form.accountId },
            label = { it.name },
            onSelect = { pickAccount = false; callbacks.setAccount(it.id) },
            onDismiss = { pickAccount = false },
        )
    }
    if (pickCategory) {
        ChoiceDialog(
            title = "Income category",
            options = state.categories,
            selected = state.categories.firstOrNull { it.id == form.categoryId },
            label = { state.categoryNames[it.id] ?: it.name },
            onSelect = { pickCategory = false; callbacks.setCategory(it.id) },
            onDismiss = { pickCategory = false },
        )
    }
}

@Composable
private fun SourceChoice(label: String, source: ReloadSource, form: ReloadFormState, callbacks: ReloadCallbacks, tag: String) {
    Row(
        Modifier.heightIn(min = 48.dp).testTag(tag)
            .selectable(selected = form.source == source, enabled = !form.sourceLocked, role = Role.RadioButton) {
                callbacks.setSource(source)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = form.source == source, onClick = null, enabled = !form.sourceLocked)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Live warning under the amount; null while a sum is simply unfinished or the field is empty. */
private fun typingWarning(text: String, digits: Int): String? {
    val result = AmountExpression.evaluate(text, allowNegative = false, maxFractionDigits = digits)
    return if (result is ExpressionResult.Unfinished) null else amountWarning(result, digits)
}
