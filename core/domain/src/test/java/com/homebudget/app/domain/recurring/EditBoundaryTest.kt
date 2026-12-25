package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import com.homebudget.app.domain.recurring.Fx.rule
import com.homebudget.app.domain.recurring.Fx.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditBoundaryTest {

    /** Every cycle 0..[upTo] has exactly one version, and due dates strictly increase (none paid twice, none lost). */
    private fun assertEveryCycleOneVersion(r: RuleFacts, upTo: Int = 60) {
        val effs = r.versions.map { it.effectiveFrom }
        assertEquals(effs.sorted(), effs)
        assertEquals(effs.distinct(), effs)
        assertEquals(0, effs.first())
        for (n in 0..upTo) {
            val covering = r.versions.indices.count { i ->
                val v = r.versions[i]
                val next = r.versions.getOrNull(i + 1)?.effectiveFrom ?: Int.MAX_VALUE
                n >= v.effectiveFrom && n < next
            }
            assertEquals("cycle $n", 1, covering)
        }
        for (n in 1..upTo) {
            assertTrue("cycle $n after ${n - 1}", CycleSchedule.dueAt(r, n).isAfter(CycleSchedule.dueAt(r, n - 1)))
        }
    }

    private fun applied(r: RuleFacts, plan: EditPlan): RuleFacts = when (plan) {
        is EditPlan.NewVersion -> r.copy(versions = r.versions + plan.version)
        is EditPlan.InPlace -> r.copy(versions = r.versions.dropLast(1) + plan.version)
        else -> r
    }

    @Test
    fun `E1 amount change after payment through 5 Dec`() {
        val r = Fx.monthly5th(paidThrough = 11)
        val plan = EditBoundary.editPlan(r, RuleEdit(amount = Change(16_000L)), day(2026, 12, 6))
        plan as EditPlan.NewVersion
        assertEquals(12, plan.boundary)
        assertEquals(day(2027, 1, 5), plan.boundaryDue)
        assertEquals(12, plan.version.effectiveFrom)
        assertEquals(16_000L, plan.version.amount)
        assertEquals(emptyList<Int>(), plan.openBefore)
        val after = applied(r, plan)
        assertEquals(15_000L, CycleSchedule.versionFor(after, 11).amount)
        assertEquals(16_000L, CycleSchedule.versionFor(after, 12).amount)
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `E2 open cycle keeps old values and is listed`() {
        val r = Fx.withPaid(rule(version(at(2026, 1, 10), billOffsetDays = 5)), 0..10)
        assertEquals(12, EditBoundary.editBoundary(r, day(2026, 12, 7)))
        val plan = EditBoundary.editPlan(r, RuleEdit(amount = Change(16_000L)), day(2026, 12, 7)) as EditPlan.NewVersion
        assertEquals(12, plan.boundary)
        assertEquals(listOf(11), plan.openBefore)
        assertEquals(day(2027, 1, 10), plan.boundaryDue)
        assertEquals(day(2027, 1, 5), CycleSchedule.billDate(applied(r, plan), 12))
        assertEveryCycleOneVersion(applied(r, plan))
    }

    @Test
    fun `E3 on and before the bill date`() {
        val r = Fx.withPaid(rule(version(at(2026, 1, 10), billOffsetDays = 5)), 0..10)
        assertEquals(12, EditBoundary.editBoundary(r, day(2026, 12, 5)))
        assertEquals(11, EditBoundary.editBoundary(r, day(2026, 12, 4)))
    }

    @Test
    fun `E4 frequency change starts at the old next date`() {
        val r = Fx.monthly5th(paidThrough = 11)
        val today = day(2026, 12, 6)
        assertEquals(at(2027, 1, 5), EditBoundary.proposedFirstDue(r, Frequency.WEEKLY, 2, today))
        val edit = RuleEdit(schedule = ScheduleChange(at(2027, 1, 5), Frequency.WEEKLY, 2))
        val plan = EditBoundary.editPlan(r, edit, today) as EditPlan.NewVersion
        assertEquals(12, plan.boundary)
        assertEquals(12, plan.version.anchorCycle)
        assertEquals(at(2027, 1, 5), plan.version.startAt)
        val after = applied(r, plan)
        assertEquals(day(2027, 1, 5), CycleSchedule.due(after, 12))
        assertEquals(day(2027, 1, 19), CycleSchedule.due(after, 13))
        assertEquals(day(2026, 12, 5), CycleSchedule.due(after, 11))
        assertEveryCycleOneVersion(after)
        // Too early for a frequency change: before the end of the last paid period.
        val early = RuleEdit(schedule = ScheduleChange(at(2026, 12, 20), Frequency.WEEKLY, 2))
        assertEquals(EditPlan.Refused(day(2027, 1, 4)), EditBoundary.editPlan(r, early, today))
    }

    // Owner decision 2026-12-17: the proposal after a frequency change is always dueOld(boundary), never a later
    // grid date. E4 is unchanged (boundary 12 = the next cycle, 5 Jan). The cases below are new; before the change the
    // proposal was counted from the first unpaid cycle and landed after the boundary (a gap) in each of them.

    @Test
    fun `proposal for an open cycle is the old due date of the boundary`() {
        // E2 rule: monthly 10th, bill offset 5, paid through 10; Mon 7 Dec: cycle 11 is Open, boundary 12 (10 Jan 2027).
        val r = Fx.withPaid(rule(version(at(2026, 1, 10), billOffsetDays = 5)), 0..10)
        val today = day(2026, 12, 7)
        assertEquals(at(2027, 1, 10), EditBoundary.proposedFirstDue(r, Frequency.WEEKLY, 2, today))
        val edit = RuleEdit(schedule = ScheduleChange(at(2027, 1, 10), Frequency.WEEKLY, 2))
        val plan = EditBoundary.editPlan(r, edit, today) as EditPlan.NewVersion
        assertEquals(12, plan.boundary)
        assertEquals(listOf(11), plan.openBefore)
        val after = applied(r, plan)
        assertEquals(day(2026, 12, 10), CycleSchedule.due(after, 11)) // the open cycle keeps its old date
        assertEquals(day(2027, 1, 10), CycleSchedule.due(after, 12))
        assertEquals(day(2027, 1, 24), CycleSchedule.due(after, 13))
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `proposal with overdue cycles is the old due date of the boundary`() {
        // Monthly 5th, paid through 8; Sun 13 Dec: cycles 9, 10 and 11 are Overdue, boundary 12 (5 Jan 2027).
        val r = Fx.monthly5th(paidThrough = 8)
        val today = day(2026, 12, 13)
        assertEquals(12, EditBoundary.editBoundary(r, today))
        assertEquals(at(2027, 1, 5), EditBoundary.proposedFirstDue(r, Frequency.WEEKLY, 2, today))
        val edit = RuleEdit(schedule = ScheduleChange(at(2027, 1, 5), Frequency.WEEKLY, 2))
        val plan = EditBoundary.editPlan(r, edit, today) as EditPlan.NewVersion
        assertEquals(listOf(9, 10, 11), plan.openBefore)
        val after = applied(r, plan)
        assertEquals(day(2026, 10, 5), CycleSchedule.due(after, 9))
        assertEquals(day(2026, 12, 5), CycleSchedule.due(after, 11))
        assertEquals(day(2027, 1, 5), CycleSchedule.due(after, 12))
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `proposal after an undone payment is lifted to the latest version start`() {
        // Cycle 12 onwards is a later version (16,000 from 5 Jan 2027). Payment of cycle 10 was undone, so on Fri 20 Nov
        // the plain boundary is 11, below the latest version: it is lifted to 12 and the proposal is dueOld(12).
        val r = Fx.withPaid(
            rule(version(at(2026, 1, 5)), version(at(2027, 1, 5), effectiveFrom = 12, anchorCycle = 12, amount = 16_000L)),
            0..9,
        )
        val today = day(2026, 11, 20)
        assertEquals(11, EditBoundary.editBoundary(r, today))
        assertEquals(at(2027, 1, 5), EditBoundary.proposedFirstDue(r, Frequency.WEEKLY, 2, today))
        val edit = RuleEdit(schedule = ScheduleChange(at(2027, 1, 5), Frequency.WEEKLY, 2))
        val plan = EditBoundary.editPlan(r, edit, today) as EditPlan.InPlace
        assertEquals(12, plan.boundary)
        val after = applied(r, plan)
        assertEquals(day(2026, 12, 5), CycleSchedule.due(after, 11))
        assertEquals(day(2027, 1, 5), CycleSchedule.due(after, 12))
        assertEquals(day(2027, 1, 19), CycleSchedule.due(after, 13))
        assertEquals(16_000L, CycleSchedule.versionFor(after, 12).amount)
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `proposal with a skipped cycle is the old due date of the boundary`() {
        // Monthly 5th, paid through 10, cycle 11 skipped; Sun 6 Dec: boundary 12 (the skipped cycle is passed over).
        val r = Fx.monthly5th(paidThrough = 10).copy(records = mapOf(11 to CycleState.SKIPPED))
        val today = day(2026, 12, 6)
        assertEquals(12, EditBoundary.editBoundary(r, today))
        assertEquals(at(2027, 1, 5), EditBoundary.proposedFirstDue(r, Frequency.WEEKLY, 2, today))
        val edit = RuleEdit(schedule = ScheduleChange(at(2027, 1, 5), Frequency.WEEKLY, 2))
        val plan = EditBoundary.editPlan(r, edit, today) as EditPlan.NewVersion
        assertEquals(emptyList<Int>(), plan.openBefore)
        val after = applied(r, plan)
        assertEquals(day(2026, 12, 5), CycleSchedule.due(after, 11))
        assertEquals(day(2027, 1, 5), CycleSchedule.due(after, 12))
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `E5 earlier next date is refused and the 1st of the month is allowed`() {
        val r = Fx.monthly5th(paidThrough = 10)
        val today = day(2026, 11, 10)
        val refused = EditBoundary.editPlan(r, RuleEdit(schedule = ScheduleChange(at(2026, 11, 1), Frequency.MONTHLY, 1)), today)
        assertEquals(EditPlan.Refused(day(2026, 11, 10)), refused)
        val ok = EditBoundary.editPlan(r, RuleEdit(schedule = ScheduleChange(at(2026, 12, 1), Frequency.MONTHLY, 1)), today) as EditPlan.NewVersion
        assertEquals(11, ok.boundary)
        assertEquals(day(2026, 12, 1), ok.boundaryDue)
        val after = applied(r, ok)
        assertEquals(day(2026, 11, 5), CycleSchedule.due(after, 10)) // November has one rent
        assertEquals(day(2026, 12, 1), CycleSchedule.due(after, 11))
        assertEquals(day(2027, 1, 1), CycleSchedule.due(after, 12))
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `E5b date not after the previous cycle and bill offset limits are refused`() {
        val r = Fx.monthly5th(paidThrough = 10)
        val today = day(2026, 11, 6)
        // Nov 6 is today (not after it), so it is refused; Nov 8 is allowed.
        assertEquals(
            EditPlan.Refused(day(2026, 11, 6)),
            EditBoundary.editPlan(r, RuleEdit(schedule = ScheduleChange(at(2026, 11, 6), Frequency.MONTHLY, 1)), today),
        )
        assertTrue(EditBoundary.editPlan(r, RuleEdit(schedule = ScheduleChange(at(2026, 11, 8), Frequency.MONTHLY, 1)), today) is EditPlan.NewVersion)
        // With a bill 5 days before, the open date must be after today: due must be after today + 5.
        val withBill = EditBoundary.editPlan(
            r,
            RuleEdit(billOffsetDays = Change(5), schedule = ScheduleChange(at(2026, 11, 10), Frequency.MONTHLY, 1)),
            today,
        )
        assertEquals(EditPlan.Refused(day(2026, 11, 11)), withBill)
    }

    @Test
    fun `E6 day 31 is kept when only the amount changes`() {
        val r = Fx.withPaid(rule(version(at(2027, 1, 31))), 0..0)
        val plan = EditBoundary.editPlan(r, RuleEdit(amount = Change(16_000L)), day(2027, 2, 1)) as EditPlan.NewVersion
        assertEquals(1, plan.boundary)
        assertEquals(0, plan.version.anchorCycle)
        assertEquals(at(2027, 1, 31), plan.version.startAt)
        val after = applied(r, plan)
        assertEquals(day(2027, 2, 28), CycleSchedule.due(after, 1))
        assertEquals(day(2027, 3, 31), CycleSchedule.due(after, 2))
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `E7 paused rule edit leaves the pause alone`() {
        val base = Fx.monthly5th(paidThrough = 10)
        val pause = PauseFacts(fromCycle = 11, toCycle = null, pausedAt = 5L)
        val r = base.copy(pauses = listOf(pause))
        val today = day(2026, 11, 10)
        val plan = EditBoundary.editPlan(r, RuleEdit(amount = Change(16_000L)), today) as EditPlan.NewVersion
        val after = applied(r, plan)
        assertEquals(listOf(pause), after.pauses)
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(after, 12, today))
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(after, 11, today))
        assertEveryCycleOneVersion(after)
    }

    @Test
    fun `boundary equal to the latest version is updated in place`() {
        val r = Fx.withPaid(
            rule(version(at(2026, 1, 5)), version(at(2026, 1, 5), effectiveFrom = 12, amount = 16_000L)),
            0..11,
        )
        val plan = EditBoundary.editPlan(r, RuleEdit(amount = Change(17_000L)), day(2026, 12, 6))
        plan as EditPlan.InPlace
        assertEquals(12, plan.boundary)
        assertEquals(17_000L, plan.version.amount)
        assertEquals(12, plan.version.effectiveFrom)
        assertEveryCycleOneVersion(applied(r, plan))
    }

    @Test
    fun `no change writes nothing`() {
        val r = Fx.monthly5th(paidThrough = 11)
        val today = day(2026, 12, 6)
        assertEquals(EditPlan.NoChange, EditBoundary.editPlan(r, RuleEdit(), today))
        assertEquals(EditPlan.NoChange, EditBoundary.editPlan(r, RuleEdit(amount = Change(15_000L)), today))
        assertEquals(EditPlan.NoChange, EditBoundary.editPlan(r, RuleEdit(memberUids = setOf("a")), today))
        val same = RuleEdit(schedule = ScheduleChange(at(2027, 1, 5), Frequency.MONTHLY, 1))
        assertEquals(EditPlan.NoChange, EditBoundary.editPlan(r, same, today))
    }

    /** The monthly 5th rule, paid through 11, whose version already has both settings. */
    private fun withSettings() = Fx.withPaid(
        rule(
            version(at(2026, 1, 5)).copy(cardPaymentType = CardPaymentType.STATEMENT_DUE, reminderDays = 3),
        ),
        0..11,
    )

    @Test
    fun `changing only the payment type or the reminder days starts a new version`() {
        val r = withSettings()
        val today = day(2026, 12, 6)

        val type = EditBoundary.editPlan(r, RuleEdit(cardPaymentType = Change(CardPaymentType.FULL_OUTSTANDING)), today) as EditPlan.NewVersion
        assertEquals(CardPaymentType.FULL_OUTSTANDING, type.version.cardPaymentType)
        assertEquals(3, type.version.reminderDays)
        assertEquals(CardPaymentType.STATEMENT_DUE, CycleSchedule.versionFor(applied(r, type), 11).cardPaymentType)

        val reminder = EditBoundary.editPlan(r, RuleEdit(reminderDays = Change(7)), today) as EditPlan.NewVersion
        assertEquals(7, reminder.version.reminderDays)
        assertEquals(CardPaymentType.STATEMENT_DUE, reminder.version.cardPaymentType)
        assertEquals(3, CycleSchedule.versionFor(applied(r, reminder), 11).reminderDays)
    }

    @Test
    fun `a change to no value clears the payment type and the reminder`() {
        val plan = EditBoundary.editPlan(
            withSettings(),
            RuleEdit(cardPaymentType = Change(null), reminderDays = Change(null)),
            day(2026, 12, 6),
        ) as EditPlan.NewVersion

        assertNull(plan.version.cardPaymentType)
        assertNull(plan.version.reminderDays)
    }

    @Test
    fun `another edit keeps the payment type and reminder days`() {
        val plan = EditBoundary.editPlan(withSettings(), RuleEdit(amount = Change(16_000L)), day(2026, 12, 6)) as EditPlan.NewVersion

        assertEquals(CardPaymentType.STATEMENT_DUE, plan.version.cardPaymentType)
        assertEquals(3, plan.version.reminderDays)
    }

    @Test
    fun `the same payment type and reminder days change nothing`() {
        val edit = RuleEdit(cardPaymentType = Change(CardPaymentType.STATEMENT_DUE), reminderDays = Change(3))

        assertEquals(EditPlan.NoChange, EditBoundary.editPlan(withSettings(), edit, day(2026, 12, 6)))
    }

    @Test
    fun `an edit of only the payment type or reminder days is not empty`() {
        assertTrue(RuleEdit().isEmpty)
        assertFalse(RuleEdit(cardPaymentType = Change(null)).isEmpty)
        assertFalse(RuleEdit(reminderDays = Change(null)).isEmpty)
        assertFalse(RuleEdit(cardPaymentType = Change(CardPaymentType.FULL_OUTSTANDING)).isEmpty)
        assertFalse(RuleEdit(reminderDays = Change(0)).isEmpty)
    }

    @Test
    fun `boundary skips skipped and pending cycles`() {
        val base = Fx.monthly5th(paidThrough = 10)
        val today = day(2026, 11, 10)
        assertEquals(11, EditBoundary.editBoundary(base, today))
        assertEquals(12, EditBoundary.editBoundary(base.copy(records = mapOf(11 to CycleState.SKIPPED)), today))
        assertEquals(12, EditBoundary.editBoundary(base.copy(pendingRaises = setOf(11)), today))
        // RECORDED without a transaction (its entry was deleted) blocks the cycle: the boundary lies above it (review F4).
        assertEquals(12, EditBoundary.editBoundary(base.copy(records = mapOf(11 to CycleState.RECORDED)), today))
        // ... and above a RECORDED cycle that lies further on.
        assertEquals(14, EditBoundary.editBoundary(base.copy(records = mapOf(13 to CycleState.RECORDED)), today))
    }

    @Test
    fun `pre-v7 cycles count as paid`() {
        val r = rule(version(at(2026, 1, 5)), trackedFrom = 10)
        assertEquals(10, EditBoundary.editBoundary(r, day(2026, 11, 1)))
        assertEquals(11, EditBoundary.editBoundary(r, day(2026, 11, 10)))
    }

    @Test
    fun `open cycles below the boundary are listed only when outstanding`() {
        val r = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..8)
        val plan = EditBoundary.editPlan(r, RuleEdit(note = "x"), day(2026, 12, 13)) as EditPlan.NewVersion
        assertEquals(12, plan.boundary)
        assertEquals(listOf(9, 10, 11), plan.openBefore)
    }
}
