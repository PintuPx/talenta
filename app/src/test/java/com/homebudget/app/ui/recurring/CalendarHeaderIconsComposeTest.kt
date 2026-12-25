package com.homebudget.app.ui.recurring

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** Every header icon of the repeating calendar stays in its place while the person moves between dates. Made-up dates. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class CalendarHeaderIconsComposeTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 13)

    /** Today, a past date, a past month and a future month, then today again. */
    private val visits = listOf(
        today, LocalDate.of(2026, 12, 10), LocalDate.of(2026, 9, 5), LocalDate.of(2027, 2, 20), today,
    )

    private val icons: Map<String, SemanticsMatcher> = mapOf(
        "Back" to hasContentDescription("Back"),
        "Today" to hasTestTag("calendarToday"),
        "Calendar" to hasTestTag("calendarMonthIcon"),
        "Help" to SemanticsMatcher("help icon") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Help") } == true
        },
        "Previous month" to hasContentDescription("Previous month"),
        "Next month" to hasContentDescription("Next month"),
    )

    private fun state(selected: LocalDate): CalendarUiState {
        val view = if (selected == today) CalendarView.UPCOMING else CalendarView.HISTORY
        return CalendarUiState(
            phase = CalendarPhase.READY, today = today, selected = selected, month = YearMonth.from(selected), view = view,
            heading = CalendarText.heading(view, selected, Locale.ENGLISH),
            headingSubtitle = CalendarText.headingSubtitle(view, today, Locale.ENGLISH),
        )
    }

    private fun visitAll(fontScale: Float) {
        var shown by mutableStateOf(state(visits.first()))
        compose.setContent {
            AppTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    RepeatingCalendarContent(shown, CalendarActions(), DayOfWeek.MONDAY)
                }
            }
        }
        var first: Map<String, Rect>? = null
        for (date in visits) {
            compose.runOnIdle { shown = state(date) }
            compose.waitForIdle()
            val places = icons.mapValues { (_, icon) ->
                compose.onNode(icon).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            }
            val expected = first ?: places.also { first = it }
            assertEquals("header icons on $date", expected, places)
        }
    }

    @Test
    fun everyHeaderIconStaysOnTodayAPastDateAPastMonthAndAFutureMonth() = visitAll(fontScale = 1f)

    @Test
    fun everyHeaderIconStaysAtTheLargestFont() = visitAll(fontScale = 2f)
}
