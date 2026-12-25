package com.homebudget.app.ui.stock

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.inventory.StockItemDetails
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.StockStatus
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.theme.LocalFinanceColors
import java.time.LocalDate

internal fun amountText(milli: Long, unit: StockUnit): String = InventoryRules.formatQuantity(milli, unit)

/** The unit and the other one of its kind (kg and g, L and ml). */
internal fun unitsOfKind(unit: StockUnit): List<StockUnit> =
    StockUnit.entries.filter { LineQuantity.family(it) == LineQuantity.family(unit) }

/** A typed quantity: [milli] is null when [error] says why it can't be used. */
internal data class TypedQuantity(val milli: Long?, val error: String?)

internal fun typedQuantity(text: String, unit: StockUnit, allowZero: Boolean): TypedQuantity {
    if (text.isBlank()) return TypedQuantity(null, "Enter an amount")
    val milli = InventoryRules.parseQuantity(text, unit)
    return when {
        milli == null && unit.decimals == 0 -> TypedQuantity(null, "Enter a whole number of ${unit.label}")
        milli == null -> TypedQuantity(null, "Enter a valid amount")
        milli == 0L && !allowZero -> TypedQuantity(null, "Enter an amount above 0")
        else -> TypedQuantity(milli, null)
    }
}

/** The amount shown for an item; [estimated] puts "About" before it. [milli] null is unknown, never 0. */
internal data class ShownStock(val milli: Long?, val estimated: Boolean)

internal fun shownStock(item: StockItemDetails, today: LocalDate): ShownStock {
    val milli = item.forecast.estimateMilli ?: item.recorded.milli
    val used = (item.use?.quantity?.milli ?: 0L) > 0L
    // A count is exact on its own day.
    val countedToday = item.lastCountedAt?.toLocalDate() == today && milli == item.recorded.milli
    // Earlier use still lowers the estimate after the use was set to 0.
    return ShownStock(milli, milli != null && !countedToday && (used || milli != item.recorded.milli))
}

internal fun stockText(shown: ShownStock, unit: StockUnit): String = when {
    shown.milli == null -> "Unknown"
    shown.estimated -> "About " + amountText(shown.milli, unit)
    else -> amountText(shown.milli, unit)
}

internal fun dayOrToday(date: LocalDate, today: LocalDate): String =
    if (!date.isAfter(today)) "Today" else date.format(DateFormats.date)

internal fun daysText(days: Int): String = if (days == 1) "1 day" else "$days days"

internal fun statusLabel(status: StockStatus): String = when (status) {
    StockStatus.OUT -> "Out of stock"
    StockStatus.LOW -> "Low stock"
    StockStatus.IN_STOCK -> "In stock"
    StockStatus.NOT_COUNTED -> "Not counted"
}

@Composable
internal fun statusColor(status: StockStatus): Color = when (status) {
    StockStatus.OUT -> MaterialTheme.colorScheme.error
    StockStatus.LOW -> LocalFinanceColors.current.warning
    StockStatus.IN_STOCK, StockStatus.NOT_COUNTED -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Stock to 0 and onto the shopping list, with one Undo for both. */
internal suspend fun markOutOfStockWithUndo(
    stock: StockRepository,
    messages: UserMessages,
    uid: String,
) {
    attempt(messages::show) {
        val token = stock.markOutOfStock(uid)
        val text = if (token.addedListUid != null) {
            "Marked out of stock and added to the shopping list"
        } else {
            "Marked out of stock"
        }
        messages.show(UserMessage(text, "Undo") { stock.undoOutOfStock(token) })
    }
}
