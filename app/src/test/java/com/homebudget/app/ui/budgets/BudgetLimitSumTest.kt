package com.homebudget.app.ui.budgets

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

/** Typing a sum in the budget limit field. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BudgetLimitSumTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var budgets: BudgetRepository
    private lateinit var vm: BudgetsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        budgets = BudgetRepository(db, repos.writer)
        vm = viewModels.track(BudgetsViewModel(budgets, repos.categories(), repos.transactions(), UserMessages()))
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun stored(): List<Long> = runBlocking {
        budgets.observeForMonth(YearMonth.now()).first().map { it.limit }
    }

    private fun save(text: String) {
        vm.startAdd()
        vm.setEditorAmount(text)
        vm.saveEditor(2)
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && vm.editor.value != null && vm.editor.value?.error == null) {
            Thread.sleep(10)
        }
    }

    @Test
    fun aSumIsStoredAsItsResult() {
        save("5000*2")
        assertEquals(listOf(1_000_000L), stored())
    }

    @Test
    fun zeroKeepsTheBudgetMessage() {
        save("0")
        assertEquals("The limit must be greater than zero", vm.editor.value?.error)
        assertEquals(emptyList<Long>(), stored())
    }

    @Test
    fun divisionByZeroShowsTheSumWarning() {
        save("10/0")
        assertEquals("Can't divide by zero", vm.editor.value?.error)
        assertEquals(emptyList<Long>(), stored())
    }

    @Test
    fun unfinishedSumShowsTheWarning() {
        save("100+")
        assertEquals("Finish the sum, for example 150+50", vm.editor.value?.error)
        assertEquals(emptyList<Long>(), stored())
    }

    @Test
    fun emptyKeepsTheBudgetMessage() {
        save("")
        assertEquals("Enter the monthly limit", vm.editor.value?.error)
    }

    @Test
    fun commitReplacesASumAndTypingHidesUnfinished() {
        vm.startAdd()
        vm.setEditorAmount("100/3")
        vm.commitAmount(2)
        assertEquals("33.33", vm.editor.value?.amountText)
        assertNull(vm.typingWarning("100+", 2))
        assertEquals("Can't divide by zero", vm.typingWarning("10/0", 2))
    }
}
