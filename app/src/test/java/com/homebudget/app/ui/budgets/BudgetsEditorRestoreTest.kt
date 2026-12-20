package com.homebudget.app.ui.budgets

import kotlinx.coroutines.flow.first
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.BudgetRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.BudgetLimit
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

/** The budget editor and the month on screen come back from the saved state. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BudgetsEditorRestoreTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var budgets: BudgetRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        budgets = BudgetRepository(db, repos.writer)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(handle: SavedStateHandle, space: SpaceProvider = SharedSpaceProvider) =
        viewModels.track(BudgetsViewModel(budgets, repos.categories(), repos.transactions(), UserMessages(), handle, space))

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test
    fun aNewEditorComesBackWithTheTypedSumAndTheChosenCategory() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startAdd(categoryId = 5)
        first.setEditorAmount("5000*2+")

        val e = vm(handle).editor.value
        assertEquals("5000*2+", e?.amountText)
        assertEquals(5L, e?.categoryId)
        assertEquals(0L, e?.editingId)
    }

    @Test
    fun aDismissedEditorStaysClosed() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startAdd()
        first.dismissEditor()
        assertNull(vm(handle).editor.value)
    }

    @Test
    fun anEditedBudgetComesBackWithItsId() {
        val month = YearMonth.now()
        val id = runBlocking { budgets.save(BudgetLimit(month = month, categoryId = null, limit = 40_000)) }
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startAdd()
        // Make the draft an edit of the saved budget, as startEdit would.
        handle["budgets_editor"] = """{"editingId":$id,"categoryId":null,"amountText":"450","privateSpace":false}"""

        val second = vm(handle)
        waitFor { second.editor.value != null }
        assertEquals(id, second.editor.value?.editingId)
        assertEquals("450", second.editor.value?.amountText)
    }

    @Test
    fun aBudgetThatNoLongerExistsClosesTheEditorQuietly() {
        val handle = SavedStateHandle()
        handle["budgets_editor"] = """{"editingId":8888,"categoryId":null,"amountText":"450","privateSpace":false}"""

        val vm = vm(handle)
        waitFor { handle.get<String>("budgets_editor") == null }
        assertNull(vm.editor.value)
    }

    @Test
    fun aDraftFromThePrivateSpaceIsNotRestoredIntoTheSharedSpace() {
        val handle = SavedStateHandle()
        val privateVm = vm(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.startAdd()
        privateVm.setEditorAmount("123")

        assertNull(vm(handle, FakeSpaceProvider(Space.SHARED)).editor.value)
        assertNull(handle.get<String>("budgets_editor"))
    }

    @Test
    fun theMonthOnScreenComesBack() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.previousMonth()
        first.previousMonth()
        val expected = YearMonth.now().minusMonths(2)

        val second = vm(handle)
        val collector = CoroutineScope(Dispatchers.Unconfined).launch { second.state.collect { } }
        try {
            waitFor { !second.state.value.loading && second.state.value.month == expected }
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun savingARestoredEditorBeforeTheFirstLoadUsesTheRestoredMonth() {
        val earlier = YearMonth.now().minusMonths(2)
        val handle = SavedStateHandle()
        handle["budgets_month"] = earlier.toString()
        handle["budgets_editor"] = """{"editingId":0,"categoryId":null,"amountText":"450","privateSpace":false}"""

        // Nothing collects the state, so it still says the current month.
        val restored = vm(handle)
        restored.saveEditor(2)
        waitFor { restored.editor.value == null }

        runBlocking {
            assertEquals(listOf(45_000L), budgets.observeForMonth(earlier).first().map { it.limit })
            assertTrue(budgets.observeForMonth(YearMonth.now()).first().isEmpty())
        }
    }

    @Test
    fun whenTheSpaceChangesWhileOpenNothingIsSavedAndTheEditorAndDraftAreCleared() {
        listOf(Space.PRIVATE to Space.SHARED, Space.SHARED to Space.PRIVATE).forEach { (from, to) ->
            val handle = SavedStateHandle()
            val space = FakeSpaceProvider(from)
            val open = vm(handle, space)
            open.startAdd()
            open.setEditorAmount("450")

            space.switchTo(to)
            open.setEditorAmount("4500")
            open.saveEditor(2)

            assertNull(open.editor.value)
            assertNull(handle.get<String>("budgets_editor"))
            assertTrue(runBlocking { budgets.observeForMonth(YearMonth.now()).first() }.isEmpty())
        }
    }
}
