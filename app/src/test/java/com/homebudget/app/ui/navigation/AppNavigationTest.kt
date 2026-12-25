package com.homebudget.app.ui.navigation

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.HomeBudgetApp
import com.homebudget.app.MainActivity
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The bottom bar and the ways to Accounts, Shopping list and Stock (A5), in the real app: its own activity, navigation
 * and storage, on a new installation. The account form that + opens is covered by AppSmokeTest on a device: a text
 * field inside a dialog window never goes idle here.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = HomeBudgetApp::class, qualifiers = "w400dp-h2000dp")
class AppNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    /** The app's own background work and crash handler must not reach other test classes. */
    @After
    fun leaveNothingRunning() {
        ApplicationProvider.getApplicationContext<HomeBudgetApp>().appScope.cancel()
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val back = hasContentDescription("Back")
    private val accountsPage = hasContentDescription("Add account")

    private fun await(matcher: SemanticsMatcher) = compose.waitUntil(30_000) {
        compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
    }

    private fun tap(matcher: SemanticsMatcher) {
        await(matcher)
        val node = compose.onNode(matcher)
        if (hasAnyAncestor(hasScrollAction()).matches(node.fetchSemanticsNode())) node.performScrollTo()
        node.performClick()
    }

    /** Two taps before the screen can follow the first one. */
    private fun tapTwiceAtOnce(matcher: SemanticsMatcher) {
        await(matcher)
        val click = compose.onNode(matcher).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { click(); click() }
        compose.waitForIdle()
    }

    private fun tab(label: String) = hasText(label) and isTab
    private fun row(title: String) = hasText(title) and hasClickAction() and !isTab

    private fun openTab(label: String) {
        tap(tab(label))
        await(tab(label) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    private fun assertOnTab(label: String) {
        await(tab(label))
        compose.onNode(tab(label)).assertIsSelected()
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertNoBottomBar() = assertEquals(0, compose.onAllNodes(isTab).fetchSemanticsNodes().size)

    @Test
    fun theAppOpensOnTheDashboardWithFiveTabsInOrder() {
        assertOnTab("Dashboard")
        await(row("Total balance"))
        val labels = compose.onAllNodes(isTab).fetchSemanticsNodes()
            .sortedBy { it.positionInRoot.x }
            .map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text } }
        assertEquals(listOf("Dashboard", "Transactions", "Reports", "Household", "Settings"), labels)
    }

    @Test
    fun householdIsHighlightedAndOpensTheShoppingListWithStockOff() {
        openTab("Household")
        assertOnTab("Household")
        compose.onNode(row("Stock")).assertDoesNotExist()
        tap(row("Shopping list"))
        await(hasText("Household shopping items"))
        assertNoBottomBar()
        tap(back)
        assertOnTab("Household")
    }

    @Test
    fun accountsOpensFromSettingsAndBackReturnsThere() {
        openTab("Settings")
        tap(row("Accounts"))
        await(accountsPage)
        assertNoBottomBar()
        tap(back)
        assertOnTab("Settings")

        tap(row("Accounts"))
        await(accountsPage)
        systemBack()
        assertOnTab("Settings")
    }

    @Test
    fun accountsOpensFromTheDashboardAndBackReturnsThere() {
        tap(row("Total balance"))
        await(accountsPage)
        assertNoBottomBar()
        tap(back)
        assertOnTab("Dashboard")

        tap(row("Total balance"))
        await(accountsPage)
        systemBack()
        assertOnTab("Dashboard")
    }

    @Test
    fun twoQuickBacksFromAccountsStayOnTheDashboard() {
        tap(row("Total balance"))
        await(accountsPage)
        tapTwiceAtOnce(back)
        assertOnTab("Dashboard")
        await(row("Total balance"))
    }

    @Test
    fun twoQuickTapsOpenTheShoppingListOnce() {
        openTab("Household")
        tapTwiceAtOnce(row("Shopping list"))
        await(hasText("Household shopping items"))
        tap(back)
        assertOnTab("Household")
    }

    @Test
    fun aVisitToAccountsLeavesNothingBehindOnTheTabs() {
        tap(row("Total balance"))
        await(accountsPage)
        tap(back)
        openTab("Settings")
        await(row("Accounts"))
        openTab("Dashboard")
        await(row("Total balance"))
        compose.onNode(accountsPage).assertDoesNotExist()
    }

    @Test
    fun aSectionOfAccountsGoesBackToAccountsAndThenToSettings() {
        openTab("Settings")
        tap(row("Accounts"))
        tap(hasContentDescription("Bank Accounts", substring = true))
        await(hasText("Bank Accounts") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        tap(back)
        await(hasContentDescription("Bank Accounts", substring = true))
        tap(back)
        assertOnTab("Settings")
    }

    @Test
    fun turningStockOffFromTheStockListReturnsToHousehold() {
        openTab("Settings")
        tap(row("Household stock"))
        tap(stockSwitch)
        await(stockSwitch and hasStateOn)
        tap(back)

        openTab("Household")
        tap(row("Stock"))
        await(hasText("Household inventory"))
        tap(row("Track stock settings"))
        tap(stockSwitch and hasStateOn)

        assertOnTab("Household")
        await(hasText("Shopping list remains available even when stock tracking is disabled."))
        compose.onNode(row("Stock")).assertDoesNotExist()
    }

    private val stockSwitch = hasText("Household stock") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
    private val hasStateOn = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "on")

    companion object {
        private var handler: Thread.UncaughtExceptionHandler? = null

        @BeforeClass
        @JvmStatic
        fun keepHandler() {
            handler = Thread.getDefaultUncaughtExceptionHandler()
        }
    }
}
