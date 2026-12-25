package com.homebudget.app.ui.common

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.monthclose.MonthLock
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.ui.household.FakeShoppingRepository
import com.homebudget.app.ui.household.FakeStockRepository
import com.homebudget.app.ui.household.stockItem
import com.homebudget.app.ui.household.stockRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.YearMonth
import java.util.concurrent.CopyOnWriteArrayList

/** The Stock part's actions for one form, on the fakes. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class LineStockFormTest {
    @get:Rule val tmp = TemporaryFolder()

    private object NoLocks : MonthLockRepository {
        override fun observeLocks(): Flow<List<MonthLock>> = flowOf(emptyList())
        override fun observeClosed(month: YearMonth): Flow<Boolean> = flowOf(false)
        override suspend fun isClosed(month: YearMonth) = false
        override suspend fun close(month: YearMonth) = Unit
        override suspend fun reopen(month: YearMonth) = Unit
    }

    private val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val stock = FakeStockRepository()
    private val pantry = Category(1, "Fake pantry", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = true)
    private val travel = Category(2, "Fake travel", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = false)
    private val lines = MutableStateFlow(StockFormLines())
    private val events = CopyOnWriteArrayList<StockFormEvent>()
    @Volatile private var ui = LineStockUi()
    private lateinit var form: LineStockForm

    @Before
    fun setUp() {
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = io) { File(tmp.root, "s.preferences_pb") })
        runBlocking { settings.setHouseholdStock(true) }
        form = LineStockForm(StockFormTools(stock, FakeShoppingRepository(), settings, NoLocks), scope, SavedStateHandle()) { key, link ->
            lines.update { f -> f.copy(lines = f.lines + (key to f.lines.getValue(key).copy(link = link))) }
        }
        scope.launch { form.ui.collect { ui = it } }
        scope.launch { form.screens.collect { events += it } }
    }

    @After
    fun tearDown() {
        scope.cancel()
        io.cancel()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition())
    }

    /** One line "a" marked "Not a stock item", so the form is known to follow once its part is there. */
    private fun followLine(categoryId: Long = pantry.id) {
        lines.value = StockFormLines(
            mapOf("a" to stockLineInput("Fake rice", categoryId, null, null, null, null, NOT_STOCK_LINK, systemAdded = false, saved = null)),
            listOf(pantry, travel),
        )
        form.follow(lines)
        await { ui.parts["a"] == LineStock.NotStock }
    }

    private fun link() = lines.value.lines.getValue("a").link

    @Test
    fun aListThatFailedCanBeOpenedAgain() {
        stock.rows.value = listOf(stockRow("rice"))
        stock.failReads = true
        form.loadChoices()
        await { ui.choicesError == "Could not load your stock" }
        assertNull(ui.choices)

        stock.failReads = false
        form.loadChoices()
        await { ui.choices != null }
        assertEquals(listOf("rice"), ui.choices!!.map { it.uid })
        assertNull(ui.choicesError)
    }

    @Test
    fun choosingWithoutAListChangesNothing() {
        followLine()
        form.choose("a", "rice")
        assertEquals(NOT_STOCK_LINK, link())
        assertNull(ui.notice)
    }

    @Test
    fun aSecondAddToStockWhileTheFirstRunsDoesNothing() {
        followLine()
        stock.put(stockItem("rice"))
        stock.takenBack = "rice"
        val gate = CompletableDeferred<Unit>()
        stock.gate = gate
        form.addToStock("a")
        await { ui.busy }
        form.addToStock("a")
        gate.complete(Unit)
        await { !ui.busy }
        assertEquals(listOf("takeBackNotStock Fake rice"), stock.calls)
        assertEquals(pickedLink("rice"), link())
        assertEquals(listOf<StockFormEvent>(StockFormEvent.SetStock("rice")), events.toList())
    }

    /** Add to stock found no item, Add stock item made "rice", and the form gets it back. */
    private fun addNewItem(tracked: Boolean) {
        form.addToStock("a")
        await { events.isNotEmpty() && !ui.busy }
        assertTrue(events.single() is StockFormEvent.AddItem)
        stock.put(stockItem("rice", "Fake rice").copy(tracked = tracked))
        form.itemAdded("rice")
        assertEquals(pickedLink("rice"), link())
    }

    @Test
    fun anItemJustMadeShowsItsMarkAtOnce() {
        // The check never answers, so the mark can only come from the new item itself.
        stock.previewGate = CompletableDeferred()
        followLine()
        addNewItem(tracked = true)
        await { ui.marks["a"]?.itemUid == "rice" }
        assertNull(ui.notice)
    }

    @Test
    fun anItemJustMadeForAGroupThatIsOffSaysPurchasesDontUpdateIt() {
        followLine(travel.id)
        addNewItem(tracked = true)
        await { ui.notice == LineNotice("a", "Purchases don't update this item") }
        assertTrue(ui.marks.isEmpty())
    }

    @Test
    fun anItemJustMadeInAGroupThatIsOffSaysPurchasesDontUpdateIt() {
        followLine()
        addNewItem(tracked = false)
        await { ui.notice?.text == "Purchases don't update this item" }
    }

    @Test
    fun aNewItemThatCantBeReadIsStillLinked() {
        followLine()
        form.addToStock("a")
        await { events.isNotEmpty() && !ui.busy }
        stock.failReads = true
        form.itemAdded("rice")
        assertEquals(pickedLink("rice"), link())
        assertNull(ui.notice)
    }
}
