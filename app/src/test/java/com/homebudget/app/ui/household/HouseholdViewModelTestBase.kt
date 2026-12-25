package com.homebudget.app.ui.household

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Fakes for stock and list, real categories, and the messages shown. Today is 20 Dec 2026. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class HouseholdViewModelTestBase {
    protected val stock = FakeStockRepository()
    protected val shopping = FakeShoppingRepository()
    protected val space = TestSpace()
    protected val today = TestTodayProvider(LocalDate.of(2026, 12, 20))
    protected val messages = UserMessages()
    protected val shown = mutableListOf<UserMessage>()
    protected lateinit var categories: CategoryRepository

    private val viewModels = TestViewModels()
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private lateinit var db: AppDatabase

    @Before
    fun setUpHousehold() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        categories = TestRepositories(db, Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC)).categories()
        scope.launch { messages.messages.collect { shown += it } }
    }

    @After
    fun tearDownHousehold() {
        viewModels.clear()
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    protected fun <T : ViewModel> track(vm: T): T = viewModels.track(vm)

    /** Keeps [flow] collected, as an open screen does. */
    protected fun collect(flow: Flow<*>) {
        scope.launch { flow.collect {} }
    }

    protected fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    /** For state checks: the first state comes from a database thread, so a later one may arrive a moment late. */
    protected fun eventually(check: () -> Unit) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            try {
                return check()
            } catch (_: Throwable) {
                Thread.sleep(10)
            }
        }
        check()
    }

    protected fun addCategory(name: String, iconKey: String = "misc"): Long = runBlocking {
        categories.save(Category(0, name, CategoryKind.EXPENSE, iconKey, 0xFF112233))
    }

    /** Taps the action of the last message, such as Undo. */
    protected fun tapLastAction() = runBlocking { shown.last().onAction!!.invoke() }
}
