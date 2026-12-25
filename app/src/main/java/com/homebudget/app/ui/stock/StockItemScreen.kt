package com.homebudget.app.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.domain.inventory.ForecastRules
import com.homebudget.app.domain.inventory.StockActivity
import com.homebudget.app.domain.inventory.StockActivityKind
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.Suggestion
import com.homebudget.app.domain.model.pathLabel
import com.homebudget.app.domain.report.PurchaseSource
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockItemScreen(
    onBack: () -> Unit,
    onOpenListItem: (String) -> Unit,
    onOpenPurchase: (PurchaseSource) -> Unit,
    vm: StockItemViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val dialog by vm.dialog.collectAsStateWithLifecycle()
    val item = state.item
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(state.closed) { if (state.closed) onBack() }

    val category = item?.settings?.categoryId?.let { id -> state.categories.associateBy { it.id }.pathLabel(id) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(item?.ref?.name.orEmpty())
                        Text(
                            listOfNotNull("Stock item", category).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    HelpIcon(HelpIds.STOCK_RECORDED_AND_ESTIMATED)
                    if (item != null) {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                val choose: (ItemDialogKind) -> Unit = {
                                    menu = false
                                    vm.open(it)
                                }
                                DropdownMenuItem(
                                    text = { Text("Mark out of stock") },
                                    onClick = {
                                        menu = false
                                        vm.markOutOfStock()
                                    },
                                )
                                DropdownMenuItem(text = { Text("Rename") }, onClick = { choose(ItemDialogKind.RENAME) })
                                if (item.verified) {
                                    DropdownMenuItem(
                                        text = { Text("Same as another item") },
                                        onClick = { choose(ItemDialogKind.MERGE) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Not a stock item") },
                                        onClick = { choose(ItemDialogKind.NOT_STOCK) },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (state.error != null) {
            EmptyState(
                Icons.Filled.ErrorOutline,
                "Something went wrong",
                state.error.orEmpty(),
                Modifier.padding(padding),
            ) { TextButton(onClick = vm::tryAgain) { Text("Try again") } }
        } else if (item == null) {
            LoadingState(Modifier.padding(padding))
        } else {
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!item.verified) Verification(vm)
                CurrentStock(item, state.today, onSetStock = { vm.setStock.open(item.ref.uid) }, onOpenPurchase)
                HorizontalDivider()
                UseAndForecast(item, state.today, onEditUse = { vm.open(ItemDialogKind.USE) })
                HorizontalDivider()
                Settings(item, category, vm::open)
                HorizontalDivider()
                Activities(item, onOpenPurchase)
                HorizontalDivider()
                Actions(item, vm, onOpenListItem)
            }
            StockItemDialogs(state.copy(dialog = dialog), item, vm)
        }
    }
    SetStockHost(vm.setStock, state.today)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Verification(vm: StockItemViewModel) {
    Column {
        Text("New item from a purchase. Is this a stock item?")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::verify) { Text("Verify") }
            OutlinedButton(onClick = { vm.open(ItemDialogKind.MERGE) }) { Text("Same as another item") }
            OutlinedButton(onClick = { vm.open(ItemDialogKind.NOT_STOCK) }) { Text("Not a stock item") }
        }
    }
    HorizontalDivider()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurrentStock(
    item: StockItemDetails,
    today: LocalDate,
    onSetStock: () -> Unit,
    onOpenPurchase: (PurchaseSource) -> Unit,
) {
    val shown = shownStock(item, today)
    Text("Current stock", style = MaterialTheme.typography.labelMedium)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stockText(shown, item.ref.unit), style = MaterialTheme.typography.headlineSmall)
        Text(statusLabel(item.status), color = statusColor(item.status))
    }
    val counted = item.lastCountedAt
    Text(
        when {
            counted != null -> "Last counted " + counted.toLocalDate().format(DateFormats.date)
            item.recorded.milli != null -> "From purchases, not counted yet"
            else -> "Set stock to start"
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    if (counted != null && shown.estimated) {
        TextButton(onClick = onSetStock) { Text("Estimate. Confirm by counting") }
    }
    if (item.status == StockStatus.LOW && shown.milli == 0L) Text("May have run out")
    if (item.recorded.checkQuantity) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val source = item.checkPurchase
            if (source != null) {
                TextButton(onClick = { onOpenPurchase(source) }) { Text("Check quantity") }
            } else {
                Text("Check quantity")
            }
            HelpIcon(HelpIds.STOCK_CHECK_QUANTITY)
        }
    }
    if (!item.tracked) Text("Purchases don't update this item")
}

@Composable
private fun UseAndForecast(item: StockItemDetails, today: LocalDate, onEditUse: () -> Unit) {
    val use = item.use
    Text("Daily use", style = MaterialTheme.typography.labelMedium)
    Text(
        when {
            use == null -> "Add daily use to estimate"
            use.quantity.milli == 0L -> "Not used regularly"
            use.days == 1 -> amountText(use.quantity.milli, use.quantity.unit) + " a day"
            else -> amountText(use.quantity.milli, use.quantity.unit) + " per ${daysText(use.days)}"
        },
    )
    TextButton(onClick = onEditUse) { Text("Edit") }
    if (use == null) return
    val forecast = item.forecast
    forecast.lastsDays?.let { days ->
        Text("Lasts for", style = MaterialTheme.typography.labelMedium)
        Text(
            if (days >= ForecastRules.MAX_DAYS && forecast.lastsUntil == null) {
                "More than ${daysText(ForecastRules.MAX_DAYS)}"
            } else {
                "About " + daysText(days)
            },
        )
        Text("Calculated from stock", style = MaterialTheme.typography.bodySmall)
    }
    val until = forecast.lastsUntil
    val buyBy = forecast.buyBy
    val suggestion = item.suggestion
    if (until == null && buyBy == null) return
    Text("Forecast", style = MaterialTheme.typography.titleSmall)
    until?.let { ValueLine("Lasts until", it.format(DateFormats.date)) }
    buyBy?.let { ValueLine("Buy by", dayOrToday(it, today)) }
    when (suggestion) {
        is Suggestion.Amount ->
            ValueLine("Suggested quantity", amountText(suggestion.quantity.milli, suggestion.quantity.unit))
        Suggestion.BelowLowLevel -> {
            ValueLine("Suggested quantity", "Set quantity")
            Text("Keep enough for is below the low stock level", style = MaterialTheme.typography.bodySmall)
        }
        Suggestion.OnlyCoversLowLevel -> {
            ValueLine("Suggested quantity", "Set quantity")
            Text("Keep enough for only covers the low stock level", style = MaterialTheme.typography.bodySmall)
        }
        Suggestion.NotAvailable -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueLine(label: String, value: String, modifier: Modifier = Modifier, arrow: Boolean = false) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, modifier = Modifier.padding(end = 8.dp))
            Text(value)
        }
        if (arrow) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun Settings(item: StockItemDetails, category: String?, open: (ItemDialogKind) -> Unit) {
    val s = item.settings
    Text("Item settings", style = MaterialTheme.typography.titleSmall)
    @Composable
    fun setting(label: String, value: String, kind: ItemDialogKind) = ValueLine(
        label,
        value,
        Modifier.clickable { open(kind) }.heightIn(min = 48.dp),
        arrow = true,
    )
    setting(
        "Low stock level",
        if (s.lowStockMilli > 0) amountText(s.lowStockMilli, s.unit) else "Not set",
        ItemDialogKind.LOW_LEVEL,
    )
    setting("Keep enough for", s.keepDays?.let(::daysText) ?: "Not set", ItemDialogKind.KEEP_DAYS)
    setting("Unit", s.unit.label, ItemDialogKind.UNIT)
    val pack = s.pack
    if (pack != null || s.unit == StockUnit.PACK) {
        setting("Pack size", pack?.let { amountText(it.milli, it.unit) } ?: "Not set", ItemDialogKind.PACK)
    }
    setting("Category", category ?: "Not set", ItemDialogKind.CATEGORY)
    setting("Note", s.note.ifBlank { "Not set" }, ItemDialogKind.NOTE)
    Text("Tap a setting to edit it.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Activities(item: StockItemDetails, onOpenPurchase: (PurchaseSource) -> Unit) {
    val purchases = item.sinceCount.count { it.kind == StockActivityKind.BOUGHT }
    Row(Modifier.fillMaxWidth()) {
        Text("Bought since last count", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(if (purchases == 1) "1 purchase" else "$purchases purchases", style = MaterialTheme.typography.bodySmall)
    }
    item.sinceCount.forEach { ActivityLine(item.ref.name, it, onOpenPurchase) }
}

@Composable
private fun ActivityLine(name: String, activity: StockActivity, onOpenPurchase: (PurchaseSource) -> Unit) {
    val unit = activity.unit
    val quantity = activity.quantityMilli?.let { m -> unit?.let { amountText(m, it) } } ?: "No quantity"
    val date = activity.at.toLocalDate().format(DateFormats.date)
    val title = when (activity.kind) {
        StockActivityKind.BOUGHT -> "$name · $quantity"
        StockActivityKind.COMING -> "Coming $date · $quantity"
        StockActivityKind.WASTED -> "Wasted · $quantity"
        StockActivityKind.RETURNED -> "Returned · $quantity"
    }
    val source = activity.source
    val open = if (source != null) Modifier.clickable(onClickLabel = "Open the purchase") { onOpenPurchase(source) } else Modifier
    Row(
        Modifier.fillMaxWidth().then(open).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            when (activity.kind) {
                StockActivityKind.WASTED -> Icons.Outlined.Delete
                StockActivityKind.RETURNED -> Icons.AutoMirrored.Filled.Undo
                else -> Icons.Outlined.ShoppingCart
            },
            contentDescription = null,
        )
        Column(Modifier.weight(1f)) {
            Text(title)
            if (activity.kind != StockActivityKind.COMING) Text(date, style = MaterialTheme.typography.bodySmall)
        }
        if (source != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(item: StockItemDetails, vm: StockItemViewModel, onOpenListItem: (String) -> Unit) {
    Text("Actions", style = MaterialTheme.typography.titleSmall)
    // Wraps at large fonts.
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("Set stock", Icons.Outlined.Edit) { vm.setStock.open(item.ref.uid) }
        val canRemove = (item.recorded.milli ?: 0L) > 0L
        ActionButton("Wasted", Icons.Outlined.Delete, canRemove) { vm.open(ItemDialogKind.WASTED) }
        ActionButton("Returned", Icons.AutoMirrored.Filled.Undo, canRemove) { vm.open(ItemDialogKind.RETURNED) }
    }
    val listUid = item.onListUid
    Button(
        onClick = { if (listUid != null) onOpenListItem(listUid) else vm.addToList() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Icon(Icons.Outlined.ShoppingCart, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        Text(if (listUid != null) "On shopping list" else "Add to shopping list")
    }
    if (!item.archived) {
        OutlinedButton(
            onClick = { vm.open(ItemDialogKind.ARCHIVE) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
            Text("Archive")
        }
    }
}

@Composable
private fun ActionButton(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        Text(label)
    }
}
