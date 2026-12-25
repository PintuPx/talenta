package com.homebudget.app.ui.shopping

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.R
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.BackGuard
import com.homebudget.app.ui.common.CategoryField
import com.homebudget.app.ui.common.UnitField
import com.homebudget.app.ui.common.hint
import com.homebudget.app.ui.common.label
import com.homebudget.app.ui.common.priorityColor
import com.homebudget.app.ui.common.priorityIcon
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingItemScreen(
    onDone: () -> Unit,
    vm: ShoppingItemViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var pickingPriority by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.closed) { if (state.closed) onDone() }

    BackGuard(onBack = { if (vm.dirty) BackDecision.ASK_DISCARD else BackDecision.LEAVE }, onLeave = onDone) { requestBack ->
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(if (state.editing) "Edit shopping list item" else "Add shopping list item")
                            if (!state.editing) {
                                Text(
                                    "Add an item to your household shopping list.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = requestBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (state.editing && !state.loading) {
                            IconButton(onClick = { confirmingDelete = true }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete")
                            }
                        }
                    },
                )
            },
            bottomBar = {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = requestBack, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = vm::save,
                        enabled = !state.loading && !state.saving,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("Save item") }
                }
            },
        ) { padding ->
            if (state.loading) {
                LoadingState(Modifier.padding(padding))
            } else {
                Column(
                    Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    OutlinedTextField(
                        value = state.fields.name,
                        onValueChange = vm::setName,
                        label = { Text("Item name *") },
                        placeholder = { Text("e.g. Milk") },
                        isError = state.nameError != null,
                        supportingText = state.nameError?.let { { Text(it) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.fields.quantity,
                        onValueChange = vm::setQuantity,
                        label = { Text("Quantity") },
                        isError = state.quantityError != null,
                        supportingText = state.quantityError?.let { { Text(it) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    UnitField(unit = state.unit, onSelect = vm::setUnit, noneLabel = "No unit")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SelectField(
                            label = "Priority",
                            value = state.priority.label,
                            onClick = { pickingPriority = true },
                            modifier = Modifier.weight(1f),
                            leading = {
                                Icon(
                                    priorityIcon(state.priority),
                                    contentDescription = null,
                                    tint = priorityColor(state.priority),
                                )
                            },
                        )
                        HelpIcon(HelpIds.SHOPPING_PRIORITY)
                    }
                    CategoryField(
                        label = "Category (optional)",
                        categories = state.categories,
                        selectedId = state.fields.categoryId,
                        onSelect = vm::setCategory,
                        noCategoryIcon = ImageVector.vectorResource(R.drawable.ic_shopping_basket),
                        supporting = "The category icon is reused in the shopping list.",
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SelectField(
                            label = "Buy by date (optional)",
                            value = state.buyBy?.format(DateFormats.date) ?: "Choose date",
                            onClick = { pickingDate = true },
                            modifier = Modifier.weight(1f),
                            showArrow = false,
                            leading = {
                                Icon(ImageVector.vectorResource(R.drawable.ic_calendar), contentDescription = null)
                            },
                        )
                        if (state.buyBy != null) {
                            IconButton(onClick = { vm.setBuyBy(null) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove buy by date")
                            }
                        }
                        HelpIcon(HelpIds.SHOPPING_BUY_BY)
                    }
                }
            }
        }
    }

    if (pickingPriority) {
        PriorityDialog(
            selected = state.priority,
            onSelect = {
                vm.setPriority(it)
                pickingPriority = false
            },
            onDismiss = { pickingPriority = false },
        )
    }
    if (pickingDate) {
        BuyByPicker(
            initial = state.buyBy,
            onPick = {
                vm.setBuyBy(it)
                pickingDate = false
            },
            onDismiss = { pickingDate = false },
        )
    }
    if (confirmingDelete) {
        ConfirmDialog(
            title = "Delete item?",
            message = "It is taken off the shopping list.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmingDelete = false
                vm.delete()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

/** Layout 2C: icon, name and what it means. */
@Composable
private fun PriorityDialog(selected: ShoppingPriority, onSelect: (ShoppingPriority) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Priority") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ShoppingPriority.entries.forEach { priority ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.RadioButton) { onSelect(priority) }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Icon(priorityIcon(priority), contentDescription = null, tint = priorityColor(priority))
                        Column(Modifier.weight(1f)) {
                            Text(priority.label, style = MaterialTheme.typography.titleSmall)
                            Text(priority.hint, style = MaterialTheme.typography.bodySmall)
                        }
                        if (priority == selected) Text("Selected", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BuyByPicker(initial: LocalDate?, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = initial?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val millis = picker.selectedDateMillis
                if (millis != null) onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()) else onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state = picker) }
}
