package com.homebudget.app.ui.reports

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.TransactionRowModel
import com.homebudget.app.ui.navigation.PaymentMethodExpensesRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.YearMonth
import javax.inject.Inject

data class MethodExpensesUiState(
    val loading: Boolean = true,
    val error: String? = null,
    /** The method or account is not in this space and no entry here has it. An entry moved here can keep a shared one. */
    val notFound: Boolean = false,
    val title: String = "",
    val periodLabel: String = "",
    val line: MethodLine? = null,
    val expenses: List<TransactionRowModel> = emptyList(),
)

internal fun reportPeriodLabel(period: ReportPeriod, month: YearMonth): String = when (period) {
    ReportPeriod.MONTH -> month.format(DateFormats.month)
    ReportPeriod.YEAR -> month.year.toString()
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MethodExpensesViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    transactionRepository: TransactionRepository,
    accountRepository: AccountRepository,
    categoryRepository: CategoryRepository,
    methodRepository: PaymentMethodRepository,
    expenseFamily: ExpenseFamilyRepository,
    spaceProvider: SpaceProvider,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<PaymentMethodExpensesRoute>()
    private val methodId = route.methodId.takeIf { it > 0 }
    private val accountId = route.accountId.takeIf { it > 0 && methodId == null }
    private val period = ReportPeriod.entries.firstOrNull { it.name == route.period } ?: ReportPeriod.MONTH
    private val month = runCatching { YearMonth.parse(route.month) }.getOrDefault(YearMonth.now())
    private val range = periodRangeOf(period, month)
    private val familyFilter = decodeFamilyFilter(route.family)

    private val names = combine(
        accountRepository.observeAccounts(),
        categoryRepository.observeCategories(),
        methodRepository.observeMethods(),
    ) { accounts, categories, methods -> Triple(accounts, categories, methods) }

    private val shares = spaceProvider.current.flatMapLatest { space ->
        expenseFamily.observeReportAllocations(familyFilter, space == Space.PRIVATE, range)
    }

    val state: StateFlow<MethodExpensesUiState> = combine(
        transactionRepository.observeAll(),
        names,
        shares,
    ) { txns, (accounts, categories, methods), allocations ->
        val counted = txns.atShares(familyFilter, allocations)
        val direct = directAccountIds(accounts)
        val method = methodId?.let { id -> methods.firstOrNull { it.id == id } }
        val account = accountId?.let { id -> accounts.firstOrNull { it.id == id } }
        val line = toMethodLines(FinanceRules.spendingByMethod(counted, range, direct), methods, accounts)
            .firstOrNull { it.methodId == methodId && it.accountId == accountId }
        val accountMap = accounts.associateBy { it.id }
        val categoryMap = categories.associateBy { it.id }
        val expenses = FinanceRules.expensesOfMethod(counted, methodId, accountId, range, direct)
            .sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.id })
            .map { TransactionRowModel.from(it, accountMap, categoryMap) }
        MethodExpensesUiState(
            loading = false,
            notFound = line == null && ((methodId != null && method == null) || (accountId != null && account == null)),
            title = method?.name ?: account?.name ?: line?.name.orEmpty(),
            periodLabel = reportPeriodLabel(period, month),
            line = line,
            expenses = expenses,
        )
    }
        .catch { emit(MethodExpensesUiState(loading = false, error = "Could not load expenses")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MethodExpensesUiState())
}
