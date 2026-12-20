package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import com.homebudget.app.domain.recurring.Fx.rule
import com.homebudget.app.domain.recurring.Fx.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleStatusTest {
    // Monthly on the 10th with a bill 5 days before; cycle 11 is due Thu 10 Dec 2026, bill Sat 5 Dec.
    private val rent = rule(version(at(2026, 1, 10), billOffsetDays = 5))

    private fun status(r: RuleFacts, n: Int, y: Int, m: Int, d: Int) = CycleStatusRules.cycleStatus(r, n, day(y, m, d))

    @Test
    fun `5th to 10th before and after payment`() {
        assertEquals(CycleStatus.FORECAST, status(rent, 11, 2026, 12, 4))
        assertEquals(CycleStatus.OPEN, status(rent, 11, 2026, 12, 5))
        assertEquals(CycleStatus.OPEN, status(rent, 11, 2026, 12, 10))
        assertEquals(CycleStatus.OVERDUE, status(rent, 11, 2026, 12, 11))

        val paid = rent.copy(linked = mapOf(11 to LinkedTxn(1, day(2026, 12, 7), 100)), records = mapOf(11 to CycleState.RECORDED))
        assertEquals(CycleStatus.PAID, status(paid, 11, 2026, 12, 8))

        // The payment is deleted on 12 Dec: Overdue again, RECORDED stays.
        val deleted = rent.copy(records = mapOf(11 to CycleState.RECORDED))
        assertEquals(CycleStatus.OVERDUE, status(deleted, 11, 2026, 12, 12))
    }

    @Test
    fun `income statuses`() {
        val salary = rule(version(at(2026, 1, 15), type = TransactionType.INCOME))
        assertEquals(CycleStatus.FORECAST, status(salary, 11, 2026, 12, 14))
        assertEquals(CycleStatus.NOT_RECEIVED, status(salary, 11, 2026, 12, 15))
        assertEquals(CycleStatus.LATE, status(salary, 11, 2026, 12, 16))
        val received = salary.copy(linked = mapOf(11 to LinkedTxn(2, day(2026, 12, 16), 100)))
        assertEquals(CycleStatus.RECEIVED, status(received, 11, 2026, 12, 17))
    }

    @Test
    fun `transfer uses the expense statuses`() {
        val repay = rule(version(at(2026, 1, 10), billOffsetDays = 5, type = TransactionType.TRANSFER))
        assertEquals(CycleStatus.FORECAST, status(repay, 11, 2026, 12, 4))
        assertEquals(CycleStatus.OPEN, status(repay, 11, 2026, 12, 5))
        assertEquals(CycleStatus.OVERDUE, status(repay, 11, 2026, 12, 11))
        val paid = repay.copy(linked = mapOf(11 to LinkedTxn(3, day(2026, 12, 7), 100)))
        assertEquals(CycleStatus.PAID, status(paid, 11, 2026, 12, 8))
    }

    @Test
    fun `precedence Paid then Skipped then Paused`() {
        val all = rent.copy(
            linked = mapOf(11 to LinkedTxn(1, day(2026, 12, 7), 100)),
            records = mapOf(11 to CycleState.SKIPPED),
            pauses = listOf(PauseFacts(10, null, 0L)),
        )
        assertEquals(CycleStatus.PAID, status(all, 11, 2026, 12, 20))
        assertEquals(CycleStatus.SKIPPED, status(all.copy(linked = emptyMap()), 11, 2026, 12, 20))
        assertEquals(CycleStatus.PAUSED, status(all.copy(linked = emptyMap(), records = emptyMap()), 11, 2026, 12, 20))
    }

    @Test
    fun `pause range is from inclusive to exclusive`() {
        val r = rent.copy(pauses = listOf(PauseFacts(11, 13, 0L, 1L)))
        assertEquals(CycleStatus.OVERDUE, status(r, 10, 2026, 12, 20))
        assertEquals(CycleStatus.PAUSED, status(r, 11, 2026, 12, 20))
        assertEquals(CycleStatus.PAUSED, status(r, 12, 2026, 12, 20))
        assertEquals(CycleStatus.FORECAST, status(r, 13, 2026, 12, 20))
    }

    @Test
    fun `KEPT record changes nothing`() {
        val kept = rent.copy(records = mapOf(11 to CycleState.KEPT), endCycle = 12)
        assertEquals(CycleStatus.OVERDUE, status(kept, 11, 2026, 12, 20))
    }

    @Test
    fun `due means outstanding with due date on or before today`() {
        assertFalse(CycleStatusRules.isDue(rent, 11, day(2026, 12, 9))) // Open but not yet due
        assertTrue(CycleStatusRules.isDue(rent, 11, day(2026, 12, 10)))
        assertTrue(CycleStatusRules.isDue(rent, 11, day(2026, 12, 20)))
        assertFalse(CycleStatusRules.isDue(rent.copy(trackedFrom = 12), 11, day(2026, 12, 20))) // does not exist
        assertFalse(CycleStatusRules.isDue(rent.copy(records = mapOf(11 to CycleState.SKIPPED)), 11, day(2026, 12, 20)))
    }

    @Test
    fun `dueCycles lists every due cycle oldest first`() {
        val r = Fx.withPaid(rule(version(at(2026, 1, 5))), 0..8)
        assertEquals(listOf(9, 10, 11), CycleStatusRules.dueCycles(r, day(2026, 12, 5)))
        assertEquals(listOf(10, 11), CycleStatusRules.dueCycles(r.copy(records = mapOf(9 to CycleState.SKIPPED)), day(2026, 12, 5)))
        assertEquals(emptyList<Int>(), CycleStatusRules.dueCycles(r, day(2026, 9, 1)))
    }
}
