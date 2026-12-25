package com.homebudget.app.ui.purposes

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.MethodPurposeKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The purposes list: its actions and the date line under each name (made-up data). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class PurposesTest {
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

    private fun open(handle: SavedStateHandle = SavedStateHandle()): PurposesViewModel {
        val vm = kit.viewModels.track(
            PurposesViewModel(handle, kit.purposes, kit.transactions, kit.messages, kit.space),
        )
        kit.collect(vm.state)
        kit.waitFor { !vm.state.value.loading }
        return vm
    }

    private fun stored() = runBlocking { kit.purposes.observePurposes().first() }
    private fun activeNames(vm: PurposesViewModel) = vm.state.value.active.map { it.name }
    private fun inactiveNames(vm: PurposesViewModel) = vm.state.value.inactive.map { it.name }

    private fun add(vm: PurposesViewModel, name: String) {
        vm.openNew()
        vm.setName(name)
        vm.save()
    }

    /** A purpose with expenses on the given days (and refunds on [refundDays]), then the list's line for it. */
    private fun dateLine(
        days: List<Triple<Int, Int, Int>>,
        refundDays: List<Triple<Int, Int, Int>> = emptyList(),
    ): String {
        val id = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val id = kit.purpose("Fake Trip")
            days.forEach { (y, m, d) -> kit.expense(bank, 1_000, food, kit.at(m, d, y), purpose = id) }
            refundDays.forEach { (y, m, d) -> kit.expense(bank, 100, food, kit.at(m, d, y), purpose = id, refund = true) }
            id
        }
        val vm = open()
        kit.waitFor { vm.state.value.dates.containsKey(id) }
        return vm.state.value.dates.getValue(id)
    }

    @Test
    fun theDateLineShowsTheFirstAndLastExpense() {
        assertEquals("12 Oct – 28 Nov 2026", dateLine(listOf(Triple(2026, 11, 28), Triple(2026, 10, 12), Triple(2026, 11, 2))))
    }

    @Test
    fun theDateLineShowsOneDateWhenBothAreTheSame() {
        assertEquals("5 Nov 2026", dateLine(listOf(Triple(2026, 11, 5), Triple(2026, 11, 5))))
    }

    @Test
    fun theDateLineShowsBothYearsOverAYearEnd() {
        assertEquals("28 Dec 2025 – 3 Jan 2026", dateLine(listOf(Triple(2025, 12, 28), Triple(2026, 1, 3))))
    }

    @Test
    fun aLaterRefundDoesNotStretchTheDates() {
        assertEquals(
            "12 Oct – 28 Nov 2026",
            dateLine(listOf(Triple(2026, 10, 12), Triple(2026, 11, 28)), refundDays = listOf(Triple(2026, 12, 9))),
        )
    }

    @Test
    fun aPurposeWithOnlyRefundsShowsTheirDates() {
        assertEquals("9 Dec 2026", dateLine(emptyList(), refundDays = listOf(Triple(2026, 12, 9))))
    }

    @Test
    fun aPurposeWithoutExpensesSaysSo() {
        assertEquals("No expenses yet", dateLine(emptyList()))
    }

    @Test
    fun theListIsEmptyWithoutPurposes() {
        val vm = open()
        assertEquals(emptyList<String>(), activeNames(vm))
        assertEquals(emptyList<String>(), inactiveNames(vm))
        assertNull(vm.state.value.error)
    }

    @Test
    fun addStoresThePurposeAndClosesTheDialog() {
        val vm = open()

        add(vm, "  Fake   Trip ")

        kit.waitForEquals(listOf("Fake Trip")) { activeNames(vm) }
        kit.waitFor { vm.state.value.editor == null }
    }

    @Test
    fun anEqualNameIsNotAddedASecondTime() {
        runBlocking { kit.purpose("Munnar Trip") }
        val vm = open()

        add(vm, " munnar  TRIP")

        kit.waitFor { vm.state.value.editor?.error != null }
        assertNull(vm.state.value.editor!!.inactiveMatchId)
        assertEquals(listOf("Munnar Trip"), stored().map { it.name })
    }

    @Test
    fun addingTheNameOfAnInactivePurposeOffersToMakeItActive() {
        val id = runBlocking {
            val id = kit.purpose("Munnar Trip")
            kit.purposes.setActive(id, false)
            id
        }
        val vm = open()

        add(vm, "munnar trip")
        kit.waitForEquals<Long?>(id) { vm.state.value.editor?.inactiveMatchId }
        vm.makeMatchActive()

        kit.waitForEquals(listOf("Munnar Trip")) { activeNames(vm) }
        kit.waitFor { vm.state.value.editor == null }
        assertEquals(1, stored().size)
    }

    @Test
    fun aBlankOrTooLongNameIsRefused() {
        val vm = open()

        add(vm, "   ")
        kit.waitFor { vm.state.value.editor?.error != null }
        vm.setName("x".repeat(61))
        vm.save()
        kit.waitFor { vm.state.value.editor?.error != null }

        assertEquals(0, stored().size)
    }

    @Test
    fun renameChangesTheNameAndRefusesAnExistingOne() {
        runBlocking {
            kit.purpose("Fake Party")
            kit.purpose("Fake Trip")
        }
        val vm = open()
        kit.waitForEquals(listOf("Fake Party", "Fake Trip")) { activeNames(vm) }

        vm.openRename(vm.state.value.active.first { it.name == "Fake Trip" })
        vm.setName("FAKE PARTY")
        vm.save()
        kit.waitFor { vm.state.value.editor?.error != null }
        assertEquals(listOf("Fake Party", "Fake Trip"), stored().map { it.name })

        vm.setName("Fake Tour")
        vm.save()
        kit.waitForEquals(listOf("Fake Party", "Fake Tour")) { activeNames(vm) }
        kit.waitFor { vm.state.value.editor == null }
    }

    @Test
    fun makeInactiveAndActiveMovesThePurposeBetweenTheLists() {
        val id = runBlocking {
            kit.purpose("Fake Party")
            kit.purpose("Fake Trip")
        }
        val vm = open()

        vm.setActive(id, false)
        kit.waitForEquals(listOf("Fake Trip")) { inactiveNames(vm) }
        assertEquals(listOf("Fake Party"), activeNames(vm))

        vm.setActive(id, true)
        kit.waitForEquals(listOf("Fake Party", "Fake Trip")) { activeNames(vm) }
        assertEquals(emptyList<String>(), inactiveNames(vm))
    }

    @Test
    fun anUnusedPurposeIsDeleted() {
        val id = runBlocking { kit.purpose("Fake Trip") }
        val vm = open()

        vm.delete(id)

        kit.waitForEquals(emptyList<String>()) { activeNames(vm) }
        assertEquals(0, stored().size)
    }

    @Test
    fun aUsedPurposeIsNotDeletedAndSaysWhy() {
        val id = runBlocking {
            val id = kit.purpose("Fake Trip")
            kit.expense(kit.account("Test Bank", AccountType.SAVINGS), 1_000, kit.category("Test Food"), kit.at(11, 3), purpose = id)
            id
        }
        val vm = open()

        vm.delete(id)

        kit.waitFor {
            "This is used by an expense or bill, now or in History. Make it inactive instead." in kit.shown
        }
        assertEquals(listOf("Fake Trip"), stored().map { it.name })
    }

    @Test
    fun anOpenDialogSurvivesRecreation() {
        val handle = SavedStateHandle()
        val vm = open(handle)
        vm.openNew()
        vm.setName("Half typed")

        val again = open(handle)

        kit.waitFor { again.state.value.editor != null }
        assertEquals("Half typed", again.state.value.editor!!.name)
    }

    @Test
    fun switchingSpaceDropsTheDialogAndShowsOnlyThatSpace() {
        runBlocking { kit.purpose("Fake Trip") }
        val handle = SavedStateHandle()
        val vm = open(handle)
        vm.openNew()
        vm.setName("Half typed")
        kit.waitFor { vm.state.value.editor != null }

        kit.space.switchTo(Space.PRIVATE)

        kit.waitFor { vm.state.value.editor == null && vm.state.value.active.isEmpty() }
        val again = open(handle)
        assertNull(again.state.value.editor)
    }

    @Test
    fun aDialogSavedInPrivateModeIsNotRestoredOutsideIt() {
        kit.space.switchTo(Space.PRIVATE)
        val handle = SavedStateHandle()
        val vm = open(handle)
        vm.openNew()
        vm.setName("Half typed")
        kit.waitFor { vm.state.value.editor != null }
        assertNotNull(vm.state.value.editor)
        kit.viewModels.clear()
        kit.space.switchTo(Space.SHARED)

        assertNull(open(handle).state.value.editor)
    }
}
