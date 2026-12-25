package com.homebudget.app.ui.stock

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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.BackGuard
import com.homebudget.app.ui.common.CategoryField
import com.homebudget.app.ui.common.UnitField

/**
 * [onExisting] gets the item that already has the typed name, [onAdded] the one just made. [onDone] is every other way
 * out, and a new item too when [onAdded] is null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddStockItemScreen(
    onDone: () -> Unit,
    onExisting: (String) -> Unit,
    onAdded: ((String) -> Unit)? = null,
    vm: AddStockItemViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.closed) {
        if (!state.closed) return@LaunchedEffect
        val existing = state.existingUid
        val added = state.addedUid
        when {
            existing != null -> onExisting(existing)
            added != null && onAdded != null -> onAdded(added)
            else -> onDone()
        }
    }
    BackGuard(onBack = { if (vm.dirty) BackDecision.ASK_DISCARD else BackDecision.LEAVE }, onLeave = onDone) { requestBack ->
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Add stock item") },
                    navigationIcon = {
                        IconButton(onClick = requestBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
                        enabled = !state.saving,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("Save item") }
                }
            },
        ) { padding ->
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(
                    value = state.fields.name,
                    onValueChange = vm::setName,
                    label = { Text("Item name *") },
                    isError = state.nameError != null,
                    supportingText = state.nameError?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                UnitField(unit = state.unit, onSelect = vm::setUnit, error = state.unitError, label = "Unit *")
                CategoryField(
                    label = "Category (optional)",
                    categories = state.categories,
                    selectedId = state.fields.categoryId,
                    onSelect = vm::setCategory,
                )
                OutlinedTextField(
                    value = state.fields.quantity,
                    onValueChange = vm::setQuantity,
                    label = { Text("Current quantity *") },
                    isError = state.quantityError != null,
                    supportingText = { Text(state.quantityError ?: "Enter 0 if none remains.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
