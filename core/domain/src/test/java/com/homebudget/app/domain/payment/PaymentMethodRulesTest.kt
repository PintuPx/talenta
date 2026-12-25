package com.homebudget.app.domain.payment

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.payment.PaymentMethodRules.PairProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentMethodRulesTest {

    private val bankA = Account(id = 1, name = "Bank A Savings", type = AccountType.SAVINGS)
    private val bankB = Account(id = 2, name = "Bank B Savings", type = AccountType.SAVINGS)
    private val card = Account(id = 3, name = "Card X", type = AccountType.CREDIT_CARD)
    private val cash = Account(id = 4, name = "Cash", type = AccountType.CASH)

    private fun method(id: Long, vararg accounts: Long, default: Set<Long> = emptySet(), active: Boolean = true) =
        PaymentMethod(
            id = id, name = "Method $id", type = PaymentMethodType.UPI, active = active,
            accountIds = accounts.toSet(), defaultAccountIds = default,
        )

    // --- the Account list ---

    @Test
    fun `a bank account with active methods is a heading with the default first`() {
        val first = method(1, 1)
        val second = method(2, 1, default = setOf(1L))
        val group = PaymentMethodRules.choices(listOf(bankA), listOf(first, second)).single()
        assertFalse(group.selectable)
        assertEquals(listOf(second, first), group.methods)
        assertEquals(2L, group.defaultMethodId)
    }

    @Test
    fun `a method linked to two accounts is listed under both and is default only where set`() {
        val shared = method(1, 1, 2, default = setOf(2L))
        val groups = PaymentMethodRules.choices(listOf(bankA, bankB), listOf(shared))
        assertEquals(listOf(listOf(shared), listOf(shared)), groups.map { it.methods })
        assertEquals(listOf(null, 1L), groups.map { it.defaultMethodId })
    }

    @Test
    fun `a credit card is a choice itself and lists its methods`() {
        val linked = method(1, 3)
        val group = PaymentMethodRules.choices(listOf(card), listOf(linked)).single()
        assertTrue(group.selectable)
        assertEquals(listOf(linked), group.methods)
    }

    @Test
    fun `gift and reloadable cards are choices themselves with and without a method`() {
        for (type in listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)) {
            val stored = Account(id = 6, name = "Card Z", type = type)
            val linked = method(1, 6)
            val alone = PaymentMethodRules.choices(listOf(stored), emptyList()).single()
            assertTrue(alone.selectable)
            assertTrue(alone.methods.isEmpty())
            val withMethod = PaymentMethodRules.choices(listOf(stored), listOf(linked)).single()
            assertTrue(withMethod.selectable)
            assertEquals(listOf(linked), withMethod.methods)
        }
    }

    @Test
    fun `an archived gift or reloadable card an entry is stored with stays a choice itself`() {
        for (type in listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)) {
            val stored = Account(id = 6, name = "Card Z", type = type, archived = true)
            val kept = method(1, 6)
            val inactive = method(2, 6, active = false)
            for (pair in listOf(StoredPair(kept.id, 6), StoredPair(inactive.id, 6))) {
                val group = PaymentMethodRules.choicesWithStored(
                    listOf(bankA), listOf(bankA, stored), listOf(kept, inactive), pair,
                ).last()
                assertEquals(stored, group.account)
                assertTrue(group.selectable)
            }
        }
    }

    @Test
    fun `an account without an active method is a choice itself`() {
        val groups = PaymentMethodRules.choices(listOf(bankA, cash), listOf(method(1, 1, active = false)))
        assertEquals(listOf(true, true), groups.map { it.selectable })
        assertTrue(groups.all { it.methods.isEmpty() })
    }

    @Test
    fun `groups keep the account order and leave out investments and archived accounts`() {
        val investment = Account(id = 5, name = "Fund", type = AccountType.INVESTMENT)
        val archived = bankB.copy(archived = true)
        val groups = PaymentMethodRules.choices(listOf(cash, investment, archived, bankA), emptyList())
        assertEquals(listOf(cash, bankA), groups.map { it.account })
    }

    @Test
    fun `the archived account an entry is stored with stays in the list`() {
        val archived = bankB.copy(archived = true)
        val groups = PaymentMethodRules.choicesWithStored(
            listOf(bankA), listOf(bankA, archived), emptyList(), StoredPair(null, archived.id),
        )
        assertEquals(listOf(bankA, archived), groups.map { it.account })
        assertTrue(groups.last().selectable)
    }

    @Test
    fun `the stored archived account lists only the method the entry has`() {
        val archived = bankB.copy(archived = true)
        val kept = method(1, 2)
        val group = PaymentMethodRules.choicesWithStored(
            listOf(bankA), listOf(bankA, archived), listOf(kept, method(2, 2)), StoredPair(kept.id, archived.id),
        ).last()
        assertEquals(archived, group.account)
        assertFalse(group.selectable)
        assertEquals(listOf(kept), group.methods)
    }

    @Test
    fun `a stored archived account is not added twice and is a choice when its method became inactive`() {
        val archived = bankB.copy(archived = true)
        val inactive = method(1, 2, active = false)
        val all = listOf(bankA, archived)
        assertEquals(1, PaymentMethodRules.choicesWithStored(listOf(bankA), all, emptyList(), StoredPair(null, 1)).size)
        val group = PaymentMethodRules.choicesWithStored(listOf(bankA), all, listOf(inactive), StoredPair(1, 2)).last()
        assertEquals(archived, group.account)
        assertTrue(group.selectable)
        assertTrue(group.methods.isEmpty())
    }

    @Test
    fun `a stored archived account with another active method is a choice only for a card`() {
        val archived = bankB.copy(archived = true)
        val oldCard = card.copy(archived = true)
        val all = listOf(bankA, archived, oldCard)
        // Method 1 is inactive, 2 is active; 3 is active but no longer linked to the account.
        val methods = listOf(method(1, 2, 3, active = false), method(2, 2, 3), method(3, 1))
        fun stored(methodId: Long, accountId: Long) =
            PaymentMethodRules.choicesWithStored(listOf(bankA), all, methods, StoredPair(methodId, accountId)).last()
        for (methodId in listOf(1L, 3L)) {
            assertEquals(archived, stored(methodId, 2).account)
            assertFalse(stored(methodId, 2).selectable)
            assertEquals(oldCard, stored(methodId, 3).account)
            assertTrue(stored(methodId, 3).selectable)
            assertTrue(stored(methodId, 3).methods.isEmpty())
        }
        assertEquals(1, PaymentMethodRules.choicesWithStored(listOf(bankA), all, emptyList(), null).size)
    }

    // --- what a new expense starts with ---

    @Test
    fun `a default method is filled in`() {
        val methods = listOf(method(1, 1), method(2, 1, default = setOf(1L)))
        assertEquals(Prefill.Method(2), PaymentMethodRules.prefill(bankA, methods))
    }

    @Test
    fun `the only active method is filled in without a default`() {
        val methods = listOf(method(1, 1), method(2, 1, active = false))
        assertEquals(Prefill.Method(1), PaymentMethodRules.prefill(bankA, methods))
    }

    @Test
    fun `several methods without a default leave the field empty`() {
        assertEquals(Prefill.Choose, PaymentMethodRules.prefill(bankA, listOf(method(1, 1), method(2, 1))))
    }

    @Test
    fun `an account without an active method starts with the account`() {
        val methods = listOf(method(1, 1, active = false), method(2, 2))
        assertEquals(Prefill.AccountOnly, PaymentMethodRules.prefill(bankA, methods))
    }

    @Test
    fun `a credit card starts with a method only when it has a default`() {
        assertEquals(Prefill.AccountOnly, PaymentMethodRules.prefill(card, listOf(method(1, 3))))
        assertEquals(Prefill.AccountOnly, PaymentMethodRules.prefill(card, listOf(method(1, 3), method(2, 3))))
        assertEquals(Prefill.Method(1), PaymentMethodRules.prefill(card, listOf(method(1, 3, default = setOf(3L)))))
    }

    @Test
    fun `gift and reloadable cards start with a method only when they have a default`() {
        for (type in listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)) {
            val stored = Account(id = 6, name = "Card Z", type = type)
            assertEquals(Prefill.AccountOnly, PaymentMethodRules.prefill(stored, listOf(method(1, 6))))
            assertEquals(Prefill.AccountOnly, PaymentMethodRules.prefill(stored, listOf(method(1, 6), method(2, 6))))
            assertEquals(Prefill.Method(1), PaymentMethodRules.prefill(stored, listOf(method(1, 6, default = setOf(6L)))))
        }
    }

    // --- pair rule ---

    @Test
    fun `no method is always accepted`() {
        assertNull(PaymentMethodRules.pairProblem(null, 1, null))
        assertNull(PaymentMethodRules.pairProblem(null, 2, StoredPair(1, 1)))
    }

    @Test
    fun `the stored pair is accepted when inactive and no longer linked`() {
        val gone = method(1, active = false)
        assertNull(PaymentMethodRules.pairProblem(gone, 1, StoredPair(1, 1)))
    }

    @Test
    fun `the stored method on another account needs the link and may be inactive`() {
        val inactive = method(1, 2, active = false)
        assertNull(PaymentMethodRules.pairProblem(inactive, 2, StoredPair(1, 1)))
        assertEquals(PairProblem.NOT_LINKED, PaymentMethodRules.pairProblem(inactive, 3, StoredPair(1, 1)))
    }

    @Test
    fun `a new or changed method must be active and linked`() {
        assertNull(PaymentMethodRules.pairProblem(method(2, 1), 1, null))
        assertEquals(PairProblem.INACTIVE, PaymentMethodRules.pairProblem(method(2, 1, active = false), 1, null))
        assertEquals(PairProblem.NOT_LINKED, PaymentMethodRules.pairProblem(method(2, 2), 1, null))
        assertEquals(
            PairProblem.INACTIVE,
            PaymentMethodRules.pairProblem(method(2, 1, active = false), 1, StoredPair(1, 1)),
        )
        assertEquals(PairProblem.NOT_LINKED, PaymentMethodRules.pairProblem(method(2, 2), 1, StoredPair(null, 1)))
    }

    @Test
    fun `a draft without an account skips only the link check`() {
        assertNull(PaymentMethodRules.pairProblem(method(1, 1), null, null))
        assertEquals(PairProblem.INACTIVE, PaymentMethodRules.pairProblem(method(1, 1, active = false), null, null))
    }

    // --- duplicate, types, names ---

    @Test
    fun `duplicate keeps a method only when active and linked`() {
        assertTrue(PaymentMethodRules.keptByDuplicate(method(1, 1), 1))
        assertFalse(PaymentMethodRules.keptByDuplicate(method(1, 1, active = false), 1))
        assertFalse(PaymentMethodRules.keptByDuplicate(method(1, 2), 1))
        assertFalse(PaymentMethodRules.keptByDuplicate(method(1, 1), null))
        assertFalse(PaymentMethodRules.keptByDuplicate(null, 1))
    }

    @Test
    fun `every account type except investment is eligible`() {
        assertEquals(
            AccountType.entries.filter { it != AccountType.INVESTMENT },
            AccountType.entries.filter { PaymentMethodRules.isEligible(it) },
        )
    }

    @Test
    fun `a name has 1 to 60 characters after trimming`() {
        assertNull(PaymentMethodRules.nameProblem("x".repeat(60)))
        assertNull(PaymentMethodRules.nameProblem("  " + "x".repeat(60) + "  "))
        assertNotNull(PaymentMethodRules.nameProblem("x".repeat(61)))
        assertNotNull(PaymentMethodRules.nameProblem("   "))
    }
}
