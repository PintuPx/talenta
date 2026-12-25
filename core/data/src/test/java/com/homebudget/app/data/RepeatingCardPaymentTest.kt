package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.RuleDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Raising a repeating card payment whose source account was archived after it was set up. Made-up data. */
@RunWith(AndroidJUnit4::class)
class RepeatingCardPaymentTest {

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val due = LocalDateTime.parse("2026-11-20T09:00")

    private lateinit var db: AppDatabase
    private lateinit var accounts: AccountRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var recurring: RecurringRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val repos = TestRepositories(db, clock)
        accounts = repos.accounts()
        transactions = repos.transactions()
        recurring = RecurringRepository(db, transactions, clock, repos.writer, monthLocks = repos.monthLocks)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun newAccount(name: String, type: AccountType = AccountType.SAVINGS) =
        accounts.save(Account(name = name, type = type))

    private suspend fun newCard() =
        accounts.save(Account(name = "Sample Card", type = AccountType.CREDIT_CARD, card = CardDetails()))

    private fun payment(from: Long, card: Long) = Transaction(
        type = TransactionType.TRANSFER, amount = 7_001, accountId = from, toAccountId = card, occurredAt = due,
    )

    private suspend fun rule(from: Long, card: Long) = recurring.saveRule(
        RuleDraft(
            type = TransactionType.TRANSFER, amount = 7_001, accountId = from, toAccountId = card,
            frequency = Frequency.MONTHLY, firstDue = due,
        ),
    )

    private suspend fun assertRefused(message: String, block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
        assertTrue(transactions.observeAll().first().isEmpty())
    }

    @Test
    fun raisingFromTheRulesArchivedSourceSavesAndMarksTheCycle() = runTest {
        val bank = newAccount("Sample Bank")
        val card = newCard()
        val id = rule(bank, card)
        accounts.setArchived(bank, true)

        recurring.saveForCycle(payment(bank, card), id, 0, cardPayment = true)

        assertEquals(bank, transactions.observeAll().first().single().accountId)
        assertEquals(CycleState.RECORDED, recurring.observeRule(id).first()!!.records[0])
    }

    @Test
    fun raisingFromAnotherArchivedAccountIsRefused() = runTest {
        val bank = newAccount("Sample Bank")
        val other = newAccount("Sample Other")
        val card = newCard()
        val id = rule(bank, card)
        accounts.setArchived(bank, true)
        accounts.setArchived(other, true)

        assertRefused("This account is archived") {
            recurring.saveForCycle(payment(other, card), id, 0, cardPayment = true)
        }
        assertNull(recurring.observeRule(id).first()!!.records[0])
    }

    @Test
    fun anOrdinaryPaymentFromAnArchivedAccountIsRefused() = runTest {
        val bank = newAccount("Sample Bank")
        val card = newCard()
        rule(bank, card)
        accounts.setArchived(bank, true)

        assertRefused("This account is archived") { transactions.save(payment(bank, card), cardPayment = true) }
    }

    @Test
    fun raisingAPaymentToAnArchivedCardIsRefused() = runTest {
        val bank = newAccount("Sample Bank")
        val card = newCard()
        val id = rule(bank, card)
        accounts.setArchived(card, true)

        assertRefused("A card payment must go to an active credit card.") {
            recurring.saveForCycle(payment(bank, card), id, 0, cardPayment = true)
        }
    }

    @Test
    fun theKeptSourceMustStillBeATypeThatCanPayACard() = runTest {
        val fund = newAccount("Sample Fund", AccountType.INVESTMENT)
        val card = newCard()
        val id = rule(fund, card)
        accounts.setArchived(fund, true)

        assertRefused("Pay a card from an active Cash, Savings, Current or Other account.") {
            recurring.saveForCycle(payment(fund, card), id, 0, cardPayment = true)
        }
    }
}
