package com.homebudget.app.ui.common.help

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The status labels help shows each status as its pill and one line; other topics stay plain text. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class StatusHelpComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun open(id: String, label: String) {
        compose.setContent { AppTheme { HelpIcon(id) } }
        compose.onNodeWithContentDescription("Help: $label").performClick()
    }

    private fun textsOf(tag: String): List<String> =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    @Test
    fun eachStatusAndSnoozedHasItsPillAndLineAsOneItem() {
        open(HelpIds.CALENDAR_STATUS, "Status labels")
        val rows = listOf(
            "Forecast" to "not due yet",
            "Open" to "the bill date or due date has come, and it isn't paid",
            "Overdue" to "past its due date and not paid",
            "Paid" to "an entry was saved for it",
            "Skipped" to "you skipped this date",
            "Paused" to "inside a pause, nothing is owed",
            "Received" to "income that has been saved",
            "Not received" to "income due now",
            "Late" to "income past its due date and not received",
            "Snoozed" to "you'll be reminded again. The status doesn't change.",
        )
        var above = Float.NEGATIVE_INFINITY
        for ((word, line) in rows) {
            val row = compose.onNodeWithTag("helpStatusRow_$word").performScrollTo()
            row.assertIsDisplayed()
            // The merged row: the pill's word, then the line.
            assertEquals(listOf(word, line), textsOf("helpStatusRow_$word"))
            val top = row.fetchSemanticsNode().boundsInRoot.top
            assertTrue("$word is out of order", top > above)
            above = top
        }
    }

    @Test
    fun anotherTopicStaysPlainText() {
        open(HelpIds.REPEATING_WHEN_DUE, "When due")
        compose.onNodeWithTag("helpSheetBody").assertIsDisplayed()
        assertEquals(1, textsOf("helpSheetBody").size)
        compose.onNodeWithTag("helpStatusRow_Open").assertDoesNotExist()
    }
}
