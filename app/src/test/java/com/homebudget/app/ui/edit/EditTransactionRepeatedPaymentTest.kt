package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.ui.common.BackDecision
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
import java.time.LocalDateTime
import java.time.YearMonth

/** Payment type, its suggested amount, the repeated payment question and Repeat this payment (0.6.0). Made-up data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionRepeatedPaymentTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private val today = TestTodayProvider(LocalDate.of(2026, 12, 1))
    private var bank = 0L
    private var card = 0L
    private var food = 0L

    /** Statement of 15 Nov: 20,000; paid 15,000 on 30 Nov; 3,000 newer. Left to pay 5,000, owed 8,000. */
    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root, LocalDate.of(2026, 12, 1))
        bank = kit.account("Fake bank", AccountType.CURRENT, opening = 10_000_000)
        card = kit.account(
            "Fake card", AccountType.CREDIT_CARD,
            card = CardDetails(balanceDate = LocalDate.of(2026, 9, 1), cycle = BillingCycle(15, 15), defaultPaymentAccountId = bank),
        )
        food = kit.category("Groceries")
        buy(2_000_000, LocalDateTime.of(2026, 11, 10, 12, 0))
        buy(300_000, LocalDateTime.of(2026, 11, 20, 12, 0))
        pay(1_500_000, LocalDateTime.of(2026, 11, 30, 9, 0))
    }

    @After
    fun tearDown() = kit.close()

    private fun buy(amount: Long, at: LocalDateTime) = runBlocking {
        kit.repos.transactions().save(Transaction(type = TransactionType.EXPENSE, amount = amount, accountId = card, categoryId = food, occurredAt = at))
    }
    private fun pay(amount: Long, at: LocalDateTime) = runBlocking {
        kit.repos.transactions().save(Transaction(type = TransactionType.TRANSFER, amount = amount, accountId = bank, toAccountId = card, occurredAt = at))
    }
    private fun text(rupees: Long) = Money.toEditableText(rupees * 100)
    private fun payment() = kit.open(kit.handle(cardPaymentFor = card), today)
    private fun transfers() = kit.allTransactions().count { it.type == TransactionType.TRANSFER }
    private fun rule(mode: AmountMode, amount: Long?, type: CardPaymentType? = null, into: Long = card) = runBlocking {
        kit.recurring.saveRule(
            RuleDraft(
                type = TransactionType.TRANSFER, amountMode = mode, amount = amount, accountId = bank, toAccountId = into,
                frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 12, 1, 9, 0), cardPaymentType = type,
            ),
        )
    }
    private fun raise(rule: Long) = kit.open(kit.handle(raiseRuleId = rule), today)
    private fun versionsOf(rule: Long) = runBlocking { kit.recurring.observeRule(rule).first()!!.versions }

    @Test
    fun theTypeSetsTheAmountUntilOneIsTyped() {
        val vm = payment()
        assertEquals(CardPaymentType.STATEMENT_DUE, vm.state.value.paymentType)
        assertEquals(text(5_000), vm.state.value.amountText)
        assertEquals(LocalDate.of(2026, 11, 30), vm.state.value.cardWasDue)
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals(text(8_000), vm.state.value.amountText)
        vm.setPaymentType(CardPaymentType.STATEMENT_DUE)
        assertEquals(text(5_000), vm.state.value.amountText)
        vm.setAmount("6000")
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals("6000", vm.state.value.amountText)
        vm.setAmount("")
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals(text(8_000), vm.state.value.amountText)
    }

    @Test
    fun aNewPurchaseUpdatesAnUntouchedSuggestion() {
        val vm = payment()
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        buy(100_000, LocalDateTime.of(2026, 12, 1, 8, 0))
        assertTrue(kit.waitUntil { vm.state.value.amountText == text(9_000) })
    }

    @Test
    fun moreThanIsOwedCanStillBeSaved() {
        val vm = payment()
        vm.setAmount("9000")
        kit.saveAndWait(vm)
        assertEquals(900_000L, kit.allTransactions().maxBy { it.id }.amount)
    }

    @Test
    fun typeAndAmountSurviveProcessDeathAndAnOldDraftLoads() {
        val h = kit.handle(cardPaymentFor = card)
        kit.open(h, today).setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        val again = kit.open(h, today)
        assertEquals(CardPaymentType.FULL_OUTSTANDING, again.state.value.paymentType)
        assertEquals(text(8_000), again.state.value.amountText)
        again.setPaymentType(CardPaymentType.STATEMENT_DUE)
        assertEquals(text(5_000), again.state.value.amountText)
        assertNull(EditFormState().withDraft(EditFormDraft()).paymentType)
    }

    @Test
    fun backAsksOnlyAfterAChange() {
        val opened = payment().state.value.toDraft()
        val vm = payment()
        assertTrue(vm.state.value.toDraft().copy(date = opened.date, time = opened.time).sameFormAs(opened))
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertFalse(vm.state.value.toDraft().copy(date = opened.date, time = opened.time, amountText = opened.amountText).sameFormAs(opened))
    }

    @Test
    fun aRefreshedSuggestionIsNotAnUnsavedChange() {
        val vm = payment()
        buy(100_000, LocalDateTime.of(2026, 11, 10, 8, 0))
        assertTrue(kit.waitUntil { vm.state.value.amountText == text(6_000) })
        assertEquals(BackDecision.LEAVE, vm.onBack())
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals(BackDecision.ASK_DISCARD, vm.onBack())
    }

    @Test
    fun goingBackToTheOpenedTypeAfterNewFiguresIsNoChange() {
        val vm = payment()
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        buy(100_000, LocalDateTime.of(2026, 11, 10, 8, 0))
        assertTrue(kit.waitUntil { vm.state.value.amountText == text(9_000) })
        vm.setPaymentType(CardPaymentType.STATEMENT_DUE)
        assertEquals(text(6_000), vm.state.value.amountText)
        assertEquals(BackDecision.LEAVE, vm.onBack())
    }

    @Test
    fun aTypedAmountStaysWhenNewFiguresArrive() {
        val vm = payment()
        vm.setAmount("4000")
        buy(100_000, LocalDateTime.of(2026, 11, 10, 8, 0))
        assertTrue(kit.waitUntil { vm.state.value.cardStatement?.outstanding == 900_000L })
        assertEquals("4000", vm.state.value.amountText)
    }

    @Test
    fun afterProcessDeathAnUntouchedAmountFollowsTheNewStatement() {
        fun reopened(change: (EditTransactionViewModel) -> Unit): EditTransactionViewModel {
            val h = kit.handle(cardPaymentFor = card)
            change(kit.open(h, TestTodayProvider(LocalDate.of(2026, 12, 15))).also { assertEquals(text(5_000), it.state.value.amountText) })
            return kit.open(h, TestTodayProvider(LocalDate.of(2026, 12, 16)))
        }
        val untouched = reopened {}
        assertEquals(text(8_000), untouched.state.value.amountText)
        assertEquals(BackDecision.LEAVE, untouched.onBack())
        assertEquals("4000", reopened { it.setAmount("4000"); it.flushDraft() }.state.value.amountText)
    }

    @Test
    fun afterRestoreThePaymentTypeStillSetsTheAmount() {
        val other = kit.account("Fake card B", AccountType.CREDIT_CARD, opening = -500_000, card = CardDetails(cycle = BillingCycle(15, 15)))
        runBlocking {
            kit.repos.transactions().save(
                Transaction(type = TransactionType.EXPENSE, amount = 300_000, accountId = other, categoryId = food, occurredAt = LocalDateTime.of(2026, 11, 20, 12, 0)),
            )
        }
        val vm = kit.open(kit.handle(cardPaymentFor = other), today)
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals(BackDecision.LEAVE_AND_KEEP, vm.onBack())
        val restored = kit.open(kit.handle().also { it["restoreToken"] = 1L }, today)
        assertEquals(CardPaymentType.FULL_OUTSTANDING, restored.state.value.paymentType)
        assertEquals(text(8_000), restored.state.value.amountText)
        restored.setPaymentType(CardPaymentType.STATEMENT_DUE)
        assertEquals(text(5_000), restored.state.value.amountText)
    }

    private fun newPayment(at: LocalDateTime): EditTransactionViewModel = payment().apply {
        setAmount("5000")
        setDate(at.toLocalDate())
        setTime(at.toLocalTime())
    }

    @Test
    fun anEqualPaymentWithin24HoursAsksFirst() {
        pay(500_000, LocalDateTime.of(2026, 11, 30, 17, 0))
        val vm = newPayment(LocalDateTime.of(2026, 11, 30, 18, 0))
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.REPEATED_PAYMENT })
        assertEquals(
            RepeatedPayment(500_000, "Fake bank", "Fake card", LocalDateTime.of(2026, 11, 30, 17, 0)),
            vm.state.value.repeatedPayment,
        )
        assertTrue(kit.waitUntil { !vm.state.value.saving })
        vm.dismissDialog()
        assertEquals("Cancel saves nothing", 2, transfers())
        assertNull(vm.state.value.repeatedPayment)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.REPEATED_PAYMENT && !vm.state.value.saving })
        vm.confirmRepeatedPayment()
        vm.confirmRepeatedPayment()
        assertTrue(kit.waitUntil { transfers() == 3 })
        Thread.sleep(200)
        assertEquals("a double tap saves one", 3, transfers())
    }

    /** An untouched suggestion of 2,500 whose equal payment was saved an hour before: the question is open. */
    private fun askedAboutTheSuggestion(): EditTransactionViewModel {
        pay(250_000, LocalDateTime.of(2026, 11, 30, 17, 0))
        val vm = payment().apply { setDate(LocalDate.of(2026, 11, 30)); setTime(LocalDateTime.of(2026, 11, 30, 18, 0).toLocalTime()) }
        assertEquals(text(2_500), vm.state.value.amountText)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.REPEATED_PAYMENT && !vm.state.value.saving })
        buy(100_000, LocalDateTime.of(2026, 11, 10, 8, 0))
        Thread.sleep(300)
        assertEquals("figures wait for the answer", text(2_500), vm.state.value.amountText)
        return vm
    }

    @Test
    fun saveAnywaySavesTheAmountTheQuestionShowed() {
        val vm = askedAboutTheSuggestion()
        vm.confirmRepeatedPayment()
        assertTrue(kit.waitUntil { transfers() == 3 })
        assertEquals(250_000L, kit.allTransactions().maxBy { it.id }.amount)
    }

    @Test
    fun cancelTakesTheFiguresThatWaited() {
        val vm = askedAboutTheSuggestion()
        vm.dismissDialog()
        assertTrue(kit.waitUntil { vm.state.value.amountText == text(3_500) })
        assertEquals(2, transfers())
    }

    @Test
    fun aRefusedSaveAfterTheQuestionTakesTheFiguresThatWaited() {
        val vm = askedAboutTheSuggestion()
        runBlocking { kit.repos.monthLocks.close(YearMonth.of(2026, 11)) }
        assertTrue(kit.waitUntil { vm.state.value.dateMonthClosed })
        vm.confirmRepeatedPayment()
        assertTrue(kit.waitUntil { vm.state.value.amountText == text(3_500) })
        assertEquals(2, transfers())
    }

    @Test
    fun aCopiedCardPaymentAsksOnlyOneQuestion() {
        val original = pay(70_000, LocalDateTime.of(2026, 11, 23, 9, 0))
        val vm = kit.open(kit.handle(type = "TRANSFER").also { it["duplicateOf"] = original }, today)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog != null && !vm.state.value.saving })
        assertEquals(SaveDialog.DUPLICATE, vm.state.value.pendingDialog)
        vm.dismissDialog()
        pay(70_000, LocalDateTime.of(vm.state.value.date, vm.state.value.time).minusHours(1))
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog != null && !vm.state.value.saving })
        assertEquals(SaveDialog.REPEATED_PAYMENT, vm.state.value.pendingDialog)
        vm.confirmRepeatedPayment()
        assertTrue(kit.waitUntil { transfers() == 4 })
        assertNull(vm.state.value.pendingDialog)
    }

    @Test
    fun aRaisedCardPaymentAsksAndSavesOnceForItsCycle() {
        val id = rule(AmountMode.FIXED, 70_000)
        val vm = raise(id)
        pay(70_000, LocalDateTime.of(vm.state.value.date, vm.state.value.time).minusHours(1))
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.REPEATED_PAYMENT && !vm.state.value.saving })
        vm.confirmRepeatedPayment()
        vm.confirmRepeatedPayment()
        assertTrue(kit.waitUntil { transfers() == 3 })
        Thread.sleep(200)
        assertEquals(1, kit.allTransactions().count { it.recurringId == id })
    }

    @Test
    fun aWeekLaterDoesNotAsk() {
        pay(500_000, LocalDateTime.of(2026, 11, 23, 18, 0))
        kit.saveAndWait(newPayment(LocalDateTime.of(2026, 11, 30, 18, 0)))
        assertEquals(3, transfers())
    }

    @Test
    fun editingAPaymentAndATransferToABankNeverAsk() {
        val at = LocalDateTime.of(2026, 11, 30, 17, 0)
        pay(500_000, at)
        val second = pay(500_000, at.plusMinutes(5))
        val edit = kit.open(kit.handle(id = second), today)
        edit.setNote("Fake note")
        kit.saveAndWait(edit)

        val other = kit.account("Fake savings", AccountType.SAVINGS)
        fun toBank() = kit.open(kit.handle(type = "TRANSFER"), today).apply {
            setAccount(bank); setToAccount(other); setAmount("5000"); setDate(at.toLocalDate()); setTime(at.toLocalTime())
        }
        kit.saveAndWait(toBank())
        kit.saveAndWait(toBank())
        assertEquals(5, transfers())
    }

    @Test
    fun aClosedMonthIsRefusedBeforeTheQuestion() {
        pay(500_000, LocalDateTime.of(2026, 11, 30, 17, 0))
        runBlocking { kit.repos.monthLocks.close(YearMonth.of(2026, 11)) }
        val vm = newPayment(LocalDateTime.of(2026, 11, 30, 18, 0))
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.generalError != null })
        assertNull(vm.state.value.pendingDialog)
        assertEquals(2, transfers())
    }

    @Test
    fun aVariablePaymentIsWorkedOutAgainWhenRaised() {
        val due = rule(AmountMode.VARIABLE, 1_800_000)
        val full = rule(AmountMode.VARIABLE, 1_800_000, CardPaymentType.FULL_OUTSTANDING)
        buy(100_000, LocalDateTime.of(2026, 12, 1, 8, 0))
        assertEquals(text(5_000), raise(due).state.value.amountText)
        assertEquals(CardPaymentType.STATEMENT_DUE, raise(due).state.value.paymentType)
        val vm = raise(full)
        assertEquals(text(9_000), vm.state.value.amountText)
        assertEquals("nothing is saved before confirming", 1, transfers())
        vm.setAmount("4000")
        kit.saveAndWait(vm)
        assertEquals(400_000L, kit.allTransactions().maxBy { it.id }.amount)
        assertEquals(1_800_000L, versionsOf(full).single().amount)
    }

    @Test
    fun aFixedPaymentKeepsItsAmountAndShowsNoType() {
        val s = raise(rule(AmountMode.FIXED, 1_800_000)).state.value
        assertEquals(text(18_000), s.amountText)
        assertNull(s.paymentType)
    }

    @Test
    fun withoutAStatementARaiseUsesTheEstimate() {
        val plain = kit.account("Fake plain card", AccountType.CREDIT_CARD, opening = -500_000)
        assertEquals(text(18_000), raise(rule(AmountMode.VARIABLE, 1_800_000, into = plain)).state.value.amountText)
        assertEquals("", raise(rule(AmountMode.VARIABLE, null, into = plain)).state.value.amountText)
    }

    @Test
    fun aNewRepeatingCardPaymentCannotBeAutomatic() {
        val vm = kit.open(kit.handle(type = "TRANSFER", cardPaymentFor = card, repeat = true), today)
        vm.setAmount("5000")
        vm.setExecutionMode(ExecutionMode.AUTO)
        assertEquals(ExecutionMode.ASK, vm.state.value.whenDue)
        kit.saveAndWait(vm)
        assertEquals(ExecutionMode.ASK, runBlocking { kit.db.recurringDao().getAll().single().executionMode })
    }

    @Test
    fun anExistingCardRuleThatAsksFirstOffersNoAutomaticChoice() {
        val id = rule(AmountMode.FIXED, 500_000)
        val vm = kit.open(kit.handle(recurringId = id), today)
        assertTrue(vm.state.value.asksFirstOnly)
        vm.setExecutionMode(ExecutionMode.AUTO)
        kit.saveAndWait(vm)
        assertEquals(ExecutionMode.ASK, runBlocking { kit.db.recurringDao().getAll().single().executionMode })
    }

    @Test
    fun anExistingAutomaticCardRuleKeepsItsChoice() {
        val id = rule(AmountMode.FIXED, 500_000)
        // As an earlier version could save it; setMode refuses this now.
        runBlocking { kit.db.recurringDao().let { dao -> dao.update(dao.getById(id)!!.copy(executionMode = ExecutionMode.AUTO)) } }
        val vm = kit.open(kit.handle(recurringId = id), today)
        assertEquals(ExecutionMode.AUTO, vm.state.value.whenDue)
        kit.saveAndWait(vm)
        assertEquals(ExecutionMode.AUTO, runBlocking { kit.db.recurringDao().getAll().single().executionMode })
        assertEquals(1, versionsOf(id).size)
    }

    @Test
    fun anAutomaticTransferPointedAtACardAsksFirst() {
        val id = rule(AmountMode.FIXED, 500_000, into = kit.account("Fake savings", AccountType.SAVINGS))
        runBlocking { kit.recurring.setMode(id, ExecutionMode.AUTO) }
        val vm = kit.open(kit.handle(recurringId = id), today)
        assertFalse(vm.state.value.asksFirstOnly)
        vm.setToAccount(card)
        assertTrue(vm.state.value.asksFirstOnly)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.RULE_CHANGES })
        vm.confirmRuleChanges()
        assertTrue(kit.waitUntil { versionsOf(id).size == 2 })
        assertEquals(ExecutionMode.ASK, runBlocking { kit.db.recurringDao().getById(id)!!.executionMode })
    }

    @Test
    fun anAutomaticCardRulePointedAtAnotherCardAsksFirst() {
        val id = rule(AmountMode.FIXED, 500_000)
        runBlocking { kit.db.recurringDao().let { dao -> dao.update(dao.getById(id)!!.copy(executionMode = ExecutionMode.AUTO)) } }
        val otherCard = kit.account("Fake other card", AccountType.CREDIT_CARD)
        val vm = kit.open(kit.handle(recurringId = id), today)
        assertFalse(vm.state.value.asksFirstOnly)
        vm.setToAccount(otherCard)
        assertTrue(vm.state.value.asksFirstOnly)
        assertEquals(ExecutionMode.ASK, vm.state.value.whenDue)
        vm.setToAccount(card)
        assertEquals("back to its own card", ExecutionMode.AUTO, vm.state.value.whenDue)
    }

    @Test
    fun aRuleWithAnOpenCardPaymentSavesNothingWhenMadeAutomatic() {
        val id = rule(AmountMode.FIXED, 500_000)
        val savings = kit.account("Fake savings", AccountType.SAVINGS)
        val vm = kit.open(kit.handle(recurringId = id), today)
        vm.setToAccount(savings)
        vm.setExecutionMode(ExecutionMode.AUTO)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.RULE_CHANGES })
        vm.confirmRuleChanges()
        assertTrue(kit.waitUntil { vm.state.value.generalError != null })
        assertEquals(1, versionsOf(id).size)
        assertEquals(ExecutionMode.ASK, runBlocking { kit.db.recurringDao().getById(id)!!.executionMode })
    }

    @Test
    fun repeatThisPaymentOpensTheOrdinaryRepeatForm() {
        val vm = kit.open(kit.handle(type = "TRANSFER", cardPaymentFor = card, repeat = true), today)
        val s = vm.state.value
        assertFalse(s.isCardPayment)
        assertEquals(RepeatOption.MONTHLY, s.repeat)
        assertEquals(card, s.toAccountId)
        assertEquals(bank, s.accountId)
        assertNull(s.paymentType)
        vm.setAmountMode(AmountMode.VARIABLE)
        assertEquals(CardPaymentType.STATEMENT_DUE, vm.state.value.paymentType)
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        assertEquals("the estimate is not filled", "", vm.state.value.amountText)
        kit.saveAndWait(vm)
        assertEquals("no payment is recorded", 1, transfers())
        val id = runBlocking { kit.db.recurringDao().getAll().single().id }
        assertEquals(CardPaymentType.FULL_OUTSTANDING, versionsOf(id).single().cardPaymentType)
    }

    @Test
    fun theTypeIsHiddenAwayFromAVariableCardPayment() {
        val vm = kit.open(kit.handle(type = "TRANSFER", cardPaymentFor = card, repeat = true), today)
        vm.setAmountMode(AmountMode.VARIABLE)
        vm.setToAccount(kit.account("Fake savings", AccountType.SAVINGS).also { id -> kit.waitUntil { vm.state.value.allAccounts.any { it.id == id } } })
        assertNull(vm.state.value.paymentType)
        vm.setToAccount(card)
        assertEquals(CardPaymentType.STATEMENT_DUE, vm.state.value.paymentType)
        vm.setAmountMode(AmountMode.FIXED)
        assertNull(vm.state.value.paymentType)
    }

    @Test
    fun openingAnOldRuleAndSavingMakesNoNewVersion() {
        val id = rule(AmountMode.VARIABLE, null)
        val vm = kit.open(kit.handle(recurringId = id), today)
        assertEquals(CardPaymentType.STATEMENT_DUE, vm.state.value.paymentType)
        kit.saveAndWait(vm)
        assertNull(versionsOf(id).single().cardPaymentType)
    }

    @Test
    fun aChangedTypeAppliesFromTheNextCycle() {
        val id = rule(AmountMode.VARIABLE, null)
        val vm = kit.open(kit.handle(recurringId = id), today)
        vm.setPaymentType(CardPaymentType.FULL_OUTSTANDING)
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.pendingDialog == SaveDialog.RULE_CHANGES })
        vm.confirmRuleChanges()
        assertTrue(kit.waitUntil { versionsOf(id).size == 2 })
        assertEquals(listOf(null, CardPaymentType.FULL_OUTSTANDING), versionsOf(id).map { it.cardPaymentType })
        assertEquals("the open cycle keeps the old type", text(5_000), raise(id).state.value.amountText)
    }
}
