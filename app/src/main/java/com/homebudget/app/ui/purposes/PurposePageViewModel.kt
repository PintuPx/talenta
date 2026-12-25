package com.homebudget.app.ui.purposes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.FeatureFlags
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.mainGroupId
import com.homebudget.app.domain.model.pathLabel
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.navigation.PurposeRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

data class CategoryNet(val categoryId: Long?, val label: String, val net: Long)

data class PurposeExpense(
    val id: Long,
    val date: LocalDate,
    val category: String,
    val forPeople: String,
    val amount: Long,
    val isRefund: Boolean,
)

data class PurposePageUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val notFound: Boolean = false,
    val purpose: Purpose? = null,
    /** [from] and [to] both null = all dates. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val spent: Long = 0,
    val refunded: Long = 0,
    val net: Long = 0,
    val categories: List<CategoryNet> = emptyList(),
    val expenses: List<PurposeExpense> = emptyList(),
    /** "Choose dates" is selected; with no date picked it still shows all dates. */
    val chooseDates: Boolean = false,
    /** False = the purpose has no expense on any date. */
    val hasAnyExpense: Boolean = false,
    val editor: PurposeEditor? = null,
)

private data class DateChoice(val choose: Boolean, val from: LocalDate?, val to: LocalDate?)

private fun parseDate(text: String): LocalDate? = text.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** The range of the chosen dates; an open end has no limit. Null = all dates. */
private fun rangeOf(from: LocalDate?, to: LocalDate?): DateRange? =
    if (from == null && to == null) null else DateRange(
        from?.atStartOfDay() ?: DateRange.ALL.start,
        to?.plusDays(1)?.atStartOfDay() ?: DateRange.ALL.endExclusive,
    )

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PurposePageViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    repository: PurposeRepository,
    transactionRepository: TransactionRepository,
    categoryRepository: CategoryRepository,
    private val expenseFamily: ExpenseFamilyRepository,
    messages: UserMessages,
    private val spaceProvider: SpaceProvider,
) : ViewModel() {

    private val id = savedStateHandle.toRoute<PurposeRoute>().id
    private val actions = PurposeActions(savedStateHandle, repository, messages, spaceProvider, viewModelScope)

    private val _deleted = MutableStateFlow(false)

    /** True after this purpose was deleted: the page closes. */
    val deleted: StateFlow<Boolean> = _deleted.asStateFlow()

    private val dates: Flow<DateChoice> = combine(
        savedStateHandle.getStateFlow(CHOOSE_KEY, false),
        savedStateHandle.getStateFlow(DATES_KEY, NO_DATES),
    ) { choose, dates -> DateChoice(choose, parseDate(dates[0]), parseDate(dates[1])) }

    /** The "For" names of each transaction, from the same shares the people filter of Reports uses. */
    private val forNames: Flow<Map<Long, String>> =
        if (!FeatureFlags.FAMILY_EXPENSES) flowOf(emptyMap())
        else combine(expenseFamily.observeAllPeople(), spaceProvider.current) { people, space -> people to (space == Space.PRIVATE) }
            .flatMapLatest { (people, privateSpace) ->
                if (people.isEmpty()) return@flatMapLatest flowOf(emptyMap())
                combine(
                    people.map { person ->
                        expenseFamily.observeReportAllocations(FamilyReportFilter.Person(person.uid), privateSpace, DateRange.ALL)
                            .map { rows -> rows.map { it.transactionId to person.name } }
                    },
                ) { perPerson ->
                    perPerson.flatMap { it }.groupBy({ it.first }, { it.second }).mapValues { it.value.joinToString(", ") }
                }
            }

    val state: StateFlow<PurposePageUiState> = combine(
        combine(repository.observePurposes(), actions.editor) { purposes, editor -> purposes to editor },
        transactionRepository.observeAll(),
        categoryRepository.observeCategories(),
        forNames,
        dates,
    ) { (purposes, editor), txns, categories, names, choice ->
        build(purposes.firstOrNull { it.id == id }, editor, txns, categories, names, choice)
    }
        .catch { emit(PurposePageUiState(loading = false, error = "Could not load the purpose")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PurposePageUiState())

    private fun build(
        purpose: Purpose?,
        editor: PurposeEditor?,
        txns: List<Transaction>,
        categories: List<Category>,
        names: Map<Long, String>,
        choice: DateChoice,
    ): PurposePageUiState {
        if (purpose == null) return PurposePageUiState(loading = false, notFound = true)
        val byId = categories.associateBy { it.id }
        val from = choice.from.takeIf { choice.choose }
        val to = choice.to.takeIf { choice.choose }
        val range = rangeOf(from, to)
        val expenses = FinanceRules.expensesOfPurpose(txns, purpose.id, range)
        val totals = FinanceRules.summarize(expenses, range ?: DateRange.ALL)
        val lines = FinanceRules.netByCategory(expenses, range ?: DateRange.ALL) { byId.mainGroupId(it) }
            .map { CategoryNet(it.categoryId, it.categoryId?.let(byId::get)?.name ?: "Uncategorised", it.amount) }
        val rows = expenses
            .sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.id })
            .map { t ->
                PurposeExpense(
                    id = t.id,
                    date = t.occurredAt.toLocalDate(),
                    category = FinanceRules.categoryParts(t)
                        .map { byId.pathLabel(it.categoryId) ?: "Uncategorised" }
                        .distinct()
                        .joinToString(", "),
                    forPeople = names[t.id].orEmpty(),
                    amount = t.amount,
                    isRefund = t.isRefund,
                )
            }
        return PurposePageUiState(
            loading = false,
            purpose = purpose,
            from = from,
            to = to,
            spent = totals.grossExpense,
            refunded = totals.refunds,
            net = totals.netExpense,
            categories = lines,
            expenses = rows,
            chooseDates = choice.choose,
            hasAnyExpense = FinanceRules.expensesOfPurpose(txns, purpose.id, null).isNotEmpty(),
            editor = editor,
        )
    }

    fun showAllDates() {
        savedStateHandle[CHOOSE_KEY] = false
    }

    fun chooseDates() {
        savedStateHandle[CHOOSE_KEY] = true
    }

    /** A From date after the To date moves the To date with it, and the other way round. */
    fun setFrom(date: LocalDate) {
        val to = parseDate(savedDates()[1])
        saveDates(date, if (to != null && to < date) date else to)
    }

    fun setTo(date: LocalDate) {
        val from = parseDate(savedDates()[0])
        saveDates(if (from != null && from > date) date else from, date)
    }

    fun clearDates() = saveDates(null, null)

    private fun savedDates(): ArrayList<String> = savedStateHandle[DATES_KEY] ?: NO_DATES

    /** Both dates in one write: the page must never see a From date after the To date, which is not a range. */
    private fun saveDates(from: LocalDate?, to: LocalDate?) {
        savedStateHandle[DATES_KEY] = arrayListOf(from?.toString().orEmpty(), to?.toString().orEmpty())
    }

    fun openRename() {
        state.value.purpose?.let(actions::openRename)
    }

    fun setName(name: String) = actions.setName(name)
    fun save() = actions.save()
    fun dismiss() = actions.dismiss()
    fun makeMatchActive() = actions.makeMatchActive()
    fun setActive(active: Boolean) = actions.setActive(id, active)
    fun delete() = actions.delete(id) { _deleted.value = true }

    private companion object {
        const val CHOOSE_KEY = "purpose_page_choose"

        /** The From and the To date as texts, an empty text for no date. */
        const val DATES_KEY = "purpose_page_dates"
        val NO_DATES = arrayListOf("", "")
    }
}
