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
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** A closed month locks a saved entry by its stored date, never a repeating rule. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionClosedMonthTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var groceries = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            groceries = repos.categories().save(Category(name = "Groceries", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun handle(id: Long = 0, recurringId: Long = 0) = SavedStateHandle(
        mapOf(
            "id" to id, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to recurringId, "repeat" to false,
            "restoreToken" to 0L,
        ),
    )

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun open(
        h: SavedStateHandle,
        monthLocks: MonthLockRepository = repos.monthLocks,
        today: TodayProvider = TestTodayProvider(LocalDate.of(2026, 11, 20)),
    ): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            h, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, UserMessages(), monthLocks, repos.expenseFamily, repos.bills(), DiscardedEntryStore(),
            todayProvider = today,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitUntil { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        return vm
    }

    private fun stored() = runBlocking { repos.transactions().observeAll().first() }

    private fun expenseOn(date: LocalDateTime): Long = runBlocking {
        repos.transactions().save(
            Transaction(type = TransactionType.EXPENSE, amount = 500, accountId = accountId, categoryId = groceries, occurredAt = date),
        )
    }

    private fun closeOctober() = runBlocking { repos.monthLocks.close(YearMonth.of(2026, 10)) }

    @Test
    fun pickingAClosedDateOnASavedEntryKeepsItEditableAndRefusesSave() {
        val id = expenseOn(LocalDateTime.of(2026, 11, 1, 9, 30))
        closeOctober()
        val h = handle(id = id)
        val vm = open(h)
        vm.setDate(LocalDate.of(2026, 10, 5))
        assertTrue(waitUntil { vm.state.value.dateMonthClosed })
        assertFalse(vm.state.value.monthLocked)
        vm.setAmount("9")
        assertEquals("9", vm.state.value.amountText)
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())

        vm.save()
        assertTrue(waitUntil { vm.state.value.generalError != null })
        assertEquals("October is closed. Pick a date in an open month.", vm.state.value.generalError)
        assertEquals(500L, stored().single().amount)

        // The form rebuilt from its saved state is still judged by the stored date.
        val restored = open(h)
        assertTrue(waitUntil { restored.state.value.dateMonthClosed })
        assertFalse(restored.state.value.monthLocked)

        restored.setDate(LocalDate.of(2026, 11, 2))
        assertNull(restored.state.value.generalError)
        runBlocking {
            restored.save()
            withTimeout(10_000) { restored.done.first() }
        }
        assertEquals(900L, stored().single().amount)
    }

    @Test
    fun saveDoesNotJudgeANewDateByTheAnswerForTheOldOne() {
        val id = expenseOn(LocalDateTime.of(2026, 9, 1, 9, 30))
        closeOctober()
        // The lookup for November never answers, as when Save is pressed before it has returned.
        val slow = object : MonthLockRepository by repos.monthLocks {
            override fun observeClosed(month: YearMonth): Flow<Boolean> =
                if (month == YearMonth.of(2026, 11)) flow { awaitCancellation() } else repos.monthLocks.observeClosed(month)
        }
        val vm = open(handle(id = id), slow)
        vm.setDate(LocalDate.of(2026, 10, 5))
        assertTrue(waitUntil { vm.state.value.dateMonthClosed })

        vm.setDate(LocalDate.of(2026, 11, 2))
        runBlocking {
            vm.save()
            withTimeout(10_000) { vm.done.first() }
        }
        assertEquals(LocalDate.of(2026, 11, 2), stored().single().occurredAt.toLocalDate())
    }

    @Test
    fun aSavedEntryStoredInAClosedMonthStaysReadOnly() {
        val id = expenseOn(LocalDateTime.of(2026, 10, 5, 9, 30))
        closeOctober()
        val vm = open(handle(id = id))
        assertTrue(waitUntil { vm.state.value.monthLocked })
        vm.setAmount("9")
        assertEquals("5", vm.state.value.amountText)
    }

    @Test
    fun aRuleWhoseNextDateIsInAClosedMonthCanBeEditedAndDeleted() {
        closeOctober()
        val ruleId = runBlocking {
            recurring.saveRule(
                RuleDraft(
                    type = TransactionType.EXPENSE, amount = 500, accountId = accountId, categoryId = groceries,
                    frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 10, 5, 9, 0),
                ),
            )
        }
        val early = TestTodayProvider(LocalDate.of(2026, 10, 1))
        val vm = open(handle(recurringId = ruleId), today = early)
        assertEquals(LocalDate.of(2026, 10, 5), vm.state.value.date)
        vm.setNote("Changed")
        // The closed-month lookup is asynchronous: give a wrong lock time to arrive.
        Thread.sleep(500)
        assertFalse(vm.state.value.monthLocked)
        assertFalse(vm.state.value.dateMonthClosed)
        runBlocking {
            vm.save()
            withTimeout(10_000) { vm.done.first() }
        }
        assertEquals("Changed", runBlocking { recurring.observeRule(ruleId).first() }?.versions?.last()?.note)

        val again = open(handle(recurringId = ruleId), today = early)
        runBlocking {
            again.delete()
            withTimeout(10_000) { again.done.first() }
        }
        assertEquals(true, runBlocking { recurring.observeRule(ruleId).first() }?.deleted)
    }
}
