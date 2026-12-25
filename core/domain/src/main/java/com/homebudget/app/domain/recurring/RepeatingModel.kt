package com.homebudget.app.domain.recurring

import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

// 0.5.0 Batch A contract (A0.3): the read model and value types of repeating transactions on schema v7.
// Design: .wip/design/0.5.0-batch3-repeating-calendar.md § 2, storage: 0.5.0-batch2-accounts-cards.md § 1.1 (+ G1).
// Pure Kotlin, no Android imports. Only A0 changes this file; the rules that use it are in the sibling files (A2).

/** Local time of day a bill or due reminder is planned for. The one value for sending and for restoring a backup. */
val REMINDER_TIME: LocalTime = LocalTime.of(9, 0)

/** When a due cycle is added (D3.7). Stored by name in `recurring_rules.execution_mode`. */
enum class ExecutionMode {
    /** "Ask me first": a due cycle waits until the person raises or skips it. */
    ASK,

    /** "Automatically add": added on its due date when it is the only due cycle of the rule (§ 2.6). */
    AUTO,
}

/** How a version's amount is meant. Stored by name in `recurring_rule_versions.amount_mode`. */
enum class AmountMode {
    /** [VersionFacts.amount] is the amount of every cycle (1..Money.MAX_AMOUNT, never null). */
    FIXED,

    /** [VersionFacts.amount] is an optional estimate (null = none); each raise types the real amount (row 236 acc. 4). */
    VARIABLE,
}

/** Stored state of one cycle (`recurring_cycles.state`, sparse: only written when an action needs it). */
enum class CycleState {
    /** Skipped by the person (Skip, or Skip them on delete). */
    SKIPPED,

    /** A transaction was saved for this cycle at least once; Automatically add never posts it again, even after that transaction is deleted. */
    RECORDED,

    /** Outstanding cycle kept when its rule was deleted (Keep them); it can still be raised. */
    KEPT,
}

/**
 * Computed status of a cycle (D3.2; § 2.3). Never stored. Transfers use the expense statuses (Q3).
 * Income: FORECAST, NOT_RECEIVED, LATE, RECEIVED. Expense and transfer: FORECAST, OPEN, OVERDUE, PAID.
 * Both: SKIPPED, PAUSED.
 */
enum class CycleStatus {
    FORECAST,
    OPEN,
    OVERDUE,
    NOT_RECEIVED,
    LATE,
    PAID,
    RECEIVED,
    SKIPPED,
    PAUSED,
    ;

    /** "Outstanding" (§ 2.3): owed and not yet paid or skipped. */
    val isOutstanding: Boolean get() = this == OPEN || this == OVERDUE || this == NOT_RECEIVED || this == LATE

    /** Shown muted in the calendar (D3.12). */
    val isMuted: Boolean get() = this == PAID || this == RECEIVED || this == SKIPPED || this == PAUSED
}

/**
 * One effective-dated configuration of a rule (a `recurring_rule_versions` row). Cycle n (n >= [effectiveFrom])
 * is due at `Recurrence.occurrence(startAt, frequency, interval, n - anchorCycle)` (G1). The version for cycle n
 * is the one with the greatest [effectiveFrom] <= n.
 * [billOffsetDays]: bill date = due date - N days; null = no bill date (never set on income, V1).
 * [amount]: see [AmountMode].
 */
data class VersionFacts(
    val effectiveFrom: Int = 0,
    /** Cycle number whose due date-time is [startAt]; 0 <= anchorCycle <= effectiveFrom (G1). */
    val anchorCycle: Int = 0,
    val startAt: LocalDateTime,
    val frequency: Frequency,
    val interval: Int = 1,
    val billOffsetDays: Int? = null,
    val type: TransactionType,
    val amountMode: AmountMode = AmountMode.FIXED,
    val amount: Long?,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val payee: String = "",
    val note: String = "",
    /** v8: only for a Variable transfer into a credit card; null reads as Statement due. */
    val cardPaymentType: CardPaymentType? = null,
    /** v8: remind this many days before the bill and due dates (0, 1, 3 or 7); null = off. */
    val reminderDays: Int? = null,
)

/**
 * A pause (`recurring_pauses` row): cycles in [[fromCycle], [toCycle]) are Paused, not owed (D3.6).
 * [toCycle] null = paused now (the open pause; at most one, always the last). [pausedAt] and [resumedAt] are
 * instants in epoch milliseconds (the editor's "Paused since <date>" is the local date of [pausedAt]).
 */
data class PauseFacts(
    val fromCycle: Int,
    val toCycle: Int? = null,
    val pausedAt: Long,
    val resumedAt: Long? = null,
)

/** A transaction linked to a rule: its id, its local date (from `occurred_at`) and its amount. */
data class LinkedTxn(
    val transactionId: Long,
    val date: LocalDate,
    val amount: Long,
)

/**
 * Everything the pure rules need to know about one rule (§ 2.1), built by the repository from v7 rows of one space.
 * [versions] are sorted by [VersionFacts.effectiveFrom] ascending; the first has effectiveFrom 0; never empty.
 * Cycles below [trackedFrom] are pre-v7 history and never derived. A cycle exists while n >= trackedFrom and
 * ([endCycle] == null or n < endCycle). [endCycle] != null means the rule was deleted (D3.8).
 * [records]: stored cycle states by cycle. [linked]: the transaction saved for a cycle, by cycle (at most one,
 * D3.1). [pendingRaises]: cycles whose raised transaction waits for Admin approval (family mode).
 * [legacyLinked]: transactions with this rule's `recurring_id` and no cycle (added before v7), shown as Paid
 * rows on their own date in date views (Q14). [memberUids]: the rule's For people (D3.5), active or not.
 * The rule's type for cycle n is `versionFor(n).type`.
 */
data class RuleFacts(
    val ruleId: Long,
    val isPrivate: Boolean = false,
    val mode: ExecutionMode = ExecutionMode.ASK,
    val trackedFrom: Int = 0,
    val endCycle: Int? = null,
    val versions: List<VersionFacts>,
    val pauses: List<PauseFacts> = emptyList(),
    val records: Map<Int, CycleState> = emptyMap(),
    val linked: Map<Int, LinkedTxn> = emptyMap(),
    val pendingRaises: Set<Int> = emptySet(),
    val legacyLinked: List<LinkedTxn> = emptyList(),
    val memberUids: Set<String> = emptySet(),
) {
    /** Deleted rules keep their versions, records, pauses, members and links (row 236 acc. 5). */
    val deleted: Boolean get() = endCycle != null
}

/** A new repeating transaction from the editor (`RecurringRepository.saveRule`): one version from cycle 0, anchor 0. */
data class RuleDraft(
    val type: TransactionType,
    val amountMode: AmountMode = AmountMode.FIXED,
    /** FIXED: the amount (required); VARIABLE: the optional estimate. */
    val amount: Long?,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val payee: String = "",
    val note: String = "",
    val frequency: Frequency,
    val interval: Int = 1,
    /** Due date-time of cycle 0 (the editor's Next date and time). */
    val firstDue: LocalDateTime,
    val billOffsetDays: Int? = null,
    val mode: ExecutionMode = ExecutionMode.ASK,
    /** For people of an expense rule (row 223); empty for income and transfer. */
    val memberUids: Set<String> = emptySet(),
    /** See [VersionFacts.cardPaymentType]. */
    val cardPaymentType: CardPaymentType? = null,
    /** See [VersionFacts.reminderDays]. */
    val reminderDays: Int? = null,
)

/** A new value for a field whose value may itself be null (`null` RuleEdit field = unchanged). */
data class Change<out T>(val value: T)

/** A schedule change in the editor (Next date, frequency or interval; D3.4, § 2.5). */
data class ScheduleChange(
    /** The new first due date-time on or after the edit boundary. */
    val firstDue: LocalDateTime,
    val frequency: Frequency,
    val interval: Int,
)

/**
 * What the editor changed on an existing rule (row 221 cause: a diff, not a rebuilt rule). Every field null =
 * unchanged; the editor puts only fields whose value differs from the latest version it opened. It never carries
 * pause state, `trackedFrom`, cycle positions or the execution mode (that is `setMode`). [memberUids] replaces
 * the rule's For people (per rule, not per version, D3.5).
 */
data class RuleEdit(
    val type: TransactionType? = null,
    val amountMode: AmountMode? = null,
    val amount: Change<Long?>? = null,
    val accountId: Long? = null,
    val toAccountId: Change<Long?>? = null,
    val categoryId: Change<Long?>? = null,
    val isRefund: Boolean? = null,
    val payee: String? = null,
    val note: String? = null,
    val billOffsetDays: Change<Int?>? = null,
    val schedule: ScheduleChange? = null,
    val memberUids: Set<String>? = null,
    val cardPaymentType: Change<CardPaymentType?>? = null,
    val reminderDays: Change<Int?>? = null,
) {
    /** Nothing changed: saving writes nothing (row 243). */
    val isEmpty: Boolean get() = this == RuleEdit()
}

/**
 * What saving a [RuleEdit] does to the versions (`EditBoundary.editPlan`, § 2.5). Member changes are not
 * versioned and are not part of the plan.
 */
sealed interface EditPlan {
    /** No version field changed. */
    data object NoChange : EditPlan

    /** The boundary equals the latest version's effectiveFrom (none of its cycles started): that version becomes [version]. No confirmation. */
    data class InPlace(val boundary: Int, val version: VersionFacts) : EditPlan

    /**
     * A new [version] from cycle [boundary] (due [boundaryDue]). [openBefore]: outstanding cycles below the boundary,
     * which keep the old values (the confirmation of Q10 names them, e.g. "including Sat, 5 Dec 2026 (still open)").
     */
    data class NewVersion(
        val boundary: Int,
        val version: VersionFacts,
        val boundaryDue: LocalDate,
        val openBefore: List<Int>,
    ) : EditPlan

    /** A schedule change whose first date is too early (E5): "Pick a date after <pickAfter>." */
    data class Refused(val pickAfter: LocalDate) : EditPlan
}

/** Calendar groups (D3.12, row 256; § 2.4). [title] is the heading shown. */
enum class CalendarGroupKind(val title: String) {
    // Today view ("Upcoming Items")
    OVERDUE("Overdue"),
    COMING_SOON("Coming Soon"),
    WITHIN_ONE_WEEK("Within One Week"),
    WITHIN_ONE_MONTH("Within One Month"),
    WITHIN_ONE_YEAR("Within One Year"),

    // Another date ("Repeating Items As on <date>")
    ON_THIS_DATE("On This Date"),
    FOLLOWING_7_DAYS("Following 7 Days"),
    FOLLOWING_30_DAYS("Following 30 Days"),
    FOLLOWING_YEAR("Following Year"),
}

/** Inclusive date range of a group. [from] is null only for [CalendarGroupKind.OVERDUE] (everything before today). */
data class CalendarRange(
    val kind: CalendarGroupKind,
    val from: LocalDate?,
    val to: LocalDate,
)

/**
 * One row of the calendar: cycle [cycle] of rule [ruleId], or (cycle null) a pre-v7 transaction of the rule shown
 * as Paid on its own date (Q14). [version] is the cycle's version (for a pre-v7 row: the rule's first version).
 * [linked] is the transaction saved for it, if any.
 */
data class CalendarItem(
    val ruleId: Long,
    val cycle: Int?,
    val due: LocalDate,
    val billDate: LocalDate?,
    val status: CycleStatus,
    val version: VersionFacts,
    val mode: ExecutionMode,
    val linked: LinkedTxn?,
    val ruleDeleted: Boolean,
)

/**
 * A group with its items in due-date order (Overdue: oldest first). Several Overdue cycles of one rule are
 * separate items here; the screen folds them into one "N overdue" row. [showsTimeLabels]: the group is in a
 * date view and its range contains the real today, so each row shows its [TimeLabel] (Q12).
 */
data class CalendarGroup(
    val range: CalendarRange,
    val items: List<CalendarItem>,
    val showsTimeLabels: Boolean,
)

/** Per-row time label in a group that crosses today (Q12): by due date vs today. */
enum class TimeLabel { HISTORY, TODAY, FORECAST }

/** Which heading the calendar shows: selected == today, before today ("History view"), after today ("Forecast view"). */
enum class CalendarView { UPCOMING, HISTORY, FORECAST }

/**
 * The badge of a date in the month grid (0.6.0): [count] items that day (never 0) and [top], the most urgent status among
 * them: Overdue (Late), then Open (Not received), Forecast, Paid (Received), Skipped, Paused.
 */
data class DayMark(val count: Int, val top: CycleStatus)

/** Why an Automatically add rule posted nothing although cycles are due (§ 2.6); the cycles stay due. */
enum class HoldReason { SEVERAL_DUE, MONTH_CLOSED }

/** Decision of `AutoPostPlan.autoPostPlan` for one AUTO rule that has due cycles (ASK rules never appear). */
sealed interface AutoPostDecision {
    val ruleId: Long

    /** Post cycle [cycle] dated [at] (its due date-time) with its RECORDED record, in one DB transaction. */
    data class Post(override val ruleId: Long, val cycle: Int, val at: LocalDateTime) : AutoPostDecision

    /** Post nothing; [dueCycles] stay due and are counted in the start-up message. */
    data class Hold(override val ruleId: Long, val dueCycles: List<Int>, val reason: HoldReason) : AutoPostDecision
}

/**
 * Result of `RecurringRepository.postDue`: [posted] transactions added by Automatically add in this run, and [due]
 * cycles of both modes still due in the current space afterwards (the "N repeating entries are due" message).
 */
data class PostResult(val posted: Int, val due: Int)

/** A later version whose amount differs, for the cycle sheet's note "Amount from Tue, 5 Jan 2027: ₹16,000". */
data class VersionChange(val fromCycle: Int, val fromDate: LocalDate, val version: VersionFacts)

/**
 * The cycle details sheet (M050-20, § 3.4). [dueMonthClosed]: the due date's month is closed, so the only add
 * action is Add to current month (D3.11). [laterChange]: the first later version whose amount or amount mode
 * differs from [version], or null.
 */
data class CycleDetails(
    val rule: RuleFacts,
    val cycle: Int,
    val version: VersionFacts,
    val due: LocalDate,
    val billDate: LocalDate?,
    val status: CycleStatus,
    val linked: LinkedTxn?,
    val dueMonthClosed: Boolean,
    val laterChange: VersionChange?,
)

/**
 * A v6 (schema 6, backup format 9 or older, History snapshot format 1) repeating rule, input of
 * `LegacyRuleMapping` (D3.3). [updatedAt] (epoch ms) becomes the pause instant of a paused rule.
 */
data class LegacyRule(
    val type: TransactionType,
    val amount: Long,
    val accountId: Long,
    val toAccountId: Long?,
    val categoryId: Long?,
    val isRefund: Boolean,
    val note: String,
    val payee: String,
    val frequency: Frequency,
    val interval: Int,
    val startAt: LocalDateTime,
    val postedCount: Int,
    val active: Boolean,
    val amountChanges: Boolean,
    val updatedAt: Long,
)

/**
 * A v6 rule on v7 (D3.3 + G1): [mode] ASK, [trackedFrom] = posted count, one [version] from cycle 0 with anchor 0
 * at the old start, no bill date, VARIABLE with estimate = old amount when amounts changed; [pause] = open pause
 * from the next cycle for a paused rule, else null. `MIGRATION_6_7` gives the same result.
 */
data class LegacyMapped(
    val mode: ExecutionMode,
    val trackedFrom: Int,
    val version: VersionFacts,
    val pause: PauseFacts?,
)

/**
 * History entity types of repeating transactions (A0.3, § 4.4) and their snapshot classes (declared by A3 in
 * `data/db/Mappers.kt`):
 * - [RULE] header, snapshot format [RULE_FORMAT] = `RecurringRuleSnapshot` (rewritten for v7); format 1 rows
 *   (v6 flat rule, never rewritten) decode through `LegacyRecurringRuleSnapshot` (today's `RecurringRuleSnapshot`
 *   renamed) and [LegacyRuleMapping].
 * - [VERSION] `RecurringRuleVersionSnapshot`, [CYCLE] `RecurringCycleSnapshot`, [PAUSE] `RecurringPauseSnapshot`,
 *   [MEMBER] `RecurringRuleMemberSnapshot`.
 */
object RepeatingHistoryTypes {
    const val RULE = "recurring_rule"
    const val RULE_FORMAT = 2
    const val VERSION = "recurring_rule_version"
    const val CYCLE = "recurring_cycle"
    const val PAUSE = "recurring_pause"
    const val MEMBER = "recurring_rule_member"
}
