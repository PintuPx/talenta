package com.homebudget.app.ui.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.Quantity
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.shopping.ShoppingRepository
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.UnitField
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate

@Serializable
data class SetStockDraft(
    val uid: String,
    /** Starts empty, so an estimate is never confirmed by accident. */
    val amount: String = "",
    val unit: String? = null,
    val privateSpace: Boolean = false,
    val error: String? = null,
)

data class SetStockUi(val item: StockItemDetails, val draft: SetStockDraft) {
    val unit: StockUnit get() = LineQuantity.unitOf(draft.unit) ?: item.ref.unit
}

/** The Set stock sheet's state, shared by the Stock list and the item page. */
@OptIn(ExperimentalCoroutinesApi::class)
class SetStockController(
    private val savedStateHandle: SavedStateHandle,
    private val stock: StockRepository,
    private val shopping: ShoppingRepository,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider,
    private val scope: CoroutineScope,
) {
    private val draft = MutableStateFlow(
        savedStateHandle.readDraft(KEY, SetStockDraft.serializer())?.takeIf { it.privateSpace == inPrivateSpace() },
    )
    /** What is typed, shown from here and never from the worked-out [state]. */
    val typed: StateFlow<SetStockDraft?> = draft.asStateFlow()
    private var saving = false

    val state: StateFlow<SetStockUi?> = combine(
        draft,
        draft.map { it?.uid }.distinctUntilChanged().flatMapLatest { uid ->
            if (uid == null) flowOf(null) else stock.observeItem(uid).catch { emit(null) }
        },
    ) { d, item -> if (d != null && item != null && item.ref.uid == d.uid) SetStockUi(item, d) else null }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        scope.launch {
            spaceProvider.current.collect { if (draft.value?.privateSpace != inPrivateSpace()) set(null) }
        }
    }

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private fun set(value: SetStockDraft?) {
        draft.value = value
        savedStateHandle.writeDraft(KEY, SetStockDraft.serializer(), value)
    }

    fun open(uid: String) = set(SetStockDraft(uid, privateSpace = inPrivateSpace()))
    fun dismiss() = set(null)
    fun setAmount(text: String) = draft.value?.let { set(it.copy(amount = text.take(12), error = null)) } ?: Unit
    fun setUnit(unit: StockUnit) = draft.value?.let { set(it.copy(unit = unit.name, error = null)) } ?: Unit

    fun save() {
        val ui = state.value ?: return
        val d = draft.value?.takeIf { it.uid == ui.item.ref.uid } ?: return
        if (saving) return
        val unit = SetStockUi(ui.item, d).unit
        val typed = typedQuantity(d.amount, unit, allowZero = true)
        val milli = typed.milli
        if (milli == null) {
            set(d.copy(error = typed.error))
            return
        }
        saving = true
        scope.launch {
            val ok = attempt({ failed(d, it) }) {
                val token = stock.setStock(d.uid, Quantity(milli, unit))
                val text = "Stock set to " + amountText(milli, unit)
                messages.show(
                    when {
                        // 0 is a confirmed Out of stock: the list is offered, never added by itself.
                        milli == 0L && ui.item.onListUid == null ->
                            UserMessage(text, "Add to shopping list") { shopping.addStockItem(d.uid) }
                        milli == 0L -> UserMessage(text)
                        else -> UserMessage(text, "Undo") { stock.removeCount(token) }
                    },
                )
            }
            saving = false
            // Only the sheet that was saved; another item's may be open by now.
            if (ok && isOpenFor(d)) set(null)
        }
    }

    private fun isOpenFor(d: SetStockDraft) = draft.value?.let { it.uid == d.uid && it.privateSpace == d.privateSpace } == true

    /** Beside what is typed now. A sheet that was closed meanwhile stays closed, so the message is shown below. */
    private fun failed(d: SetStockDraft, message: String) {
        val now = draft.value
        if (now != null && isOpenFor(d)) set(now.copy(error = message)) else messages.show(message)
    }

    private companion object {
        const val KEY = "set_stock_draft"
    }
}

/** The Set stock sheet while it is open. */
@Composable
internal fun SetStockHost(controller: SetStockController, today: LocalDate) {
    val state by controller.state.collectAsStateWithLifecycle()
    val typed by controller.typed.collectAsStateWithLifecycle()
    val ui = state ?: return
    val draft = typed?.takeIf { it.uid == ui.item.ref.uid } ?: return
    SetStockSheet(
        ui.copy(draft = draft), today, controller::setAmount, controller::setUnit, controller::save, controller::dismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetStockSheet(
    ui: SetStockUi,
    today: LocalDate,
    onAmount: (String) -> Unit,
    onUnit: (StockUnit) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Set stock", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
            }
            Text(ui.item.ref.name)
            Text("Current stock", style = MaterialTheme.typography.bodyMedium)
            Text(stockText(shownStock(ui.item, today), ui.item.ref.unit), style = MaterialTheme.typography.titleMedium)
            Text(
                ui.item.lastCountedAt?.let { "Last counted " + it.toLocalDate().format(DateFormats.date) }
                    ?: "Never counted",
                style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ui.draft.amount,
                    onValueChange = onAmount,
                    label = { Text("New amount") },
                    isError = ui.draft.error != null,
                    supportingText = { Text(ui.draft.error ?: "Enter 0 if none remains.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                UnitField(
                    unit = ui.unit,
                    onSelect = { it?.let(onUnit) },
                    options = unitsOfKind(ui.item.ref.unit),
                    modifier = Modifier.width(112.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Info, contentDescription = null)
                Text("This corrects your stock. It doesn't create an expense.")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                Button(onClick = onSave, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save") }
            }
        }
    }
}
