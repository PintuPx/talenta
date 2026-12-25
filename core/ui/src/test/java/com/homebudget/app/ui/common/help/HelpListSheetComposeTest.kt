package com.homebudget.app.ui.common.help

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The search field of the Help list. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class HelpListSheetComposeTest {
    @get:Rule val compose = createComposeRule()

    private var closed = 0

    private fun show(content: @Composable () -> Unit = { HelpListSheet(onDismiss = { closed++ }) }) =
        compose.setContent { AppTheme { content() } }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun type(text: String) = node("helpSearch").performTextReplacement(text)

    private fun top(tag: String) = node(tag).getUnclippedBoundsInRoot().top

    @Test
    fun withoutTextTheListIsAsBefore() {
        show()
        node("helpSheetTitle").assertTextEquals("Help")
        node("helpSearch").assertIsDisplayed().assertTextContains("Search help")
        listOf("transactions", "reports", "household", "settings").forEach { node("helpGroup_$it").assertIsDisplayed() }
        node("helpSearchClear").assertDoesNotExist()
        node("helpNoResults").assertTextEquals("")
    }

    @Test
    fun onlySpacesKeepTheList() {
        show()
        type("   ")
        node("helpGroup_transactions").assertExists()
        node("helpNoResults").assertTextEquals("")
    }

    @Test
    fun resultsFollowTheTextWithTitleMatchesFirst() {
        show()
        node("helpSearch").performTextInput("refu")
        node("helpTopic_expense.refund").assertIsDisplayed()
        node("helpSearch").performTextInput("nd")
        node("helpGroup_transactions").assertDoesNotExist()
        assertTrue(top("helpTopic_expense.record_refund") < top("helpTopic_expense.refund"))
        // Only its text has the word.
        assertTrue(top("helpTopic_expense.refund") < top("helpTopic_expense.record"))
    }

    @Test
    fun capitalsAndTheOrderOfWordsMakeNoDifference() {
        show()
        listOf("PAY card", "card  pay").forEach {
            type(it)
            node("helpTopic_accounts.pay_card").assertIsDisplayed()
        }
    }

    @Test
    fun noMatchSaysSoAndClearReturnsToTheOpenLevel() {
        show()
        node("helpGroup_settings").performClick()
        node("helpSheetTitle").assertTextEquals("Settings")
        type("zzz")
        node("helpNoResults").assertIsDisplayed().assertTextEquals("No results")
        // The search covers all of Help, not the open group.
        node("helpSheetTitle").assertTextEquals("Help")
        node("helpSheetBack").assertDoesNotExist()

        node("helpSearchClear").performClick()
        node("helpNoResults").assertTextEquals("")
        node("helpSheetTitle").assertTextEquals("Settings")
        node("helpGroup_settings.financial_setup").assertExists()
        node("helpSheetBack").assertExists()
    }

    @Test
    fun backFromAResultKeepsTheText() {
        show()
        type("refund")
        node("helpTopic_expense.record_refund").performClick()
        node("helpSheetTitle").assertTextEquals("Record a refund")
        node("helpSearch").assertDoesNotExist()
        node("helpSheetBack").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("refund")
        node("helpTopic_expense.record_refund").assertExists()
    }

    @Test
    fun closeClosesHelpFromTheResults() {
        show()
        type("refund")
        node("helpSheetClose").performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun textAndResultsSurviveRotation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AppTheme { HelpListSheet(onDismiss = {}) } }
        type("refund")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNode(hasSetTextAction()).assertTextContains("refund")
        node("helpTopic_expense.record_refund").assertExists()
    }

    @Test
    fun aTopicOfASwitchedOffCategoryIsFound() {
        show { CompositionLocalProvider(LocalEnabledHelpCategories provides emptySet()) { HelpListSheet(onDismiss = {}) } }
        type("private mode")
        node("helpTopic_settings.private_mode").assertIsDisplayed()
    }

    @Test
    fun aResultIsOneButtonWithItsTitleAndPlace() {
        show()
        type("pay a credit card")
        compose.onAllNodesWithTag("helpTopic_accounts.pay_card").assertCountEquals(1)
        node("helpTopic_accounts.pay_card")
            .assertTextContains("Pay a credit card")
            .assertTextContains("Settings › Financial setup › Accounts")
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Clear search").assertHasClickAction()
    }

    @Test
    fun theFieldStaysInPlaceWhenTheResultsChange() {
        show()
        type("refund")
        val withResults = top("helpSearch")
        type("zzz")
        assertEquals(withResults, top("helpSearch"))
    }

    @Test
    @Config(fontScale = 2f)
    fun everythingIsReachableAtTheLargestFont() {
        var scale = 0f
        show { scale = LocalDensity.current.fontScale; HelpListSheet(onDismiss = {}) }
        compose.runOnIdle { assertEquals(2f, scale) }
        type("pay a credit card")
        listOf("helpSearch", "helpSearchClear", "helpTopic_accounts.pay_card", "helpSheetClose").forEach { node(it).assertIsDisplayed() }
        type("zzz")
        node("helpNoResults").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun aLongArticleOpensWithBackAndCloseInView() {
        show()
        type("set up accounts")
        node("helpTopic_accounts.set_up").performClick()
        node("helpSheetTitle").assertTextEquals("Set up accounts and payment methods")
        node("helpSheetBack").assertIsDisplayed()
        node("helpSheetClose").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun onItsSideTheResultsAreInViewAndTheListKeepsClose() {
        show()
        node("helpSheetClose").assertIsDisplayed()
        type("refund")
        node("helpTopic_expense.record_refund").assertIsDisplayed()
        node("helpSheetClose").performScrollTo().assertIsDisplayed()
    }

    /** About what an open keyboard leaves of a phone on its side: too little for title, field, matches and Close at once. */
    @Test
    @Config(qualifiers = "w640dp-h200dp-land")
    fun withVeryLittleHeightTheResultsCanStillBeReached() {
        show()
        type("refund")
        node("helpTopic_expense.record_refund").performScrollTo().assertIsDisplayed()
        node("helpSheetClose").performScrollTo().assertIsDisplayed()
        node("helpSearch").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun noResultsIsANewTextInTheSameLiveRegion() {
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        show()
        val before = node("helpNoResults").assert(polite).assertTextEquals("").fetchSemanticsNode().id
        type("refund")
        node("helpNoResults").assert(polite).assertTextEquals("")
        type("zzz")
        val after = node("helpNoResults").assert(polite).assertTextEquals("No results").fetchSemanticsNode().id
        assertEquals(before, after)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun backFromAResultKeepsThePlaceInTheResultsAndNewTextStartsAtTheTop() {
        show()
        type("account")
        node("helpTopic_accounts.set_up").assertIsDisplayed()
        node("helpTopic_settings.backup_and_data").performScrollTo().performClick()
        node("helpSheetBack").performClick()
        node("helpTopic_settings.backup_and_data").assertIsDisplayed()
        node("helpTopic_accounts.set_up").assertIsNotDisplayed()

        type("accounts")
        node("helpTopic_accounts.set_up").assertIsDisplayed()
    }
}
