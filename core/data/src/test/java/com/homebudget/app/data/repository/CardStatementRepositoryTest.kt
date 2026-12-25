package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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

/** 0.6.0 card statement figures and the repeated payment look-up, read from the database (made-up data). */
@RunWith(AndroidJUnit4::class)
class CardStatementRepositoryTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 1)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun card(name: String = "Fake card") = repos.accounts().save(
        Account(
            name = name, type = AccountType.CREDIT_CARD,
            card = CardDetails(balanceDate = LocalDate.of(2026, 9, 1), cycle = BillingCycle(15, 15)),
        ),
    )
    private suspend fun bank(name: String = "Fake bank") =
        repos.accounts().save(Account(name = name, type = AccountType.CURRENT, openingBalance = 10_000_000))
    private suspend fun buy(card: Long, amount: Long, day: Int): Long {
        val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        return repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = amount, accountId = card, categoryId = category,
                occurredAt = LocalDateTime.of(2026, 11, day, 12, 0),
            ),
        )
    }
    private suspend fun pay(from: Long, card: Long, amount: Long, at: LocalDateTime) = repos.transactions().save(
        Transaction(type = TransactionType.TRANSFER, amount = amount, accountId = from, toAccountId = card, occurredAt = at),
    )

    private suspend fun statements() = repos.accounts().observeCardStatements(flowOf(today)).first()
    private suspend fun of(card: Long) = statements().getValue(card) as CardStatementFigures.Available

    @Test
    fun figuresFollowEditsAndDeletes() = runTest {
        val card = card()
        val bank = bank()
        val purchase = buy(card, 2_000_000, 10)
        buy(card, 300_000, 20)
        val payment = pay(bank, card, 1_500_000, LocalDateTime.of(2026, 11, 30, 18, 0))
        assertEquals(listOf(2_000_000L, 500_000L, 800_000L), of(card).let { listOf(it.statementAmount, it.leftToPay, it.outstanding) })
        val txns = repos.transactions()
        txns.save(txns.get(purchase)!!.copy(amount = 2_100_000))
        assertEquals(listOf(2_100_000L, 600_000L, 900_000L), of(card).let { listOf(it.statementAmount, it.leftToPay, it.outstanding) })
        txns.save(txns.get(payment)!!.copy(amount = 2_100_000))
        assertEquals(listOf(2_100_000L, 0L, 300_000L), of(card).let { listOf(it.statementAmount, it.leftToPay, it.outstanding) })
        txns.delete(payment)
        assertEquals(listOf(2_100_000L, 2_100_000L, 2_400_000L), of(card).let { listOf(it.statementAmount, it.leftToPay, it.outstanding) })
        val balance = repos.accounts().observeBalances().first().getValue(card)
        assertEquals(FinanceRules.cardOwed(balance), of(card).outstanding)
    }

    @Test
    fun onlyActiveCardsHaveFigures() = runTest {
        val card = card()
        val old = card("Fake old card")
        bank()
        repos.accounts().setArchived(old, true)
        assertEquals(setOf(card), statements().keys)
    }

    @Test
    fun privateEntriesStayOutOfTheSharedFigures() = runTest {
        val card = card()
        buy(card, 2_000_000, 10)
        val hidden = buy(card, 500_000, 11)
        db.transactionDao().update(db.transactionDao().getById(hidden)!!.copy(isPrivate = true))
        assertEquals(2_000_000L, of(card).statementAmount)
    }

    @Test
    fun aNewAutomaticRuleIntoACardIsRefused() = runTest {
        val card = card()
        val bank = bank()
        val draft = RuleDraft(
            type = TransactionType.TRANSFER, amount = 500_000, accountId = bank, toAccountId = card,
            frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 12, 5, 9, 0), mode = ExecutionMode.AUTO,
        )
        assertTrue(runCatching { repos.recurring().saveRule(draft) }.exceptionOrNull() is IntegrityException)
        assertTrue(db.recurringDao().getAll().isEmpty())
        repos.recurring().saveRule(draft.copy(mode = ExecutionMode.ASK))
        repos.recurring().saveRule(draft.copy(toAccountId = bank("Fake bank B")))
        assertEquals(2, db.recurringDao().getAll().size)
    }

    @Test
    fun aCardPaymentThatAsksFirstCannotBecomeAutomatic() = runTest {
        val card = card()
        val bank = bank()
        val rules = repos.recurring()
        val draft = RuleDraft(
            type = TransactionType.TRANSFER, amount = 500_000, accountId = bank, toAccountId = card,
            frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 12, 5, 9, 0),
        )
        suspend fun mode(id: Long) = db.recurringDao().getById(id)!!.executionMode
        val asks = rules.saveRule(draft)
        assertTrue(runCatching { rules.setMode(asks, ExecutionMode.AUTO) }.exceptionOrNull() is IntegrityException)
        assertEquals(ExecutionMode.ASK, mode(asks))

        // Saved as automatic by an earlier version: an edit keeps it, and it may be changed to ask first.
        val old = rules.saveRule(draft)
        db.recurringDao().update(db.recurringDao().getById(old)!!.copy(executionMode = ExecutionMode.AUTO))
        rules.editRule(old, RuleEdit(amount = Change(600_000)), today)
        assertEquals(ExecutionMode.AUTO, mode(old))
        rules.setMode(old, ExecutionMode.ASK)
        assertEquals(ExecutionMode.ASK, mode(old))

        // An automatic transfer between banks that is pointed at a card asks first from then on.
        val moved = rules.saveRule(draft.copy(toAccountId = bank("Fake bank B"), mode = ExecutionMode.AUTO))
        rules.editRule(moved, RuleEdit(toAccountId = Change(card)), today)
        assertEquals(ExecutionMode.ASK, mode(moved))
    }

    @Test
    fun recentPaymentLooksBack24HoursIncludingBothEnds() = runTest {
        val card = card()
        val bank = bank()
        val new = LocalDateTime.of(2026, 11, 30, 18, 0)
        suspend fun found() = repos.transactions().recentCardPayment(bank, card, 500_000, new)
        for ((at, asks) in listOf(
            LocalDateTime.of(2026, 11, 29, 17, 59) to false,
            LocalDateTime.of(2026, 11, 29, 18, 0) to true,
            LocalDateTime.of(2026, 11, 30, 17, 0) to true,
            new to true,
            LocalDateTime.of(2026, 11, 30, 18, 1) to false,
        )) {
            val id = pay(bank, card, 500_000, at)
            assertEquals("$at", if (asks) at else null, found())
            repos.transactions().delete(id)
        }
        pay(bank, card, 500_000, LocalDateTime.of(2026, 11, 30, 9, 0))
        pay(bank, card, 500_000, LocalDateTime.of(2026, 11, 30, 11, 0))
        assertEquals("the latest one is named", LocalDateTime.of(2026, 11, 30, 11, 0), found())
    }

    @Test
    fun recentPaymentNeedsTheSameSourceCardAmountAndSpace() = runTest {
        val card = card()
        val otherCard = card("Fake card B")
        val bank = bank()
        val otherBank = bank("Fake bank B")
        val at = LocalDateTime.of(2026, 11, 30, 17, 0)
        val new = at.plusHours(1)
        val id = pay(bank, card, 500_000, at)
        val txns = repos.transactions()
        assertEquals(at, txns.recentCardPayment(bank, card, 500_000, new))
        assertNull(txns.recentCardPayment(otherBank, card, 500_000, new))
        assertNull(txns.recentCardPayment(bank, otherCard, 500_000, new))
        assertNull(txns.recentCardPayment(bank, card, 500_001, new))
        db.transactionDao().update(db.transactionDao().getById(id)!!.copy(isPrivate = true))
        assertNull(txns.recentCardPayment(bank, card, 500_000, new))
    }
}
