package com.homebudget.app.ui.purposes

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.ui.MethodPurposeKit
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
import java.time.LocalDate

/** The page of one purpose: totals, category lines, date range and states (made-up data, amounts in paise). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class PurposePageTest {
    private lateinit var kit: MethodPurposeKit

    private data class Trip(val id: Long, val expenseIdsNewestFirst: List<Long>)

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

    /**
     * October: Transport 1,200.00 and Travel 4,000.00. November: 900.00 with lines Food 600.00 and Gifts 300.00,
     * a Gifts refund of 300.00 and a Shopping refund of 500.00.
     */
    private fun trip(): Trip = runBlocking {
        val bank = kit.account("Test Bank", AccountType.SAVINGS)
        val transport = kit.category("Test Transport")
        val travel = kit.category("Test Travel")
        val food = kit.category("Test Food")
        val gifts = kit.category("Test Gifts")
        val shopping = kit.category("Test Shopping")
        val id = kit.purpose("Munnar Trip")
        val one = kit.expense(bank, 120_000, transport, kit.at(10, 12), purpose = id)
        val two = kit.expense(bank, 400_000, travel, kit.at(10, 13), purpose = id)
        val three = kit.expense(
            bank, 90_000, null, kit.at(11, 26), purpose = id,
            lines = listOf(
                ExpenseLine(item = "Snacks", categoryId = food, amount = 60_000),
                ExpenseLine(item = "Souvenir", categoryId = gifts, amount = 30_000),
            ),
        )
        val four = kit.expense(bank, 30_000, gifts, kit.at(11, 27), purpose = id, refund = true)
        val five = kit.expense(bank, 50_000, shopping, kit.at(11, 28), purpose = id, refund = true)
        // Not part of the purpose.
        kit.expense(bank, 7_700, food, kit.at(11, 10))
        Trip(id, listOf(five, four, three, two, one))
    }

    private fun open(id: Long, handle: SavedStateHandle = SavedStateHandle(mapOf("id" to id))): PurposePageViewModel {
        val vm = kit.viewModels.track(
            PurposePageViewModel(
                handle, kit.purposes, kit.transactions, kit.categories, kit.repos.expenseFamily, kit.messages, kit.space,
            ),
        )
        kit.collect(vm.state)
        kit.waitFor { !vm.state.value.loading }
        return vm
    }

    private fun totals(vm: PurposePageViewModel) = vm.state.value.let { Triple(it.spent, it.refunded, it.net) }
    private fun lines(vm: PurposePageViewModel) = vm.state.value.categories.map { it.label to it.net }

    private val allDatesLines = listOf(
        "Test Travel" to 400_000L,
        "Test Transport" to 120_000L,
        "Test Food" to 60_000L,
        "Test Gifts" to 0L,
        "Test Shopping" to -50_000L,
    )

    @Test
    fun allDatesShowsTotalsAndCategoryLinesThatAddUpToTheNet() {
        val trip = trip()

        val vm = open(trip.id)

        val state = vm.state.value
        assertEquals("Munnar Trip", state.purpose!!.name)
        assertNull(state.from)
        assertNull(state.to)
        assertFalse(state.chooseDates)
        assertEquals(Triple(610_000L, 80_000L, 530_000L), totals(vm))
        assertEquals(allDatesLines, lines(vm))
        assertEquals(state.net, state.categories.sumOf { it.net })
        assertEquals(trip.expenseIdsNewestFirst, state.expenses.map { it.id })
        assertEquals(listOf(50_000L, 30_000L, 90_000L, 400_000L, 120_000L), state.expenses.map { it.amount })
        assertEquals(listOf(true, true, false, false, false), state.expenses.map { it.isRefund })
        assertEquals(LocalDate.of(2026, 11, 26), state.expenses[2].date)
        assertTrue("Test Food" in state.expenses[2].category && "Test Gifts" in state.expenses[2].category)
    }

    @Test
    fun aDateRangeCountsOnlyItsExpensesAndRefunds() {
        val vm = open(trip().id)

        vm.chooseDates()
        vm.setFrom(LocalDate.of(2026, 11, 1))
        vm.setTo(LocalDate.of(2026, 11, 30))

        kit.waitForEquals(Triple(90_000L, 80_000L, 10_000L)) { totals(vm) }
        assertEquals(listOf("Test Food" to 60_000L, "Test Gifts" to 0L, "Test Shopping" to -50_000L), lines(vm))
        assertEquals(3, vm.state.value.expenses.size)
    }

    @Test
    fun bothEndsOfTheRangeAreIncluded() {
        val vm = open(trip().id)

        vm.chooseDates()
        vm.setFrom(LocalDate.of(2026, 10, 13))
        vm.setTo(LocalDate.of(2026, 11, 26))

        kit.waitForEquals(Triple(490_000L, 0L, 490_000L)) { totals(vm) }
        assertEquals(2, vm.state.value.expenses.size)
    }

    @Test
    fun aFromDateAloneHasNoEnd() {
        val vm = open(trip().id)

        vm.chooseDates()
        vm.setFrom(LocalDate.of(2026, 11, 1))

        kit.waitForEquals(Triple(90_000L, 80_000L, 10_000L)) { totals(vm) }
        assertNull(vm.state.value.to)
    }

    @Test
    fun aFromDateAfterTheToDateMovesTheToDateWithIt() {
        val vm = open(trip().id)
        vm.chooseDates()
        vm.setTo(LocalDate.of(2026, 11, 30))

        vm.setFrom(LocalDate.of(2026, 12, 5))

        kit.waitFor { vm.state.value.from == LocalDate.of(2026, 12, 5) && vm.state.value.to == LocalDate.of(2026, 12, 5) }
        kit.waitFor { vm.state.value.expenses.isEmpty() }
        assertTrue(vm.state.value.hasAnyExpense)
        assertEquals(Triple(0L, 0L, 0L), totals(vm))
    }

    @Test
    fun aToDateBeforeTheFromDateMovesTheFromDateWithIt() {
        val vm = open(trip().id)
        vm.chooseDates()
        vm.setFrom(LocalDate.of(2026, 11, 1))

        vm.setTo(LocalDate.of(2026, 10, 12))

        kit.waitForEquals(LocalDate.of(2026, 10, 12) to LocalDate.of(2026, 10, 12)) { vm.state.value.from to vm.state.value.to }
        kit.waitForEquals(Triple(120_000L, 0L, 120_000L)) { totals(vm) }
        assertNull(vm.state.value.error)
    }

    @Test
    fun allDatesAndClearShowEverythingAgain() {
        val vm = open(trip().id)
        vm.chooseDates()
        vm.setFrom(LocalDate.of(2026, 11, 1))
        kit.waitForEquals(10_000L) { vm.state.value.net }

        vm.showAllDates()
        kit.waitForEquals(530_000L) { vm.state.value.net }

        vm.chooseDates()
        kit.waitForEquals(10_000L) { vm.state.value.net }
        vm.clearDates()
        kit.waitForEquals(530_000L) { vm.state.value.net }
        assertNull(vm.state.value.from)
    }

    @Test
    fun theRangeSurvivesRecreation() {
        val id = trip().id
        val handle = SavedStateHandle(mapOf("id" to id))
        val vm = open(id, handle)
        vm.chooseDates()
        vm.setFrom(LocalDate.of(2026, 11, 1))
        vm.setTo(LocalDate.of(2026, 11, 30))

        val again = open(id, handle)

        kit.waitForEquals(10_000L) { again.state.value.net }
        assertEquals(LocalDate.of(2026, 11, 1), again.state.value.from)
        assertEquals(LocalDate.of(2026, 11, 30), again.state.value.to)
    }

    @Test
    fun eachExpenseSaysWhoItWasFor() {
        val ids = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val id = kit.purpose("Fake Trip")
            val one = kit.repos.expenseFamily.addPerson("Test Person One")
            val two = kit.repos.expenseFamily.addPerson("Test Person Two")
            val both = kit.expense(bank, 9_000, food, kit.at(11, 3), purpose = id, members = setOf(one, two))
            val none = kit.expense(bank, 1_000, food, kit.at(11, 2), purpose = id)
            Triple(id, both, none)
        }

        val vm = open(ids.first)

        kit.waitForEquals("Test Person One, Test Person Two") {
            vm.state.value.expenses.firstOrNull { it.id == ids.second }?.forPeople
        }
        assertEquals("", vm.state.value.expenses.first { it.id == ids.third }.forPeople)
        assertEquals(10_000L, vm.state.value.net)
    }

    @Test
    fun aPurposeWithoutExpensesIsEmpty() {
        val id = runBlocking { kit.purpose("Fake Trip") }

        val vm = open(id)

        assertFalse(vm.state.value.notFound)
        assertFalse(vm.state.value.hasAnyExpense)
        assertTrue(vm.state.value.expenses.isEmpty())
        assertEquals(Triple(0L, 0L, 0L), totals(vm))
    }

    @Test
    fun anInactivePurposeStillShowsItsPage() {
        val trip = trip()
        runBlocking { kit.purposes.setActive(trip.id, false) }

        val vm = open(trip.id)

        assertFalse(vm.state.value.notFound)
        assertFalse(vm.state.value.purpose!!.active)
        assertEquals(530_000L, vm.state.value.net)
    }

    @Test
    fun anUnknownPurposeIsNotFound() {
        val vm = open(999)

        assertTrue(vm.state.value.notFound)
        assertNull(vm.state.value.purpose)
    }

    @Test
    fun aSharedPurposeIsNotFoundInPrivateMode() {
        val trip = trip()
        kit.space.switchTo(Space.PRIVATE)

        val vm = open(trip.id)

        assertTrue(vm.state.value.notFound)
        assertTrue(vm.state.value.expenses.isEmpty())
    }

    @Test
    fun deletingTheUnusedPurposeClosesThePage() {
        val id = runBlocking { kit.purpose("Fake Trip") }
        val vm = open(id)

        vm.delete()

        kit.waitFor { vm.deleted.value }
        kit.waitFor { vm.state.value.notFound }
    }

    @Test
    fun aUsedPurposeStaysOpenWhenDeleteIsRefused() {
        val vm = open(trip().id)

        vm.delete()

        kit.waitFor {
            "This is used by an expense or bill, now or in History. Make it inactive instead." in kit.shown
        }
        assertFalse(vm.deleted.value)
        assertFalse(vm.state.value.notFound)
    }

    @Test
    fun renameAndMakeInactiveWorkFromThePage() {
        val vm = open(trip().id)

        vm.openRename()
        kit.waitFor { vm.state.value.editor != null }
        vm.setName("Fake Tour")
        vm.save()
        kit.waitForEquals("Fake Tour") { vm.state.value.purpose?.name }

        vm.setActive(false)
        kit.waitForEquals(false) { vm.state.value.purpose?.active }
        assertEquals(530_000L, vm.state.value.net)
    }
}
