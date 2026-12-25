package com.homebudget.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.V8Fixture
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.recurring.ScheduleChange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime

/** Waiting snoozes after an edit of a rule, and Undo skip approved after a delete. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class ReminderEditTest {
    private val f = V8Fixture()
    private val today = LocalDate.parse("2026-12-23")

    @After
    fun tearDown() = f.close()

    /** Rent due on the 5th from 5 Jan 2027, bill date 10 days before. */
    private suspend fun rent(): Long {
        f.asAdmin()
        return f.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 50_000, accountId = f.account("Bank", AccountType.SAVINGS),
                categoryId = f.categoryId("Groceries"), frequency = Frequency.MONTHLY,
                firstDue = LocalDateTime.parse("2027-01-05T09:00"), billOffsetDays = 10, reminderDays = 3,
            ),
        )
    }

    private suspend fun snooze(ruleId: Long, until: String, cycle: Int = 0) {
        f.db.reminderDao().insert(
            ReminderOccurrenceEntity(
                ruleId = ruleId, cycle = cycle, kind = "BILL_DATE", state = "SNOOZED",
                fireOn = LocalDate.parse(until).toStoredDay(), deliveredOn = today.toStoredDay(),
                createdAt = 1, updatedAt = 1,
            ),
        )
    }

    private suspend fun states() = f.db.reminderDao().getAll().sortedBy { it.cycle }.map { it.state }

    private fun dueFrom(date: String) =
        RuleEdit(schedule = ScheduleChange(LocalDateTime.parse("${date}T09:00"), Frequency.MONTHLY, 1))

    private val off = RuleEdit(reminderDays = Change(null))

    private suspend fun pendingRequest() = f.db.entityVersionDao().observePendingShared().first().single()

    private suspend fun approveTheRequest() {
        val request = pendingRequest()
        f.asAdmin()
        f.review.approve("${request.entityType}:${request.entityUid}", emptyMap())
    }

    @Test
    fun turningTheReminderOffCancelsTheSnooze() = runTest {
        val id = rent()
        snooze(id, "2026-12-24")

        f.recurring.editRule(id, off, today)

        assertEquals(listOf("CANCELLED"), states())
    }

    @Test
    fun aDueDateMovedBeforeTheSnoozeCancelsIt() = runTest {
        val id = rent()
        snooze(id, "2027-01-04")

        f.recurring.editRule(id, dueFrom("2027-01-03"), today)

        assertEquals(listOf("CANCELLED"), states())
    }

    @Test
    fun aSnoozeOnTheNewDueDateStays() = runTest {
        val id = rent()
        snooze(id, "2027-01-03")

        f.recurring.editRule(id, dueFrom("2027-01-03"), today)

        assertEquals(listOf("SNOOZED"), states())
    }

    @Test
    fun anOverdueSnoozeStays() = runTest {
        val id = rent()
        snooze(id, "2027-01-10")

        f.recurring.editRule(id, dueFrom("2027-01-03"), today)

        assertEquals(listOf("SNOOZED"), states())
    }

    @Test
    fun snoozesOfCyclesBeforeTheEditStay() = runTest {
        val id = rent()
        snooze(id, "2026-12-28")
        snooze(id, "2027-01-27", cycle = 1)

        f.recurring.editRule(id, off, LocalDate.parse("2026-12-27")) // cycle 0 is open, so the edit starts at cycle 1

        assertEquals(listOf("SNOOZED", "CANCELLED"), states())
    }

    @Test
    fun changingTheAmountOrTheNameChangesNoRecord() = runTest {
        val id = rent()
        snooze(id, "2026-12-24")
        val before = f.db.reminderDao().getAll()

        f.recurring.editRule(id, RuleEdit(amount = Change(60_000L), payee = "Fake Landlord"), today)

        assertEquals(before, f.db.reminderDao().getAll())
    }

    @Test
    fun anApprovedReminderOffCancelsTheSnooze() = runTest {
        val id = rent()
        snooze(id, "2026-12-24")
        f.asMember()
        f.recurring.editRule(id, off, today)
        assertEquals(listOf("SNOOZED"), states())

        approveTheRequest()

        assertEquals(listOf("CANCELLED"), states())
    }

    @Test
    fun anApprovedNewDueDateCancelsTheSnooze() = runTest {
        val id = rent()
        snooze(id, "2027-02-04", cycle = 1)
        f.asMember()
        f.recurring.editRule(id, dueFrom("2027-02-03"), LocalDate.parse("2026-12-27")) // a new version from cycle 1
        assertEquals(listOf("SNOOZED"), states())

        approveTheRequest()

        assertEquals(listOf("CANCELLED"), states())
    }

    @Test
    fun anApprovedUndoSkipOfALiveRuleRemovesTheRecord() = runTest {
        val id = rent()
        f.recurring.skip(id, 0)
        f.asMember()
        f.recurring.undoSkip(id, 0)

        approveTheRequest()

        assertEquals(null, f.db.recurringDao().getCycle(id, 0))
    }

    @Test
    fun anUndoSkipIsNotApprovedOnceTheRuleIsDeleted() = runTest {
        val id = rent()
        f.recurring.skip(id, 0)
        f.asMember()
        f.recurring.undoSkip(id, 0)
        val request = pendingRequest()
        f.asAdmin()
        f.recurring.delete(id, keepOutstanding = false, today = today)

        try {
            approveTheRequest()
            fail("Expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("This repeating transaction was deleted, so a skipped date stays skipped.", e.message)
        }

        assertEquals(CycleState.SKIPPED, f.db.recurringDao().getCycle(id, 0)?.state)
        assertEquals(request, pendingRequest())
    }
}
