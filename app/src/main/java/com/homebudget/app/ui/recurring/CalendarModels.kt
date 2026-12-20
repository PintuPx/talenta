package com.homebudget.app.ui.recurring

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CalendarGroupKind
import com.homebudget.app.domain.recurring.CalendarRange
import com.homebudget.app.domain.recurring.CalendarView
import com.homebudget.app.domain.recurring.CycleDetails
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.DotKind
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.recurring.TimeLabel
import com.homebudget.app.domain.recurring.VersionFacts
import com.homebudget.app.ui.common.RepeatingName
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

// UI models and pure text rules of the repeating calendar (row 256, M050-15..20). No Android imports, so the
// rules are JVM-tested. Amounts stay numbers here; the screen formats them with the app's money formatter.

/** How an amount is shown. Money stays in minor units (guardrail 8). */
sealed interface AmountDisplay {
    /** A fixed amount, or the amount actually paid. */
    data class Exact(val minor: Long) : AmountDisplay

    /** The estimate of a variable amount: "about ...". */
    data class Estimate(val minor: Long) : AmountDisplay

    /** A variable amount with no estimate. */
    data object Variable : AmountDisplay

    /** [count] overdue cycles of one rule that all have this fixed amount: "2 x amount". */
    data class Multiple(val count: Int, val minor: Long) : AmountDisplay

    /** [count] overdue cycles whose amounts differ or are variable. */
    data class Count(val count: Int) : AmountDisplay
}

/** A row of a calendar group: a single cycle, or several overdue cycles of one rule folded into one. */
sealed interface CalendarRowUi {
    val key: String
}

/**
 * One cycle (or a pre-v7 Paid transaction, [cycle] null). [transactionId] is the linked transaction of a Paid
 * cycle. [timeLabel] is set only in a group that contains the real today in a date view (Q12).
 */
data class ItemRow(
    override val key: String,
    val ruleId: Long,
    val cycle: Int?,
    val transactionId: Long?,
    val due: LocalDate,
    val title: String,
    val iconKey: String?,
    val colorArgb: Long?,
    val type: TransactionType,
    val status: CycleStatus,
    val amount: AmountDisplay,
    val dateLine: String,
    val timeLabel: TimeLabel?,
) : CalendarRowUi {
    val muted: Boolean get() = status.isMuted
}

/** Several overdue cycles of one rule as one row "N overdue", oldest first; [subs] are shown when [expanded]. */
data class FoldedRow(
    override val key: String,
    val ruleId: Long,
    val title: String,
    val iconKey: String?,
    val colorArgb: Long?,
    val type: TransactionType,
    val status: CycleStatus,
    val amount: AmountDisplay,
    val dateLine: String,
    val count: Int,
    val expanded: Boolean,
    val subs: List<ItemRow>,
) : CalendarRowUi

/** A group of the calendar with its heading, range line, item count and rows. */
data class GroupUi(
    val kind: CalendarGroupKind,
    val title: String,
    val rangeLine: String,
    val itemCount: Int,
    val expanded: Boolean,
    val rows: List<CalendarRowUi>,
) {
    /** "4 items", "1 item", "0 items". */
    val countLabel: String get() = CalendarText.itemsLabel(itemCount)

    /** Text of an expanded group with no rows. */
    val emptyText: String get() = if (kind == CalendarGroupKind.ON_THIS_DATE) "Nothing on this date." else "Nothing in this period."
}

/** A day of the month grid. [dot] null = no items that day. */
data class DayCell(
    val date: LocalDate,
    val isToday: Boolean,
    val isSelected: Boolean,
    val dot: DotKind?,
    val itemCount: Int,
)

/** One line of the cycle details sheet: [label], then [text] and/or [amount] joined with " . ". */
data class SheetRow(
    val label: String,
    val text: String? = null,
    val amount: AmountDisplay? = null,
)

/** What the cycle details sheet offers (D3.4, D3.11, § 3.4). */
data class SheetActions(
    val raise: RaiseKind,
    val raiseEnabled: Boolean,
    val skip: Boolean,
    val undoSkip: Boolean,
    val openTransaction: Boolean,
    val edit: Boolean,
    val closedText: String?,
    val pausedText: String?,
    val reviewerText: String?,
)

enum class RaiseKind(val label: String) {
    NONE(""),
    RAISE("Raise transaction"),
    ADD_TO_CURRENT_MONTH("Add to current month"),
}

/** The cycle details sheet, built from the repository's [CycleDetails] (M050-20). */
data class CycleSheetUi(
    val ruleId: Long,
    val cycle: Int,
    val title: String,
    val status: CycleStatus,
    val rows: List<SheetRow>,
    val transactionId: Long?,
    val actions: SheetActions,
    /** A refused or failed sheet action, shown inside the sheet (the global snackbar sits behind the sheet window). */
    val error: String? = null,
)

object CalendarText {
    fun statusWord(status: CycleStatus): String = when (status) {
        CycleStatus.FORECAST -> "Forecast"
        CycleStatus.OPEN -> "Open"
        CycleStatus.OVERDUE -> "Overdue"
        CycleStatus.NOT_RECEIVED -> "Not received"
        CycleStatus.LATE -> "Late"
        CycleStatus.PAID -> "Paid"
        CycleStatus.RECEIVED -> "Received"
        CycleStatus.SKIPPED -> "Skipped"
        CycleStatus.PAUSED -> "Paused"
    }

    fun typeWord(type: TransactionType): String = when (type) {
        TransactionType.EXPENSE -> "Expense"
        TransactionType.INCOME -> "Income"
        TransactionType.TRANSFER -> "Transfer"
    }

    fun timeLabelWord(label: TimeLabel): String = when (label) {
        TimeLabel.HISTORY -> "History"
        TimeLabel.TODAY -> "Today"
        TimeLabel.FORECAST -> "Forecast"
    }

    fun itemsLabel(n: Int): String = if (n == 1) "1 item" else "$n items"

    fun modeWord(mode: ExecutionMode): String = when (mode) {
        ExecutionMode.ASK -> "Ask me first"
        ExecutionMode.AUTO -> "Automatically add"
    }

    /** "Thu, 5 Nov" or, with [withYear], "Thu, 5 Nov 2026". */
    fun date(d: LocalDate, withYear: Boolean, locale: Locale = Locale.getDefault()): String =
        d.format(DateTimeFormatter.ofPattern(if (withYear) "EEE, d MMM yyyy" else "EEE, d MMM", locale))

    /** Date of a row: the year is shown only when it is not the year of [today]. */
    fun rowDate(d: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String =
        date(d, d.year != today.year, locale)

    fun monthTitle(month: YearMonth, locale: Locale = Locale.getDefault()): String =
        month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))

    /**
     * Range line of a group: "Sun 13 - Tue 15 Dec", "Mon 21 Dec - Tue 12 Jan 2027" (year at the end when it differs
     * from today's year or from the start's), one date "Thu, 10 Dec 2026", Overdue "Due before today . oldest first".
     */
    fun rangeLine(range: CalendarRange, today: LocalDate, locale: Locale = Locale.getDefault()): String {
        val from = range.from ?: return "Due before today · oldest first"
        val to = range.to
        if (from == to) return date(from, true, locale)
        val sameMonth = from.year == to.year && from.month == to.month
        val startPattern = if (sameMonth) "EEE d" else "EEE d MMM"
        val withYear = from.year != to.year || to.year != today.year
        val endPattern = if (withYear) "EEE d MMM yyyy" else "EEE d MMM"
        return from.format(DateTimeFormatter.ofPattern(startPattern, locale)) + " – " +
            to.format(DateTimeFormatter.ofPattern(endPattern, locale))
    }

    /** Heading of the list: "Upcoming Items" on today, else "Repeating Items As on Thu, 10 Dec 2026". */
    fun heading(view: CalendarView, selected: LocalDate, locale: Locale = Locale.getDefault()): String = when (view) {
        CalendarView.UPCOMING -> "Upcoming Items"
        else -> "Repeating Items As on " + date(selected, true, locale)
    }

    /** Line under the heading: "Today, Sun 13 Dec 2026", "History view" or "Forecast view" (Q12). */
    fun headingSubtitle(view: CalendarView, today: LocalDate, locale: Locale = Locale.getDefault()): String = when (view) {
        CalendarView.UPCOMING -> "Today, " + today.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale))
        CalendarView.HISTORY -> "History view"
        CalendarView.FORECAST -> "Forecast view"
    }

    /** "Thursday 10 December, today, selected, 1 item" (TalkBack, § 3.3). */
    fun dayDescription(cell: DayCell, locale: Locale = Locale.getDefault()): String {
        val parts = ArrayList<String>()
        parts += cell.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
        if (cell.isToday) parts += "today"
        if (cell.isSelected) parts += "selected"
        if (cell.itemCount > 0) parts += itemsLabel(cell.itemCount)
        return parts.joinToString(", ")
    }

    /** The row's date line, e.g. "Due Thu, 10 Dec . Bill Mon, 30 Nov . Every month" or "Due Tue, 15 Dec . paid Sat, 12 Dec". */
    fun dateLine(
        due: LocalDate,
        billDate: LocalDate?,
        status: CycleStatus,
        type: TransactionType,
        version: VersionFacts,
        paidOn: LocalDate?,
        today: LocalDate,
        locale: Locale = Locale.getDefault(),
    ): String {
        val parts = ArrayList<String>()
        val verb = if (type == TransactionType.INCOME && status == CycleStatus.FORECAST) "Expected" else "Due"
        parts += if (due == today) {
            "$verb today, " + due.format(DateTimeFormatter.ofPattern(if (due.year != today.year) "EEE d MMM yyyy" else "EEE d MMM", locale))
        } else {
            "$verb ${rowDate(due, today, locale)}"
        }
        if (billDate != null) parts += "Bill ${rowDate(billDate, today, locale)}"
        if (paidOn != null) {
            parts += (if (type == TransactionType.INCOME) "received " else "paid ") + rowDate(paidOn, today, locale)
        } else {
            parts += RepeatOption.label(version.frequency, version.interval)
        }
        return parts.joinToString(" · ")
    }

    /** Amount of one cycle: what was paid, else the fixed amount, else the estimate or "Variable amount". */
    fun amountOf(version: VersionFacts, paidAmount: Long?): AmountDisplay = when {
        paidAmount != null -> AmountDisplay.Exact(paidAmount)
        version.amountMode == AmountMode.FIXED && version.amount != null -> AmountDisplay.Exact(version.amount)
        version.amount != null -> AmountDisplay.Estimate(version.amount)
        else -> AmountDisplay.Variable
    }

    /** Name of a row: the shared [RepeatingName] sequence (payee, note, category name, "Repeating transaction"). */
    fun rowTitle(version: VersionFacts, categories: Map<Long, Category>): String = RepeatingName.of(version, categories)

    /** Heading of the cycle sheet: the same sequence as the row. */
    fun sheetTitle(version: VersionFacts, categories: Map<Long, Category>): String = RepeatingName.of(version, categories)

    const val FALLBACK_TITLE = RepeatingName.FALLBACK
    const val REVIEWER_TEXT = "Only the Family Admin can record shared repeating payments."
    const val PAUSED_TEXT = "Paused. Resume the repeating transaction to raise it."

    fun closedText(month: YearMonth, locale: Locale = Locale.getDefault()): String =
        "${monthTitle(month, locale)} is closed. Reopen the month to make changes."
}

/**
 * Actions of the cycle details sheet by status (§ 3.4). Outstanding or Forecast: Raise (or only Add to current month
 * when the due month is closed, D3.11) and Skip; Skipped: Undo skip; Paid: Open transaction; Paused: nothing. Edit
 * repeating transaction is always offered unless the rule was deleted. A Reviewer on a shared rule sees the existing
 * text and cannot raise.
 */
fun sheetActions(
    status: CycleStatus,
    dueMonthClosed: Boolean,
    canRecord: Boolean,
    ruleDeleted: Boolean,
    hasLinkedTransaction: Boolean,
    dueMonth: YearMonth,
    locale: Locale = Locale.getDefault(),
    cycleRecorded: Boolean = false,
): SheetActions {
    val raiseKind = when {
        status == CycleStatus.PAUSED || status == CycleStatus.SKIPPED ||
            status == CycleStatus.PAID || status == CycleStatus.RECEIVED -> RaiseKind.NONE
        dueMonthClosed -> RaiseKind.ADD_TO_CURRENT_MONTH
        else -> RaiseKind.RAISE
    }
    return SheetActions(
        raise = raiseKind,
        raiseEnabled = raiseKind != RaiseKind.NONE && canRecord,
        // A RECORDED cycle (its entry may be deleted) cannot be skipped, only raised again; the repository refuses it.
        skip = raiseKind != RaiseKind.NONE && !cycleRecorded && !ruleDeleted,
        undoSkip = status == CycleStatus.SKIPPED,
        openTransaction = (status == CycleStatus.PAID || status == CycleStatus.RECEIVED) && hasLinkedTransaction,
        edit = !ruleDeleted,
        closedText = if (raiseKind != RaiseKind.NONE && dueMonthClosed) CalendarText.closedText(dueMonth, locale) else null,
        pausedText = if (status == CycleStatus.PAUSED) CalendarText.PAUSED_TEXT else null,
        reviewerText = if (raiseKind != RaiseKind.NONE && !canRecord) CalendarText.REVIEWER_TEXT else null,
    )
}

/** Builds the sheet of [details]. [people] maps a person uid to a name. */
fun buildCycleSheet(
    details: CycleDetails,
    categories: Map<Long, Category>,
    accounts: Map<Long, Account>,
    people: Map<String, String>,
    canRecord: Boolean,
    locale: Locale = Locale.getDefault(),
): CycleSheetUi {
    val v = details.version
    val rows = ArrayList<SheetRow>()
    rows += SheetRow("Due", text = CalendarText.date(details.due, true, locale))
    details.billDate?.let { rows += SheetRow("Bill date", text = CalendarText.date(it, true, locale)) }
    val linked = details.linked
    if (linked != null) {
        rows += SheetRow(
            if (v.type == TransactionType.INCOME) "Received" else "Paid",
            text = CalendarText.date(linked.date, true, locale),
            amount = AmountDisplay.Exact(linked.amount),
        )
        if (v.amountMode == AmountMode.VARIABLE && v.amount != null) {
            rows += SheetRow("Estimate", amount = AmountDisplay.Exact(v.amount))
        }
    } else if (v.amountMode == AmountMode.VARIABLE) {
        rows += SheetRow(if (v.amount != null) "Estimate" else "Amount", amount = CalendarText.amountOf(v, null).let {
            if (it is AmountDisplay.Estimate) AmountDisplay.Exact(it.minor) else it
        })
    } else {
        rows += SheetRow("Amount", amount = CalendarText.amountOf(v, null))
    }
    if (v.type == TransactionType.TRANSFER) {
        rows += SheetRow("From", text = accounts[v.accountId]?.name ?: "Account")
        rows += SheetRow("To", text = accounts[v.toAccountId]?.name ?: "Account")
    } else {
        rows += SheetRow("Account", text = accounts[v.accountId]?.name ?: "Account")
    }
    v.categoryId?.let { categories[it] }?.let { c ->
        val parent = c.parentId?.let { categories[it] }
        rows += SheetRow("Category", text = if (parent != null) "${c.name}, in ${parent.name}" else c.name)
    }
    val names = details.rule.memberUids.mapNotNull { people[it] }.sorted()
    if (v.type == TransactionType.EXPENSE && names.isNotEmpty()) rows += SheetRow("For", text = names.joinToString(", "))
    rows += SheetRow(
        "Repeats",
        text = RepeatOption.label(v.frequency, v.interval) + " · " + CalendarText.modeWord(details.rule.mode),
    )
    details.laterChange?.let { later ->
        val lv = later.version
        rows += SheetRow(
            "Amount from ${CalendarText.date(later.fromDate, true, locale)}",
            amount = if (lv.amountMode == AmountMode.FIXED && lv.amount != null) AmountDisplay.Exact(lv.amount) else AmountDisplay.Variable,
        )
    }
    return CycleSheetUi(
        ruleId = details.rule.ruleId,
        cycle = details.cycle,
        title = CalendarText.sheetTitle(v, categories),
        status = details.status,
        rows = rows,
        transactionId = linked?.transactionId,
        actions = sheetActions(
            status = details.status,
            dueMonthClosed = details.dueMonthClosed,
            canRecord = canRecord,
            ruleDeleted = details.rule.deleted,
            hasLinkedTransaction = linked != null,
            dueMonth = YearMonth.from(details.due),
            locale = locale,
            cycleRecorded = details.rule.records[details.cycle] == CycleState.RECORDED,
        ),
    )
}

/** Cells of [month], blank cells as null, week rows starting on [firstDayOfWeek]. */
fun dayCells(
    month: YearMonth,
    firstDayOfWeek: DayOfWeek,
    selected: LocalDate,
    today: LocalDate,
    dots: Map<LocalDate, DotKind>,
    counts: Map<LocalDate, Int>,
): List<DayCell?> =
    com.homebudget.app.domain.recurring.CalendarRanges.monthGrid(month, firstDayOfWeek).map { date ->
        date?.let { DayCell(it, it == today, it == selected, dots[it], counts[it] ?: 0) }
    }
