package com.homebudget.app.ui.recurring

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.DayMark
import com.homebudget.app.domain.recurring.SnoozeOption
import com.homebudget.app.ui.common.of
import com.homebudget.app.ui.common.statusIcon
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.theme.DarkStatusColors
import com.homebudget.app.ui.theme.LightStatusColors
import com.homebudget.app.ui.theme.LocalFinanceColors
import com.homebudget.app.ui.theme.StatusColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** Badges, the key, status pills, Snoozed and Snooze of the calendar, and the contrast of the status colours. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measuring
class CalendarStatusComposeTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 13)

    private fun day(n: Int) = LocalDate.of(2026, 12, n)

    /** Acceptance 3: the count and the most urgent status of each combination, as the month rules give them. */
    private val marks = mapOf(
        day(1) to DayMark(3, CycleStatus.OVERDUE), // Paid + Overdue + Skipped
        day(2) to DayMark(2, CycleStatus.OPEN), // Open + Paid
        day(3) to DayMark(5, CycleStatus.FORECAST),
        day(4) to DayMark(2, CycleStatus.PAID),
        day(5) to DayMark(2, CycleStatus.SKIPPED), // Skipped + Paused
        day(6) to DayMark(10, CycleStatus.PAID),
        day(7) to DayMark(1, CycleStatus.LATE),
        today to DayMark(31, CycleStatus.OVERDUE),
    )

    private fun state(selected: LocalDate = today, groups: List<GroupUi> = emptyList(), sheet: CycleSheetUi? = null) =
        CalendarUiState(
            phase = CalendarPhase.READY, today = today, selected = selected, month = YearMonth.of(2026, 12),
            view = if (selected == today) CalendarView.UPCOMING else CalendarView.HISTORY,
            marks = marks, groups = groups, sheet = sheet,
        )

    private fun show(state: () -> CalendarUiState, dark: Boolean = false, fontScale: Float = 1f, actions: CalendarActions = CalendarActions()) {
        compose.setContent {
            AppTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    RepeatingCalendarContent(state(), actions, DayOfWeek.MONDAY)
                }
            }
        }
    }

    private fun badgeOf(date: LocalDate): String? =
        compose.onNodeWithTag("day_$date").fetchSemanticsNode().config.getOrNull(DayBadgeKey)

    // ---- badges ----

    @Test
    fun eachDateShowsItsBadgeAndADateWithoutItemsShowsNone() {
        show({ state() })
        assertEquals("OVERDUE:3", badgeOf(day(1)))
        assertEquals("OPEN:2", badgeOf(day(2)))
        assertEquals("FORECAST:5", badgeOf(day(3)))
        assertEquals("PAID:2", badgeOf(day(4)))
        assertEquals("SKIPPED:2", badgeOf(day(5)))
        assertEquals("PAID:9+", badgeOf(day(6)))
        assertEquals("LATE:1", badgeOf(day(7)))
        assertNull(badgeOf(day(8)))
        compose.onNodeWithTag("day_${day(6)}").assertContentDescriptionEquals(
            "Sunday 6 December, 10 repeating items, includes paid items",
        )
        // Other months' days are blank.
        compose.onNodeWithTag("day_2026-11-30").assertDoesNotExist()
        compose.onNodeWithTag("day_2027-01-01").assertDoesNotExist()
    }

    @Test
    fun eachStatusHasItsColourAndLateRanksAsOverdue() {
        for (c in listOf(LightStatusColors, DarkStatusColors)) {
            assertEquals(c.overdue, c.of(CycleStatus.OVERDUE))
            assertEquals(c.overdue, c.of(CycleStatus.LATE))
            assertEquals(c.open, c.of(CycleStatus.OPEN))
            assertEquals(c.open, c.of(CycleStatus.NOT_RECEIVED))
            assertEquals(c.forecast, c.of(CycleStatus.FORECAST))
            assertEquals(c.paid, c.of(CycleStatus.PAID))
            assertEquals(c.paid, c.of(CycleStatus.RECEIVED))
            assertEquals(c.skipped, c.of(CycleStatus.SKIPPED))
            assertEquals(c.paused, c.of(CycleStatus.PAUSED))
        }
    }

    private fun checkSelectedAndToday(dark: Boolean, fontScale: Float) {
        var selected by mutableStateOf(today)
        show({ state(selected) }, dark, fontScale)
        for (date in listOf(today, day(1))) {
            compose.runOnIdle { selected = date }
            compose.waitForIdle()
            for (cell in listOf(today, day(1), day(6))) {
                compose.onNodeWithTag("day_$cell").assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            assertEquals("OVERDUE:9+", badgeOf(today))
            val chosen = compose.onNodeWithTag("day_$date").fetchSemanticsNode()
            assertEquals(true, chosen.config[SemanticsProperties.Selected])
        }
        compose.onNodeWithTag("day_$today").assertContentDescriptionEquals(
            "Sunday 13 December, today, 31 repeating items, includes overdue items",
        )
    }

    @Test
    fun selectedAndTodayInTheLightTheme() = checkSelectedAndToday(dark = false, fontScale = 1f)

    @Test
    fun selectedAndTodayInTheDarkTheme() = checkSelectedAndToday(dark = true, fontScale = 1f)

    @Test
    fun selectedAndTodayAtTheLargestFont() = checkSelectedAndToday(dark = false, fontScale = 2f)

    // ---- the key ----

    private fun keyNode(status: CycleStatus) = compose.onNodeWithTag("key_$status").assertIsDisplayed().fetchSemanticsNode()

    @Test
    fun theKeyNamesTheSixStatusesOnOneLine() {
        show({ state() })
        val tops = CalendarText.KEY_STATUSES.map { keyNode(it).boundsInRoot.top }
        assertEquals(6, tops.size)
        assertEquals(1, tops.toSet().size)
    }

    @Test
    fun atTheLargestFontTheKeyWrapsWithoutCuttingAWord() {
        show({ state() }, fontScale = 2f)
        val key = compose.onNodeWithTag("calendarKey").getUnclippedBoundsInRoot()
        for (status in CalendarText.KEY_STATUSES) {
            val results = mutableListOf<TextLayoutResult>()
            keyNode(status).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            assertEquals("$status stays on one line", 1, results.single().lineCount)
            // Not hasVisualOverflow: this result is laid out again in the whole row's width, so that is true for every
            // word shorter than the row.
            val word = results.single()
            assertEquals("$status is whole", CalendarText.statusWord(status), word.layoutInput.text.text)
            assertFalse("$status is not shortened", word.isLineEllipsized(0))
            assertTrue("$status fits its box", word.getLineRight(0) - word.getLineLeft(0) <= word.size.width)
            val entry = compose.onNodeWithTag("key_$status").getUnclippedBoundsInRoot()
            assertTrue("$status is inside the key", entry.left >= key.left && entry.right <= key.right)
            assertTrue("$status is inside the key", entry.top >= key.top && entry.bottom <= key.bottom)
        }
    }

    // ---- contrast ----

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }

    private fun checkContrast(colors: StatusColors, dark: Boolean) {
        lateinit var scheme: ColorScheme
        var finance = emptyList<Color>()
        compose.setContent {
            AppTheme(darkTheme = dark) {
                scheme = MaterialTheme.colorScheme
                val f = LocalFinanceColors.current
                finance = listOf(f.income, f.expense, f.warning)
            }
        }
        compose.waitForIdle()
        // The screen, the selected day and the details sheet.
        val backgrounds = listOf(scheme.surface, scheme.primaryContainer, scheme.surfaceContainerLow)
        val all = CalendarText.KEY_STATUSES.map { it to colors.of(it) }
        for ((status, c) in all) {
            assertTrue("$status text ${contrast(c.onFill, c.fill)}", contrast(c.onFill, c.fill) >= 4.5f)
            for (background in backgrounds) {
                assertTrue("$status ring ${contrast(c.outline, background)}", contrast(c.outline, background) >= 3f)
            }
            for (used in finance) assertNotEquals("$status has its own colour", used, c.fill)
        }
        assertEquals("six different colours", 6, all.map { it.second.fill }.toSet().size)
    }

    @Test
    fun statusColoursMeetContrastInTheLightTheme() = checkContrast(LightStatusColors, dark = false)

    @Test
    fun statusColoursMeetContrastInTheDarkTheme() = checkContrast(DarkStatusColors, dark = true)

    // ---- pills, Snoozed and Snooze ----

    private fun row(key: String, status: CycleStatus, snoozed: Boolean, type: TransactionType = TransactionType.EXPENSE) = ItemRow(
        key = key, ruleId = 1, cycle = 1, transactionId = null, due = day(10), title = "Sample $key", iconKey = null,
        colorArgb = null, type = type, status = status, amount = AmountDisplay.Exact(1_500_000),
        dateLine = "Due Thu, 10 Dec · Every month", timeLabel = null, snoozed = snoozed,
    )

    private fun group(vararg rows: ItemRow) = GroupUi(
        CalendarGroupKind.OVERDUE, "Overdue", "range", rows.size, true, rows.toList(),
    )

    private fun wordsOf(tag: String): List<String> =
        compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    @Test
    fun snoozedShowsBesideTheStatusOfARow() {
        val rows = group(
            row("a", CycleStatus.OVERDUE, snoozed = true),
            row("b", CycleStatus.FORECAST, snoozed = true),
            row("c", CycleStatus.LATE, snoozed = false, type = TransactionType.INCOME),
        )
        show({ state(groups = listOf(rows)) })
        assertTrue(wordsOf("row_a").containsAll(listOf("Overdue", "Snoozed")))
        assertTrue(wordsOf("row_b").containsAll(listOf("Forecast", "Snoozed")))
        assertTrue("Late" in wordsOf("row_c"))
        assertFalse("Snoozed" in wordsOf("row_c"))
    }

    @Test
    fun onlyPausedUsesThePauseIconAndEveryRankHasItsOwnIcon() {
        val pause = statusIcon(CycleStatus.PAUSED)
        for (status in CycleStatus.entries - CycleStatus.PAUSED) assertNotEquals(pause, statusIcon(status))
        assertEquals(6, CycleStatus.entries.map(::statusIcon).toSet().size)
    }

    private fun sheet(snoozed: Boolean, options: List<SnoozeOption>) = CycleSheetUi(
        ruleId = 1, cycle = 1, title = "Sample Landlord", status = CycleStatus.OPEN, rows = emptyList(),
        transactionId = null,
        actions = sheetActions(CycleStatus.OPEN, false, true, false, false, YearMonth.of(2026, 12)),
        snoozeOptions = options, remindsAgain = if (snoozed) "Reminds again Thu, 24 Dec" else null,
    )

    @Test
    fun theDetailsOfferTheGivenSnoozeTimesAndShowTheWaitingOne() {
        val chosen = mutableListOf<SnoozeOption>()
        val actions = CalendarActions(
            sheet = CycleSheetActions({}, { _, _ -> }, { _, _ -> }, { _, _ -> }, {}, {}) { _, _, option -> chosen += option },
        )
        show({ state(sheet = sheet(true, SnoozeOption.entries)) }, actions = actions)
        compose.onNodeWithTag("cycleSheetSnoozed").assertIsDisplayed()
        compose.onNodeWithTag("cycleSheetRemindsAgain").assertIsDisplayed()
        compose.onNodeWithText("Snooze").assertExists()
        for (option in SnoozeOption.entries) {
            compose.onNodeWithTag("sheetSnooze_$option").assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(SnoozeOption.entries.toList(), chosen)
    }

    @Test
    fun withoutChoicesNoSnoozeButtonShows() {
        show({ state(sheet = sheet(false, emptyList())) })
        compose.onNodeWithTag("cycleSheetStatus").assertIsDisplayed()
        compose.onNodeWithTag("cycleSheetSnoozed").assertDoesNotExist()
        for (option in SnoozeOption.entries) compose.onNodeWithTag("sheetSnooze_$option").assertDoesNotExist()
        compose.onNodeWithTag("sheetSnoozeCaption").assertDoesNotExist()
    }
}
