package com.homebudget.app.reminder

import android.content.Intent
import com.homebudget.app.data.repository.ReminderNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
class ReminderRunnerTest {
    private class FakeNotifier(var on: Boolean = true) : ReminderNotifier {
        val shown = mutableListOf<ReminderNotice>()
        var outdatedRuns = 0
        var removedAll = 0
        var visible = emptyList<ShownReminder>()
        val updated = mutableListOf<ReminderNotice>()

        override fun canNotify() = on

        override fun show(notices: List<ReminderNotice>) {
            shown += notices
        }

        override suspend fun removeOutdated(stillApplies: suspend (ShownReminder) -> Boolean) {
            outdatedRuns++
        }

        override suspend fun bringUpToDate(
            stillApplies: suspend (ShownReminder) -> Boolean,
            current: suspend (ShownReminder) -> ReminderNotice?,
        ) {
            removeOutdated(stillApplies)
            visible.forEach { shown -> current(shown)?.let(updated::add) }
        }

        override fun removeAll() {
            removedAll++
        }
    }

    private class FakeScheduler : ReminderScheduler {
        val delays = mutableListOf<Duration>()
        val runs get() = delays.size

        override suspend fun reschedule(lateDelay: Duration) {
            delays += lateDelay
        }

        override suspend fun cancelAll() = Unit
    }

    private val source = FakeReminderSource(due = listOf(notice()))
    private val notifier = FakeNotifier()
    private val scheduler = FakeScheduler()
    private val runner = ReminderRunner(source, notifier, scheduler, Clock.systemUTC())

    @Test
    fun checkShowsWhatIsDueAndSetsTheNextAlarm() = runTest {
        runner.check()
        assertEquals(listOf(notice()), notifier.shown)
        assertEquals(1, scheduler.runs)
    }

    @Test
    fun withNotificationsOffTheCheckStillRunsAndShowsNothing() = runTest {
        notifier.on = false
        runner.check()
        assertEquals(listOf(false), source.checks)
        assertTrue(notifier.shown.isEmpty())
        assertEquals(1, scheduler.runs)
    }

    @Test
    fun theNextAlarmIsSetAlsoAfterAFailedCheck() = runTest {
        source.failure = IllegalStateException("made-up failure")
        runner.check()
        assertEquals(1, scheduler.runs)
    }

    @Test
    fun cancellationIsPassedOn() = runTest {
        source.failure = CancellationException()
        val result = runCatching { runner.check() }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }

    @Test
    fun refreshNeverDelivers() = runTest {
        runner.refresh()
        assertTrue(source.checks.isEmpty())
        assertTrue(notifier.shown.isEmpty())
        assertEquals(1, notifier.outdatedRuns)
        assertEquals(1, scheduler.runs)
    }

    @Test
    fun aRefreshHandsTheCurrentFactsToTheShownReminders() = runTest {
        notifier.visible = listOf(ShownReminder(1, 0, asPrivate = false))
        source.current = notice(payee = "New rent")
        runner.refresh()
        assertEquals(listOf(notice(payee = "New rent")), notifier.updated)
        assertTrue(notifier.shown.isEmpty())
    }

    @Test
    fun aFailedCheckIsTriedAgainLaterAndARefreshSoon() = runTest {
        source.failure = IllegalStateException("made-up failure")
        runner.check()
        runner.refresh()
        assertEquals(listOf(ReminderRunner.RETRY_DELAY, ReminderRunner.LATE_DELAY), scheduler.delays)
    }

    @Test
    fun aCancelledCheckStillShowsWhatItRecorded() = runTest {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        val job = launch { runner.check() }
        runCurrent()
        job.cancel()
        gate.complete(Unit)
        job.join()
        assertEquals(listOf(notice()), notifier.shown)
        assertEquals(1, scheduler.runs)
    }

    @Test
    fun aRuleIsChangedOnlyAfterTheCheck() = runTest {
        val checksBefore = runner.changingRules { source.checks.size }
        assertEquals(1, checksBefore)
        val failure = runCatching { runner.changingRules { error("made-up failure") } }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun replacedDataRemovesAllNotifications() = runTest {
        runner.onDataReplaced()
        assertEquals(1, notifier.removedAll)
        assertTrue(source.checks.isEmpty())
    }

    @Test
    fun severalChangesGiveOneRefreshAndOnlyALaterReplacementCounts() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val replacements = MutableStateFlow(0L)
        var refreshed = 0
        var replaced = 0
        backgroundScope.watchReminders(changes, replacements, refresh = { refreshed++ }, replaced = { replaced++ })
        runCurrent()

        repeat(3) { changes.emit(Unit) }
        advanceTimeBy(REMINDER_QUIET_MILLIS + 1)
        assertEquals(1, refreshed)
        assertEquals(0, replaced)

        replacements.value = 1L
        runCurrent()
        assertEquals(1, replaced)
    }

    @Test
    fun aBroadcastIsFinishedAlsoWhenTheWorkTakesTooLong() = runTest {
        var finished = false
        runBroadcast(backgroundScope, finish = { finished = true }) { awaitCancellation() }
        runCurrent()
        assertFalse(finished)
        advanceTimeBy(RECEIVER_LIMIT_MILLIS + 1)
        assertTrue(finished)
    }

    @Test
    fun theSystemReceiverAcceptsOnlyItsFourActions() {
        listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        ).forEach { assertTrue(it, ReminderSystemReceiver.handles(it)) }
        assertFalse(ReminderSystemReceiver.handles(Intent.ACTION_DATE_CHANGED))
        assertFalse(ReminderSystemReceiver.handles(null))
    }
}
