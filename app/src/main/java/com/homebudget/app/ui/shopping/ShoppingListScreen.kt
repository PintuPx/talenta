package com.homebudget.app.ui.shopping

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.R
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.TimingLabel
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.PriorityTag
import com.homebudget.app.ui.common.label
import com.homebudget.app.ui.common.priorityColor
import com.homebudget.app.ui.common.priorityIcon

private val TimingLabel.text: String
    get() = when (this) {
        TimingLabel.TODAY -> "Today"
        TimingLabel.THIS_WEEK -> "This week"
    }

/** [onCreateExpense] gets the ticked list uids. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingListScreen(
    onBack: () -> Unit,
    onAddItem: () -> Unit,
    onOpenItem: (String) -> Unit,
    onCreateExpense: (List<String>) -> Unit,
    vm: ShoppingListViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Shopping list")
                        Text("Household shopping items", style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = {
            if (!state.loading && state.error == null) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    if (state.total > 0) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(state.countText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text(
                                if (state.selected.isEmpty()) "Select items to create an expense" else "${state.selected.size} selected",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (state.selected.isEmpty()) onAddItem() else onCreateExpense(state.selected.toList())
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        if (state.selected.isEmpty()) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                            Text("Add item")
                        } else {
                            Text("Create expense (${state.selected.size})")
                        }
                    }
                }
            }
        },
    ) { padding ->
        val basket = ImageVector.vectorResource(R.drawable.ic_shopping_basket)
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.error != null -> EmptyState(
                Icons.Filled.ErrorOutline,
                "Something went wrong",
                state.error.orEmpty(),
                Modifier.padding(padding),
            ) { TextButton(onClick = vm::tryAgain) { Text("Try again") } }
            state.total == 0 -> EmptyState(
                basket,
                "Your shopping list is empty",
                "Add items you need to buy, and keep them organised in one place.",
                Modifier.padding(padding),
            )
            else -> Column(Modifier.padding(padding).fillMaxSize()) {
                OutlinedTextField(
                    value = vm.searchText,
                    onValueChange = vm::setQuery,
                    placeholder = { Text("Search items") },
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_search), contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(selected = state.filter == null, onClick = { vm.setFilter(null) }, label = { Text("All") })
                    ShoppingPriority.entries.forEach { priority ->
                        FilterChip(
                            selected = state.filter == priority,
                            onClick = { vm.setFilter(priority) },
                            label = { Text(priority.label) },
                            leadingIcon = {
                                Icon(
                                    priorityIcon(priority),
                                    contentDescription = null,
                                    tint = priorityColor(priority),
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                    }
                }
                HorizontalDivider()
                if (state.rows.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No items match")
                        TextButton(onClick = vm::clearFilters) { Text("Clear filters") }
                    }
                } else {
                    LazyColumn {
                        items(state.rows, key = { it.uid }) { row ->
                            ShoppingListRow(row, basket, onOpen = { onOpenItem(row.uid) }, onToggle = { vm.toggle(row.uid) })
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

/** Two separate touch areas: the row opens the item, the checkbox selects it. */
@Composable
private fun ShoppingListRow(row: ShoppingRow, basket: ImageVector, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val spoken = listOfNotNull(row.details.ifEmpty { null }, row.priority.label, row.timing?.text).joinToString(", ")
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onOpen)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Open ${row.name}"
                    stateDescription = spoken
                }
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                row.iconKey?.let { CategoryIcons.of(it) } ?: basket,
                contentDescription = null,
                tint = row.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column {
                Text(row.name, style = MaterialTheme.typography.bodyLarge)
                if (row.details.isNotEmpty()) {
                    Text(
                        row.details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PriorityTag(row.priority)
                row.timing?.let { Text(it.text, style = MaterialTheme.typography.labelMedium) }
            }
        }
        Checkbox(
            checked = row.selected,
            onCheckedChange = { onToggle() },
            modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = "Select ${row.name}" },
        )
    }
}
