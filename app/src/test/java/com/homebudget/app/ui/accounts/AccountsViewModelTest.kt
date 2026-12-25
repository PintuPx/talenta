package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.RoomInvestmentRepository
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** 0.5.0 A10.1: Accounts groups, card rows, the account dialog flows and Gain/Loss (made-up data). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AccountsViewModelTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var accounts: AccountRepository
    private val today = TestTodayProvider(LocalDate.of(2027, 1, 3))
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val viewModels = TestViewModels()

    private val yen = object : CurrencyProvider {
        override val currencyCode: Flow<String> = flowOf("JPY")
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        accounts = repos.accounts()
        // The seeded default accounts are removed so every test starts with exactly the accounts it creates.
        runBlocking { accounts.observeAccounts().first().forEach { accounts.deleteIfUnused(it.id) } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(
        repository: AccountRepository = accounts,
        currency: CurrencyProvider? = null,
        investmentClock: Clock = clock,
    ): AccountsViewModel {
        val investments = RoomInvestmentRepository(db, investmentClock, repos.writer, SharedSpaceProvider)
        val vm = if (currency == null) {
            AccountsViewModel(repository, investments, UserMessages(), SavedStateHandle(), SharedSpaceProvider, today)
        } else {
            AccountsViewModel(repository, investments, UserMessages(), SavedStateHandle(), SharedSpaceProvider, today, currency)
        }
        viewModels.track(vm)
        scope.launch { vm.state.collect {} }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun save(a: Account): Long = runBlocking { accounts.save(a) }

    private fun row(vm: AccountsViewModel, id: Long) =
        (vm.state.value.active + vm.state.value.archived).first { it.account.id == id }

    private fun awaitRow(vm: AccountsViewModel, id: Long) {
        waitFor { (vm.state.value.active + vm.state.value.archived).any { it.account.id == id } }
    }

    // ---- groups ----

    @Test
    fun theTwoGroupsAreAlwaysListedEvenWithNoAccounts() {
        val vm = vm()
        waitFor { !vm.state.value.loading }
        val groups = vm.state.value.groups
        assertEquals(listOf(AccountGroup.BANK, AccountGroup.CARDS), groups.map { it.group })
        assertEquals(listOf("0 accounts", "0 cards"), groups.map { it.countText })
        assertEquals(listOf(0L, 0L), groups.map { it.balance })
    }

    @Test
    fun groupsCountOnlyActiveAccounts() {
        val cash = save(Account(name = "Fake wallet", type = AccountType.CASH))
        val savings = save(Account(name = "Fake savings", type = AccountType.SAVINGS))
        save(Account(name = "Fake fund", type = AccountType.INVESTMENT))
        val card = save(Account(name = "Fake card", type = AccountType.CREDIT_CARD))
        val oldCard = save(Account(name = "Fake old card", type = AccountType.CREDIT_CARD, archived = true))
        val vm = vm()
        awaitRow(vm, oldCard)

        val bank = vm.state.value.groups.first { it.group == AccountGroup.BANK }
        val cards = vm.state.value.groups.first { it.group == AccountGroup.CARDS }
        assertEquals(3, bank.count)
        assertEquals("3 accounts", bank.countText)
        assertEquals("Bank Accounts, 3 accounts", bank.spoken)
        assertEquals(1, cards.count)
        assertEquals("1 card", cards.countText)
        assertEquals(listOf(card), vm.state.value.activeIn(AccountGroup.CARDS).map { it.account.id })
        assertEquals(listOf(oldCard), vm.state.value.archivedIn(AccountGroup.CARDS).map { it.account.id })
        assertEquals(setOf(cash, savings), vm.state.value.activeIn(AccountGroup.BANK).map { it.account.id }.toSet().let { ids -> ids - ids.filter { id -> row(vm, id).account.type == AccountType.INVESTMENT }.toSet() })
    }

    @Test
    fun oneAccountOrCardUsesTheSingularCount() {
        assertEquals("1 account", AccountGroup.BANK.countText(1))
        assertEquals("2 accounts", AccountGroup.BANK.countText(2))
        assertEquals("1 card", AccountGroup.CARDS.countText(1))
        assertEquals("2 cards", AccountGroup.CARDS.countText(2))
    }

    @Test
    fun totalBalanceIsUnchangedByTheGrouping() {
        save(Account(name = "Fake wallet", type = AccountType.CASH, openingBalance = 350_000))
        save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, openingBalance = -120_000))
        save(Account(name = "Fake hidden", type = AccountType.SAVINGS, openingBalance = 900_000, includeInTotal = false))
        val vm = vm()
        waitFor { vm.state.value.active.size == 3 }
        assertEquals(230_000L, vm.state.value.total)
    }

    // ---- card rows ----

    @Test
    fun cardRowsShowOwedInCreditAndTheNextDueDate() {
        val owing = save(
            Account(
                name = "Fake owing", type = AccountType.CREDIT_CARD, openingBalance = -845_000,
                card = CardDetails(cycle = BillingCycle(statementDay = 15, paymentDueDays = 20)),
            ),
        )
        val credit = save(
            Account(
                name = "Fake credit", type = AccountType.CREDIT_CARD, openingBalance = 55_000,
                card = CardDetails(cycle = BillingCycle(statementDay = 15, paymentDueDays = 20)),
            ),
        )
        val noCycle = save(Account(name = "Fake plain", type = AccountType.CREDIT_CARD, openingBalance = -115_000))
        val vm = vm()
        awaitRow(vm, noCycle)

        val owingRow = row(vm, owing)
        assertEquals(845_000L, owingRow.owed)
        assertNull(owingRow.inCredit)
        assertEquals(LocalDate.of(2027, 1, 4), owingRow.nextDue)
        assertEquals("Due 4 Jan", dueText(owingRow.nextDue!!))
        val creditRow = row(vm, credit)
        assertEquals(0L, creditRow.owed)
        assertEquals(55_000L, creditRow.inCredit)
        assertEquals(LocalDate.of(2027, 1, 4), creditRow.nextDue)
        val plain = row(vm, noCycle)
        assertEquals(115_000L, plain.owed)
        assertNull(plain.nextDue)
    }

    @Test
    fun theDueDateMovesWhenTodayMoves() {
        val card = save(
            Account(
                name = "Fake card", type = AccountType.CREDIT_CARD, openingBalance = -100_000,
                card = CardDetails(cycle = BillingCycle(statementDay = 15, paymentDueDays = 20)),
            ),
        )
        val vm = vm()
        awaitRow(vm, card)
        assertEquals(LocalDate.of(2027, 1, 4), row(vm, card).nextDue)
        today.set(LocalDate.of(2027, 1, 10))
        waitFor { row(vm, card).nextDue == LocalDate.of(2027, 2, 4) }
    }

    @Test
    fun recordPaymentIsOnlyOnActiveCards() {
        val active = save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, openingBalance = -100_000))
        val archived = save(
            Account(
                name = "Fake old card", type = AccountType.CREDIT_CARD, archived = true,
                card = CardDetails(cycle = BillingCycle(15, 20)),
            ),
        )
        val bank = save(Account(name = "Fake savings", type = AccountType.SAVINGS))
        val vm = vm()
        awaitRow(vm, archived)

        assertTrue(row(vm, active).canRecordPayment)
        assertFalse(row(vm, archived).canRecordPayment)
        assertNull(row(vm, archived).nextDue)
        assertFalse(row(vm, bank).canRecordPayment)
        assertNull(row(vm, bank).owed)
    }

    @Test
    fun aCardRowHasItsStatementAndWasDueOnlyWhileUnpaid() {
        // Today is 3 Jan 2027: the statement of 15 Dec was due on 30 Dec.
        val bank = save(Account(name = "Fake bank", type = AccountType.CURRENT, openingBalance = 5_000_000))
        val card = save(
            Account(name = "Fake card", type = AccountType.CREDIT_CARD, openingBalance = -500_000, card = CardDetails(cycle = BillingCycle(15, 15))),
        )
        val vm = vm()
        awaitRow(vm, card)
        waitFor { row(vm, card).wasDue == LocalDate.of(2026, 12, 30) }
        assertNull(row(vm, bank).statement)
        runBlocking {
            repos.transactions().save(
                Transaction(
                    type = TransactionType.TRANSFER, amount = 500_000, accountId = bank, toAccountId = card,
                    occurredAt = LocalDateTime.of(2027, 1, 2, 9, 0),
                ),
            )
        }
        waitFor { row(vm, card).wasDue == null && row(vm, card).statement?.outstanding == 0L }
    }

    // ---- Gain / Loss on the adjusted value (D2.3, D2.5) ----

    @Test
    fun gainAndLossAreMeasuredOnTheAdjustedValue() {
        val bankId = save(Account(name = "Fake bank", type = AccountType.CURRENT, openingBalance = 5_000_000))
        val fund = save(Account(name = "Fake fund", type = AccountType.INVESTMENT))
        val txns = repos.transactions()
        fun transfer(amount: Long, at: LocalDateTime) = runBlocking {
            txns.save(Transaction(type = TransactionType.TRANSFER, amount = amount, accountId = bankId, toAccountId = fund, occurredAt = at))
        }
        transfer(800_000, LocalDateTime.of(2026, 11, 1, 9, 0))
        transfer(200_000, LocalDateTime.of(2026, 11, 10, 9, 0))
        transfer(50_000, LocalDateTime.of(2026, 11, 11, 9, 0))
        // Value 9,000 saved on 5 Nov; the later transfers (2,000 and 500) are added to it: 11,500 against 10,500 put in.
        val early = Clock.fixed(Instant.parse("2026-11-05T10:00:00Z"), ZoneOffset.UTC)
        val vm = vm(investmentClock = early)
        awaitRow(vm, fund)
        assertNull(row(vm, fund).gainLoss)
        runBlocking { RoomInvestmentRepository(db, early, repos.writer, SharedSpaceProvider).recordValue(fund, 900_000) }
        waitFor { row(vm, fund).currentValueMinor == 900_000L }

        val r = row(vm, fund)
        assertEquals(1_150_000L, r.balance)
        assertEquals(1_050_000L, r.contributionsBalance)
        assertEquals(100_000L, r.gainLoss)
    }

    // ---- decimals by currency (D2.2) ----

    @Test
    fun aZeroDecimalCurrencyRefusesAFractionAndAcceptsAWholeAmount() {
        val yenAccounts = AccountRepository(db, clock, repos.writer, SharedSpaceProvider, repos.defaultAccounts, yen)
        val vm = vm(yenAccounts, yen)
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake yen", openingText = "1000.50") }

        assertEquals("This currency has no decimals", vm.openingTypingWarning("1000.50"))
        vm.saveEditor()
        assertEquals("This currency has no decimals", vm.editor.value?.openingError)
        assertTrue(runBlocking { accounts.observeAccounts().first() }.none { it.name == "Fake yen" })

        vm.updateEditor { it.copy(openingText = "1000", openingError = null) }
        vm.saveEditor()
        waitFor { vm.editor.value == null }
        assertEquals(100_000L, runBlocking { accounts.observeAccounts().first() }.first { it.name == "Fake yen" }.openingBalance)
    }

    @Test
    fun renamingAGiftCardKeepsItsExpiryDate() {
        val expiry = LocalDate.of(2027, 1, 31)
        val id = save(Account(name = "Fake gift", type = AccountType.GIFT_CARD, expiresOn = expiry))
        val vm = vm()
        awaitRow(vm, id)

        vm.startEdit(row(vm, id).account)
        vm.updateEditor { it.copy(name = "Fake renamed") }
        vm.saveEditor()
        waitFor { vm.editor.value == null }

        val stored = runBlocking { accounts.observeAccounts().first() }.first { it.id == id }
        assertEquals("Fake renamed", stored.name)
        assertEquals(expiry, stored.expiresOn)
    }

    @Test
    fun aDoubleTapOnSaveCreatesOneAccount() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake double tap", openingText = "10") }
        vm.saveEditor()
        vm.saveEditor()
        waitFor { vm.editor.value == null }
        Thread.sleep(200)
        assertEquals(1, runBlocking { accounts.observeAccounts().first() }.count { it.name == "Fake double tap" })
    }

    @Test
    fun savingWorksAgainAfterARefusedSave() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake retry", openingText = "10.505") }
        vm.saveEditor()
        assertEquals("Use at most 2 decimal places", vm.editor.value?.openingError)
        vm.updateEditor { it.copy(openingText = "10", openingError = null) }
        vm.saveEditor()
        waitFor { vm.editor.value == null }
        assertEquals(1, runBlocking { accounts.observeAccounts().first() }.count { it.name == "Fake retry" })
    }

    @Test
    fun aDoubleTapOnMoveAndChangeTypeMovesOnce() {
        val source = save(Account(name = "Fake source", type = AccountType.CURRENT))
        val target = save(Account(name = "Fake target", type = AccountType.SAVINGS))
        val rule = runBlocking { db.insertRuleRows(listOf(source), expenseCat(), payee = "Fake Landlord") }
        val vm = vm()
        awaitRow(vm, source)
        vm.startEdit(row(vm, source).account)
        vm.updateEditor { it.copy(type = AccountType.INVESTMENT) }
        vm.saveEditor()
        waitFor { vm.movePrompt.value != null }

        vm.confirmMove()
        vm.confirmMove()
        waitFor { vm.editor.value == null }
        Thread.sleep(200)
        assertEquals(AccountType.INVESTMENT, runBlocking { db.accountDao().getById(source)!!.type })
        assertEquals(listOf(target), runBlocking { db.recurringDao().getVersions(rule.rule.id) }.map { it.accountId })
    }

    @Test
    fun aTwoDecimalCurrencyKeepsTheOldMessage() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake", openingText = "10.505") }
        vm.saveEditor()
        assertEquals("Use at most 2 decimal places", vm.editor.value?.openingError)
    }

    // ---- re-sign on card <-> other (D2.1) ----

    @Test
    fun leavingACardReSignsTheShownValue() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake card", type = AccountType.CREDIT_CARD, openingText = "500") }

        assertNull(vm.chooseType(AccountType.SAVINGS))

        assertEquals(AccountType.SAVINGS, vm.editor.value?.type)
        assertEquals("-500", vm.editor.value?.openingText)
    }

    @Test
    fun pickingCreditCardClosesTheDialogAndHandsOverTheReSignedValue() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake card", openingText = "-500", includeInTotal = false) }

        val json = vm.chooseType(AccountType.CREDIT_CARD)

        assertNull(vm.editor.value)
        val handoff = AccountEditorHandoff.decode(json)!!
        assertEquals(0L, handoff.id)
        assertEquals("Fake card", handoff.name)
        assertEquals(AccountType.CREDIT_CARD.name, handoff.type)
        assertEquals("500", handoff.openingText)
        assertFalse(handoff.includeInTotal)
    }

    @Test
    fun aSumIsEvaluatedWhenItIsReSigned() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake", openingText = "-300-200") }
        assertEquals("500", AccountEditorHandoff.decode(vm.chooseType(AccountType.CREDIT_CARD))!!.openingText)
    }

    @Test
    fun anUnfinishedAmountKeepsTheTypeAndShowsTheFieldError() {
        val vm = vm()
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Fake", openingText = "100+") }

        assertNull(vm.chooseType(AccountType.CREDIT_CARD))

        assertEquals(AccountType.SAVINGS, vm.editor.value?.type)
        assertEquals("Finish the sum, for example 150+50", vm.editor.value?.openingError)
        assertEquals("100+", vm.editor.value?.openingText)
    }

    @Test
    fun anExistingAccountKeepsItsIdInTheHandoff() {
        val id = save(Account(name = "Fake savings", type = AccountType.SAVINGS, openingBalance = -50_000))
        val vm = vm()
        awaitRow(vm, id)
        vm.startEdit(row(vm, id).account)
        assertEquals("-500", vm.editor.value?.openingText)

        val handoff = AccountEditorHandoff.decode(vm.chooseType(AccountType.CREDIT_CARD))!!
        assertEquals(id, handoff.id)
        assertEquals("500", handoff.openingText)
    }

    @Test
    fun theStoredNetPositionIsKeptWhenACardBecomesASavingsAccount() {
        val id = save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, openingBalance = -50_000))
        val vm = vm()
        awaitRow(vm, id)
        vm.startEdit(row(vm, id).account)
        assertEquals("500", vm.editor.value?.openingText)
        vm.chooseType(AccountType.SAVINGS)
        vm.saveEditor()
        waitFor { vm.editor.value == null }

        val saved = runBlocking { accounts.observeAccounts().first() }.first { it.id == id }
        assertEquals(AccountType.SAVINGS, saved.type)
        assertEquals(-50_000L, saved.openingBalance)
    }

    // ---- handoff in ----

    @Test
    fun theCardScreensHandoffOpensTheDialogWithTheTypedValues() {
        val vm = vm()
        val json = AccountEditorHandoff(
            id = 0, name = "Fake card", type = AccountType.SAVINGS.name, openingText = "-500",
            includeInTotal = false, archived = false,
        ).encode()

        vm.applyHandoff(json)

        val e = vm.editor.value!!
        assertEquals("Fake card", e.name)
        assertEquals(AccountType.SAVINGS, e.type)
        assertEquals("-500", e.openingText)
        assertFalse(e.includeInTotal)
        assertTrue(e.isNew)
    }

    @Test
    fun anUnreadableHandoffChangesNothing() {
        val vm = vm()
        vm.applyHandoff("not json")
        vm.applyHandoff(null)
        vm.applyHandoff("")
        assertNull(vm.editor.value)
    }

    @Test
    fun aHandoffOfAnExistingAccountOpensItsEdit() {
        val vm = vm()
        vm.applyHandoff(
            AccountEditorHandoff(id = 7, name = "Fake", type = AccountType.INVESTMENT.name, openingText = "100", archived = true).encode(),
        )
        val e = vm.editor.value!!
        assertEquals(7L, e.id)
        assertEquals(AccountType.INVESTMENT, e.type)
        assertTrue(e.archived)
        assertFalse(e.isNew)
    }

    // ---- Investment: Move repeating entries (M031-04, Q-A1) ----

    private suspend fun expenseCat() = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id

    @Test
    fun investmentWithRepeatingEntriesAsksBeforeMovingAndThenMovesThem() {
        val source = save(Account(name = "Fake source", type = AccountType.CURRENT))
        val target = save(Account(name = "Fake target", type = AccountType.SAVINGS))
        val rule = runBlocking { db.insertRuleRows(listOf(source), expenseCat(), payee = "Fake Landlord") }
        val vm = vm()
        awaitRow(vm, source)
        vm.startEdit(row(vm, source).account)
        vm.updateEditor { it.copy(type = AccountType.INVESTMENT) }

        vm.saveEditor()
        waitFor { vm.movePrompt.value != null }

        val prompt = vm.movePrompt.value!!
        assertEquals("Fake source", prompt.accountName)
        assertEquals(listOf("Fake Landlord"), prompt.rules.map { it.label })
        assertEquals(listOf(target), prompt.targets.map { it.id })
        assertEquals(target, prompt.targetId)
        assertNotNull(vm.editor.value)
        assertEquals(AccountType.CURRENT, runBlocking { db.accountDao().getById(source)!!.type })

        vm.confirmMove()
        waitFor { vm.editor.value == null }

        assertNull(vm.movePrompt.value)
        assertEquals(AccountType.INVESTMENT, runBlocking { db.accountDao().getById(source)!!.type })
        assertEquals(listOf(target), runBlocking { db.recurringDao().getVersions(rule.rule.id) }.map { it.accountId })
    }

    @Test
    fun cancellingTheMoveKeepsTheDialogAndChangesNothing() {
        val source = save(Account(name = "Fake source", type = AccountType.CURRENT))
        save(Account(name = "Fake target", type = AccountType.SAVINGS))
        val rule = runBlocking { db.insertRuleRows(listOf(source), expenseCat()) }
        val vm = vm()
        awaitRow(vm, source)
        vm.startEdit(row(vm, source).account)
        vm.updateEditor { it.copy(type = AccountType.INVESTMENT) }
        vm.saveEditor()
        waitFor { vm.movePrompt.value != null }

        vm.dismissMovePrompt()

        assertNull(vm.movePrompt.value)
        assertEquals(AccountType.INVESTMENT, vm.editor.value?.type)
        assertEquals(AccountType.CURRENT, runBlocking { db.accountDao().getById(source)!!.type })
        assertEquals(listOf(source), runBlocking { db.recurringDao().getVersions(rule.rule.id) }.map { it.accountId })
    }

    @Test
    fun theMoveTargetCanBeChanged() {
        val source = save(Account(name = "Fake source", type = AccountType.CURRENT))
        save(Account(name = "Fake first", type = AccountType.SAVINGS))
        val second = save(Account(name = "Fake second", type = AccountType.CASH))
        val rule = runBlocking { db.insertRuleRows(listOf(source), expenseCat()) }
        val vm = vm()
        awaitRow(vm, source)
        vm.startEdit(row(vm, source).account)
        vm.updateEditor { it.copy(type = AccountType.INVESTMENT) }
        vm.saveEditor()
        waitFor { vm.movePrompt.value != null }

        vm.chooseMoveTarget(second)
        vm.confirmMove()
        waitFor { vm.editor.value == null }

        assertEquals(listOf(second), runBlocking { db.recurringDao().getVersions(rule.rule.id) }.map { it.accountId })
    }

    @Test
    fun withNoOtherAccountThePromptHasNoTargets() {
        val source = save(Account(name = "Fake source", type = AccountType.CURRENT))
        runBlocking { db.insertRuleRows(listOf(source), expenseCat()) }
        val vm = vm()
        awaitRow(vm, source)
        vm.startEdit(row(vm, source).account)
        vm.updateEditor { it.copy(type = AccountType.INVESTMENT) }

        vm.saveEditor()
        waitFor { vm.movePrompt.value != null }

        assertTrue(vm.movePrompt.value!!.targets.isEmpty())
        assertNull(vm.movePrompt.value!!.targetId)
        vm.confirmMove()
        assertEquals(AccountType.CURRENT, runBlocking { db.accountDao().getById(source)!!.type })
    }

    @Test
    fun anInvestmentChangeWithNoRepeatingEntriesSavesDirectly() {
        val source = save(Account(name = "Fake source", type = AccountType.CURRENT, openingBalance = 10_000))
        val vm = vm()
        awaitRow(vm, source)
        vm.startEdit(row(vm, source).account)
        vm.updateEditor { it.copy(type = AccountType.INVESTMENT) }

        vm.saveEditor()
        waitFor { vm.editor.value == null }

        assertNull(vm.movePrompt.value)
        assertEquals(AccountType.INVESTMENT, runBlocking { db.accountDao().getById(source)!!.type })
    }

    // ---- wording helpers ----

    @Test
    fun ordinalDaysFollowEnglishRules() {
        assertEquals(
            listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "23rd", "31st"),
            listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 23, 31).map { ordinalDay(it) },
        )
    }
}
