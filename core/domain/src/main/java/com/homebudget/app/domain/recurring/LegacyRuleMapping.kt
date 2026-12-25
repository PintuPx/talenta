package com.homebudget.app.domain.recurring

/**
 * D3.3 + G1 as one function: a v6 rule on v7. Used by the restore of backup format 9 and older and by the History
 * decoder for `recurring_rule` snapshot format 1; `MIGRATION_6_7` must give the same result (MigrationTest compares).
 * 0.5.0 Batch A: signature by A0.3, body by A2.7.
 */
object LegacyRuleMapping {
    /** See [LegacyMapped]: ASK, trackedFrom = postedCount, anchor 0, VARIABLE when amountChanges, open pause when not active. */
    fun map(rule: LegacyRule): LegacyMapped = LegacyMapped(
        mode = ExecutionMode.ASK,
        trackedFrom = rule.postedCount,
        version = VersionFacts(
            effectiveFrom = 0,
            anchorCycle = 0,
            startAt = rule.startAt,
            frequency = rule.frequency,
            interval = rule.interval,
            billOffsetDays = null,
            type = rule.type,
            amountMode = if (rule.amountChanges) AmountMode.VARIABLE else AmountMode.FIXED,
            amount = rule.amount,
            accountId = rule.accountId,
            toAccountId = rule.toAccountId,
            categoryId = rule.categoryId,
            isRefund = rule.isRefund,
            payee = rule.payee,
            note = rule.note,
        ),
        pause = if (rule.active) {
            null
        } else {
            PauseFacts(fromCycle = rule.postedCount, toCycle = null, pausedAt = rule.updatedAt, resumedAt = null)
        },
    )
}
