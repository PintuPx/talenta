package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.RepeatOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import java.time.LocalDate

/** Record payment mode (row 227, M050-10), the balance-date warning (M050-11) and the double-save fix. Made-up data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionRecordPaymentTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var bank = 0L
    private var card = 0L
    private var groceries = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Fake bank", AccountType.CURRENT, opening = 10_000_000)
        card = kit.account(
            "Fake card", AccountType.CREDIT_CARD, opening = -845_000,
            card = CardDetails(balanceDate = LocalDate.of(2026, 11, 10), cycle = BillingCycle(15, 20), defaultPaymentAccountId = bank),
        )
        groceries = kit.category("Groceries")
    }

    @After
    fun tearDown() = kit.close()

    private fun openPayment(): EditTransactionViewModel {
        val vm = kit.open(kit.handle(cardPaymentFor = card))
        assertTrue(kit.waitUntil { vm.state.value.balances.containsKey(card) })
        return vm
    }

    @Test
    fun opensWithCardFixedDefaultSourceOwedAndDue() {
        val s = openPayment().state.value
        assertTrue(s.isCardPayment)
        assertEquals(TransactionType.TRANSFER, s.type)
        assertEquals(card, s.toAccountId)
        assertEquals(bank, s.accountId)
        assertEquals(845_000L, s.cardOwed)
        // Statement 15 Nov + 20 days.
        assertEquals(LocalDate.of(2026, 12, 5), s.cardDue)
        assertFalse(s.canRepeat)
        assertEquals(listOf(bank), s.selectableAccounts.map { it.id })
    }

    @Test
    fun typeCannotBeChangedInThisMode() {
        val vm = openPayment()
        vm.setType(TransactionType.INCOME)
        assertEquals(TransactionType.TRANSFER, vm.state.value.type)
    }

    @Test
    fun fullOutstandingSuggestsTheOwedAmountAndNothingAtZero() {
        val vm = openPayment()
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals(Money.toEditableText(845_000), vm.state.value.amountText)

        val paid = kit.account("Fake paid card", AccountType.CREDIT_CARD, opening = 0)
        val zero = kit.open(kit.handle(cardPaymentFor = paid))
        assertTrue(kit.waitUntil { zero.state.value.balances.containsKey(paid) })
        assertEquals(0L, zero.state.value.cardOwed)
        zero.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals("", zero.state.value.amountText)
    }

    @Test
    fun cardWithoutCycleHasNoDueDate() {
        val plain = kit.account("Fake plain card", AccountType.CREDIT_CARD, opening = -100)
        val vm = kit.open(kit.handle(cardPaymentFor = plain))
        assertNull(vm.state.value.cardDue)
    }

    @Test
    fun noDefaultSourcePreselectsNothingAndSaveStaysBlocked() {
        val noDefault = kit.account("Fake card B", AccountType.CREDIT_CARD, opening = -500)
        val vm = kit.open(kit.handle(cardPaymentFor = noDefault))
        assertNull(vm.state.value.accountId)
        assertTrue(vm.state.value.saveBlocked)
        vm.setAmount("10")
        vm.save()
        assertTrue(kit.allTransactions().isEmpty())
        assertEquals("Choose the account you pay from", vm.state.value.errors.values.single())
        vm.setAccount(bank)
        assertFalse(vm.state.value.saveBlocked)
    }

    @Test
    fun defaultSourceThatNoLongerQualifiesIsNotPreselected() {
        runBlocking { kit.repos.accounts().setArchived(bank, true) }
        val vm = kit.open(kit.handle(cardPaymentFor = card))
        assertNull(vm.state.value.accountId)
    }

    @Test
    fun savesAnOrdinaryTransferWithNoIncomeOrExpense() {
        val vm = openPayment()
        vm.setAmount("5000")
        kit.saveAndWait(vm)
        val saved = kit.allTransactions().single()
        assertEquals(TransactionType.TRANSFER, saved.type)
        assertEquals(500_000L, saved.amount)
        assertEquals(bank, saved.accountId)
        assertEquals(card, saved.toAccountId)
        val balances = runBlocking { kit.repos.accounts().observeBalances().first() }
        assertEquals(-345_000L, balances[card])
        assertEquals(9_500_000L, balances[bank])
    }

    @Test
    fun restoreReopensTheSameMode() {
        val h = kit.handle(cardPaymentFor = card)
        val first = kit.open(h)
        first.setAmount("12")
        first.flushDraft() // the screen's call when it pauses
        val again = kit.open(h)
        assertTrue(again.state.value.isCardPayment)
        assertEquals("12", again.state.value.amountText)
        val draft = first.state.value.toDraft()
        assertEquals(card, draft.cardPaymentFor)
        assertEquals(card, EditFormState().withDraft(draft).cardPaymentFor)
    }

    @Test
    fun balanceDateWarningFollowsTheCardAndTheDate() {
        val vm = kit.open()
        vm.setAccount(card)
        vm.setDate(LocalDate.of(2026, 11, 1))
        assertTrue(vm.state.value.balanceDateWarning)
        vm.setDate(LocalDate.of(2026, 11, 10))
        assertFalse(vm.state.value.balanceDateWarning)
        vm.setType(TransactionType.INCOME)
        vm.setDate(LocalDate.of(2026, 11, 1))
        assertFalse(vm.state.value.balanceDateWarning)
        // A transfer to the card is judged by the destination.
        vm.setType(TransactionType.TRANSFER)
        vm.setAccount(bank)
        vm.setToAccount(card)
        assertTrue(vm.state.value.balanceDateWarning)
    }

    @Test
    fun doubleTapSavesAnExpenseOnce() {
        val vm = kit.open()
        vm.setAccount(bank)
        vm.setCategory(groceries)
        vm.setAmount("100")
        vm.save()
        vm.save()
        assertTrue(kit.waitUntil { kit.allTransactions().isNotEmpty() })
        Thread.sleep(200)
        assertEquals(1, kit.allTransactions().size)
        assertTrue(vm.state.value.saving)
    }

    @Test
    fun doubleTapSavesAPaymentOnce() {
        val vm = openPayment()
        vm.setAmount("100")
        vm.save()
        vm.save()
        assertTrue(kit.waitUntil { kit.allTransactions().isNotEmpty() })
        Thread.sleep(200)
        assertEquals(1, kit.allTransactions().size)
    }

    @Test
    fun doubleTapSavesARuleOnce() {
        val vm = kit.open()
        vm.setAccount(bank)
        vm.setCategory(groceries)
        vm.setAmount("100")
        vm.setRepeat(RepeatOption.MONTHLY)
        vm.save()
        vm.save()
        Thread.sleep(500)
        val rules = runBlocking { kit.recurring.observeCalendar(Space.SHARED, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1), kit.today.today.value).first() }
        assertEquals(1, rules.size)
    }

    @Test
    fun aFailedSaveCanBeTriedAgain() {
        val vm = openPayment()
        vm.setAmount("100")
        // The date is in a month that is closed: the save is refused and the button comes back.
        runBlocking { kit.repos.monthLocks.close(java.time.YearMonth.of(2026, 10)) }
        vm.setDate(LocalDate.of(2026, 10, 5))
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.generalError != null })
        // The button comes back just after the message, on another thread.
        assertTrue(kit.waitUntil { !vm.state.value.saving })
        assertTrue(vm.state.value.generalError != null)
        assertTrue(kit.allTransactions().isEmpty())
    }
}
