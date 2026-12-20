package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import com.homebudget.app.domain.recurring.Fx.rule
import com.homebudget.app.domain.recurring.Fx.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class AutoPostPlanTest {
    // AUTO, monthly on the 5th from 5 Jan 2026, last posted cycle 10 = Thu 5 Nov 2026.
    private val auto = Fx.monthly5th(paidThrough = 10, mode = ExecutionMode.AUTO)
    private val open = emptySet<YearMonth>()

    private fun plan(rules: List<RuleFacts>, y: Int, m: Int, d: Int, closed: Set<YearMonth> = open) =
        AutoPostPlan.autoPostPlan(rules, day(y, m, d), closed)

    @Test
    fun `exactly one due cycle is posted on its due date-time`() {
        assertEquals(
            listOf(AutoPostDecision.Post(1L, 11, at(2026, 12, 5))),
            plan(listOf(auto), 2026, 12, 5),
        )
    }

    @Test
    fun `day granularity posts a cycle due earlier the same day`() {
        val earlyMorning = auto.copy(versions = listOf(version(at(2026, 1, 5, h = 23))))
        val withPaid = Fx.withPaid(earlyMorning, 0..10)
        assertEquals(1, plan(listOf(withPaid), 2026, 12, 5).size)
    }

    @Test
    fun `nothing due gives no decision`() {
        assertTrue(plan(listOf(auto), 2026, 12, 4).isEmpty())
    }

    @Test
    fun `two due cycles are held`() {
        assertEquals(
            listOf(AutoPostDecision.Hold(1L, listOf(11, 12), HoldReason.SEVERAL_DUE)),
            plan(listOf(auto), 2027, 1, 5),
        )
    }

    @Test
    fun `closed month holds the only due cycle`() {
        val unposted = Fx.withPaid(rule(version(at(2026, 1, 5)), mode = ExecutionMode.AUTO), 0..9)
        assertEquals(
            listOf(AutoPostDecision.Hold(1L, listOf(10), HoldReason.MONTH_CLOSED)),
            plan(listOf(unposted), 2026, 12, 2, closed = setOf(YearMonth.of(2026, 11))),
        )
        // An open month posts it.
        assertEquals(
            listOf(AutoPostDecision.Post(1L, 10, at(2026, 11, 5))),
            plan(listOf(unposted), 2026, 12, 2, closed = setOf(YearMonth.of(2026, 10))),
        )
    }

    @Test
    fun `a record of any state blocks automatic posting`() {
        for (state in CycleState.entries) {
            val r = auto.copy(records = mapOf(11 to state))
            assertTrue("$state", plan(listOf(r), 2026, 12, 5).isEmpty())
        }
    }

    @Test
    fun `RECORDED cycle whose transaction was deleted is not posted again`() {
        val r = auto.copy(records = mapOf(11 to CycleState.RECORDED))
        assertTrue(plan(listOf(r), 2026, 12, 20).isEmpty())
    }

    @Test
    fun `paused, pending, deleted and ASK rules get no decision`() {
        assertTrue(plan(listOf(auto.copy(pauses = listOf(PauseFacts(11, null, 0L)))), 2026, 12, 5).isEmpty())
        assertTrue(plan(listOf(auto.copy(pendingRaises = setOf(11))), 2026, 12, 5).isEmpty())
        assertTrue(plan(listOf(auto.copy(endCycle = 11)), 2026, 12, 5).isEmpty())
        assertTrue(plan(listOf(auto.copy(mode = ExecutionMode.ASK)), 2026, 12, 5).isEmpty())
    }

    @Test
    fun `paused cycles do not count toward several due`() {
        val r = auto.copy(pauses = listOf(PauseFacts(11, 12, 0L, 1L)))
        // Cycle 11 is paused, so on 5 Jan only cycle 12 is due.
        assertEquals(listOf(AutoPostDecision.Post(1L, 12, at(2027, 1, 5))), plan(listOf(r), 2027, 1, 5))
    }

    @Test
    fun `one decision per rule`() {
        val other = Fx.withPaid(rule(version(at(2026, 1, 5)), ruleId = 2, mode = ExecutionMode.AUTO), 0..9)
        val decisions = plan(listOf(auto, other), 2026, 12, 5)
        assertEquals(listOf(1L, 2L), decisions.map { it.ruleId })
        assertTrue(decisions[0] is AutoPostDecision.Post)
        assertTrue(decisions[1] is AutoPostDecision.Hold) // cycles 10 and 11
    }
}
