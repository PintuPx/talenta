package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.report.ItemNameKey
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Why lines are being matched. */
enum class MatchReason {
    /** A new expense, a Duplicate included. */
    NEW_ENTRY,

    /** A saved expense. */
    EDIT,

    /** An approved bill approved again: an edit never adds a line to stock by itself. See [StockMatching.billEdit]. */
    BILL_EDIT,

    /** The first approval of a draft bill. */
    BILL_APPROVAL,

    /** A move to the other space; the items given are those of the destination. */
    MOVE,

    /** Undo of a deleted expense. */
    UNDO,
}

/** A stock item of the space, archived and merged ones included. */
data class MatchItem(
    val uid: String,
    val nameKey: String,
    val unit: StockUnit,
    val archived: Boolean,
    val mergedIntoUid: String?,
    /** The item's own last count. Read for [MatchReason.BILL_EDIT] only. */
    val lastCountAt: LocalDateTime? = null,
)

/**
 * The line as stored on this same saved entry. Read for [MatchReason.EDIT], [MatchReason.BILL_EDIT] and
 * [MatchReason.UNDO] only. [included], [systemAdded] and [hasExpense] matter for a bill line: [hasExpense] is false
 * when the bill has no expense in the line's group any more, so the line does not count.
 */
data class SavedLine(
    val name: String,
    val categoryId: Long?,
    val link: StockLink,
    val included: Boolean = true,
    val systemAdded: Boolean = false,
    val hasExpense: Boolean = true,
) {
    /** Stock counts this stored line, as long as its item exists. */
    val counted: Boolean get() = included && !systemAdded && hasExpense && link.itemUid != null
}

/** A line about to be saved. [tracked] is [StockMatching.isTracked] of its category. */
data class MatchLine(
    val name: String,
    val categoryId: Long?,
    val unit: StockUnit?,
    val link: StockLink,
    val systemAdded: Boolean,
    val tracked: Boolean,
    val saved: SavedLine? = null,
)

/** [aliases] is name key to item uid. */
data class MatchContext(
    val items: List<MatchItem>,
    val aliases: Map<String, String>,
    val notStockKeys: Set<String>,
    val householdStock: Boolean,
    val refund: Boolean,
    val reason: MatchReason,
    /** The bill's date and time. Read for [MatchReason.BILL_EDIT] only. */
    val purchaseAt: LocalDateTime? = null,
)

/** A line of an edited approved bill that goes to stock only when it is ticked; [index] is its position. */
data class StockQuestionLine(val index: Int, val name: String, val quantityMilli: Long?, val unit: StockUnit?)

/** [decisions] has one entry for each line; [asked] are the positions to ask about, ticked or not. */
data class BillEdit(val decisions: List<LineMatch>, val asked: Set<Int>)

/** What to store on one line. */
sealed interface LineMatch {
    /** Store [link] as it is. */
    data class Keep(val link: StockLink) : LineMatch

    /** [restoresArchived]: a new link to an archived item, which goes back on the Stock list. */
    data class Link(val itemUid: String, val picked: Boolean, val restoresArchived: Boolean) : LineMatch

    /** Lines with the same [firstLine] share one new item. */
    data class NewItem(
        val firstLine: Int,
        val name: String,
        val nameKey: String,
        val unit: StockUnit,
        val categoryId: Long?,
    ) : LineMatch

    /** No item and no picked mark. */
    data object NoLink : LineMatch
}

/** Which stock item each saved line belongs to. It writes nothing. */
object StockMatching {
    const val MAX_ITEM_NAME = 80

    /** The category's own setting, else its main group's, else off. No category is not tracked. */
    fun isTracked(categoryId: Long?, categories: Map<Long, Category>): Boolean {
        val category = categoryId?.let(categories::get) ?: return false
        if (category.kind != CategoryKind.EXPENSE) return false
        return category.trackStock ?: category.parentId?.let { categories[it]?.trackStock } ?: false
    }

    /** [name] trimmed and cut to [MAX_ITEM_NAME], never inside a surrogate pair. */
    fun itemName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.length <= MAX_ITEM_NAME) return trimmed
        val end = if (Character.isHighSurrogate(trimmed[MAX_ITEM_NAME - 1])) MAX_ITEM_NAME - 1 else MAX_ITEM_NAME
        return trimmed.substring(0, end).trim()
    }

    /** One decision for each line, in the same order. */
    fun match(lines: List<MatchLine>, context: MatchContext): List<LineMatch> {
        if (context.reason == MatchReason.BILL_EDIT) return billEdit(lines, context).decisions
        val matcher = Matcher(context)
        return withUnits(lines, lines.mapIndexed { index, line -> matcher.kept(line) ?: matcher.byName(index, line) })
    }

    /**
     * The lines of an edited approved bill, those left out not given. A line that counted before is matched as
     * under [MatchReason.EDIT]. A line that did not, and would count now, is asked about: it is linked when its
     * position is in [ticked] and stays unlinked otherwise. An item picked by hand in this edit is stored as it
     * is, and a purchase that a count of the item already covers is not asked about.
     */
    fun billEdit(lines: List<MatchLine>, context: MatchContext, ticked: Set<Int> = emptySet()): BillEdit {
        require(context.reason == MatchReason.BILL_EDIT)
        val matcher = Matcher(context)
        val asked = LinkedHashSet<Int>()
        val decisions = lines.mapIndexed { index, line ->
            matcher.unasked(index, line) ?: run {
                val addition = matcher.addition(index, line, ticked = index in ticked)
                if (addition != null) asked += index
                addition?.takeIf { index in ticked } ?: LineMatch.NoLink
            }
        }
        return BillEdit(withUnits(lines, decisions), asked)
    }

    private fun withUnits(lines: List<MatchLine>, decisions: List<LineMatch>): List<LineMatch> {
        // The unit of a new item is that of the first of its lines that has one.
        val units = HashMap<Int, StockUnit>()
        decisions.forEachIndexed { index, decision ->
            val unit = lines[index].unit
            if (decision is LineMatch.NewItem && unit != null) units.getOrPut(decision.firstLine) { unit }
        }
        return decisions.map {
            if (it is LineMatch.NewItem) it.copy(unit = units[it.firstLine] ?: StockUnit.PCS) else it
        }
    }

    private class Matcher(private val context: MatchContext) {
        private val byUid = context.items.associateBy { it.uid }
        private val byKey = context.items.associateBy { it.nameKey }
        private val fresh = HashMap<String, LineMatch.NewItem>()

        private fun savedOf(line: MatchLine): SavedLine? =
            line.saved.takeIf {
                context.reason == MatchReason.EDIT || context.reason == MatchReason.BILL_EDIT ||
                    context.reason == MatchReason.UNDO
            }

        /** What the line already has and keeps, or null when it is to be matched. */
        fun kept(line: MatchLine): LineMatch? {
            val saved = savedOf(line)
            if (line.link.picked) {
                val uid = line.link.itemUid ?: return LineMatch.Keep(line.link)
                // An item that no longer exists clears the link and the mark: matched by name.
                if (uid !in byUid) return null
                return if (saved?.link?.itemUid == uid) {
                    LineMatch.Keep(line.link)
                } else {
                    link(uid, picked = true, savedUid = saved?.link?.itemUid)
                }
            }
            if (saved == null) return null
            val uid = saved.link.itemUid
            if (saved.link.picked) {
                return if (uid == null || uid in byUid) LineMatch.Keep(saved.link) else null
            }
            if (!unchanged(saved, line)) return null
            if (uid != null) return if (uid in byUid) LineMatch.Keep(saved.link) else null
            val staysUnlinked = context.reason == MatchReason.EDIT || context.reason == MatchReason.BILL_EDIT
            return if (staysUnlinked) LineMatch.Keep(NONE) else null
        }

        /** [MatchReason.BILL_EDIT]: the decision of a line that is not asked about, or null. */
        fun unasked(index: Int, line: MatchLine): LineMatch? {
            val saved = line.saved
            // A line that counted before follows its own corrections, a new name or group included.
            val counted = saved != null && saved.counted && saved.link.itemUid in byUid
            if (counted || line.systemAdded) return kept(line) ?: byName(index, line)
            if (line.link.picked) {
                val uid = line.link.itemUid ?: return LineMatch.Keep(line.link)
                // Picked by hand in this edit: the person's own choice, not asked again.
                if (uid in byUid && line.link != saved?.link) {
                    return link(uid, picked = true, savedUid = saved?.link?.itemUid)
                }
            }
            if (saved == null) return null
            if (saved.link.picked && saved.link.itemUid == null) return LineMatch.Keep(saved.link)
            return if (leftUnlinked(saved, line)) LineMatch.Keep(saved.link) else null
        }

        /** A line that was in the bill without an item and is unchanged is not asked about (again). */
        private fun leftUnlinked(saved: SavedLine, line: MatchLine): Boolean =
            saved.included && saved.link.itemUid == null && unchanged(saved, line)

        /**
         * [MatchReason.BILL_EDIT]: the link [line] would get, by the rules of a first approval or by the one it
         * still holds; null when it would get none, or a count already covers the purchase. A new item is shared
         * with later lines only when [ticked].
         */
        fun addition(index: Int, line: MatchLine, ticked: Boolean): LineMatch? {
            if (!context.householdStock || context.refund) return null
            val saved = line.saved
            val held = saved?.link?.itemUid?.takeIf { it in byUid && (saved.link.picked || unchanged(saved, line)) }
            val picked = held != null && saved?.link?.picked == true
            val key = ItemNameKey.of(itemName(line.name))
            val stillHeld = held != null && (
                picked || (key !in context.notStockKeys && main(byUid.getValue(held)).nameKey !in context.notStockKeys)
            )
            // No saved uid for the link: an archived item is restored, as for a first approval.
            val found = if (held != null && stillHeld) {
                link(held, picked, savedUid = null)
            } else {
                byName(index, line, restoreAsNew = true, share = ticked)
            }
            if (found == LineMatch.NoLink || (found is LineMatch.Link && counted(found.itemUid))) return null
            return found
        }

        /** A last count of the item, or of one merged into it, at or after the purchase, to the minute. */
        private fun counted(uid: String): Boolean {
            val at = context.purchaseAt ?: return false
            val last = context.items.filter { it.uid == uid || it.mergedIntoUid == uid }
                .mapNotNull { it.lastCountAt?.truncatedTo(ChronoUnit.MINUTES) }
                .maxOrNull() ?: return false
            return !last.isBefore(at.truncatedTo(ChronoUnit.MINUTES))
        }

        fun byName(index: Int, line: MatchLine, restoreAsNew: Boolean = false, share: Boolean = true): LineMatch {
            val name = itemName(line.name)
            val key = ItemNameKey.of(name)
            if (!context.householdStock || !line.tracked || key.isEmpty() || line.systemAdded || context.refund) {
                return LineMatch.NoLink
            }
            if (key in context.notStockKeys) return LineMatch.NoLink
            val savedUid = savedOf(line)?.link?.itemUid
            // An unpicked link from the list or a copied entry; the link stored before the line changed is dropped.
            val suggested = line.link.itemUid
                ?.takeIf { !line.link.picked && it != savedUid }
                ?.let(byUid::get)
                ?.takeIf { main(it).nameKey !in context.notStockKeys }
            val found = suggested?.uid
                ?: context.aliases[key]?.takeIf { it in byUid }
                ?: byKey[key]?.uid
            if (found != null) return link(found, picked = false, savedUid = savedUid.takeUnless { restoreAsNew })
            fresh[key]?.let { return it }
            val made = LineMatch.NewItem(index, name, key, StockUnit.PCS, line.categoryId)
            if (share) fresh[key] = made
            return made
        }

        private fun link(uid: String, picked: Boolean, savedUid: String?): LineMatch.Link {
            val target = main(byUid.getValue(uid))
            val newLink = savedUid?.let(byUid::get)?.let { main(it).uid } != target.uid
            val restores = context.reason != MatchReason.MOVE && context.reason != MatchReason.UNDO
            return LineMatch.Link(target.uid, picked, restoresArchived = restores && newLink && target.archived)
        }

        private fun main(item: MatchItem): MatchItem {
            var current = item
            val seen = HashSet<String>()
            while (seen.add(current.uid)) {
                current = current.mergedIntoUid?.let(byUid::get) ?: break
            }
            return current
        }

        private fun unchanged(saved: SavedLine, line: MatchLine): Boolean =
            saved.name.trim() == line.name.trim() && saved.categoryId == line.categoryId
    }

    private val NONE = StockLink(itemUid = null, picked = false)
}
