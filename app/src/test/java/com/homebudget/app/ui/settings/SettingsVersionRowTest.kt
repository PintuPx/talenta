package com.homebudget.app.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsVersionRowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun versionRowShowsAndSpeaksTheBuildNumber() {
        compose.setContent { AppTheme { VersionRow("0.5.0", 9L) } }
        compose.onNodeWithText("0.5.0 · build 9", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Version 0.5.0, build 9").assertExists()
    }
}
