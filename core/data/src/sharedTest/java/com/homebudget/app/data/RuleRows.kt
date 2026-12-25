package com.homebudget.app.data

import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import java.time.LocalDateTime

/** A repeating rule and its versions as stored (made-up values), for repository tests that need rule rows. */
data class StoredRule(val rule: RecurringRuleEntity, val versions: List<RecurringRuleVersionEntity>)

/**
 * Inserts a rule (header) with one version per entry of [accountIds] (cycle 0, 1, 2 ...; the first version is
 * effective from cycle 0). Income or expense unless [type] is TRANSFER (then [toAccountId] is the destination).
 */
suspend fun AppDatabase.insertRuleRows(
    accountIds: List<Long>,
    categoryId: Long?,
    type: TransactionType = TransactionType.EXPENSE,
    toAccountId: Long? = null,
    payee: String = "Fake Landlord",
    isPrivate: Boolean = false,
    deletedAt: Long? = null,
    endCycle: Int? = null,
    startAt: LocalDateTime = LocalDateTime.of(2026, 11, 10, 9, 30),
): StoredRule {
    val rule = RecurringRuleEntity(createdAt = 1, updatedAt = 1, isPrivate = isPrivate, deletedAt = deletedAt, endCycle = endCycle)
        .let { it.copy(id = recurringDao().insert(it)) }
    val versions = accountIds.mapIndexed { index, accountId ->
        RecurringRuleVersionEntity(
            ruleId = rule.id, effectiveFromCycle = index, anchorCycle = 0, type = type,
            amountMode = AmountMode.FIXED, amount = 5_000, accountId = accountId, toAccountId = toAccountId,
            categoryId = categoryId, isRefund = false, note = "", payee = payee, frequency = Frequency.MONTHLY,
            interval = 1, startAt = FloatingTime.toStored(startAt), billOffsetDays = null, createdAt = 1,
        ).let { it.copy(id = recurringDao().insertVersion(it)) }
    }
    return StoredRule(rule, versions)
}
