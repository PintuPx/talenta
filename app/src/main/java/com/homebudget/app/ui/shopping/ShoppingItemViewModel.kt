package com.homebudget.app.ui.shopping

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.common.MAX_ITEM_NAME
import com.homebudget.app.ui.common.attempt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import javax.inject.Inject

/** The form as typed, kept over process death. [original] is what it started from, for "Discard changes?". */
@Serializable
data class ShoppingFields(
    val name: String = "",
    val quantity: String = "",
    val unit: String? = null,
    val priority: String = ShoppingPriority.NEEDED.name,
    val categoryId: Long? = null,
    val buyByDay: Long? = null,
)

@Serializable
internal data class ShoppingDraft(
    val fields: ShoppingFields,
    val original: ShoppingFields,
    val stockItemUid: String? = null,
    val privateSpace: Boolean = false,
)

data class ShoppingItemUiState(
    val loading: Boolean = true,
    val editing: Boolean = false,
    val fields: ShoppingFields = ShoppingFields(),
    val categories: List<Category> = emptyList(),
    val nameError: String? = null,
    val quantityError: String? = null,
    val error: String? = null,
    val saving: Boolean = false,
    /** The screen has nothing more to do and closes. */
    val closed: Boolean = false,
) {
    val unit: StockUnit? get() = LineQuantity.unitOf(fields.unit)
    val priority: ShoppingPriority
        get() = ShoppingPriority.entries.firstOrNull { it.name == fields.priority } ?: ShoppingPriority.NEEDED
    val buyBy: LocalDate? get() = fields.buyByDay?.let(LocalDate::ofEpochDay)
}

@HiltViewModel
class ShoppingItemViewModel @Inject constructor(
    private val shopping: ShoppingRepository,
    categories: CategoryRepository,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** Blank = a new item. */
    private val uid: String = savedStateHandle.get<String>("uid").orEmpty()

    private var draft: ShoppingDraft? = null
    private val form = MutableStateFlow(ShoppingItemUiState(editing = uid.isNotEmpty()))

    /** The form itself, not a flow worked out from it, so a key press is never answered with an older text. */
    val state: StateFlow<ShoppingItemUiState> = form.asStateFlow()

    val dirty: Boolean get() = draft?.let { it.fields != it.original } ?: false

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    init {
        viewModelScope.launch { categories.observeCategories().collect { cats -> form.update { it.copy(categories = cats) } } }
        val saved = savedStateHandle.readDraft(DRAFT_KEY, ShoppingDraft.serializer())
        when {
            saved != null -> show(saved)
            uid.isEmpty() -> show(ShoppingDraft(ShoppingFields(), ShoppingFields(), privateSpace = inPrivateSpace()))
            else -> viewModelScope.launch {
                var entry: ShoppingEntry? = null
                if (!attempt({ messages.show("Could not load the shopping list") }) { entry = shopping.get(uid) }) {
                    close()
                    return@launch
                }
                val found = entry
                if (found == null) {
                    messages.show("That is no longer available.")
                    close()
                } else {
                    val fields = found.toFields()
                    show(ShoppingDraft(fields, fields, found.stockItemUid, inPrivateSpace()))
                }
            }
        }
        // What was typed in one space is never saved into the other.
        viewModelScope.launch {
            spaceProvider.current.collect {
                if (draft?.let { d -> d.privateSpace != inPrivateSpace() } == true) close()
            }
        }
    }

    private fun show(value: ShoppingDraft) {
        draft = value
        savedStateHandle.writeDraft(DRAFT_KEY, ShoppingDraft.serializer(), value)
        form.update { it.copy(loading = false, fields = value.fields) }
    }

    private fun close() {
        draft = null
        savedStateHandle.writeDraft(DRAFT_KEY, ShoppingDraft.serializer(), null)
        form.update { it.copy(closed = true) }
    }

    private fun edit(transform: (ShoppingFields) -> ShoppingFields) {
        val current = draft ?: return
        show(current.copy(fields = transform(current.fields)))
        form.update { it.copy(error = null) }
    }

    fun setName(text: String) {
        edit { it.copy(name = text.take(MAX_ITEM_NAME)) }
        form.update { it.copy(nameError = null) }
    }

    fun setQuantity(text: String) {
        edit { it.copy(quantity = text.take(12)) }
        form.update { it.copy(quantityError = null) }
    }

    fun setUnit(unit: StockUnit?) {
        edit { it.copy(unit = unit?.name) }
        form.update { it.copy(quantityError = null) }
    }

    fun setPriority(priority: ShoppingPriority) = edit { it.copy(priority = priority.name) }
    fun setCategory(id: Long?) = edit { it.copy(categoryId = id) }
    fun setBuyBy(date: LocalDate?) = edit { it.copy(buyByDay = date?.toEpochDay()) }

    fun save() {
        val current = draft ?: return
        if (form.value.saving) return
        val f = current.fields
        val unit = LineQuantity.unitOf(f.unit)
        val typed = f.quantity.isNotBlank()
        // Without a unit a quantity may have decimals, as on a line.
        val milli = if (typed) InventoryRules.parseQuantity(f.quantity, StockUnit.KG) else null
        val nameError = if (f.name.isBlank()) "Enter a name" else null
        val quantityError = if (typed && milli == null) "Enter a valid quantity" else LineQuantity.problem(milli, f.unit)
        if (nameError != null || quantityError != null) {
            form.update { it.copy(nameError = nameError, quantityError = quantityError) }
            return
        }
        val entry = ShoppingEntry(
            uid = uid,
            name = f.name.trim(),
            quantityMilli = milli,
            unit = unit,
            priority = ShoppingPriority.entries.firstOrNull { it.name == f.priority } ?: ShoppingPriority.NEEDED,
            buyBy = f.buyByDay?.let(LocalDate::ofEpochDay),
            stockItemUid = current.stockItemUid,
            groupId = f.categoryId,
        )
        form.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            var gone = false
            val ok = attempt({ message -> form.update { it.copy(error = message) } }) {
                val stored = if (uid.isEmpty()) null else shopping.get(uid)
                gone = uid.isNotEmpty() && stored == null
                // The stock link as it is now: it changes when the stock item is merged or deleted meanwhile.
                if (!gone) shopping.save(if (stored == null) entry else entry.copy(stockItemUid = stored.stockItemUid))
            }
            form.update { it.copy(saving = false) }
            when {
                gone -> form.update { it.copy(error = "This item was deleted.") }
                ok -> close()
            }
        }
    }

    fun delete() {
        if (uid.isEmpty() || form.value.saving) return
        form.update { it.copy(saving = true) }
        viewModelScope.launch {
            val ok = attempt({ message -> form.update { it.copy(error = message) } }) {
                val deleted = shopping.delete(uid)
                messages.show(UserMessage("Item deleted", "Undo") { shopping.restore(deleted) })
            }
            form.update { it.copy(saving = false) }
            if (ok) close()
        }
    }

    private fun ShoppingEntry.toFields() = ShoppingFields(
        name = name,
        quantity = quantityMilli?.let(LineQuantity::formatQuantity).orEmpty(),
        unit = unit?.name,
        priority = priority.name,
        categoryId = groupId,
        buyByDay = buyBy?.toEpochDay(),
    )

    private companion object {
        const val DRAFT_KEY = "shopping_item_draft"
    }
}
