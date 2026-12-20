package com.homebudget.app.ui.bugreport

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.domain.bugreport.BugReportDraft
import com.homebudget.app.domain.bugreport.BugReportFormatter
import com.homebudget.app.domain.bugreport.DeviceInfo
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BugReportEditViewModelTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val info = DeviceInfo("0.3.0", 30L, "14", 34, "Google", "Pixel 8")
    private lateinit var store: BugReportStore
    private lateinit var messages: UserMessages

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        store = BugReportStore(File(tmp.root, "bug_reports"), clock)
        messages = UserMessages()
    }

    @After
    fun tearDown() {
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private fun vm(crash: String? = null, handle: SavedStateHandle = SavedStateHandle()) = viewModels.track(BugReportEditViewModel(
        handle, store,
        object : CrashReportProvider { override fun pending() = crash; override fun clear() {} },
        object : DeviceInfoProvider { override fun info() = info },
        messages,
    ))

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out waiting for $what", condition())
    }

    @Test
    fun crashCheckboxHiddenWithoutCrashReportAndShownWith() {
        assertFalse(vm(crash = null).state.value.crashAvailable)
        assertTrue(vm(crash = "crash text").state.value.crashAvailable)
    }

    @Test
    fun tickingCrashReportAddsItToPreview() {
        val vm = vm(crash = "crash text")
        vm.onWhatHappened("It broke")
        assertFalse(vm.state.value.preview.contains("crash text"))
        vm.onIncludeCrash(true)
        assertTrue(vm.state.value.preview.contains("crash text"))
    }

    @Test
    fun previewEqualsSharedText() = runBlocking {
        val vm = vm(crash = "crash text")
        vm.onWhatHappened("It broke")
        vm.onSteps("Tap")
        vm.onIncludeCrash(true)
        val preview = vm.state.value.preview
        vm.share()
        val event = vm.events.first() as BugReportEvent.Share
        assertEquals(preview, event.text)
        assertEquals("Talenta 0.3.0 bug report", event.subject)
        assertEquals(
            BugReportFormatter.format(
                BugReportDraft(whatHappened = "It broke", steps = "Tap", includeCrashReport = true), info, "crash text",
            ),
            event.text,
        )
        assertEquals(1, store.count())
    }

    @Test
    fun emptyShareIsBlockedWithMessage() = runBlocking {
        val received = mutableListOf<String>()
        val job = CoroutineScope(Dispatchers.Unconfined).launch { messages.messages.collect { received.add(it.text) } }
        val vm = vm()
        vm.onWhatHappened("   ")
        vm.share()
        job.cancel()
        assertEquals(1, received.size)
        assertEquals(0, store.count())
    }

    @Test
    fun emptySaveIsRefusedEvenWithCrashReportTicked() = runBlocking {
        val received = mutableListOf<String>()
        val job = CoroutineScope(Dispatchers.Unconfined).launch { messages.messages.collect { received.add(it.text) } }
        val vm = vm(crash = "crash text")
        vm.onIncludeCrash(true)
        vm.save()
        job.cancel()
        assertEquals(listOf("Write something first: the report is empty"), received)
        assertEquals(0, store.count())
    }

    @Test
    fun editingSavedReportToEmptyIsRefused() = runBlocking {
        val saved = store.save(BugReportDraft(whatHappened = "hello"))
        val vm = vm(handle = SavedStateHandle(mapOf("id" to saved.id)))
        awaitTrue("loaded") { vm.state.value.loaded }
        vm.onWhatHappened("")
        vm.save()
        assertEquals("hello", store.get(saved.id)?.whatHappened)
    }

    @Test
    fun textSurvivesProcessDeath() {
        val handle = SavedStateHandle()
        val first = vm(crash = "c", handle = handle)
        first.onWhatHappened("what")
        first.onSteps("steps")
        first.onExpected("expected")
        first.onIncludeCrash(true)
        val restored = vm(crash = "c", handle = handle).state.value
        assertEquals("what", restored.whatHappened)
        assertEquals("steps", restored.steps)
        assertEquals("expected", restored.expected)
        assertTrue(restored.includeCrashReport)
        assertTrue(restored.loaded)
    }

    @Test
    fun fieldsAreCapped() {
        val vm = vm()
        vm.onWhatHappened("x".repeat(BugReportFormatter.MAX_FIELD + 50))
        assertEquals(BugReportFormatter.MAX_FIELD, vm.state.value.whatHappened.length)
    }

    @Test
    fun savedReportReopensAndDeletes() = runBlocking {
        val vm = vm()
        vm.onWhatHappened("hello")
        vm.save()
        awaitTrue("saved") { runBlocking { store.count() } == 1 }
        val saved = store.observeAll().first().single()
        assertEquals("hello", saved.whatHappened)

        val reopened = vm(handle = SavedStateHandle(mapOf("id" to saved.id)))
        awaitTrue("loaded") { reopened.state.value.loaded }
        assertEquals("hello", reopened.state.value.whatHappened)
        assertFalse(reopened.state.value.isNew)
        reopened.askDelete()
        reopened.confirmDelete()
        assertEquals(BugReportEvent.Closed, reopened.events.first())
        assertNull(store.get(saved.id))
    }

    @Test
    fun atLimitNewReportAsksBeforeRemovingOldest() = runBlocking {
        repeat(BugReportFormatter.MAX_SAVED) { store.save(BugReportDraft(whatHappened = "r$it")) }
        val vm = vm()
        vm.onWhatHappened("new one")
        vm.save()
        awaitTrue("confirm dialog") { vm.state.value.confirmRemoveOldest }
        assertEquals(BugReportFormatter.MAX_SAVED, store.count())
        vm.confirmRemoveOldest()
        awaitTrue("new report saved") { runBlocking { store.observeAll().first().any { it.whatHappened == "new one" } } }
        assertEquals(BugReportFormatter.MAX_SAVED, store.count())
    }
}
