package com.homebudget.app.ui.dashboard

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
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
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DashboardViewModelTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var today: TestTodayProvider
    private val navigation = NavigationRequests()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { tmp.newFile("d.preferences_pb").also { it.delete() } })
        today = TestTodayProvider(LocalDate.of(2026, 11, 30))
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun viewModel() = viewModels.track(DashboardViewModel(
        repos.accounts(), repos.categories(), repos.transactions(), repos.budgets(),
        UserMessages(), today, settings, repos.recurring(), navigation,
    ))

    private suspend fun addRule(isPrivate: Boolean) {
        val account = repos.accounts().observeAccounts().first().first().id
        val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE }.id
        db.insertRuleRows(listOf(account), category, isPrivate = isPrivate)
    }

    private suspend fun waitFor(what: String, condition: suspend () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    @Test
    fun monthFollowsTodayAcrossTheFirst() = runTest {
        val vm = viewModel()
        assertEquals(YearMonth.of(2026, 11), vm.state.first { !it.loading }.month)
        assertTrue(vm.state.value.isCurrentMonth)

        today.set(LocalDate.of(2026, 12, 1))
        assertEquals(YearMonth.of(2026, 12), vm.state.first { it.month == YearMonth.of(2026, 12) }.month)
        assertTrue(vm.state.value.isCurrentMonth)
    }

    @Test
    fun aMonthPickedOnPurposeStaysAfterMidnight() = runTest {
        val vm = viewModel()
        vm.state.first { !it.loading }
        vm.previousMonth()
        assertEquals(YearMonth.of(2026, 10), vm.state.first { it.month == YearMonth.of(2026, 10) }.month)
        assertFalse(vm.state.value.isCurrentMonth)

        today.set(LocalDate.of(2026, 12, 1))
        vm.state.first { it.month == YearMonth.of(2026, 10) && !it.loading }
        assertEquals(YearMonth.of(2026, 10), vm.state.value.month)
    }

    @Test
    fun upgradeNoticeShowsOnceWhenASharedRuleExists() = runTest {
        addRule(isPrivate = false)
        val vm = viewModel()
        vm.checkUpgradeNotice(9)
        waitFor("notice") { vm.upgradeNotice.value }
        assertNull("the key is written only when the notice is answered", settings.lastVersionShown())

        vm.checkUpgradeNotice(9)
        withContext(Dispatchers.Default) { delay(200) }
        assertTrue("a second check while showing keeps it showing once", vm.upgradeNotice.value)

        vm.dismissUpgradeNotice()
        waitFor("key") { settings.lastVersionShown() == 9 }
        vm.checkUpgradeNotice(9)
        withContext(Dispatchers.Default) { delay(300) }
        assertFalse("not shown a second time", vm.upgradeNotice.value)
    }

    @Test
    fun freshInstallStoresTheVersionWithoutADialog() = runTest {
        val vm = viewModel()
        vm.checkUpgradeNotice(9)
        waitFor("key") { settings.lastVersionShown() == 9 }
        assertFalse(vm.upgradeNotice.value)
    }

    @Test
    fun aPrivateRuleDoesNotTriggerTheNoticeWhilePrivateModeIsOff() = runTest {
        addRule(isPrivate = true)
        val vm = viewModel()
        vm.checkUpgradeNotice(9)
        waitFor("key") { settings.lastVersionShown() == 9 }
        assertFalse(vm.upgradeNotice.value)
    }

    @Test
    fun noNoticeAfterTheVersionWasStored() = runTest {
        addRule(isPrivate = false)
        settings.setLastVersionShown(9)
        val vm = viewModel()
        vm.checkUpgradeNotice(9)
        withContext(Dispatchers.Default) { delay(300) }
        assertFalse(vm.upgradeNotice.value)
    }

    @Test
    fun noticeIsNotCheckedWhilePrivateModeIsOn() = runTest {
        addRule(isPrivate = false)
        settings.setPrivateMode(true)
        val vm = viewModel()
        vm.checkUpgradeNotice(9)
        withContext(Dispatchers.Default) { delay(300) }
        assertFalse(vm.upgradeNotice.value)
        assertNull("checked again on a start with Private mode off", settings.lastVersionShown())
    }

    @Test
    fun openRepeatingTransactionsAsksTheAppToOpenTheCalendar() = runTest {
        val seen = mutableListOf<NavigationRequest>()
        backgroundScope.launch(Dispatchers.Unconfined) { navigation.requests.collect { seen.add(it) } }
        val vm = viewModel()
        vm.openRepeatingFromNotice()
        assertEquals(listOf<NavigationRequest>(NavigationRequest.RepeatingCalendar), seen)
        assertFalse(vm.upgradeNotice.value)
    }

    @Test
    fun openingTheCalendarFromTheNoticeStoresTheVersion() = runTest {
        addRule(isPrivate = false)
        val vm = viewModel()
        vm.checkUpgradeNotice(9)
        waitFor("notice") { vm.upgradeNotice.value }
        assertNull(settings.lastVersionShown())
        vm.openRepeatingFromNotice()
        waitFor("key") { settings.lastVersionShown() == 9 }
        assertFalse(vm.upgradeNotice.value)
    }

    @Test
    fun aNoticeThatIsNeverAnsweredDoesNotStoreTheVersion() = runTest {
        addRule(isPrivate = false)
        viewModel().also { it.checkUpgradeNotice(9) }.let { vm -> waitFor("notice") { vm.upgradeNotice.value } }
        // The process dies here: a new view model for the next start still shows the notice.
        val next = viewModel()
        next.checkUpgradeNotice(9)
        waitFor("notice again") { next.upgradeNotice.value }
        assertNull(settings.lastVersionShown())
    }
}
