package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class RecurrenceTest {

    private fun dt(y: Int, m: Int, d: Int, h: Int = 9, min: Int = 30) = LocalDateTime.of(y, m, d, h, min)

    @Test
    fun `monthly rule from Jan 31 does not drift`() {
        val start = dt(2027, 1, 31)
        assertEquals(dt(2027, 1, 31), Recurrence.occurrence(start, Frequency.MONTHLY, 1, 0))
        assertEquals(dt(2027, 2, 28), Recurrence.occurrence(start, Frequency.MONTHLY, 1, 1))
        assertEquals(dt(2027, 3, 31), Recurrence.occurrence(start, Frequency.MONTHLY, 1, 2))
        assertEquals(dt(2027, 4, 30), Recurrence.occurrence(start, Frequency.MONTHLY, 1, 3))
    }

    @Test
    fun `monthly rule from Jan 31 in a leap year gives Feb 29`() {
        val start = dt(2028, 1, 31)
        assertEquals(dt(2028, 2, 29), Recurrence.occurrence(start, Frequency.MONTHLY, 1, 1))
        assertEquals(dt(2028, 3, 31), Recurrence.occurrence(start, Frequency.MONTHLY, 1, 2))
    }

    @Test
    fun `every 2 months from Jan 31 clamps to month ends without drifting`() {
        val start = dt(2027, 1, 31)
        assertEquals(dt(2027, 3, 31), Recurrence.occurrence(start, Frequency.MONTHLY, 2, 1))
        assertEquals(dt(2027, 5, 31), Recurrence.occurrence(start, Frequency.MONTHLY, 2, 2))
        assertEquals(dt(2027, 11, 30), Recurrence.occurrence(start, Frequency.MONTHLY, 2, 5))
        assertEquals(dt(2028, 1, 31), Recurrence.occurrence(start, Frequency.MONTHLY, 2, 6))
    }

    @Test
    fun `every 2 months from Dec 31 gives Feb 28 or Feb 29 in a leap year`() {
        assertEquals(dt(2027, 2, 28), Recurrence.occurrence(dt(2026, 12, 31), Frequency.MONTHLY, 2, 1))
        assertEquals(dt(2028, 2, 29), Recurrence.occurrence(dt(2027, 12, 31), Frequency.MONTHLY, 2, 1))
        assertEquals(dt(2028, 4, 30), Recurrence.occurrence(dt(2027, 12, 31), Frequency.MONTHLY, 2, 2))
    }

    @Test
    fun `weekly interval 2 steps two weeks`() {
        val start = dt(2026, 11, 2)
        assertEquals(dt(2026, 11, 16), Recurrence.occurrence(start, Frequency.WEEKLY, 2, 1))
        assertEquals(dt(2026, 11, 30), Recurrence.occurrence(start, Frequency.WEEKLY, 2, 2))
    }

    @Test
    fun `daily and quarterly occurrences`() {
        assertEquals(dt(2026, 12, 1), Recurrence.occurrence(dt(2026, 11, 28), Frequency.DAILY, 1, 3))
        assertEquals(dt(2027, 2, 15), Recurrence.occurrence(dt(2026, 11, 15), Frequency.MONTHLY, 3, 1))
    }

    @Test
    fun `yearly rule on Feb 29 falls back to Feb 28 then returns to Feb 29`() {
        val start = dt(2028, 2, 29)
        assertEquals(dt(2029, 2, 28), Recurrence.occurrence(start, Frequency.YEARLY, 1, 1))
        assertEquals(dt(2032, 2, 29), Recurrence.occurrence(start, Frequency.YEARLY, 1, 4))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `interval below one is rejected`() {
        Recurrence.occurrence(dt(2026, 1, 1), Frequency.DAILY, 0, 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `negative occurrence index is rejected`() {
        Recurrence.occurrence(dt(2026, 1, 1), Frequency.DAILY, 1, -1)
    }

    @Test
    fun `RepeatOption of finds known options`() {
        assertEquals(RepeatOption.BIWEEKLY, RepeatOption.of(Frequency.WEEKLY, 2))
        assertEquals(RepeatOption.QUARTERLY, RepeatOption.of(Frequency.MONTHLY, 3))
        assertEquals(RepeatOption.BIMONTHLY, RepeatOption.of(Frequency.MONTHLY, 2))
        assertEquals("Every 2 months", RepeatOption.label(Frequency.MONTHLY, 2))
        assertNull(RepeatOption.of(Frequency.DAILY, 5))
    }

    @Test
    fun `label uses the option label or a generic one`() {
        assertEquals("Every month", RepeatOption.label(Frequency.MONTHLY, 1))
        assertEquals("Every 2 weeks", RepeatOption.label(Frequency.WEEKLY, 2))
        assertEquals("Every 5 days", RepeatOption.label(Frequency.DAILY, 5))
        assertEquals("Every 4 weeks", RepeatOption.label(Frequency.WEEKLY, 4))
        assertEquals("Every 6 months", RepeatOption.label(Frequency.MONTHLY, 6))
        assertEquals("Every 2 years", RepeatOption.label(Frequency.YEARLY, 2))
    }
}
