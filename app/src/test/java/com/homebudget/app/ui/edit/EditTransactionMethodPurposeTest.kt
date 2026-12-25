package com.homebudget.app.ui.edit

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.UserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Payment method and purpose on the Expense screen (B11.md § 3.5). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionMethodPurposeTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private val viewModels = TestViewModels()
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())

    /** The first account made is the default account. */
    private var bank = 0L
    private var other = 0L
    private var cash = 0L
    private var food = 0L
    private var salary = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        bank = kit.account("Fake bank", AccountType.SAVINGS)
        other = kit.account("Fake other bank", AccountType.CURRENT)
        cash = kit.account("Fake cash", AccountType.CASH)
        food = kit.category("Fake food")
        salary = kit.category("Fake pay", CategoryKind.INCOME)
        runBlocking { kit.repos.accounts().setDefaultAccount(bank) }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        scope.cancel()
        kit.close()
    }

    private val methods get() = kit.repos.paymentMethods()
    private val purposes get() = kit.repos.purposes()

    private fun method(name: String, vararg accounts: Long, defaultFor: Set<Long> = emptySet()): Long = runBlocking {
        methods.save(
            PaymentMethod(name = name, type = PaymentMethodType.UPI, accountIds = accounts.toSet(), defaultAccountIds = defaultFor),
        )
    }

    private fun purpose(name: String): Long = runBlocking { (purposes.create(name) as PurposeCreate.Created).id }

    private fun setActive(id: Long, active: Boolean) = runBlocking { methods.setActive(id, active) }

    private fun open(h: SavedStateHandle = kit.handle()): EditTransactionViewModel {
        val vm = kit.open(h)
        val count = runBlocking { methods.observeMethods().first().size to purposes.observePurposes().first().size }
        assertTrue(kit.waitUntil { vm.state.value.let { it.paymentMethods.size >= count.first && it.purposes.size >= count.second } })
        return vm
    }

    private fun expense(
        account: Long = bank, method: Long? = null, purpose: Long? = null, refund: Boolean = false,
    ): Long = runBlocking {
        kit.repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 45_000, accountId = account, categoryId = food, isRefund = refund,
                occurredAt = LocalDateTime.of(2026, 11, 12, 18, 20), paymentMethodId = method, purposeId = purpose,
            ),
        )
    }

    private fun duplicate(id: Long) = open(kit.handle().apply { set("duplicateOf", id) })

    private fun choice(vm: EditTransactionViewModel) = vm.state.value.let { it.accountId to it.paymentMethodId }

    private fun stored(id: Long) = kit.allTransactions().single { it.id == id }

    private fun EditTransactionViewModel.fill() {
        setAmount("450")
        setCategory(food)
    }

    private fun saveRefused(vm: EditTransactionViewModel, field: TxField, text: String) {
        val before = kit.allTransactions().size
        vm.save()
        assertTrue(kit.waitUntil { vm.state.value.errors[field] != null })
        assertEquals(text, vm.state.value.errors[field])
        assertEquals(before, kit.allTransactions().size)
    }

    // ---- what a new expense starts with ----

    @Test
    fun aNewExpenseStartsWithTheDefaultMethod() {
        method("UPI app X", bank)
        val card = method("Card Y", bank, defaultFor = setOf(bank))

        val vm = open()

        assertEquals(bank to card, choice(vm))
        assertFalse(vm.state.value.accountPicked)
        assertEquals(BackDecision.LEAVE, vm.onBack())
    }

    @Test
    fun aNewExpenseStartsWithTheOnlyActiveMethod() {
        val upi = method("UPI app X", bank)
        setActive(method("Card Y", bank), false)

        val vm = open()

        assertEquals(bank to upi, choice(vm))
        assertEquals(BackDecision.LEAVE, vm.onBack())
    }

    @Test
    fun severalMethodsWithoutADefaultLeaveTheFieldEmptyAndSaveAsksForAnAccount() {
        method("UPI app X", bank)
        method("Card Y", bank)

        val vm = open()

        assertEquals(null to null, choice(vm))
        assertEquals(BackDecision.LEAVE, vm.onBack())
        vm.fill()
        // A new expense with nothing chosen gets the ordinary missing-account message (B11.md § 3.3).
        saveRefused(vm, TxField.ACCOUNT, "Choose an account")
    }

    @Test
    fun anAccountWithoutAnActiveMethodStartsAsItself() {
        setActive(method("UPI app X", bank), false)

        val vm = open()

        assertEquals(bank to null, choice(vm))
        vm.fill()
        kit.saveAndWait(vm)
        assertNull(kit.allTransactions().single().paymentMethodId)
    }

    @Test
    fun aCreditCardWithoutADefaultStartsAsItself() {
        val card = kit.account("Fake card", AccountType.CREDIT_CARD, card = CardDetails())
        method("Pay app W", card)
        method("Pay app V", card)
        runBlocking { kit.repos.accounts().setDefaultAccount(card) }

        assertEquals(card to null, choice(open()))
    }

    // ---- pick and save ----

    @Test
    fun thePickedMethodAndPurposeAreSavedAndShownAgain() {
        method("UPI app X", bank, defaultFor = setOf(bank))
        val upi = method("UPI app Z", other)
        val trip = purpose("Fake Trip")
        val vm = open()

        vm.pickAccount(other, upi)
        vm.setPurpose(trip)
        assertTrue(vm.state.value.accountPicked)
        vm.fill()
        kit.saveAndWait(vm)

        val saved = kit.allTransactions().single()
        assertEquals(listOf(other, upi, trip), listOf(saved.accountId, saved.paymentMethodId, saved.purposeId))
        val again = open(kit.handle(id = saved.id))
        assertEquals(other to upi, choice(again))
        assertEquals(trip, again.state.value.purposeId)
        assertTrue(again.state.value.accountPicked)
        assertEquals(BackDecision.LEAVE, again.onBack())
    }

    @Test
    fun anOldExpenseWithoutAMethodIsSavedUnchanged() {
        val id = expense()
        method("UPI app X", bank, defaultFor = setOf(bank))
        method("Card Y", bank)
        val vm = open(kit.handle(id = id))

        assertEquals(bank to null, choice(vm))
        vm.setNote("Fake note")
        kit.saveAndWait(vm)

        assertEquals("Fake note", stored(id).note)
        assertNull(stored(id).paymentMethodId)
    }

    @Test
    fun aStoredInactiveMethodAndPurposeStay() {
        val upi = method("UPI app X", bank)
        val trip = purpose("Fake Trip")
        val id = expense(method = upi, purpose = trip)
        setActive(upi, false)
        runBlocking { purposes.setActive(trip, false) }
        val vm = open(kit.handle(id = id))

        vm.setNote("Fake note")
        kit.saveAndWait(vm)

        assertEquals(listOf(upi, trip, "Fake note"), stored(id).let { listOf(it.paymentMethodId, it.purposeId, it.note) })
    }

    @Test
    fun aStoredMethodCannotMoveToAnAccountItIsNotLinkedTo() {
        val upi = method("UPI app X", bank)
        val id = expense(method = upi)
        val vm = open(kit.handle(id = id))

        vm.pickAccount(cash, upi)
        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.errors[TxField.ACCOUNT] != null })
        assertEquals("This payment method isn't linked to Fake cash. Choose another one.", vm.state.value.errors[TxField.ACCOUNT])
        assertEquals(bank, stored(id).accountId)
    }

    @Test
    fun aMethodThatBecameInactiveWhileTheFormIsOpenIsRefused() {
        val upi = method("UPI app X", bank)
        val vm = open()
        vm.fill()
        setActive(upi, false)
        assertTrue(kit.waitUntil { vm.state.value.selectedMethod?.active == false })

        saveRefused(vm, TxField.ACCOUNT, "This payment method is inactive. Choose another one.")
    }

    @Test
    fun aPurposeThatBecameInactiveIsRefusedAndItsSectionOpens() {
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.fill()
        vm.setPurpose(trip)
        vm.setOptionalExpanded(false)
        runBlocking { purposes.setActive(trip, false) }
        assertTrue(kit.waitUntil { vm.state.value.purposes.single().active.not() })

        saveRefused(vm, TxField.PURPOSE, "This purpose is inactive. Choose another one or clear it.")
        assertTrue(vm.state.value.optionalExpanded)
    }

    @Test
    fun anUnfinishedSumAndAnInactivePurposeAreBothShownAndThePurposeSectionOpens() {
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.fill()
        vm.setAmount("150+")
        vm.setPurpose(trip)
        vm.setOptionalExpanded(false)
        runBlocking { purposes.setActive(trip, false) }
        assertTrue(kit.waitUntil { vm.state.value.purposes.single().active.not() })

        saveRefused(vm, TxField.PURPOSE, "This purpose is inactive. Choose another one or clear it.")
        assertEquals("Finish the sum, for example 150+50", vm.state.value.errors[TxField.AMOUNT])
        assertTrue(vm.state.value.optionalExpanded)
    }

    @Test
    fun aSavedExpensesInactivePurposeCanBeClearedAndPickedAgain() {
        val trip = purpose("Fake Trip")
        val id = expense(purpose = trip)
        runBlocking { purposes.setActive(trip, false) }
        val vm = open(kit.handle(id = id))

        vm.setPurpose(null)
        vm.setPurpose(trip)
        kit.saveAndWait(vm)

        assertNull(vm.state.value.errors[TxField.PURPOSE])
        assertEquals(trip, stored(id).purposeId)
    }

    // ---- purposes ----

    @Test
    fun saveWaitsWhileANewPurposeIsBeingSaved() {
        val vm = open()
        vm.fill()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        // An open transaction keeps the purpose write waiting until the test lets it go.
        val holder = thread {
            kit.db.runInTransaction(
                Runnable {
                    held.countDown()
                    release.await(30, TimeUnit.SECONDS)
                },
            )
        }
        try {
            assertTrue(held.await(10, TimeUnit.SECONDS))

            vm.createPurpose("Fake Trip")
            assertTrue(vm.state.value.changingPurpose)
            vm.save()

            // Nothing was started; the database is not read here because the transaction is still open.
            assertFalse(vm.state.value.saving)
            assertNull(vm.state.value.purposeId)
        } finally {
            release.countDown()
            holder.join(10_000)
        }
        assertTrue(kit.waitUntil { !vm.state.value.changingPurpose && vm.state.value.purposeId != null })
        assertTrue(kit.allTransactions().isEmpty())

        kit.saveAndWait(vm)

        val made = runBlocking { purposes.observePurposes().first().single() }
        assertEquals(made.id, kit.allTransactions().single().purposeId)
    }

    @Test
    fun aRefusedPurposeNameShowsItsProblemAndSaveIsNoLongerHeld() {
        val vm = open()

        vm.createPurpose("   ")

        assertTrue(kit.waitUntil { vm.state.value.errors[TxField.PURPOSE] != null && !vm.state.value.changingPurpose })
        assertNull(vm.state.value.purposeId)
        assertTrue(runBlocking { purposes.observePurposes().first().isEmpty() })
    }

    @Test
    fun aNewPurposeIsSavedAtOnceAndPicked() {
        val vm = open()

        vm.createPurpose("Fake Trip")

        assertTrue(kit.waitUntil { vm.state.value.purposeId != null })
        val made = runBlocking { purposes.observePurposes().first().single() }
        assertEquals("Fake Trip" to made.id, made.name to vm.state.value.purposeId)
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun anEqualNamePicksTheExistingPurpose() {
        val trip = purpose("Fake Trip")
        val vm = open()

        vm.createPurpose(" fake  TRIP")

        assertTrue(kit.waitUntil { vm.state.value.purposeId == trip })
        assertEquals(1, runBlocking { purposes.observePurposes().first().size })
    }

    @Test
    fun makingAPurposeActivePicksIt() {
        val trip = purpose("Fake Trip")
        runBlocking { purposes.setActive(trip, false) }
        val vm = open()

        vm.makePurposeActive(trip)

        assertTrue(kit.waitUntil { vm.state.value.purposeId == trip })
        assertTrue(runBlocking { purposes.observePurposes().first().single().active })
    }

    // ---- Duplicate ----

    @Test
    fun aCopyKeepsAnActiveLinkedMethodAndAnActivePurpose() {
        val upi = method("UPI app X", bank)
        val trip = purpose("Fake Trip")

        val s = duplicate(expense(method = upi, purpose = trip)).state.value

        assertEquals(listOf(bank, upi, trip), listOf(s.accountId, s.paymentMethodId, s.purposeId))
        assertFalse(s.methodNotCopied || s.purposeNotCopied || s.accountPicked)
    }

    @Test
    fun aCopyLeavesAnInactiveMethodAndPurposeOutWithNotes() {
        val upi = method("UPI app X", bank)
        method("Card Y", bank, defaultFor = setOf(bank))
        val trip = purpose("Fake Trip")
        val id = expense(method = upi, purpose = trip)
        setActive(upi, false)
        runBlocking { purposes.setActive(trip, false) }

        val vm = duplicate(id)

        assertEquals(bank to null, choice(vm))
        assertNull(vm.state.value.purposeId)
        assertTrue(vm.state.value.methodNotCopied && vm.state.value.purposeNotCopied)
        assertFalse(vm.state.value.needsMethod)
        vm.pickAccount(cash, null)
        assertFalse(vm.state.value.methodNotCopied)
    }

    @Test
    fun aCopyLeavesAnInactivePurposeOutAndSaysItIsNotAvailableHere() {
        val trip = purpose("Fake Trip")
        val id = expense(purpose = trip)
        runBlocking { purposes.setActive(trip, false) }

        val s = duplicate(id).state.value

        assertNull(s.purposeId)
        assertTrue(s.purposeNotCopied)
        assertEquals("Purpose wasn't copied because it isn't available here.", PURPOSE_NOT_COPIED)
        assertEquals(trip, stored(id).purposeId)
    }

    @Test
    fun aPrivateCopyLeavesASharedPurposeOutAndSaysItIsNotAvailableHere() {
        val trip = purpose("Fake Trip")
        val id = expense(purpose = trip)
        runBlocking { kit.repos.transactions().moveSpace(id, toPrivate = true) }
        val space = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }

        val vm = viewModels.track(
            EditTransactionViewModel(
                kit.handle().apply { set("duplicateOf", id) }, kit.repos.transactions(space), kit.recurring,
                kit.repos.accounts(space), kit.repos.categories(space), kit.settings, kit.messages, kit.repos.monthLocks,
                kit.repos.expenseFamily, kit.repos.bills(), DiscardedEntryStore(), space, kit.today,
                methodRepository = kit.repos.paymentMethods(space), purposeRepository = kit.repos.purposes(space),
            ),
        )
        assertTrue(kit.waitUntil { !vm.state.value.loading })

        val s = vm.state.value
        assertFalse(s.notFound)
        assertNull(s.purposeId)
        assertTrue(s.purposeNotCopied)
        assertEquals("Purpose wasn't copied because it isn't available here.", PURPOSE_NOT_COPIED)
        // The original keeps its shared purpose.
        val original = runBlocking { kit.db.transactionDao().getById(id)!! }
        assertEquals(true to trip, original.isPrivate to original.purposeId)
    }

    @Test
    fun anotherMethodOrPurposeIsNoLongerTheSameAsTheCopiedExpense() {
        val upi = method("UPI app X", bank)
        val trip = purpose("Fake Trip")
        val copy = duplicate(expense(method = upi)).state.value

        assertTrue(copy.sameAsCopiedOriginal(copy.copy(note = copy.note)))
        assertFalse(copy.copy(paymentMethodId = null).sameAsCopiedOriginal(copy))
        assertFalse(copy.copy(purposeId = trip).sameAsCopiedOriginal(copy))
    }

    // ---- repeating ----

    @Test
    fun aRaisedEntryHasTheRulesAccountAndNoMethodAndCanGetOne() {
        val upi = method("UPI app X", bank)
        val rule = runBlocking {
            kit.recurring.saveRule(
                RuleDraft(
                    type = TransactionType.EXPENSE, amount = 45_000, accountId = bank, categoryId = food, payee = "Fake rent",
                    frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 5, 10, 0),
                ),
            )
        }
        val vm = open(kit.handle(raiseRuleId = rule, raiseCycle = 0))

        assertEquals(bank to null, choice(vm))
        assertTrue(vm.state.value.offersMethods)
        assertFalse(vm.state.value.needsMethod)
        vm.pickAccount(bank, upi)
        kit.saveAndWait(vm)

        assertEquals(upi, kit.allTransactions().single().paymentMethodId)
    }

    @Test
    fun repeatHidesTheChoiceAndSwitchedOffBringsItBack() {
        val upi = method("UPI app X", bank)
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.pickAccount(bank, upi)
        vm.setPurpose(trip)

        vm.setRepeat(RepeatOption.MONTHLY)
        assertFalse(vm.state.value.offersMethods)
        vm.setRepeat(null)

        assertTrue(vm.state.value.offersMethods)
        assertEquals(bank to upi, choice(vm))
        assertEquals(trip, vm.state.value.purposeId)
    }

    @Test
    fun anotherAccountPickedWhileRepeatIsOnBringsItsOwnMethod() {
        val upi = method("UPI app X", bank)
        val card = method("Card Y", other)
        val vm = open()
        assertEquals(bank to upi, choice(vm))

        vm.setRepeat(RepeatOption.MONTHLY)
        vm.setAccount(other)
        vm.setRepeat(null)

        assertEquals(other to card, choice(vm))
    }

    @Test
    fun savingWithRepeatOnPutsNoMethodOrPurposeOnTheAddedEntry() {
        val upi = method("UPI app X", bank)
        val trip = purpose("Fake Trip")
        val vm = open()
        vm.fill()
        vm.pickAccount(bank, upi)
        vm.setPurpose(trip)
        vm.setRepeat(RepeatOption.MONTHLY)
        vm.setExecutionMode(ExecutionMode.AUTO)
        vm.setDate(LocalDate.of(2026, 11, 20))

        kit.saveAndWait(vm)
        runBlocking { kit.recurring.postDue(LocalDate.of(2026, 11, 20)) }

        val added = kit.allTransactions().single()
        assertEquals(listOf(bank, null, null), listOf(added.accountId, added.paymentMethodId, added.purposeId))
    }

    // ---- gift and reloadable cards ----

    @Test
    fun aGiftOrReloadableCardCanBePickedWithoutAMethod() {
        for (type in listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)) {
            val card = kit.account("Fake $type", type)
            method("Pay app W $type", card)
            method("Pay app V $type", card)
            val vm = open()
            assertTrue(kit.waitUntil { vm.state.value.accountGroups.any { it.account.id == card } })
            assertTrue("$type", vm.state.value.accountGroups.single { it.account.id == card }.selectable)

            vm.pickAccount(card, null)
            vm.fill()
            kit.saveAndWait(vm)

            assertTrue("$type", vm.state.value.errors.isEmpty())
            assertNull("$type", kit.allTransactions().single { it.accountId == card }.paymentMethodId)
        }
    }

    // ---- type ----

    @Test
    fun incomeAndTransferClearMethodAndPurposeAndKeepTheAccount() {
        val upi = method("UPI app X", other)
        val trip = purpose("Fake Trip")
        for (type in listOf(TransactionType.INCOME, TransactionType.TRANSFER)) {
            val vm = open()
            vm.pickAccount(other, upi)
            vm.setPurpose(trip)

            vm.setType(type)

            val s = vm.state.value
            assertEquals("$type", listOf(other, null, null), listOf(s.accountId, s.paymentMethodId, s.purposeId))
            assertFalse(s.offersMethods)
        }
    }

    private fun incomeToExpense(account: Long): EditTransactionViewModel {
        val vm = open(kit.handle(type = "INCOME"))
        vm.setAccount(account)
        vm.setType(TransactionType.EXPENSE)
        return vm
    }

    @Test
    fun incomeToExpenseTakesTheDefaultElseTheOnlyMethodOfTheSameAccount() {
        method("UPI app X", bank)
        val default = method("Card Y", bank, defaultFor = setOf(bank))
        val only = method("UPI app Z", other)

        assertEquals(bank to default, choice(incomeToExpense(bank)))
        assertEquals(other to only, choice(incomeToExpense(other)))
        assertEquals(cash to null, choice(incomeToExpense(cash)))
        assertFalse(incomeToExpense(cash).state.value.needsMethod)
    }

    @Test
    fun incomeToExpenseWithSeveralMethodsKeepsTheAccountAndSaveAsksForAMethod() {
        val upi = method("UPI app X", other)
        method("Card Y", other)
        val vm = incomeToExpense(other)

        assertEquals(other to null, choice(vm))
        assertTrue(vm.state.value.needsMethod)
        vm.fill()
        saveRefused(vm, TxField.ACCOUNT, "Choose a payment method.")

        vm.pickAccount(other, upi)
        kit.saveAndWait(vm)
        assertEquals(upi, kit.allTransactions().single().paymentMethodId)
    }

    @Test
    fun incomeToExpenseOnACreditCardTakesItsDefaultMethodElseTheCardItself() {
        val withDefault = kit.account("Fake card", AccountType.CREDIT_CARD, card = CardDetails())
        val without = kit.account("Fake other card", AccountType.CREDIT_CARD, card = CardDetails())
        val default = method("Pay app W", withDefault, defaultFor = setOf(withDefault))
        method("Pay app V", without)
        method("Pay app U", without)

        assertEquals(withDefault to default, choice(incomeToExpense(withDefault)))
        val vm = incomeToExpense(without)
        assertEquals(without to null, choice(vm))
        assertFalse(vm.state.value.needsMethod)

        vm.fill()
        kit.saveAndWait(vm)
        assertEquals(without to null, kit.allTransactions().single().let { it.accountId to it.paymentMethodId })
    }

    // ---- Refund ----

    @Test
    fun refundRemovesAFilledInMethodAndSavesWithoutOne() {
        method("UPI app X", bank)
        val vm = open()

        vm.setRefund(true)

        assertEquals(bank to null, choice(vm))
        vm.fill()
        kit.saveAndWait(vm)
        assertEquals(true to null, kit.allTransactions().single().let { it.isRefund to it.paymentMethodId })
    }

    @Test
    fun refundKeepsAPickedMethodAlsoWhenSwitchedOffAgain() {
        val upi = method("UPI app X", bank)
        method("Card Y", bank)
        val vm = open()
        vm.pickAccount(bank, upi)

        vm.setRefund(true)
        assertEquals(bank to upi, choice(vm))
        vm.setRefund(false)
        assertEquals(bank to upi, choice(vm))
    }

    @Test
    fun refundOffAsksForAMethodWhereThereAreSeveral() {
        method("UPI app X", bank)
        method("Card Y", bank)
        val vm = open()
        vm.setRefund(true)
        vm.pickAccount(bank, null)
        assertFalse(vm.state.value.needsMethod)

        vm.setRefund(false)

        assertEquals(bank to null, choice(vm))
        assertTrue(vm.state.value.needsMethod)
    }

    // ---- empty Account, then Income, Transfer or Repeat (rule 36) ----

    private val changes = listOf<Pair<String, (EditTransactionViewModel) -> Unit>>(
        "Income" to { it.setType(TransactionType.INCOME) },
        "Transfer" to { it.setType(TransactionType.TRANSFER) },
        "Repeat" to { it.setRepeat(RepeatOption.MONTHLY) },
    )

    /** Several methods without a default: a new expense starts without an account. */
    private fun openEmpty(): EditTransactionViewModel {
        val vm = open()
        assertEquals(null to null, choice(vm))
        return vm
    }

    private fun severalMethods() {
        method("UPI app X", bank)
        method("Card Y", bank)
    }

    @Test
    fun anEmptyAccountGetsTheDefaultOneAtEachChange() {
        severalMethods()
        for ((name, change) in changes) {
            val vm = openEmpty()
            change(vm)
            val s = vm.state.value
            assertEquals(name, bank to null, s.accountId to s.paymentMethodId)
            assertNull(name, s.toAccountId)
        }
    }

    @Test
    fun withoutAValidDefaultTheAccountStaysEmptyAndSaveAsksForOne() {
        severalMethods()
        for ((name, change) in changes) {
            val vm = openEmpty()
            // Archived while the form is open; the other accounts have no say in it.
            runBlocking { listOf(bank, other, cash).forEach { kit.repos.accounts().setArchived(it, true) } }
            assertTrue(kit.waitUntil { vm.state.value.allAccounts.all { it.archived } })
            change(vm)
            assertNull(name, vm.state.value.accountId)
            vm.setAmount("450")
            vm.save()
            assertTrue(name, kit.waitUntil { vm.state.value.errors[TxField.ACCOUNT] != null })
            runBlocking { listOf(bank, other, cash).forEach { kit.repos.accounts().setArchived(it, false) } }
        }
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun aPickedAccountIsNeverReplaced() {
        severalMethods()
        val upi = method("UPI app Z", other)
        for ((name, change) in changes) {
            val vm = openEmpty()
            vm.pickAccount(other, upi)
            change(vm)
            assertEquals(name, other, vm.state.value.accountId)
        }
    }

    @Test
    fun repeatOffAgainAsksForAMethodOfTheFilledInAccount() {
        severalMethods()
        val vm = openEmpty()

        vm.setRepeat(RepeatOption.MONTHLY)
        assertFalse(vm.state.value.needsMethod)
        vm.setRepeat(null)

        assertEquals(bank to null, choice(vm))
        assertTrue(vm.state.value.needsMethod)
    }

    // ---- drafts ----

    @Test
    fun theFormComesBackWithItsChoiceAndHowItWasMade() {
        val upi = method("UPI app X", bank)
        val trip = purpose("Fake Trip")
        val filled = kit.handle()
        open(filled).setOptionalExpanded(true)
        val picked = kit.handle()
        open(picked).apply { pickAccount(bank, upi); setPurpose(trip) }

        val first = open(filled)
        assertEquals(bank to upi, choice(first))
        first.setRefund(true)
        assertNull("filled in, not picked", first.state.value.paymentMethodId)

        val second = open(picked)
        assertEquals(trip, second.state.value.purposeId)
        second.setRefund(true)
        assertEquals("picked", upi, second.state.value.paymentMethodId)
    }

    @Test
    fun aMissingChoiceIsStillAskedForAfterTheFormCameBack() {
        severalMethods()
        val h = kit.handle(type = "INCOME")
        open(h).setType(TransactionType.EXPENSE)

        assertTrue(open(h).state.value.needsMethod)
    }

    @Test
    fun aMethodAndPurposeDeletedMeanwhileAreCleared() {
        val upi = method("UPI app X", bank)
        severalMethods()
        val trip = purpose("Fake Trip")
        val h = kit.handle()
        open(h).apply { pickAccount(bank, upi); setPurpose(trip) }
        runBlocking {
            assertTrue(methods.deleteIfUnused(upi))
            assertTrue(purposes.deleteIfUnused(trip))
        }

        val s = open(h).state.value

        assertEquals(listOf(bank, null, null), listOf(s.accountId, s.paymentMethodId, s.purposeId))
        assertTrue(s.needsMethod)
    }

    @Test
    fun aDiscardedExpenseIsRestoredWithItsMethodAndPurpose() {
        val upi = method("UPI app X", other)
        val trip = purpose("Fake Trip")
        val store = DiscardedEntryStore()
        val requests = CopyOnWriteArrayList<Long>()
        val shown = CopyOnWriteArrayList<UserMessage>()
        scope.launch { store.restoreRequests.collect { requests += it } }
        scope.launch { kit.messages.messages.collect { shown += it } }
        fun openWith(h: SavedStateHandle): EditTransactionViewModel {
            val vm = viewModels.track(EditTransactionViewModel(
                h, kit.repos.transactions(), kit.recurring, kit.repos.accounts(), kit.repos.categories(), kit.settings, kit.messages,
                kit.repos.monthLocks, kit.repos.expenseFamily, kit.repos.bills(), store, todayProvider = kit.today,
                methodRepository = methods, purposeRepository = purposes,
            ))
            assertTrue(kit.waitUntil { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.paymentMethods.isNotEmpty() } })
            return vm
        }
        val vm = openWith(kit.handle())
        vm.pickAccount(other, upi)
        vm.setPurpose(trip)
        assertEquals(BackDecision.LEAVE_AND_KEEP, vm.onBack())
        assertTrue(kit.waitUntil { shown.isNotEmpty() })
        runBlocking { shown.last().onAction!!.invoke() }
        assertTrue(kit.waitUntil { requests.isNotEmpty() })

        val restored = openWith(kit.handle().apply { set("restoreToken", requests.single()) })

        assertEquals(other to upi, choice(restored))
        assertEquals(trip, restored.state.value.purposeId)
        assertNotNull(restored.state.value.account)
        // Still not saved: leaving keeps it again.
        assertEquals(BackDecision.LEAVE_AND_KEEP, restored.onBack())
    }
}
