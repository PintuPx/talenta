package com.homebudget.app.ui

import android.view.View
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.ItemSheet
import com.homebudget.app.ui.common.ItemSheetState
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Where the + − × ÷ row sits: under the focused amount field, or above a docked keyboard. A docked keyboard is
 * made by giving the view its bottom inset; without one the keyboard counts as floating. Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class OperatorRowPlacementComposeTest {

    @get:Rule val compose = createComposeRule()

    private lateinit var view: View

    private val cash = Account(1, "Cash", AccountType.CASH)
    private val veg = Category(10, "Vegetables", CategoryKind.EXPENSE, "groceries", 0xFF2E7D32)

    private fun form(lines: List<EditLineState> = emptyList()) = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(cash), allCategories = listOf(veg),
        currencySymbol = "R", amountText = "500", lines = lines,
    )

    private fun show(initial: EditFormState = form()) {
        val h = mutableStateOf(initial)
        compose.setContent {
            view = LocalView.current
            HarnessForm(get = { h.value }, set = { h.value = it })
        }
    }

    private fun keyboard(bottomPx: Int) {
        compose.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottomPx))
                .setVisible(WindowInsetsCompat.Type.ime(), bottomPx > 0)
                .build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        compose.waitForIdle()
    }

    private fun tag(tag: String) = compose.onNodeWithTag(tag)
    private fun SemanticsNodeInteraction.bounds() = fetchSemanticsNode().boundsInRoot
    private fun plus() = compose.onNodeWithContentDescription("plus")
    private fun assertOneSetOfKeys() = compose.onAllNodesWithContentDescription("plus").assertCountEquals(1)

    @Test
    fun withAFloatingKeyboardTheRowSitsBetweenTheAmountAndTheNextField() {
        show()
        tag("amount").performClick()

        assertOneSetOfKeys()
        tag("operatorRowUnderField").assertExists()
        val row = tag("operatorRowUnderField").bounds()
        assertTrue(row.top >= tag("amount").bounds().bottom)
        assertTrue(row.bottom <= tag("category").bounds().top)
        tag("save").assertExists()
    }

    @Test
    fun aLinesRowSitsInsideItsLine() {
        show(form(lines = listOf(EditLineState(uid = "u1", amountText = "200"), EditLineState(uid = "u2", amountText = "300"))))
        tag("line2Amount").performScrollTo().performClick()

        assertOneSetOfKeys()
        val row = tag("operatorRowUnderField").bounds()
        val line = tag("line2").bounds()
        assertTrue(row.top >= tag("line2Amount").bounds().bottom)
        assertTrue(row.top >= line.top && row.bottom <= line.bottom)
        assertTrue(row.bottom <= tag("line2Group").bounds().top)
    }

    @Test
    fun withADockedKeyboardInPortraitTheRowIsAtTheBottomAndSaveStays() {
        show()
        tag("amount").performClick()
        keyboard(600)

        assertOneSetOfKeys()
        tag("operatorRowUnderField").assertDoesNotExist()
        tag("save").assertExists()
        assertTrue(plus().bounds().top >= tag("actionBar").bounds().bottom)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun withADockedKeyboardInLandscapeSaveIsHiddenUntilTheKeyboardCloses() {
        show()
        tag("amount").performClick()
        tag("save").assertExists() // floating keyboard: Save stays
        keyboard(300)

        assertOneSetOfKeys()
        tag("operatorRowUnderField").assertDoesNotExist()
        tag("save").assertDoesNotExist()
        assertTrue(plus().bounds().top >= tag("amount").bounds().bottom)

        keyboard(0)
        tag("save").assertExists()
        // Closing the keyboard ends amount typing, as before: no row is left behind.
        plus().assertDoesNotExist()
    }

    @Test
    fun theItemSheetPutsTheRowUnderTheFocusedField() {
        compose.setContent {
            AppTheme {
                ItemSheet(
                    title = "Item · line 1", initial = ItemSheetState.forLine("200", null, null, 2), currencySymbol = "R",
                    readOnly = false, onDismiss = {}, onDone = {},
                )
            }
        }
        tag("itemSheetRate").performClick()

        assertOneSetOfKeys()
        val row = tag("operatorRowUnderField").bounds()
        assertTrue(row.top >= tag("itemSheetRate").bounds().bottom)
        assertTrue(row.bottom <= tag("itemSheetAmount").bounds().top)
    }
}
