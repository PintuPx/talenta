package com.homebudget.app.domain.recurring

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

// 0.6.0 reminders before a repeating entry's bill and due dates. Pure Kotlin, no Android imports; nothing here writes,
// and a reminder never changes a cycle's status or adds a transaction.

/** What a reminder is about. Stored by name in `reminder_occurrences.kind`; never rename a value. */
enum class ReminderKind { BILL_DATE, DUE_DATE }

/** State of a stored reminder. Stored by name in `reminder_occurrences.state`; never rename a value. */
enum class ReminderState { DELIVERED, SNOOZED, CANCELLED, SKIPPED_ON_RESTORE }

/** How long a reminder can be put off: [days] after today. */
enum class SnoozeOption(val days: Long) { TOMORROW(1), IN_3_DAYS(3), NEXT_WEEK(7) }

/** One stored row; [deliveredOn] not null = it was shown at least once, which is what allows Snooze. */
data class ReminderRecord(
    val ruleId: Long,
    val cycle: Int,
    val kind: ReminderKind,
    val state: ReminderState,
    val fireOn: LocalDate,
    val deliveredOn: LocalDate?,
)

/** A reminder to show now. */
data class DueReminder(val ruleId: Long, val cycle: Int, val kind: ReminderKind, val fireOn: LocalDate)

/**
 * Which reminders are due, when to wake up next and what can be snoozed. One reminder per rule, cycle and kind:
 * without a record it is planned from the cycle's version; a SNOOZED record moves it to its own date; a record in any
 * other state means never again. Reminders fire at [REMINDER_TIME] local time and only on their own day; a missed one
 * is skipped. Nothing is sent because a cycle becomes overdue.
 */
object ReminderRules {
    /** Bill or due date of the cycle minus the version's days before; null when Off or the cycle has no such date. */
    fun plannedOn(rule: RuleFacts, cycle: Int, kind: ReminderKind): LocalDate? {
        val days = CycleSchedule.versionFor(rule, cycle).reminderDays ?: return null
        val date = when (kind) {
            ReminderKind.BILL_DATE -> CycleSchedule.billDate(rule, cycle) ?: return null
            ReminderKind.DUE_DATE -> CycleSchedule.due(rule, cycle)
        }
        return date.minusDays(days.toLong())
    }

    /**
     * Forecast, Open, Overdue and the income words; false for paid, skipped, paused, waiting for approval, or not
     * existing. Of a deleted rule only a kept cycle may remind (and only from a snooze, see [dueNow]).
     */
    fun mayRemind(rule: RuleFacts, cycle: Int, today: LocalDate): Boolean {
        if (!CycleSchedule.exists(rule, cycle) || cycle in rule.pendingRaises) return false
        if (rule.deleted && rule.records[cycle] != CycleState.KEPT) return false
        val status = CycleStatusRules.cycleStatus(rule, cycle, today)
        return status == CycleStatus.FORECAST || status.isOutstanding
    }

    /**
     * Reminders to show now: fire time after [checkedUpTo] and [notBefore] (the last restore), not after [now], and of
     * today. When the bill and due reminders of a cycle fall on the same day, only the due one is given.
     */
    fun dueNow(
        rules: List<RuleFacts>,
        records: List<ReminderRecord>,
        checkedUpTo: Instant,
        notBefore: Instant?,
        now: ZonedDateTime,
    ): List<DueReminder> {
        val today = now.toLocalDate()
        val fire = today.atTime(REMINDER_TIME).atZone(now.zone).toInstant()
        if (fire.isAfter(now.toInstant()) || !fire.isAfter(checkedUpTo)) return emptyList()
        if (notBefore != null && !fire.isAfter(notBefore)) return emptyList()

        val stored = records.associateBy { Key(it.ruleId, it.cycle, it.kind) }
        val found = LinkedHashSet<Key>()
        for (rule in rules) {
            if (rule.deleted) continue
            val ahead = daysAhead(rule.versions) ?: continue
            for (n in CycleSchedule.cyclesDueBetween(rule, today, today.plusDays(ahead))) {
                for (kind in ReminderKind.entries) {
                    val key = Key(rule.ruleId, n, kind)
                    if (key !in stored && planned(rule, n, kind) == today && mayRemind(rule, n, today)) found += key
                }
            }
        }
        val byId = rules.associateBy { it.ruleId }
        for (record in records) {
            if (record.state != ReminderState.SNOOZED || record.fireOn != today) continue
            val rule = byId[record.ruleId] ?: continue
            if (mayRemind(rule, record.cycle, today)) found += Key(record.ruleId, record.cycle, record.kind)
        }
        return found
            .filterNot { it.kind == ReminderKind.BILL_DATE && it.copy(kind = ReminderKind.DUE_DATE) in found }
            .sortedWith(compareBy<Key> { it.ruleId }.thenBy { it.cycle }.thenBy { it.kind })
            .map { DueReminder(it.ruleId, it.cycle, it.kind, today) }
    }

    /** The next moment to wake up, strictly after [now], or null when nothing is waiting. */
    fun nextFire(rules: List<RuleFacts>, records: List<ReminderRecord>, now: ZonedDateTime): ZonedDateTime? {
        val today = now.toLocalDate()
        fun at(date: LocalDate): ZonedDateTime = date.atTime(REMINDER_TIME).atZone(now.zone)
        // The first day whose reminder time is still to come.
        val first = if (at(today).isAfter(now)) today else today.plusDays(1)

        val stored = records.associateBy { Key(it.ruleId, it.cycle, it.kind) }
        val byId = rules.associateBy { it.ruleId }
        var best: LocalDate? = records
            .filter { record ->
                val rule = byId[record.ruleId]
                record.state == ReminderState.SNOOZED && !record.fireOn.isBefore(first) &&
                    rule != null && mayRemind(rule, record.cycle, today)
            }
            .minOfOrNull { it.fireOn }

        for (rule in rules) {
            if (rule.deleted) continue
            val ahead = daysAhead(rule.versions) ?: continue
            // A reminder is never after its cycle's due date, so cycles due before [first] have none left.
            var n = CycleSchedule.firstCycleOnOrAfter(rule, first)
            // The search ends: past cycle n no cycle reminds (deleted end, open pause, no version with a reminder), or
            // none can beat the best date found. Otherwise only the finitely many stored cycles are passed over.
            while (CycleSchedule.exists(rule, n)) {
                val open = PauseRules.openPause(rule)
                if (open != null && n >= open.fromCycle) break
                if (!remindsFrom(rule, n)) break
                val found = best
                if (found != null && !CycleSchedule.due(rule, n).minusDays(ahead).isBefore(found)) break
                for (kind in ReminderKind.entries) {
                    val date = planned(rule, n, kind) ?: continue
                    if (date.isBefore(first) || Key(rule.ruleId, n, kind) in stored || !mayRemind(rule, n, today)) continue
                    val current = best
                    if (current == null || date.isBefore(current)) best = date
                }
                n++
            }
        }
        return best?.let(::at)
    }

    /**
     * The snooze choices on [today] for a cycle with [status] due on [due]: those up to the due date; none on the due
     * date; once Overdue (income: Late) only Tomorrow, again each time; none for paid, skipped or paused.
     */
    fun snoozeOptions(status: CycleStatus, due: LocalDate, today: LocalDate): List<SnoozeOption> = when (status) {
        CycleStatus.OVERDUE, CycleStatus.LATE -> listOf(SnoozeOption.TOMORROW)
        CycleStatus.FORECAST, CycleStatus.OPEN, CycleStatus.NOT_RECEIVED ->
            SnoozeOption.entries.filter { today.isBefore(due) && !today.plusDays(it.days).isAfter(due) }
        CycleStatus.PAID, CycleStatus.RECEIVED, CycleStatus.SKIPPED, CycleStatus.PAUSED -> emptyList()
    }

    private data class Key(val ruleId: Long, val cycle: Int, val kind: ReminderKind)

    /** [plannedOn], but without a bill-date reminder that falls on the day of the due-date one. */
    private fun planned(rule: RuleFacts, cycle: Int, kind: ReminderKind): LocalDate? {
        val date = plannedOn(rule, cycle, kind)
        val doubled = kind == ReminderKind.BILL_DATE && date == plannedOn(rule, cycle, ReminderKind.DUE_DATE)
        return if (doubled) null else date
    }

    /** The most days a reminder of these versions can be ahead of its cycle's due date; null when all are Off. */
    private fun daysAhead(versions: List<VersionFacts>): Long? =
        versions.mapNotNull { v -> v.reminderDays?.let { it.toLong() + (v.billOffsetDays ?: 0) } }.maxOrNull()

    /** Whether cycle [n] or any later one has a version with a reminder. */
    private fun remindsFrom(rule: RuleFacts, n: Int): Boolean =
        CycleSchedule.versionFor(rule, n).reminderDays != null ||
            rule.versions.any { it.effectiveFrom > n && it.reminderDays != null }
}
