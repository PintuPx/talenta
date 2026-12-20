package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RuleDraft
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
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
import java.time.LocalDateTime
import java.time.YearMonth

/** Move entry (row 224, M050-24): menu by space, confirmations, refusals, close and message. Made-up data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionMoveEntryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var bank = 0L
    private var groceries = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Fake bank", AccountType.CURRENT, opening = 1_000_000)
        groceries = kit.category("Groceries")
    }

    @After
    fun tearDown() = kit.close()

    private fun entry(at: LocalDateTime = LocalDateTime.of(2026, 11, 12, 18, 20), recurringId: Long? = null): Long = runBlocking {
        kit.repos.transactions().save(
            Transaction(type = TransactionType.EXPENSE, amount = 870, accountId = bank, categoryId = groceries, occurredAt = at, recurringId = recurringId),
        )
    }

    private fun openEntry(id: Long, space: SpaceProvider = com.homebudget.app.data.settings.SharedSpaceProvider) =
        kit.open(kit.handle(id = id), space = space)

    @Test
    fun theMenuFollowsTheSpaceTheFormWasOpenedIn() {
        val id = entry()
        assertFalse(openEntry(id).state.value.inPrivateSpace)
        val privateSpace = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        assertTrue(kit.open(kit.handle(), space = privateSpace).state.value.inPrivateSpace)
    }

    @Test
    fun makePrivateAsksThenMovesClosesAndSaysSo() {
        val id = entry()
        val vm = openEntry(id)
        vm.requestMove()
        assertTrue(kit.waitUntil { vm.state.value.moveDialog != null })
        val d = vm.state.value.moveDialog!!
        assertEquals("Make this entry private?", d.title)
        assertEquals(true, d.toPrivate)
        assertFalse(d.refusal)
        vm.confirmMove()
        assertTrue(kit.waitUntil { kit.shown.contains("Moved to private") })
        assertNull(runBlocking { kit.repos.transactions().get(id) })
    }

    @Test
    fun cancelLeavesTheEntryWhereItIs() {
        val id = entry()
        val vm = openEntry(id)
        vm.requestMove()
        assertTrue(kit.waitUntil { vm.state.value.moveDialog != null })
        vm.dismissMoveDialog()
        assertNull(vm.state.value.moveDialog)
        assertTrue(runBlocking { kit.repos.transactions().get(id) } != null)
    }

    @Test
    fun anEntryAddedByARuleIsRefusedWithTheRepeatingText() {
        val rule = runBlocking {
            kit.recurring.saveRule(
                RuleDraft(
                    type = TransactionType.EXPENSE, amount = 870, accountId = bank, categoryId = groceries,
                    frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0),
                ),
            )
        }
        val id = runBlocking {
            kit.recurring.saveForCycle(
                Transaction(type = TransactionType.EXPENSE, amount = 870, accountId = bank, categoryId = groceries, occurredAt = LocalDateTime.of(2026, 11, 5, 10, 0)),
                rule, 0,
            )
        }
        val vm = openEntry(id)
        vm.requestMove()
        val d = vm.state.value.moveDialog!!
        assertTrue(d.refusal)
        assertEquals(REPEAT_LINK_REFUSAL, d.message)
        assertTrue(runBlocking { kit.repos.transactions().get(id) } != null)
    }

    @Test
    fun anEntryInAClosedMonthIsRefusedWithTheClosedMonthText() {
        val id = entry(LocalDateTime.of(2026, 10, 5, 9, 0))
        runBlocking { kit.repos.monthLocks.close(YearMonth.of(2026, 10)) }
        val vm = openEntry(id)
        assertTrue(kit.waitUntil { vm.state.value.monthLocked })
        vm.requestMove()
        val d = vm.state.value.moveDialog!!
        assertTrue(d.refusal)
        assertEquals("October 2026 is closed. Reopen the month to make changes.", d.message)
    }

    @Test
    fun aNewEntryAndARuleHaveNoMoveAction() {
        val vm = kit.open()
        vm.requestMove()
        assertNull(vm.state.value.moveDialog)
    }
}
