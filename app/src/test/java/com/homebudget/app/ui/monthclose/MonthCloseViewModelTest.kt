package com.homebudget.app.ui.monthclose

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.ui.common.UserMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class MonthCloseViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var fx: MonthCloseFixture

    @Before
    fun setUp() {
        // Unconfined, not a test dispatcher: the ViewModel's one-minute clock loop must not run on virtual time.
        Dispatchers.setMain(Dispatchers.Unconfined)
        fx = MonthCloseFixture(tmp.root)
    }

    @After
    fun tearDown() {
        fx.close()
        Dispatchers.resetMain()
    }

    /** Messages come after a settings write on another thread, so wait for them in real time. */
    private suspend fun awaitMessages(seen: List<UserMessage>, count: Int) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (seen.size < count) delay(10) }
    }

    @Test
    fun summaryMatchesFinanceRules() = runTest {
        fx.seedOctober()
        val vm = fx.viewModel()
        vm.loadSummary()
        val summary = vm.state.first { it.summaryReady }.summary
        assertEquals(3, summary.entryCount)
        assertEquals(0, summary.privateCount)

        val range = DateRange.month(fx.october)
        val expected = FinanceRules.summarize(fx.transactions.observeRange(range).first(), range)
        assertEquals(expected, summary.totals)
        assertEquals(50_000L, summary.totals.income)
        assertEquals(1_734L, summary.totals.netExpense)
        assertEquals(48_266L, summary.totals.netSavings)
    }

    @Test
    fun nothingIsReadForTheSummaryUntilTheDialogOpens() = runTest {
        fx.seedOctober()
        val vm = fx.viewModel()
        vm.state.first { it.month == fx.october && it.showReminder }
        assertFalse(vm.state.value.summaryReady)
        assertEquals(0, vm.state.value.summary.entryCount)
    }

    @Test
    fun privateEntriesAreCountedAsAnExtraWhilePrivateModeIsOff() = runTest {
        fx.seedOctober()
        fx.seedPrivateOctober(2)
        val vm = fx.viewModel()
        vm.loadSummary()
        val summary = vm.state.first { it.summaryReady }.summary
        assertEquals("shared entries only in the count", 3, summary.entryCount)
        assertEquals(2, summary.privateCount)
        assertEquals("totals stay of the shared space", 1_734L, summary.totals.netExpense)
    }

    @Test
    fun noPrivateExtraWhilePrivateModeIsOn() = runTest {
        fx.seedOctober()
        fx.seedPrivateOctober(2)
        fx.selectSpace(com.homebudget.app.data.settings.Space.PRIVATE)
        fx.settings.setPrivateMode(true)
        val vm = fx.viewModel()
        vm.loadSummary()
        val summary = vm.state.first { it.summaryReady }.summary
        assertEquals(2, summary.entryCount)
        assertEquals(0, summary.privateCount)
        assertEquals(200L, summary.totals.netExpense)
    }

    @Test
    fun monthToCloseFollowsTodayAcrossTheFirst() = runTest {
        val vm = fx.viewModel()
        assertEquals(fx.october, vm.state.value.month)

        fx.today.set(java.time.LocalDate.of(2026, 12, 1))
        assertEquals(java.time.YearMonth.of(2026, 11), vm.state.first { it.month != fx.october }.month)
    }

    @Test
    fun closeThenUndoReopens() = runTest {
        fx.seedOctober()
        val vm = fx.viewModel()
        val seen = mutableListOf<UserMessage>()
        backgroundScope.launch(Dispatchers.Unconfined) { fx.messages.messages.collect { seen.add(it) } }

        vm.closeNow()
        awaitMessages(seen, 1)
        val message = seen.single()
        assertEquals("October 2026 closed", message.text)
        assertEquals("Undo", message.actionLabel)

        message.onAction!!.invoke()
        assertFalse(fx.monthLocks.isClosed(fx.october))
        assertEquals("Undoing does not offer another Undo", 1, seen.size)
    }

    @Test
    fun reopenThenUndoCloses() = runTest {
        fx.seedOctober()
        fx.monthLocks.close(fx.october)
        val vm = fx.viewModel()
        vm.state.first { it.closed }
        val seen = mutableListOf<UserMessage>()
        backgroundScope.launch(Dispatchers.Unconfined) { fx.messages.messages.collect { seen.add(it) } }

        vm.reopen()
        awaitMessages(seen, 1)
        val message = seen.single()
        assertEquals("October 2026 reopened", message.text)
        assertEquals("Undo", message.actionLabel)

        message.onAction!!.invoke()
        assertTrue(fx.monthLocks.isClosed(fx.october))
    }

    @Test
    fun readOnlyMemberGetsAMessageInsteadOfACrash() = runTest {
        fx.seedOctober()
        fx.monthLocks.close(fx.october)
        fx.actAs(FamilyRole.READ_ONLY)
        val vm = fx.viewModel()
        vm.state.first { it.closed }
        val seen = mutableListOf<UserMessage>()
        backgroundScope.launch(Dispatchers.Unconfined) { fx.messages.messages.collect { seen.add(it) } }

        vm.reopen()
        awaitMessages(seen, 1)
        assertNotNull(seen.single().text)
        assertTrue(seen.single().actionLabel == null)
        assertTrue(fx.monthLocks.isClosed(fx.october))

        fx.actAs(FamilyRole.REVIEWER)
        vm.closeNow() // already closed: a no-op that must not crash either
        assertTrue(fx.monthLocks.isClosed(fx.october))
    }
}
