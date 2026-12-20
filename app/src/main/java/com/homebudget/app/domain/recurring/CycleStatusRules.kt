package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.TransactionType
import java.time.LocalDate

/**
 * Status of a cycle (D3.2, § 2.3). Pure. 0.5.0 Batch A: signatures by A0.3, bodies by A2.2.
 */
object CycleStatusRules {
    /**
     * Status of cycle [n] of [rule] on [today]; first match wins: linked transaction → PAID (income RECEIVED);
     * record SKIPPED → SKIPPED; inside a pause → PAUSED; income: today < due FORECAST, == due NOT_RECEIVED, else LATE;
     * expense and transfer (Q3): today < openDate FORECAST, <= due OPEN, else OVERDUE. The type is `versionFor(n).type`.
     * A RECORDED record whose transaction was deleted gives the date-based status again; KEPT changes nothing.
     */
    fun cycleStatus(rule: RuleFacts, n: Int, today: LocalDate): CycleStatus {
        val income = CycleSchedule.versionFor(rule, n).type == TransactionType.INCOME
        if (rule.linked.containsKey(n)) return if (income) CycleStatus.RECEIVED else CycleStatus.PAID
        if (rule.records[n] == CycleState.SKIPPED) return CycleStatus.SKIPPED
        if (isPaused(rule, n)) return CycleStatus.PAUSED
        val due = CycleSchedule.due(rule, n)
        return if (income) {
            when {
                today.isBefore(due) -> CycleStatus.FORECAST
                today == due -> CycleStatus.NOT_RECEIVED
                else -> CycleStatus.LATE
            }
        } else {
            when {
                today.isBefore(CycleSchedule.openDate(rule, n)) -> CycleStatus.FORECAST
                !today.isAfter(due) -> CycleStatus.OPEN
                else -> CycleStatus.OVERDUE
            }
        }
    }

    /** Cycle [n] exists, is outstanding and its due date is on or before [today] ("Due", § 2.3). */
    fun isDue(rule: RuleFacts, n: Int, today: LocalDate): Boolean =
        CycleSchedule.exists(rule, n) &&
            !CycleSchedule.due(rule, n).isAfter(today) &&
            cycleStatus(rule, n, today).isOutstanding

    /** Every due cycle of [rule] on [today], oldest first (both modes; the start-up count and the Overdue group use it). */
    fun dueCycles(rule: RuleFacts, today: LocalDate): List<Int> =
        CycleSchedule.cyclesUpTo(rule, today).filter { isDue(rule, it, today) }

    /** Cycle [n] is inside a pause [from, to) (to null = open). */
    internal fun isPaused(rule: RuleFacts, n: Int): Boolean =
        rule.pauses.any { n >= it.fromCycle && (it.toCycle == null || n < it.toCycle) }
}
