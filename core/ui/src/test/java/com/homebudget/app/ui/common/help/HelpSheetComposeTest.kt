package com.homebudget.app.ui.common.help

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HelpSheetComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun show(id: String, enabled: Set<HelpCategory>? = null) {
        compose.setContent {
            AppTheme {
                if (enabled == null) {
                    HelpIcon(id)
                } else {
                    CompositionLocalProvider(LocalEnabledHelpCategories provides enabled) { HelpIcon(id) }
                }
            }
        }
    }

    @Test
    fun iconHasTopicLabelAndOpensAndClosesTheSheet() {
        show(HelpIds.REPEATING_WHEN_DUE)
        compose.onNodeWithContentDescription("Help: When due").assertIsDisplayed()
        compose.onNodeWithTag("helpSheetTitle").assertDoesNotExist()

        compose.onNodeWithContentDescription("Help: When due").performClick()
        compose.onNodeWithTag("helpSheetTitle").assertIsDisplayed()
        compose.onNodeWithText("When due").assertIsDisplayed()

        compose.onNodeWithTag("helpSheetClose").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("helpSheetTitle").assertDoesNotExist()
    }

    @Test
    fun unknownIdShowsNothing() {
        show("nope.nothing")
        compose.onNodeWithContentDescription("Help: nope.nothing").assertDoesNotExist()
    }

    @Test
    fun hiddenWhenItsCategoryIsOff() {
        show(HelpIds.SETTINGS_PRIVATE_MODE, enabled = HelpCategory.entries.toSet() - HelpCategory.PRIVACY)
        compose.onNodeWithContentDescription("Help: Private mode").assertDoesNotExist()
    }

    @Test
    fun shownWhenItsCategoryIsOn() {
        show(HelpIds.SETTINGS_PRIVATE_MODE, enabled = setOf(HelpCategory.PRIVACY))
        compose.onNodeWithContentDescription("Help: Private mode").assertIsDisplayed()
    }

    @Test
    fun otherCategoriesStillShowWhenOneIsOff() {
        show(HelpIds.CARD_BALANCE_DATE, enabled = HelpCategory.entries.toSet() - HelpCategory.PRIVACY)
        compose.onNodeWithContentDescription("Help: Balance date").assertIsDisplayed()
    }
}
