package com.homebudget.app.ui.recurring

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarRanges
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.DayMark
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.SnoozeOption
import com.homebudget.app.domain.recurring.VersionFacts
import com.homebudget.app.ui.common.RepeatingName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Locale

/** Texts, ranges, counts, cells and sheet actions of the repeating calendar (row 256, M050-15..20). Made-up data. */
class CalendarModelsTest {
    private val en = Locale.ENGLISH
    private val today = LocalDate.of(2026, 12, 13) // Sunday

    private fun version(
        type: TransactionType = TransactionType.EXPENSE,
        payee: String = "Sample Landlord",
        note: String = "",
        categoryId: Long? = null,
        toAccountId: Long? = null,
        amount: Long? = 15_000_00,
        mode: AmountMode = AmountMode.FIXED,
    ) = VersionFacts(
        startAt = LocalDateTime.of(2026, 11, 10, 9, 0), frequency = Frequency.MONTHLY, type = type, amountMode = mode,
        amount = amount, accountId = 1, toAccountId = toAccountId, categoryId = categoryId, payee = payee, note = note,
    )

    private fun rule() = RuleFacts(ruleId = 1, versions = listOf(version()))

    // ---- headings and range lines (acceptance 1) ----

    @Test
    fun headingsFollowTheView() {
        assertEquals("Upcoming Items", CalendarText.heading(CalendarView.UPCOMING, today, en))
        assertEquals("Today, Sun 13 Dec 2026", CalendarText.headingSubtitle(CalendarView.UPCOMING, today, en))
        val past = LocalDate.of(2026, 12, 10)
        assertEquals("Repeating Items As on Thu, 10 Dec 2026", CalendarText.heading(CalendarView.HISTORY, past, en))
        assertEquals("History view", CalendarText.headingSubtitle(CalendarView.HISTORY, today, en))
        assertEquals("Forecast view", CalendarText.headingSubtitle(CalendarView.FORECAST, today, en))
    }

    @Test
    fun rangeLinesOfTheTodayViewAreTheDesignRanges() {
        val lines = CalendarRanges.ranges(today, today).associate { it.kind to CalendarText.rangeLine(it, today, en) }
        assertEquals("Due before today · oldest first", lines[CalendarGroupKind.OVERDUE])
        assertEquals("Sun 13 – Tue 15 Dec", lines[CalendarGroupKind.COMING_SOON])
        assertEquals("Wed 16 – Sun 20 Dec", lines[CalendarGroupKind.WITHIN_ONE_WEEK])
        assertEquals("Mon 21 Dec – Tue 12 Jan 2027", lines[CalendarGroupKind.WITHIN_ONE_MONTH])
        assertEquals("Wed 13 Jan – Mon 13 Dec 2027", lines[CalendarGroupKind.WITHIN_ONE_YEAR])
    }

    @Test
    fun rangeLinesOfAnotherDateFollowTheSelectedDate() {
        val selected = LocalDate.of(2026, 12, 10)
        val lines = CalendarRanges.ranges(selected, today).associate { it.kind to CalendarText.rangeLine(it, today, en) }
        assertEquals("Thu, 10 Dec 2026", lines[CalendarGroupKind.ON_THIS_DATE])
        assertEquals("Fri 11 – Thu 17 Dec", lines[CalendarGroupKind.FOLLOWING_7_DAYS])
        assertEquals("Fri 18 Dec – Sat 9 Jan 2027", lines[CalendarGroupKind.FOLLOWING_30_DAYS])
        assertEquals("Sun 10 Jan – Fri 10 Dec 2027", lines[CalendarGroupKind.FOLLOWING_YEAR])
        assertFalse(CalendarGroupKind.OVERDUE in lines)
    }

    // ---- counts ----

    @Test
    fun countLabelsSayItems() {
        assertEquals("0 items", CalendarText.itemsLabel(0))
        assertEquals("1 item", CalendarText.itemsLabel(1))
        assertEquals("4 items", CalendarText.itemsLabel(4))
        val group = GroupUi(CalendarGroupKind.COMING_SOON, "Coming Soon", "x", 4, false, emptyList())
        assertEquals("4 items", group.countLabel)
        assertEquals("Nothing in this period.", group.emptyText)
        assertEquals("Nothing on this date.", group.copy(kind = CalendarGroupKind.ON_THIS_DATE).emptyText)
    }

    // ---- status words ----

    @Test
    fun everyStatusHasItsWord() {
        val expected = mapOf(
            CycleStatus.FORECAST to "Forecast", CycleStatus.OPEN to "Open", CycleStatus.OVERDUE to "Overdue",
            CycleStatus.NOT_RECEIVED to "Not received", CycleStatus.LATE to "Late", CycleStatus.PAID to "Paid",
            CycleStatus.RECEIVED to "Received", CycleStatus.SKIPPED to "Skipped", CycleStatus.PAUSED to "Paused",
        )
        assertEquals(CycleStatus.entries.toSet(), expected.keys)
        expected.forEach { (status, word) -> assertEquals(word, CalendarText.statusWord(status)) }
        assertEquals("Expense", CalendarText.typeWord(TransactionType.EXPENSE))
        assertEquals("Transfer", CalendarText.typeWord(TransactionType.TRANSFER))
    }

    // ---- names ----

    @Test
    fun rowTitleFollowsTheSharedSequencePayeeNoteCategoryFallback() {
        val cats = mapOf(7L to Category(7, "Rent", CategoryKind.EXPENSE, "home", 0xFF336699))
        assertEquals("Sample Landlord", CalendarText.rowTitle(version(note = "n"), cats))
        assertEquals("March rent", CalendarText.rowTitle(version(payee = " ", note = "March rent", categoryId = 7), cats))
        assertEquals("Rent", CalendarText.rowTitle(version(payee = " ", categoryId = 7), cats))
        assertEquals(CalendarText.FALLBACK_TITLE, CalendarText.rowTitle(version(payee = ""), cats))
        // A transfer is named by the same sequence: no "Transfer to <account>" step.
        assertEquals(
            "Repeating transaction",
            CalendarText.rowTitle(version(type = TransactionType.TRANSFER, payee = "", toAccountId = 2), cats),
        )
    }

    @Test
    fun sheetHeadingIsPayeeThenNoteThenCategoryThenFallback() {
        val cats = mapOf(7L to Category(7, "Rent", CategoryKind.EXPENSE, "home", 0xFF336699))
        assertEquals("Sample Landlord", CalendarText.sheetTitle(version(note = "n"), cats))
        assertEquals("March rent", CalendarText.sheetTitle(version(payee = "", note = "March rent", categoryId = 7), cats))
        assertEquals("Rent", CalendarText.sheetTitle(version(payee = "", categoryId = 7), cats))
        assertEquals("Repeating transaction", CalendarText.sheetTitle(version(payee = ""), cats))
    }

    @Test
    fun sharedNameFunctionHasOneStepEach() {
        assertEquals("Sample Landlord", RepeatingName.of("  Sample Landlord ", "note", "Rent"))
        assertEquals("note", RepeatingName.of(" ", " note ", "Rent"))
        assertEquals("Rent", RepeatingName.of("", "", " Rent "))
        assertEquals("Repeating transaction", RepeatingName.of(null, null, null))
        assertEquals("Repeating transaction", RepeatingName.of(" ", " ", " "))
    }

    @Test
    fun amountIsFixedEstimateOrVariable() {
        assertEquals(AmountDisplay.Exact(1500000), CalendarText.amountOf(version(), null))
        assertEquals(AmountDisplay.Estimate(450000), CalendarText.amountOf(version(amount = 450000, mode = AmountMode.VARIABLE), null))
        assertEquals(AmountDisplay.Variable, CalendarText.amountOf(version(amount = null, mode = AmountMode.VARIABLE), null))
        // Paying 9,250 against an estimate shows what was paid (acceptance 4 of row 236 keeps the estimate stored).
        assertEquals(AmountDisplay.Exact(925000), CalendarText.amountOf(version(amount = 800000, mode = AmountMode.VARIABLE), 925000))
    }

    @Test
    fun dateLineShowsDueBillAndRepeat() {
        val v = version().copy(billOffsetDays = 5, frequency = Frequency.MONTHLY)
        val line = CalendarText.dateLine(
            due = LocalDate.of(2026, 12, 10), billDate = LocalDate.of(2026, 12, 5), status = CycleStatus.OVERDUE,
            type = TransactionType.EXPENSE, version = v, paidOn = null, today = today, locale = en,
        )
        assertEquals("Due Thu, 10 Dec · Bill Sat, 5 Dec · Every month", line)
        val today13 = CalendarText.dateLine(today, null, CycleStatus.OPEN, TransactionType.EXPENSE, v, null, today, en)
        assertEquals("Due today, Sun 13 Dec · Every month", today13)
        val income = CalendarText.dateLine(LocalDate.of(2026, 12, 15), null, CycleStatus.FORECAST, TransactionType.INCOME, v, null, today, en)
        assertTrue(income.startsWith("Expected Tue, 15 Dec"))
        val paid = CalendarText.dateLine(LocalDate.of(2026, 12, 15), null, CycleStatus.PAID, TransactionType.EXPENSE, v, LocalDate.of(2026, 12, 12), today, en)
        assertEquals("Due Tue, 15 Dec · paid Sat, 12 Dec", paid)
    }

    // ---- day cells: badges, today outlined, selected tinted, TalkBack ----

    @Test
    fun todayStaysMarkedWhenAnotherDateIsSelected() {
        val selected = LocalDate.of(2026, 12, 10)
        val cells = dayCells(YearMonth.of(2026, 12), DayOfWeek.MONDAY, selected, today, emptyMap())
        val c13 = cells.filterNotNull().first { it.date == today }
        val c10 = cells.filterNotNull().first { it.date == selected }
        assertTrue(c13.isToday)
        assertFalse(c13.isSelected)
        assertTrue(c10.isSelected)
        assertFalse(c10.isToday)
        assertEquals("Sunday 13 December, today", CalendarText.dayDescription(c13, en))
        assertEquals("Thursday 10 December, selected", CalendarText.dayDescription(c10, en))
    }

    @Test
    fun gridStartsOnTheLocalesFirstDayAndFillsWholeWeeks() {
        val monday = dayCells(YearMonth.of(2026, 12), DayOfWeek.MONDAY, today, today, emptyMap())
        val sunday = dayCells(YearMonth.of(2026, 12), DayOfWeek.SUNDAY, today, today, emptyMap())
        assertEquals(0, monday.size % 7)
        assertEquals(0, sunday.size % 7)
        assertEquals(1, monday.takeWhile { it == null }.size) // 1 Dec 2026 is a Tuesday
        assertEquals(2, sunday.takeWhile { it == null }.size)
    }

    @Test
    fun aBadgeSitsExactlyOnDatesWithItems() {
        val month = YearMonth.of(2026, 12)
        val marks = CalendarRanges.monthMarks(listOf(rule()), month, today)
        val cells = dayCells(month, DayOfWeek.MONDAY, today, today, marks).filterNotNull()
        assertEquals(listOf(LocalDate.of(2026, 12, 10)), cells.filter { it.mark != null }.map { it.date })
        assertEquals(31, cells.size)
        assertEquals(
            "Thursday 10 December, 1 repeating item, overdue",
            CalendarText.dayDescription(cells.first { it.mark != null }, en),
        )
    }

    @Test
    fun talkBackNamesTheNumberAndTheMostUrgentStatus() {
        val monday = LocalDate.of(2026, 5, 4)
        fun said(mark: DayMark, isToday: Boolean = false, isSelected: Boolean = false) =
            CalendarText.dayDescription(DayCell(monday, isToday, isSelected, mark), en)
        assertEquals("Monday 4 May, 3 repeating items, includes overdue items", said(DayMark(3, CycleStatus.OVERDUE)))
        assertEquals(
            "Monday 4 May, today, selected, 12 repeating items, includes not received items",
            said(DayMark(12, CycleStatus.NOT_RECEIVED), isToday = true, isSelected = true),
        )
        assertEquals("Monday 4 May, 1 repeating item, paused", said(DayMark(1, CycleStatus.PAUSED)))
        for (status in CycleStatus.entries) {
            val word = CalendarText.statusWord(status).lowercase()
            assertEquals("Monday 4 May, 2 repeating items, includes $word items", said(DayMark(2, status)))
        }
    }

    @Test
    fun theBadgeShowsNinePlusAboveNine() {
        assertEquals("1", CalendarText.badgeText(1))
        assertEquals("9", CalendarText.badgeText(9))
        assertEquals("9+", CalendarText.badgeText(10))
        assertEquals("9+", CalendarText.badgeText(31))
    }

    @Test
    fun theKeyNamesTheSixStatusesWithoutSnoozed() {
        assertEquals(
            listOf("Forecast", "Open", "Overdue", "Paid", "Skipped", "Paused"),
            CalendarText.KEY_STATUSES.map(CalendarText::statusWord),
        )
    }

    @Test
    fun snoozeWords() {
        assertEquals(listOf("Tomorrow", "In 3 days", "Next week"), SnoozeOption.entries.map(CalendarText::snoozeWord))
        assertEquals("Reminds again Thu, 24 Dec", CalendarText.remindsAgain(LocalDate.of(2026, 12, 24), today, en))
    }

    // ---- sheet actions (D3.4, D3.11) ----

    private val nov = YearMonth.of(2026, 11)

    private fun actions(
        status: CycleStatus,
        closed: Boolean = false,
        canRecord: Boolean = true,
        deleted: Boolean = false,
        linked: Boolean = false,
    ) = sheetActions(status, closed, canRecord, deleted, linked, nov, en)

    @Test
    fun aRecordedCycleCannotBeSkippedButCanBeRaisedAgain() {
        val a = sheetActions(CycleStatus.OVERDUE, false, true, false, false, nov, en, cycleRecorded = true)
        assertFalse(a.skip)
        assertEquals(RaiseKind.RAISE, a.raise)
        assertTrue(a.raiseEnabled)
        assertTrue(a.edit)
    }

    @Test
    fun outstandingCycleOffersRaiseAndSkip() {
        for (s in listOf(CycleStatus.OPEN, CycleStatus.OVERDUE, CycleStatus.FORECAST, CycleStatus.NOT_RECEIVED, CycleStatus.LATE)) {
            val a = actions(s)
            assertEquals(RaiseKind.RAISE, a.raise)
            assertEquals("Raise transaction", a.raise.label)
            assertTrue(a.raiseEnabled)
            assertTrue(a.skip)
            assertFalse(a.undoSkip)
            assertTrue(a.edit)
            assertNull(a.closedText)
        }
    }

    @Test
    fun closedMonthOffersOnlyAddToCurrentMonth() {
        val a = actions(CycleStatus.OVERDUE, closed = true)
        assertEquals(RaiseKind.ADD_TO_CURRENT_MONTH, a.raise)
        assertEquals("Add to current month", a.raise.label)
        assertEquals("November 2026 is closed. Reopen the month to make changes.", a.closedText)
        // Nothing offers the due month itself: the only add action of the sheet is the one above.
        assertEquals(setOf(RaiseKind.ADD_TO_CURRENT_MONTH), setOf(a.raise))
    }

    @Test
    fun skippedPaidAndPausedCycles() {
        assertTrue(actions(CycleStatus.SKIPPED).undoSkip)
        assertEquals(RaiseKind.NONE, actions(CycleStatus.SKIPPED).raise)
        assertTrue(actions(CycleStatus.SKIPPED, closed = true).undoSkip)
        assertTrue(actions(CycleStatus.PAID, linked = true).openTransaction)
        assertFalse(actions(CycleStatus.PAID, linked = false).openTransaction)
        val paused = actions(CycleStatus.PAUSED)
        assertEquals(RaiseKind.NONE, paused.raise)
        assertFalse(paused.skip)
        assertEquals("Paused. Resume the repeating transaction to raise it.", paused.pausedText)
        assertTrue(paused.edit)
    }

    @Test
    fun reviewerOnSharedCannotRaiseAndSeesTheExistingText() {
        val a = actions(CycleStatus.OVERDUE, canRecord = false)
        assertFalse(a.raiseEnabled)
        assertEquals("Only the Family Admin can record shared repeating payments.", a.reviewerText)
    }

    @Test
    fun deletedRuleCannotBeEditedButItsKeptCycleCanBeRaised() {
        val a = actions(CycleStatus.OVERDUE, deleted = true)
        assertFalse(a.edit)
        assertEquals(RaiseKind.RAISE, a.raise)
        assertFalse(a.skip)
    }

    @Test
    fun deletedRuleOffersSkipOnlyForAKeptCycleAndNeverUndoSkip() {
        val kept = sheetActions(CycleStatus.OVERDUE, false, true, true, false, nov, en, cycleKept = true)
        assertTrue(kept.skip)
        assertFalse(kept.edit)
        val skipped = actions(CycleStatus.SKIPPED, deleted = true)
        assertFalse(skipped.undoSkip)
        assertFalse(skipped.skip)
        assertFalse(skipped.edit)
        val paid = actions(CycleStatus.PAID, deleted = true, linked = true)
        assertTrue(paid.openTransaction)
        assertFalse(paid.edit)
    }

    @Test
    fun sheetKeyRoundTrips() {
        assertEquals(12L to 3, RecurringCalendarViewModel.parseSheetKey("12:3"))
        assertNull(RecurringCalendarViewModel.parseSheetKey(null))
        assertNull(RecurringCalendarViewModel.parseSheetKey("x"))
    }
}
