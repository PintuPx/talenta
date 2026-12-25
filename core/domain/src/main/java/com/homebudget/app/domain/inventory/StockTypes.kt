package com.homebudget.app.domain.inventory

import java.time.LocalDate
import java.time.LocalDateTime

/** A quantity in thousandths of [unit]: 1.5 kg = 1500. */
data class Quantity(val milli: Long, val unit: StockUnit)

/** What one pack holds; [unit] is never [StockUnit.PACK]. */
data class PackSize(val milli: Long, val unit: StockUnit)

enum class StockEventKind { COUNT, WASTED, RETURNED }

/** A count, waste or return. [at] is local time cut to the minute; [sequence] is the entry order. */
data class StockEvent(val kind: StockEventKind, val quantity: Quantity, val at: LocalDateTime, val sequence: Long)

/** A bought expense or bill line linked to the item. */
data class StockPurchase(val quantityMilli: Long?, val unit: StockUnit?, val pack: PackSize?, val at: LocalDateTime)

/** [quantity] is used per [days] days (1..3650), from [from] onwards. */
data class UseRate(val from: LocalDate, val quantity: Quantity, val days: Int)

/** Everything about one item; records of items merged into it are already included. */
data class StockHistory(
    val unit: StockUnit,
    val events: List<StockEvent>,
    val purchases: List<StockPurchase>,
    val uses: List<UseRate>,
)

/** [milli] is null when the stock is unknown; it is never shown as 0 then. */
data class RecordedStock(
    val milli: Long?,
    val counted: Boolean,
    val checkQuantity: Boolean,
    val coming: List<StockPurchase>,
    val sinceCount: List<StockPurchase>,
)

data class Forecast(
    val estimateMilli: Long?,
    val lastsDays: Int?,
    val lastsUntil: LocalDate?,
    val buyBy: LocalDate?,
)

sealed interface Suggestion {
    data class Amount(val quantity: Quantity) : Suggestion
    data object BelowLowLevel : Suggestion
    data object OnlyCoversLowLevel : Suggestion
    data object NotAvailable : Suggestion
}

enum class StockStatus { OUT, LOW, IN_STOCK, NOT_COUNTED }
