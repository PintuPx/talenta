package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.VersionFacts
import com.homebudget.app.data.TestTodayProvider
import java.time.LocalDate
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.PauseRules
import com.homebudget.app.ui.TestViewModels
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse

/** Repeat schedule handling when a repeating rule is opened in [EditTransactionViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionRepeatScheduleTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val startAt = LocalDateTime.of(2026, 12, 1, 9, 0)

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var categoryId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            categoryId = repos.categories().save(
                Category(name = "Rent", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699),
            )
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun seedRule(frequency: Frequency, interval: Int): Long = runBlocking {
        recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 12_345, accountId = accountId, categoryId = categoryId,
                frequency = frequency, interval = interval, firstDue = startAt,
            ),
        )
    }

    private fun open(ruleId: Long, today: LocalDate = LocalDate.of(2026, 11, 20)): EditTransactionViewModel {
        val handle = SavedStateHandle(
            mapOf("id" to 0L, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to ruleId, "repeat" to false),
        )
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(),
            todayProvider = TestTodayProvider(today),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        awaitLoaded(vm)
        return vm
    }

    private fun awaitLoaded(vm: EditTransactionViewModel) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty()) return
            Thread.sleep(10)
        }
        throw AssertionError("form did not finish loading")
    }

    private fun saveAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.save()
        withTimeout(10_000) { vm.done.first() }
    }

    /** The rule's latest version as stored. */
    private fun stored(id: Long): VersionFacts = runBlocking {
        val rule = recurring.observeRule(id).first()
        assertNotNull(rule)
        rule!!.versions.last()
    }

    @Test
    fun ruleWithUnlistedScheduleLoadsAsCustomSchedule() {
        val vm = open(seedRule(Frequency.MONTHLY, 4))

        val s = vm.state.value
        assertEquals(RepeatSchedule(Frequency.MONTHLY, 4), s.customSchedule)
        assertEquals("Every 4 months", s.repeatLabel)
    }

    @Test
    fun weeklyEveryThreeWeeksLoadsAsCustomSchedule() {
        val vm = open(seedRule(Frequency.WEEKLY, 3))

        assertEquals(RepeatSchedule(Frequency.WEEKLY, 3), vm.state.value.customSchedule)
        assertEquals("Every 3 weeks", vm.state.value.repeatLabel)
    }

    @Test
    fun savingWithoutChangingRepeatKeepsCustomSchedule() {
        val id = seedRule(Frequency.MONTHLY, 4)
        val vm = open(id)

        saveAndWait(vm)

        val rule = stored(id)
        assertEquals(Frequency.MONTHLY, rule.frequency)
        assertEquals(4, rule.interval)
        assertEquals(12_345L, rule.amount)
    }

    @Test
    fun choosingListedRepeatClearsCustomScheduleAndIsSaved() {
        val id = seedRule(Frequency.MONTHLY, 4)
        val vm = open(id)

        vm.setRepeat(RepeatOption.QUARTERLY)

        assertNull(vm.state.value.customSchedule)
        assertEquals("Every 3 months", vm.state.value.repeatLabel)
        saveAndWait(vm)
        val rule = stored(id)
        assertEquals(Frequency.MONTHLY, rule.frequency)
        assertEquals(3, rule.interval)
    }

    @Test
    fun ruleWithListedMonthlyScheduleHasNoCustomSchedule() {
        val vm = open(seedRule(Frequency.MONTHLY, 1))

        assertNull(vm.state.value.customSchedule)
        assertEquals(RepeatOption.MONTHLY, vm.state.value.repeat)
        assertEquals("Every month", vm.state.value.repeatLabel)
    }

    @Test
    fun ruleWithOtherListedSchedulesHasNoCustomSchedule() {
        val quarterly = open(seedRule(Frequency.MONTHLY, 3))
        assertNull(quarterly.state.value.customSchedule)
        assertEquals(RepeatOption.QUARTERLY, quarterly.state.value.repeat)

        val biweekly = open(seedRule(Frequency.WEEKLY, 2))
        assertNull(biweekly.state.value.customSchedule)
        assertEquals(RepeatOption.BIWEEKLY, biweekly.state.value.repeat)

        val bimonthly = open(seedRule(Frequency.MONTHLY, 2))
        assertNull(bimonthly.state.value.customSchedule)
        assertEquals(RepeatOption.BIMONTHLY, bimonthly.state.value.repeat)
        assertEquals("Every 2 months", bimonthly.state.value.repeatLabel)
    }

    private fun facts(id: Long) = runBlocking { recurring.observeRule(id).first()!! }

    private fun seed(first: LocalDateTime, members: Set<String> = emptySet()): Long = runBlocking {
        recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 12_345, accountId = accountId, categoryId = categoryId,
                frequency = Frequency.MONTHLY, firstDue = first, memberUids = members,
            ),
        )
    }

    private fun pay(ruleId: Long, cycle: Int, at: LocalDateTime) = runBlocking {
        recurring.saveForCycle(
            Transaction(type = TransactionType.EXPENSE, amount = 12_345, accountId = accountId, categoryId = categoryId, occurredAt = at),
            ruleId, cycle,
        )
    }

    private fun confirmAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.confirmRuleChanges()
        withTimeout(10_000) { vm.done.first() }
    }

    @Test
    fun unchangedSaveWritesNoNewVersion() {
        val id = seed(startAt)
        saveAndWait(open(id))
        assertEquals(1, facts(id).versions.size)
        assertEquals(startAt, facts(id).versions.single().startAt)
    }

    @Test
    fun pausedRuleStaysPausedAfterAnEdit() {
        val id = seed(startAt)
        runBlocking { recurring.pause(id, LocalDate.of(2026, 11, 20)) }
        val vm = open(id)
        assertTrue(vm.state.value.paused)
        vm.setNote("Changed")
        saveAndWait(vm)
        assertTrue(PauseRules.openPause(facts(id)) != null)
        assertEquals("Changed", facts(id).versions.last().note)
    }

    @Test
    fun pauseAndResumeUpdateTheBanner() {
        val id = seed(startAt)
        val vm = open(id)
        assertFalse(vm.state.value.paused)
        vm.pauseRule()
        assertTrue(kitWait { vm.state.value.paused })
        assertTrue(vm.state.value.pausedSince != null)
        vm.resumeRule()
        assertTrue(kitWait { !vm.state.value.paused })
    }

    @Test
    fun aTapOnResumeWhilePauseIsRunningIsIgnored() {
        val id = seed(startAt)
        val vm = open(id)
        vm.pauseRule()
        vm.resumeRule() // pause has not returned yet: this tap is ignored
        vm.pauseRule()
        assertTrue(kitWait { vm.state.value.paused })
        Thread.sleep(300)
        assertTrue("resume was ignored while pause ran", vm.state.value.paused)
        assertEquals(1, runBlocking { db.recurringDao().getAllPauses() }.size)
    }

    private fun kitWait(cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(10)
        }
        return cond()
    }

    @Test
    fun day31IsKeptWhenAnEarlierCycleWasPaid() {
        val id = seed(LocalDateTime.of(2027, 1, 31, 9, 0))
        pay(id, 0, LocalDateTime.of(2027, 1, 31, 9, 0))
        val vm = open(id, today = LocalDate.of(2027, 2, 1))
        assertEquals(LocalDate.of(2027, 2, 28), vm.state.value.date)
        vm.setAmount("200")
        vm.save()
        // The edit starts at cycle 1: earlier cycles keep the old amount, so it asks first (Q10).
        assertEquals(SaveDialog.RULE_CHANGES, vm.state.value.pendingDialog)
        val text = vm.state.value.ruleConfirmText.orEmpty()
        assertTrue(text, text.startsWith("From Sun, 28 Feb 2027"))
        assertTrue(text, text.contains("Earlier dates keep"))
        confirmAndWait(vm)
        val rule = facts(id)
        assertEquals(2, rule.versions.size)
        assertEquals(1, rule.versions.last().effectiveFrom)
        assertEquals(LocalDate.of(2027, 3, 31), CycleSchedule.dueAt(rule, 2).toLocalDate())
        assertEquals(20_000L, rule.versions.last().amount)
        assertEquals(12_345L, rule.versions.first().amount)
    }

    @Test
    fun editBeforeAnyCycleStartedAsksNothing() {
        val id = seed(startAt)
        val vm = open(id)
        vm.setAmount("200")
        saveAndWait(vm)
        assertEquals(1, facts(id).versions.size)
        assertEquals(20_000L, facts(id).versions.single().amount)
    }

    @Test
    fun aNextDateOnOrBeforeTodayIsRefusedAndNovemberKeepsOneRent() {
        val id = seed(LocalDateTime.of(2026, 11, 5, 9, 0))
        pay(id, 0, LocalDateTime.of(2026, 11, 5, 9, 0))
        val vm = open(id, today = LocalDate.of(2026, 11, 10))
        assertEquals(LocalDate.of(2026, 12, 5), vm.state.value.date)
        vm.setDate(LocalDate.of(2026, 11, 1))
        vm.save()
        assertEquals("Pick a date after Tue, 10 Nov 2026.", vm.state.value.scheduleError)
        assertEquals(1, facts(id).versions.size)
        assertEquals(1, facts(id).linked.size)
        // Moving the date back clears the message.
        vm.setDate(LocalDate.of(2026, 12, 6))
        assertEquals(null, vm.state.value.scheduleError)
    }

    @Test
    fun automaticallyAddWithAVariableAmountCannotBeSaved() {
        val id = seed(startAt)
        val vm = open(id)
        vm.setAmountMode(AmountMode.VARIABLE)
        vm.setExecutionMode(ExecutionMode.AUTO)
        assertTrue(vm.state.value.autoNeedsFixed)
        assertTrue(vm.state.value.saveBlocked)
        vm.save()
        assertEquals(AUTO_NEEDS_FIXED, vm.state.value.generalError)
        assertEquals(AmountMode.FIXED, facts(id).versions.last().amountMode)
        vm.setExecutionMode(ExecutionMode.ASK)
        assertFalse(vm.state.value.saveBlocked)
    }

    @Test
    fun executionModeIsSavedWithTheRule() {
        val id = seed(startAt)
        val vm = open(id)
        vm.setExecutionMode(ExecutionMode.AUTO)
        saveAndWait(vm)
        assertEquals(ExecutionMode.AUTO, facts(id).mode)
    }

    @Test
    fun aNewVariableRuleSavesWithoutAnEstimate() {
        val vm = open(0)
        vm.setAccount(accountId)
        vm.setCategory(categoryId)
        vm.setRepeat(RepeatOption.MONTHLY)
        vm.setAmountMode(AmountMode.VARIABLE)
        vm.setBillOffsetDays(5)
        saveAndWait(vm)
        val rule = runBlocking {
            recurring.observeCalendar(com.homebudget.app.data.settings.Space.SHARED, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1), LocalDate.of(2026, 11, 20)).first()
        }.single()
        val v = rule.versions.single()
        assertEquals(AmountMode.VARIABLE, v.amountMode)
        assertEquals(null, v.amount)
        assertEquals(5, v.billOffsetDays)
    }

    @Test
    fun aRefundCannotBeVariable() {
        val vm = open(0)
        vm.setRepeat(RepeatOption.MONTHLY)
        vm.setRefund(true)
        vm.setAmountMode(AmountMode.VARIABLE)
        assertEquals(AmountMode.FIXED, vm.state.value.amountMode)
    }

    @Test
    fun forPeopleOfAnExpenseRuleAreLoadedAndSaved() {
        val a = runBlocking { repos.expenseFamily.addPerson("Fake Person A") }
        val b = runBlocking { repos.expenseFamily.addPerson("Fake Person B") }
        val id = seed(startAt, members = setOf(a))
        val vm = open(id)
        assertEquals(setOf(a), vm.state.value.selectedFamilyMemberUids)
        vm.toggleFamilyMember(b)
        saveAndWait(vm)
        assertEquals(setOf(a, b), facts(id).memberUids)
    }

    @Test
    fun deleteWithOutstandingItemsKeepsOrSkipsThem() {
        val keep = seed(LocalDateTime.of(2026, 11, 5, 9, 0))
        val vmKeep = open(keep)
        assertEquals(listOf(LocalDate.of(2026, 11, 5)), vmKeep.state.value.ruleOutstanding)
        runBlocking {
            vmKeep.delete(keepOutstanding = true)
            withTimeout(10_000) { vmKeep.done.first() }
        }
        assertTrue(facts(keep).deleted)
        assertEquals(CycleState.KEPT, facts(keep).records[0])

        val skip = seed(LocalDateTime.of(2026, 11, 5, 9, 0))
        val vmSkip = open(skip)
        runBlocking {
            vmSkip.delete(keepOutstanding = false)
            withTimeout(10_000) { vmSkip.done.first() }
        }
        assertEquals(CycleState.SKIPPED, facts(skip).records[0])
    }

    @Test
    fun deleteWithoutOutstandingItemsHasNoList() {
        val vm = open(seed(startAt))
        assertTrue(vm.state.value.ruleOutstanding.isEmpty())
    }
}
