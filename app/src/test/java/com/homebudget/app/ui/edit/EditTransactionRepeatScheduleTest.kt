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
import com.homebudget.app.domain.model.RecurringRule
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

/** Repeat schedule handling when a repeating rule is opened in [EditTransactionViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionRepeatScheduleTest {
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
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun seedRule(frequency: Frequency, interval: Int): Long = runBlocking {
        recurring.save(
            RecurringRule(
                type = TransactionType.EXPENSE, amount = 12_345, accountId = accountId, categoryId = categoryId,
                frequency = frequency, interval = interval, startAt = startAt,
            ),
        )
    }

    private fun open(ruleId: Long): EditTransactionViewModel {
        val handle = SavedStateHandle(
            mapOf("id" to 0L, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to ruleId, "repeat" to false),
        )
        val vm = EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(),
        )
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

    private fun stored(id: Long): RecurringRule = runBlocking {
        val rule = recurring.get(id)
        assertNotNull(rule)
        rule!!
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
}
