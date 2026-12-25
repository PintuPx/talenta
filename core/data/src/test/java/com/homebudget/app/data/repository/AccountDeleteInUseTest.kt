package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InvestmentValueEntity
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/**
 * A shared account that anything uses, in either space, is not deleted (B7.md 3.8a): directly the delete answers
 * false, and an approved delete is refused with the one text. Nothing changes either way. Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
class AccountDeleteInUseTest {

    private lateinit var f: V8Fixture

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    private enum class Use { TRANSACTION, TRANSFER_TARGET, BILL, RULE, INVESTMENT_VALUE }

    private suspend fun accountFor(use: Use): Long =
        f.account("Spare", if (use == Use.INVESTMENT_VALUE) AccountType.INVESTMENT else AccountType.SAVINGS)

    private suspend fun addUse(use: Use, accountId: Long, isPrivate: Boolean) {
        when (use) {
            Use.TRANSACTION -> f.expenseRow(accountId, isPrivate = isPrivate)
            Use.TRANSFER_TARGET -> f.expenseRow(f.account("From"), isPrivate = isPrivate, toAccountId = accountId)
            Use.BILL -> f.draftBillRow(accountId, isPrivate = isPrivate)
            Use.RULE -> f.db.insertRuleRows(
                accountIds = listOf(accountId), categoryId = f.categoryId("Vegetables"),
                type = TransactionType.EXPENSE, isPrivate = isPrivate,
            )
            Use.INVESTMENT_VALUE -> f.db.investmentValueDao().insert(
                InvestmentValueEntity(
                    accountId = accountId, valueMinor = 5_000,
                    recordedAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, 10, 9, 30)) * 1_000,
                    isPrivate = isPrivate,
                ),
            )
        }
    }

    private suspend fun directDeleteKeepsTheAccount(use: Use, isPrivate: Boolean) {
        val id = accountFor(use)
        addUse(use, id, isPrivate)

        assertFalse(f.accounts.deleteIfUnused(id))

        assertNotNull(f.db.accountDao().getById(id))
        assertTrue(f.versions("account").isEmpty())
    }

    /** The member asks while the account is unused; the use is there by the time the Admin approves. */
    private suspend fun approvedDeleteIsRefused(use: Use, isPrivate: Boolean) {
        val id = accountFor(use)
        val uid = f.storedAccount(id).uid
        f.asMember()
        assertTrue(f.accounts.deleteIfUnused(id))
        f.asAdmin()
        addUse(use, id, isPrivate)

        try {
            f.review.approve("account:$uid", emptyMap())
            fail("Approval should be refused")
        } catch (expected: IntegrityException) {
            assertEquals(ApprovalChecks.ACCOUNT_HAS_RECORDS, expected.message)
        }

        assertNotNull(f.db.accountDao().getById(id))
        assertEquals(listOf("PENDING"), f.versions("account", uid).map { it.status })
    }

    // ---- uses in the shared space ----

    @Test
    fun usedByASharedTransaction_direct() = runTest { directDeleteKeepsTheAccount(Use.TRANSACTION, false) }

    @Test
    fun usedByASharedTransaction_approval() = runTest { approvedDeleteIsRefused(Use.TRANSACTION, false) }

    @Test
    fun targetOfASharedTransfer_direct() = runTest { directDeleteKeepsTheAccount(Use.TRANSFER_TARGET, false) }

    @Test
    fun targetOfASharedTransfer_approval() = runTest { approvedDeleteIsRefused(Use.TRANSFER_TARGET, false) }

    @Test
    fun usedByASharedBill_direct() = runTest { directDeleteKeepsTheAccount(Use.BILL, false) }

    @Test
    fun usedByASharedBill_approval() = runTest { approvedDeleteIsRefused(Use.BILL, false) }

    @Test
    fun usedByASharedRule_direct() = runTest { directDeleteKeepsTheAccount(Use.RULE, false) }

    @Test
    fun usedByASharedRule_approval() = runTest { approvedDeleteIsRefused(Use.RULE, false) }

    @Test
    fun usedByASharedInvestmentValue_direct() = runTest { directDeleteKeepsTheAccount(Use.INVESTMENT_VALUE, false) }

    @Test
    fun usedByASharedInvestmentValue_approval() = runTest { approvedDeleteIsRefused(Use.INVESTMENT_VALUE, false) }

    // ---- uses in the private space ----

    @Test
    fun usedByAPrivateTransaction_direct() = runTest { directDeleteKeepsTheAccount(Use.TRANSACTION, true) }

    @Test
    fun usedByAPrivateTransaction_approval() = runTest { approvedDeleteIsRefused(Use.TRANSACTION, true) }

    @Test
    fun targetOfAPrivateTransfer_direct() = runTest { directDeleteKeepsTheAccount(Use.TRANSFER_TARGET, true) }

    @Test
    fun targetOfAPrivateTransfer_approval() = runTest { approvedDeleteIsRefused(Use.TRANSFER_TARGET, true) }

    @Test
    fun usedByAPrivateBill_direct() = runTest { directDeleteKeepsTheAccount(Use.BILL, true) }

    @Test
    fun usedByAPrivateBill_approval() = runTest { approvedDeleteIsRefused(Use.BILL, true) }

    @Test
    fun usedByAPrivateRule_direct() = runTest { directDeleteKeepsTheAccount(Use.RULE, true) }

    @Test
    fun usedByAPrivateRule_approval() = runTest { approvedDeleteIsRefused(Use.RULE, true) }

    @Test
    fun usedByAPrivateInvestmentValue_direct() = runTest { directDeleteKeepsTheAccount(Use.INVESTMENT_VALUE, true) }

    @Test
    fun usedByAPrivateInvestmentValue_approval() = runTest { approvedDeleteIsRefused(Use.INVESTMENT_VALUE, true) }
}
