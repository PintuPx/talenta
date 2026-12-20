package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.investment.InvestmentRepository
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.CycleState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 0.5.0 A5.1: account and card saves, type changes, default payment account, Investment move (made-up data). */
@RunWith(AndroidJUnit4::class)
class AccountCardRepositoryTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov10 = LocalDateTime.of(2026, 11, 10, 9, 30)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var accounts: AccountRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        accounts = repos.accounts()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun cashId() = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
    private suspend fun expenseCat() = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
    private suspend fun account(id: Long) = accounts.observeAccounts().first().first { it.id == id }

    private suspend fun expectRefused(contains: String? = null, block: suspend () -> Unit): IntegrityException {
        try {
            block()
        } catch (e: IntegrityException) {
            if (contains != null) assertTrue(e.message ?: "", (e.message ?: "").contains(contains))
            return e
        }
        fail("expected an IntegrityException")
        throw IllegalStateException()
    }

    private val yen = object : CurrencyProvider {
        override val currencyCode: Flow<String> = flowOf("JPY")
    }

    // ---- type changes (D2.1) ----

    @Test
    fun netPositionAndTotalAreEqualForEachTypeChangeWithTransactions() = runTest {
        val types = listOf(
            AccountType.CASH, AccountType.SAVINGS, AccountType.CURRENT, AccountType.OTHER, AccountType.CREDIT_CARD,
        )
        val cash = cashId()
        val category = expenseCat()
        for (from in types) for (to in types) {
            if (from == to) continue
            val id = accounts.save(Account(name = "Fake $from to $to", type = from, openingBalance = -20_000))
            val txns = repos.transactions()
            txns.save(Transaction(type = TransactionType.EXPENSE, amount = 3_000, accountId = id, categoryId = category, occurredAt = nov10))
            txns.save(Transaction(type = TransactionType.TRANSFER, amount = 4_000, accountId = cash, toAccountId = id, occurredAt = nov10))
            val before = accounts.observeBalances().first()
            val totalBefore = FinanceRules.totalBalance(accounts.observeAccounts().first(), before)

            accounts.save(account(id).copy(type = to))

            val after = accounts.observeBalances().first()
            assertEquals("$from to $to: net position", before[id], after[id])
            assertEquals("$from to $to: opening kept", -20_000L, db.accountDao().getById(id)!!.openingBalance)
            assertEquals("$from to $to: total", totalBefore, FinanceRules.totalBalance(accounts.observeAccounts().first(), after))
        }
    }

    @Test
    fun accountWithOnlyTransfersCanBecomeAnInvestmentButIncomeOrExpenseBlocksIt() = runTest {
        val cash = cashId()
        val transferOnly = accounts.save(Account(name = "Fake transfers", type = AccountType.CURRENT))
        repos.transactions().save(Transaction(type = TransactionType.TRANSFER, amount = 1_000, accountId = cash, toAccountId = transferOnly, occurredAt = nov10))
        accounts.save(account(transferOnly).copy(type = AccountType.INVESTMENT))
        assertEquals(AccountType.INVESTMENT, db.accountDao().getById(transferOnly)!!.type)

        val spender = accounts.save(Account(name = "Fake spender", type = AccountType.CURRENT, openingBalance = 5_000))
        repos.transactions().save(Transaction(type = TransactionType.EXPENSE, amount = 100, accountId = spender, categoryId = expenseCat(), occurredAt = nov10))
        expectRefused { accounts.save(account(spender).copy(type = AccountType.INVESTMENT)) }
        assertEquals(AccountType.CURRENT, db.accountDao().getById(spender)!!.type)
    }

    // ---- Investment type change and repeating rules (Q10, Q-A1) ----

    @Test
    fun investmentIsRefusedWhileRulesUseTheAccountAndListsThem() = runTest {
        val source = accounts.save(Account(name = "Fake source", type = AccountType.CURRENT))
        val target = accounts.save(Account(name = "Fake target", type = AccountType.SAVINGS))
        val rule = db.insertRuleRows(listOf(source), expenseCat(), payee = "Fake Landlord")
        // A rule that only transfers from the account does not count.
        db.insertRuleRows(listOf(source), null, type = TransactionType.TRANSFER, toAccountId = target)
        // A deleted rule counts too, even with no kept cycle: the backup validator refuses its versions on an Investment account (Q-A1, review F3).
        val deletedRule = db.insertRuleRows(listOf(source), expenseCat(), deletedAt = 5, endCycle = 1)

        val error = expectRefused { accounts.save(account(source).copy(type = AccountType.INVESTMENT)) }

        val listed = (error as RulesUseAccountException).rules
        assertEquals(listOf(rule.rule.id, deletedRule.rule.id), listed.map { it.ruleId })
        assertEquals("Fake Landlord", listed.first().label)
        assertFalse(listed.first().deleted)
        assertTrue(listed.last().deleted)
        assertEquals(listed, accounts.rulesBlockingInvestment(source))
        assertEquals(AccountType.CURRENT, db.accountDao().getById(source)!!.type)
    }

    @Test
    fun aDeletedRuleWithKeptCyclesBlocksAndIsMarkedDeleted() = runTest {
        val source = accounts.save(Account(name = "Fake source", type = AccountType.CURRENT))
        val deleted = db.insertRuleRows(listOf(source), expenseCat(), deletedAt = 5, endCycle = 1)
        db.recurringDao().insertCycle(RecurringCycleEntity(ruleId = deleted.rule.id, cycle = 0, state = CycleState.KEPT, createdAt = 1, updatedAt = 1))

        val use = accounts.rulesBlockingInvestment(source).single()

        assertEquals(deleted.rule.id, use.ruleId)
        assertTrue(use.deleted)
    }

    @Test
    fun onlyTransferRulesDoNotBlockTheInvestmentChange() = runTest {
        val source = accounts.save(Account(name = "Fake source", type = AccountType.CURRENT))
        val other = accounts.save(Account(name = "Fake other", type = AccountType.SAVINGS))
        db.insertRuleRows(listOf(source), null, type = TransactionType.TRANSFER, toAccountId = other)
        accounts.save(account(source).copy(type = AccountType.INVESTMENT))
        assertEquals(AccountType.INVESTMENT, db.accountDao().getById(source)!!.type)
    }

    @Test
    fun moveRulesToMovesEveryVersionAndTheTypeTogetherWithHistory() = runTest {
        val cash = cashId()
        val source = accounts.save(Account(name = "Fake source", type = AccountType.CURRENT))
        val target = accounts.save(Account(name = "Fake target", type = AccountType.SAVINGS))
        // Version 0 uses the account, version 1 another account: only version 0 moves.
        val rule = db.insertRuleRows(listOf(source, cash), expenseCat())
        // Several versions on the account move; a transfer version stays.
        val both = db.insertRuleRows(listOf(source, source), expenseCat())
        val transferRule = db.insertRuleRows(listOf(source), null, type = TransactionType.TRANSFER, toAccountId = target)
        repos.transactions().save(Transaction(type = TransactionType.TRANSFER, amount = 700, accountId = cash, toAccountId = source, occurredAt = nov10))
        val posted = db.transactionDao().getAll().single()

        accounts.save(account(source).copy(type = AccountType.INVESTMENT), moveRulesTo = target)

        assertEquals(AccountType.INVESTMENT, db.accountDao().getById(source)!!.type)
        assertEquals(listOf(target, cash), db.recurringDao().getVersions(rule.rule.id).map { it.accountId })
        assertEquals(listOf(target, target), db.recurringDao().getVersions(both.rule.id).map { it.accountId })
        assertEquals(listOf(source), db.recurringDao().getVersions(transferRule.rule.id).map { it.accountId })
        assertEquals(posted, db.transactionDao().getAll().single())
        val history = db.entityVersionDao().latestApprovedForSpace("recurring_rule_version", rule.versions[0].uid, false)
        assertNotNull(history)
        assertEquals("EDIT", history!!.kind)
        assertNull(db.entityVersionDao().latestApprovedForSpace("recurring_rule_version", rule.versions[1].uid, false))
    }

    @Test
    fun anInvalidMoveTargetChangesNothing() = runTest {
        val source = accounts.save(Account(name = "Fake source", type = AccountType.CURRENT))
        val archived = accounts.save(Account(name = "Fake old", type = AccountType.SAVINGS))
        accounts.setArchived(archived, true)
        val rule = db.insertRuleRows(listOf(source), expenseCat())
        for (target in listOf(archived, source, 99_999L)) {
            expectRefused { accounts.save(account(source).copy(type = AccountType.INVESTMENT), moveRulesTo = target) }
        }
        assertEquals(AccountType.CURRENT, db.accountDao().getById(source)!!.type)
        assertEquals(listOf(source), db.recurringDao().getVersions(rule.rule.id).map { it.accountId })
    }

    @Test
    fun moveRulesToIsIgnoredForAnyOtherSave() = runTest {
        val source = accounts.save(Account(name = "Fake source", type = AccountType.CURRENT))
        val target = accounts.save(Account(name = "Fake target", type = AccountType.SAVINGS))
        val rule = db.insertRuleRows(listOf(source), expenseCat())
        accounts.save(account(source).copy(name = "Renamed"), moveRulesTo = target)
        assertEquals(listOf(source), db.recurringDao().getVersions(rule.rule.id).map { it.accountId })
    }

    // ---- card fields (Q4, D2.4) ----

    @Test
    fun cardFieldsAreStoredOnCardsAndClearedWhenLeavingCreditCard() = runTest {
        val cash = cashId()
        val details = CardDetails(5_000_000, LocalDate.of(2026, 11, 1), BillingCycle(15, 20), defaultPaymentAccountId = cash)
        val id = accounts.save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = details))

        val stored = db.accountDao().getById(id)!!
        assertEquals(5_000_000L, stored.creditLimit)
        assertEquals(FloatingTime.toStored(LocalDate.of(2026, 11, 1).atStartOfDay()), stored.balanceDate)
        assertEquals(15, stored.statementDay)
        assertEquals(20, stored.paymentDueDays)
        assertEquals(db.accountDao().getById(cash)!!.uid, stored.defaultPaymentAccountUid)
        assertEquals(details, account(id).card)

        accounts.save(account(id).copy(type = AccountType.SAVINGS))

        val left = db.accountDao().getById(id)!!
        assertNull(left.creditLimit)
        assertNull(left.balanceDate)
        assertNull(left.statementDay)
        assertNull(left.paymentDueDays)
        assertNull(left.defaultPaymentAccountUid)
        assertNull(account(id).card)
    }

    @Test
    fun cardFieldsGivenForANonCardAreNotStored() = runTest {
        val id = accounts.save(
            Account(name = "Fake savings", type = AccountType.SAVINGS, card = CardDetails(creditLimit = 1_000, cycle = BillingCycle(5, 5))),
        )
        val stored = db.accountDao().getById(id)!!
        assertNull(stored.creditLimit)
        assertNull(stored.statementDay)
    }

    @Test
    fun creditLimitMustBeBetweenOneAndTheMaximum() = runTest {
        fun card(limit: Long) = Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(creditLimit = limit))
        expectRefused { accounts.save(card(0)) }
        expectRefused { accounts.save(card(-1)) }
        expectRefused { accounts.save(card(Money.MAX_AMOUNT + 1)) }
        val one = accounts.save(card(1))
        val max = accounts.save(card(Money.MAX_AMOUNT))
        assertEquals(1L, db.accountDao().getById(one)!!.creditLimit)
        assertEquals(Money.MAX_AMOUNT, db.accountDao().getById(max)!!.creditLimit)
    }

    @Test
    fun billingCycleDaysAreChecked() = runTest {
        fun card(day: Int, due: Int) = Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(cycle = BillingCycle(day, due)))
        for ((day, due) in listOf(0 to 5, 32 to 5, 15 to 61, 15 to -1)) expectRefused { accounts.save(card(day, due)) }
        val edge = accounts.save(card(31, 0))
        val edge2 = accounts.save(card(1, 60))
        assertEquals(31 to 0, db.accountDao().getById(edge)!!.let { it.statementDay to it.paymentDueDays })
        assertEquals(1 to 60, db.accountDao().getById(edge2)!!.let { it.statementDay to it.paymentDueDays })
    }

    @Test
    fun aCardWithoutACycleStoresNoCycleColumns() = runTest {
        val id = accounts.save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(creditLimit = 10_000)))
        val stored = db.accountDao().getById(id)!!
        assertNull(stored.statementDay)
        assertNull(stored.paymentDueDays)
        assertNull(account(id).card!!.cycle)
    }

    @Test
    fun balanceDateIsNotAfterTodayAndCannotBeClearedOnceSet() = runTest {
        fun card(date: LocalDate?) = Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(balanceDate = date))
        expectRefused { accounts.save(card(LocalDate.of(2026, 11, 21))) }
        val id = accounts.save(card(LocalDate.of(2026, 11, 20)))
        assertEquals(LocalDate.of(2026, 11, 20), account(id).card!!.balanceDate)
        expectRefused { accounts.save(account(id).copy(card = CardDetails())) }
        expectRefused { accounts.save(account(id).copy(card = CardDetails(balanceDate = LocalDate.of(2026, 12, 1)))) }
        accounts.save(account(id).copy(card = CardDetails(balanceDate = LocalDate.of(2026, 11, 1))))
        assertEquals(LocalDate.of(2026, 11, 1), account(id).card!!.balanceDate)
    }

    @Test
    fun balanceDateUsesTheClockZoneForToday() = runTest {
        // 20 Nov 23:30 UTC is already 21 Nov in Kolkata.
        val late = Clock.fixed(Instant.parse("2026-11-20T23:30:00Z"), ZoneId.of("Asia/Kolkata"))
        val local = TestRepositories(db, late).accounts()
        val id = local.save(
            Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(balanceDate = LocalDate.of(2026, 11, 21))),
        )
        assertEquals(LocalDate.of(2026, 11, 21), local.observeAccounts().first().first { it.id == id }.card!!.balanceDate)
    }

    @Test
    fun existingCardSavesUnchangedAndKeepsItsFieldsWhenCardDetailsAreAbsent() = runTest {
        // A card as stored before v7: every card field empty.
        val legacy = db.accountDao().insert(
            AccountEntity(
                name = "Fake old card", type = AccountType.CREDIT_CARD, openingBalance = -12_300, includeInTotal = true,
                archived = false, sortOrder = 5, createdAt = 1, updatedAt = 1,
            ),
        )
        val before = db.accountDao().getById(legacy)!!
        accounts.save(account(legacy))
        assertEquals(before.copy(updatedAt = clock.millis()), db.accountDao().getById(legacy)!!)

        val withLimit = accounts.save(Account(name = "Fake limit card", type = AccountType.CREDIT_CARD, card = CardDetails(creditLimit = 7_000)))
        accounts.save(Account(id = withLimit, name = "Fake limit card renamed", type = AccountType.CREDIT_CARD))
        assertEquals(7_000L, db.accountDao().getById(withLimit)!!.creditLimit)
    }

    // ---- decimals by currency (D2.2) ----

    @Test
    fun aCurrencyWithoutDecimalsRefusesFractionsAndKeepsRefusingAStoredOne() = runTest {
        val yenAccounts = AccountRepository(db, clock, repos.writer, SharedSpaceProvider, repos.defaultAccounts, yen)
        expectRefused("no decimals") { yenAccounts.save(Account(name = "Fake yen", type = AccountType.CASH, openingBalance = 100_050)) }
        expectRefused("no decimals") {
            yenAccounts.save(Account(name = "Fake yen card", type = AccountType.CREDIT_CARD, card = CardDetails(creditLimit = 150)))
        }
        val whole = yenAccounts.save(Account(name = "Fake yen", type = AccountType.CASH, openingBalance = 100_000))
        assertEquals(100_000L, db.accountDao().getById(whole)!!.openingBalance)

        // A fraction stored while the currency had decimals is refused on the next save of that account.
        val stored = db.accountDao().insert(
            AccountEntity(
                name = "Fake stored", type = AccountType.CASH, openingBalance = 100_050, includeInTotal = true,
                archived = false, sortOrder = 9, createdAt = 1, updatedAt = 1,
            ),
        )
        expectRefused("no decimals") { yenAccounts.save(Account(id = stored, name = "Fake stored", type = AccountType.CASH, openingBalance = 100_050)) }
        // The same amount is fine in a currency with two decimals.
        accounts.save(Account(id = stored, name = "Fake stored", type = AccountType.CASH, openingBalance = 100_050))
        assertEquals(100_050L, db.accountDao().getById(stored)!!.openingBalance)
    }

    // ---- default payment account (D2.5, D2.8, 1.4) ----

    @Test
    fun theDefaultPaymentAccountMustQualify() = runTest {
        val savings = accounts.save(Account(name = "Fake savings", type = AccountType.SAVINGS))
        val fund = accounts.save(Account(name = "Fake fund", type = AccountType.INVESTMENT))
        val other = accounts.save(Account(name = "Fake other card", type = AccountType.CREDIT_CARD))
        val old = accounts.save(Account(name = "Fake old", type = AccountType.CURRENT))
        accounts.setArchived(old, true)
        fun card(pay: Long) = Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(defaultPaymentAccountId = pay))
        for (bad in listOf(fund, other, old, 99_999L)) expectRefused { accounts.save(card(bad)) }
        val ok = accounts.save(card(savings))
        assertEquals(savings, account(ok).card!!.defaultPaymentAccountId)
    }

    @Test
    fun theDefaultPaymentAccountIsClearedWithAHistoryEditWhenItStopsQualifying() = runTest {
        val cash = cashId()
        val savings = accounts.save(Account(name = "Fake savings", type = AccountType.SAVINGS))
        val card = accounts.save(Account(name = "Fake card", type = AccountType.CREDIT_CARD, card = CardDetails(defaultPaymentAccountId = savings)))
        val cashCard = accounts.save(Account(name = "Fake cash card", type = AccountType.CREDIT_CARD, card = CardDetails(defaultPaymentAccountId = cash)))
        val cardUid = db.accountDao().getById(card)!!.uid
        suspend fun cardVersion() = db.entityVersionDao().latestApprovedForSpace("account", cardUid, false)!!.version

        // Archived.
        var version = cardVersion()
        accounts.setArchived(savings, true)
        assertNull(account(card).card!!.defaultPaymentAccountId)
        assertEquals(version + 1, cardVersion())
        assertEquals(cash, account(cashCard).card!!.defaultPaymentAccountId)

        // A type change to a type that cannot pay a card.
        accounts.setArchived(savings, false)
        accounts.save(account(card).copy(card = CardDetails(defaultPaymentAccountId = savings)))
        version = cardVersion()
        accounts.save(account(savings).copy(type = AccountType.CREDIT_CARD))
        assertNull(account(card).card!!.defaultPaymentAccountId)
        assertEquals(version + 1, cardVersion())

        // Deleted.
        val spare = accounts.save(Account(name = "Fake spare", type = AccountType.CURRENT))
        accounts.save(account(card).copy(card = CardDetails(defaultPaymentAccountId = spare)))
        version = cardVersion()
        assertTrue(accounts.deleteIfUnused(spare))
        assertNull(account(card).card!!.defaultPaymentAccountId)
        assertEquals(version + 1, cardVersion())
        assertEquals(cash, account(cashCard).card!!.defaultPaymentAccountId)
    }

    // ---- delete counts every version ----

    @Test
    fun deleteIfUnusedCountsRuleVersionsOfLiveAndDeletedRules() = runTest {
        val used = accounts.save(Account(name = "Fake used", type = AccountType.CURRENT))
        val old = accounts.save(Account(name = "Fake old version", type = AccountType.CURRENT))
        val free = accounts.save(Account(name = "Fake free", type = AccountType.CURRENT))
        db.insertRuleRows(listOf(used), expenseCat())
        // Only an older version uses `old`, and its rule is deleted: still refused (the foreign key restricts it).
        db.insertRuleRows(listOf(old, used), expenseCat(), deletedAt = 5, endCycle = 2)

        assertFalse(accounts.deleteIfUnused(used))
        assertFalse(accounts.deleteIfUnused(old))
        assertTrue(accounts.deleteIfUnused(free))
        assertNull(db.accountDao().getById(free))
    }

    // ---- balances with valuations (D2.3, zone from the Clock) ----

    @Test
    fun investmentBalanceAddsTransfersAfterTheValueDayInTheClockZone() = runTest {
        // 20 Nov 20:00 UTC is 21 Nov 01:30 in Kolkata: the value day is 21 Nov there.
        val kolkata = Clock.fixed(Instant.parse("2026-11-20T20:00:00Z"), ZoneId.of("Asia/Kolkata"))
        val local = TestRepositories(db, kolkata)
        val localAccounts = local.accounts()
        val fund = localAccounts.save(Account(name = "Fake fund", type = AccountType.INVESTMENT))
        val cash = cashId()
        val investments: InvestmentRepository = RoomInvestmentRepository(db, kolkata, local.writer, SharedSpaceProvider)
        investments.recordValue(fund, 10_000)
        val txns = local.transactions()
        txns.save(Transaction(type = TransactionType.TRANSFER, amount = 2_000, accountId = cash, toAccountId = fund, occurredAt = LocalDateTime.of(2026, 11, 21, 8, 0)))
        assertEquals(LocalDate.of(2026, 11, 21), investments.observeLatestValues().first().single().valueDate)
        assertEquals(10_000L, localAccounts.observeBalances().first()[fund])

        txns.save(Transaction(type = TransactionType.TRANSFER, amount = 300, accountId = cash, toAccountId = fund, occurredAt = LocalDateTime.of(2026, 11, 22, 8, 0)))
        assertEquals(10_300L, localAccounts.observeBalances().first()[fund])
        assertEquals(2_300L, localAccounts.observeLedgerBalances().first()[fund])
    }
}
