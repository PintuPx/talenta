package com.homebudget.app.domain.recurring

import java.time.LocalDate

/**
 * Pause, resume (D3.6, Q8; § 2.7) and the outstanding list of a delete (D3.8; § 2.8). Pure.
 * 0.5.0 Batch A: signatures by A0.3, bodies by A2.6.
 */
object PauseRules {
    /** The open pause (toCycle null) of [rule], or null when it is not paused now. */
    fun openPause(rule: RuleFacts): PauseFacts? = rule.pauses.firstOrNull { it.toCycle == null }

    /**
     * fromCycle of a pause made on [today]: the first cycle with no transaction, after the last paid one, whose
     * openDate is after [today] (as [EditBoundary.editBoundary]). Outstanding cycles before it stay owed.
     */
    fun pauseFrom(rule: RuleFacts, today: LocalDate): Int = EditBoundary.editBoundary(rule, today)

    /**
     * toCycle of the open pause when resumed on [today]: the first cycle with openDate >= [today] (Q8: a cycle
     * that opens on the resume day is owed). When the result is <= the pause's fromCycle nothing was paused and
     * the caller deletes the pause row (V5). Missed dates are never added (D3.6).
     */
    fun resumeTo(rule: RuleFacts, today: LocalDate): Int {
        var n = openPause(rule)?.fromCycle ?: rule.trackedFrom
        while (CycleSchedule.openDate(rule, n).isBefore(today)) n++
        return n
    }

    /**
     * Outstanding cycles a delete on [today] leaves behind (D3.8): existing cycles below
     * `EditBoundary.editBoundary(rule, today)` that are not paid, skipped or paused, oldest first. Empty → the
     * simple delete confirmation; else Keep them (KEPT) / Skip them (SKIPPED).
     */
    fun outstandingForDelete(rule: RuleFacts, today: LocalDate): List<Int> {
        val boundary = EditBoundary.editBoundary(rule, today)
        return (rule.trackedFrom until boundary).filter {
            CycleSchedule.exists(rule, it) &&
                rule.records[it] != CycleState.RECORDED &&
                it !in rule.pendingRaises &&
                CycleStatusRules.cycleStatus(rule, it, today).isOutstanding
        }
    }
}
