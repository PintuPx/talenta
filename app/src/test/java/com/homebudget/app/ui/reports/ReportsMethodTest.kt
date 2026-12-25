package com.homebudget.app.ui.reports

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.MethodPurposeKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/** The payment method report of the Reports screen (made-up data, amounts in paise). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ReportsMethodTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var kit: MethodPurposeKit

    private val noStorage = object : BackupStorage {
        override suspend fun write(target: String, bytes: ByteArray) {}
        override suspend fun read(source: String): ByteArray = ByteArray(0)
        override suspend fun delete(target: String) {}
    }

    private data class Figures(val name: String, val gross: Long, val refunds: Long, val net: Long, val count: Int)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        kit = MethodPurposeKit()
    }

    @After
    fun tearDown() {
        kit.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(): ReportsViewModel {
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "m${System.nanoTime()}.preferences_pb") },
        )
        val vm = kit.viewModels.track(
            ReportsViewModel(
                kit.transactions, kit.accounts, kit.categories, PurchaseRepository(kit.db), kit.methods, settings,
                noStorage, kit.messages, kit.repos.expenseFamily, kit.space, SavedStateHandle(),
                TestTodayProvider(LocalDate.of(2026, 11, 20)),
            ),
        )
        kit.collect(vm.state)
        kit.waitFor { !vm.state.value.loading }
        return vm
    }

    private fun figures(vm: ReportsViewModel) =
        vm.state.value.methodLines.map { Figures(it.name, it.gross, it.refunds, it.net, it.count) }

    private fun assertTotals(vm: ReportsViewModel, gross: Long, refunds: Long, net: Long) {
        val lines = vm.state.value.methodLines
        assertEquals(gross, lines.sumOf { it.gross })
        assertEquals(refunds, lines.sumOf { it.refunds })
        assertEquals(net, lines.sumOf { it.net })
        val summary = vm.state.value.summary
        assertEquals(gross, summary.grossExpense)
        assertEquals(refunds, summary.refunds)
        assertEquals(net, summary.netExpense)
    }

    @Test
    fun aMonthShowsSpentRefundsAndNetPerMethodWithNotSetLast() {
        val data = runBlocking { kit.reportData() }
        val vm = open()

        kit.waitForEquals(
            listOf(
                Figures("UPI app X", 100_000, 10_000, 90_000, 3),
                Figures("Not set", 20_000, 0, 20_000, 1),
            ),
        ) { figures(vm) }
        assertEquals(data.upi, vm.state.value.methodLines.first().methodId)
        val notSet = vm.state.value.methodLines.last()
        assertNull(notSet.methodId)
        assertNull(notSet.accountId)
        assertTotals(vm, 120_000, 10_000, 110_000)
    }

    @Test
    fun aYearAddsUpAllItsMonthsAndKeepsAnInactiveMethod() {
        runBlocking { kit.reportData() }
        val vm = open()

        vm.setPeriod(ReportPeriod.YEAR)

        kit.waitForEquals(
            listOf(
                Figures("UPI app X", 100_000, 10_000, 90_000, 3),
                Figures("Card Y", 50_000, 0, 50_000, 1),
                Figures("Not set", 20_000, 8_000, 12_000, 2),
            ),
        ) { figures(vm) }
        assertFalse(vm.state.value.methodLines[1].active)
        assertTotals(vm, 170_000, 18_000, 152_000)
    }

    @Test
    fun theNextMonthHasItsOwnLinesAndNotSetCanBeBelowZero() {
        runBlocking { kit.reportData() }
        val vm = open()

        vm.next()

        kit.waitForEquals(
            listOf(
                Figures("Card Y", 50_000, 0, 50_000, 1),
                Figures("Not set", 0, 8_000, -8_000, 1),
            ),
        ) { figures(vm) }
        assertEquals(YearMonth.of(2026, 12), vm.state.value.selection.month)
        assertTotals(vm, 50_000, 8_000, 42_000)
    }

    @Test
    fun notSetIsShownAtZeroWhenThePeriodHasNoExpense() {
        runBlocking { kit.method("UPI app X", kit.account("Test Bank", AccountType.SAVINGS)) }
        val vm = open()

        kit.waitForEquals(listOf(Figures("Not set", 0, 0, 0, 0))) { figures(vm) }
    }

    @Test
    fun creditCardAndCashWithoutAMethodGoUnderTheAccountName() {
        val ids = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val card = kit.account("Test Credit Card", AccountType.CREDIT_CARD)
            val cash = kit.account("Test Cash Box", AccountType.CASH)
            val food = kit.category("Test Food")
            kit.expense(card, 200_000, food, kit.at(11, 3))
            kit.expense(cash, 50_000, food, kit.at(11, 4))
            kit.expense(bank, 30_000, food, kit.at(11, 5))
            card to cash
        }
        val vm = open()

        kit.waitForEquals(
            listOf(
                Figures("Test Credit Card", 200_000, 0, 200_000, 1),
                Figures("Test Cash Box", 50_000, 0, 50_000, 1),
                Figures("Not set", 30_000, 0, 30_000, 1),
            ),
        ) { figures(vm) }
        val lines = vm.state.value.methodLines
        assertEquals(listOf(ids.first, ids.second, null), lines.map { it.accountId })
        assertEquals(listOf<Long?>(null, null, null), lines.map { it.methodId })
        assertTotals(vm, 280_000, 0, 280_000)
    }

    @Test
    fun giftAndReloadableCardsWithoutAMethodGoUnderTheirNameAndNothingIsCountedTwice() {
        val (gift, reloadable, upi) = runBlocking {
            val gift = kit.account("Test Gift Card", AccountType.GIFT_CARD)
            val reloadable = kit.account("Test Metro Card", AccountType.RELOADABLE_CARD)
            val food = kit.category("Test Food")
            val upi = kit.method("UPI app X", gift)
            kit.expense(gift, 40_000, food, kit.at(11, 3))
            kit.expense(gift, 25_000, food, kit.at(11, 4), method = upi)
            kit.expense(reloadable, 10_000, food, kit.at(11, 5))
            listOf(gift, reloadable, upi)
        }
        val vm = open()

        kit.waitForEquals(
            listOf(
                Figures("Test Gift Card", 40_000, 0, 40_000, 1),
                Figures("UPI app X", 25_000, 0, 25_000, 1),
                Figures("Test Metro Card", 10_000, 0, 10_000, 1),
                Figures("Not set", 0, 0, 0, 0),
            ),
        ) { figures(vm) }
        assertEquals(listOf(gift, null, reloadable, null), vm.state.value.methodLines.map { it.accountId })
        assertEquals(listOf(null, upi, null, null), vm.state.value.methodLines.map { it.methodId })
        assertTotals(vm, 75_000, 0, 75_000)
        // Each card is lowered once by its own expenses, with or without a method.
        val balances = runBlocking { kit.accounts.observeBalances().first() }
        assertEquals(-65_000L, balances[gift])
        assertEquals(-10_000L, balances[reloadable])
    }

    @Test
    fun twoMethodsWithTheSameNameKeepTheirOwnLines() {
        val ids = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val first = kit.method("UPI app X", bank)
            val second = kit.method("UPI app X", bank)
            kit.expense(bank, 7_000, food, kit.at(11, 3), method = first)
            kit.expense(bank, 4_000, food, kit.at(11, 4), method = second)
            listOf(first, second)
        }
        val vm = open()

        kit.waitForEquals(ids + listOf<Long?>(null)) { vm.state.value.methodLines.map { it.methodId } }
        assertEquals(listOf(7_000L, 4_000L, 0L), vm.state.value.methodLines.map { it.net })
    }

    @Test
    fun thePeopleFilterCountsOnlyTheShareOfThatPerson() {
        val person = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val upi = kit.method("UPI app X", bank)
            val one = kit.repos.expenseFamily.addPerson("Test Person One")
            val two = kit.repos.expenseFamily.addPerson("Test Person Two")
            kit.expense(bank, 9_000, food, kit.at(11, 3), method = upi, members = setOf(one, two))
            kit.expense(bank, 3_000, food, kit.at(11, 4), method = upi)
            kit.expense(bank, 5_000, food, kit.at(11, 5), members = setOf(two))
            one
        }
        val vm = open()
        kit.waitForEquals(12_000L) { vm.state.value.methodLines.first().net }

        vm.setFamilyFilter(FamilyReportFilter.Person(person))

        kit.waitForEquals(
            listOf(
                Figures("UPI app X", 4_500, 0, 4_500, 1),
                Figures("Not set", 0, 0, 0, 0),
            ),
        ) { figures(vm) }
    }
}
