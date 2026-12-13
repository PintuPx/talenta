package com.homebudget.app.ui.budgets

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.domain.budget.BudgetRules
import com.homebudget.app.domain.budget.BudgetSuggestion
import com.homebudget.app.domain.budget.BudgetStatus
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.mainGroupId
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class BudgetRow(val status: BudgetStatus, val category: Category?, val label: String)

/** Spending in a category that has no budget this month. */
data class UnbudgetedSpend(val category: Category?, val label: String, val amount: Long)

data class BudgetsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val month: YearMonth = YearMonth.now(),
    val overall: BudgetRow? = null,
    val rows: List<BudgetRow> = emptyList(),
    val unbudgeted: List<UnbudgetedSpend> = emptyList(),
    val totalSpent: Long = 0,
    /** Per-day amount left for the overall budget (only for the current month). */
    val dailyAllowance: Long? = null,
    /** An earlier month with budgets that can be copied, shown when this month has none. */
    val copyFrom: YearMonth? = null,
    val categories: List<Category> = emptyList(),
    /** Suggested overall budget when the current month has none (not saved until accepted). */
    val suggestion: Long? = null,
    val suggestionMonths: Int = 0,
)

/** Editor dialog state. [categoryId] null = the overall monthly budget. */
data class BudgetEditor(
    val editingId: Long = 0,
    val categoryId: Long? = null,
    val amountText: String = "",
    val error: String? = null,
)

/**
 * The budget editor as saved state: typed limit text (a sum included), the chosen category and which budget
 * is open. [privateSpace] is the space it was typed in, so a private draft is never restored into the shared space.
 */
@Serializable
internal data class BudgetEditorDraft(
    val editingId: Long = 0,
    val categoryId: Long? = null,
    val amountText: String = "",
    val privateSpace: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BudgetsViewModel @Inject constructor(
    private val budgets: BudgetRepository,
    categories: CategoryRepository,
    transactions: TransactionRepository,
    private val messages: UserMessages,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    /** The month on screen (the filter), kept as saved state as ISO year-month text. */
    private val month = MutableStateFlow(
        savedStateHandle.get<String>(MONTH_KEY)?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: YearMonth.now(),
    )

    private val _editor = MutableStateFlow<BudgetEditor?>(null)
    val editor: StateFlow<BudgetEditor?> = _editor

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the open editor was opened in; a later change of space must not re-stamp its draft. */
    private var editorInPrivateSpace = false

    private fun openEditor(e: BudgetEditor) {
        editorInPrivateSpace = inPrivateSpace()
        setEditor(e)
    }

    /** Closes an editor opened in the other space and drops its draft; true when it did. */
    private fun closeEditorFromOtherSpace(): Boolean {
        if (_editor.value == null || editorInPrivateSpace == inPrivateSpace()) return false
        setEditor(null)
        return true
    }

    private fun setEditor(e: BudgetEditor?) {
        _editor.value = e
        persistEditor()
    }

    private fun editEditor(transform: (BudgetEditor) -> BudgetEditor) {
        if (closeEditorFromOtherSpace()) return
        _editor.update { it?.let(transform) }
        persistEditor()
    }

    private fun persistEditor() {
        savedStateHandle.writeDraft(
            EDITOR_KEY,
            BudgetEditorDraft.serializer(),
            _editor.value?.let { BudgetEditorDraft(it.editingId, it.categoryId, it.amountText, editorInPrivateSpace) },
        )
    }

    init {
        // After rotation or process death the editor comes back from the saved state. A draft from the other
        // space is dropped; a budget that no longer exists closes the editor quietly.
        val draft = savedStateHandle.readDraft(EDITOR_KEY, BudgetEditorDraft.serializer())
        editorInPrivateSpace = draft?.privateSpace ?: false
        when {
            draft == null -> Unit
            draft.privateSpace != inPrivateSpace() -> savedStateHandle.writeDraft(EDITOR_KEY, BudgetEditorDraft.serializer(), null)
            draft.editingId == 0L -> _editor.value = BudgetEditor(0, draft.categoryId, draft.amountText)
            else -> viewModelScope.launch {
                val exists = runCatching { budgets.observeForMonth(month.value).first().any { it.id == draft.editingId } }.getOrDefault(false)
                if (exists && _editor.value == null && draft.privateSpace == inPrivateSpace()) _editor.value = BudgetEditor(draft.editingId, draft.categoryId, draft.amountText)
                persistEditor()
            }
        }
        viewModelScope.launch { spaceProvider.current.collect { closeEditorFromOtherSpace() } }
    }

    val state: StateFlow<BudgetsUiState> = month.flatMapLatest { ym ->
        combine(
            budgets.observeForMonth(ym),
            budgets.observeLatestMonthBefore(ym),
            categories.observeCategories(),
            transactions.observeRange(DateRange.month(ym)),
            transactions.observeRange(
                DateRange(
                    ym.minusMonths(BudgetSuggestion.MAX_MONTHS.toLong()).atDay(1).atStartOfDay(),
                    ym.atDay(1).atStartOfDay(),
                ),
            ),
        ) { limits, latestBefore, cats, txns, history -> build(ym, limits, latestBefore, cats, txns, history) }
    }
        .catch { emit(BudgetsUiState(loading = false, error = "Could not load budgets")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BudgetsUiState())

    private fun build(
        ym: YearMonth,
        limits: List<BudgetLimit>,
        latestBefore: YearMonth?,
        cats: List<Category>,
        txns: List<com.homebudget.app.domain.model.Transaction>,
        history: List<com.homebudget.app.domain.model.Transaction>,
    ): BudgetsUiState {
        val byId = cats.associateBy { it.id }
        val rollUp: (Long?) -> Long? = { byId.mainGroupId(it) }
        val statuses = BudgetRules.statuses(limits, txns, rollUp)
        fun label(id: Long?): String = id?.let { c ->
            val cat = byId[c] ?: return@let "Deleted category"
            cat.parentId?.let { p -> "${cat.name} · ${byId[p]?.name ?: ""}" } ?: cat.name
        } ?: "All spending"
        val rows = statuses.map { BudgetRow(it, it.budget.categoryId?.let(byId::get), label(it.budget.categoryId)) }
        val overall = rows.firstOrNull { it.status.budget.categoryId == null }

        // Spending not covered by any category budget (a main-group budget covers its groups).
        val range = DateRange.month(ym)
        val budgeted = limits.mapNotNull { it.categoryId }.toSet()
        val unbudgeted = FinanceRules.spendingByCategory(txns, range)
            .filter { s -> s.categoryId !in budgeted && rollUp(s.categoryId) !in budgeted }
            .groupBy { rollUp(it.categoryId) }
            .map { (main, list) -> UnbudgetedSpend(main?.let(byId::get), label(main), list.sumOf { it.amount }) }
            .sortedByDescending { it.amount }

        val summary = FinanceRules.summarize(txns, range)
        val monthlyHistory = BudgetSuggestion.monthlyExpenses(history, ym)
        val suggestion = if (overall == null && ym == YearMonth.now()) BudgetSuggestion.suggest(monthlyHistory) else null
        return BudgetsUiState(
            suggestion = suggestion,
            suggestionMonths = BudgetSuggestion.monthsUsed(monthlyHistory),
            loading = false,
            month = ym,
            overall = overall,
            rows = rows.filter { it.status.budget.categoryId != null },
            unbudgeted = unbudgeted,
            totalSpent = summary.netExpense.coerceAtLeast(0),
            dailyAllowance = overall?.let { BudgetRules.dailyAllowance(it.status.usage.remaining, ym, LocalDate.now()) },
            copyFrom = if (limits.isEmpty()) latestBefore else null,
            categories = cats.filter { it.kind == CategoryKind.EXPENSE },
        )
    }

    private fun setMonth(ym: YearMonth) {
        month.value = ym
        savedStateHandle[MONTH_KEY] = ym.toString()
    }

    fun previousMonth() = setMonth(month.value.minusMonths(1))
    fun nextMonth() = setMonth(month.value.plusMonths(1))

    fun startAdd(categoryId: Long? = null) {
        val taken = state.value.overall != null
        openEditor(BudgetEditor(categoryId = categoryId ?: if (taken) state.value.categories.firstOrNull()?.id else null))
    }

    fun startEdit(row: BudgetRow) {
        openEditor(
            BudgetEditor(
                editingId = row.status.budget.id,
                categoryId = row.status.budget.categoryId,
                amountText = com.homebudget.app.domain.money.Money.toEditableText(row.status.budget.limit),
            ),
        )
    }

    fun setEditorCategory(id: Long?) = editEditor { it.copy(categoryId = id, error = null) }
    fun setEditorAmount(text: String) = editEditor { it.copy(amountText = text.take(AmountExpression.MAX_LENGTH), error = null) }
    fun dismissEditor() { setEditor(null) }

    /** Live warning under the limit field; null while a sum is unfinished or the limit is not above zero yet. */
    fun typingWarning(text: String, fractionDigits: Int): String? =
        AmountExpression.evaluate(text, false, fractionDigits).let {
            if (it is ExpressionResult.Unfinished || it is ExpressionResult.NotPositive) null else amountWarning(it, fractionDigits)
        }

    /** Called when the limit field is left: a typed sum is replaced by its result. */
    fun commitAmount(fractionDigits: Int) = editEditor { e ->
        val r = AmountExpression.evaluate(e.amountText, false, fractionDigits)
        if (r is ExpressionResult.Valid && r.wasExpression) e.copy(amountText = Money.toEditableText(r.minor)) else e
    }

    fun saveEditor(fractionDigits: Int) {
        if (closeEditorFromOtherSpace()) return
        val e = _editor.value ?: return
        val amount = when (val r = AmountExpression.evaluate(e.amountText, false, fractionDigits)) {
            is ExpressionResult.Valid -> r.minor
            ExpressionResult.Empty -> return editEditor { it.copy(error = "Enter the monthly limit") }
            ExpressionResult.TooManyDecimals -> return editEditor { it.copy(error = "Too many decimal places") }
            ExpressionResult.NotPositive -> return editEditor { it.copy(error = "The limit must be greater than zero") }
            ExpressionResult.TooLarge -> return editEditor { it.copy(error = "The limit is too large") }
            else -> return editEditor { it.copy(error = amountWarning(r, fractionDigits)) }
        }
        editEditor { it.copy(amountText = Money.toEditableText(amount)) }
        // The month on screen, restored from saved state; [state] shows the current month until it first loads.
        val editedMonth = month.value
        viewModelScope.launch {
            try {
                budgets.save(BudgetLimit(id = e.editingId, month = editedMonth, categoryId = e.categoryId, limit = amount))
                setEditor(null)
                messages.show(if (e.editingId == 0L) "Budget added" else "Budget updated")
            } catch (ex: IntegrityException) {
                editEditor { it.copy(error = ex.message) }
            }
        }
    }

    fun deleteEditing() {
        if (closeEditorFromOtherSpace()) return
        val id = _editor.value?.editingId?.takeIf { it != 0L } ?: return
        viewModelScope.launch {
            budgets.delete(id)
            setEditor(null)
            messages.show("Budget removed")
        }
    }

    /** Saves the suggestion as this month overall budget. */
    fun useSuggestion() {
        val amount = state.value.suggestion ?: return
        val ym = state.value.month
        viewModelScope.launch {
            try {
                budgets.save(BudgetLimit(month = ym, categoryId = null, limit = amount))
                messages.show("Budget set")
            } catch (ex: IntegrityException) {
                messages.show(ex.message ?: "Could not save the budget")
            }
        }
    }

    fun copyFromEarlier() {
        val from = state.value.copyFrom ?: return
        val to = state.value.month
        viewModelScope.launch {
            val n = budgets.copy(from, to)
            messages.show("Copied $n budget${if (n == 1) "" else "s"}")
        }
    }

    private companion object {
        const val MONTH_KEY = "budgets_month"
        const val EDITOR_KEY = "budgets_editor"
    }
}
