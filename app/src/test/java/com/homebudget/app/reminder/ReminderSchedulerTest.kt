package com.homebudget.app.reminder

import android.app.AlarmManager
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import java.time.ZonedDateTime

@RunWith(AndroidJUnit4::class)
class ReminderSchedulerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val source = FakeReminderSource()
    private val delay = Duration.ofMinutes(15)
    private val scheduler = AlarmReminderScheduler(app, source, Clock.systemUTC())
    private val first = ZonedDateTime.of(2030, 1, 2, 9, 0, 0, 0, ZoneOffset.UTC)

    private fun set() = shadowOf(alarms).scheduledAlarms

    @Test
    fun onlyTheNextAlarmIsSet() = runTest {
        source.next = first
        scheduler.reschedule(delay)
        source.next = first.plusDays(1)
        scheduler.reschedule(delay)

        assertEquals(first.plusDays(1).toInstant().toEpochMilli(), set().single().triggerAtMs)
    }

    @Test
    fun theAlarmIsCancelledWhenNothingIsWaiting() = runTest {
        source.next = first
        scheduler.reschedule(delay)
        source.next = null
        scheduler.reschedule(delay)

        assertTrue(set().isEmpty())
    }

    // ---- An alarm that is late when the data changes ----

    private val now = ZonedDateTime.of(2030, 1, 2, 9, 20, 0, 0, ZoneOffset.UTC)
    private val at920 = AlarmReminderScheduler(app, source, Clock.fixed(now.toInstant(), ZoneOffset.UTC))

    @Test
    fun aLateReminderIsLookedForFromTheLastCheckAndSetAfterTheDelay() = runTest {
        source.checkedAt = now.minusHours(1).toInstant()
        source.next = first
        at920.reschedule(delay)

        assertEquals(now.minusHours(1).toInstant(), source.nextAskedFrom.single().toInstant())
        assertEquals(now.plus(delay).toInstant().toEpochMilli(), set().single().triggerAtMs)
    }

    @Test
    fun aReminderStillToComeIsNotDelayed() = runTest {
        source.checkedAt = now.minusHours(1).toInstant()
        source.next = now.plusMinutes(5)
        at920.reschedule(delay)
        assertEquals(now.plusMinutes(5).toInstant().toEpochMilli(), set().single().triggerAtMs)
    }

    @Test
    fun theSearchNeverStartsBeforeTodayOrAfterNow() = runTest {
        source.checkedAt = now.minusDays(3).toInstant()
        at920.reschedule(delay)
        source.checkedAt = now.plusHours(2).toInstant()
        at920.reschedule(delay)
        source.checkedAt = null
        at920.reschedule(delay)

        val midnight = now.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant()
        assertEquals(listOf(midnight, now.toInstant(), now.toInstant()), source.nextAskedFrom.map { it.toInstant() })
    }
}
