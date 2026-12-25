package com.homebudget.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.SyncStateEntity
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.ReminderRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.ReminderKind
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.recurring.ScheduleChange
import com.homebudget.app.domain.recurring.SnoozeOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertNotNull

/**
 * Delivery and snooze of reminders (0.6.0). Made-up rule: Rent, monthly, due 5 Jan 2027, bill date 10 days before
 * (26 Dec), Remind me 3 days before: bill reminder 23 Dec 09:00, due reminder 2 Jan 09:00.
 */
@RunWith(AndroidJUnit4::class)
class ReminderRepositoryTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private lateinit var reminders: ReminderRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r.preferences_pb") })
        recurring = repos.recurring()
        reminders = repository()
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    private fun repository(space: SpaceProvider? = null) =
        if (space == null) ReminderRepository(db, recurring, settings, repos.monthLocks, clock)
        else ReminderRepository(db, recurring, settings, repos.monthLocks, clock, space)

    private fun day(s: String) = LocalDate.parse(s)
    private fun now(s: String): ZonedDateTime = LocalDateTime.parse(s).atZone(ZoneOffset.UTC)

    private suspend fun rent(
        reminderDays: Int? = 3,
        billOffsetDays: Int? = 10,
        mode: ExecutionMode = ExecutionMode.ASK,
    ): Long = recurring.saveRule(
        RuleDraft(
            type = TransactionType.EXPENSE, amount = 50_000,
            accountId = repos.accounts().observeAccounts().first().first().id,
            categoryId = repos.categories().observeCategories().first().first { it.name == "Groceries" }.id,
            frequency = Frequency.MONTHLY, firstDue = LocalDateTime.parse("2027-01-05T09:00"),
            billOffsetDays = billOffsetDays, mode = mode, reminderDays = reminderDays,
        ),
    )

    /** A check two days before the first reminder, so that later ones have something to be after. */
    private suspend fun prime() {
        assertTrue(reminders.checkAndDeliver(now("2026-12-21T10:00"), true).isEmpty())
    }

    private suspend fun check(at: String, allowed: Boolean = true) = reminders.checkAndDeliver(now(at), allowed)

    private suspend fun rows(): List<ReminderOccurrenceEntity> = db.reminderDao().getAll()
    private suspend fun row(kind: ReminderKind) = rows().single { it.kind == kind.name }

    private suspend fun expectIntegrity(block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) { /* expected */ }
    }

    @Test
    fun theFirstCheckOfAPhoneSendsNoBacklog() = runTest {
        rent()
        assertTrue(check("2026-12-23T09:20").isEmpty())
        assertTrue(rows().isEmpty())
        assertEquals(Instant.parse("2026-12-23T09:20:00Z"), settings.remindersCheckedUpTo())
    }

    @Test
    fun aDueReminderIsReturnedOnceWithItsFacts() = runTest {
        val id = rent()
        prime()

        val notice = check("2026-12-23T09:20").single()

        assertEquals(id, notice.ruleId)
        assertEquals(0, notice.cycle)
        assertEquals(ReminderKind.BILL_DATE, notice.kind)
        assertFalse(notice.isPrivate)
        assertEquals(TransactionType.EXPENSE, notice.type)
        assertEquals("Groceries", notice.categoryName)
        assertEquals(day("2027-01-05"), notice.due)
        assertEquals(day("2026-12-26"), notice.billDate)
        assertFalse(notice.overdue)
        assertFalse(notice.addsOnOpen)
        assertEquals("DELIVERED", row(ReminderKind.BILL_DATE).state)
        assertEquals(day("2026-12-23").toStoredDay(), row(ReminderKind.BILL_DATE).deliveredOn)
        assertTrue(check("2026-12-23T11:00").isEmpty())
    }

    @Test
    fun twoChecksAtOnceDeliverOnce() = runTest {
        rent()
        prime()
        val other = repository()

        val sent = coroutineScope {
            listOf(reminders, other).map { async { it.checkAndDeliver(now("2026-12-23T09:20"), true) } }.awaitAll()
        }

        assertEquals(1, sent.sumOf { it.size })
        assertEquals(1, rows().size)
    }

    @Test
    fun withoutThePermissionNothingIsRecordedAndLaterNothingIsSent() = runTest {
        rent()
        prime()

        assertTrue(check("2026-12-23T09:20", allowed = false).isEmpty())
        assertTrue(rows().isEmpty())
        assertEquals(Instant.parse("2026-12-23T09:20:00Z"), settings.remindersCheckedUpTo())
        assertTrue(check("2026-12-23T10:00").isEmpty())
    }

    @Test
    fun nothingDueAtOrBeforeARestoreIsSent() = runTest {
        rent()
        prime()
        db.syncStateDao().upsert(
            SyncStateEntity("reminders_not_before", Instant.parse("2026-12-23T09:00:00Z").toEpochMilli().toString()),
        )

        assertTrue(check("2026-12-23T09:20").isEmpty())
        assertTrue(rows().isEmpty())
        assertEquals(ReminderKind.DUE_DATE, check("2027-01-02T09:20").single().kind)
    }

    @Test
    fun bothSpacesAreCheckedAndSnoozesStayInTheirSpace() = runTest {
        rent()
        val privateId = rent()
        val stored = db.recurringDao().getById(privateId)!!
        db.recurringDao().update(stored.copy(isPrivate = true))
        prime()

        val sent = check("2026-12-23T09:20")
        assertEquals(2, sent.size)
        assertEquals(privateId, sent.single { it.isPrivate }.ruleId)

        // The private entry can't be snoozed from the shared space.
        expectIntegrity { reminders.snooze(privateId, 0, SnoozeOption.TOMORROW, day("2026-12-23")) }
        val privateSpace = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        repository(privateSpace).snooze(privateId, 0, SnoozeOption.TOMORROW, day("2026-12-23"))

        assertTrue(reminders.observeSnoozed(Space.SHARED, day("2026-12-23")).first().isEmpty())
        assertEquals(listOf(privateId), reminders.observeSnoozed(Space.PRIVATE, day("2026-12-23")).first().map { it.ruleId })
    }

    @Test
    fun snoozeNeedsAShownReminderAndMovesTheSameRecord() = runTest {
        val id = rent()
        prime()
        expectIntegrity { reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2026-12-22")) }
        check("2026-12-23T09:20")
        val before = row(ReminderKind.BILL_DATE)

        reminders.snooze(id, 0, SnoozeOption.IN_3_DAYS, day("2026-12-23"))

        val after = row(ReminderKind.BILL_DATE)
        assertEquals(before.id, after.id)
        assertEquals("SNOOZED", after.state)
        assertEquals(day("2026-12-26").toStoredDay(), after.fireOn)
        assertEquals(day("2026-12-26"), reminders.observeSnoozed(Space.SHARED, day("2026-12-23")).first().single().fireOn)
        assertEquals(day("2026-12-26"), reminders.observeCycleReminder(id, 0, day("2026-12-23")).first().snoozedUntil)

        assertEquals(ReminderKind.BILL_DATE, check("2026-12-26T09:05").single().kind)
        assertEquals("DELIVERED", row(ReminderKind.BILL_DATE).state)
        assertTrue(reminders.observeSnoozed(Space.SHARED, day("2026-12-26")).first().isEmpty())
        assertEquals(1, rows().size)
    }

    @Test
    fun snoozeChoicesFollowTheDueDateAndTheDueRecordIsUsed() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        check("2027-01-02T09:20")
        val bill = row(ReminderKind.BILL_DATE)

        expectIntegrity { reminders.snooze(id, 0, SnoozeOption.NEXT_WEEK, day("2027-01-02")) }
        expectIntegrity { reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2027-01-05")) }
        assertEquals(
            listOf(SnoozeOption.TOMORROW),
            reminders.observeCycleReminder(id, 0, day("2027-01-06")).first().options,
        )
        expectIntegrity { reminders.snooze(id, 0, SnoozeOption.IN_3_DAYS, day("2027-01-06")) }

        reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2027-01-06"))

        assertEquals(bill, row(ReminderKind.BILL_DATE))
        assertEquals("SNOOZED", row(ReminderKind.DUE_DATE).state)
        val overdue = check("2027-01-07T09:05").single()
        assertTrue(overdue.overdue)
    }

    @Test
    fun aSnoozedBillReminderDroppedForTheDueOneStopsWaiting() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        reminders.snooze(id, 0, SnoozeOption.IN_3_DAYS, day("2026-12-23"))
        check("2026-12-26T09:05")
        reminders.snooze(id, 0, SnoozeOption.NEXT_WEEK, day("2026-12-26"))

        val sent = check("2027-01-02T09:05")

        assertEquals(listOf(ReminderKind.DUE_DATE), sent.map { it.kind })
        assertEquals("CANCELLED", row(ReminderKind.BILL_DATE).state)
    }

    @Test
    fun aPauseCancelsTheSnoozesOfThePausedCycles() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2026-12-23"))

        recurring.pause(id, day("2026-12-23"))

        assertEquals("CANCELLED", row(ReminderKind.BILL_DATE).state)
        assertTrue(check("2026-12-24T09:05").isEmpty())
    }

    @Test
    fun aDeleteCancelsSnoozesFromItsEndOnAndDeletesNoRecord() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2026-12-23"))

        // Cycle 0 has not opened yet, so the rule ends before it.
        recurring.delete(id, keepOutstanding = true, today = day("2026-12-23"))

        assertEquals("CANCELLED", row(ReminderKind.BILL_DATE).state)
        assertTrue(check("2026-12-24T09:05").isEmpty())
    }

    @Test
    fun aKeptCycleKeepsItsSnoozeAfterADelete() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        reminders.snooze(id, 0, SnoozeOption.IN_3_DAYS, day("2026-12-23"))
        check("2026-12-26T09:05")
        reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2026-12-26"))

        recurring.delete(id, keepOutstanding = true, today = day("2026-12-26"))

        assertEquals("SNOOZED", row(ReminderKind.BILL_DATE).state)
        assertEquals(id, check("2026-12-27T09:05").single().ruleId)
    }

    @Test
    fun aShownReminderAppliesUntilItsCycleIsDoneWith() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        assertTrue(reminders.stillApplies(id, 0, false, day("2026-12-23")))

        recurring.skip(id, 0)

        assertFalse(reminders.stillApplies(id, 0, false, day("2026-12-23")))
        assertTrue(reminders.stillApplies(id, 1, false, day("2026-12-23")))
        assertFalse(reminders.stillApplies(id + 1, 0, false, day("2026-12-23")))
    }

    @Test
    fun aRuleChangeIsAnnounced() = runTest {
        val id = rent()
        val seen = Channel<Unit>(Channel.UNLIMITED)
        val job = launch(Dispatchers.Default) { reminders.observeChanges().collect { seen.send(Unit) } }
        withContext(Dispatchers.Default) {
            withTimeout(10_000) { seen.receive() } // the start
            recurring.skip(id, 0)
            withTimeout(10_000) { seen.receive() }
        }
        job.cancel()
    }

    @Test
    fun aSkippedCycleSendsNothing() = runTest {
        val id = rent()
        prime()
        recurring.skip(id, 0)
        assertTrue(check("2026-12-23T09:20").isEmpty())
    }

    @Test
    fun automaticallyAddIsAnnouncedOnlyOnTheDueDay() = runTest {
        rent(reminderDays = 0, billOffsetDays = null, mode = ExecutionMode.AUTO)
        prime()
        assertTrue(check("2027-01-05T09:05").single().addsOnOpen)
    }

    @Test
    fun anEntryAddedOnceBeforeIsNotAnnouncedAsAddedAgain() = runTest {
        val id = rent(reminderDays = 0, billOffsetDays = null, mode = ExecutionMode.AUTO)
        db.recurringDao().insertCycle(
            RecurringCycleEntity(ruleId = id, cycle = 0, state = CycleState.RECORDED, createdAt = 1, updatedAt = 1),
        )
        prime()
        assertFalse(check("2027-01-05T09:05").single().addsOnOpen)
    }

    @Test
    fun aNameShownBeforeTheEntryBecamePrivateIsOutOfDate() = runTest {
        val id = rent()
        makePrivate(id)
        assertFalse(reminders.stillApplies(id, 0, shownAsPrivate = false, today = day("2026-12-23")))
        assertTrue(reminders.stillApplies(id, 0, shownAsPrivate = true, today = day("2026-12-23")))
    }

    @Test
    fun theCurrentNoticeFollowsTheNameAndTheDueDate() = runTest {
        val id = rent()
        prime()
        assertNull("nothing delivered", reminders.currentNotice(id, 0, false, day("2026-12-23")))
        check("2026-12-23T09:20")

        recurring.editRule(id, RuleEdit(payee = "Flat rent"), day("2026-12-20"))
        recurring.editRule(
            id,
            RuleEdit(schedule = ScheduleChange(LocalDateTime.parse("2027-01-12T09:00"), Frequency.MONTHLY, 1)),
            day("2026-12-20"),
        )

        val notice = reminders.currentNotice(id, 0, false, day("2026-12-23"))!!
        assertEquals("Flat rent", notice.payee)
        assertEquals(day("2027-01-12"), notice.due)
        assertEquals(ReminderKind.BILL_DATE, notice.kind)
        assertEquals(1, rows().size)
    }

    @Test
    fun noCurrentNoticeWhenPaidSkippedOrPrivate() = runTest {
        val paid = rent()
        val skipped = rent()
        val hidden = rent()
        prime()
        check("2026-12-23T09:20")
        val today = day("2026-12-23")
        assertNull(reminders.currentNotice(hidden, 0, shownAsPrivate = true, today = today))

        // Paid = an entry is linked to the cycle. A RECORDED record alone means that its entry was deleted.
        db.recurringDao().insertCycle(
            RecurringCycleEntity(ruleId = paid, cycle = 0, state = CycleState.RECORDED, createdAt = 1, updatedAt = 1),
        )
        assertNotNull("its entry was deleted", reminders.currentNotice(paid, 0, false, today))
        val version = db.recurringDao().getVersions(paid).single()
        db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 50_000, accountId = version.accountId, toAccountId = null,
                categoryId = version.categoryId, isRefund = false, occurredAt = version.startAt, note = "", payee = "",
                createdAt = 1, updatedAt = 1, recurringId = paid, recurringCycle = 0,
            ),
        )
        recurring.skip(skipped, 0)
        makePrivate(hidden)

        for (id in listOf(paid, skipped, hidden)) assertNull(reminders.currentNotice(id, 0, false, today))
    }

    // ---- Failures ----

    @Test
    fun oneFailingReminderDoesNotLoseTheOthersAndIsTriedAgain() = runTest {
        val first = rent()
        val second = rent()
        prime()
        val before = settings.remindersCheckedUpTo()
        val sql = db.openHelper.writableDatabase
        sql.execSQL(
            "CREATE TRIGGER refuse BEFORE INSERT ON reminder_occurrences WHEN NEW.rule_id = $second " +
                "BEGIN SELECT RAISE(ABORT, 'made-up failure'); END",
        )

        assertEquals(first, check("2026-12-23T09:20").single().ruleId)
        assertEquals("the failed one is still open", before, settings.remindersCheckedUpTo())

        sql.execSQL("DROP TRIGGER refuse")
        assertEquals(second, check("2026-12-23T09:35").single().ruleId)
        assertEquals(Instant.parse("2026-12-23T09:35:00Z"), settings.remindersCheckedUpTo())
    }

    @Test
    fun aFailedCheckedUpToWriteStillReturnsTheNoticesOnce() = runTest {
        rent()
        val store = FailingPreferences()
        val failing = ReminderRepository(db, recurring, SettingsRepository(store), repos.monthLocks, clock)
        failing.checkAndDeliver(now("2026-12-21T10:00"), true)
        store.fails = true

        assertEquals(1, failing.checkAndDeliver(now("2026-12-23T09:20"), true).size)
        assertTrue(failing.checkAndDeliver(now("2026-12-23T09:35"), true).isEmpty())
    }

    private class FailingPreferences(private val real: InMemoryPreferences = InMemoryPreferences()) :
        DataStore<Preferences> by real {
        var fails = false

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            if (fails) throw IOException("made-up failure") else real.updateData(transform)
    }

    // ---- Changes during the day, posting, closed months ----

    @Test
    fun aRuleAddedAfterACheckBringsNoReminderForAnEarlierTimeOfToday() = runTest {
        check("2026-12-23T08:30")
        // What `changingRules` does before the write.
        check("2026-12-23T14:00")
        rent()
        assertTrue(check("2026-12-23T14:01").isEmpty())
    }

    @Test
    fun aPauseAndResumeOnOneDaySendsNothingFromBefore() = runTest {
        val id = rent()
        prime()
        check("2026-12-23T09:20")
        reminders.snooze(id, 0, SnoozeOption.TOMORROW, day("2026-12-23"))
        recurring.pause(id, day("2026-12-23"))
        recurring.resume(id, day("2026-12-23"))
        assertTrue(check("2026-12-24T09:05").isEmpty())
        assertEquals("the due reminder still comes", ReminderKind.DUE_DATE, check("2027-01-02T09:05").single().kind)
    }

    @Test
    fun aClockMovedForwardAndBackShowsAReminderOnce() = runTest {
        rent()
        prime()
        assertEquals(1, check("2026-12-23T09:20").size)
        assertTrue(check("2026-12-22T10:00").isEmpty())
        assertTrue(check("2026-12-23T09:20").isEmpty())
    }

    private suspend fun makePrivate(id: Long) =
        db.recurringDao().update(db.recurringDao().getById(id)!!.copy(isPrivate = true))

    private suspend fun dueDayRule() = rent(reminderDays = 0, billOffsetDays = null, mode = ExecutionMode.AUTO)

    @Test
    fun anEntryAddedFirstBringsNoReminder() = runTest {
        dueDayRule()
        prime()
        assertEquals(1, recurring.postDue(day("2027-01-05")).posted)
        assertTrue(check("2027-01-05T09:05").isEmpty())
        assertEquals(1, db.transactionDao().getAll().size)
    }

    @Test
    fun aReminderFirstStillGivesOneEntry() = runTest {
        dueDayRule()
        prime()
        assertEquals(1, check("2027-01-05T09:05").size)
        assertTrue("a reminder adds nothing", db.transactionDao().getAll().isEmpty())
        assertEquals(1, recurring.postDue(day("2027-01-05")).posted)
        assertEquals(0, recurring.postDue(day("2027-01-05")).posted)
        assertEquals(1, db.transactionDao().getAll().size)
    }

    @Test
    fun severalDueCyclesAreNotAnnouncedAsAddedAndNoneIsAdded() = runTest {
        dueDayRule()
        prime()
        assertFalse(check("2027-02-05T09:05").single().addsOnOpen)
        assertEquals(0, recurring.postDue(day("2027-02-05")).posted)
    }

    @Test
    fun aClosedMonthIsNotAnnouncedAsAdded() = runTest {
        dueDayRule()
        prime()
        repos.monthLocks.close(YearMonth.of(2027, 1))
        assertFalse(check("2027-01-05T09:05").single().addsOnOpen)
        assertEquals(0, recurring.postDue(day("2027-01-05")).posted)
    }

    @Test
    fun aPrivateEntryIsNotAnnouncedAsAdded() = runTest {
        makePrivate(dueDayRule())
        prime()
        assertFalse(check("2027-01-05T09:05").single().addsOnOpen)
    }

    @Test
    fun theNextWakeUpIsTheNextReminder() = runTest {
        assertNull(reminders.nextFire(now("2026-12-22T10:00")))
        rent()
        assertEquals(now("2026-12-23T09:00"), reminders.nextFire(now("2026-12-22T10:00")))
    }
}
