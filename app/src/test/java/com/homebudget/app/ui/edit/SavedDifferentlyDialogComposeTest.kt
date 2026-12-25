package com.homebudget.app.ui.edit

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The question after a save that found the entry stored with other values. */
@RunWith(AndroidJUnit4::class)
class SavedDifferentlyDialogComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun offersToOpenTheSavedExpenseOrKeepEditing() {
        var opened = 0
        var kept = 0
        compose.setContent { AppTheme { SavedDifferentlyDialog(onOpen = { opened++ }, onKeepEditing = { kept++ }) } }

        compose.onNodeWithText("This expense was already saved with different details. Your changes here haven't been saved.")
            .assertIsDisplayed()
        compose.onNodeWithText("Open saved expense").performClick()
        compose.onNodeWithText("Keep editing").performClick()

        assertEquals(1, opened)
        assertEquals(1, kept)
    }
}
