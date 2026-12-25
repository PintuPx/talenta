package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import com.homebudget.app.domain.recurring.Fx.rule
import com.homebudget.app.domain.recurring.Fx.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderRulesTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private val london = ZoneId.of("Europe/London")
    private val newYork = ZoneId.of("America/New_York")

    private fun time(date: LocalDate, hour: Int, minute: Int = 0, zone: ZoneId = india): ZonedDateTime =
        date.atTime(hour, minute).atZone(zone)

    private val dec23 = day(2026, 12, 23)
    private val jan2 = day(2027, 1, 2)
    private val jan5 = day(2027, 1, 5)
    private val jan6 = day(2027, 1, 6)

    /** Rent, monthly, due Tue 5 Jan 2027, bill date 10 days before (Sat 26 Dec), Remind me 3 days before. */
    private val rent = rule(version(at(2027, 1, 5), billOffsetDays = 10).copy(reminderDays = 3))

    private fun record(
        state: ReminderState,
        fireOn: LocalDate,
        kind: ReminderKind = ReminderKind.DUE_DATE,
        cycle: Int = 0,
    ) = ReminderRecord(1L, cycle, kind, state, fireOn, fireOn)

    private fun dueNow(
        r: RuleFacts,
        now: ZonedDateTime,
        records: List<ReminderRecord> = emptyList(),
        checkedUpTo: Instant = time(now.toLocalDate(), 8, zone = now.zone).toInstant(),
        notBefore: Instant? = null,
    ) = ReminderRules.dueNow(listOf(r), records, checkedUpTo, notBefore, now)

    private fun next(r: RuleFacts, now: ZonedDateTime, records: List<ReminderRecord> = emptyList()) =
        ReminderRules.nextFire(listOf(r), records, now)

    private val billOnDec23 = DueReminder(1L, 0, ReminderKind.BILL_DATE, dec23)
    private val dueOnJan2 = DueReminder(1L, 0, ReminderKind.DUE_DATE, jan2)

    @Test
    fun `bill and due reminders are 3 days before their dates at 09-00`() {
        assertEquals(dec23, ReminderRules.plannedOn(rent, 0, ReminderKind.BILL_DATE))
        assertEquals(jan2, ReminderRules.plannedOn(rent, 0, ReminderKind.DUE_DATE))
        assertEquals(listOf(billOnDec23), dueNow(rent, time(dec23, 9)))
        assertEquals(listOf(dueOnJan2), dueNow(rent, time(jan2, 9)))
        assertEquals(time(dec23, 9), next(rent, time(day(2026, 12, 1), 12)))
        assertEquals(time(jan2, 9), next(rent, time(dec23, 9)))
        assertEquals(time(day(2027, 1, 23), 9), next(rent, time(jan2, 9))) // February's bill reminder
    }

    @Test
    fun `off gives none and no bill date gives only the due one`() {
        val off = rule(version(at(2027, 1, 5), billOffsetDays = 10))
        assertNull(ReminderRules.plannedOn(off, 0, ReminderKind.BILL_DATE))
        assertNull(ReminderRules.plannedOn(off, 0, ReminderKind.DUE_DATE))
        assertTrue(dueNow(off, time(jan2, 9)).isEmpty())
        assertNull(next(off, time(dec23, 8)))
        val noBill = rule(version(at(2027, 1, 5)).copy(reminderDays = 3))
        assertNull(ReminderRules.plannedOn(noBill, 0, ReminderKind.BILL_DATE))
        assertTrue(dueNow(noBill, time(dec23, 9)).isEmpty())
        assertEquals(time(jan2, 9), next(noBill, time(dec23, 8)))
    }

    private fun snoozeDates(today: LocalDate): List<LocalDate> {
        val status = CycleStatusRules.cycleStatus(rent, 0, today)
        return ReminderRules.snoozeOptions(status, jan5, today).map { today.plusDays(it.days) }
    }

    @Test
    fun `snooze choices go up to the due date, then Tomorrow only`() {
        assertEquals(listOf(day(2026, 12, 24), day(2026, 12, 26), day(2026, 12, 30)), snoozeDates(dec23))
        assertEquals(listOf(day(2027, 1, 3), jan5), snoozeDates(jan2)) // Next week (9 Jan) is hidden
        assertEquals(emptyList<LocalDate>(), snoozeDates(jan5))
        assertEquals(listOf(day(2027, 1, 7)), snoozeDates(jan6))
        assertEquals(listOf(day(2027, 1, 8)), snoozeDates(day(2027, 1, 7)))
    }

    @Test
    fun `no snooze for paid, skipped or paused`() {
        for (status in listOf(CycleStatus.PAID, CycleStatus.RECEIVED, CycleStatus.SKIPPED, CycleStatus.PAUSED)) {
            assertTrue(ReminderRules.snoozeOptions(status, jan5, dec23).isEmpty())
        }
    }

    @Test
    fun `a snoozed reminder fires again on its date, also when overdue`() {
        val jan7 = day(2027, 1, 7)
        val snoozed = listOf(record(ReminderState.SNOOZED, jan7))
        assertEquals(listOf(DueReminder(1L, 0, ReminderKind.DUE_DATE, jan7)), dueNow(rent, time(jan7, 9), snoozed))
        assertEquals(time(jan7, 9), next(rent, time(jan6, 12), snoozed))
        assertTrue(dueNow(rent, time(day(2027, 1, 8), 9), snoozed).isEmpty()) // missed = skipped
        assertTrue(dueNow(rent, time(jan6, 9), snoozed).isEmpty())
    }

    @Test
    fun `becoming overdue sends nothing`() {
        assertTrue(dueNow(rent, time(jan6, 9)).isEmpty())
        assertTrue(dueNow(rent, time(jan6, 9), listOf(record(ReminderState.DELIVERED, jan2))).isEmpty())
    }

    @Test
    fun `a delivered, cancelled or restore-skipped reminder is never sent again`() {
        for (state in listOf(ReminderState.DELIVERED, ReminderState.CANCELLED, ReminderState.SKIPPED_ON_RESTORE)) {
            // The stored date differs from the planned one, as after an edit that moved the cycle (X1).
            val records = listOf(record(state, day(2026, 12, 30)))
            assertTrue(state.name, dueNow(rent, time(jan2, 9), records).isEmpty())
            assertEquals(state.name, time(day(2027, 1, 23), 9), next(rent, time(day(2027, 1, 1), 12), records))
        }
    }

    @Test
    fun `sent late on the same day only, and only after checked up to`() {
        val at0800 = time(dec23, 8).toInstant()
        assertEquals(listOf(billOnDec23), dueNow(rent, time(dec23, 9, 20), checkedUpTo = at0800))
        assertTrue(dueNow(rent, time(dec23, 8, 59), checkedUpTo = at0800).isEmpty())
        // Turned on at 14:01, after a check at 14:00: nothing that day.
        assertTrue(dueNow(rent, time(dec23, 14, 1), checkedUpTo = time(dec23, 14).toInstant()).isEmpty())
        assertTrue(dueNow(rent, time(dec23, 9, 20), checkedUpTo = time(dec23, 9).toInstant()).isEmpty())
        assertTrue(dueNow(rent, time(day(2026, 12, 24), 8), checkedUpTo = at0800).isEmpty())
    }

    @Test
    fun `nothing at or before the restore`() {
        assertTrue(dueNow(rent, time(dec23, 10), notBefore = time(dec23, 9).toInstant()).isEmpty())
        assertEquals(listOf(billOnDec23), dueNow(rent, time(dec23, 10), notBefore = time(dec23, 8, 30).toInstant()))
    }

    @Test
    fun `paid, skipped, paused, waiting for approval and deleted send nothing`() {
        val cases = mapOf(
            "paid" to Fx.withPaid(rent, 0..0),
            "skipped" to rent.copy(records = mapOf(0 to CycleState.SKIPPED)),
            "paused" to rent.copy(pauses = listOf(PauseFacts(0, null, 0L))),
            "waiting" to rent.copy(pendingRaises = setOf(0)),
            "deleted" to rent.copy(endCycle = 0),
        )
        val snoozed = listOf(record(ReminderState.SNOOZED, jan2))
        for ((name, r) in cases) {
            assertFalse(name, ReminderRules.mayRemind(r, 0, dec23))
            assertTrue(name, dueNow(r, time(dec23, 9)).isEmpty())
            assertTrue(name, dueNow(r, time(jan2, 9), snoozed).isEmpty())
        }
        assertNull(next(cases.getValue("paused"), time(dec23, 8)))
        assertNull(next(cases.getValue("deleted"), time(dec23, 8), snoozed))
        // Only the cycle itself is silenced: the next one still reminds.
        assertEquals(time(day(2027, 1, 23), 9), next(cases.getValue("paid"), time(dec23, 8)))
    }

    @Test
    fun `a deleted rule reminds only for a kept cycle that is snoozed`() {
        val kept = rent.copy(endCycle = 1, records = mapOf(0 to CycleState.KEPT))
        assertTrue(ReminderRules.mayRemind(kept, 0, jan6))
        assertTrue(dueNow(kept, time(jan2, 9)).isEmpty())
        assertNull(next(kept, time(dec23, 8)))
        val snoozed = listOf(record(ReminderState.SNOOZED, jan6))
        assertEquals(listOf(DueReminder(1L, 0, ReminderKind.DUE_DATE, jan6)), dueNow(kept, time(jan6, 9), snoozed))
        assertEquals(time(jan6, 9), next(kept, time(jan5, 12), snoozed))
    }

    @Test
    fun `late income behaves as overdue and not received as open`() {
        val salary = rule(version(at(2027, 1, 1), type = TransactionType.INCOME).copy(reminderDays = 0))
        val jan1 = day(2027, 1, 1)
        assertEquals(listOf(DueReminder(1L, 0, ReminderKind.DUE_DATE, jan1)), dueNow(salary, time(jan1, 9)))
        assertTrue(ReminderRules.snoozeOptions(CycleStatus.NOT_RECEIVED, jan1, jan1).isEmpty())
        assertEquals(listOf(SnoozeOption.TOMORROW), ReminderRules.snoozeOptions(CycleStatus.LATE, jan1, jan2))
        assertTrue(dueNow(salary, time(jan2, 9)).isEmpty())
        val snoozed = listOf(record(ReminderState.SNOOZED, jan2))
        assertEquals(listOf(DueReminder(1L, 0, ReminderKind.DUE_DATE, jan2)), dueNow(salary, time(jan2, 9), snoozed))
    }

    @Test
    fun `bill date on the due date gives one reminder, the due one`() {
        val r = rule(version(at(2027, 1, 5), billOffsetDays = 0).copy(reminderDays = 3))
        assertEquals(listOf(dueOnJan2), dueNow(r, time(jan2, 9)))
        assertEquals(time(jan2, 9), next(r, time(dec23, 8)))
        // Once the due one was sent, the bill one does not take its place.
        assertTrue(dueNow(r, time(jan2, 9, 30), listOf(record(ReminderState.DELIVERED, jan2))).isEmpty())
    }

    @Test
    fun `a bill snooze to the day of the due reminder gives only the due one`() {
        val records = listOf(record(ReminderState.SNOOZED, jan2, kind = ReminderKind.BILL_DATE))
        assertEquals(listOf(dueOnJan2), dueNow(rent, time(jan2, 9), records))
    }

    @Test
    fun `a reminder turned on from a later version and one turned off`() {
        val base = version(at(2027, 1, 5))
        val on = rule(base, base.copy(effectiveFrom = 2, reminderDays = 1))
        assertEquals(time(day(2027, 3, 4), 9), next(on, time(dec23, 8)))
        val off = rule(base.copy(reminderDays = 1), base.copy(effectiveFrom = 1))
        assertEquals(time(day(2027, 1, 4), 9), next(off, time(dec23, 8)))
        assertNull(next(off, time(day(2027, 1, 4), 9)))
    }

    @Test
    fun `a rule that starts years later and one that ended`() {
        val later = rule(version(at(2030, 6, 10)).copy(reminderDays = 7))
        assertEquals(time(day(2030, 6, 3), 9), next(later, time(dec23, 8)))
        assertNull(next(rent.copy(endCycle = 1), time(jan2, 9)))
    }

    @Test
    fun `29 Feb and month ends`() {
        val leap = rule(version(at(2028, 2, 29), frequency = Frequency.YEARLY).copy(reminderDays = 1))
        assertEquals(time(day(2028, 2, 28), 9), next(leap, time(dec23, 8)))
        assertEquals(time(day(2029, 2, 27), 9), next(leap, time(day(2028, 2, 28), 9)))
        val monthEnd = rule(version(at(2027, 1, 31)).copy(reminderDays = 1))
        assertEquals(time(day(2027, 2, 27), 9), next(monthEnd, time(day(2027, 1, 30), 9)))
        assertEquals(time(day(2027, 3, 30), 9), next(monthEnd, time(day(2027, 2, 27), 9)))
    }

    @Test
    fun `daily rule reminds every day`() {
        val daily = rule(version(at(2026, 1, 1), frequency = Frequency.DAILY).copy(reminderDays = 7))
        assertEquals(time(day(2026, 12, 24), 9), next(daily, time(dec23, 9)))
        assertEquals(listOf(day(2026, 12, 30)), dueNow(daily, time(dec23, 9)).map { CycleSchedule.due(daily, it.cycle) })
    }

    @Test
    fun `a time-zone change neither repeats a reminder nor sends an earlier one`() {
        val sentInIndia = listOf(record(ReminderState.DELIVERED, dec23, kind = ReminderKind.BILL_DATE))
        val checkedInIndia = time(dec23, 9, 5).toInstant()
        // West: 09:00 comes again, after the last check, but the record stops a second reminder.
        assertTrue(dueNow(rent, time(dec23, 9, zone = london), sentInIndia, checkedInIndia).isEmpty())
        // West before the reminder: it fires at 09:00 of the new zone.
        val checkedEarly = time(dec23, 8).toInstant()
        assertEquals(listOf(billOnDec23), dueNow(rent, time(dec23, 9, zone = newYork), checkedUpTo = checkedEarly))
        assertEquals(time(dec23, 9, zone = newYork), next(rent, time(dec23, 0, zone = newYork)))
        // East again: 09:00 in India lies before the last check in London, so nothing is sent.
        val checkedInLondon = time(dec23, 8, zone = london).toInstant()
        assertTrue(dueNow(rent, time(dec23, 14), checkedUpTo = checkedInLondon).isEmpty())
    }
}
