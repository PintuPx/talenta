package com.homebudget.app.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestionsScreen(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    vm: SuggestionsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    // At the largest fonts or on a narrow phone the quantity goes below the text.
    val stacked = LocalDensity.current.fontScale > 1.3f || LocalConfiguration.current.screenWidthDp < 360
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Suggestions")
                        Text("Items to replenish", style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = { HelpIcon(HelpIds.STOCK_FORECAST_LIMITS) },
            )
        },
        bottomBar = {
            if (state.rows.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("${state.selected} selected", style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = vm::add,
                        enabled = state.selected > 0 && !state.saving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            if (state.selected > 0) {
                                "Add selected to shopping list (${state.selected})"
                            } else {
                                "Add selected to shopping list"
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.error != null -> EmptyState(
                Icons.Filled.ErrorOutline,
                "Something went wrong",
                state.error.orEmpty(),
                Modifier.padding(padding),
            ) { TextButton(onClick = vm::tryAgain) { Text("Try again") } }
            state.rows.isEmpty() -> EmptyState(
                Icons.Outlined.Inventory2,
                "Nothing to buy now",
                "Items show here when they are running low.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(Modifier.padding(padding)) {
                items(state.rows, key = { it.uid }) { row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = row.ticked,
                            onCheckedChange = { vm.toggle(row.uid) },
                            modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = "Select ${row.name}" },
                        )
                        Icon(
                            row.iconKey?.let { CategoryIcons.of(it) } ?: Icons.Outlined.Inventory2,
                            contentDescription = null,
                            tint = row.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(Modifier.weight(1f)) {
                            SuggestionText(row) { onOpenItem(row.uid) }
                            if (stacked) QuantityStepper(row, vm)
                        }
                        if (!stacked) QuantityStepper(row, vm)
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    typing.typingUid?.let { uid ->
        val row = state.rows.firstOrNull { it.uid == uid } ?: return@let
        AlertDialog(
            onDismissRequest = vm::cancelTyping,
            title = { Text("Quantity of ${row.name}") },
            text = { TypedQuantityField(typing, row, vm) },
            confirmButton = { TypedQuantityOk(vm) },
            dismissButton = { TextButton(onClick = vm::cancelTyping) { Text("Cancel") } },
        )
    }
}

// The parts of "Quantity of ...", each on its own so tests can show them without the dialog window.

@Composable
internal fun TypedQuantityField(typing: SuggestionChoices, row: SuggestionRow, vm: SuggestionsViewModel) {
    OutlinedTextField(
        value = typing.typed,
        onValueChange = vm::setTyped,
        label = { Text("Quantity (${row.unit.label})") },
        isError = typing.typedError != null,
        supportingText = typing.typedError?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

@Composable
internal fun TypedQuantityOk(vm: SuggestionsViewModel) = TextButton(onClick = vm::acceptTyped) { Text("OK") }

/** Read as one button that opens the item. */
@Composable
private fun SuggestionText(row: SuggestionRow, onOpen: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Open ${row.name}", onClick = onOpen)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(row.name, style = MaterialTheme.typography.bodyLarge)
        listOfNotNull(row.reason, row.hint, row.buyByText).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuantityStepper(row: SuggestionRow, vm: SuggestionsViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.less(row.uid) }, enabled = row.canLess, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Remove, contentDescription = "Less ${row.name}")
        }
        val amount = row.quantityMilli?.let { amountText(it, row.unit) }
        Column(
            Modifier
                .clickable(onClickLabel = "Type quantity") { vm.startTyping(row.uid) }
                .widthIn(min = 48.dp)
                .heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) { contentDescription = amount ?: "Set quantity" },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (row.quantityMilli == null) {
                Text("Set quantity", style = MaterialTheme.typography.labelMedium)
            } else {
                Text(amount.orEmpty().substringBeforeLast(' '), style = MaterialTheme.typography.titleMedium)
            }
            Text(row.unit.label, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = { vm.more(row.uid) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Add, contentDescription = "More ${row.name}")
        }
    }
}
