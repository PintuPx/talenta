package com.homebudget.app.ui.purposes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.BarTitle
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.ExpenseSummaryRow
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.PageTitleInFull
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private enum class DateEnd { FROM, TO }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurposePageScreen(
    onBack: () -> Unit,
    onOpenExpense: (Long) -> Unit,
    viewModel: PurposePageViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val deleted by viewModel.deleted.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf<DateEnd?>(null) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(deleted) { if (deleted) onBack() }
    val purpose = state.purpose
    var nameCut by remember { mutableStateOf(false) }
    val secondLine = if (purpose?.active == false) "Purpose details · Inactive" else "Purpose details"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (purpose != null) BarTitle(purpose.name, secondLine) { nameCut = it }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    HelpIcon(HelpIds.REPORTS_PURPOSE_PAGE)
                    if (purpose != null) {
                        PurposeMenu(purpose, viewModel::openRename, viewModel::setActive) { askDelete = true }
                    }
                },
            )
        },
    ) { padding ->
        val content = Modifier.padding(padding)
        when {
            state.loading -> LoadingState(content)
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error!!, content)
            state.notFound -> EmptyState(Icons.Filled.SearchOff, "Not found", "This purpose is no longer available.", content)
            !state.hasAnyExpense -> Column(content) {
                PageTitleInFull(purpose?.name.orEmpty(), secondLine, nameCut)
                EmptyState(Icons.Filled.Receipt, "No expenses yet", "Choose this purpose on an expense to see it here.")
            }
            else -> LazyColumn(content.fillMaxSize()) {
                item {
                    PageTitleInFull(purpose?.name.orEmpty(), secondLine, nameCut)
                    Heading("Date range")
                    DateModeRow("All dates", !state.chooseDates, viewModel::showAllDates)
                    DateModeRow("Choose dates", state.chooseDates, viewModel::chooseDates)
                    if (state.chooseDates) {
                        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SelectField(
                                label = "From",
                                value = state.from?.format(DateFormats.date).orEmpty(),
                                onClick = { picking = DateEnd.FROM },
                                showArrow = false,
                                wrap = true,
                            )
                            SelectField(
                                label = "To",
                                value = state.to?.format(DateFormats.date).orEmpty(),
                                onClick = { picking = DateEnd.TO },
                                showArrow = false,
                                wrap = true,
                            )
                            if (state.from != null || state.to != null) {
                                TextButton(onClick = viewModel::clearDates) { Text("Clear dates") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                item { Totals(state.spent, state.refunded, state.net) }
                if (state.expenses.isEmpty()) {
                    item { EmptyState(Icons.Filled.Receipt, "No expenses", "No expenses in these dates.") }
                } else {
                    item { Heading("By category") }
                    items(state.categories, key = { "c${it.categoryId}" }) { CategoryLine(it) }
                    item {
                        HorizontalDivider()
                        Heading("Expenses")
                    }
                    items(state.expenses, key = { "t${it.id}" }) { expense ->
                        val date = expense.date.format(DateFormats.date)
                        ExpenseSummaryRow(
                            title = expense.category,
                            detail = if (expense.forPeople.isEmpty()) date else "$date · For: ${expense.forPeople}",
                            amount = expense.amount,
                            isRefund = expense.isRefund,
                            onClick = { onOpenExpense(expense.id) },
                        )
                    }
                }
            }
        }
    }

    picking?.let { end ->
        PurposeDatePicker(
            initial = (if (end == DateEnd.FROM) state.from else state.to) ?: LocalDate.now(),
            onPick = { if (end == DateEnd.FROM) viewModel.setFrom(it) else viewModel.setTo(it) },
            onDismiss = { picking = null },
        )
    }
    state.editor?.let {
        PurposeNameDialog(it, viewModel::setName, viewModel::save, viewModel::makeMatchActive, viewModel::dismiss)
    }
    if (askDelete && purpose != null) {
        DeletePurposeDialog(
            purpose.name,
            onConfirm = { askDelete = false; viewModel.delete() },
            onDismiss = { askDelete = false },
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun DateModeRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Totals(spent: Long, refunded: Long, net: Long) {
    val fmt = LocalMoneyFormatter.current
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("Net cost", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(fmt.format(net), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("purposeNet"))
        Text(
            "Spent ${fmt.format(spent)} · Refunds ${fmt.format(refunded)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CategoryLine(line: CategoryNet) {
    val fmt = LocalMoneyFormatter.current
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(line.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(fmt.format(line.net), style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PurposeDatePicker(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val picker = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state = picker) }
}
