package com.homebudget.app.ui.reports

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.BarTitle
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.ExpenseSummaryRow
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.PageTitleInFull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MethodExpensesScreen(
    onBack: () -> Unit,
    onOpenExpense: (Long) -> Unit,
    viewModel: MethodExpensesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var nameCut by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BarTitle(state.title, state.periodLabel) { nameCut = it } },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        val content = Modifier.padding(padding)
        when {
            state.loading -> LoadingState(content)
            state.error != null -> EmptyState(Icons.Filled.ErrorOutline, "Something went wrong", state.error!!, content)
            state.notFound -> EmptyState(Icons.Filled.SearchOff, "Not found", "This is no longer available.", content)
            else -> LazyColumn(content.fillMaxSize()) {
                item { PageTitleInFull(state.title, state.periodLabel, nameCut) }
                state.line?.let { line ->
                    item {
                        MethodLineContent(
                            line,
                            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        HorizontalDivider()
                    }
                }
                if (state.expenses.isEmpty()) {
                    item { EmptyState(Icons.Filled.Receipt, "No expenses", "No expenses in this period.") }
                }
                items(state.expenses, key = { it.transaction.id }) { row ->
                    val t = row.transaction
                    ExpenseSummaryRow(
                        title = row.title,
                        // The row model's subtitle ends with the account name, after payee and note.
                        detail = "${t.occurredAt.toLocalDate().format(DateFormats.date)} · ${row.subtitle}",
                        amount = t.amount,
                        isRefund = t.isRefund,
                        onClick = { onOpenExpense(t.id) },
                    )
                }
            }
        }
    }
}
