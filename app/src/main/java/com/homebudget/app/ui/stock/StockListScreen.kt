package com.homebudget.app.ui.stock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.R
import com.homebudget.app.domain.inventory.StockSort
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockListScreen(
    onBack: () -> Unit,
    onAddItem: () -> Unit,
    onOpenItem: (String) -> Unit,
    onEditUse: (String) -> Unit,
    onOpenListItem: (String) -> Unit,
    onSuggestions: () -> Unit,
    onTrackSettings: () -> Unit,
    vm: StockListViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val today by vm.todayProvider.today.collectAsStateWithLifecycle()
    var sorting by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Stock")
                        Text("Household inventory", style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = onAddItem) { Icon(Icons.Filled.Add, contentDescription = "Add stock item") }
                    HelpIcon(HelpIds.STOCK_RECORDED_AND_ESTIMATED)
                },
            )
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
            state.total == 0 -> Column(Modifier.padding(padding).fillMaxSize()) {
                EmptyState(
                    Icons.Outlined.Inventory2,
                    "No stock items yet",
                    "Items appear when you buy them in a tracked category. Use + to add something already at home.",
                )
                TrackSettingsRow(onTrackSettings)
            }
            else -> LazyColumn(Modifier.padding(padding)) {
                item {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = vm.searchText,
                            onValueChange = vm::setQuery,
                            placeholder = { Text("Search stock items") },
                            leadingIcon = {
                                Icon(ImageVector.vectorResource(R.drawable.ic_search), contentDescription = null)
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { sorting = true }) {
                            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort")
                        }
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StockFilter.entries.forEach {
                                FilterChip(
                                    selected = state.filter == it,
                                    onClick = { vm.setFilter(it) },
                                    label = { Text(it.label) },
                                )
                            }
                        }
                        Text("Sort: ${state.sort.label}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (state.suggestions > 0) {
                    item {
                        HorizontalDivider()
                        NavigationLine("Suggestions (${state.suggestions})", onSuggestions)
                    }
                }
                item { HorizontalDivider() }
                if (state.rows.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No items match")
                            TextButton(onClick = vm::clearFilters) { Text("Clear filters") }
                        }
                    }
                }
                items(state.rows, key = { it.uid }) { row ->
                    StockRowItem(
                        row,
                        actions = listOf(
                            "View details" to { onOpenItem(row.uid) },
                            "Set stock" to { vm.setStock.open(row.uid) },
                            "Edit daily use" to { onEditUse(row.uid) },
                            row.onListUid?.let { listUid -> "Open in shopping list" to { onOpenListItem(listUid) } }
                                ?: ("Add to shopping list" to { vm.addToList(row.uid) }),
                            "Mark out of stock" to { vm.markOutOfStock(row.uid) },
                        ),
                        onOpen = { onOpenItem(row.uid) },
                    )
                    HorizontalDivider()
                }
                item {
                    Text(
                        state.countText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp),
                    )
                    TrackSettingsRow(onTrackSettings)
                }
            }
        }
    }

    if (sorting) {
        ChoiceDialog(
            title = "Sort by",
            options = StockSort.entries.toList(),
            selected = state.sort,
            label = { it.label },
            onSelect = {
                vm.setSort(it)
                sorting = false
            },
            onDismiss = { sorting = false },
        )
    }
    SetStockHost(vm.setStock, today)
}

@Composable
private fun NavigationLine(text: String, onClick: () -> Unit, icon: ImageVector? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null)
        Text(text, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun TrackSettingsRow(onClick: () -> Unit) = NavigationLine("Track stock settings", onClick, Icons.Filled.Tune)

/** A tap opens the item; a long press and the three dots open the same menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StockRowItem(row: StockListRow, actions: List<Pair<String, () -> Unit>>, onOpen: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true }, onLongClickLabel = "Show actions")
                .semantics(mergeDescendants = true) {
                    customActions = actions.map { (label, run) ->
                        CustomAccessibilityAction(label) {
                            run()
                            true
                        }
                    }
                }
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                row.iconKey?.let { CategoryIcons.of(it) } ?: Icons.Outlined.Inventory2,
                contentDescription = null,
                tint = row.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    row.secondLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (row.checkQuantity) Text("Check quantity", style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(0.7f)) {
                Text(row.quantity, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End)
                Text(
                    statusLabel(row.status),
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor(row.status),
                    textAlign = TextAlign.End,
                )
            }
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Actions for ${row.name}")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                actions.forEach { (label, run) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            menu = false
                            run()
                        },
                    )
                }
            }
        }
    }
}
