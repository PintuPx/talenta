package com.homebudget.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.budget.WalletLevel
import com.homebudget.app.domain.recurring.PostResult
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests
import com.homebudget.app.ui.wallet.WalletSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * The start-up logic of [MainViewModel] (A7.2): the pieces it is built from are tested here, with made-up values.
 * The ViewModel itself only wires them to the repositories.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class) // Robolectric gives SDK_INT >= 26, so DataStore replaces its file with Files.move (File.renameTo cannot on Windows)
class MainViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var settings: SettingsRepository
    private val messages = UserMessages()
    private val navigation = NavigationRequests()

    @Before
    fun setUp() {
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { java.io.File(tmp.root, "m.preferences_pb") })
    }

    @After
    fun tearDown() = dsScope.cancel()

    // ---- Posting runs (row 248) ----

    @Test
    fun requestDuringARunQueuesExactlyOneFollowUp() = runTest {
        var runs = 0
        val gate = CompletableDeferred<Unit>()
        val run = QueuedRun(backgroundScope) {
            runs++
            if (runs == 1) gate.await()
        }
        run.request()
        runCurrent()
        assertEquals(1, runs)

        // Private mode turned on during the shared run, and the app coming forward again: one more run, not two.
        run.request()
        run.request()
        runCurrent()
        assertEquals("still the first run", 1, runs)
        gate.complete(Unit)
        runCurrent()
        assertEquals("the follow-up", 2, runs)

        run.request()
        runCurrent()
        assertEquals("idle again: a new request runs at once", 3, runs)
    }

    @Test
    fun followUpRunsAfterAFailedRunToo() = runTest {
        var runs = 0
        val gate = CompletableDeferred<Unit>()
        val run = QueuedRun(backgroundScope) {
            runs++
            if (runs == 1) {
                gate.await()
                error("space changed mid-run")
            }
        }
        run.request()
        runCurrent()
        run.request()
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, runs)
    }

    // ---- Messages after a run (rows 236, D3.7) ----

    private fun collectMessages(scope: CoroutineScope, seen: MutableList<UserMessage>) {
        scope.launch(Dispatchers.Unconfined) { messages.messages.collect { seen.add(it) } }
    }

    @Test
    fun dueMessageComesOncePerDayWithReviewAction() = runTest {
        val seen = mutableListOf<UserMessage>()
        collectMessages(backgroundScope, seen)
        val opened = mutableListOf<NavigationRequest>()
        backgroundScope.launch(Dispatchers.Unconfined) { navigation.requests.collect { opened.add(it) } }
        val day = LocalDate.of(2026, 12, 13)

        showPostResult(PostResult(posted = 0, due = 4), day, settings, messages, navigation, Space.SHARED)
        showPostResult(PostResult(posted = 0, due = 4), day, settings, messages, navigation, Space.SHARED)
        assertEquals("second start the same day shows nothing", 1, seen.size)
        assertEquals("4 repeating entries are due", seen.single().text)
        assertEquals("Review", seen.single().actionLabel)
        assertEquals(day, settings.repeatingDueShownOn())

        seen.single().onAction!!.invoke()
        assertEquals(listOf<NavigationRequest>(NavigationRequest.RepeatingCalendar), opened)

        showPostResult(PostResult(posted = 0, due = 1), day.plusDays(1), settings, messages, navigation, Space.SHARED)
        assertEquals(2, seen.size)
        assertEquals("1 repeating entry is due", seen.last().text)
    }

    @Test
    fun nothingDueShowsNoDueMessageAndDoesNotUseUpTheDay() = runTest {
        val seen = mutableListOf<UserMessage>()
        collectMessages(backgroundScope, seen)
        val day = LocalDate.of(2026, 12, 13)

        showPostResult(PostResult(posted = 0, due = 0), day, settings, messages, navigation, Space.SHARED)
        assertTrue(seen.isEmpty())
        assertNull(settings.repeatingDueShownOn())
    }

    @Test
    fun automaticallyAddedEntriesAreAnnouncedEveryRun() = runTest {
        val seen = mutableListOf<UserMessage>()
        collectMessages(backgroundScope, seen)
        val day = LocalDate.of(2026, 12, 13)

        showPostResult(PostResult(posted = 1, due = 0), day, settings, messages, navigation, Space.SHARED)
        showPostResult(PostResult(posted = 2, due = 3), day, settings, messages, navigation, Space.SHARED)
        assertEquals(
            listOf("1 repeating transaction added", "2 repeating transactions added", "3 repeating entries are due"),
            seen.map { it.text },
        )
        assertNull("Added has no action", seen.first().actionLabel)
    }

    @Test
    fun repeatingMessagesUseSingularForExactlyOneAndPluralOtherwise() {
        assertEquals("0 repeating transactions added", repeatingAddedText(0))
        assertEquals("1 repeating transaction added", repeatingAddedText(1))
        assertEquals("2 repeating transactions added", repeatingAddedText(2))
        assertEquals("0 repeating entries are due", repeatingDueText(0))
        assertEquals("1 repeating entry is due", repeatingDueText(1))
        assertEquals("2 repeating entries are due", repeatingDueText(2))
    }

    @Test
    fun dueMessageComesOncePerDayForEachSpace() = runTest {
        val seen = mutableListOf<UserMessage>()
        collectMessages(backgroundScope, seen)
        val day = LocalDate.of(2026, 12, 13)

        showPostResult(PostResult(posted = 0, due = 2), day, settings, messages, navigation, Space.SHARED)
        showPostResult(PostResult(posted = 0, due = 1), day, settings, messages, navigation, Space.PRIVATE)
        showPostResult(PostResult(posted = 0, due = 2), day, settings, messages, navigation, Space.SHARED)
        showPostResult(PostResult(posted = 0, due = 1), day, settings, messages, navigation, Space.PRIVATE)

        assertEquals(listOf("2 repeating entries are due", "1 repeating entry is due"), seen.map { it.text })
    }

    // ---- Posting and reminders ----

    @Test
    fun remindersAreCheckedAfterPosting() = runTest {
        val order = mutableListOf<String>()
        postThenCheck(post = { order += "post" }, check = { order += "check" })
        assertEquals(listOf("post", "check"), order)
    }

    @Test
    fun remindersAreCheckedAlsoWhenPostingFailed() = runTest {
        var checked = false
        val failure = runCatching { postThenCheck(post = { error("made-up failure") }, check = { checked = true }) }
        assertTrue(checked)
        assertTrue(failure.isFailure)
    }

    @Test
    fun aNewDayInFrontPostsOnceAndNotInTheBackground() {
        var day = LocalDate.of(2026, 12, 13)
        var runs = 0
        val front = FrontPosting({ day }) { runs++ }

        front.onDay(day)
        assertEquals("not in front yet", 0, runs)
        front.enterAndPost()
        front.onDay(day)
        assertEquals("a normal start posts once", 1, runs)

        day = day.plusDays(1)
        front.onDay(day)
        front.onDay(day)
        assertEquals(2, runs)

        front.leave()
        day = day.plusDays(1)
        front.onDay(day)
        assertEquals("nothing in the background", 2, runs)

        front.postAgain()
        front.onDay(day.plusDays(1))
        assertEquals("a late extra run does not count as being in front", 3, runs)
    }

    // ---- Widget and icon update (row 247) ----

    private val snapshot = WalletSnapshot(budget = null, spent = 0, level = WalletLevel.FULL, currencyCode = "INR")

    @Test
    fun walletUpdateRunsInTheGivenScopeAndAppliesBothSurfaces() = runTest {
        var icon: WalletLevel? = null
        var widget: WalletSnapshot? = null
        // The scope passed is the application scope: it is not the ViewModel's, so clearing the ViewModel does not cancel it.
        val appScope = CoroutineScope(SupervisorJob())
        try {
            val job = launchWalletUpdate(appScope, { snapshot }, { icon = it.level }, { widget = it })
            job.join()
            assertEquals(WalletLevel.FULL, icon)
            assertNotNull(widget)
        } finally {
            appScope.cancel()
        }
    }

    @Test
    fun walletUpdateSkipsAFailingStepAndKeepsTheOther() = runTest {
        var widget: WalletSnapshot? = null
        val appScope = CoroutineScope(SupervisorJob())
        try {
            launchWalletUpdate(appScope, { snapshot }, { error("launcher refused") }, { widget = it }).join()
            assertNotNull(widget)

            var applied = false
            launchWalletUpdate(appScope, { error("load failed") }, { applied = true }, { applied = true }).join()
            assertTrue("nothing applied when the load failed", !applied)
        } finally {
            appScope.cancel()
        }
    }
}
