package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import com.homebudget.app.domain.recurring.Fx.rule
import com.homebudget.app.domain.recurring.Fx.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseRulesTest {
    // Monthly on the 5th from 5 Jan 2026, paid through 10 (Thu 5 Nov 2026).
    private val base = Fx.monthly5th(paidThrough = 10)

    @Test
    fun `pause from the first untouched cycle after the last paid one`() {
        assertEquals(11, PauseRules.pauseFrom(base, day(2026, 11, 10)))
    }

    @Test
    fun `unpaid earlier cycle stays owed when pausing`() {
        val unpaid = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..10)
        // 5 Dec unpaid, paused Thu 10 Dec: from 12 (5 Jan); cycle 11 stays Overdue.
        val from = PauseRules.pauseFrom(unpaid, day(2026, 12, 10))
        assertEquals(12, from)
        val paused = unpaid.copy(pauses = listOf(PauseFacts(from, null, 0L)))
        assertEquals(CycleStatus.OVERDUE, CycleStatusRules.cycleStatus(paused, 11, day(2026, 12, 10)))
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(paused, 12, day(2026, 12, 10)))
    }

    @Test
    fun `resume after a long pause`() {
        val paused = base.copy(pauses = listOf(PauseFacts(11, null, 0L)))
        val to = PauseRules.resumeTo(paused, day(2027, 1, 20))
        assertEquals(13, to)
        val resumed = base.copy(pauses = listOf(PauseFacts(11, to, 0L, 1L)))
        val today = day(2027, 1, 20)
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(resumed, 11, today))
        assertEquals(CycleStatus.PAUSED, CycleStatusRules.cycleStatus(resumed, 12, today))
        assertEquals(CycleStatus.FORECAST, CycleStatusRules.cycleStatus(resumed, 13, today))
        assertEquals(emptyList<Int>(), CycleStatusRules.dueCycles(resumed, today)) // nothing owed
    }

    @Test
    fun `a cycle that opens on the resume day is owed`() {
        val paused = base.copy(pauses = listOf(PauseFacts(11, null, 0L)))
        val today = day(2027, 1, 5)
        val to = PauseRules.resumeTo(paused, today)
        assertEquals(12, to)
        val resumed = base.copy(pauses = listOf(PauseFacts(11, to, 0L, 1L)))
        assertEquals(CycleStatus.OPEN, CycleStatusRules.cycleStatus(resumed, 12, today))
    }

    @Test
    fun `empty pause is detected so the row can be deleted`() {
        val unpaid = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..10)
        val from = PauseRules.pauseFrom(unpaid, day(2026, 12, 10)) // 12
        val paused = unpaid.copy(pauses = listOf(PauseFacts(from, null, 0L)))
        val to = PauseRules.resumeTo(paused, day(2026, 12, 12))
        assertEquals(12, to)
        assertTrue(to <= from)
    }

    @Test
    fun `open pause lookup`() {
        assertNull(PauseRules.openPause(base))
        val closedOnly = base.copy(pauses = listOf(PauseFacts(3, 5, 0L, 1L)))
        assertNull(PauseRules.openPause(closedOnly))
        val open = PauseFacts(11, null, 0L)
        assertEquals(open, PauseRules.openPause(closedOnly.copy(pauses = closedOnly.pauses + open)))
    }

    @Test
    fun `delete lists outstanding cycles below the boundary`() {
        val unpaid = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..9) // 5 Nov and 5 Dec unpaid
        val today = day(2026, 12, 13)
        assertEquals(12, EditBoundary.editBoundary(unpaid, today))
        assertEquals(listOf(10, 11), PauseRules.outstandingForDelete(unpaid, today))
    }

    @Test
    fun `delete leaves out skipped, paused and paid cycles`() {
        val unpaid = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..9)
        val today = day(2026, 12, 13)
        assertEquals(listOf(11), PauseRules.outstandingForDelete(unpaid.copy(records = mapOf(10 to CycleState.SKIPPED)), today))
        assertEquals(listOf(10), PauseRules.outstandingForDelete(unpaid.copy(pauses = listOf(PauseFacts(11, null, 0L))), today))
        assertEquals(emptyList<Int>(), PauseRules.outstandingForDelete(Fx.monthly5th(paidThrough = 11), today))
        // A RECORDED cycle whose entry was deleted is not outstanding for a delete: it is never turned into KEPT or SKIPPED (review F7).
        assertEquals(listOf(10), PauseRules.outstandingForDelete(unpaid.copy(records = mapOf(11 to CycleState.RECORDED)), today))
    }

    @Test
    fun `Keep them keeps cycles overdue after the delete`() {
        val unpaid = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..9)
        val today = day(2026, 12, 13)
        val kept = unpaid.copy(endCycle = 12, records = mapOf(10 to CycleState.KEPT, 11 to CycleState.KEPT))
        assertEquals(CycleStatus.OVERDUE, CycleStatusRules.cycleStatus(kept, 10, today))
        assertEquals(CycleStatus.OVERDUE, CycleStatusRules.cycleStatus(kept, 11, today))
        assertTrue(kept.deleted)
        val skipped = unpaid.copy(endCycle = 12, records = mapOf(10 to CycleState.SKIPPED, 11 to CycleState.SKIPPED))
        assertEquals(emptyList<Int>(), CycleStatusRules.dueCycles(skipped, today))
    }
}
