package com.homebudget.app.ui.recurring

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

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

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        provider = TestTodayProvider(today)
        runBlocking {
            val account = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            val rent = repos.categories().save(Category(name = "Rent", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
            // Monthly from Tue 10 Nov 2026: cycle 0 (10 Nov) and cycle 1 (10 Dec) are overdue, cycle 2 is Sun 10 Jan 2027.
            ruleId = db.insertRuleRows(listOf(account), rent, payee = "Sample Landlord").rule.id
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        jobs.forEach { it.cancel() }
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun newVm(handle: SavedStateHandle = SavedStateHandle()): RecurringCalendarViewModel {
        val vm = viewModels.track(RecurringCalendarViewModel(
            repos.recurring(), repos.accounts(), repos.categories(), repos.expenseFamily, provider,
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
        assertEquals(1, s.itemCounts[LocalDate.of(2026, 12, 10)])
        assertNotNull(s.dots[LocalDate.of(2026, 12, 10)])
        assertNull(s.dots[LocalDate.of(2026, 12, 11)])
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
}
