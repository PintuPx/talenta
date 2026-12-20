package com.homebudget.app.ui.bugreport

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.domain.bugreport.BugReportDraft
import com.homebudget.app.domain.bugreport.BugReportFormatter
import com.homebudget.app.domain.bugreport.DeviceInfo
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Compose test of the bug report editor content, run on the JVM via Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BugReportEditComposeTest {
    private val viewModels = TestViewModels()

    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val info = DeviceInfo("0.3.0", 30L, "14", 34, "Google", "Pixel 8")

    @Before fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }

    @After
    fun tearDown() {
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private var saved = 0
    private var shared = 0

    private fun show(state: BugReportEditState) {
        saved = 0
        shared = 0
        compose.setContent {
            AppTheme {
                BugReportEditContent(
                    state = state,
                    onBack = {},
                    onWhatHappened = {},
                    onSteps = {},
                    onExpected = {},
                    onIncludeCrash = {},
                    onTogglePreview = {},
                    onSave = { saved++ },
                    onShare = { shared++ },
                    onAskDelete = {},
                    onConfirmDelete = {},
                    onDismissDelete = {},
                    onConfirmRemoveOldest = {},
                    onDismissRemoveOldest = {},
                )
            }
        }
    }

    private fun loaded(crash: Boolean = false, preview: Boolean = false, text: String = "") =
        BugReportEditState(loaded = true, crashAvailable = crash, showPreview = preview, preview = text)

    @Test
    fun crashCheckboxAbsentWithoutCrashReport() {
        show(loaded(crash = false))
        compose.onNodeWithText("Attach the last crash report").assertDoesNotExist()
    }

    @Test
    fun crashCheckboxPresentWithCrashReport() {
        show(loaded(crash = true))
        compose.onNodeWithText("Attach the last crash report").assertExists()
    }

    @Test
    fun privacyHintIsShown() {
        show(loaded())
        compose.onNodeWithText("Don't include amounts, account numbers or personal details.").assertExists()
    }

    @Test
    fun saveAndShareCallTheirCallbacks() {
        show(loaded())
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.onNodeWithText("Share").performScrollTo().performClick()
        assertEquals(1, saved)
        assertEquals(1, shared)
    }

    @Test
    fun shownPreviewEqualsFormatterAndSharedText() = runBlocking {
        val vm = viewModels.track(BugReportEditViewModel(
            SavedStateHandle(),
            BugReportStore(File(tmp.root, "bug_reports"), clock),
            object : CrashReportProvider { override fun pending() = "crash text"; override fun clear() {} },
            object : DeviceInfoProvider { override fun info() = info },
            UserMessages(),
        ))
        vm.onWhatHappened("It broke")
        vm.onSteps("Tap")
        vm.onIncludeCrash(true)
        vm.togglePreview()
        val state = vm.state.value
        val expected = BugReportFormatter.format(
            BugReportDraft(whatHappened = "It broke", steps = "Tap", includeCrashReport = true), info, "crash text",
        )
        assertEquals(expected, state.preview)
        show(state)
        compose.onNodeWithText(state.preview).assertExists()
        vm.share()
        val event = vm.events.first() as BugReportEvent.Share
        assertEquals(state.preview, event.text)
    }
}
