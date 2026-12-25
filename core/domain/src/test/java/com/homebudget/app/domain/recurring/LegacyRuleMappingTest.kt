package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyRuleMappingTest {
    private fun legacy(
        startAt: java.time.LocalDateTime = at(2026, 1, 5),
        postedCount: Int = 0,
        active: Boolean = true,
        amountChanges: Boolean = false,
        frequency: Frequency = Frequency.MONTHLY,
        interval: Int = 1,
    ) = LegacyRule(
        type = TransactionType.EXPENSE,
        amount = 15_000L,
        accountId = 3L,
        toAccountId = null,
        categoryId = 7L,
        isRefund = false,
        note = "Test note",
        payee = "Test payee",
        frequency = frequency,
        interval = interval,
        startAt = startAt,
        postedCount = postedCount,
        active = active,
        amountChanges = amountChanges,
        updatedAt = 1_700_000_000_000L,
    )

    @Test
    fun `fixed amount rule`() {
        val m = LegacyRuleMapping.map(legacy())
        assertEquals(ExecutionMode.ASK, m.mode)
        assertEquals(0, m.trackedFrom)
        assertNull(m.pause)
        val v = m.version
        assertEquals(0, v.effectiveFrom)
        assertEquals(0, v.anchorCycle)
        assertEquals(AmountMode.FIXED, v.amountMode)
        assertEquals(15_000L, v.amount)
        assertNull(v.billOffsetDays)
        assertEquals(3L, v.accountId)
        assertEquals(7L, v.categoryId)
        assertEquals("Test note", v.note)
        assertEquals("Test payee", v.payee)
        assertEquals(at(2026, 1, 5), v.startAt)
        assertEquals(Frequency.MONTHLY, v.frequency)
    }

    @Test
    fun `changing-amount rule becomes variable with the old amount as estimate`() {
        val v = LegacyRuleMapping.map(legacy(amountChanges = true)).version
        assertEquals(AmountMode.VARIABLE, v.amountMode)
        assertEquals(15_000L, v.amount)
    }

    @Test
    fun `paused rule gets an open pause from its next cycle`() {
        val m = LegacyRuleMapping.map(legacy(postedCount = 5, active = false))
        assertEquals(PauseFacts(fromCycle = 5, toCycle = null, pausedAt = 1_700_000_000_000L, resumedAt = null), m.pause)
        assertEquals(5, m.trackedFrom)
    }

    @Test
    fun `posted count 0 and 5 set trackedFrom, and the next cycle is the old next date`() {
        val zero = LegacyRuleMapping.map(legacy(postedCount = 0))
        val five = LegacyRuleMapping.map(legacy(postedCount = 5))
        assertEquals(0, zero.trackedFrom)
        assertEquals(5, five.trackedFrom)
        val rule = RuleFacts(ruleId = 1, trackedFrom = five.trackedFrom, versions = listOf(five.version))
        // Same as Recurrence.nextDue of the old rule: occurrence 5 from the old start.
        assertEquals(day(2026, 6, 5), CycleSchedule.due(rule, 5))
        assertEquals(5, CycleSchedule.firstCycleOnOrAfter(rule, day(2026, 1, 1)))
    }

    @Test
    fun `day 31 clamp is kept`() {
        val m = LegacyRuleMapping.map(legacy(startAt = at(2027, 1, 31), postedCount = 1))
        val rule = RuleFacts(ruleId = 1, trackedFrom = m.trackedFrom, versions = listOf(m.version))
        assertEquals(day(2027, 2, 28), CycleSchedule.due(rule, 1))
        assertEquals(day(2027, 3, 31), CycleSchedule.due(rule, 2))
    }

    @Test
    fun `income and transfer fields carry over`() {
        val m = LegacyRuleMapping.map(
            legacy().copy(type = TransactionType.TRANSFER, toAccountId = 4L, categoryId = null, isRefund = true),
        )
        assertEquals(TransactionType.TRANSFER, m.version.type)
        assertEquals(4L, m.version.toAccountId)
        assertNull(m.version.categoryId)
        assertEquals(true, m.version.isRefund)
    }
}
