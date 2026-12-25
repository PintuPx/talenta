package com.homebudget.app.reminder

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs the reminder work, one piece at a time. Nothing here throws except for cancellation, and nothing is logged: a
 * step that fails is tried again by the next run.
 */
@Singleton
class ReminderRunner @Inject constructor(
    private val source: ReminderSource,
    private val notifier: ReminderNotifier,
    private val scheduler: ReminderScheduler,
    private val clock: Clock,
) : ReminderChanges {
    private val one = Mutex()

    /** Whether a reminder could be shown now (the repeat form says so when not). */
    override fun notificationsOn(): Boolean = runCatching { notifier.canNotify() }.getOrDefault(false)

    /**
     * Shows the reminders that are due and sets the next wake-up. Once started it runs to its end, also when the screen
     * that asked for it closes: a reminder recorded as delivered must be shown.
     */
    suspend fun check() = one.withLock {
        withContext(NonCancellable) {
            quietly {
                val notices = source.checkAndDeliver(ZonedDateTime.now(clock), notifier.canNotify())
                // Not both: a notification just shown may not be listed yet, and showing counts the visible ones too.
                if (notices.isNotEmpty()) notifier.show(notices) else removeOutdated()
            }
            // After a finished check nothing is late; after a failed one the rest of today is tried again.
            quietly { scheduler.reschedule(RETRY_DELAY) }
        }
    }

    /**
     * Wrap every write in it that can plan a reminder for today: a new rule, an edit of its dates or reminder, Resume,
     * Undo skip, and approving any of these. What was due before is dealt with first, so [write] can't bring a
     * reminder for an earlier time of today. Failures of [write] are passed on.
     */
    override suspend fun <T> changingRules(write: suspend () -> T): T {
        check()
        return write()
    }

    /** After the data changed: removes or updates outdated notifications and sets the next wake-up. Shows nothing new. */
    suspend fun refresh() = one.withLock {
        quietly { removeOutdated() }
        quietly { scheduler.reschedule(LATE_DELAY) }
    }

    /** After a restore or Clear all data: the ids of the shown reminders mean nothing any more. */
    suspend fun onDataReplaced() = one.withLock {
        quietly { notifier.removeAll() }
        quietly { scheduler.reschedule(LATE_DELAY) }
    }

    private suspend fun removeOutdated() {
        val today = LocalDate.now(clock)
        notifier.bringUpToDate(
            stillApplies = { source.stillApplies(it.ruleId, it.cycle, it.asPrivate, today) },
            current = { source.currentNotice(it.ruleId, it.cycle, it.asPrivate, today) },
        )
    }

    private suspend fun quietly(step: suspend () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // See the class comment.
        }
    }

    companion object {
        /** An app that is just opening adds its due entries first. */
        val LATE_DELAY: Duration = Duration.ofSeconds(10)

        /** Long, so a lasting failure doesn't keep waking the phone. */
        val RETRY_DELAY: Duration = Duration.ofMinutes(15)
    }
}
