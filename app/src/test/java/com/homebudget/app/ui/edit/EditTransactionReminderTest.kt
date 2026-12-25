package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.reminder.ReminderChanges
import com.homebudget.app.ui.common.BackDecision
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Remind me on the repeat form (0.6.0). Made-up data. */
@RunWith(AndroidJUnit4::class)
class EditTransactionReminderTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private val today = TestTodayProvider(LocalDate.of(2026, 12, 10))
    private var bank = 0L
    private var rent = 0L

    private class FakeReminders : ReminderChanges {
        var on = true
        var wrapped = 0

        /** Read before and after each wrapped write, into [around]. */
        var probe: suspend () -> Int = { 0 }
        val around = mutableListOf<Pair<Int, Int>>()
        override fun notificationsOn() = on
        override suspend fun <T> changingRules(write: suspend () -> T): T {
            wrapped++
            val before = probe()
            try {
                return write()
            } finally {
                around += before to probe()
            }
        }
    }
    private val reminders = FakeReminders()

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root, LocalDate.of(2026, 12, 10))
        bank = kit.account("Fake bank")
        rent = kit.category("Fake rent", CategoryKind.EXPENSE)
    }

    @After
    fun tearDown() = kit.close()

    private fun rule(days: Int? = null) = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 1_500_000, accountId = bank, categoryId = rent,
                frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 12, 5, 9, 0), reminderDays = days,
            ),
        )
    }
    private fun versionsOf(rule: Long) = runBlocking { kit.recurring.observeRule(rule).first()!!.versions }
    private fun edit(rule: Long) = kit.open(kit.handle(recurringId = rule), today, reminders = reminders)
    private fun entryOn(date: LocalDateTime) = runBlocking {
        kit.repos.transactions().save(
            Transaction(type = TransactionType.EXPENSE, amount = 500, accountId = bank, categoryId = rent, occurredAt = date),
        )
    }
    private fun countEntries() {
        reminders.probe = { kit.repos.transactions().observeAll().first().size }
    }

    @Test
    fun deletingAnEntryGoesThroughChangingRules() {
        val id = entryOn(LocalDateTime.of(2026, 11, 5, 9, 0))
        val vm = kit.open(kit.handle(id = id), today, reminders = reminders)
        countEntries()
        runBlocking {
            vm.delete()
            withTimeout(10_000) { vm.done.first() }
        }
        assertEquals("checked before the entry is gone", listOf(1 to 0), reminders.around)
        assertEquals(listOf("Transaction deleted"), kit.shown.toList())
    }

    @Test
    fun aRefusedDeleteStillShowsItsMessage() {
        val id = entryOn(LocalDateTime.of(2026, 10, 5, 9, 0))
        runBlocking { kit.repos.monthLocks.close(YearMonth.of(2026, 10)) }
        val vm = kit.open(kit.handle(id = id), today, reminders = reminders)
        countEntries()
        vm.delete()
        assertTrue(kit.waitUntil { kit.shown.isNotEmpty() })
        assertEquals(listOf(1 to 1), reminders.around)
        assertEquals(1, kit.shown.size)
        assertTrue(kit.shown.single().contains("closed"))
    }

    @Test
    fun aNewRuleIsOffUntilAReminderIsChosenAndThenSavesIt() {
        val vm = kit.open(kit.handle(), today, reminders = reminders)
        vm.setRepeat(RepeatOption.MONTHLY)
        assertNull(vm.state.value.reminderDays)
        vm.setAccount(bank)
        vm.setCategory(rent)
        vm.setAmount("15000")
        vm.setReminderDays(3)
        kit.saveAndWait(vm)
        val id = runBlocking { kit.db.recurringDao().getAll().single().id }
        assertEquals(3, versionsOf(id).single().reminderDays)
        assertEquals("saved after the reminders already due", 1, reminders.wrapped)
    }

    @Test
    fun aChangedReminderAppliesFromTheNextCycleOnly() {
        val id = rule(days = 1)
        val vm = edit(id)
        assertEquals(1, vm.state.value.reminderDays)
        vm.setReminderDays(7)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.RULE_CHANGES })
        vm.confirmRuleChanges()
        assertTrue(kit.waitUntil { versionsOf(id).size == 2 })
        assertEquals(listOf(1, 7), versionsOf(id).map { it.reminderDays })
        assertEquals("nothing else changed", versionsOf(id)[0].amount, versionsOf(id)[1].amount)
        assertEquals(1, reminders.wrapped)
    }

    @Test
    fun turningItOffIsSavedAndNoChangeMakesNoVersion() {
        val id = rule(days = 0)
        kit.saveAndWait(edit(id))
        assertEquals(1, versionsOf(id).size)
        val vm = edit(id)
        vm.setReminderDays(null)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.RULE_CHANGES })
        vm.confirmRuleChanges()
        assertTrue(kit.waitUntil { versionsOf(id).size == 2 })
        assertNull(versionsOf(id).last().reminderDays)
    }

    @Test
    fun aChosenReminderIsAnUnsavedChangeAndSurvivesProcessDeath() {
        val id = rule()
        val h = kit.handle(recurringId = id)
        val vm = kit.open(h, today, reminders = reminders)
        assertEquals(BackDecision.LEAVE, vm.onBack())
        vm.setReminderDays(3)
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())
        assertEquals(3, kit.open(h, today, reminders = reminders).state.value.reminderDays)
        assertNull("an older saved form has none", EditFormState().withDraft(EditFormDraft()).reminderDays)
    }

    @Test
    fun onlyTheOfferedChoicesAreTaken() {
        val vm = edit(rule(days = 1))
        vm.setReminderDays(5)
        assertEquals(1, vm.state.value.reminderDays)
    }

    @Test
    fun theFormFollowsThePhonesNotificationSettingAndStillSaves() {
        reminders.on = false
        val id = rule()
        val vm = edit(id)
        vm.readNotifications()
        assertFalse(vm.state.value.notificationsOn)
        vm.setReminderDays(1)
        assertFalse(vm.state.value.notificationsOn)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.RULE_CHANGES })
        vm.confirmRuleChanges()
        assertTrue(kit.waitUntil { versionsOf(id).size == 2 })
        reminders.on = true
        vm.readNotifications()
        assertTrue(vm.state.value.notificationsOn)
    }
}
