package com.homebudget.app.ui.recurring

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.DotKind
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** The calendar screen's states, headings, status words, help action and sheet (M050-15..20). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class RepeatingCalendarComposeTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 13)
    private val tenth = LocalDate.of(2026, 12, 10)

    private fun row(
        key: String,
        title: String,
        status: CycleStatus,
        amount: AmountDisplay = AmountDisplay.Exact(1_500_000),
        due: LocalDate = tenth,
        cycle: Int? = 1,
        type: TransactionType = TransactionType.EXPENSE,
    ) = ItemRow(
        key = key, ruleId = 1, cycle = cycle, transactionId = null, due = due, title = title, iconKey = null,
        colorArgb = null, type = type, status = status, amount = amount, dateLine = "Due Thu, 10 Dec · Every month",
        timeLabel = null,
    )

    private fun group(kind: CalendarGroupKind, expanded: Boolean, vararg rows: ItemRow) = GroupUi(
        kind = kind, title = kind.title, rangeLine = "range", itemCount = rows.size, expanded = expanded, rows = rows.toList(),
    )

    private fun ready(
        groups: List<GroupUi>,
        selected: LocalDate = today,
        sheet: CycleSheetUi? = null,
    ): CalendarUiState {
        val view = if (selected == today) CalendarView.UPCOMING else CalendarView.HISTORY
        return CalendarUiState(
            phase = CalendarPhase.READY, today = today, selected = selected, month = YearMonth.of(2026, 12), view = view,
            heading = CalendarText.heading(view, selected, java.util.Locale.ENGLISH),
            headingSubtitle = CalendarText.headingSubtitle(view, today, java.util.Locale.ENGLISH),
            dots = mapOf(tenth to DotKind.ITEMS), itemCounts = mapOf(tenth to 1), groups = groups, sheet = sheet,
        )
    }

    private fun show(state: CalendarUiState, actions: CalendarActions = CalendarActions(), fontScale: Float = 1f) {
        compose.setContent {
            AppTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    RepeatingCalendarContent(state, actions, DayOfWeek.MONDAY)
                }
            }
        }
    }

    private val sampleGroups = listOf(
        group(
            CalendarGroupKind.OVERDUE, true,
            row("1:1", "Sample Landlord", CycleStatus.OVERDUE),
            row("2:0", "Sample Gym", CycleStatus.PAUSED),
        ),
        group(CalendarGroupKind.COMING_SOON, false, row("3:0", "Sample Water", CycleStatus.FORECAST, AmountDisplay.Variable)),
    )

    @Test
    fun headingsGroupsCountsAndStatusWordsShow() {
        show(ready(sampleGroups))
        compose.onNodeWithTag("calendarHeading").assertIsDisplayed()
        compose.onNodeWithText("Upcoming Items").assertIsDisplayed()
        compose.onNodeWithText("Today, Sun 13 Dec 2026").assertIsDisplayed()
        // Overdue is open, so its rows and their status words are there; Coming Soon is collapsed.
        assertTextOf("group_OVERDUE", "Overdue", "2 items")
        assertTextOf("group_COMING_SOON", "Coming Soon", "1 item")
        assertTextOf("row_1:1", "Sample Landlord", "Overdue")
        assertTextOf("row_2:0", "Sample Gym", "Paused")
        compose.onNodeWithTag("row_3:0").assertDoesNotExist()
    }

    /** The words of the merged node tagged [tag] include every one of [words]. */
    private fun assertTextOf(tag: String, vararg words: String) {
        val node = compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
        val texts = node.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text }
        for (w in words) assertTrue("$tag shows $w in $texts", texts.any { it.contains(w) })
    }

    @Test
    fun tappingAGroupAsksToToggleIt() {
        var toggled: CalendarGroupKind? = null
        show(ready(sampleGroups), CalendarActions(onToggleGroup = { toggled = it }))
        compose.onNodeWithTag("group_COMING_SOON").performClick()
        assertEquals(CalendarGroupKind.COMING_SOON, toggled)
    }

    @Test
    fun dateViewHeadingAndTodayStaysMarkedWhileAnotherDateIsSelected() {
        show(ready(listOf(group(CalendarGroupKind.ON_THIS_DATE, true)), selected = tenth))
        compose.onNodeWithText("Repeating Items As on Thu, 10 Dec 2026").assertIsDisplayed()
        compose.onNodeWithText("History view").assertIsDisplayed()
        compose.onNodeWithText("Nothing on this date.").assertIsDisplayed()
        compose.onNodeWithTag("day_2026-12-13").assertContentDescriptionEquals("Sunday 13 December, today")
        compose.onNodeWithTag("day_2026-12-10").assertContentDescriptionEquals("Thursday 10 December, selected, 1 item")
    }

    @Test
    fun tappingADayAsksToSelectIt() {
        var picked: LocalDate? = null
        show(ready(sampleGroups), CalendarActions(onSelectDate = { picked = it }))
        compose.onNodeWithTag("day_2026-12-10").performClick()
        assertEquals(tenth, picked)
    }

    @Test
    fun todayActionIsDimmedOnTodayAndWorksOnAnotherDate() {
        show(ready(sampleGroups))
        compose.onNodeWithTag("calendarToday").assertIsNotEnabled()
    }

    @Test
    fun todayActionReturnsToToday() {
        var called = false
        show(ready(sampleGroups, selected = tenth), CalendarActions(onToday = { called = true }))
        compose.onNodeWithTag("calendarToday").performClick()
        assertTrue(called)
    }

    @Test
    fun loadingKeepsTheCalendarDrawn() {
        show(CalendarUiState(phase = CalendarPhase.LOADING, today = today, selected = today, month = YearMonth.of(2026, 12)))
        compose.onNodeWithTag("calendarLoading").assertIsDisplayed()
        compose.onNodeWithText("December 2026").assertIsDisplayed()
    }

    @Test
    fun errorOffersTryAgain() {
        var retried = false
        show(
            CalendarUiState(phase = CalendarPhase.ERROR, today = today, selected = today, month = YearMonth.of(2026, 12)),
            CalendarActions(onRetry = { retried = true }),
        )
        compose.onNodeWithText("Couldn't load repeating transactions.").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        assertTrue(retried)
    }

    @Test
    fun emptyStateOffersAdd() {
        var added = false
        show(
            CalendarUiState(phase = CalendarPhase.EMPTY, today = today, selected = today, month = YearMonth.of(2026, 12)),
            CalendarActions(onAdd = { added = true }),
        )
        compose.onNodeWithText("Nothing repeats yet").assertIsDisplayed()
        compose.onNodeWithTag("calendarEmptyAdd").performClick()
        assertTrue(added)
    }

    @Test
    fun addButtonOpensNewTransaction() {
        var added = false
        show(ready(sampleGroups), CalendarActions(onAdd = { added = true }))
        compose.onNodeWithTag("calendarAdd").performClick()
        assertTrue(added)
    }

    @Test
    fun emptyGroupSaysNothingInThisPeriod() {
        show(ready(listOf(group(CalendarGroupKind.WITHIN_ONE_WEEK, true))))
        compose.onNodeWithText("Nothing in this period.").assertIsDisplayed()
    }

    // ---- help (A13.2) ----

    @Test
    fun oneHelpActionOpensTheStatusLabels() {
        show(ready(sampleGroups))
        compose.onNodeWithContentDescription("Help: Status labels").assertIsDisplayed().performClick()
        compose.onNodeWithTag("helpSheetTitle").assertIsDisplayed()
        val body = compose.onNodeWithTag("helpSheetBody")
        for (word in listOf("Forecast", "Open", "Overdue", "Paid", "Skipped", "Paused")) {
            body.assertTextContainsWord(word)
        }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTextContainsWord(word: String) {
        val texts = fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertTrue("help text lists $word", texts.contains(word))
    }

    // ---- sizes ----

    @Test
    fun dayCellsAndRowsAreAtLeast48dp() {
        show(ready(sampleGroups))
        compose.onNodeWithTag("day_2026-12-10").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("calendarPreviousMonth").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("calendarNextMonth").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("calendarToday").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("group_OVERDUE").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("row_1:1").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun largestFontKeepsCellsAndRowsReadable() {
        show(ready(sampleGroups), fontScale = 2f)
        compose.onNodeWithTag("day_2026-12-10").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("group_OVERDUE").assertHeightIsAtLeast(48.dp)
        assertTextOf("row_1:1", "Sample Landlord", "Overdue")
    }

    // ---- cycle sheet ----

    private fun sheet(status: CycleStatus, closed: Boolean = false, canRecord: Boolean = true, linked: Boolean = false) = CycleSheetUi(
        ruleId = 1, cycle = 1, title = "Sample Landlord", status = status,
        rows = listOf(SheetRow("Due", text = "Thu, 5 Nov 2026"), SheetRow("Amount", amount = AmountDisplay.Exact(1_500_000))),
        transactionId = if (linked) 9L else null,
        actions = sheetActions(status, closed, canRecord, false, linked, YearMonth.of(2026, 11), java.util.Locale.ENGLISH),
    )

    @Test
    fun outstandingSheetOffersRaiseSkipAndEdit() {
        val raised = mutableListOf<Pair<Long, Int>>()
        val skipped = mutableListOf<Pair<Long, Int>>()
        var edited = 0L
        val sheetActions = CycleSheetActions(
            onDismiss = {}, onRaise = { r, c -> raised += r to c }, onSkip = { r, c -> skipped += r to c },
            onUndoSkip = { _, _ -> }, onOpenTransaction = {}, onEditRule = { edited = it },
        )
        show(ready(sampleGroups, sheet = sheet(CycleStatus.OVERDUE)), CalendarActions(sheet = sheetActions))
        compose.onNodeWithTag("cycleSheetTitle").assertIsDisplayed()
        compose.onNodeWithText("Raise transaction").assertIsDisplayed().performClick()
        compose.onNodeWithTag("sheetSkip").performClick()
        compose.onNodeWithTag("sheetEdit").performClick()
        assertEquals(listOf(1L to 1), raised)
        assertEquals(listOf(1L to 1), skipped)
        assertEquals(1L, edited)
        compose.onNodeWithTag("sheetUndoSkip").assertDoesNotExist()
        compose.onNodeWithTag("sheetOpen").assertDoesNotExist()
    }

    @Test
    fun closedMonthSheetOffersOnlyAddToCurrentMonth() {
        show(ready(sampleGroups, sheet = sheet(CycleStatus.OVERDUE, closed = true)))
        compose.onNodeWithText("November 2026 is closed. Reopen the month to make changes.").assertIsDisplayed()
        compose.onNodeWithText("Add to current month").assertIsDisplayed()
        compose.onNodeWithText("Raise transaction").assertDoesNotExist()
        compose.onNodeWithText("Add to due month").assertDoesNotExist()
    }

    @Test
    fun skippedSheetOffersUndoSkip() {
        show(ready(sampleGroups, sheet = sheet(CycleStatus.SKIPPED)))
        compose.onNodeWithTag("sheetUndoSkip").assertIsDisplayed()
        compose.onNodeWithTag("sheetRaise").assertDoesNotExist()
    }

    @Test
    fun paidSheetOpensTheTransaction() {
        var opened = 0L
        val a = CycleSheetActions({}, { _, _ -> }, { _, _ -> }, { _, _ -> }, { opened = it }, {})
        show(ready(sampleGroups, sheet = sheet(CycleStatus.PAID, linked = true)), CalendarActions(sheet = a))
        compose.onNodeWithTag("sheetOpen").performClick()
        assertEquals(9L, opened)
    }

    @Test
    fun pausedSheetOnlyExplainsAndOffersEdit() {
        show(ready(sampleGroups, sheet = sheet(CycleStatus.PAUSED)))
        compose.onNodeWithText("Paused. Resume the repeating transaction to raise it.").assertIsDisplayed()
        compose.onNodeWithTag("sheetRaise").assertDoesNotExist()
        compose.onNodeWithTag("sheetSkip").assertDoesNotExist()
        compose.onNodeWithTag("sheetEdit").assertIsDisplayed()
    }

    @Test
    fun reviewerSeesTheExistingTextAndCannotRaise() {
        show(ready(sampleGroups, sheet = sheet(CycleStatus.OVERDUE, canRecord = false)))
        compose.onNodeWithText("Only the Family Admin can record shared repeating payments.").assertIsDisplayed()
        compose.onNodeWithTag("sheetRaise").assertIsNotEnabled()
    }
}
