package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.validation.TxField
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** Raise mode (row 236, M050-20): prefill, date rule Q5, locked type, Record payment for a card repayment, save. Made-up data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionRaiseTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var bank = 0L
    private var rent = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Fake bank", AccountType.CURRENT, opening = 10_000_000)
        rent = kit.category("Rent")
    }

    @After
    fun tearDown() = kit.close()

    private fun rule(members: Set<String> = emptySet()): Long = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 1_500_000, accountId = bank, categoryId = rent, payee = "House rent",
                note = "Fake note", frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0), memberUids = members,
            ),
        )
    }

    private fun namedRule(payee: String, note: String): Long = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 1_500_000, accountId = bank, categoryId = rent, payee = payee,
                note = note, frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0),
            ),
        )
    }

    @Test
    fun captionNameFallsBackFromPayeeToNoteToCategory() {
        val dueText = " · Due Thu, 5 Nov 2026 · Every month"
        assertEquals("Fake note$dueText", raise(namedRule("", "Fake note"), 0).state.value.raiseCaption)
        assertEquals("Rent$dueText", raise(namedRule("", ""), 0).state.value.raiseCaption)
    }

    private fun raise(ruleId: Long, cycle: Int, today: LocalDate = LocalDate.of(2026, 11, 20)) =
        kit.open(kit.handle(raiseRuleId = ruleId, raiseCycle = cycle), TestTodayProvider(today))

    @Test
    fun prefillsFromTheCycleAndLocksTheType() {
        val id = rule()
        val vm = raise(id, 0)
        val s = vm.state.value
        assertTrue(s.isRaise)
        assertEquals(Money.toEditableText(1_500_000), s.amountText)
        assertEquals(bank, s.accountId)
        assertEquals(rent, s.categoryId)
        assertEquals("House rent", s.payee)
        assertEquals("Fake note", s.note)
        assertEquals(LocalDate.of(2026, 11, 5), s.date)
        assertEquals("House rent · Due Thu, 5 Nov 2026 · Every month", s.raiseCaption)
        assertNull(s.repeat)
        assertFalse(s.canRepeat)
        vm.setType(TransactionType.INCOME)
        assertEquals(TransactionType.EXPENSE, vm.state.value.type)
    }

    @Test
    fun anEarlyRaiseIsDatedToday() {
        val vm = raise(rule(), 1)
        assertEquals(LocalDate.of(2026, 11, 20), vm.state.value.date)
    }

    @Test
    fun aClosedDueMonthAddsToTheCurrentMonth() {
        val id = rule()
        runBlocking { kit.repos.monthLocks.close(YearMonth.of(2026, 11)) }
        val vm = raise(id, 0, today = LocalDate.of(2026, 12, 2))
        assertEquals(LocalDate.of(2026, 12, 2), vm.state.value.date)
        assertTrue(vm.state.value.raiseDueMonthClosed)
        kit.saveAndWait(vm)
        assertEquals(LocalDate.of(2026, 12, 2), kit.allTransactions().single().occurredAt.toLocalDate())
    }

    @Test
    fun saveLinksTheEntryToTheCycleAndAnotherSaveIsRefused() {
        val id = rule()
        val vm = raise(id, 0)
        vm.setAmount("14000")
        kit.saveAndWait(vm)
        val saved = kit.allTransactions().single()
        assertEquals(1_400_000L, saved.amount)
        assertEquals(id, saved.recurringId)
        assertEquals(0, saved.recurringCycle)
        assertNotNull(runBlocking { kit.recurring.observeRule(id).first() }!!.linked[0])

        val again = raise(id, 0)
        again.save()
        assertTrue(kit.waitUntil { again.state.value.generalError != null })
        assertEquals("This item already has a transaction.", again.state.value.generalError)
        assertEquals(1, kit.allTransactions().size)
    }

    @Test
    fun doubleTapRaisesOnce() {
        val vm = raise(rule(), 0)
        vm.save()
        vm.save()
        assertTrue(kit.waitUntil { kit.allTransactions().isNotEmpty() })
        Thread.sleep(200)
        assertEquals(1, kit.allTransactions().size)
    }

    @Test
    fun aVariableRuleWithoutAnEstimateStartsEmpty() {
        val id = runBlocking {
            kit.recurring.saveRule(
                RuleDraft(
                    type = TransactionType.EXPENSE, amountMode = com.homebudget.app.domain.recurring.AmountMode.VARIABLE, amount = null,
                    accountId = bank, categoryId = rent, frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0),
                ),
            )
        }
        val vm = raise(id, 0)
        assertEquals("", vm.state.value.amountText)
        vm.save()
        assertTrue(vm.state.value.errors.isNotEmpty())
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun onlyActivePeopleArePrefilled() {
        val a = runBlocking { kit.repos.expenseFamily.addPerson("Fake Person A") }
        val b = runBlocking { kit.repos.expenseFamily.addPerson("Fake Person B") }
        val id = rule(setOf(a, b))
        runBlocking { kit.repos.expenseFamily.deactivatePerson(b) }
        val vm = raise(id, 0)
        assertEquals(setOf(a), vm.state.value.selectedFamilyMemberUids)
    }

    @Test
    fun aCardRepaymentOpensRecordPaymentWithTheRulesSource() {
        val wallet = kit.account("Fake wallet", AccountType.CASH, opening = 1_000_000)
        val card = kit.account(
            "Fake card", AccountType.CREDIT_CARD, opening = -500_000,
            card = CardDetails(balanceDate = LocalDate.of(2026, 11, 1), cycle = BillingCycle(15, 20), defaultPaymentAccountId = wallet),
        )
        val id = runBlocking {
            kit.recurring.saveRule(
                RuleDraft(
                    type = TransactionType.TRANSFER, amount = 200_000, accountId = bank, toAccountId = card,
                    frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0),
                ),
            )
        }
        val vm = raise(id, 0)
        val s = vm.state.value
        assertTrue(s.isCardPayment)
        assertTrue(s.isRaise)
        // The rule's source wins over the card's default payment account (D2.7).
        assertEquals(bank, s.accountId)
        assertEquals(card, s.toAccountId)
        kit.saveAndWait(vm)
        val saved = kit.allTransactions().single()
        assertEquals(TransactionType.TRANSFER, saved.type)
        assertEquals(id, saved.recurringId)
    }

    private fun cardRule(): Pair<Long, Long> {
        val card = kit.account("Fake card", AccountType.CREDIT_CARD, opening = -500_000, card = CardDetails())
        val id = runBlocking {
            kit.recurring.saveRule(
                RuleDraft(
                    type = TransactionType.TRANSFER, amount = 200_000, accountId = bank, toAccountId = card,
                    frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0),
                ),
            )
        }
        return id to card
    }

    private fun archive(id: Long) = runBlocking { kit.repos.accounts().setArchived(id, true) }

    @Test
    fun aCardRepaymentKeepsTheRulesArchivedSource() {
        val (id, _) = cardRule()
        archive(bank)
        val vm = raise(id, 0)
        val s = vm.state.value
        assertTrue(s.isCardPayment)
        assertEquals(bank, s.accountId)
        assertTrue(s.selectableAccounts.any { it.id == bank })
        assertFalse(s.saveBlocked)
        kit.saveAndWait(vm)
        assertEquals(bank, kit.allTransactions().single().accountId)
        assertNotNull(runBlocking { kit.recurring.observeRule(id).first() }!!.linked[0])
    }

    @Test
    fun theArchivedSourceIsStillOfferedAfterTheFormIsRestored() {
        val (id, _) = cardRule()
        archive(bank)
        val handle = kit.handle(raiseRuleId = id, raiseCycle = 0)
        kit.open(handle)
        val restored = kit.open(handle)
        assertEquals(bank, restored.state.value.accountId)
        assertTrue(restored.state.value.paymentSources.any { it.id == bank })
        kit.saveAndWait(restored)
        assertEquals(bank, kit.allTransactions().single().accountId)
    }

    @Test
    fun anotherArchivedAccountIsNotOfferedOrAccepted() {
        val other = kit.account("Fake other", AccountType.SAVINGS)
        val (id, _) = cardRule()
        archive(bank)
        archive(other)
        val vm = raise(id, 0)
        assertFalse(vm.state.value.selectableAccounts.any { it.id == other })
        vm.setAccount(other)
        assertTrue(vm.state.value.saveBlocked)
        vm.save()
        assertNotNull(vm.state.value.errors[TxField.ACCOUNT])
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun anOrdinaryRecordPaymentDoesNotOfferAnArchivedAccount() {
        val (_, card) = cardRule()
        archive(bank)
        val vm = kit.open(kit.handle(cardPaymentFor = card))
        assertTrue(vm.state.value.isCardPayment)
        assertFalse(vm.state.value.paymentSources.any { it.id == bank })
    }

    @Test
    fun anArchivedAccountAndRetiredCategoryStaySelectedAndAreSaved() {
        val id = rule()
        archive(bank)
        runBlocking { kit.repos.categories().setActive(rent, false) }
        val vm = raise(id, 0)
        val s = vm.state.value
        assertEquals(bank, s.accountId)
        assertEquals(rent, s.categoryId)
        assertTrue(s.selectableAccounts.any { it.id == bank })
        assertTrue(s.selectableCategories.any { it.id == rent })
        kit.saveAndWait(vm)
        val saved = kit.allTransactions().single()
        assertEquals(bank, saved.accountId)
        assertEquals(rent, saved.categoryId)
    }

    @Test
    fun aMissingCycleShowsNotFound() {
        // A rule repeats without end, so a far cycle (99) exists; a missing cycle is one before the rule was tracked,
        // and a missing rule is one that does not exist.
        assertTrue(raise(rule(), -1).state.value.notFound)
        assertTrue(raise(9_999L, 0).state.value.notFound)
    }
}
