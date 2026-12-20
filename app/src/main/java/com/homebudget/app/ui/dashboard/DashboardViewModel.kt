package com.homebudget.app.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.budget.BudgetLevel
import com.homebudget.app.domain.budget.BudgetSuggestion
import com.homebudget.app.domain.budget.EffectiveBudget
import com.homebudget.app.domain.budget.WalletLevel
import com.homebudget.app.domain.budget.walletLevel
import com.homebudget.app.domain.finance.BudgetUsage
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests
import kotlinx.coroutines.flow.first
import com.homebudget.app.domain.budget.BudgetRules
import com.homebudget.app.domain.budget.BudgetStatus
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.PeriodSummary
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.mainGroupId
import com.homebudget.app.ui.common.TransactionRowModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

data class BreakdownItem(val category: Category?, val amount: Long, val share: Float)

data class DashboardUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val month: YearMonth = YearMonth.now(),
    /** [month] is today's month (a month picked with the arrows may not be). */
    val isCurrentMonth: Boolean = true,
    val totalBalance: Long = 0,
    val summary: PeriodSummary = PeriodSummary.ZERO,
    val breakdown: List<BreakdownItem> = emptyList(),
    val recent: List<TransactionRowModel> = emptyList(),
    val hasTransactions: Boolean = false,
    /** Overall budget of the month, if set. */
    val overallBudget: BudgetStatus? = null,
    val categoryBudgetCount: Int = 0,
    /** Category budgets at or over the warning level. */
    val budgetsNeedingAttention: Int = 0,
    /** Suggested budget for the current month when it has no overall budget (not saved yet). */
    val suggestion: Long? = null,
    val suggestionMonths: Int = 0,
    /** Usage against the overall budget or, when none is set, against the suggestion. */
    val effectiveBudget: EffectiveBudget? = null,
    val effectiveUsage: BudgetUsage? = null,
    val walletLevel: WalletLevel = WalletLevel.FULL,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DashboardViewModel @Inject constructor(
    accountRepository: AccountRepository,
    categoryRepository: CategoryRepository,
    transactionRepository: TransactionRepository,
    private val budgetRepository: BudgetRepository,
    private val messages: UserMessages,
    private val todayProvider: TodayProvider,
    private val settingsRepository: SettingsRepository,
    private val recurringRepository: RecurringRepository,
    private val navigationRequests: NavigationRequests,
) : ViewModel() {

    /** A month the person picked with the arrows; null follows today (a picked month stays after midnight, row 233). */
    private val pickedMonth = MutableStateFlow<YearMonth?>(null)

    /** The month shown and the current month it is compared with (the suggestion belongs to the current one only). */
    private data class Shown(val month: YearMonth, val current: YearMonth)

    private val month = combine(todayProvider.today, pickedMonth) { today, picked ->
        val current = YearMonth.from(today)
        Shown(picked ?: current, current)
    }

    private val monthTransactions = month.flatMapLatest { (ym, current) ->
        val history = DateRange(
            ym.minusMonths(BudgetSuggestion.MAX_MONTHS.toLong()).atDay(1).atStartOfDay(),
            ym.atDay(1).atStartOfDay(),
        )
        combine(
            transactionRepository.observeRange(DateRange.month(ym)),
            budgetRepository.observeForMonth(ym),
            transactionRepository.observeRange(history),
        ) { t, b, h -> MonthData(ym, current, t, b, h) }
    }

    private data class MonthData(
        val month: YearMonth,
        val current: YearMonth,
        val transactions: List<com.homebudget.app.domain.model.Transaction>,
        val budgets: List<com.homebudget.app.domain.model.BudgetLimit>,
        val history: List<com.homebudget.app.domain.model.Transaction>,
    )

    val state: StateFlow<DashboardUiState> = combine(
        accountRepository.observeAccounts(),
        accountRepository.observeBalances(),
        categoryRepository.observeCategories(),
        monthTransactions,
        transactionRepository.observeRecent(5),
    ) { accounts, balances, categories, monthData, recent ->
        val ym = monthData.month
        val txns = monthData.transactions
        val accountMap = accounts.associateBy { it.id }
        val categoryMap = categories.associateBy { it.id }
        val range = DateRange.month(ym)
        val summary = FinanceRules.summarize(txns, range)
        // Groups (e.g. Vegetables) roll up into their main group (Groceries) on the dashboard.
        val spends = FinanceRules.spendingByCategory(txns, range) { categoryMap.mainGroupId(it) }
        val totalSpend = spends.sumOf { it.amount }
        val budgetStatuses = BudgetRules.statuses(monthData.budgets, txns) { categoryMap.mainGroupId(it) }
        val overall = budgetStatuses.firstOrNull { it.budget.categoryId == null }
        // Only the current month gets a suggestion, and only while it has no overall budget of its own.
        val monthlyHistory = BudgetSuggestion.monthlyExpenses(monthData.history, ym)
        val suggestion = if (overall == null && ym == monthData.current) BudgetSuggestion.suggest(monthlyHistory) else null
        val effective = EffectiveBudget.resolve(overall?.budget?.limit, suggestion)
        val effectiveUsage = overall?.usage ?: effective?.let {
            FinanceRules.budgetUsage(BudgetLimit(month = ym, categoryId = null, limit = it.limit), txns)
        }
        DashboardUiState(
            loading = false,
            month = ym,
            isCurrentMonth = ym == monthData.current,
            suggestion = suggestion,
            suggestionMonths = BudgetSuggestion.monthsUsed(monthlyHistory),
            effectiveBudget = effective,
            effectiveUsage = effectiveUsage,
            walletLevel = effectiveUsage?.let(::walletLevel) ?: WalletLevel.FULL,
            totalBalance = FinanceRules.totalBalance(accounts, balances),
            summary = summary,
            breakdown = spends.take(6).map {
                BreakdownItem(
                    category = it.categoryId?.let(categoryMap::get),
                    amount = it.amount,
                    share = if (totalSpend > 0) it.amount.toFloat() / totalSpend else 0f,
                )
            },
            recent = recent.map { TransactionRowModel.from(it, accountMap, categoryMap) },
            hasTransactions = recent.isNotEmpty(),
            overallBudget = overall,
            categoryBudgetCount = budgetStatuses.count { it.budget.categoryId != null },
            budgetsNeedingAttention = budgetStatuses.count { it.budget.categoryId != null && it.level != BudgetLevel.OK },
        )
    }
        .catch { emit(DashboardUiState(loading = false, error = "Could not load your data")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    /** Saves the suggestion as this month overall budget. */
    fun useSuggestion() {
        val amount = state.value.suggestion ?: return
        val ym = state.value.month
        viewModelScope.launch {
            try {
                budgetRepository.save(BudgetLimit(month = ym, categoryId = null, limit = amount))
                messages.show("Budget set")
            } catch (ex: IntegrityException) {
                messages.show(ex.message ?: "Could not save the budget")
            }
        }
    }

    fun previousMonth() = pickedMonth.update { (it ?: YearMonth.from(todayProvider.today.value)).minusMonths(1) }
    fun nextMonth() = pickedMonth.update { (it ?: YearMonth.from(todayProvider.today.value)).plusMonths(1) }

    private val _upgradeNotice = MutableStateFlow(false)

    /** The one-time "Repeating transactions now ask first" dialog (M050-22) is showing. */
    val upgradeNotice: StateFlow<Boolean> = _upgradeNotice

    /** Version code to store once the person has answered the notice; null when no notice is pending. */
    private var pendingVersion: Int? = null
    private var checking = false

    /**
     * First start after the upgrade (row 236, D3.7): shows the notice once, only when a repeating rule exists, counting
     * shared rules only while Private mode is off (a private rule must not show itself on Home). A fresh install has no
     * rule, so it just stores the version, with no dialog. [versionCode] is the running app's.
     * With a notice the key is written only when the person answers it (OK or Open), so a process that dies before
     * that shows the notice again. The showing flag stops a rotation from showing it twice.
     */
    fun checkUpgradeNotice(versionCode: Int) {
        if (checking || _upgradeNotice.value) return
        checking = true
        viewModelScope.launch {
            try {
                if (settingsRepository.lastVersionShown() != null) return@launch
                // With Private mode on the shared rules are not looked at; the check runs again on a start with it off.
                if (settingsRepository.settings.first().privateMode) return@launch
                val today = todayProvider.today.value
                val hasShared = recurringRepository.observeCalendar(Space.SHARED, today, today, today).first().any { !it.deleted }
                if (hasShared) {
                    pendingVersion = versionCode
                    _upgradeNotice.value = true
                } else {
                    settingsRepository.setLastVersionShown(versionCode)
                }
            } finally {
                checking = false
            }
        }
    }

    fun dismissUpgradeNotice() {
        _upgradeNotice.value = false
        storeAnsweredVersion()
    }

    fun openRepeatingFromNotice() {
        _upgradeNotice.value = false
        storeAnsweredVersion()
        navigationRequests.open(NavigationRequest.RepeatingCalendar)
    }

    private fun storeAnsweredVersion() {
        val version = pendingVersion ?: return
        pendingVersion = null
        viewModelScope.launch { settingsRepository.setLastVersionShown(version) }
    }
}
