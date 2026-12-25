package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.finance.LineQuantity
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** How long stock lasts at a typed use, and what to buy. Whole-number arithmetic only. */
object ForecastRules {
    /** Longest use period and longest "Lasts"; above it there are no dates. */
    const val MAX_DAYS = 3650

    /** Items whose Buy by date is at most this many days away are suggested. */
    const val SUGGEST_WITHIN_DAYS = 7

    /**
     * Today's estimate and dates. A "Lasts" above [MAX_DAYS] is returned as [MAX_DAYS] with no dates, which
     * reads as "more than". [lowStockMilli] is in the item's unit; 0 means no low level.
     */
    fun forecast(history: StockHistory, now: LocalDateTime, lowStockMilli: Long): Forecast {
        val state = state(history, now) ?: return Forecast(null, null, null, null)
        val rate = state.rate
        if (rate == null || rate.num.signum() == 0) return Forecast(state.estimate, null, null, null)
        val available = state.available(rate)
        val lasts = floorDiv(available, rate.num).max(BigInteger.ZERO)
        if (lasts > MAX_DAYS.toBigInteger()) return Forecast(state.estimate, MAX_DAYS, null, null)
        val low = lowStockMilli.coerceAtLeast(0).toBigInteger()
        val untilLow = ceilDiv(available - low * rate.den, rate.num).max(BigInteger.ZERO).min(lasts)
        val today = now.toLocalDate()
        return Forecast(
            estimateMilli = state.estimate,
            lastsDays = lasts.toInt(),
            lastsUntil = today.plusDays(lasts.toLong()),
            buyBy = today.plusDays(untilLow.toLong()),
        )
    }

    /** [keepDays] days of use less the estimate on the Buy by day, rounded up once. */
    fun suggestion(history: StockHistory, now: LocalDateTime, lowStockMilli: Long, keepDays: Int?): Suggestion {
        if (keepDays == null || keepDays !in 1..MAX_DAYS) return Suggestion.NotAvailable
        val rate = currentRate(history, now.toLocalDate())
        if (rate == null || rate.num.signum() == 0) return Suggestion.NotAvailable
        val keep = rate.num * keepDays.toBigInteger()
        if (lowStockMilli > 0) {
            val compared = keep.compareTo(lowStockMilli.toBigInteger() * rate.den)
            if (compared < 0) return Suggestion.BelowLowLevel
            if (compared == 0) return Suggestion.OnlyCoversLowLevel
        }
        val state = state(history, now) ?: return Suggestion.NotAvailable
        val buyBy = forecast(history, now, lowStockMilli).buyBy ?: return Suggestion.NotAvailable
        val days = ChronoUnit.DAYS.between(now.toLocalDate(), buyBy).toBigInteger()
        val left = (state.available(rate) - rate.num * days).max(BigInteger.ZERO)
        val needed = keep - left
        if (needed.signum() <= 0) return Suggestion.NotAvailable
        val step = if (history.unit == StockUnit.KG || history.unit == StockUnit.L) 100L else 1000L
        val rounded = ceilDiv(needed, rate.den * step.toBigInteger()) * step.toBigInteger()
        if (rounded > InventoryRules.MAX_QUANTITY_MILLI.toBigInteger()) return Suggestion.NotAvailable
        return Suggestion.Amount(Quantity(rounded.toLong(), history.unit))
    }

    /**
     * Whether the item belongs in Suggestions: Buy by today or within [SUGGEST_WITHIN_DAYS] days, or, without
     * a use, recorded stock at or below a low level above 0. The caller leaves out untracked and listed items.
     */
    fun isSuggested(history: StockHistory, now: LocalDateTime, lowStockMilli: Long): Boolean {
        val rate = currentRate(history, now.toLocalDate())
        if (rate == null || rate.num.signum() == 0) {
            val recorded = RecordedStockRules.recorded(history, now).milli ?: return false
            return lowStockMilli > 0 && recorded <= lowStockMilli
        }
        val buyBy = forecast(history, now, lowStockMilli).buyBy ?: return false
        return !buyBy.isAfter(now.toLocalDate().plusDays(SUGGEST_WITHIN_DAYS.toLong()))
    }

    /**
     * Full days [stock] covers at [use] per [useDays] days, at most [MAX_DAYS]. Null when the use is 0 or the
     * values can't be compared.
     */
    fun lastsDays(stock: Quantity, use: Quantity, useDays: Int): Int? {
        if (stock.milli < 0) return null
        val rate = rate(use, useDays, stock.unit) ?: return null
        if (rate.num.signum() == 0) return null
        return (stock.milli.toBigInteger() * rate.den / rate.num).min(MAX_DAYS.toBigInteger()).toInt()
    }

    /** A typed "Lasts": that stock per that many days, from [from]. Null when [lastsDays] isn't 1..[MAX_DAYS]. */
    fun useFor(stock: Quantity, lastsDays: Int, from: LocalDate): UseRate? {
        if (stock.milli < 0 || lastsDays !in 1..MAX_DAYS) return null
        return UseRate(from, stock, lastsDays)
    }

    /** The stock in [unit] that covers [lastsDays] days, rounded up. Null when invalid or above the limit. */
    fun stockFor(use: Quantity, useDays: Int, lastsDays: Int, unit: StockUnit): Long? {
        if (lastsDays !in 1..MAX_DAYS) return null
        val rate = rate(use, useDays, unit) ?: return null
        val milli = ceilDiv(rate.num * lastsDays.toBigInteger(), rate.den)
        return if (milli > InventoryRules.MAX_QUANTITY_MILLI.toBigInteger()) null else milli.toLong()
    }

    /** Thousandths of the item's unit used per day, as the fraction [num] / [den]. */
    private data class Rate(val num: BigInteger, val den: BigInteger)

    /** [elapsed] is the number of days the current use has been applied up to today. */
    private data class State(val estimate: Long, val rate: Rate?, val elapsed: Long) {
        /** The estimate times [Rate.den], less the part of a thousandth already used but not yet taken off. */
        fun available(rate: Rate): BigInteger =
            estimate.toBigInteger() * rate.den - (rate.num * elapsed.toBigInteger()).mod(rate.den)
    }

    /** A use and the days it applies to: [start] inclusive, [end] exclusive (null = no end). */
    private data class Segment(val start: LocalDate, val end: LocalDate?, val rate: Rate?)

    private fun state(history: StockHistory, now: LocalDateTime): State? {
        val timeline = RecordedStockRules.timeline(history, now)
        val startDay = timeline.startDay ?: return null
        val today = now.toLocalDate()
        val segments = segments(history, startDay)
        var level = timeline.startMilli
        var day = startDay
        for (step in timeline.steps) {
            level = consume(level, segments, day, step.day)
            level = RecordedStockRules.apply(level, step.deltaMilli)
            if (step.day.isAfter(day)) day = step.day
        }
        level = consume(level, segments, day, today)
        val current = segments.lastOrNull { !it.start.isAfter(today) } ?: segments.firstOrNull()
        val elapsed = current?.let { ChronoUnit.DAYS.between(it.start, today).coerceAtLeast(0) } ?: 0L
        return State(level, current?.rate, elapsed)
    }

    /** One entry per day of change; of two changes on a day, the later in the list wins. */
    private fun uses(history: StockHistory): List<UseRate> =
        history.uses.sortedBy { it.from }.associateBy { it.from }.values.toList()

    private fun segments(history: StockHistory, startDay: LocalDate): List<Segment> {
        val uses = uses(history)
        // The first use applies from the start of the stock; later ones from their own day.
        val starts = uses.mapIndexed { i, use ->
            if (i == 0 || use.from.isBefore(startDay)) startDay else use.from
        }
        return uses.mapIndexed { i, use ->
            Segment(starts[i], starts.getOrNull(i + 1), rate(use.quantity, use.days, history.unit))
        }
    }

    private fun currentRate(history: StockHistory, today: LocalDate): Rate? {
        val uses = uses(history)
        val use = uses.lastOrNull { !it.from.isAfter(today) } ?: uses.firstOrNull() ?: return null
        return rate(use.quantity, use.days, history.unit)
    }

    private fun rate(use: Quantity, days: Int, unit: StockUnit): Rate? {
        if (days !in 1..MAX_DAYS || use.milli < 0) return null
        if (LineQuantity.family(use.unit) != LineQuantity.family(unit)) return null
        return Rate(
            use.milli.toBigInteger() * UnitConversion.size(use.unit).toBigInteger(),
            days.toBigInteger() * UnitConversion.size(unit).toBigInteger(),
        )
    }

    /**
     * [level] after the use from day [from] to day [to]. Each use is worked out from its own start day, so
     * rounding down never builds up.
     */
    private fun consume(level: Long, segments: List<Segment>, from: LocalDate, to: LocalDate): Long {
        var left = level
        for (segment in segments) {
            val rate = segment.rate ?: continue
            val low = if (from.isAfter(segment.start)) from else segment.start
            val high = if (segment.end != null && segment.end.isBefore(to)) segment.end else to
            if (!high.isAfter(low)) continue
            fun usedBy(day: LocalDate): BigInteger =
                rate.num * ChronoUnit.DAYS.between(segment.start, day).toBigInteger() / rate.den
            val used = usedBy(high) - usedBy(low)
            left -= used.min(left.toBigInteger()).toLong()
        }
        return left
    }

    /** Division rounded down, for a positive [divisor]. */
    private fun floorDiv(value: BigInteger, divisor: BigInteger): BigInteger {
        val parts = value.divideAndRemainder(divisor)
        return if (parts[1].signum() < 0) parts[0] - BigInteger.ONE else parts[0]
    }

    private fun ceilDiv(value: BigInteger, divisor: BigInteger): BigInteger =
        floorDiv(value.negate(), divisor).negate()
}
