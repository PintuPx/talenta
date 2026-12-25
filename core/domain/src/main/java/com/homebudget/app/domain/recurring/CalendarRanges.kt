package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.TransactionType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * Groups, rows and date badges of the repeating calendar (D3.12, row 256, Q12, Q14, Q17; § 2.4). Pure; nothing here
 * writes (row 256 acc. 4). 0.5.0 Batch A: signatures by A0.3, bodies by A2.3.
 *
 * 0.6.0: a deleted rule keeps only its history here: cycles with a transaction (Paid or Received), skipped cycles,
 * pre-v7 transactions and kept unpaid cycles. Its other cycles are never listed or counted.
 */
object CalendarRanges {
    /**
     * The groups' inclusive ranges for [selected] (§ 2.4; `plusYears(1)` clamps 29 Feb). selected == today:
     * Overdue (before today), Coming Soon [t, t+2], Within One Week [t+3, t+7], Within One Month [t+8, t+30],
     * Within One Year [t+31, t.plusYears(1)]. Another date d: On This Date [d, d], Following 7 Days [d+1, d+7],
     * Following 30 Days [d+8, d+30], Following Year [d+31, d.plusYears(1)].
     */
    fun ranges(selected: LocalDate, today: LocalDate): List<CalendarRange> {
        val d = selected
        return if (selected == today) {
            listOf(
                CalendarRange(CalendarGroupKind.OVERDUE, null, d.minusDays(1)),
                CalendarRange(CalendarGroupKind.COMING_SOON, d, d.plusDays(2)),
                CalendarRange(CalendarGroupKind.WITHIN_ONE_WEEK, d.plusDays(3), d.plusDays(7)),
                CalendarRange(CalendarGroupKind.WITHIN_ONE_MONTH, d.plusDays(8), d.plusDays(30)),
                CalendarRange(CalendarGroupKind.WITHIN_ONE_YEAR, d.plusDays(31), d.plusYears(1)),
            )
        } else {
            listOf(
                CalendarRange(CalendarGroupKind.ON_THIS_DATE, d, d),
                CalendarRange(CalendarGroupKind.FOLLOWING_7_DAYS, d.plusDays(1), d.plusDays(7)),
                CalendarRange(CalendarGroupKind.FOLLOWING_30_DAYS, d.plusDays(8), d.plusDays(30)),
                CalendarRange(CalendarGroupKind.FOLLOWING_YEAR, d.plusDays(31), d.plusYears(1)),
            )
        }
    }

    /**
     * The groups for [selected], in [ranges] order, each with every cycle due in its range with any status
     * (Overdue: only outstanding cycles due before today, Late income included). Pre-v7 transactions (Q14) appear
     * as Paid rows on their own date in date views only.
     */
    fun calendarGroups(rules: List<RuleFacts>, selected: LocalDate, today: LocalDate): List<CalendarGroup> {
        val dateView = selected != today
        return ranges(selected, today).map { range ->
            val items = ArrayList<CalendarItem>()
            val from = range.from
            if (range.kind == CalendarGroupKind.OVERDUE || from == null) {
                for (rule in rules) {
                    for (n in CycleSchedule.cyclesUpTo(rule, range.to)) {
                        if (!shows(rule, n)) continue
                        val item = cycleItem(rule, n, today)
                        if (item.status.isOutstanding) items += item
                    }
                }
            } else {
                for (rule in rules) {
                    for (n in listedBetween(rule, from, range.to)) items += cycleItem(rule, n, today)
                    if (dateView) {
                        for (t in rule.legacyLinked) {
                            if (!t.date.isBefore(from) && !t.date.isAfter(range.to)) items += legacyItem(rule, t)
                        }
                    }
                }
            }
            CalendarGroup(
                range = range,
                items = items.sortedWith(ORDER),
                showsTimeLabels = dateView && from != null && !today.isBefore(from) && !today.isAfter(range.to),
            )
        }
    }

    /** The On This Date list of [date]: every item due that day, with any status, plus pre-v7 rows dated that day. */
    fun itemsOn(rules: List<RuleFacts>, date: LocalDate, today: LocalDate): List<CalendarItem> =
        itemsBetween(rules, date, date, today).sortedWith(ORDER)

    /**
     * Badges of [month], one calculation per date for the count, its colour and TalkBack: a date is a key exactly when
     * [itemsOn] is not empty, and the count is the size of that list. Each rule's cycles are walked once for the month.
     */
    fun monthMarks(rules: List<RuleFacts>, month: YearMonth, today: LocalDate): Map<LocalDate, DayMark> =
        itemsBetween(rules, month.atDay(1), month.atEndOfMonth(), today)
            .groupBy { it.due }
            .toSortedMap()
            .mapValues { (_, items) -> DayMark(items.size, items.map { it.status }.minBy(URGENCY::indexOf)) }

    /** Time label of a row due on [due] (Q12): HISTORY before [today], TODAY on it, FORECAST after. */
    fun timeLabel(due: LocalDate, today: LocalDate): TimeLabel = when {
        due.isBefore(today) -> TimeLabel.HISTORY
        due == today -> TimeLabel.TODAY
        else -> TimeLabel.FORECAST
    }

    /** Heading kind: UPCOMING when [selected] == [today], HISTORY before, FORECAST after (Q12). */
    fun view(selected: LocalDate, today: LocalDate): CalendarView = when {
        selected == today -> CalendarView.UPCOMING
        selected.isBefore(today) -> CalendarView.HISTORY
        else -> CalendarView.FORECAST
    }

    /**
     * Cells of the month grid, week rows starting on [firstDayOfWeek] (the locale's, row 256): null for the blank
     * cells before the 1st and after the last day, so the size is a multiple of 7.
     */
    fun monthGrid(month: YearMonth, firstDayOfWeek: DayOfWeek): List<LocalDate?> {
        val leading = (month.atDay(1).dayOfWeek.value - firstDayOfWeek.value + 7) % 7
        val cells = ArrayList<LocalDate?>()
        repeat(leading) { cells += null }
        for (day in 1..month.lengthOfMonth()) cells += month.atDay(day)
        while (cells.size % 7 != 0) cells += null
        return cells
    }

    private val ORDER: Comparator<CalendarItem> =
        compareBy<CalendarItem> { it.due }.thenBy { it.ruleId }.thenBy { it.cycle ?: -1 }

    /** Most urgent first. The two words of one rank (expense, income) keep a fixed order, so [DayMark.top] is stable. */
    private val URGENCY = listOf(
        CycleStatus.OVERDUE,
        CycleStatus.LATE,
        CycleStatus.OPEN,
        CycleStatus.NOT_RECEIVED,
        CycleStatus.FORECAST,
        CycleStatus.PAID,
        CycleStatus.RECEIVED,
        CycleStatus.SKIPPED,
        CycleStatus.PAUSED,
    )

    /** Every listed cycle and pre-v7 transaction dated [from]..[to], in no particular order. */
    private fun itemsBetween(rules: List<RuleFacts>, from: LocalDate, to: LocalDate, today: LocalDate): List<CalendarItem> {
        val items = ArrayList<CalendarItem>()
        for (rule in rules) {
            for (n in listedBetween(rule, from, to)) items += cycleItem(rule, n, today)
            for (t in rule.legacyLinked) {
                if (!t.date.isBefore(from) && !t.date.isAfter(to)) items += legacyItem(rule, t)
            }
        }
        return items
    }

    /**
     * Whether cycle [n] shows in the calendar and has details. A live rule shows every existing cycle; a deleted rule only
     * those with a transaction, skipped (also ones skipped ahead, past the end the delete set) or kept. A RECORDED cycle
     * whose entry was deleted would otherwise stay Overdue for ever.
     */
    fun shows(rule: RuleFacts, n: Int): Boolean {
        if (!rule.deleted) return CycleSchedule.exists(rule, n)
        if (rule.records[n] == CycleState.SKIPPED) return n >= rule.trackedFrom
        return CycleSchedule.exists(rule, n) && (rule.linked.containsKey(n) || rule.records[n] == CycleState.KEPT)
    }

    /** The cycles that show, due [from]..[to]. A deleted rule's come from its own records, not from its schedule. */
    private fun listedBetween(rule: RuleFacts, from: LocalDate, to: LocalDate): List<Int> {
        if (!rule.deleted) return CycleSchedule.cyclesDueBetween(rule, from, to)
        return (rule.records.keys + rule.linked.keys)
            .filter { shows(rule, it) && CycleSchedule.due(rule, it) in from..to }
            .sorted()
    }

    private fun cycleItem(rule: RuleFacts, n: Int, today: LocalDate) = CalendarItem(
        ruleId = rule.ruleId,
        cycle = n,
        due = CycleSchedule.due(rule, n),
        billDate = CycleSchedule.billDate(rule, n),
        status = CycleStatusRules.cycleStatus(rule, n, today),
        version = CycleSchedule.versionFor(rule, n),
        mode = rule.mode,
        linked = rule.linked[n],
        ruleDeleted = rule.deleted,
    )

    private fun legacyItem(rule: RuleFacts, t: LinkedTxn): CalendarItem {
        val first = rule.versions.first()
        return CalendarItem(
            ruleId = rule.ruleId,
            cycle = null,
            due = t.date,
            billDate = null,
            status = if (first.type == TransactionType.INCOME) CycleStatus.RECEIVED else CycleStatus.PAID,
            version = first,
            mode = rule.mode,
            linked = t,
            ruleDeleted = rule.deleted,
        )
    }
}
