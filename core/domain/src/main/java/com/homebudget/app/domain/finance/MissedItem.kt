package com.homebudget.app.domain.finance

/** One line as the Missed item check sees it: its group (null on a bill line not yet sorted) and amount. */
data class MissedItemLine(val categoryId: Long?, val amount: Long)

/** Why the Missed item check chose its group; the dialog names the reason. */
enum class MissedItemGroupReason {
    /** One group has more lines than any other: "the group with the most lines". */
    MOST_LINES,

    /** Two or more groups tie on lines: "tied for most lines; its first line comes first". */
    TIED_FIRST_LINE_FIRST,

    /** Every line has a different group: "the first line's group". */
    FIRST_LINE,

    /** No line has a group yet (bill lines only); the user picks one. */
    NO_GROUP,
}

sealed interface MissedItemResult {
    /** The lines add up to the total (or there are no lines): nothing to do. */
    data object None : MissedItemResult

    /** The lines are [difference] short of the total; offer a Missed item line in [categoryId]. */
    data class Short(val difference: Long, val categoryId: Long?, val reason: MissedItemGroupReason) : MissedItemResult

    /** The lines are [difference] more than the total; offer "Use the lines' total". */
    data class Over(val difference: Long) : MissedItemResult
}

/**
 * The Missed item check (FEATURES "Missed item check", 0.4.0), run on Save of an expense with lines
 * and on Approve of a bill. Pure: it only reports the difference and the group to offer; the caller
 * shows the dialog and adds the system-added line. Money in `Long` minor units.
 */
object MissedItem {

    /**
     * Compares [total] with the sum of [lines] (the caller passes only the lines that count, e.g. a
     * bill's included lines). The group offered for a short difference is the one used by the most
     * lines; on a tie, the tied group whose first line comes first in the list. Lines with no group
     * take no part in the choice.
     */
    fun check(total: Long, lines: List<MissedItemLine>): MissedItemResult {
        if (lines.isEmpty()) return MissedItemResult.None
        val sum = FinanceRules.linesTotal(lines.map { it.amount })
        return when {
            sum == total -> MissedItemResult.None
            sum > total -> MissedItemResult.Over(sum - total)
            else -> {
                val (categoryId, reason) = chooseGroup(lines)
                MissedItemResult.Short(total - sum, categoryId, reason)
            }
        }
    }

    private fun chooseGroup(lines: List<MissedItemLine>): Pair<Long?, MissedItemGroupReason> {
        // Insertion order = order of each group's first line.
        val counts = LinkedHashMap<Long, Int>()
        for (line in lines) {
            val id = line.categoryId ?: continue
            counts[id] = (counts[id] ?: 0) + 1
        }
        if (counts.isEmpty()) return null to MissedItemGroupReason.NO_GROUP
        val most = counts.values.max()
        val leaders = counts.filterValues { it == most }.keys
        val first = leaders.first()
        val reason = when {
            leaders.size == 1 -> MissedItemGroupReason.MOST_LINES
            most == 1 && leaders.size == counts.size -> MissedItemGroupReason.FIRST_LINE
            else -> MissedItemGroupReason.TIED_FIRST_LINE_FIRST
        }
        return first to reason
    }
}
