package com.homebudget.app.data.db

import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotMapperTest {
    @Test
    fun transactionSnapshotRoundTripResolvesReferencesByUid() {
        val entity = TransactionEntity(
            id = 4,
            type = TransactionType.EXPENSE,
            amount = 1250,
            accountId = 7,
            toAccountId = null,
            categoryId = 9,
            isRefund = false,
            occurredAt = 1_763_000_000,
            note = "Lunch",
            payee = "Cafe",
            createdAt = 10,
            updatedAt = 20,
            billId = null,
            recurringId = null,
            uid = "transaction-uid",
            isPrivate = true,
        )

        val snapshot = entity.toSnapshot(
            SnapshotReferences(
                accountUidsById = mapOf(7L to "account-uid"),
                categoryUidsById = mapOf(9L to "category-uid"),
            ),
        )
        val restored = snapshot.toEntity(
            LocalEntityReferences(
                accountIdsByUid = mapOf("account-uid" to 70L),
                categoryIdsByUid = mapOf("category-uid" to 90L),
            ),
            id = 40,
        )

        assertEquals("account-uid", snapshot.accountUid)
        assertEquals("category-uid", snapshot.categoryUid)
        assertEquals(40L, restored.id)
        assertEquals(70L, restored.accountId)
        assertEquals(90L, restored.categoryId)
        assertEquals(entity.uid, restored.uid)
        assertEquals(entity.amount, restored.amount)
        assertTrue(restored.isPrivate)
    }

    @Test
    fun accountSnapshotKeepsCardFieldsAndOlderSnapshotsHaveNone() {
        val card = AccountEntity(
            id = 2, name = "Card", type = AccountType.CREDIT_CARD, openingBalance = -300, includeInTotal = true,
            archived = false, sortOrder = 1, createdAt = 1, updatedAt = 2, uid = "card-uid",
            creditLimit = 500_000, balanceDate = 1_763_000_000, statementDay = 31, paymentDueDays = 20,
            defaultPaymentAccountUid = "cash-uid",
        )
        val restored = card.toSnapshot().toEntity()
        assertEquals(card, restored)
        val domain = card.toDomain(defaultPaymentAccountId = 7)
        assertEquals(500_000L, domain.card!!.creditLimit)
        assertEquals(31, domain.card!!.cycle!!.statementDay)
        assertEquals(7L, domain.card!!.defaultPaymentAccountId)
        // A card from before v7 has empty settings; a non-card has none.
        val oldCard = card.copy(creditLimit = null, balanceDate = null, statementDay = null, paymentDueDays = null, defaultPaymentAccountUid = null)
        assertEquals(null, oldCard.toDomain().card!!.cycle)
        assertEquals(null, card.copy(type = AccountType.CASH).toDomain().card)
        // Statement day without due days is not a cycle (the cycle is optional as a whole).
        assertEquals(null, card.copy(paymentDueDays = null).toDomain().card!!.cycle)
    }

    @Test
    fun repeatingRuleSnapshotsRoundTripByUid() {
        val rule = RecurringRuleEntity(
            id = 3, uid = "rule-uid", isPrivate = true, createdAt = 1, updatedAt = 2, executionMode = ExecutionMode.AUTO,
            trackedFromCycle = 4, deletedAt = 9, endCycle = 12,
        )
        assertEquals(rule, rule.toSnapshot().toEntity())

        val version = RecurringRuleVersionEntity(
            id = 5, uid = "version-uid", ruleId = 3, effectiveFromCycle = 2, anchorCycle = 1, type = TransactionType.EXPENSE,
            amountMode = AmountMode.VARIABLE, amount = null, accountId = 7, toAccountId = null, categoryId = 9,
            isRefund = false, note = "n", payee = "p", frequency = Frequency.MONTHLY, interval = 1, startAt = 1_763_000_000,
            billOffsetDays = 5, createdAt = 3,
        )
        val refs = SnapshotReferences(
            accountUidsById = mapOf(7L to "account-uid"), categoryUidsById = mapOf(9L to "category-uid"),
            recurringRuleUidsById = mapOf(3L to "rule-uid"),
        )
        val local = LocalEntityReferences(
            accountIdsByUid = mapOf("account-uid" to 7L), categoryIdsByUid = mapOf("category-uid" to 9L),
            recurringRuleIdsByUid = mapOf("rule-uid" to 3L),
        )
        assertEquals(version, version.toSnapshot(refs).toEntity(local))

        val cycle = RecurringCycleEntity(id = 6, uid = "cycle-uid", ruleId = 3, cycle = 4, state = CycleState.KEPT, createdAt = 1, updatedAt = 2)
        assertEquals(cycle, cycle.toSnapshot(refs).toEntity(local))

        val pause = RecurringPauseEntity(id = 8, uid = "pause-uid", ruleId = 3, fromCycle = 2, toCycle = null, pausedAt = 5, resumedAt = null)
        assertEquals(pause, pause.toSnapshot(refs).toEntity(local))

        val member = RecurringRuleMemberEntity(id = 0, uid = "member-uid", ruleUid = "rule-uid", personUid = "person-uid", isPrivate = true)
        assertEquals(member, member.toSnapshot().toEntity())
    }

    @Test
    fun transactionSnapshotKeepsTheRepeatingCycle() {
        val entity = TransactionEntity(
            id = 4, type = TransactionType.EXPENSE, amount = 100, accountId = 7, toAccountId = null, categoryId = 9,
            isRefund = false, occurredAt = 1_763_000_000, note = "", payee = "", createdAt = 1, updatedAt = 2,
            recurringId = 3, uid = "transaction-uid", recurringCycle = 6,
        )
        val snapshot = entity.toSnapshot(
            SnapshotReferences(
                accountUidsById = mapOf(7L to "account-uid"), categoryUidsById = mapOf(9L to "category-uid"),
                recurringRuleUidsById = mapOf(3L to "rule-uid"),
            ),
        )
        assertEquals(6, snapshot.recurringCycle)
        val restored = snapshot.toEntity(
            LocalEntityReferences(
                accountIdsByUid = mapOf("account-uid" to 7L), categoryIdsByUid = mapOf("category-uid" to 9L),
                recurringRuleIdsByUid = mapOf("rule-uid" to 3L),
            ),
        )
        assertEquals(entity, restored)
    }
}
