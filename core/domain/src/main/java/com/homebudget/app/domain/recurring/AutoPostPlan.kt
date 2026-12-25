package com.homebudget.app.domain.recurring

import java.time.LocalDate
import java.time.YearMonth

/**
 * Automatically add at start-up (D3.7, row 236, Q16; § 2.6). Pure. 0.5.0 Batch A: signature by A0.3, body by A2.5.
 */
object AutoPostPlan {
    /**
     * One decision per live AUTO rule of [rules] that has due cycles: existing cycles with due date <= [today]
     * (day granularity, Q16), no linked transaction, no record of any state, not paused, no pending raise.
     * Exactly one, its month not in [closedMonths] → Post; two or more → Hold(SEVERAL_DUE); closed month →
     * Hold(MONTH_CLOSED). ASK rules, deleted rules and rules with nothing due get no decision. Account and
     * category validity is checked by the repository, not here.
     */
    fun autoPostPlan(rules: List<RuleFacts>, today: LocalDate, closedMonths: Set<YearMonth>): List<AutoPostDecision> {
        val decisions = ArrayList<AutoPostDecision>()
        for (rule in rules) {
            if (rule.mode != ExecutionMode.AUTO || rule.deleted) continue
            val due = CycleSchedule.cyclesUpTo(rule, today).filter { n ->
                !rule.linked.containsKey(n) &&
                    !rule.records.containsKey(n) &&
                    n !in rule.pendingRaises &&
                    !CycleStatusRules.isPaused(rule, n)
            }
            when {
                due.isEmpty() -> Unit
                due.size >= 2 -> decisions += AutoPostDecision.Hold(rule.ruleId, due, HoldReason.SEVERAL_DUE)
                else -> {
                    val n = due.single()
                    if (YearMonth.from(CycleSchedule.due(rule, n)) in closedMonths) {
                        decisions += AutoPostDecision.Hold(rule.ruleId, due, HoldReason.MONTH_CLOSED)
                    } else {
                        decisions += AutoPostDecision.Post(rule.ruleId, n, CycleSchedule.dueAt(rule, n))
                    }
                }
            }
        }
        return decisions
    }
}
