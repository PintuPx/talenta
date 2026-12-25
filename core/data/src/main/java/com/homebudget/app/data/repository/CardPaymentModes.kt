package com.homebudget.app.data.repository

import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import java.time.Clock

internal const val CARD_ASKS_FIRST = "A repeating credit card payment asks first. Choose Ask me first."

/** The rule has left the card, but an older date without an entry still pays it. */
internal const val OPEN_CARD_DATE = "An earlier date of this entry still pays a credit card. Add or skip it first, then choose Automatically add."

/**
 * A repeating payment into a credit card asks first; only one already automatic into that same card stays so. Used by
 * every writer that can lead to one: [RecurringRepository], [AccountFollowUps] and an approved change.
 */
internal class CardPaymentModes(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
) {
    private val dao = db.recurringDao()

    suspend fun paysCard(type: TransactionType, toAccountId: Long?): Boolean =
        type == TransactionType.TRANSFER && toAccountId?.let { db.accountDao().getById(it) }?.type == AccountType.CREDIT_CARD

    /** True when a rule that paid as [old] and now pays as [new] starts to pay a card, or pays another card. */
    suspend fun startsToPayCard(old: Pair<TransactionType, Long?>?, new: Pair<TransactionType, Long?>): Boolean =
        old != new && paysCard(new.first, new.second)

    /**
     * The versions of [rule] that a date without an entry uses, with [planned] in place of the stored version of its cycle. An older open date keeps its older version, so the
     * latest version alone is not enough. A skipped or kept date, and one inside a pause that ended, never gets an
     * automatic entry.
     */
    private suspend fun openVersions(
        rule: RecurringRuleEntity,
        planned: RecurringRuleVersionEntity? = null,
    ): List<RecurringRuleVersionEntity> {
        val stored = dao.getVersions(rule.id).filter { it.effectiveFromCycle != planned?.effectiveFromCycle }
        val versions = (stored + listOfNotNull(planned)).sortedBy { it.effectiveFromCycle }
        val taken = dao.getCycles(rule.id).mapTo(HashSet()) { it.cycle }
        db.transactionDao().getRecurringLinksForRuleInSpace(rule.id, rule.isPrivate).mapNotNullTo(taken) { it.recurringCycle }
        val pauses = dao.getPauses(rule.id)
        fun open(n: Int) = n !in taken && pauses.none { p -> p.toCycle?.let { n >= p.fromCycle && n < it } == true }
        return versions.filterIndexed { i, version ->
            val next = versions.getOrNull(i + 1)?.effectiveFromCycle
            next == null || (maxOf(version.effectiveFromCycle, rule.trackedFromCycle) until next).any(::open)
        }
    }

    /**
     * Refuses to make [rule] automatic while a date without an entry pays a card. [planned] is a version of the same
     * save, which a member's change has only asked for so far; its approval checks again.
     */
    suspend fun requireAllowed(rule: RecurringRuleEntity, mode: ExecutionMode, planned: RecurringRuleVersionEntity? = null) {
        if (rule.executionMode != ExecutionMode.ASK || mode != ExecutionMode.AUTO) return
        val versions = openVersions(rule, planned)
        if (versions.none { paysCard(it.type, it.toAccountId) }) return
        val latest = versions.last()
        throw IntegrityException(if (paysCard(latest.type, latest.toAccountId)) CARD_ASKS_FIRST else OPEN_CARD_DATE)
    }

    /**
     * Call before an approved version ([type], [toAccountId]) of [rule] is written: an automatic rule that starts to
     * pay a card, or pays another one, asks first from then on. The Admin may approve the version without the request for its mode.
     */
    suspend fun beforeApprovedVersion(rule: RecurringRuleEntity, type: TransactionType, toAccountId: Long?) {
        if (rule.executionMode != ExecutionMode.AUTO || rule.deletedAt != null) return
        val latest = dao.getVersions(rule.id).maxByOrNull { it.effectiveFromCycle }
        if (startsToPayCard(latest?.let { it.type to it.toAccountId }, type to toAccountId)) askFirst(rule)
    }

    /**
     * Call after [accountId] was changed into a credit card: every automatic rule that still transfers into it asks
     * first from then on. Rules that only pay from it, or don't use it, stay as they are.
     */
    suspend fun afterAccountBecameCard(accountId: Long) {
        dao.getAll()
            .filter { it.executionMode == ExecutionMode.AUTO && it.deletedAt == null }
            .filter { rule -> openVersions(rule).any { it.type == TransactionType.TRANSFER && it.toAccountId == accountId } }
            .forEach { askFirst(it) }
    }

    /**
     * Call after the skip of [cycle] of [rule] was undone: an automatic rule asks first when the reopened date
     * pays a card that the rule doesn't pay any more. A rule that still pays the same card was automatic before and stays so.
     */
    suspend fun afterReopened(rule: RecurringRuleEntity, cycle: Int) {
        if (rule.executionMode != ExecutionMode.AUTO || rule.deletedAt != null || dao.getCycle(rule.id, cycle) != null) return
        val versions = dao.getVersions(rule.id).sortedBy { it.effectiveFromCycle }
        val latest = versions.lastOrNull() ?: return
        val reopened = versions.lastOrNull { it.effectiveFromCycle <= cycle } ?: return
        if (startsToPayCard(latest.type to latest.toAccountId, reopened.type to reopened.toAccountId)) askFirst(rule)
    }

    private suspend fun askFirst(rule: RecurringRuleEntity) {
        val updated = rule.copy(executionMode = ExecutionMode.ASK, updatedAt = clock.millis())
        writer.applyFollowing(
            writer.change(RepeatingHistoryTypes.RULE, updated.uid, updated.isPrivate, "EDIT", updated) { dao.update(updated) },
        ).requireAccepted()
    }
}
