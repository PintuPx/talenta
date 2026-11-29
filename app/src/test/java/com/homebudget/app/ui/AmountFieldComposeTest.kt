package com.homebudget.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.rememberAmountInputController
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose test of the shared amount field and its operator row, run on the JVM via Robolectric. */
@RunWith(AndroidJUnit4::class)
class AmountFieldComposeTest {

    @get:Rule val compose = createComposeRule()

    private var text = ""
    private var commits = 0

    private fun show(initial: String = "") {
        text = initial
        commits = 0
        compose.setContent {
            var value by remember { mutableStateOf(initial) }
            val controller = rememberAmountInputController()
            AppTheme {
                androidx.compose.foundation.layout.Column {
                    AmountField(
                        value = value,
                        onValueChange = { value = it; text = it },
                        onCommit = { commits++ },
                        label = "Amount",
                        prefix = "R",
                        error = null,
                        preview = amountPreview(AmountExpression.evaluate(value)) { "R" + it },
                        decimalKeyboard = true,
                        controller = controller,
                        testTag = "amount",
                    )
                    AmountOperatorRow(controller)
                    androidx.compose.material3.OutlinedTextField(
                        value = "", onValueChange = {}, modifier = androidx.compose.ui.Modifier.testTag("other"),
                    )
                }
            }
        }
    }

    @Test
    fun operatorRowAppearsOnlyWhileTheFieldHasFocus() {
        show()
        compose.onNodeWithContentDescription("plus").assertDoesNotExist()
        compose.onNodeWithTag("amount").performClick()
        compose.onNodeWithContentDescription("plus").assertExists()
        compose.onNodeWithContentDescription("delete").assertExists()
    }

    @Test
    fun plusKeyInsertsAtTheCursorAndPreviewShowsTheSum() {
        show()
        compose.onNodeWithTag("amount").performClick()
        compose.onNodeWithTag("amount").performTextInput("1502")
        compose.onNodeWithTag("amount").performTextInputSelection(TextRange(3))

        compose.onNodeWithContentDescription("plus").performClick()
        compose.runOnIdle { assertEquals("150+2", text) }

        compose.onNodeWithTag("amount").performTextInput("0")
        compose.onNodeWithText("= R15200", substring = true).assertExists()
        compose.onNodeWithTag("amount").assertTextContains("150+02")
    }

    @Test
    fun deleteKeyRemovesTheCharacterBeforeTheCursor() {
        show()
        compose.onNodeWithTag("amount").performClick()
        compose.onNodeWithTag("amount").performTextInput("12")

        compose.onNodeWithContentDescription("delete").performClick()

        compose.runOnIdle { assertEquals("1", text) }
    }

    @Test
    fun leavingTheFieldCommitsOnce() {
        show("5")
        compose.onNodeWithTag("amount").performClick()
        compose.runOnIdle { assertEquals(0, commits) }

        compose.onNodeWithTag("other").performClick()

        compose.runOnIdle { assertEquals(1, commits) }
        compose.onNodeWithContentDescription("plus").assertDoesNotExist()
    }
}
