package com.homebudget.app.reminder

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.repository.ReminderNotice
import com.homebudget.app.domain.recurring.ReminderKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class ReminderNotifierTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val system = app.getSystemService(NotificationManager::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-12-23T09:00:00Z"), ZoneOffset.UTC)
    private val notifier = SystemReminderNotifier(app, clock)

    @Before
    fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun entries() = system.activeNotifications.filter { it.id == SystemReminderNotifier.ENTRY_ID }

    private fun summary() = system.activeNotifications.firstOrNull { it.id == SystemReminderNotifier.SUMMARY_ID }

    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    @Test
    fun lockScreenVersionNamesNothing() {
        notifier.show(listOf(notice()))

        val shown = entries().single().notification
        assertEquals("Rent is due Tue, 5 Jan", shown.text())
        assertEquals(Notification.VISIBILITY_PRIVATE, shown.visibility)
        assertEquals(ReminderTexts.GENERAL, shown.publicVersion.text())
    }

    @Test
    fun aPrivateEntryNamesNothingAndItsTapCarriesNoIds() {
        notifier.show(listOf(notice(isPrivate = true)))

        val shown = entries().single().notification
        assertEquals(ReminderTexts.GENERAL, shown.text())
        assertEquals(ReminderTexts.GENERAL, shown.publicVersion.text())
        val tap = shadowOf(shown.contentIntent).savedIntent
        assertFalse(tap.hasExtra(ReminderIntents.EXTRA_RULE_ID))
        assertFalse(tap.hasExtra(ReminderIntents.EXTRA_CYCLE))
        assertNull(tap.data)
    }

    @Test
    fun aSharedEntryOpensItsItem() {
        notifier.show(listOf(notice(ruleId = 7, cycle = 3)))

        val tap = shadowOf(entries().single().notification.contentIntent).savedIntent
        assertEquals(7L, tap.getLongExtra(ReminderIntents.EXTRA_RULE_ID, -1))
        assertEquals(3, tap.getIntExtra(ReminderIntents.EXTRA_CYCLE, -1))
    }

    @Test
    fun aSummaryOnlyFromTwoVisibleReminders() = runTest {
        notifier.show(listOf(notice(ruleId = 1)))
        assertNull(summary())
        assertNull(entries().single().notification.group)

        notifier.show(listOf(notice(ruleId = 2)))
        assertEquals("2 repeating entries", summary()!!.notification.text())
        assertTrue(entries().all { it.notification.group == SystemReminderNotifier.GROUP })

        notifier.show(listOf(notice(ruleId = 3)))
        assertEquals("3 repeating entries", summary()!!.notification.text())

        notifier.removeOutdated { it.ruleId != 3L }
        assertEquals("2 repeating entries", summary()!!.notification.text())

        notifier.removeOutdated { it.ruleId == 1L }
        assertNull(summary())
        assertNull("left alone, out of the group", entries().single().notification.group)
    }

    @Test
    fun aDueReminderReplacesTheBillReminderOfTheSameItem() {
        notifier.show(listOf(notice(kind = ReminderKind.BILL_DATE, billDate = DUE.minusDays(10))))
        notifier.show(listOf(notice(kind = ReminderKind.DUE_DATE)))
        assertEquals("Rent is due Tue, 5 Jan", entries().single().notification.text())
        assertNull(summary())
    }

    @Test
    fun aShownReminderTellsWhetherItWasPrivate() = runTest {
        notifier.show(listOf(notice(ruleId = 1), notice(ruleId = 2, cycle = 4, isPrivate = true)))
        val asked = mutableListOf<ShownReminder>()
        notifier.removeOutdated { asked.add(it) }
        assertEquals(setOf(ShownReminder(1, 0, false), ShownReminder(2, 4, true)), asked.toSet())
    }

    private suspend fun update(current: ReminderNotice?) = notifier.bringUpToDate({ true }, { current })

    @Test
    fun changedFactsRewriteTheSameNotificationSilently() = runTest {
        notifier.show(listOf(notice()))
        val before = entries().single()

        update(notice(payee = "Flat rent", due = DUE.plusDays(1)))

        val after = entries().single()
        assertEquals("Flat rent is due Wed, 6 Jan", after.notification.text())
        assertEquals(before.tag, after.tag)
        assertEquals(before.id, after.id)
        assertEquals(before.notification.`when`, after.notification.`when`)
        assertTrue(after.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertNull(summary())
    }

    @Test
    fun sameFactsAreNotPostedAgain() = runTest {
        notifier.show(listOf(notice(ruleId = 1), notice(ruleId = 2)))

        // Only what moves with today differs.
        notifier.bringUpToDate({ true }, { notice(ruleId = it.ruleId, overdue = true) })

        assertEquals(2, entries().size)
        assertTrue(entries().all { it.notification.text() == "Rent is due Tue, 5 Jan" })
        assertEquals("2 repeating entries", summary()!!.notification.text())
    }

    @Test
    fun anUpdateKeepsTheGroupAndTheCount() = runTest {
        notifier.show(listOf(notice(ruleId = 1), notice(ruleId = 2), notice(ruleId = 3)))

        notifier.bringUpToDate({ it.ruleId != 3L }, { notice(ruleId = it.ruleId, payee = "Flat rent") })

        assertEquals(2, entries().size)
        assertTrue(entries().all { it.notification.text() == "Flat rent is due Tue, 5 Jan" })
        assertTrue(entries().all { it.notification.group == SystemReminderNotifier.GROUP })
        assertEquals("2 repeating entries", summary()!!.notification.text())

        notifier.bringUpToDate({ it.ruleId == 1L }, { notice(payee = "House rent") })

        assertEquals("House rent is due Tue, 5 Jan", entries().single().notification.text())
        assertNull(entries().single().notification.group)
        assertNull(summary())
    }

    @Test
    fun aPrivateReminderKeepsTheGeneralWordsAndStoresNoName() = runTest {
        notifier.show(listOf(notice(isPrivate = true)))

        update(notice(payee = "Flat rent"))

        val shown = entries().single().notification
        assertEquals(ReminderTexts.GENERAL, shown.text())
        assertNull(shown.extras.getString(SystemReminderNotifier.EXTRA_FACTS))
        assertTrue(shown.extras.keySet().none { shown.extras.get(it).toString().contains("Rent") })
    }

    @Test
    fun aDismissedReminderDoesNotComeBack() = runTest {
        notifier.show(listOf(notice()))
        val tag = entries().single().tag

        notifier.bringUpToDate({ true }, {
            system.cancel(tag, SystemReminderNotifier.ENTRY_ID)
            notice(payee = "Flat rent")
        })

        assertTrue(entries().isEmpty())
        update(notice(payee = "Flat rent"))
        assertTrue(entries().isEmpty())
    }

    @Test
    fun removeAllLeavesNothing() {
        notifier.show(listOf(notice(ruleId = 1), notice(ruleId = 2)))
        notifier.removeAll()
        assertTrue(system.activeNotifications.isEmpty())
    }

    @Test
    fun nothingWithNotificationsOff() {
        shadowOf(system).setNotificationsEnabled(false)
        assertFalse(notifier.canNotify())
        notifier.show(listOf(notice()))
        assertTrue(entries().isEmpty())
    }

    @Test
    fun nothingWithoutThePermission() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(notifier.canNotify())
        notifier.show(listOf(notice()))
        assertTrue(entries().isEmpty())
    }

    @Test
    fun nothingOnABlockedChannel() {
        system.createNotificationChannel(
            NotificationChannel(SystemReminderNotifier.CHANNEL_ID, ReminderTexts.CHANNEL, NotificationManager.IMPORTANCE_NONE),
        )
        assertFalse(notifier.canNotify())
        notifier.show(listOf(notice()))
        assertTrue(entries().isEmpty())
    }
}
