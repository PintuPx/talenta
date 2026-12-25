package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Schedule of a rule's cycles (§ 2.2, G1). Pure; `today` is never read here.
 * 0.5.0 Batch A: signatures by A0.3, bodies by A2.1.
 */
object CycleSchedule {
    /** The version of cycle [n]: the one with the greatest effectiveFrom <= [n]. */
    fun versionFor(rule: RuleFacts, n: Int): VersionFacts =
        rule.versions.lastOrNull { it.effectiveFrom <= n } ?: rule.versions.first()

    /** Due date-time of cycle [n]: `Recurrence.occurrence(v.startAt, v.frequency, v.interval, n - v.anchorCycle)` of `versionFor(n)`. */
    fun dueAt(rule: RuleFacts, n: Int): LocalDateTime {
        val v = versionFor(rule, n)
        return Recurrence.occurrence(v.startAt, v.frequency, v.interval, n - v.anchorCycle)
    }

    /** Local date of [dueAt]. */
    fun due(rule: RuleFacts, n: Int): LocalDate = dueAt(rule, n).toLocalDate()

    /** due(n) minus the version's bill offset, or null when it has no bill date. */
    fun billDate(rule: RuleFacts, n: Int): LocalDate? {
        val offset = versionFor(rule, n).billOffsetDays ?: return null
        return due(rule, n).minusDays(offset.toLong())
    }

    /** The bill date, else the due date: the day a cycle becomes Open (D3.2). */
    fun openDate(rule: RuleFacts, n: Int): LocalDate = billDate(rule, n) ?: due(rule, n)

    /** trackedFrom <= n and (endCycle == null or n < endCycle). */
    fun exists(rule: RuleFacts, n: Int): Boolean {
        val end = rule.endCycle
        return n >= rule.trackedFrom && (end == null || n < end)
    }

    /**
     * The smallest n >= trackedFrom with due(n) >= [date]. Ignores endCycle (the caller checks [exists]).
     * Estimated per version from whole units between startAt and [date], then stepped forward: never a loop
     * from cycle 0, so a daily rule from years ago stays cheap.
     */
    fun firstCycleOnOrAfter(rule: RuleFacts, date: LocalDate): Int {
        val versions = rule.versions
        for (i in versions.indices) {
            val v = versions[i]
            val lo = maxOf(v.effectiveFrom, rule.trackedFrom)
            val hi = if (i + 1 < versions.size) versions[i + 1].effectiveFrom - 1 else Int.MAX_VALUE
            if (lo > hi) continue
            val floorJ = lo - v.anchorCycle
            var j = maxOf(floorJ, estimateJ(v, date))
            // The estimate is a lower bound; this guard keeps the result right even if it were not.
            while (j > floorJ && !occurrenceDate(v, j - 1).isBefore(date)) j--
            while (true) {
                val n = j + v.anchorCycle
                if (n > hi) break
                if (!occurrenceDate(v, j).isBefore(date)) return n
                j++
            }
        }
        return maxOf(rule.trackedFrom, versions.last().effectiveFrom)
    }

    /** Existing cycles with due date in [from]..[to] (inclusive), ascending. Enumerates only that range (D3.12). */
    fun cyclesDueBetween(rule: RuleFacts, from: LocalDate, to: LocalDate): List<Int> {
        val result = ArrayList<Int>()
        var n = firstCycleOnOrAfter(rule, from)
        while (exists(rule, n) && !due(rule, n).isAfter(to)) {
            result += n
            n++
        }
        return result
    }

    /**
     * Largest bill offset in days allowed for a schedule (Q2, V2; at most 366): below one period, so a rule never
     * has two bills open at once: daily 0, weekly 7*interval - 1, monthly 28*interval - 1, yearly 365*interval - 1.
     */
    fun maxBillOffsetDays(frequency: Frequency, interval: Int): Int {
        val raw = when (frequency) {
            Frequency.DAILY -> 0L
            Frequency.WEEKLY -> 7L * interval - 1
            Frequency.MONTHLY -> 28L * interval - 1
            Frequency.YEARLY -> 365L * interval - 1
        }
        return raw.coerceIn(0L, 366L).toInt()
    }

    /** Existing cycles from trackedFrom whose due date is on or before [to], ascending (helper of the calendar, delete and auto-post). */
    internal fun cyclesUpTo(rule: RuleFacts, to: LocalDate): List<Int> {
        val result = ArrayList<Int>()
        var n = rule.trackedFrom
        while (exists(rule, n) && !due(rule, n).isAfter(to)) {
            result += n
            n++
        }
        return result
    }

    private fun occurrenceDate(v: VersionFacts, j: Int): LocalDate =
        Recurrence.occurrence(v.startAt, v.frequency, v.interval, j).toLocalDate()

    /** A lower bound of the version-relative index j whose date is on or after [date]. */
    private fun estimateJ(v: VersionFacts, date: LocalDate): Int {
        val start = v.startAt.toLocalDate()
        val units = when (v.frequency) {
            Frequency.DAILY -> ChronoUnit.DAYS.between(start, date)
            Frequency.WEEKLY -> ChronoUnit.WEEKS.between(start, date)
            Frequency.MONTHLY -> ChronoUnit.MONTHS.between(start, date)
            Frequency.YEARLY -> ChronoUnit.YEARS.between(start, date)
        }
        return (units / v.interval - 1).coerceIn(0L, Int.MAX_VALUE.toLong() / 2).toInt()
    }
}
