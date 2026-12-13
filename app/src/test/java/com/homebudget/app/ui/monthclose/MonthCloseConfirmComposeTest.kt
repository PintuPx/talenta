package com.homebudget.app.ui.monthclose

import android.os.Looper
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.money.MoneyFormatter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MonthCloseConfirmComposeTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var fx: MonthCloseFixture
    private val fmt = MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY)

    @Before
    fun setUp() {
        fx = MonthCloseFixture(tmp.root)
        runBlocking { fx.seedOctober() }
    }

    @After
    fun tearDown() = fx.close()

    private fun isClosed() = runBlocking { fx.monthLocks.isClosed(fx.october) }

    /** Lets the main looper run (coroutines resume on it) while waiting for a background write. */
    private fun settled(condition: () -> Boolean): Boolean {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        return condition()
    }

    private val vm by lazy { fx.viewModel() }

    private fun showScreen() = compose.setContent { MonthCloseScreen(viewModel = vm) }

    private fun assertSummaryDialog() {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextSafe("3 entries").isNotEmpty()
        }
        compose.onNodeWithText("Close October 2026?").assertExists()
        compose.onNodeWithText("Income: ${fmt.format(50_000)}", substring = true).assertExists()
        compose.onNodeWithText("Spent: ${fmt.format(1_734)}", substring = true).assertExists()
        compose.onNodeWithText("Net: ${fmt.formatSigned(48_266)}", substring = true).assertExists()
        compose.onNodeWithText("Nobody can change it while it's closed. Reopen the month to make changes.").assertExists()
        compose.onNodeWithText("Close month").assertExists()
        compose.onNodeWithText("Cancel").assertExists()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextSafe(text: String) =
        this.onAllNodesWithText(text, substring = true).fetchSemanticsNodes()

    @Test
    fun closeNowAsksFirstAndCancelChangesNothing() {
        showScreen()
        compose.onNodeWithText("Close now").performClick()
        assertSummaryDialog()
        assertFalse(isClosed())

        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Close October 2026?").assertDoesNotExist()
        compose.waitForIdle()
        assertFalse(isClosed())
    }

    @Test
    fun confirmingClosesTheMonth() {
        showScreen()
        compose.onNodeWithText("Close now").performClick()
        assertSummaryDialog()

        compose.onNodeWithText("Close month").performClick()
        compose.waitUntil(5_000) { settled { vm.state.value.closed } }
        assertTrue(isClosed())
        assertTrue(isClosed())
    }

    @Test
    fun reopenAsksFirst() {
        runBlocking { fx.monthLocks.close(fx.october) }
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextSafe("Reopen month").isNotEmpty() }
        compose.onNodeWithText("Reopen month").performClick()
        compose.onNodeWithText("Reopen October 2026?").assertExists()
        compose.onNodeWithText("Its entries can be changed again.").assertExists()
        assertTrue(isClosed())

        compose.onNodeWithText("Reopen").performClick()
        compose.waitUntil(5_000) { settled { !vm.state.value.closed } }
        assertFalse(isClosed())
    }

    @Test
    fun homeBannerCloseNowOpensTheSameDialog() {
        compose.setContent { MonthCloseReminderBanner(onOpen = {}, viewModel = vm) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextSafe("Close now").isNotEmpty() }
        compose.onNodeWithText("Close now").performClick()
        assertSummaryDialog()
        assertFalse(isClosed())

        compose.onNodeWithText("Close month").performClick()
        compose.waitUntil(5_000) { settled { vm.state.value.closed } }
        assertTrue(isClosed())
    }
}
