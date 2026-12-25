package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class ConfirmDialogComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h480dp", fontScale = 2f)
    fun aLongQuestionScrollsToItsCheckBoxAndTheButtonsStayInPlace() {
        var checked by mutableStateOf(false)
        var confirmed = 0
        compose.setContent {
            AppTheme {
                ConfirmDialog(
                    title = "Clear?",
                    message = "This is a made-up question that is much longer than the window is high. ".repeat(12),
                    confirmLabel = "Delete",
                    confirmEnabled = checked,
                    onConfirm = { confirmed++ },
                    onDismiss = {},
                    extraContent = {
                        Row(Modifier.fillMaxWidth().testTag("understood").toggleable(checked) { checked = it }) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text("I understand")
                        }
                    },
                )
            }
        }
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Delete").assertIsDisplayed().assertIsNotEnabled()

        compose.onNodeWithTag("understood").performScrollTo().assertIsDisplayed().performClick()

        compose.onNodeWithTag("understood").assertIsOn()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Delete").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }
}
