package com.homebudget.app.domain.inventory

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** One change to the stock on [day], in thousandths of the item's unit. */
internal data class StockStep(val day: LocalDate, val deltaMilli: Long)

/** Where the recorded stock starts ([startDay] is null when it is unknown) and what changed it, in order. */
internal data class StockTimeline(
    val startDay: LocalDate?,
    val startMilli: Long,
    val steps: List<StockStep>,
    val counted: Boolean,
    val checkQuantity: Boolean,
    val coming: List<StockPurchase>,
    val sinceCount: List<StockPurchase>,
)

/** Recorded stock: the last count, plus purchases since, less wasted and returned. Never stored. */
object RecordedStockRules {
    fun recorded(history: StockHistory, now: LocalDateTime): RecordedStock {
        val timeline = timeline(history, now)
        val milli = if (timeline.startDay == null) {
            null
        } else {
            timeline.steps.fold(timeline.startMilli) { level, step -> apply(level, step.deltaMilli) }
        }
        return RecordedStock(milli, timeline.counted, timeline.checkQuantity, timeline.coming, timeline.sinceCount)
    }

    /** The stock after one change: never below zero and never above the quantity limit. */
    internal fun apply(level: Long, deltaMilli: Long): Long =
        (level + deltaMilli).coerceIn(0L, InventoryRules.MAX_QUANTITY_MILLI)

    internal fun timeline(history: StockHistory, now: LocalDateTime): StockTimeline {
        val nowMinute = minute(now)
        val count = history.events.filter { it.kind == StockEventKind.COUNT }
            .maxWithOrNull(compareBy<StockEvent> { minute(it.at) }.thenBy { it.sequence })
        val countAt = count?.let { minute(it.at) }

        val (coming, bought) = history.purchases.sortedBy { minute(it.at) }
            .partition { minute(it.at) > nowMinute }
        val sinceCount = bought.filter { countAt == null || minute(it.at) > countAt }
        var checkQuantity = false

        // Purchases (rank 0) come before removals (rank 1) of the same minute.
        val changes = mutableListOf<Change>()
        for (purchase in sinceCount) {
            val milli = purchase.quantityMilli?.let {
                UnitConversion.convert(it, purchase.unit, purchase.pack, history.unit)
            }
            if (milli == null) checkQuantity = true else changes += Change(minute(purchase.at), 0, 0, milli)
        }
        val firstPurchaseAt = changes.firstOrNull()?.at

        for (event in history.events) {
            if (event.kind == StockEventKind.COUNT) continue
            val at = minute(event.at)
            val applies = if (count != null) {
                at > countAt!! || (at == countAt && event.sequence > count.sequence)
            } else {
                firstPurchaseAt != null && at >= firstPurchaseAt
            }
            if (!applies) continue
            val milli = convert(event.quantity, history.unit)
            if (milli == null) checkQuantity = true else changes += Change(at, 1, event.sequence, -milli)
        }
        val steps = changes.sortedWith(compareBy<Change> { it.at }.thenBy { it.rank }.thenBy { it.sequence })
            .map { StockStep(it.at.toLocalDate(), it.delta) }

        val startDay: LocalDate?
        val startMilli: Long
        if (count != null) {
            val milli = convert(count.quantity, history.unit)
            // A count that can't be read in the item's unit leaves the stock unknown; an older one isn't used.
            if (milli == null) checkQuantity = true
            startDay = if (milli == null) null else count.at.toLocalDate()
            startMilli = milli ?: 0L
        } else {
            startDay = firstPurchaseAt?.toLocalDate()
            startMilli = 0L
        }
        return StockTimeline(startDay, startMilli, steps, count != null, checkQuantity, coming, sinceCount)
    }

    private data class Change(val at: LocalDateTime, val rank: Int, val sequence: Long, val delta: Long)

    private fun convert(quantity: Quantity, to: StockUnit): Long? =
        UnitConversion.convert(quantity.milli, quantity.unit, null, to)

    private fun minute(at: LocalDateTime): LocalDateTime = at.truncatedTo(ChronoUnit.MINUTES)
}
