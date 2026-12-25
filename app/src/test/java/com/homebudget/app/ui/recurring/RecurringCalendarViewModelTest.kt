package com.homebudget.app.ui.recurring

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.repository.ReminderNotice
import com.homebudget.app.data.repository.ReminderRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.DayMark
import com.homebudget.app.domain.recurring.SnoozeOption
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.reminder.ReminderNotifier
import com.homebudget.app.reminder.ReminderRunner
import com.homebudget.app.reminder.ReminderScheduler
import com.homebudget.app.reminder.ReminderSource
import com.homebudget.app.reminder.ShownReminder
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.navigation.NavigationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Duration
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Collections

/**
 * The calendar view model against an in-memory database: browsing never writes (row 256 acceptance 4), the selection
 * survives recreation, and the groups, counts and sheet follow the pure rules. Today is Sun 13 Dec 2026. Made-up data.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class RecurringCalendarViewModelTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 13)
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var provider: TestTodayProvider
    private val jobs = mutableListOf<Job>()
    private var ruleId = 0L
    private val navigation = com.homebudget.app.ui.navigation.NavigationRequests()
    @get:Rule val tmp = TemporaryFolder()
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var settings: SettingsRepository
    private var accountId = 0L

    /** The cycle records seen by each reminder check, to tell a check made before a write. */
    private val checks = Collections.synchronizedList(mutableListOf<List<Int>>())

    private val reminderSource = object : ReminderSource {
        override suspend fun checkAndDeliver(now: ZonedDateTime, notificationsAllowed: Boolean): List<ReminderNotice> {
            checks += db.recurringDao().getCycles(ruleId).map { it.cycle }
            return emptyList()
        }

        override suspend fun nextFire(now: ZonedDateTime): ZonedDateTime? = null
        override suspend fun checkedUpTo(): Instant? = null
        override suspend fun stillApplies(ruleId: Long, cycle: Int, shownAsPrivate: Boolean, today: LocalDate) = true
    }

    private val notifier = object : ReminderNotifier {
        override fun canNotify() = true
        override fun show(notices: List<ReminderNotice>) = Unit
        override suspend fun removeOutdated(stillApplies: suspend (ShownReminder) -> Boolean) = Unit
        override fun removeAll() = Unit
    }

    private val scheduler = object : ReminderScheduler {
        override suspend fun reschedule(lateDelay: Duration) = Unit
        override suspend fun cancelAll() = Unit
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        provider = TestTodayProvider(today)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "c.preferences_pb") })
        runBlocking {
            val account = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            val rent = repos.categories().save(Category(name = "Rent", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
            accountId = account
            // Monthly from Tue 10 Nov 2026: cycle 0 (10 Nov) and cycle 1 (10 Dec) are overdue, cycle 2 is Sun 10 Jan 2027.
            ruleId = db.insertRuleRows(listOf(account), rent, payee = "Sample Landlord").rule.id
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        jobs.forEach { it.cancel() }
        scope.cancel()
        dsScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun newVm(handle: SavedStateHandle = SavedStateHandle()): RecurringCalendarViewModel {
        val vm = viewModels.track(RecurringCalendarViewModel(
            repos.recurring(), repos.accounts(), repos.categories(), repos.expenseFamily,
            ReminderRepository(db, repos.recurring(), settings, repos.monthLocks, clock),
            ReminderRunner(reminderSource, notifier, scheduler, clock), provider,
            SharedSpaceProvider, UserMessages(), handle, navigation,
        ))
        jobs += scope.launch { vm.state.collect { } }
        return vm
    }

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun ready(vm: RecurringCalendarViewModel) =
        assertTrue(waitUntil { vm.state.value.phase == CalendarPhase.READY })

    /** Every table browsing could touch, as stored values. */
    private fun snapshot(): List<Any> = runBlocking {
        listOf(
            db.recurringDao().getAll(), db.recurringDao().getAllVersions(), db.recurringDao().getAllCycles(),
            db.recurringDao().getAllPauses(), db.recurringDao().getAllMembers(),
            db.transactionDao().getAll(), db.entityVersionDao().getAll(),
        )
    }

    @Test
    fun browsingWritesNothing() {
        val vm = newVm()
        ready(vm)
        val before = snapshot()
        vm.selectDate(LocalDate.of(2026, 12, 10))
        vm.nextMonth()
        vm.previousMonth()
        vm.previousMonth()
        vm.toggleGroup(CalendarGroupKind.FOLLOWING_30_DAYS)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null })
        vm.closeSheet()
        vm.goToToday()
        assertTrue(waitUntil { vm.state.value.selected == today })
        assertEquals(before, snapshot())
    }

    @Test
    fun todayViewListsOverdueFoldedAndComingGroups() {
        val vm = newVm()
        ready(vm)
        val s = vm.state.value
        assertEquals("Upcoming Items", s.heading)
        assertEquals("Today, Sun 13 Dec 2026", CalendarText.headingSubtitle(s.view, today, java.util.Locale.ENGLISH))
        assertEquals(
            listOf(
                CalendarGroupKind.OVERDUE, CalendarGroupKind.COMING_SOON, CalendarGroupKind.WITHIN_ONE_WEEK,
                CalendarGroupKind.WITHIN_ONE_MONTH, CalendarGroupKind.WITHIN_ONE_YEAR,
            ),
            s.groups.map { it.kind },
        )
        val overdue = s.groups.first { it.kind == CalendarGroupKind.OVERDUE }
        assertTrue(overdue.expanded)
        assertEquals(2, overdue.itemCount)
        assertEquals("2 items", overdue.countLabel)
        val folded = overdue.rows.single() as FoldedRow
        assertEquals("Sample Landlord", folded.title)
        assertEquals(2, folded.count)
        assertEquals(CycleStatus.OVERDUE, folded.status)
        assertEquals(AmountDisplay.Multiple(2, 5_000), folded.amount)
        assertFalse(s.groups.first { it.kind == CalendarGroupKind.COMING_SOON }.expanded)
        // 10 Jan 2027 is the next cycle, in Within One Month.
        assertEquals(1, s.groups.first { it.kind == CalendarGroupKind.WITHIN_ONE_MONTH }.itemCount)
    }

    @Test
    fun anotherDateChangesTheViewAndKeepsTodayInTheState() {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 10))
        assertTrue(waitUntil { vm.state.value.selected == LocalDate.of(2026, 12, 10) })
        val s = vm.state.value
        assertEquals(today, s.today)
        assertEquals("Repeating Items As on Thu, 10 Dec 2026", CalendarText.heading(s.view, s.selected, java.util.Locale.ENGLISH))
        assertEquals(
            listOf(
                CalendarGroupKind.ON_THIS_DATE, CalendarGroupKind.FOLLOWING_7_DAYS,
                CalendarGroupKind.FOLLOWING_30_DAYS, CalendarGroupKind.FOLLOWING_YEAR,
            ),
            s.groups.map { it.kind },
        )
        assertEquals(1, s.groups.first { it.kind == CalendarGroupKind.ON_THIS_DATE }.itemCount)
        assertEquals(DayMark(1, CycleStatus.OVERDUE), s.marks[LocalDate.of(2026, 12, 10)])
        assertNull(s.marks[LocalDate.of(2026, 12, 11)])
        assertTrue(s.todayEnabled)
    }

    @Test
    fun selectionMonthAndOpenGroupsSurviveRecreation() {
        val handle = SavedStateHandle()
        val vm = newVm(handle)
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 10))
        vm.nextMonth()
        vm.toggleGroup(CalendarGroupKind.FOLLOWING_30_DAYS)
        vm.openSheet(ruleId, 1)

        // A new view model over the same saved state, as after the process or activity is recreated.
        val again = newVm(handle)
        ready(again)
        assertTrue(waitUntil { again.state.value.sheet != null })
        val s = again.state.value
        assertEquals(LocalDate.of(2026, 12, 10), s.selected)
        assertEquals(YearMonth.of(2027, 1), s.month)
        assertTrue(s.groups.first { it.kind == CalendarGroupKind.FOLLOWING_30_DAYS }.expanded)
        assertEquals("Sample Landlord", s.sheet?.title)
        assertEquals(1, s.sheet?.cycle)
    }

    @Test
    fun theForLineListsTheMembersInMemberOrder() {
        runBlocking {
            val family = repos.expenseFamily
            val asha = family.addPerson("Asha")
            val kabir = family.addPerson("Kabir")
            val riya = family.addPerson("Riya")
            family.reorderPeople(listOf(riya, asha, kabir))
            val ruleUid = db.recurringDao().getAll().single().uid
            db.recurringDao().insertMembers(
                listOf(kabir, asha, riya).map {
                    com.homebudget.app.data.db.RecurringRuleMemberEntity(ruleUid = ruleUid, personUid = it)
                },
            )
        }
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)

        fun forLine() = vm.state.value.sheet?.rows?.firstOrNull { it.label == "For" }?.text
        assertTrue(waitUntil { forLine() != null })
        assertEquals("Riya, Asha, Kabir", forLine())
    }

    @Test
    fun theViewFollowsTheNewDayAfterMidnightWhenTodayIsSelected() {
        val vm = newVm()
        ready(vm)
        provider.set(LocalDate.of(2026, 12, 14))
        assertTrue(waitUntil { vm.state.value.today == LocalDate.of(2026, 12, 14) && vm.state.value.selected == LocalDate.of(2026, 12, 14) })
    }

    @Test
    fun skipAndUndoSkipAreTheOnlyWritesAndCloseTheSheet() {
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.actions?.skip == true })
        vm.skip(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet == null })
        assertTrue(waitUntil { runBlocking { db.recurringDao().getCycles(ruleId) }.any { it.cycle == 1 } })
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.actions?.undoSkip == true })
        vm.undoSkip(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet == null })
        assertTrue(waitUntil { runBlocking { db.recurringDao().getCycles(ruleId) }.none { it.cycle == 1 } })
    }

    @Test
    fun aRecordedCycleHidesSkipKeepsRaiseAndAShownRefusalStaysInTheSheet() {
        runBlocking {
            db.recurringDao().insertCycle(
                com.homebudget.app.data.db.RecurringCycleEntity(
                    ruleId = ruleId, cycle = 1, state = com.homebudget.app.domain.recurring.CycleState.RECORDED,
                    createdAt = 1L, updatedAt = 1L,
                ),
            )
        }
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null })
        val a = vm.state.value.sheet!!.actions
        assertFalse("Skip is hidden for a recorded cycle", a.skip)
        assertTrue("Raise stays available", a.raise != RaiseKind.NONE && a.raiseEnabled)
        assertNull(vm.state.value.sheet?.error)

        // The repository still refuses; the refusal is shown inside the sheet, which stays open.
        vm.skip(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.error != null })
        assertEquals("This item was already added. Raise it again instead of skipping it.", vm.state.value.sheet?.error)
        assertEquals(
            com.homebudget.app.domain.recurring.CycleState.RECORDED,
            runBlocking { db.recurringDao().getCycle(ruleId, 1) }?.state,
        )

        vm.closeSheet()
        assertTrue(waitUntil { vm.state.value.sheet == null })
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null })
        assertNull("the error is cleared when the sheet is opened again", vm.state.value.sheet?.error)
    }

    @Test
    fun aReviewRequestMovesAnOpenCalendarBackToToday() {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        vm.nextMonth()
        assertTrue(waitUntil { vm.state.value.selected == LocalDate.of(2026, 12, 24) })
        navigation.open(com.homebudget.app.ui.navigation.NavigationRequest.RepeatingCalendar)
        assertTrue(waitUntil { vm.state.value.selected == today && vm.state.value.month == YearMonth.of(2026, 12) })
        assertEquals(CalendarView.UPCOMING, vm.state.value.view)
    }

    @Test
    fun noRulesShowsTheEmptyState() {
        runBlocking { db.recurringDao().deleteAll() }
        val vm = newVm()
        assertTrue(waitUntil { vm.state.value.phase == CalendarPhase.EMPTY })
    }

    // ---- Months and badges. ----

    @Test
    fun monthsKeepTheirMarksWhenMovingBetweenThem() {
        val vm = newVm()
        ready(vm)
        val december = mapOf(LocalDate.of(2026, 12, 10) to DayMark(1, CycleStatus.OVERDUE))
        assertEquals(december, vm.state.value.marks)
        vm.nextMonth()
        assertTrue(waitUntil { vm.state.value.month == YearMonth.of(2027, 1) })
        assertEquals(mapOf(LocalDate.of(2027, 1, 10) to DayMark(1, CycleStatus.FORECAST)), vm.state.value.marks)
        vm.previousMonth()
        vm.previousMonth()
        assertTrue(waitUntil { vm.state.value.month == YearMonth.of(2026, 11) })
        assertEquals(mapOf(LocalDate.of(2026, 11, 10) to DayMark(1, CycleStatus.OVERDUE)), vm.state.value.marks)
        vm.nextMonth()
        assertTrue(waitUntil { vm.state.value.month == YearMonth.of(2026, 12) })
        assertEquals(december, vm.state.value.marks)
    }

    @Test
    fun tappingDatesOfAMonthDoesNotWorkTheMarksOutAgain() {
        val vm = newVm()
        ready(vm)
        val marks = vm.state.value.marks
        vm.selectDate(LocalDate.of(2026, 12, 10))
        assertTrue(waitUntil { vm.state.value.selected == LocalDate.of(2026, 12, 10) })
        assertSame(marks, vm.state.value.marks)
    }

    @Test
    fun comingBackAfterAWhileKeepsTheShownContentWhileItReloads() {
        val time = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(time))
        val vm = viewModels.track(
            RecurringCalendarViewModel(
                repos.recurring(), repos.accounts(), repos.categories(), repos.expenseFamily,
                ReminderRepository(db, repos.recurring(), settings, repos.monthLocks, clock),
                ReminderRunner(reminderSource, notifier, scheduler, clock), provider,
                SharedSpaceProvider, UserMessages(), SavedStateHandle(), navigation,
            ),
        )
        val first = scope.launch { vm.state.collect { } }
        ready(vm)
        first.cancel()
        // Both sharing timeouts (the screen state, then the data) pass; cancelling runs on another thread.
        repeat(10) {
            time.advanceTimeBy(6_000)
            time.runCurrent()
            Thread.sleep(20)
        }
        runBlocking { repos.recurring().skip(ruleId, 1) }

        val phases = Collections.synchronizedList(mutableListOf<CalendarPhase>())
        jobs += scope.launch { vm.state.collect { phases += it.phase } }
        assertTrue(
            waitUntil {
                time.runCurrent()
                vm.state.value.groups.firstOrNull { it.kind == CalendarGroupKind.OVERDUE }?.itemCount == 1
            },
        )
        assertFalse("$phases", CalendarPhase.LOADING in phases)
    }

    // ---- A tapped notification. ----

    private fun opened(vm: RecurringCalendarViewModel, cycle: Int) =
        waitUntil { vm.state.value.sheet?.cycle == cycle && vm.state.value.selected == today }

    @Test
    fun aTappedItemOpensOverTodayWhenTheCalendarRequestComesAfterIt() {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        navigation.openCycleWhenReady(ruleId, 1)
        vm.openRequestedCycle()
        navigation.open(NavigationRequest.RepeatingCalendarItem)
        assertTrue(opened(vm, 1))
    }

    @Test
    fun aTappedItemOpensOverTodayWhenTheCalendarRequestComesFirst() {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        navigation.openCycleWhenReady(ruleId, 1)
        navigation.open(NavigationRequest.RepeatingCalendarItem)
        vm.openRequestedCycle()
        assertTrue(opened(vm, 1))
    }

    @Test
    fun aRequestForTheCalendarAloneClosesOpenDetailsAndShowsToday() {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null && vm.state.value.selected == LocalDate.of(2026, 12, 24) })
        navigation.open(NavigationRequest.RepeatingCalendar)
        assertTrue(waitUntil { vm.state.value.sheet == null && vm.state.value.selected == today })
    }

    @Test
    fun theRequestForATappedItemKeepsItsDetailsAfterTheyOpened() {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        navigation.openCycleWhenReady(ruleId, 1)
        vm.openRequestedCycle()
        assertTrue(opened(vm, 1))
        navigation.open(NavigationRequest.RepeatingCalendarItem)
        Thread.sleep(300)
        assertEquals(1, vm.state.value.sheet?.cycle)
    }

    @Test
    fun aTappedItemIsUsedOnce() {
        navigation.openCycleWhenReady(ruleId, 1)
        val vm = newVm()
        ready(vm)
        vm.openRequestedCycle()
        assertTrue(opened(vm, 1))
        vm.closeSheet()
        vm.openRequestedCycle()
        assertNull(navigation.cycleToOpen.value)
        Thread.sleep(300)
        assertNull(vm.state.value.sheet)
    }

    private fun staysOnTodayWithoutDetails(ruleId: Long, cycle: Int) {
        val vm = newVm()
        ready(vm)
        vm.selectDate(LocalDate.of(2026, 12, 24))
        navigation.openCycleWhenReady(ruleId, cycle)
        vm.openRequestedCycle()
        assertTrue(waitUntil { vm.state.value.selected == today })
        Thread.sleep(300)
        assertNull(vm.state.value.sheet)
        assertEquals(CalendarPhase.READY, vm.state.value.phase)
    }

    @Test
    fun anUnknownRuleLeavesTheCalendarOnToday() = staysOnTodayWithoutDetails(999, 0)

    @Test
    fun aCycleBeforeTheRuleStartsLeavesTheCalendarOnToday() = staysOnTodayWithoutDetails(ruleId, -1)

    @Test
    fun aPrivateItemLeavesTheSharedCalendarOnToday() {
        val private = runBlocking { db.insertRuleRows(listOf(accountId), null, payee = "Sample Private", isPrivate = true).rule.id }
        staysOnTodayWithoutDetails(private, 0)
    }

    // ---- Snooze. ----

    private fun delivered(cycle: Int) = runBlocking {
        db.reminderDao().insertAll(
            listOf(
                ReminderOccurrenceEntity(
                    ruleId = ruleId, cycle = cycle, kind = "DUE_DATE", state = "DELIVERED",
                    fireOn = today.toStoredDay(), deliveredOn = today.toStoredDay(), createdAt = 1, updatedAt = 1,
                ),
            ),
        )
    }

    @Test
    fun noSnoozeIsOfferedBeforeAReminderWasShown() {
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null })
        assertEquals(emptyList<SnoozeOption>(), vm.state.value.sheet?.snoozeOptions)
        vm.snooze(ruleId, 1, SnoozeOption.TOMORROW)
        assertTrue(waitUntil { vm.state.value.sheet?.error != null })
        assertEquals("Snooze is offered after a reminder of this item.", vm.state.value.sheet?.error)
    }

    @Test
    fun aSnoozedOverdueItemKeepsItsStatusAndBadgeAndShowsSnoozed() {
        delivered(1)
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.snoozeOptions == listOf(SnoozeOption.TOMORROW) })
        vm.snooze(ruleId, 1, SnoozeOption.TOMORROW)
        assertTrue(waitUntil { vm.state.value.sheet?.snoozed == true })
        assertEquals(CycleStatus.OVERDUE, vm.state.value.sheet?.status)
        assertEquals(
            CalendarText.remindsAgain(today.plusDays(1), today),
            vm.state.value.sheet?.remindsAgain,
        )
        fun fold() = vm.state.value.groups.first { it.kind == CalendarGroupKind.OVERDUE }.rows.single() as FoldedRow
        assertTrue(waitUntil { fold().snoozed })
        assertEquals(listOf(false, true), fold().subs.map { it.snoozed })
        assertEquals(CycleStatus.OVERDUE, fold().status)
        assertEquals(DayMark(1, CycleStatus.OVERDUE), vm.state.value.marks[LocalDate.of(2026, 12, 10)])
    }

    @Test
    fun aSnoozedForecastItemStaysForecast() {
        delivered(2)
        val vm = newVm()
        ready(vm)
        vm.nextMonth()
        vm.openSheet(ruleId, 2)
        assertTrue(waitUntil { vm.state.value.sheet?.snoozeOptions?.size == 3 })
        vm.snooze(ruleId, 2, SnoozeOption.TOMORROW)
        assertTrue(waitUntil { vm.state.value.sheet?.snoozed == true })
        assertEquals(CycleStatus.FORECAST, vm.state.value.sheet?.status)
        assertEquals(DayMark(1, CycleStatus.FORECAST), vm.state.value.marks[LocalDate.of(2027, 1, 10)])
    }

    @Test
    fun aRefusedSnoozeTimeIsShownInTheDetails() {
        delivered(1)
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null })
        vm.snooze(ruleId, 1, SnoozeOption.NEXT_WEEK)
        assertTrue(waitUntil { vm.state.value.sheet?.error != null })
        assertEquals("Choose another time to be reminded.", vm.state.value.sheet?.error)
    }

    // ---- Undo skip and deleted rules. ----

    @Test
    fun undoSkipChecksRemindersBeforeItWrites() {
        runBlocking { repos.recurring().skip(ruleId, 1) }
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.actions?.undoSkip == true })
        vm.undoSkip(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet == null })
        assertEquals("the check saw the skip still there", listOf(listOf(1)), checks.toList())
    }

    @Test
    fun aDeletedRuleKeepsItsSkippedDatesWithoutEditSkipOrUndoSkip() {
        runBlocking { repos.recurring().delete(ruleId, keepOutstanding = false, today = today) }
        val vm = newVm()
        ready(vm)
        assertEquals(DayMark(1, CycleStatus.SKIPPED), vm.state.value.marks[LocalDate.of(2026, 12, 10)])
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet != null })
        val a = vm.state.value.sheet!!.actions
        assertFalse(a.edit)
        assertFalse(a.skip)
        assertFalse(a.undoSkip)
        vm.undoSkip(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.error != null })
        assertEquals("This repeating transaction was deleted, so a skipped date stays skipped.", vm.state.value.sheet?.error)
    }

    @Test
    fun aKeptCycleOfADeletedRuleCanBeSkipped() {
        runBlocking { repos.recurring().delete(ruleId, keepOutstanding = true, today = today) }
        val vm = newVm()
        ready(vm)
        vm.openSheet(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet?.actions?.skip == true })
        assertFalse(vm.state.value.sheet!!.actions.edit)
        vm.skip(ruleId, 1)
        assertTrue(waitUntil { vm.state.value.sheet == null })
        assertEquals(CycleState.SKIPPED, runBlocking { db.recurringDao().getCycle(ruleId, 1) }?.state)
    }

    // ---- Income. ----

    @Test
    fun incomeSavedBeforeCyclesSaysReceivedAndLateCyclesSayLate() {
        val incomeRule = runBlocking {
            db.recurringDao().deleteAll()
            val pay = repos.categories().save(
                Category(name = "Pay", kind = CategoryKind.INCOME, iconKey = "home", colorArgb = 0xFF336699),
            )
            val id = db.insertRuleRows(listOf(accountId), pay, type = TransactionType.INCOME, payee = "Sample Employer").rule.id
            db.transactionDao().insert(
                TransactionEntity(
                    type = TransactionType.INCOME, amount = 5_000, accountId = accountId, toAccountId = null,
                    categoryId = pay, isRefund = false,
                    occurredAt = com.homebudget.app.data.db.FloatingTime.toStored(LocalDateTime.of(2026, 10, 10, 9, 0)),
                    note = "", payee = "", createdAt = 1, updatedAt = 1, recurringId = id,
                ),
            )
            id
        }
        val vm = newVm()
        ready(vm)
        val fold = vm.state.value.groups.first { it.kind == CalendarGroupKind.OVERDUE }.rows.single() as FoldedRow
        assertEquals(incomeRule, fold.ruleId)
        assertTrue(fold.dateLine, fold.dateLine.startsWith("2 late · oldest "))
        assertEquals(AmountDisplay.Multiple(2, 5_000), fold.amount)
        vm.selectDate(LocalDate.of(2026, 10, 10))
        assertTrue(waitUntil { vm.state.value.selected == LocalDate.of(2026, 10, 10) })
        val paid = vm.state.value.groups.first { it.kind == CalendarGroupKind.ON_THIS_DATE }.rows.single() as ItemRow
        assertEquals("Received " + CalendarText.rowDate(LocalDate.of(2026, 10, 10), today), paid.dateLine)
    }
}
