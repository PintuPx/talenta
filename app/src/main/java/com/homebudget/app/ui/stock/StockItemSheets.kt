package com.homebudget.app.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.common.CategorySheet
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.UnitField
import com.homebudget.app.ui.common.pickable

/** Whatever sheet or dialog the item page has open. */
@Composable
internal fun StockItemDialogs(state: StockItemUiState, item: StockItemDetails, vm: StockItemViewModel) {
    val d = state.dialog ?: return
    val name = item.ref.name
    when (d.kind) {
        ItemDialogKind.LOW_LEVEL -> FormSheet("Low stock level", vm::save, vm::dismiss) {
            Field("Low stock level (${item.ref.unit.label})", d.text, vm::setText, d.error, "Leave empty for none.")
        }
        ItemDialogKind.KEEP_DAYS -> FormSheet("Keep enough for", vm::save, vm::dismiss) {
            Field("Days", d.text, vm::setText, d.error, "Leave empty for none.", KeyboardType.Number)
        }
        ItemDialogKind.PACK -> FormSheet("Pack size", vm::save, vm::dismiss) {
            Field("One pack holds", d.text, vm::setText, d.error, "Leave empty for none.")
            UnitField(
                unit = LineQuantity.unitOf(d.unit),
                onSelect = { it?.let(vm::setDialogUnit) },
                options = StockUnit.entries.filter { it != StockUnit.PACK },
            )
        }
        ItemDialogKind.NOTE -> FormSheet("Note", vm::save, vm::dismiss) {
            Field("Note", d.text, vm::setText, d.error, null, KeyboardType.Text, singleLine = false)
        }
        ItemDialogKind.RENAME -> FormSheet("Rename", vm::save, vm::dismiss) {
            Field("Item name", d.text, vm::setText, d.error, null, KeyboardType.Text)
        }
        ItemDialogKind.WASTED, ItemDialogKind.RETURNED -> {
            val title = if (d.kind == ItemDialogKind.WASTED) "Wasted" else "Returned"
            FormSheet(title, vm::save, vm::dismiss) {
                val recorded = item.recorded.milli
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(
                        "Quantity",
                        d.text,
                        vm::setText,
                        d.error,
                        recorded?.let { "Up to " + amountText(it, item.ref.unit) },
                        modifier = Modifier.weight(1f),
                    )
                    UnitField(
                        unit = LineQuantity.unitOf(d.unit) ?: item.ref.unit,
                        onSelect = { it?.let(vm::setDialogUnit) },
                        options = unitsOfKind(item.ref.unit),
                        modifier = Modifier.width(112.dp),
                    )
                }
            }
        }
        ItemDialogKind.USE -> FormSheet("Daily use", vm::save, vm::dismiss) {
            val values = vm.useValues(item, d)
            Text("Enter the use or how long it lasts. The other is worked out.")
            Text("Stock: " + stockText(shownStock(item, state.today), item.ref.unit))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(
                    "Use",
                    values.use,
                    vm::setText,
                    d.error.takeIf { !d.typedLasts },
                    "Worked out".takeIf { d.typedLasts && values.use.isNotEmpty() },
                    modifier = Modifier.weight(1f),
                )
                UnitField(
                    unit = LineQuantity.unitOf(d.unit) ?: item.ref.unit,
                    onSelect = { it?.let(vm::setDialogUnit) },
                    options = unitsOfKind(item.ref.unit),
                    modifier = Modifier.width(112.dp),
                )
            }
            Field("Per (days)", values.days, vm::setDays, null, null, KeyboardType.Number)
            Field(
                "Lasts for (days)",
                values.lasts,
                vm::setLasts,
                d.error.takeIf { d.typedLasts },
                "Worked out".takeIf { !d.typedLasts && values.lasts.isNotEmpty() },
                KeyboardType.Number,
            )
        }
        ItemDialogKind.UNIT -> ChoiceDialog(
            title = "Unit",
            options = StockUnit.entries.toList(),
            selected = item.ref.unit,
            label = { it.label },
            onSelect = vm::setUnit,
            onDismiss = vm::dismiss,
        )
        ItemDialogKind.CATEGORY -> CategorySheet(
            categories = pickable(state.categories, item.settings.categoryId),
            selectedId = item.settings.categoryId,
            onSelect = { vm.setCategory(it.id) },
            onManage = null,
            onDismiss = vm::dismiss,
        )
        ItemDialogKind.MERGE -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text("Same as another item") },
            text = {
                Column {
                    Text("Choose the item that $name is another name for.")
                    d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.mergeCandidates.isEmpty()) Text("No other item has a unit of this kind.")
                    LazyColumn {
                        items(state.mergeCandidates, key = { it.uid }) { other ->
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.chooseMergeTarget(other) }.heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) { Text(other.name) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = vm::dismiss) { Text("Cancel") } },
        )
        ItemDialogKind.MERGE_AMOUNT -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text("How much do you have now?") },
            text = { MergeAmountText(d, item, vm) },
            confirmButton = { MergeAmountSave(vm) },
            dismissButton = { MergeAmountCancelOrSkip(vm) },
        )
        ItemDialogKind.NOT_STOCK -> ConfirmDialog(
            title = "Not a stock item?",
            message = "$name is removed from your stock and not added again. Expenses are not changed.",
            confirmLabel = "Not a stock item",
            onConfirm = vm::notAStockItem,
            onDismiss = vm::dismiss,
        )
        ItemDialogKind.ARCHIVE -> ConfirmDialog(
            title = "Archive item?",
            message = "It leaves the Stock list and suggestions. Its history is kept.",
            confirmLabel = "Archive",
            onConfirm = vm::archive,
            onDismiss = vm::dismiss,
            destructive = false,
        )
    }
}

// The parts of "How much do you have now?", each on its own so tests can show them without the dialog window.

@Composable
internal fun MergeAmountText(d: ItemDialog, item: StockItemDetails, vm: StockItemViewModel) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${item.ref.name} and ${d.targetName} were both counted. Enter what you have of both together.")
        val unit = LineQuantity.unitOf(d.unit) ?: item.ref.unit
        Field("Amount now (${unit.label})", d.text, vm::setText, d.error, "Enter 0 if none remains.")
        Text("Skip uses the later of the two counts.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun MergeAmountSave(vm: StockItemViewModel) = TextButton(onClick = vm::save) { Text("Save") }

@Composable
internal fun MergeAmountCancelOrSkip(vm: StockItemViewModel) = Row {
    TextButton(onClick = vm::dismiss) { Text("Cancel") }
    TextButton(onClick = vm::skipMergeAmount) { Text("Skip") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormSheet(title: String, onSave: () -> Unit, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                Button(onClick = onSave, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save") }
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    error: String?,
    supporting: String?,
    keyboard: KeyboardType = KeyboardType.Decimal,
    modifier: Modifier = Modifier.fillMaxWidth(),
    singleLine: Boolean = true,
) {
    val below = error ?: supporting
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        isError = error != null,
        supportingText = below?.let { { Text(it) } },
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier,
    )
}
