package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** A private entry moved from the shared space keeps its shared accounts when edited or restored. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class KeptAccountOtherSpaceTest {

    private lateinit var f: V8Fixture
    private val at = LocalDateTime.of(2026, 11, 10, 9, 30)

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    /** An expense saved on a shared account, then made private; the private space stays selected. */
    private suspend fun movedExpense(account: Long): Transaction {
        f.asAdmin(Space.SHARED)
        val id = f.transactions.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 1_000, accountId = account,
                categoryId = f.categoryId("Vegetables"), occurredAt = at,
            ),
        )
        return makePrivate(id)
    }

    private suspend fun movedTransfer(from: Long, to: Long): Transaction {
        f.asAdmin(Space.SHARED)
        val id = f.transactions.save(
            Transaction(type = TransactionType.TRANSFER, amount = 1_000, accountId = from, toAccountId = to, occurredAt = at),
        )
        return makePrivate(id)
    }

    private suspend fun makePrivate(id: Long): Transaction {
        f.transactions.moveSpace(id, toPrivate = true)
        f.asAdmin(Space.PRIVATE)
        return f.transactions.get(id)!!
    }

    private suspend fun privateVersions(id: Long): List<String> {
        val uid = f.db.transactionDao().getById(id)!!.uid
        return f.versions("transaction", uid).filter { it.isPrivate }.sortedBy { it.version }.map { it.kind }
    }

    private suspend fun expectRefused(message: String, block: suspend () -> Unit) {
        val before = f.db.transactionDao().getAll()
        try {
            block()
            fail("expected an IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
        assertEquals(before, f.db.transactionDao().getAll())
    }

    @Test
    fun theNoteCanBeEditedAndTheAccountStays() = runTest {
        val bank = f.account("Fake bank")
        val entry = movedExpense(bank)

        f.transactions.save(entry.copy(note = "Fake note"))

        val row = f.db.transactionDao().getById(entry.id)!!
        assertEquals(Triple("Fake note", bank, true), Triple(row.note, row.accountId, row.isPrivate))
        assertEquals(listOf("MAKE_PRIVATE", "EDIT"), privateVersions(entry.id))
    }

    @Test
    fun theAmountCanBeEdited() = runTest {
        val entry = movedExpense(f.account("Fake bank"))

        f.transactions.save(entry.copy(amount = 2_000))

        assertEquals(2_000L, f.transactions.get(entry.id)!!.amount)
    }

    @Test
    fun undoPutsADeletedEntryBack() = runTest {
        val bank = f.account("Fake bank")
        val entry = movedExpense(bank)
        val removed = f.transactions.delete(entry.id)!!

        f.transactions.restore(removed)

        val row = f.db.transactionDao().getById(entry.id)!!
        assertEquals(bank to true, row.accountId to row.isPrivate)
        assertEquals(listOf("MAKE_PRIVATE", "DELETE", "RESTORE"), privateVersions(entry.id))
        // A second Undo of the same delete changes nothing and is not refused.
        f.transactions.restore(removed)
        assertEquals(listOf("MAKE_PRIVATE", "DELETE", "RESTORE"), privateVersions(entry.id))
    }

    @Test
    fun aTransferKeepsBothAccountsOnEditAndUndo() = runTest {
        val bank = f.account("Fake bank")
        val wallet = f.account("Fake wallet")
        val entry = movedTransfer(bank, wallet)

        f.transactions.save(entry.copy(note = "Fake note"))
        val removed = f.transactions.delete(entry.id)!!
        f.transactions.restore(removed)

        val row = f.db.transactionDao().getById(entry.id)!!
        assertEquals(Triple<Long, Long?, String>(bank, wallet, "Fake note"), Triple(row.accountId, row.toAccountId, row.note))
    }

    @Test
    fun anotherSharedAccountCannotBeChosen() = runTest {
        val bank = f.account("Fake bank")
        val wallet = f.account("Fake wallet")
        val other = f.account("Fake other")
        val expense = movedExpense(bank)
        val transfer = movedTransfer(bank, wallet)

        expectRefused("Account not found") { f.transactions.save(expense.copy(accountId = other)) }
        expectRefused("Destination account not found") { f.transactions.save(transfer.copy(toAccountId = other)) }
    }

    @Test
    fun aNewEntryCannotUseASharedAccount() = runTest {
        val bank = f.account("Fake bank")
        val entry = movedExpense(bank)

        expectRefused("Account not found") { f.transactions.save(entry.copy(id = 0)) }
    }

    @Test
    fun aSharedAccountLeftForAPrivateOneIsNotKept() = runTest {
        val bank = f.account("Fake bank")
        val own = f.account("Fake own", isPrivate = true)
        val entry = movedExpense(bank)
        f.transactions.save(entry.copy(accountId = own))

        expectRefused("Account not found") { f.transactions.save(entry) }
        assertTrue(f.db.transactionDao().getById(entry.id)!!.accountId == own)
    }
}
