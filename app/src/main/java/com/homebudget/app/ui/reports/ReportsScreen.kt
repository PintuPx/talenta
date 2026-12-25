package com.homebudget.app.ui.reports

import android.content.ActivityNotFoundException
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.rememberOwnPickerLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.FeatureFlags
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.report.ItemPriceHistory
import com.homebudget.app.domain.report.PricePoint
import com.homebudget.app.domain.report.PurchaseSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.testTag
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.ChartLegend
import com.homebudget.app.ui.common.ChartSeries
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.GroupedBarChart
import com.homebudget.app.ui.common.LineChart
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.navigation.PaymentMethodExpensesRoute
import com.homebudget.app.ui.theme.LocalFinanceColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val shortMonth = DateTimeFormatter.ofPattern("MMM")
private val shortDate = DateTimeFormatter.ofPattern("d MMM yy")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    onOpenBudgets: () -> Unit,
    onOpenBill: (Long) -> Unit = {},
    onOpenExpense: (Long) -> Unit = {},
    onOpenMethodExpenses: (PaymentMethodExpensesRoute) -> Unit = {},
    onOpenPurposes: () -> Unit = {},
    vm: ReportsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var exportAsk by rememberSaveable { mutableStateOf(false) }
    var exportAll by rememberSaveable { mutableStateOf(false) }
    val exportLauncher = rememberOwnPickerLauncher(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) vm.cancelCsvExport() else vm.exportCsv(uri.toString(), exportAll)
    }
    fun launchExport(fileName: String) {
        vm.startCsvExport()
        try {
            exportLauncher.launch(fileName)
        } catch (e: ActivityNotFoundException) {
            vm.cancelCsvExport(pickerMissing = true)
        } catch (e: SecurityException) {
            vm.cancelCsvExport(pickerMissing = true)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reports") },
                actions = {
                    TextButton(onClick = onOpenBudgets) { Text("Budgets") }
                    IconButton(enabled = state.range != null, onClick = { exportAsk = true }) { Icon(Icons.Filled.FileDownload, contentDescription = "Export CSV") }
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error!!, Modifier.padding(padding))
            // The 12 dp between cards is on each card, not the list, so the parts of an open price history touch.
            else -> LazyColumn(Modifier.padding(padding)) {
                item { Spaced { PeriodBar(state, vm) } }
                if (state.familyPeople.isNotEmpty() || state.familyTags.isNotEmpty()) {
                    item { Spaced { FamilyFilterCard(state, vm::setFamilyFilter) } }
                }
                item { Spaced { SummaryCard(state) } }
                item { Spaced { TrendCard(state, vm::selectTrend) } }
                item { Spaced { BreakdownCard(state, vm::drillInto) } }
                item {
                    Spaced {
                        ReportCard("Spending by payment method", HelpIds.REPORTS_PAYMENT_METHODS) {
                            MethodReportSection(state.methodLines, onOpen = { line ->
                                val sel = state.selection
                                onOpenMethodExpenses(
                                    PaymentMethodExpensesRoute(
                                        methodId = line.methodId ?: 0,
                                        accountId = line.accountId ?: 0,
                                        period = sel.period.name,
                                        month = sel.month.toString(),
                                        family = sel.familyFilter.encode(),
                                    ),
                                )
                            })
                        }
                    }
                }
                item { Spaced { PurposesEntry(onOpenPurposes) } }
                val selected = state.selectedItem
                if (selected == null) {
                    item(key = PRICE_CARD_KEY) { Spaced { PriceCard(state, vm) } }
                } else {
                    priceHistoryItems(
                        selected, state.selection.pricePointSelected, vm::selectPricePoint,
                        onOpenPurchase = { source -> openPurchase(source, onOpenBill, onOpenExpense) },
                        onBack = { vm.selectItem(null) },
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    if (exportAsk) {
        val periodLabel = periodLabel(state)
        ConfirmDialog(
            title = "Export transactions (CSV)",
            message = "Creates a spreadsheet file with your transactions (date, amount, account, category, payee, note). " +
                "It is not encrypted, so keep it private.",
            confirmLabel = "This period ($periodLabel)",
            destructive = false,
            onConfirm = {
                exportAsk = false; exportAll = false
                launchExport("talenta-transactions-${periodLabel.replace(' ', '-')}.csv")
            },
            onDismiss = { exportAsk = false },
            extraContent = {
                TextButton(onClick = {
                    exportAsk = false; exportAll = true
                    launchExport("talenta-transactions-all-${LocalDate.now()}.csv")
                }) { Text("All transactions") }
            },
        )
    }
}

private val cardSpacing = 12.dp
private const val PRICE_CARD_KEY = "priceCard"

/** One list entry with the gap to the next one below it. */
@Composable
private fun Spaced(content: @Composable () -> Unit) {
    Box(Modifier.padding(bottom = cardSpacing)) { content() }
}

@Composable
private fun FamilyFilterCard(state: ReportsUiState, onSelect: (FamilyReportFilter) -> Unit) {
    ReportCard("Family shares") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = state.selection.familyFilter == FamilyReportFilter.None,
                onClick = { onSelect(FamilyReportFilter.None) },
                label = { Text("All transactions") },
            )
            FilterChip(
                selected = state.selection.familyFilter == FamilyReportFilter.Unassigned,
                onClick = { onSelect(FamilyReportFilter.Unassigned) },
                label = { Text("Not assigned") },
            )
            state.familyPeople.forEach { person ->
                val filter = FamilyReportFilter.Person(person.uid)
                FilterChip(
                    selected = state.selection.familyFilter == filter,
                    onClick = { onSelect(filter) },
                    label = { Text(if (person.active) person.name else "${person.name} (inactive)") },
                )
            }
            state.familyTags.forEach { tag ->
                val filter = FamilyReportFilter.Tag(tag.uid)
                FilterChip(
                    selected = state.selection.familyFilter == filter,
                    onClick = { onSelect(filter) },
                    label = { Text(tag.name) },
                )
            }
        }
    }
}

private fun periodLabel(state: ReportsUiState): String = reportPeriodLabel(state.selection.period, state.selection.month)

@Composable
private fun PeriodBar(state: ReportsUiState, vm: ReportsViewModel) {
    Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ReportPeriod.entries.forEachIndexed { i, p ->
                SegmentedButton(
                    selected = state.selection.period == p,
                    onClick = { vm.setPeriod(p) },
                    shape = SegmentedButtonDefaults.itemShape(i, ReportPeriod.entries.size),
                    label = { Text(if (p == ReportPeriod.MONTH) "Month" else "Year") },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::previous) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous period") }
            Text(periodLabel(state), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = vm::next) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next period") }
        }
    }
}

@Composable
private fun ReportCard(title: String, helpId: String? = null, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                helpId?.let { HelpIcon(it) }
            }
            content()
        }
    }
}

@Composable
private fun SummaryCard(state: ReportsUiState) {
    val fmt = LocalMoneyFormatter.current
    val fc = LocalFinanceColors.current
    val s = state.summary
    ReportCard("Summary") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Income", fmt.format(s.income), Modifier.weight(1f))
            Stat("Expenses", fmt.format(s.netExpense), Modifier.weight(1f))
            Stat(if (s.netSavings >= 0) "Saved" else "Overspent", fmt.format(kotlin.math.abs(s.netSavings)), Modifier.weight(1f))
        }
        state.savingsRate?.let { rate ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Savings, contentDescription = null, tint = if (rate >= 0) fc.income else fc.expense, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Savings rate: $rate% of income", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (FeatureFlags.INVESTMENTS && state.investmentAccountCount > 0) {
            val label = if (state.selection.period == ReportPeriod.MONTH) "Invested this month" else "Invested this year"
            Text("$label: ${fmt.format(state.investedThisPeriodMinor)}", style = MaterialTheme.typography.bodyMedium)
            if (state.selection.familyFilter != FamilyReportFilter.None) {
                Text("Not filtered by people", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val prev = state.previousExpense
        val periodWord = if (state.selection.period == ReportPeriod.MONTH) "last month" else "last year"
        if (prev > 0 && s.netExpense >= 0) {
            val change = ((s.netExpense - prev) * 100 / prev).toInt()
            val up = change > 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (up) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown,
                    contentDescription = null,
                    tint = if (up) fc.expense else fc.income,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    when {
                        change == 0 -> "Spending is about the same as $periodWord (${fmt.format(prev)})"
                        up -> "Spending is $change% higher than $periodWord (${fmt.format(prev)})"
                        else -> "Spending is ${-change}% lower than $periodWord (${fmt.format(prev)})"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (state.averageMonthlyExpense > 0) {
            Text(
                "Average monthly spending in the chart below: ${fmt.format(state.averageMonthlyExpense)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.periodTransactionCount == 0) {
            Text("No transactions in this period.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TrendCard(state: ReportsUiState, onSelect: (Int) -> Unit) {
    val fmt = LocalMoneyFormatter.current
    val fc = LocalFinanceColors.current
    val trend = state.trend
    val series = listOf(
        ChartSeries("Income", fc.income, trend.map { it.income }),
        ChartSeries("Expenses", fc.expense, trend.map { it.expense.coerceAtLeast(0) }),
    )
    val title = if (state.selection.period == ReportPeriod.MONTH) "Last 6 months" else "Month by month"
    ReportCard(title) {
        ChartLegend(series)
        GroupedBarChart(
            labels = trend.map { it.month.format(shortMonth) },
            series = series,
            selected = state.selection.trendSelected,
            onSelect = onSelect,
            description = "Income and expenses by month. " + trend.joinToString("; ") {
                "${it.month.format(DateFormats.month)}: income ${fmt.format(it.income)}, expenses ${fmt.format(it.expense)}"
            },
        )
        val sel = state.selection.trendSelected?.let { trend.getOrNull(it) }
        if (sel != null) {
            Text(
                "${sel.month.format(DateFormats.month)} · income ${fmt.format(sel.income)} · expenses ${fmt.format(sel.expense)} · " +
                    (if (sel.savings >= 0) "saved ${fmt.format(sel.savings)}" else "overspent ${fmt.format(-sel.savings)}"),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text("Tap a month to see its numbers.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BreakdownCard(state: ReportsUiState, onDrill: (Long?) -> Unit) {
    val fmt = LocalMoneyFormatter.current
    ReportCard(if (state.drillLabel != null) "Spending in ${state.drillLabel}" else "Spending by category") {
        if (state.drillLabel != null) {
            TextButton(onClick = { onDrill(null) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("All categories")
            }
        }
        if (state.breakdown.isEmpty()) {
            Text("No expenses in this period.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.breakdown.forEach { item ->
            val color = item.category?.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.secondary
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = item.hasGroups, onClickLabel = "Show groups") { onDrill(item.categoryId) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${item.label}, ${fmt.format(item.amount)}, ${com.homebudget.app.ui.common.shareSpoken(item.share)}" +
                            if (item.hasGroups) ". Double tap to see its groups" else ""
                    },
            ) {
                CategoryBadge(CategoryIcons.of(item.category?.iconKey ?: "misc"), color, null, size = 32)
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(item.label + if (item.hasGroups) " ›" else "", modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${fmt.format(item.amount)} · ${com.homebudget.app.ui.common.shareLabel(item.share)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { item.share },
                        color = color,
                        trackColor = color.copy(alpha = 0.15f),
                        modifier = Modifier.fillMaxWidth(),
                        drawStopIndicator = {},
                    )
                }
            }
        }
    }
}

/** The item search and list; an opened item's history is [priceHistoryItems] instead. */
@Composable
private fun PriceCard(state: ReportsUiState, vm: ReportsViewModel) {
    val fmt = LocalMoneyFormatter.current
    ReportCard("Item prices") {
        Text(
            "Price history of items from approved bills and expense item lines. Search for an item such as sugar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = vm.itemSearchText,
            onValueChange = vm::setItemQuery,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            label = { Text("Search items") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.items.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.size(8.dp))
                Text(
                    if (state.selection.itemQuery.isBlank()) "Approve a bill to start tracking item prices." else "No matching items.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.items.take(12).forEach { item ->
            Row(
                Modifier.fillMaxWidth().clickable { vm.selectItem(item.key, item.unit?.name) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(itemTitle(item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${item.points.size} purchase${if (item.points.size == 1) "" else "s"} · last ${item.points.last().date.format(shortDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(fmt.format(item.latest), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** What an item's price is per: "kg", "L", "pc", "pack"; null for a history with no unit. */
fun priceUnitLabel(unit: StockUnit?): String? = when (unit) {
    null -> null
    StockUnit.PCS -> "pc"
    else -> unit.label
}

/** "Rice · per kg"; just "Rice" when the history has no unit. */
fun itemTitle(item: ItemPriceHistory): String = item.label + (priceUnitLabel(item.unit)?.let { " · per $it" } ?: "")

/** TalkBack text of a purchase that can be opened: "Open bill from Fresh Mart, 18 Nov 2026, ₹96.00"; null when it can't. */
fun purchaseOpenDescription(point: PricePoint, format: (Long) -> String): String? {
    val what = when (point.source) {
        is PurchaseSource.Bill -> "bill"
        is PurchaseSource.Expense -> "expense"
        null -> return null
    }
    val from = if (point.merchant.isNotBlank()) " from ${point.merchant}" else ""
    return "Open $what$from, ${point.date.format(DateFormats.date)}, ${format(point.amount)}"
}

private fun openButtonLabel(point: PricePoint): String? = when (point.source) {
    is PurchaseSource.Bill -> "Open bill"
    is PurchaseSource.Expense -> "Open expense"
    null -> null
}

/**
 * The "Item prices" card for one opened item: the chart and numbers, then one lazy entry per purchase
 * (newest first), so a long history only composes the rows on screen. The entries together look like
 * one card.
 */
fun LazyListScope.priceHistoryItems(
    item: ItemPriceHistory,
    selected: Int?,
    onSelect: (Int) -> Unit,
    onOpenPurchase: (PurchaseSource?) -> Unit = {},
    onBack: () -> Unit = {},
) {
    item(key = PRICE_CARD_KEY) {
        CardPart(top = true) {
            Text("Item prices", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            PriceHistorySummary(item, selected, onSelect, onOpenPurchase)
        }
    }
    // A purchase has no id of its own: its source and its place among that source's lines identify it.
    val linesOfSource = HashMap<PurchaseSource?, Int>()
    val keys = item.points.map { p ->
        val n = linesOfSource[p.source] ?: 0
        linesOfSource[p.source] = n + 1
        "purchase-${p.source}-$n"
    }
    items(item.points.indices.sortedByDescending { item.points[it].date }, key = { keys[it] }) { index ->
        CardPart { PurchaseRow(item.points[index], onOpenPurchase, Modifier.testTag("purchase$index")) }
    }
    item(key = "priceBack") {
        Spaced {
            CardPart(bottom = true) { TextButton(onClick = onBack) { Text("Back to items") } }
        }
    }
}

/** A slice of a [ReportCard] spread over several list entries: same colour, width, padding and 10 dp spacing. */
@Composable
private fun CardPart(top: Boolean = false, bottom: Boolean = false, content: @Composable () -> Unit) {
    val none = CornerSize(0.dp)
    var shape = MaterialTheme.shapes.medium
    if (!top) shape = shape.copy(topStart = none, topEnd = none)
    if (!bottom) shape = shape.copy(bottomStart = none, bottomEnd = none)
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = if (top) 16.dp else 10.dp, bottom = if (bottom) 16.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

/** Line chart of one item's price per unit over purchase dates, with the numbers as text too. */
@Composable
private fun PriceHistorySummary(
    item: ItemPriceHistory,
    selected: Int?,
    onSelect: (Int) -> Unit,
    onOpenPurchase: (PurchaseSource?) -> Unit,
) {
    val fmt = LocalMoneyFormatter.current
    val color = MaterialTheme.colorScheme.primary
    val per = priceUnitLabel(item.unit)?.let { " per $it" } ?: ""
    Text(itemTitle(item), style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("priceItemTitle"))
    LineChart(
        values = item.points.map { it.price },
        color = color,
        selected = selected,
        onSelect = onSelect,
        description = "Price of ${item.label}$per over time: " + item.points.joinToString("; ") {
            "${it.date.format(DateFormats.date)} ${fmt.format(it.price)}"
        },
    )
    Row(Modifier.fillMaxWidth()) {
        Text(item.points.first().date.format(shortDate), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        if (item.points.size > 1) Text(item.points.last().date.format(shortDate), style = MaterialTheme.typography.labelSmall)
    }
    val point = selected?.let { item.points.getOrNull(it) }
    if (point != null) {
        Text(
            "${point.date.format(DateFormats.date)} · ${fmt.format(point.price)}$per · paid ${fmt.format(point.amount)}" +
                (if (point.merchant.isNotBlank()) " · ${point.merchant}" else "") + " · \"${point.description}\"" +
                (point.quantityMilli?.let { " · " + LineQuantity.label(it, point.unit) } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
        )
        val label = openButtonLabel(point)
        if (label != null) {
            val description = purchaseOpenDescription(point) { fmt.format(it) }.orEmpty()
            OutlinedButton(
                onClick = { onOpenPurchase(point.source) },
                modifier = Modifier.semantics { contentDescription = description }.testTag("openPurchase"),
            ) { Text(label) }
        }
    }
    Text(
        "Latest ${fmt.format(item.latest)} · lowest ${fmt.format(item.lowest)} · highest ${fmt.format(item.highest)} · average ${fmt.format(item.average)}" +
            (item.changePercent?.let { c -> " · ${if (c >= 0) "+" else ""}$c% since first purchase" } ?: ""),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        "Price per kg, L, pc or pack (g and ml count per kg and L). Lines without a quantity count as 1.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text("Purchases", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
}

@Composable
private fun PurchaseRow(p: PricePoint, onOpenPurchase: (PurchaseSource?) -> Unit, modifier: Modifier = Modifier) {
    val fmt = LocalMoneyFormatter.current
    val description = purchaseOpenDescription(p) { fmt.format(it) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(
                if (description != null) {
                    Modifier.clickable(onClickLabel = openButtonLabel(p)) { onOpenPurchase(p.source) }
                        .semantics(mergeDescendants = true) { contentDescription = description }
                } else Modifier
            )
            .then(modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                p.date.format(shortDate) + if (p.merchant.isNotBlank()) " · ${p.merchant}" else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "\"${p.description}\"" + (p.quantityMilli?.let { " · " + LineQuantity.label(it, p.unit) } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(fmt.format(p.amount), style = MaterialTheme.typography.bodyMedium)
    }
}
