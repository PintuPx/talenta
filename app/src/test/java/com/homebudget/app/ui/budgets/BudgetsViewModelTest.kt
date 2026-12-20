package com.homebudget.app.ui.budgets

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Budgets screen rules of 0.5.0 A8.1: month from the today provider, spending without a budget, duplicate warning, active default. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BudgetsViewModelTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov = YearMonth.of(2026, 11)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var budgets: BudgetRepository
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val collectors = mutableListOf<Job>()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        budgets = BudgetRepository(db, repos.writer)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        collectors.forEach { it.cancel() }
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(today: TestTodayProvider, handle: SavedStateHandle = SavedStateHandle()): BudgetsViewModel {
        val vm = viewModels.track(BudgetsViewModel(budgets, repos.categories(), repos.transactions(), UserMessages(), handle, SharedSpaceProvider, today))
        collectors += scope.launch { vm.state.collect { } }
        waitFor { !vm.state.value.loading }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    /** Saving checks for a duplicate on a database thread, so the dialog state arrives a moment after the call. */
    private fun waitForDuplicate(vm: BudgetsViewModel) = waitFor { vm.duplicate.value != null }

    private fun expenseMainGroups() = runBlocking {
        repos.categories().observeCategories().first().filter { it.kind == CategoryKind.EXPENSE && it.parentId == null }
    }

    private fun limitsOf(month: YearMonth = nov) = runBlocking { budgets.observeForMonth(month).first() }

    @Test
    fun theMonthAndPerDayLeftComeFromTheTodayProviderAndMoveAcrossTheFirst() {
        runBlocking { budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 30_000)) }
        runBlocking { budgets.save(BudgetLimit(month = YearMonth.of(2026, 12), categoryId = null, limit = 31_000)) }
        val today = TestTodayProvider(LocalDate.of(2026, 11, 30))
        val vm = vm(today)
        assertEquals(nov, vm.state.value.month)
        assertEquals(30_000L, vm.state.value.overall?.status?.budget?.limit)

        today.set(LocalDate.of(2026, 12, 1))
        waitFor { vm.state.value.month == YearMonth.of(2026, 12) && vm.state.value.overall?.status?.budget?.limit == 31_000L }
        // 31 days left in December on the 1st: 31_000 / 31.
        assertEquals(1_000L, vm.state.value.dailyAllowance)
    }

    @Test
    fun isCurrentMonthFollowsTheTodayProviderNotTheSystemClock() {
        val today = TestTodayProvider(LocalDate.of(2026, 11, 30))
        val vm = vm(today)
        waitFor { !vm.state.value.loading }
        assertTrue(vm.state.value.isCurrentMonth)
        vm.previousMonth()
        waitFor { vm.state.value.month == YearMonth.of(2026, 10) && !vm.state.value.loading }
        assertFalse(vm.state.value.isCurrentMonth)
        today.set(LocalDate.of(2026, 12, 1))
        vm.nextMonth()
        waitFor { vm.state.value.month == nov && !vm.state.value.loading }
        assertFalse("November is no longer the current month on 1 Dec", vm.state.value.isCurrentMonth)
    }

    @Test
    fun aGroupWithARefundShowsItsNetTotalUnderSpendingWithoutABudget() {
        val home = expenseMainGroups().first()
        val cash = runBlocking { repos.accounts().observeAccounts().first().first().id }
        runBlocking {
            repos.transactions().save(
                Transaction(type = TransactionType.EXPENSE, amount = 10_000, accountId = cash, categoryId = home.id, occurredAt = LocalDateTime.of(2026, 11, 5, 9, 0)),
            )
            repos.transactions().save(
                Transaction(type = TransactionType.EXPENSE, amount = 4_000, accountId = cash, categoryId = home.id, isRefund = true, occurredAt = LocalDateTime.of(2026, 11, 8, 9, 0)),
            )
        }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))

        val row = vm.state.value.unbudgeted.single { it.category?.id == home.id }
        assertEquals(6_000L, row.amount)
    }

    @Test
    fun aBudgetedMainGroupLeavesNothingForItUnderSpendingWithoutABudget() {
        val home = expenseMainGroups().first()
        val cash = runBlocking { repos.accounts().observeAccounts().first().first().id }
        runBlocking {
            budgets.save(BudgetLimit(month = nov, categoryId = home.id, limit = 20_000))
            repos.transactions().save(
                Transaction(type = TransactionType.EXPENSE, amount = 10_000, accountId = cash, categoryId = home.id, occurredAt = LocalDateTime.of(2026, 11, 5, 9, 0)),
            )
        }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))
        assertTrue(vm.state.value.unbudgeted.none { it.category?.id == home.id })
    }

    @Test
    fun addingABudgetThatExistsAsksFirstAndSavesNothing() {
        val (a, _) = expenseMainGroups()
        runBlocking { budgets.save(BudgetLimit(month = nov, categoryId = a.id, limit = 20_000)) }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))

        vm.startAdd(a.id)
        vm.setEditorAmount("500")
        vm.saveEditor(2)
        waitForDuplicate(vm)

        assertNotNull(vm.duplicate.value)
        assertEquals(a.id, vm.duplicate.value?.categoryId)
        assertNotNull(vm.editor.value)
        assertEquals(listOf(20_000L), limitsOf().map { it.limit })
    }

    @Test
    fun cancelKeepsTheEditorAndChangesNothing() {
        val (a, _) = expenseMainGroups()
        runBlocking { budgets.save(BudgetLimit(month = nov, categoryId = a.id, limit = 20_000)) }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))
        vm.startAdd(a.id)
        vm.setEditorAmount("500")
        vm.saveEditor(2)
        waitForDuplicate(vm)

        vm.cancelDuplicate()

        assertNull(vm.duplicate.value)
        assertEquals("500", vm.editor.value?.amountText)
        assertEquals(listOf(20_000L), limitsOf().map { it.limit })
    }

    @Test
    fun openItClosesTheEditorAndOpensTheExistingBudget() {
        val (a, _) = expenseMainGroups()
        val existing = runBlocking { budgets.save(BudgetLimit(month = nov, categoryId = a.id, limit = 20_000)) }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))
        vm.startAdd(a.id)
        vm.setEditorAmount("500")
        vm.saveEditor(2)
        waitForDuplicate(vm)

        vm.openDuplicate()

        assertNull(vm.duplicate.value)
        assertEquals(existing, vm.editor.value?.editingId)
        assertEquals(a.id, vm.editor.value?.categoryId)
        assertEquals("200", vm.editor.value?.amountText)
        assertEquals(listOf(20_000L), limitsOf().map { it.limit })
    }

    @Test
    fun replaceOnAddGivesTheExistingBudgetTheNewLimit() {
        val (a, _) = expenseMainGroups()
        val existing = runBlocking { budgets.save(BudgetLimit(month = nov, categoryId = a.id, limit = 20_000)) }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))
        vm.startAdd(a.id)
        vm.setEditorAmount("500")
        vm.saveEditor(2)
        waitForDuplicate(vm)

        vm.replaceDuplicate(2)
        waitFor { vm.editor.value == null }

        assertNull(vm.duplicate.value)
        val saved = limitsOf().single()
        assertEquals(existing, saved.id)
        assertEquals(50_000L, saved.limit)
    }

    @Test
    fun editingABudgetOntoAnotherCategoryAsksAndReplaceRemovesTheEditedOne() {
        val (a, b) = expenseMainGroups()
        runBlocking {
            budgets.save(BudgetLimit(month = nov, categoryId = a.id, limit = 20_000))
            budgets.save(BudgetLimit(month = nov, categoryId = b.id, limit = 30_000))
        }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))
        val rowB = vm.state.value.rows.single { it.status.budget.categoryId == b.id }
        vm.startEdit(rowB)
        vm.setEditorCategory(a.id)
        vm.saveEditor(2)
        waitForDuplicate(vm)

        assertNotNull(vm.duplicate.value)
        assertEquals(2, limitsOf().size)

        vm.replaceDuplicate(2)
        waitFor { vm.editor.value == null }

        val left = limitsOf().single()
        assertEquals(a.id, left.categoryId)
        assertEquals(30_000L, left.limit)
    }

    @Test
    fun theDuplicateDialogComesBackAfterRotation() {
        val (a, _) = expenseMainGroups()
        runBlocking { budgets.save(BudgetLimit(month = nov, categoryId = a.id, limit = 20_000)) }
        val today = TestTodayProvider(LocalDate.of(2026, 11, 20))
        val handle = SavedStateHandle()
        val first = vm(today, handle)
        first.startAdd(a.id)
        first.setEditorAmount("500")
        first.saveEditor(2)
        waitForDuplicate(first)
        assertNotNull(first.duplicate.value)

        val second = vm(today, handle)
        assertEquals(first.duplicate.value, second.duplicate.value)
        assertEquals("500", second.editor.value?.amountText)
    }

    @Test
    fun aNewCategoryBudgetDefaultsToAnActiveCategory() {
        val groups = expenseMainGroups()
        val retired = groups.first()
        runBlocking {
            repos.categories().setActive(retired.id, false)
            budgets.save(BudgetLimit(month = nov, categoryId = null, limit = 90_000))
        }
        val vm = vm(TestTodayProvider(LocalDate.of(2026, 11, 20)))

        vm.startAdd()

        val chosen = vm.editor.value?.categoryId
        assertNotNull(chosen)
        assertNotEquals(retired.id, chosen)
        assertTrue(vm.state.value.categories.first { it.id == chosen }.active)
    }
}
