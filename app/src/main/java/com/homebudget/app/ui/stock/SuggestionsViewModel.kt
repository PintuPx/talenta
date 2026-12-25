package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockSuggestion
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.inventory.Suggestion
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.domain.shopping.ShoppingRules
import com.homebudget.app.domain.shopping.TickedSuggestion
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

/** Ticks and changed quantities, kept over process death. A key in [quantities] with null means no quantity. */
@Serializable
data class SuggestionChoices(
    val ticked: Set<String> = emptySet(),
    val quantities: Map<String, Long?> = emptyMap(),
    /** The item whose quantity is being typed. */
    val typingUid: String? = null,
    val typed: String = "",
    val typedError: String? = null,
    val privateSpace: Boolean = false,
)

data class SuggestionRow(
    val uid: String,
    val name: String,
    val unit: StockUnit,
    val iconKey: String?,
    val colorArgb: Long?,
    val reason: String,
    val hint: String?,
    val buyByText: String?,
    val quantityMilli: Long?,
    val ticked: Boolean,
) {
    val canLess: Boolean get() = ShoppingRules.less(quantityMilli, unit) != null
}

data class SuggestionsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val rows: List<SuggestionRow> = emptyList(),
    val choices: SuggestionChoices = SuggestionChoices(),
    val saving: Boolean = false,
) {
    val selected: Int get() = rows.count { it.ticked }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SuggestionsViewModel @Inject constructor(
    private val stock: StockRepository,
    private val shopping: ShoppingRepository,
    categories: CategoryRepository,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider,
    todayProvider: TodayProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private val choices = MutableStateFlow(
        savedStateHandle.readDraft(KEY, SuggestionChoices.serializer())?.takeIf { it.privateSpace == inPrivateSpace() }
            ?: SuggestionChoices(privateSpace = inPrivateSpace()),
    )
    /** The choices themselves: the quantity being typed is shown from here, never from the worked-out [state]. */
    val typing: StateFlow<SuggestionChoices> = choices.asStateFlow()
    private val saving = MutableStateFlow(false)
    private val retry = MutableStateFlow(0)
    private var suggestions: List<StockSuggestion> = emptyList()

    val state: StateFlow<SuggestionsUiState> = retry.flatMapLatest {
        combine(
            stock.observeSuggestions(),
            categories.observeCategories(),
            todayProvider.today,
            choices,
            saving,
        ) { found, cats, today, c, busy -> build(found, cats, today, c, busy) }
            .catch { emit(SuggestionsUiState(loading = false, error = "Could not load suggestions")) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SuggestionsUiState())

    init {
        viewModelScope.launch {
            spaceProvider.current.collect {
                if (choices.value.privateSpace != inPrivateSpace()) set(SuggestionChoices(privateSpace = inPrivateSpace()))
            }
        }
        // An item that is no longer suggested loses its tick. Starts again with Try again, because a failed read ends the flow.
        viewModelScope.launch {
            retry.flatMapLatest {
                stock.observeSuggestions().map { list -> list.mapTo(HashSet()) { it.uid } }.catch { }
            }.collect { present ->
                val c = choices.value
                if (!present.containsAll(c.ticked)) set(c.copy(ticked = c.ticked.intersect(present)))
            }
        }
    }

    private fun set(value: SuggestionChoices) {
        choices.value = value
        savedStateHandle.writeDraft(KEY, SuggestionChoices.serializer(), value)
    }

    private fun quantityOf(s: StockSuggestion, c: SuggestionChoices): Long? =
        if (s.uid in c.quantities) c.quantities[s.uid] else (s.suggestion as? Suggestion.Amount)?.quantity?.milli

    private fun build(
        found: List<StockSuggestion>,
        categories: List<Category>,
        today: LocalDate,
        c: SuggestionChoices,
        busy: Boolean,
    ): SuggestionsUiState {
        suggestions = found
        val byId = categories.associateBy { it.id }
        return SuggestionsUiState(
            loading = false,
            rows = found.map { s ->
                val category = s.categoryId?.let { byId[it] }
                SuggestionRow(
                    uid = s.uid,
                    name = s.name,
                    unit = s.unit,
                    iconKey = category?.iconKey,
                    colorArgb = category?.colorArgb,
                    reason = reason(s),
                    hint = if (s.hasUse) null else "Add daily use to estimate",
                    buyByText = s.buyBy?.let {
                        if (!it.isAfter(today)) "Buy by today" else "Buy by " + dayOrToday(it, today)
                    },
                    quantityMilli = quantityOf(s, c),
                    ticked = s.uid in c.ticked,
                )
            },
            choices = c,
            saving = busy,
        )
    }

    private fun reason(s: StockSuggestion): String {
        val shown = s.shownMilli ?: return "Unknown quantity"
        val days = s.lastsDays
        val low = s.lowStockMilli > 0 && shown <= s.lowStockMilli
        if (!low && days != null) return "About ${daysText(days)} left"
        val left = (if (s.estimated) "About " else "") + amountText(shown, s.unit) + " left"
        return if (s.lowStockMilli > 0) "$left, low level ${amountText(s.lowStockMilli, s.unit)}" else left
    }

    fun toggle(uid: String) {
        val c = choices.value
        set(c.copy(ticked = if (uid in c.ticked) c.ticked - uid else c.ticked + uid))
    }

    private fun setQuantity(uid: String, milli: Long?) {
        val c = choices.value
        set(c.copy(quantities = c.quantities + (uid to milli)))
    }

    fun more(uid: String) {
        val s = suggestions.firstOrNull { it.uid == uid } ?: return
        setQuantity(uid, ShoppingRules.more(quantityOf(s, choices.value), s.unit))
    }

    fun less(uid: String) {
        val s = suggestions.firstOrNull { it.uid == uid } ?: return
        val next = ShoppingRules.less(quantityOf(s, choices.value), s.unit) ?: return
        setQuantity(uid, next)
    }

    fun startTyping(uid: String) {
        val s = suggestions.firstOrNull { it.uid == uid } ?: return
        val now = quantityOf(s, choices.value)
        val text = now?.let { InventoryRules.formatQuantity(it, s.unit).substringBeforeLast(' ') }.orEmpty()
        set(choices.value.copy(typingUid = uid, typed = text, typedError = null))
    }

    fun setTyped(text: String) = set(choices.value.copy(typed = text.take(12), typedError = null))

    fun cancelTyping() = set(choices.value.copy(typingUid = null, typed = "", typedError = null))

    /** Empty clears the quantity; the item can be added without one. */
    fun acceptTyped() {
        val c = choices.value
        val s = suggestions.firstOrNull { it.uid == c.typingUid } ?: return cancelTyping()
        val milli = if (c.typed.isBlank()) {
            null
        } else {
            val typed = typedQuantity(c.typed, s.unit, allowZero = false)
            typed.milli ?: return set(c.copy(typedError = typed.error))
        }
        set(c.copy(quantities = c.quantities + (s.uid to milli), typingUid = null, typed = "", typedError = null))
    }

    fun tryAgain() = retry.update { it + 1 }

    /** All ticked items or none. */
    fun add() {
        if (saving.value) return
        val c = choices.value
        val ticked = suggestions.filter { it.uid in c.ticked }.map { s ->
            val quantity = quantityOf(s, c)
            TickedSuggestion(
                uid = UUID.randomUUID().toString(),
                name = s.name,
                quantityMilli = quantity,
                unit = if (quantity == null) null else s.unit,
                groupId = s.categoryId,
                stockItemUid = s.uid,
                buyBy = s.buyBy,
            )
        }
        if (ticked.isEmpty()) return
        saving.value = true
        viewModelScope.launch {
            attempt(messages::show) {
                val result = shopping.addSuggestions(ticked)
                val added = result.added.size
                val parts = listOfNotNull(
                    when (added) {
                        0 -> null
                        1 -> "1 item added to the shopping list"
                        else -> "$added items added to the shopping list"
                    },
                    when (result.alreadyListed) {
                        0 -> null
                        1 -> "1 was already on the list"
                        else -> "${result.alreadyListed} were already on the list"
                    },
                )
                messages.show(parts.joinToString(". "))
                set(SuggestionChoices(privateSpace = inPrivateSpace()))
            }
            saving.value = false
        }
    }

    private companion object {
        const val KEY = "suggestion_choices"
    }
}
