package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Where an edit of a rule takes effect (D3.4, Q9, V7; § 2.5). Pure. 0.5.0 Batch A: signatures by A0.3, bodies by A2.4.
 */
object EditBoundary {
    /**
     * The first cycle an edit made on [today] reaches: the smallest n > lastPaid (greatest cycle with a linked
     * transaction, else trackedFrom - 1), n >= trackedFrom, with no linked transaction, no SKIPPED or RECORDED record, no
     * pending raise, and openDate(n) after [today]. Also the endCycle of a delete (D3.8) and the base of a pause (D3.6).
     */
    fun editBoundary(rule: RuleFacts, today: LocalDate): Int {
        // A RECORDED cycle (its entry was deleted) still proves the cycle was added, so the boundary lies above it.
        val lastRecorded = rule.records.filterValues { it == CycleState.RECORDED }.keys.maxOrNull() ?: Int.MIN_VALUE
        var n = maxOf(lastPaid(rule) + 1, lastRecorded + 1, rule.trackedFrom)
        while (true) {
            val blocked = rule.linked.containsKey(n) ||
                rule.records[n] == CycleState.SKIPPED ||
                rule.records[n] == CycleState.RECORDED ||
                n in rule.pendingRaises
            if (!blocked && CycleSchedule.openDate(rule, n).isAfter(today)) return n
            n++
        }
    }

    /**
     * The first date of a new schedule offered by the editor (Q9; owner decision 2026-12-17): dueOld(boundary), the old
     * due date-time of the cycle the edit reaches, where boundary is the later of [editBoundary] and the latest
     * version's start (the same boundary [editPlan] uses). Earlier open or overdue cycles keep their old values; the new
     * [frequency] and [interval] apply from the agreed boundary, so no open cycle is skipped, none overlaps and every
     * cycle keeps exactly one version. The frequency and interval do not change the proposal; they stay in the
     * signature for the editor.
     */
    @Suppress("UNUSED_PARAMETER")
    fun proposedFirstDue(rule: RuleFacts, frequency: Frequency, interval: Int, today: LocalDate): LocalDateTime =
        CycleSchedule.dueAt(rule, maxOf(editBoundary(rule, today), rule.versions.last().effectiveFrom))

    /**
     * What saving [edit] on [today] does (§ 2.5): NoChange when no version field changes; same schedule → a version
     * from the boundary with startAt and anchorCycle copied; schedule change → startAt = the new first due,
     * anchorCycle = boundary, Refused when its open date is not after [today], its due is not after due(boundary - 1),
     * or (frequency change) it is before dueOld(lastPaid + 1); InPlace when the boundary equals the latest version's
     * effectiveFrom. Every cycle keeps exactly one version; no cycle is paid twice or lost.
     */
    fun editPlan(rule: RuleFacts, edit: RuleEdit, today: LocalDate): EditPlan {
        val latest = rule.versions.last()
        // A boundary below the latest version (only after a payment or skip was undone) is lifted to it, so versions never overlap.
        val boundary = maxOf(editBoundary(rule, today), latest.effectiveFrom)
        val fields = applyFields(latest, edit).copy(effectiveFrom = boundary)

        val s = edit.schedule
        val oldDue = CycleSchedule.dueAt(rule, boundary)
        val freqChanged = s != null && (s.frequency != latest.frequency || s.interval != latest.interval)
        val scheduleChanged = s != null && (freqChanged || s.firstDue != oldDue)

        val candidate = if (s != null && scheduleChanged) {
            fields.copy(startAt = s.firstDue, frequency = s.frequency, interval = s.interval, anchorCycle = boundary)
        } else {
            fields
        }
        if (!scheduleChanged && candidate == latest.copy(effectiveFrom = boundary)) return EditPlan.NoChange

        if (s != null && scheduleChanged) {
            var pickAfter = today.plusDays((candidate.billOffsetDays ?: 0).toLong())
            if (boundary >= 1) {
                pickAfter = later(pickAfter, CycleSchedule.due(rule, boundary - 1))
                if (freqChanged) {
                    val endOfLastPaid = CycleSchedule.due(rule, lastPaid(rule) + 1).minusDays(1)
                    pickAfter = later(pickAfter, endOfLastPaid)
                }
            }
            if (!s.firstDue.toLocalDate().isAfter(pickAfter)) return EditPlan.Refused(pickAfter)
        }

        if (boundary == latest.effectiveFrom) return EditPlan.InPlace(boundary, candidate)

        val boundaryDue = Recurrence.occurrence(
            candidate.startAt, candidate.frequency, candidate.interval, boundary - candidate.anchorCycle,
        ).toLocalDate()
        val openBefore = (rule.trackedFrom until boundary).filter {
            CycleSchedule.exists(rule, it) &&
                it !in rule.pendingRaises &&
                CycleStatusRules.cycleStatus(rule, it, today).isOutstanding
        }
        return EditPlan.NewVersion(boundary, candidate, boundaryDue, openBefore)
    }

    /** Greatest cycle with a linked transaction, else trackedFrom - 1 (pre-v7 cycles count as paid). */
    internal fun lastPaid(rule: RuleFacts): Int =
        maxOf(rule.linked.keys.maxOrNull() ?: Int.MIN_VALUE, rule.trackedFrom - 1)

    private fun later(a: LocalDate, b: LocalDate): LocalDate = if (b.isAfter(a)) b else a

    private fun applyFields(base: VersionFacts, edit: RuleEdit): VersionFacts {
        val amount = edit.amount
        val toAccount = edit.toAccountId
        val category = edit.categoryId
        val bill = edit.billOffsetDays
        val cardPayment = edit.cardPaymentType
        val reminder = edit.reminderDays
        return base.copy(
            type = edit.type ?: base.type,
            amountMode = edit.amountMode ?: base.amountMode,
            amount = if (amount != null) amount.value else base.amount,
            accountId = edit.accountId ?: base.accountId,
            toAccountId = if (toAccount != null) toAccount.value else base.toAccountId,
            categoryId = if (category != null) category.value else base.categoryId,
            isRefund = edit.isRefund ?: base.isRefund,
            payee = edit.payee ?: base.payee,
            note = edit.note ?: base.note,
            billOffsetDays = if (bill != null) bill.value else base.billOffsetDays,
            cardPaymentType = if (cardPayment != null) cardPayment.value else base.cardPaymentType,
            reminderDays = if (reminder != null) reminder.value else base.reminderDays,
        )
    }
}
