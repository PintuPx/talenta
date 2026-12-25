package com.homebudget.app.ui.stock

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.AddStockResult
import com.homebudget.app.domain.inventory.NewStockItem
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.Category
import com.homebudget.app.ui.common.MAX_ITEM_NAME
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable
data class AddStockFields(
    val name: String = "",
    val unit: String? = null,
    val categoryId: Long? = null,
    val quantity: String = "",
)

@Serializable
internal data class AddStockDraft(val fields: AddStockFields, val privateSpace: Boolean)

data class AddStockUiState(
    val fields: AddStockFields = AddStockFields(),
    val categories: List<Category> = emptyList(),
    val nameError: String? = null,
    val unitError: String? = null,
    val quantityError: String? = null,
    val error: String? = null,
    val saving: Boolean = false,
    val closed: Boolean = false,
    /** The name already exists: that item is opened instead. */
    val existingUid: String? = null,
    /** The item just made. */
    val addedUid: String? = null,
) {
    val unit: StockUnit? get() = LineQuantity.unitOf(fields.unit)
}

/**
 * Opened with + the form is empty. "Add to stock" on an expense or bill line passes that line's name, unit and category
 * in the route; the quantity always starts empty, because what was bought is not what is at home.
 */
@HiltViewModel
class AddStockItemViewModel @Inject constructor(
    private val stock: StockRepository,
    categories: CategoryRepository,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private val saved = savedStateHandle.readDraft(DRAFT_KEY, AddStockDraft.serializer())
    private val openedPrivate = saved?.privateSpace ?: inPrivateSpace()
    private val initial = AddStockFields(
        name = savedStateHandle.get<String>(NAME_ARG).orEmpty().trim().take(MAX_ITEM_NAME),
        unit = LineQuantity.unitOf(savedStateHandle.get<String>(UNIT_ARG))?.name,
        categoryId = savedStateHandle.get<Long>(CATEGORY_ARG)?.takeIf { it > 0 },
    )
    private val form = MutableStateFlow(AddStockUiState(fields = saved?.fields ?: initial))

    /** The form itself, not a flow worked out from it, so a key press is never answered with an older text. */
    val state: StateFlow<AddStockUiState> = form.asStateFlow()

    val dirty: Boolean get() = form.value.fields != initial

    init {
        viewModelScope.launch { categories.observeCategories().collect { cats -> form.update { it.copy(categories = cats) } } }
        viewModelScope.launch {
            spaceProvider.current.collect { if (inPrivateSpace() != openedPrivate) close() }
        }
    }

    private fun keep(fields: AddStockFields?) {
        savedStateHandle.writeDraft(DRAFT_KEY, AddStockDraft.serializer(), fields?.let { AddStockDraft(it, openedPrivate) })
    }

    private fun close(existingUid: String? = null, addedUid: String? = null) {
        keep(null)
        form.update { it.copy(closed = true, existingUid = existingUid, addedUid = addedUid) }
    }

    private fun edit(transform: (AddStockFields) -> AddStockFields) {
        form.update {
            it.copy(fields = transform(it.fields), nameError = null, unitError = null, quantityError = null, error = null)
        }
        keep(form.value.fields)
    }

    fun setName(text: String) = edit { it.copy(name = text.take(MAX_ITEM_NAME)) }
    fun setUnit(unit: StockUnit?) = edit { it.copy(unit = unit?.name) }
    fun setCategory(id: Long?) = edit { it.copy(categoryId = id) }
    fun setQuantity(text: String) = edit { it.copy(quantity = text.take(12)) }

    fun save() {
        if (form.value.saving || form.value.closed) return
        val f = form.value.fields
        val unit = LineQuantity.unitOf(f.unit)
        val typed = unit?.let { typedQuantity(f.quantity, it, allowZero = true) }
        val nameError = if (f.name.isBlank()) "Enter a name" else null
        if (nameError != null || unit == null || typed?.milli == null) {
            form.update {
                it.copy(
                    nameError = nameError,
                    unitError = if (unit == null) "Pick a unit" else null,
                    quantityError = typed?.error,
                )
            }
            return
        }
        form.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            var result: AddStockResult? = null
            attempt({ message -> form.update { it.copy(error = message) } }) {
                result = stock.addItem(NewStockItem(f.name.trim(), unit, f.categoryId, typed.milli))
            }
            form.update { it.copy(saving = false) }
            when (val r = result) {
                is AddStockResult.Added -> {
                    messages.show(if (r.tracked) "Item added" else "Item added. Purchases don't update this item")
                    close(addedUid = r.uid)
                }
                is AddStockResult.Existing -> close(r.uid)
                null -> Unit
            }
        }
    }

    private companion object {
        const val DRAFT_KEY = "add_stock_draft"
        const val NAME_ARG = "name"
        const val UNIT_ARG = "unit"
        const val CATEGORY_ARG = "categoryId"
    }
}
