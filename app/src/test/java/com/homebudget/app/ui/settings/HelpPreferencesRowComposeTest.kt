package com.homebudget.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpSelection
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HelpPreferencesRowComposeTest {
    @get:Rule val compose = createComposeRule()

    private var current: Set<HelpCategory> = HelpSelection.ALL
    private var allTaps = 0

    /** The row driven by real selection rules, like the screen does through the repository. */
    private fun show(initial: Set<HelpCategory> = HelpSelection.ALL) {
        current = initial
        allTaps = 0
        compose.setContent {
            var enabled by remember { mutableStateOf(initial) }
            AppTheme {
                HelpPreferencesRow(
                    enabled = enabled,
                    onToggleCategory = { enabled = HelpSelection.toggle(enabled, it); current = enabled },
                    onToggleAll = { allTaps++; enabled = HelpSelection.toggleAll(enabled); current = enabled },
                )
            }
        }
    }

    private fun masterIs(state: ToggleableState) =
        compose.onNodeWithTag("helpMasterCheckbox").assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, state))

    @Test
    fun collapsedByDefaultWithCountAndSummary() {
        show()
        compose.onNodeWithTag("helpCategory_FIELDS").assertDoesNotExist()
        compose.onNodeWithTag("helpCount", useUnmergedTree = true).assertTextEquals("5/5")
        compose.onNodeWithTag("helpSummary", useUnmergedTree = true).assertTextEquals("All categories enabled")
        masterIs(ToggleableState.On)
    }

    @Test
    fun checkboxTapDoesNotExpand() {
        show()
        compose.onNodeWithTag("helpMasterCheckbox").performClick()
        compose.onNodeWithTag("helpCategory_FIELDS").assertDoesNotExist()
        assertEquals(emptySet<HelpCategory>(), current)
        masterIs(ToggleableState.Off)
        compose.onNodeWithTag("helpSummary", useUnmergedTree = true).assertTextEquals("No categories selected")
    }

    @Test
    fun chevronTapExpandsWithoutChangingSelection() {
        show(setOf(HelpCategory.FIELDS))
        compose.onNodeWithContentDescription("Show help categories").performClick()
        compose.onNodeWithTag("helpCategory_FIELDS").assertExists()
        compose.onNodeWithContentDescription("Hide help categories").assertExists()
        assertEquals(setOf(HelpCategory.FIELDS), current)
        compose.onNodeWithContentDescription("Hide help categories").performClick()
        compose.onNodeWithTag("helpCategory_FIELDS").assertDoesNotExist()
        assertEquals(setOf(HelpCategory.FIELDS), current)
    }

    @Test
    fun headerTapExpands() {
        show()
        compose.onNodeWithTag("helpHeader").performClick()
        compose.onNodeWithTag("helpCategory_PRIVACY").assertExists()
        assertEquals(0, allTaps)
    }

    @Test
    fun categoryTapTogglesOnlyThatCategoryAndKeepsExpanded() {
        show()
        compose.onNodeWithContentDescription("Show help categories").performClick()
        compose.onNodeWithTag("helpCategory_STATUSES").performClick()
        assertEquals(HelpSelection.ALL - HelpCategory.STATUSES, current)
        compose.onNodeWithTag("helpCategory_STATUSES").assertExists()
        compose.onNodeWithTag("helpCount", useUnmergedTree = true).assertTextEquals("4/5")
        compose.onNodeWithTag("helpSummary", useUnmergedTree = true)
            .assertTextEquals("Financial concepts, Processes and workflows, Fields and options, Privacy and permissions")
        masterIs(ToggleableState.Indeterminate)
    }

    @Test
    fun masterStateAtZeroPartialAndAll() {
        show(emptySet())
        masterIs(ToggleableState.Off)
        compose.onNodeWithTag("helpCount", useUnmergedTree = true).assertTextEquals("0/5")
    }

    @Test
    fun partialIsIndeterminateAndMasterTapSelectsAllThenClears() {
        show(setOf(HelpCategory.FIELDS, HelpCategory.PRIVACY))
        masterIs(ToggleableState.Indeterminate)
        compose.onNodeWithTag("helpSummary", useUnmergedTree = true).assertTextEquals("Fields and options, Privacy and permissions")
        compose.onNodeWithTag("helpMasterCheckbox").performClick()
        assertEquals(HelpSelection.ALL, current)
        masterIs(ToggleableState.On)
        compose.onNodeWithTag("helpMasterCheckbox").performClick()
        assertEquals(emptySet<HelpCategory>(), current)
        assertEquals(2, allTaps)
    }
}
