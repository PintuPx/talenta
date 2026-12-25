package com.homebudget.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject

/** Keeps the one wake-up for the next reminder. */
interface ReminderScheduler {
    /**
     * Sets the alarm for the next reminder, replacing the one set before; removes it when nothing is waiting.
     * A reminder of today whose time has passed since the last finished check still counts as next, so it isn't lost
     * with its late alarm or a failed check; its alarm comes [lateDelay] from now.
     */
    suspend fun reschedule(lateDelay: Duration)

    suspend fun cancelAll()
}

/** Inexact alarm only: it may come later than the reminder time, never earlier. Never repeating. */
class AlarmReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: ReminderSource,
    private val clock: Clock,
) : ReminderScheduler {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override suspend fun reschedule(lateDelay: Duration) {
        val now = ZonedDateTime.now(clock)
        val next = source.nextFire(lastCheckToday(now))
        if (next == null) {
            cancelAll()
        } else {
            val at = if (next.isAfter(now)) next else now.plus(lateDelay)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), wakeUp())
        }
    }

    /** The last check, but not before today began; [now] when the phone has never checked or its clock was set back. */
    private suspend fun lastCheckToday(now: ZonedDateTime): ZonedDateTime {
        val checked = source.checkedUpTo()?.atZone(now.zone) ?: return now
        return minOf(now, maxOf(checked, now.toLocalDate().atStartOfDay(now.zone)))
    }

    override suspend fun cancelAll() = alarms.cancel(wakeUp())

    private fun wakeUp(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
