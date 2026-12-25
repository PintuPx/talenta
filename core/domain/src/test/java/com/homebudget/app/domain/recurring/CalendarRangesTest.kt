package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Fx.at
import com.homebudget.app.domain.recurring.Fx.day
import com.homebudget.app.domain.recurring.Fx.rule
import com.homebudget.app.domain.recurring.Fx.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class CalendarRangesTest {
    private val today = day(2026, 12, 13) // Sunday

    private fun spans(selected: LocalDate, today: LocalDate) =
        CalendarRanges.ranges(selected, today).map { Triple(it.kind, it.from, it.to) }

    @Test
    fun `today view ranges`() {
        assertEquals(
            listOf(
                Triple(CalendarGroupKind.OVERDUE, null, day(2026, 12, 12)),
                Triple(CalendarGroupKind.COMING_SOON, day(2026, 12, 13), day(2026, 12, 15)),
                Triple(CalendarGroupKind.WITHIN_ONE_WEEK, day(2026, 12, 16), day(2026, 12, 20)),
                Triple(CalendarGroupKind.WITHIN_ONE_MONTH, day(2026, 12, 21), day(2027, 1, 12)),
                Triple(CalendarGroupKind.WITHIN_ONE_YEAR, day(2027, 1, 13), day(2027, 12, 13)),
            ),
            spans(today, today),
        )
    }

    @Test
    fun `another date ranges (row 256 acceptance 1)`() {
        assertEquals(
            listOf(
                Triple(CalendarGroupKind.ON_THIS_DATE, day(2026, 12, 10), day(2026, 12, 10)),
                Triple(CalendarGroupKind.FOLLOWING_7_DAYS, day(2026, 12, 11), day(2026, 12, 17)),
                Triple(CalendarGroupKind.FOLLOWING_30_DAYS, day(2026, 12, 18), day(2027, 1, 9)),
                Triple(CalendarGroupKind.FOLLOWING_YEAR, day(2027, 1, 10), day(2027, 12, 10)),
            ),
            spans(day(2026, 12, 10), today),
        )
        assertEquals(
            listOf(
                Triple(CalendarGroupKind.ON_THIS_DATE, day(2026, 12, 24), day(2026, 12, 24)),
                Triple(CalendarGroupKind.FOLLOWING_7_DAYS, day(2026, 12, 25), day(2026, 12, 31)),
                Triple(CalendarGroupKind.FOLLOWING_30_DAYS, day(2027, 1, 1), day(2027, 1, 23)),
                Triple(CalendarGroupKind.FOLLOWING_YEAR, day(2027, 1, 24), day(2027, 12, 24)),
            ),
            spans(day(2026, 12, 24), today),
        )
    }

    @Test
    fun `year end and 29 Feb`() {
        val ye = spans(day(2026, 12, 31), day(2026, 12, 31))
        assertEquals(Triple(CalendarGroupKind.COMING_SOON, day(2026, 12, 31), day(2027, 1, 2)), ye[1])
        assertEquals(Triple(CalendarGroupKind.WITHIN_ONE_YEAR, day(2027, 1, 31), day(2027, 12, 31)), ye[4])
        val leap = spans(day(2028, 2, 29), today)
        assertEquals(Triple(CalendarGroupKind.FOLLOWING_YEAR, day(2028, 3, 31), day(2029, 2, 28)), leap[3])
        val leapToday = spans(day(2028, 2, 29), day(2028, 2, 29))
        assertEquals(day(2029, 2, 28), leapToday[4].third)
    }

    // Monthly on the 5th, paid through 10 (Thu 5 Nov 2026); cycle 11 = Sat 5 Dec is unpaid.
    private val rent = Fx.monthly5th(paidThrough = 10)

    @Test
    fun `today view groups`() {
        val groups = CalendarRanges.calendarGroups(listOf(rent), today, today)
        assertEquals(CalendarGroupKind.entries.take(5), groups.map { it.range.kind })
        assertEquals(listOf(11), groups[0].items.map { it.cycle }) // Overdue: unpaid Dec 5, not the paid Nov 5
        assertEquals(CycleStatus.OVERDUE, groups[0].items[0].status)
        assertTrue(groups[1].items.isEmpty())
        assertTrue(groups[2].items.isEmpty())
        assertEquals(listOf(12), groups[3].items.map { it.cycle })
        assertEquals((13..23).toList(), groups[4].items.map { it.cycle })
        assertTrue(groups.none { it.showsTimeLabels })
    }

    @Test
    fun `date view lists every status and marks groups that cross today`() {
        val groups = CalendarRanges.calendarGroups(listOf(rent), day(2026, 11, 1), today)
        // Selected Sun 1 Nov: On This Date 1 Nov, Following 7 Days 2-8 Nov (paid Nov 5), 30 days 9 Nov-1 Dec, year 2 Dec-1 Nov 2027.
        assertEquals(CalendarGroupKind.ON_THIS_DATE, groups[0].range.kind)
        assertEquals(listOf(10), groups[1].items.map { it.cycle })
        assertEquals(CycleStatus.PAID, groups[1].items[0].status)
        assertEquals(listOf(11, 12, 13, 14, 15, 16, 17, 18, 19, 20), groups[3].items.map { it.cycle }.take(10))
        assertEquals(listOf(false, false, false, true), groups.map { it.showsTimeLabels })
        val d10 = CalendarRanges.calendarGroups(listOf(rent), day(2026, 12, 10), today)
        assertEquals(listOf(false, true, false, false), d10.map { it.showsTimeLabels })
    }

    @Test
    fun `late income is in Overdue`() {
        val salary = rule(version(at(2026, 1, 10), type = com.homebudget.app.domain.model.TransactionType.INCOME))
        val r = Fx.withPaid(salary, 0..10)
        val overdue = CalendarRanges.calendarGroups(listOf(r), today, today)[0]
        assertEquals(listOf(CycleStatus.LATE), overdue.items.map { it.status })
    }

    @Test
    fun `skipped paused and not owed cycles are not Overdue`() {
        val r = rent.copy(records = mapOf(11 to CycleState.SKIPPED))
        assertTrue(CalendarRanges.calendarGroups(listOf(r), today, today)[0].items.isEmpty())
        val paused = rent.copy(pauses = listOf(PauseFacts(11, null, 0L)))
        assertTrue(CalendarRanges.calendarGroups(listOf(paused), today, today)[0].items.isEmpty())
        // ...but they still show in their range, muted.
        val dec5 = CalendarRanges.itemsOn(listOf(paused), day(2026, 12, 5), today)
        assertEquals(listOf(CycleStatus.PAUSED), dec5.map { it.status })
    }

    @Test
    fun `deleted rule keeps its kept cycles in Overdue and shows nothing after the end`() {
        val deleted = rent.copy(endCycle = 12, records = mapOf(11 to CycleState.KEPT))
        val groups = CalendarRanges.calendarGroups(listOf(deleted), today, today)
        assertEquals(listOf(11), groups[0].items.map { it.cycle })
        assertTrue(groups[0].items[0].ruleDeleted)
        assertTrue(groups.drop(1).all { it.items.isEmpty() })
    }

    @Test
    fun `pre-v7 transactions are Paid rows in date views only`() {
        val legacy = rent.copy(legacyLinked = listOf(LinkedTxn(77, day(2026, 12, 10), 100)))
        val dateView = CalendarRanges.calendarGroups(listOf(legacy), day(2026, 12, 10), today)
        val row = dateView[0].items.single()
        assertNull(row.cycle)
        assertEquals(CycleStatus.PAID, row.status)
        assertEquals(day(2026, 12, 10), row.due)
        val todayView = CalendarRanges.calendarGroups(listOf(legacy), today, today)
        assertTrue(todayView.flatMap { it.items }.none { it.cycle == null })
    }

    @Test
    fun `items are in due order across rules`() {
        val a = Fx.withPaid(rule(version(at(2026, 1, 20)), ruleId = 2), 0..10)
        val groups = CalendarRanges.calendarGroups(listOf(a, rent), today, today)
        // Within One Month (21 Dec-12 Jan): rent Jan 5; rule 2 Dec 20 is in the week group.
        assertEquals(listOf(2L), groups[2].items.map { it.ruleId })
        assertEquals(listOf(1L), groups[3].items.map { it.ruleId })
        assertEquals(setOf(1L, 2L), groups[4].items.map { it.ruleId }.toSet())
        assertEquals(groups[4].items.map { it.due }, groups[4].items.map { it.due }.sorted())
    }

    @Test
    fun `marks equal itemsOn for every day of a month`() {
        val daily = rule(version(at(2026, 12, 20), frequency = Frequency.DAILY, interval = 3), ruleId = 3)
        val legacy = rent.copy(legacyLinked = listOf(LinkedTxn(77, day(2026, 12, 2), 100)))
        val paidDec = Fx.withPaid(rent, 11..11).copy(ruleId = 4)
        val rules = listOf(legacy, daily, paidDec)
        val month = YearMonth.of(2026, 12)
        val marks = CalendarRanges.monthMarks(rules, month, today)
        for (d in 1..31) {
            val date = month.atDay(d)
            val items = CalendarRanges.itemsOn(rules, date, today)
            assertEquals("day $date", items.isNotEmpty(), marks.containsKey(date))
            if (items.isNotEmpty()) assertEquals("day $date", items.size, marks.getValue(date).count)
        }
        assertEquals(DayMark(1, CycleStatus.PAID), marks[day(2026, 12, 2)]) // pre-v7 paid row
        assertEquals(DayMark(2, CycleStatus.OVERDUE), marks[day(2026, 12, 5)]) // rule 4 is paid, rule 1 is not
        assertEquals(DayMark(1, CycleStatus.FORECAST), marks[day(2026, 12, 20)]) // daily rule, not yet due
    }

    // ---- Date badges (0.6.0). One-time shaped rules: a monthly rule whose cycle 0 is the date under test. ----

    private enum class Kind { OVERDUE, LATE, OPEN, FORECAST, PAID, SKIPPED, PAUSED }

    /** A rule with [kind] on [date] (seen on [today]: OVERDUE and LATE need a past date, OPEN and FORECAST a later one). */
    private fun itemOf(kind: Kind, date: LocalDate, id: Long): RuleFacts {
        val base = rule(
            version(
                date.atTime(9, 0),
                billOffsetDays = if (kind == Kind.OPEN) 5 else null,
                type = if (kind == Kind.LATE) TransactionType.INCOME else TransactionType.EXPENSE,
            ),
            ruleId = id,
        )
        return when (kind) {
            Kind.PAID -> Fx.withPaid(base, 0..0)
            Kind.SKIPPED -> base.copy(records = mapOf(0 to CycleState.SKIPPED))
            Kind.PAUSED -> base.copy(pauses = listOf(PauseFacts(0, null, 0L)))
            else -> base
        }
    }

    private fun mark(date: LocalDate, vararg kinds: Kind): DayMark? {
        val rules = kinds.mapIndexed { i, kind -> itemOf(kind, date, i + 1L) }
        return CalendarRanges.monthMarks(rules, YearMonth.from(date), today)[date]
    }

    private val past = day(2026, 12, 5)
    private val soon = day(2026, 12, 15)
    private val later = day(2026, 12, 24)

    @Test
    fun `badge shows the count and the most urgent status (acceptance 3)`() {
        assertEquals(DayMark(3, CycleStatus.OVERDUE), mark(past, Kind.PAID, Kind.OVERDUE, Kind.SKIPPED))
        assertEquals(DayMark(2, CycleStatus.OPEN), mark(soon, Kind.PAID, Kind.OPEN))
        assertEquals(
            DayMark(5, CycleStatus.FORECAST),
            mark(later, Kind.FORECAST, Kind.FORECAST, Kind.FORECAST, Kind.FORECAST, Kind.FORECAST),
        )
        assertEquals(DayMark(2, CycleStatus.PAID), mark(past, Kind.PAID, Kind.PAID))
        assertEquals(DayMark(2, CycleStatus.SKIPPED), mark(past, Kind.PAUSED, Kind.SKIPPED))
        assertEquals(DayMark(1, CycleStatus.PAUSED), mark(past, Kind.PAUSED))
        assertEquals(DayMark(10, CycleStatus.PAID), mark(past, *Array(10) { Kind.PAID }))
    }

    @Test
    fun `late income ranks as Overdue`() {
        assertEquals(DayMark(3, CycleStatus.LATE), mark(past, Kind.PAID, Kind.SKIPPED, Kind.LATE))
        assertEquals(DayMark(2, CycleStatus.OVERDUE), mark(past, Kind.LATE, Kind.OVERDUE))
    }

    @Test
    fun `a date without items has no badge`() {
        assertNull(mark(past))
        val marks = CalendarRanges.monthMarks(listOf(itemOf(Kind.PAID, past, 1)), YearMonth.of(2026, 12), today)
        assertEquals(setOf(past), marks.keys)
    }

    // ---- A deleted rule's history (0.6.0, K1). Rent from Mon 5 Oct 2026, paid 5 Oct and 5 Nov, then deleted. ----

    private val oct5 = day(2026, 10, 5)
    private val nov5 = day(2026, 11, 5)
    private val dec5 = day(2026, 12, 5)
    private val deletedRent = Fx.withPaid(rule(version(at(2026, 10, 5))), 0..1).copy(endCycle = 2)

    private fun marksOf(r: RuleFacts, date: LocalDate) =
        CalendarRanges.monthMarks(listOf(r), YearMonth.from(date), today)[date]

    @Test
    fun `deleted rule keeps its paid dates`() {
        assertEquals(DayMark(1, CycleStatus.PAID), marksOf(deletedRent, oct5))
        assertEquals(DayMark(1, CycleStatus.PAID), marksOf(deletedRent, nov5))
        assertNull(marksOf(deletedRent, dec5))
        val row = CalendarRanges.itemsOn(listOf(deletedRent), oct5, today).single()
        assertTrue(row.ruleDeleted)
        assertNotNull(row.linked)
        val fromOct = CalendarRanges.calendarGroups(listOf(deletedRent), oct5, today)
        assertEquals(listOf(0, 1), fromOct.flatMap { it.items }.map { it.cycle })
    }

    @Test
    fun `deleted rule with a kept cycle shows it until paid, then keeps all three`() {
        val kept = deletedRent.copy(endCycle = 3, records = mapOf(2 to CycleState.KEPT))
        assertEquals(DayMark(1, CycleStatus.PAID), marksOf(kept, oct5))
        assertEquals(DayMark(1, CycleStatus.OVERDUE), marksOf(kept, dec5))
        val paid = Fx.withPaid(kept, 2..2).copy(records = mapOf(2 to CycleState.RECORDED))
        for (date in listOf(oct5, nov5, dec5)) assertEquals(DayMark(1, CycleStatus.PAID), marksOf(paid, date))
    }

    @Test
    fun `deleted rule keeps its skipped dates`() {
        val skipped = deletedRent.copy(endCycle = 3, records = mapOf(2 to CycleState.SKIPPED))
        assertEquals(DayMark(1, CycleStatus.SKIPPED), marksOf(skipped, dec5))
        assertTrue(CalendarRanges.calendarGroups(listOf(skipped), today, today)[0].items.isEmpty())
    }

    @Test
    fun `deleted rule drops a cycle whose entry was deleted`() {
        // Cycle 1 was added once (RECORDED) and its transaction deleted: it must not come back as Overdue.
        val r = deletedRent.copy(linked = deletedRent.linked - 1, records = mapOf(1 to CycleState.RECORDED))
        assertNull(marksOf(r, nov5))
        assertTrue(CalendarRanges.itemsOn(listOf(r), nov5, today).isEmpty())
        assertTrue(CalendarRanges.calendarGroups(listOf(r), today, today)[0].items.isEmpty())
    }

    @Test
    fun `deleted rule keeps a pre-v7 transaction on its own date`() {
        val r = deletedRent.copy(legacyLinked = listOf(LinkedTxn(77, day(2026, 9, 7), 100)))
        assertEquals(DayMark(1, CycleStatus.PAID), marksOf(r, day(2026, 9, 7)))
    }

    @Test
    fun `time labels and view headings`() {
        assertEquals(TimeLabel.HISTORY, CalendarRanges.timeLabel(day(2026, 12, 12), today))
        assertEquals(TimeLabel.TODAY, CalendarRanges.timeLabel(today, today))
        assertEquals(TimeLabel.FORECAST, CalendarRanges.timeLabel(day(2026, 12, 14), today))
        assertEquals(CalendarView.UPCOMING, CalendarRanges.view(today, today))
        assertEquals(CalendarView.HISTORY, CalendarRanges.view(day(2026, 12, 12), today))
        assertEquals(CalendarView.FORECAST, CalendarRanges.view(day(2026, 12, 14), today))
    }

    @Test
    fun `month grid for Sunday-first and Monday-first locales`() {
        val dec = YearMonth.of(2026, 12) // 1 Dec 2026 is a Tuesday
        val sundayFirst = CalendarRanges.monthGrid(dec, DayOfWeek.SUNDAY)
        assertEquals(35, sundayFirst.size)
        assertEquals(listOf(null, null, day(2026, 12, 1)), sundayFirst.take(3))
        assertEquals(day(2026, 12, 31), sundayFirst[32])
        assertNull(sundayFirst[33])
        val mondayFirst = CalendarRanges.monthGrid(dec, DayOfWeek.MONDAY)
        assertEquals(35, mondayFirst.size)
        assertEquals(listOf(null, day(2026, 12, 1)), mondayFirst.take(2))
        assertEquals(day(2026, 12, 31), mondayFirst[31])
        // The 1st sits under Tuesday in both.
        assertEquals(DayOfWeek.TUESDAY, sundayFirst[2]!!.dayOfWeek)
        // A month starting on the first day has no leading blank; 28-day Feb 2027 starts on Monday.
        val feb = CalendarRanges.monthGrid(YearMonth.of(2027, 2), DayOfWeek.MONDAY)
        assertEquals(28, feb.size)
        assertEquals(day(2027, 2, 1), feb.first())
        assertTrue(CalendarRanges.monthGrid(YearMonth.of(2026, 8), DayOfWeek.MONDAY).size % 7 == 0)
        assertNotNull(sundayFirst.firstOrNull { it != null })
        assertFalse(sundayFirst.filterNotNull().isEmpty())
    }

    @Test
    fun `a date skipped ahead stays after the delete`() {
        // Monthly from 5 Jan 2027; February was skipped ahead, then the entry was deleted in January (its end is cycle 1).
        val r = Fx.rule(Fx.version(Fx.at(2027, 1, 5))).copy(endCycle = 1, records = mapOf(1 to CycleState.SKIPPED))
        val today = Fx.day(2027, 1, 2)
        val feb5 = Fx.day(2027, 2, 5)
        assertEquals(CycleStatus.SKIPPED, CalendarRanges.itemsOn(listOf(r), feb5, today).single().status)
        assertEquals(mapOf(feb5 to DayMark(1, CycleStatus.SKIPPED)), CalendarRanges.monthMarks(listOf(r), java.time.YearMonth.of(2027, 2), today))
        assertEquals(false, CalendarRanges.shows(r, 0))
        assertEquals(false, CalendarRanges.shows(r, 2))
    }
}
