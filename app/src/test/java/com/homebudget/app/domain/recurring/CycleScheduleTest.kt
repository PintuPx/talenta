package com.homebudget.app.domain.recurring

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
import java.time.LocalDate
import java.util.Random

class CycleScheduleTest {

    @Test
    fun `31st in February then back to the 31st (no drift)`() {
        val r = rule(version(at(2027, 1, 31), billOffsetDays = 5))
        assertEquals(day(2027, 1, 31), CycleSchedule.due(r, 0))
        assertEquals(day(2027, 2, 28), CycleSchedule.due(r, 1))
        assertEquals(day(2027, 2, 23), CycleSchedule.billDate(r, 1))
        assertEquals(day(2027, 3, 31), CycleSchedule.due(r, 2))
        assertEquals(day(2027, 3, 26), CycleSchedule.billDate(r, 2))
        assertEquals(day(2027, 4, 30), CycleSchedule.due(r, 3))
    }

    @Test
    fun `leap day monthly and yearly keep the anchor`() {
        val monthly = rule(version(at(2028, 1, 31)))
        assertEquals(day(2028, 2, 29), CycleSchedule.due(monthly, 1))
        val yearly = rule(version(at(2028, 2, 29), frequency = Frequency.YEARLY))
        assertEquals(day(2029, 2, 28), CycleSchedule.due(yearly, 1))
        assertEquals(day(2032, 2, 29), CycleSchedule.due(yearly, 4))
    }

    @Test
    fun `daily and weekly with interval`() {
        val daily = rule(version(at(2026, 12, 30), frequency = Frequency.DAILY, interval = 2))
        assertEquals(day(2027, 1, 1), CycleSchedule.due(daily, 1))
        assertEquals(day(2027, 1, 3), CycleSchedule.due(daily, 2))
        val weekly = rule(version(at(2026, 12, 28), frequency = Frequency.WEEKLY, interval = 2))
        assertEquals(day(2027, 1, 11), CycleSchedule.due(weekly, 1))
    }

    @Test
    fun `E6 anchor is kept when a later version continues the schedule`() {
        val r = rule(version(at(2027, 1, 31)), version(at(2027, 1, 31), effectiveFrom = 1, anchorCycle = 0, amount = 16_000L))
        assertEquals(day(2027, 2, 28), CycleSchedule.due(r, 1))
        assertEquals(day(2027, 3, 31), CycleSchedule.due(r, 2))
        assertEquals(16_000L, CycleSchedule.versionFor(r, 2).amount)
        assertEquals(15_000L, CycleSchedule.versionFor(r, 0).amount)
    }

    @Test
    fun `a schedule change restarts at its own anchor`() {
        val r = rule(version(at(2026, 1, 5)), version(at(2026, 4, 15), effectiveFrom = 3, anchorCycle = 3))
        assertEquals(day(2026, 3, 5), CycleSchedule.due(r, 2))
        assertEquals(day(2026, 4, 15), CycleSchedule.due(r, 3))
        assertEquals(day(2026, 5, 15), CycleSchedule.due(r, 4))
    }

    @Test
    fun `versionFor picks the greatest effectiveFrom not above n`() {
        val r = rule(
            version(at(2026, 1, 5)),
            version(at(2026, 1, 5), effectiveFrom = 4, amount = 1L),
            version(at(2026, 1, 5), effectiveFrom = 9, amount = 2L),
        )
        assertEquals(0, CycleSchedule.versionFor(r, 3).effectiveFrom)
        assertEquals(4, CycleSchedule.versionFor(r, 4).effectiveFrom)
        assertEquals(4, CycleSchedule.versionFor(r, 8).effectiveFrom)
        assertEquals(9, CycleSchedule.versionFor(r, 9).effectiveFrom)
        assertEquals(9, CycleSchedule.versionFor(r, 500).effectiveFrom)
    }

    @Test
    fun `bill date and open date`() {
        val withBill = rule(version(at(2026, 1, 10), billOffsetDays = 5))
        assertEquals(day(2026, 12, 5), CycleSchedule.billDate(withBill, 11))
        assertEquals(day(2026, 12, 5), CycleSchedule.openDate(withBill, 11))
        val noBill = rule(version(at(2026, 1, 10)))
        assertNull(CycleSchedule.billDate(noBill, 11))
        assertEquals(day(2026, 12, 10), CycleSchedule.openDate(noBill, 11))
    }

    @Test
    fun `cycle exists between trackedFrom and endCycle`() {
        val r = rule(version(at(2026, 1, 5)), trackedFrom = 3, endCycle = 8)
        assertFalse(CycleSchedule.exists(r, 2))
        assertTrue(CycleSchedule.exists(r, 3))
        assertTrue(CycleSchedule.exists(r, 7))
        assertFalse(CycleSchedule.exists(r, 8))
        assertTrue(CycleSchedule.exists(rule(version(at(2026, 1, 5))), 1000))
    }

    @Test
    fun `max bill offset is below one period and at most 366`() {
        assertEquals(0, CycleSchedule.maxBillOffsetDays(Frequency.DAILY, 1))
        assertEquals(0, CycleSchedule.maxBillOffsetDays(Frequency.DAILY, 9))
        assertEquals(6, CycleSchedule.maxBillOffsetDays(Frequency.WEEKLY, 1))
        assertEquals(13, CycleSchedule.maxBillOffsetDays(Frequency.WEEKLY, 2))
        assertEquals(27, CycleSchedule.maxBillOffsetDays(Frequency.MONTHLY, 1))
        assertEquals(83, CycleSchedule.maxBillOffsetDays(Frequency.MONTHLY, 3))
        assertEquals(364, CycleSchedule.maxBillOffsetDays(Frequency.YEARLY, 1))
        assertEquals(366, CycleSchedule.maxBillOffsetDays(Frequency.YEARLY, 2))
    }

    @Test
    fun `cyclesDueBetween lists only the range and stops at endCycle`() {
        val r = rule(version(at(2026, 1, 5)), endCycle = 14)
        assertEquals(listOf(11, 12, 13), CycleSchedule.cyclesDueBetween(r, day(2026, 12, 5), day(2027, 6, 1)))
        assertEquals(emptyList<Int>(), CycleSchedule.cyclesDueBetween(r, day(2026, 12, 6), day(2027, 1, 4)))
        assertEquals(listOf(12), CycleSchedule.cyclesDueBetween(r, day(2027, 1, 5), day(2027, 1, 5)))
        val daily = rule(version(at(2020, 1, 1), frequency = Frequency.DAILY))
        assertEquals(3, CycleSchedule.cyclesDueBetween(daily, day(2026, 12, 1), day(2026, 12, 3)).size)
    }

    @Test
    fun `firstCycleOnOrAfter respects trackedFrom`() {
        val r = rule(version(at(2026, 1, 5)), trackedFrom = 6)
        assertEquals(6, CycleSchedule.firstCycleOnOrAfter(r, day(2020, 1, 1)))
        assertEquals(11, CycleSchedule.firstCycleOnOrAfter(r, day(2026, 12, 5)))
        assertEquals(12, CycleSchedule.firstCycleOnOrAfter(r, day(2026, 12, 6)))
    }

    private fun brute(r: RuleFacts, date: LocalDate): Int {
        var n = r.trackedFrom
        while (CycleSchedule.due(r, n).isBefore(date)) n++
        return n
    }

    @Test
    fun `firstCycleOnOrAfter equals brute force for 2000 random dates on every rule shape`() {
        val rules = listOf(
            rule(
                version(at(2026, 1, 31)),
                version(at(2026, 7, 10), effectiveFrom = 5, anchorCycle = 5, frequency = Frequency.WEEKLY, interval = 2),
            ),
            rule(version(at(2025, 3, 1), frequency = Frequency.DAILY, interval = 3), trackedFrom = 10),
            rule(
                version(at(2028, 2, 29), frequency = Frequency.YEARLY),
                version(at(2028, 2, 29), effectiveFrom = 2, anchorCycle = 0, amount = 1L),
            ),
            rule(version(at(2025, 6, 2), frequency = Frequency.WEEKLY, interval = 2)),
            rule(
                version(at(2026, 1, 31), interval = 3),
                version(at(2026, 8, 15), effectiveFrom = 3, anchorCycle = 3),
                version(at(2026, 8, 15), effectiveFrom = 20, anchorCycle = 3),
            ),
        )
        val random = Random(2026)
        val base = day(2024, 6, 1)
        for ((index, r) in rules.withIndex()) {
            repeat(2_000) {
                val date = base.plusDays(random.nextInt(3_200).toLong())
                val n = CycleSchedule.firstCycleOnOrAfter(r, date)
                assertEquals("rule $index date $date", brute(r, date), n)
            }
        }
    }
}
