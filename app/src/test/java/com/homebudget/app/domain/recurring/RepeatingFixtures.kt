package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.LocalDateTime

/** Made-up builders shared by the repeating-rule tests (A2). No real data. */
internal object Fx {
    fun at(y: Int, m: Int, d: Int, h: Int = 9): LocalDateTime = LocalDateTime.of(y, m, d, h, 0)

    fun day(y: Int, m: Int, d: Int): LocalDate = LocalDate.of(y, m, d)

    fun version(
        startAt: LocalDateTime,
        effectiveFrom: Int = 0,
        anchorCycle: Int = 0,
        frequency: Frequency = Frequency.MONTHLY,
        interval: Int = 1,
        billOffsetDays: Int? = null,
        type: TransactionType = TransactionType.EXPENSE,
        amount: Long? = 15_000L,
        amountMode: AmountMode = AmountMode.FIXED,
    ) = VersionFacts(
        effectiveFrom = effectiveFrom,
        anchorCycle = anchorCycle,
        startAt = startAt,
        frequency = frequency,
        interval = interval,
        billOffsetDays = billOffsetDays,
        type = type,
        amountMode = amountMode,
        amount = amount,
        accountId = 1L,
    )

    fun rule(
        vararg versions: VersionFacts,
        ruleId: Long = 1L,
        mode: ExecutionMode = ExecutionMode.ASK,
        trackedFrom: Int = 0,
        endCycle: Int? = null,
        pauses: List<PauseFacts> = emptyList(),
        records: Map<Int, CycleState> = emptyMap(),
        pending: Set<Int> = emptySet(),
    ) = RuleFacts(
        ruleId = ruleId,
        mode = mode,
        trackedFrom = trackedFrom,
        endCycle = endCycle,
        versions = versions.toList(),
        pauses = pauses,
        records = records,
        pendingRaises = pending,
    )

    /** [rule] with a linked transaction (on its due date) for every cycle in [cycles]. */
    fun withPaid(rule: RuleFacts, cycles: IntRange): RuleFacts =
        rule.copy(linked = rule.linked + cycles.associateWith { n -> LinkedTxn(1000L + n, CycleSchedule.due(rule, n), 100L) })

    /** Monthly rule on the 5th from Mon 5 Jan 2026 (cycle 11 = Sat 5 Dec 2026), paid through [paidThrough]. */
    fun monthly5th(paidThrough: Int, mode: ExecutionMode = ExecutionMode.ASK): RuleFacts =
        withPaid(rule(version(at(2026, 1, 5)), mode = mode), 0..paidThrough)
}
