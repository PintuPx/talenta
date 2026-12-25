package com.homebudget.app.ui.reports

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.MethodPurposeKit
import com.homebudget.app.ui.common.DateFormats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth

/** The expenses behind one line of the payment method report, opened from its route (made-up data). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class MethodExpensesTest {
    private lateinit var kit: MethodPurposeKit

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        kit = MethodPurposeKit()
    }

    @After
    fun tearDown() {
        kit.close()
        Dispatchers.resetMain()
    }

    private fun open(
        methodId: Long = 0,
        accountId: Long = 0,
        period: String = "MONTH",
        month: String = "2026-11",
        family: String = "none",
    ): MethodExpensesViewModel {
        val handle = SavedStateHandle(
            mapOf("methodId" to methodId, "accountId" to accountId, "period" to period, "month" to month, "family" to family),
        )
        val vm = kit.viewModels.track(
            MethodExpensesViewModel(
                handle, kit.transactions, kit.accounts, kit.categories, kit.methods, kit.repos.expenseFamily, kit.space,
            ),
        )
        kit.collect(vm.state)
        kit.waitFor { !vm.state.value.loading }
        return vm
    }

    private fun ids(vm: MethodExpensesViewModel) = vm.state.value.expenses.map { it.transaction.id }

    @Test
    fun aMethodListsItsExpensesAndRefundsNewestFirstWithCategoryAndAccount() {
        val data = runBlocking { kit.reportData() }

        val vm = open(methodId = data.upi)

        val state = vm.state.value
        assertFalse(state.notFound)
        assertEquals("UPI app X", state.title)
        assertEquals(YearMonth.of(2026, 11).format(DateFormats.month), state.periodLabel)
        assertEquals(listOf(data.upiRefund, data.upiSecond, data.upiFirst), ids(vm))
        assertEquals(listOf(10_000L, 35_000L, 65_000L), state.expenses.map { it.transaction.amount })
        assertEquals(listOf(true, false, false), state.expenses.map { it.transaction.isRefund })
        assertTrue(state.expenses.all { "Test Food" in it.title && "Test Bank" in it.subtitle })
        val line = state.line!!
        assertEquals(100_000L, line.gross)
        assertEquals(10_000L, line.refunds)
        assertEquals(90_000L, line.net)
        assertEquals(3, line.count)
    }

    @Test
    fun zeroForMethodAndAccountMeansNotSet() {
        val data = runBlocking { kit.reportData() }

        val vm = open()

        assertEquals("Not set", vm.state.value.title)
        assertEquals(listOf(data.notSet), ids(vm))
        assertEquals(20_000L, vm.state.value.line!!.net)
        assertFalse(vm.state.value.notFound)
    }

    @Test
    fun aYearRouteListsTheWholeYear() {
        val data = runBlocking { kit.reportData() }

        val vm = open(period = "YEAR")

        assertEquals("2026", vm.state.value.periodLabel)
        assertEquals(listOf(8_000L, 20_000L), vm.state.value.expenses.map { it.transaction.amount })
        assertEquals(data.notSet, ids(vm).last())
        assertEquals(12_000L, vm.state.value.line!!.net)
    }

    @Test
    fun anInactiveMethodStillOpensItsExpenses() {
        val data = runBlocking { kit.reportData() }

        val vm = open(methodId = data.card, month = "2026-12")

        assertEquals("Card Y", vm.state.value.title)
        assertFalse(vm.state.value.line!!.active)
        assertEquals(listOf(50_000L), vm.state.value.expenses.map { it.transaction.amount })
    }

    @Test
    fun aMethodWithNothingInThePeriodShowsNoExpensesAndIsNotCalledMissing() {
        val data = runBlocking { kit.reportData() }

        val vm = open(methodId = data.card)

        assertFalse(vm.state.value.notFound)
        assertEquals("Card Y", vm.state.value.title)
        assertNull(vm.state.value.line)
        assertTrue(vm.state.value.expenses.isEmpty())
    }

    @Test
    fun anAccountLineListsOnlyThatAccountsExpensesWithoutAMethod() {
        val seeded = runBlocking {
            val card = kit.account("Test Credit Card", AccountType.CREDIT_CARD)
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val upi = kit.method("UPI app X", card)
            val plain = kit.expense(card, 200_000, food, kit.at(11, 3))
            kit.expense(card, 1_000, food, kit.at(11, 4), method = upi)
            kit.expense(bank, 2_000, food, kit.at(11, 5))
            card to plain
        }

        val vm = open(accountId = seeded.first)

        assertEquals("Test Credit Card", vm.state.value.title)
        assertEquals(listOf(seeded.second), ids(vm))
        assertEquals(200_000L, vm.state.value.line!!.net)
    }

    @Test
    fun aMethodOrAccountThatDoesNotExistIsNotFound() {
        runBlocking { kit.reportData() }

        assertTrue(open(methodId = 999).state.value.notFound)
        assertTrue(open(accountId = 999).state.value.notFound)
    }

    @Test
    fun thePeopleFilterOfTheRouteShowsTheShares() {
        val data = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val upi = kit.method("UPI app X", bank)
            val one = kit.repos.expenseFamily.addPerson("Test Person One")
            val two = kit.repos.expenseFamily.addPerson("Test Person Two")
            val shared = kit.expense(bank, 9_000, food, kit.at(11, 3), method = upi, members = setOf(one, two))
            kit.expense(bank, 3_000, food, kit.at(11, 4), method = upi)
            Triple(upi, shared, one)
        }

        val vm = open(methodId = data.first, family = "person:${data.third}")

        kit.waitForEquals(listOf(data.second)) { ids(vm) }
        assertEquals(4_500L, vm.state.value.expenses.single().transaction.amount)
        assertEquals(4_500L, vm.state.value.line!!.net)
    }

    @Test
    fun anEntryMovedToPrivateKeepsItsSharedMethodAndItsLineOpensIt() {
        val seeded = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val upi = kit.method("UPI app X", bank)
            val entry = kit.expense(bank, 65_000, food, kit.at(11, 3), method = upi)
            kit.transactions.moveSpace(entry, toPrivate = true)
            upi to entry
        }
        kit.space.switchTo(Space.PRIVATE)

        val vm = open(methodId = seeded.first)

        assertFalse(vm.state.value.notFound)
        assertEquals(listOf(seeded.second), ids(vm))
        assertEquals(65_000L, vm.state.value.line!!.net)
    }

    @Test
    fun aSharedMethodWithoutAPrivateEntryIsNotFoundInPrivateMode() {
        val data = runBlocking { kit.reportData() }
        kit.space.switchTo(Space.PRIVATE)

        val vm = open(methodId = data.upi)

        assertTrue(vm.state.value.notFound)
        assertTrue(vm.state.value.expenses.isEmpty())
    }
}
