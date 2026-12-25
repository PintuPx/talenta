package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.StoredRule
import com.homebudget.app.data.db.InvestmentValueEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a change of one account does to payment method links, defaults and card payment types, saved directly and by
 * approval (B7.md 3.2 and 3.4). Every case ends with a backup that restores. Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
class AccountFollowUpsTest {

    private lateinit var f: V8Fixture

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    /** A and B: "first" is the default of both; "second" has both and is the default of neither; "third" only B. */
    private inner class Methods(
        val a: Long,
        val b: Long,
        val first: PaymentMethodEntity,
        val second: PaymentMethodEntity,
        val third: PaymentMethodEntity,
    )

    private suspend fun methods(): Methods {
        val a = f.account("Account A")
        val b = f.account("Account B")
        return Methods(
            a, b,
            first = f.method("Fake Pay One", a to true, b to true),
            second = f.method("Fake Pay Two", a to false, b to false),
            third = f.method("Fake Pay Three", b to false),
        )
    }

    private suspend fun methodVersions(method: PaymentMethodEntity) = f.versions("payment_method", method.uid).size

    private suspend fun approveAccount(uid: String) {
        f.asAdmin()
        f.review.approve("account:$uid", emptyMap())
    }

    // ---- archive ----

    private suspend fun checkArchived(m: Methods, expense: Long, bill: Long) {
        assertEquals(mapOf(m.a to false, m.b to true), f.links(m.first))
        assertEquals(mapOf(m.a to false, m.b to false), f.links(m.second))
        assertEquals(mapOf(m.b to false), f.links(m.third))
        assertEquals(1, methodVersions(m.first))
        assertEquals(0, methodVersions(m.second))
        assertEquals(0, methodVersions(m.third))
        assertEquals(m.first.id, f.db.transactionDao().getById(expense)!!.paymentMethodId)
        assertEquals(m.first.id, f.db.billDao().getAll().single { it.id == bill }.paymentMethodId)
    }

    @Test
    fun archivingDirectlyKeepsTheLinksWithoutTheDefault() = runTest {
        val m = methods()
        val expense = f.expenseRow(m.a, m.first.id)
        val bill = f.draftBillRow(m.a, m.first.id)

        f.accounts.setArchived(m.a, true)
        checkArchived(m, expense, bill)

        f.accounts.setArchived(m.a, false)
        assertEquals(mapOf(m.a to false, m.b to true), f.links(m.first))
        assertEquals(1, methodVersions(m.first))
        f.exportAndRestore()
    }

    @Test
    fun archivingByApprovalKeepsTheLinksWithoutTheDefault() = runTest {
        val m = methods()
        val expense = f.expenseRow(m.a, m.first.id)
        val bill = f.draftBillRow(m.a, m.first.id)
        val uid = f.storedAccount(m.a).uid

        f.asMember()
        f.accounts.setArchived(m.a, true)
        assertEquals(mapOf(m.a to true, m.b to true), f.links(m.first))
        approveAccount(uid)

        assertTrue(f.storedAccount(m.a).archived)
        checkArchived(m, expense, bill)
        f.exportAndRestore()
    }

    // ---- change to Investment ----

    private suspend fun checkUnlinked(m: Methods) {
        assertEquals(mapOf(m.b to true), f.links(m.first))
        assertEquals(mapOf(m.b to false), f.links(m.second))
        assertEquals(mapOf(m.b to false), f.links(m.third))
        assertEquals(1, methodVersions(m.first))
        assertEquals(1, methodVersions(m.second))
        assertEquals(0, methodVersions(m.third))
    }

    @Test
    fun changingToInvestmentDirectlyRemovesTheLinks() = runTest {
        val m = methods()
        val expense = f.expenseRow(m.b, m.first.id)
        val bill = f.draftBillRow(m.b, m.first.id)

        f.accounts.save(f.domainAccount(m.a).copy(type = AccountType.INVESTMENT))

        checkUnlinked(m)
        assertEquals(m.first.id, f.db.transactionDao().getById(expense)!!.paymentMethodId)
        assertEquals(m.first.id, f.db.billDao().getAll().single { it.id == bill }.paymentMethodId)
        f.exportAndRestore()
    }

    @Test
    fun changingToInvestmentByApprovalRemovesTheLinks() = runTest {
        val m = methods()
        val uid = f.storedAccount(m.a).uid
        val account = f.domainAccount(m.a)

        f.asMember()
        f.accounts.save(account.copy(type = AccountType.INVESTMENT))
        approveAccount(uid)

        assertEquals(AccountType.INVESTMENT, f.storedAccount(m.a).type)
        checkUnlinked(m)
        f.exportAndRestore()
    }

    // ---- delete ----

    @Test
    fun deletingDirectlyRemovesTheLinks() = runTest {
        val m = methods()

        assertTrue(f.accounts.deleteIfUnused(m.a))

        assertNull(f.db.accountDao().getById(m.a))
        checkUnlinked(m)
        f.exportAndRestore()
    }

    @Test
    fun deletingByApprovalRemovesTheLinks() = runTest {
        val m = methods()
        val uid = f.storedAccount(m.a).uid

        f.asMember()
        assertTrue(f.accounts.deleteIfUnused(m.a))
        approveAccount(uid)

        assertNull(f.db.accountDao().getById(m.a))
        checkUnlinked(m)
        f.exportAndRestore()
    }

    // ---- one account moves between the spaces ----

    /** A member's move request of one account, as an entry's move writes it. */
    private suspend fun requestMove(accountId: Long, toPrivate: Boolean): String {
        val row = f.storedAccount(accountId)
        val moved = row.copy(isPrivate = toPrivate)
        f.asMember()
        val result = f.writer.apply(
            f.writer.change(
                "account", row.uid, false, if (toPrivate) "MAKE_PRIVATE" else "MAKE_SHARED", moved,
                sourceIsPrivate = !toPrivate,
            ) { f.db.accountDao().update(moved) },
        )
        assertEquals(WriteResult.PENDING_APPROVAL, result)
        return row.uid
    }

    @Test
    fun movingAnAccountToPrivateByApprovalRemovesItsLinksOnly() = runTest {
        val m = methods()
        // Private entries on a shared account: moved there earlier, keeping the shared method.
        val expense = f.expenseRow(m.a, m.first.id, isPrivate = true)
        val bill = f.draftBillRow(m.a, m.first.id, isPrivate = true)
        val other = f.expenseRow(m.b, m.first.id)
        val uid = requestMove(m.a, toPrivate = true)

        approveAccount(uid)

        assertTrue(f.storedAccount(m.a).isPrivate)
        checkUnlinked(m)
        assertEquals(m.first.id, f.db.transactionDao().getById(expense)!!.paymentMethodId)
        assertEquals(m.first.id, f.db.transactionDao().getById(other)!!.paymentMethodId)
        assertEquals(m.first.id, f.db.billDao().getAll().single { it.id == bill }.paymentMethodId)
        f.exportAndRestore()
    }

    @Test
    fun movingAnAccountToSharedByApprovalRemovesItsLinksOnly() = runTest {
        val a = f.account("Private A", isPrivate = true)
        val c = f.account("Private C", isPrivate = true)
        val b = f.account("Shared B")
        val own = f.method("Fake Private Pay", a to true, c to true, isPrivate = true)
        val shared = f.method("Fake Shared Pay", b to true)
        val expense = f.expenseRow(a, own.id, isPrivate = true)
        val bill = f.draftBillRow(a, own.id, isPrivate = true)
        val uid = requestMove(a, toPrivate = false)

        approveAccount(uid)

        assertFalse(f.storedAccount(a).isPrivate)
        assertEquals(mapOf(c to true), f.links(own))
        assertEquals(mapOf(b to true), f.links(shared))
        assertEquals(listOf(true), f.versions("payment_method", own.uid).map { it.isPrivate })
        assertEquals(0, methodVersions(shared))
        assertEquals(own.id, f.db.transactionDao().getById(expense)!!.paymentMethodId)
        assertEquals(own.id, f.db.billDao().getAll().single { it.id == bill }.paymentMethodId)
        f.exportAndRestore()
    }

    // ---- card payment type ----

    private suspend fun cardRule(bank: Long, card: Long, deletedAt: Long? = null): StoredRule {
        val stored = f.db.insertRuleRows(
            accountIds = listOf(bank), categoryId = null, type = TransactionType.TRANSFER, toAccountId = card,
            deletedAt = deletedAt, endCycle = deletedAt?.let { 1 },
        )
        val version = stored.versions.single().copy(
            amountMode = AmountMode.VARIABLE, cardPaymentType = CardPaymentType.FULL_OUTSTANDING,
        )
        f.db.recurringDao().updateVersion(version)
        return stored.copy(versions = listOf(version))
    }

    private suspend fun checkPaymentTypeCleared(vararg rules: StoredRule) {
        rules.forEach { stored ->
            assertNull(f.db.recurringDao().getVersions(stored.rule.id).single().cardPaymentType)
            assertEquals(1, f.versions(RepeatingHistoryTypes.VERSION, stored.versions.single().uid).size)
        }
    }

    @Test
    fun cardChangedToSavingsClearsThePaymentTypeOfEveryRuleDeletedOnesIncluded() = runTest {
        val bank = f.account("Bank")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)
        val live = cardRule(bank, card)
        val deleted = cardRule(bank, card, deletedAt = 5)

        f.accounts.save(f.domainAccount(card).copy(type = AccountType.SAVINGS))

        checkPaymentTypeCleared(live, deleted)
        f.exportAndRestore()
    }

    @Test
    fun cardChangedToSavingsByApprovalClearsThePaymentType() = runTest {
        val bank = f.account("Bank")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)
        val live = cardRule(bank, card)
        val deleted = cardRule(bank, card, deletedAt = 5)
        val uid = f.storedAccount(card).uid
        val account = f.domainAccount(card)

        f.asMember()
        f.accounts.save(account.copy(type = AccountType.SAVINGS))
        assertEquals(
            CardPaymentType.FULL_OUTSTANDING,
            f.db.recurringDao().getVersions(live.rule.id).single().cardPaymentType,
        )
        approveAccount(uid)

        checkPaymentTypeCleared(live, deleted)
        f.exportAndRestore()
    }

    @Test
    fun archivingACardKeepsThePaymentType() = runTest {
        f.asAdmin(Space.SHARED)
        val bank = f.account("Bank")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)
        val live = cardRule(bank, card)

        f.accounts.setArchived(card, true)

        assertEquals(
            CardPaymentType.FULL_OUTSTANDING,
            f.db.recurringDao().getVersions(live.rule.id).single().cardPaymentType,
        )
        assertEquals(0, f.versions(RepeatingHistoryTypes.VERSION).size)
    }

    // ---- card payment accounts when an account moves ----

    private suspend fun payFrom(card: Long, source: Long) {
        f.db.accountDao().update(f.storedAccount(card).copy(defaultPaymentAccountUid = f.storedAccount(source).uid))
    }

    @Test
    fun movingAPaymentAccountClearsItOnTheCardsLeftBehind() = runTest {
        val source = f.account("Private Bank", isPrivate = true)
        val card = f.account("Private Card", AccountType.CREDIT_CARD, isPrivate = true)
        payFrom(card, source)
        val uid = requestMove(source, toPrivate = false)

        approveAccount(uid)

        assertFalse(f.storedAccount(source).isPrivate)
        assertNull(f.storedAccount(card).defaultPaymentAccountUid)
        assertEquals(listOf(true), f.versions("account", f.storedAccount(card).uid).map { it.isPrivate })
        f.exportAndRestore()
    }

    @Test
    fun aMovedCardDropsAPaymentAccountThatStaysBehind() = runTest {
        val bank = f.account("Shared Bank")
        val card = f.account("Moving Card", AccountType.CREDIT_CARD)
        payFrom(card, bank)
        val uid = requestMove(card, toPrivate = true)

        approveAccount(uid)

        assertTrue(f.storedAccount(card).isPrivate)
        assertNull(f.storedAccount(card).defaultPaymentAccountUid)
        val moved = f.versions("account", uid).single { it.isPrivate && it.status == "APPROVED" }
        assertFalse(moved.snapshot.contains(f.storedAccount(bank).uid))
        f.exportAndRestore()
    }

    // ---- investment with saved values ----

    @Test
    fun anInvestmentWithPrivateValuesDoesNotBecomeShared() = runTest {
        val fund = f.account("Private Fund", AccountType.INVESTMENT, isPrivate = true)
        f.db.investmentValueDao().insert(
            InvestmentValueEntity(accountId = fund, valueMinor = 50_000, recordedAt = 1, isPrivate = true),
        )
        val uid = requestMove(fund, toPrivate = false)
        f.asAdmin()

        try {
            f.review.approve("account:$uid", emptyMap())
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals("This investment has private saved values, so its account can't become shared.", e.message)
        }

        assertTrue(f.storedAccount(fund).isPrivate)
        f.exportAndRestore()
    }

    // ---- export while archived ----

    @Test
    fun anExportWhileAnAccountIsArchivedRestores() = runTest {
        val m = methods()
        f.expenseRow(m.a, m.first.id)
        f.accounts.setArchived(m.a, true)

        f.exportAndRestore()

        assertTrue(f.storedAccount(m.a).archived)
        assertEquals(mapOf(m.a to false, m.b to true), f.links(m.first))
    }
}
