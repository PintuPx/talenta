package com.homebudget.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.repository.ReminderRepository
import com.homebudget.app.data.repository.V8Fixture
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RuleDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Snoozes and a member's pause or delete that the Admin approves, and reminders after a restore. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class ReminderApprovalTest {
    private val f = V8Fixture()
    private val today = LocalDate.parse("2026-12-23")

    @After
    fun tearDown() = f.close()

    /** Rent due 5 Jan 2027, bill date 26 Dec; the bill reminder of its first cycle is snoozed to 24 Dec. */
    private suspend fun snoozedRent(): Long {
        f.asAdmin()
        val id = f.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 50_000, accountId = f.account("Bank", AccountType.SAVINGS),
                categoryId = f.categoryId("Groceries"), frequency = Frequency.MONTHLY,
                firstDue = LocalDateTime.parse("2027-01-05T09:00"), billOffsetDays = 10, reminderDays = 3,
            ),
        )
        f.db.reminderDao().insert(
            ReminderOccurrenceEntity(
                ruleId = id, cycle = 0, kind = "BILL_DATE", state = "SNOOZED",
                fireOn = today.plusDays(1).toStoredDay(), deliveredOn = today.toStoredDay(), createdAt = 1, updatedAt = 1,
            ),
        )
        return id
    }

    private suspend fun state() = f.db.reminderDao().getAll().single().state

    private suspend fun approveTheRequest() {
        val request = f.db.entityVersionDao().observePendingShared().first().single()
        f.asAdmin()
        f.review.approve("${request.entityType}:${request.entityUid}", emptyMap())
    }

    @Test
    fun aRestoreSendsNothingAndLaterRemindersWork() = runTest {
        f.asAdmin()
        f.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 50_000, accountId = f.account("Bank", AccountType.SAVINGS),
                categoryId = f.categoryId("Groceries"), frequency = Frequency.MONTHLY,
                firstDue = LocalDateTime.parse("2026-11-20T09:00"), reminderDays = 0,
            ),
        )
        val reminders = ReminderRepository(
            f.db, f.recurring, SettingsRepository(InMemoryPreferences()), f.monthLocks, f.clock, f.space,
        )
        fun at(text: String) = LocalDateTime.parse(text).atZone(ZoneOffset.UTC)
        reminders.checkAndDeliver(at("2026-11-20T08:00"), true)

        f.exportAndRestore() // the fixture's clock: 20 Nov, 10:00

        assertTrue(reminders.checkAndDeliver(at("2026-11-20T10:05"), true).isEmpty())
        assertEquals(1, reminders.checkAndDeliver(at("2026-12-20T09:05"), true).size)
    }

    @Test
    fun anApprovedPauseCancelsTheSnooze() = runTest {
        val id = snoozedRent()
        f.asMember()
        f.recurring.pause(id, today)
        assertEquals("SNOOZED", state())

        approveTheRequest()

        assertEquals("CANCELLED", state())
    }

    @Test
    fun anApprovedDeleteCancelsTheSnooze() = runTest {
        val id = snoozedRent()
        f.asMember()
        f.recurring.delete(id, keepOutstanding = true, today = today)
        assertEquals("SNOOZED", state())

        approveTheRequest()

        assertEquals("CANCELLED", state())
    }
}
