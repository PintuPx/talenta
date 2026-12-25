package com.homebudget.app.domain.inventory

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.StockLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class StockMatchingTest {
    private val none = StockLink(null, false)
    private val rice = MatchItem("rice", "rice", StockUnit.KG, archived = false, mergedIntoUid = null)
    private val oats = MatchItem("oats", "oats", StockUnit.KG, archived = true, mergedIntoUid = null)
    private val old = MatchItem("old", "basmati", StockUnit.KG, archived = false, mergedIntoUid = "rice")

    private fun context(
        reason: MatchReason = MatchReason.NEW_ENTRY,
        household: Boolean = true,
        refund: Boolean = false,
        notStock: Set<String> = emptySet(),
        aliases: Map<String, String> = emptyMap(),
    ) = MatchContext(listOf(rice, oats, old), aliases, notStock, household, refund, reason)

    private fun line(
        name: String,
        link: StockLink = none,
        tracked: Boolean = true,
        systemAdded: Boolean = false,
        unit: StockUnit? = null,
        saved: SavedLine? = null,
    ) = MatchLine(name, 1L, unit, link, systemAdded, tracked, saved)

    private fun one(line: MatchLine, context: MatchContext = context()) = StockMatching.match(listOf(line), context).single()

    private fun linked(uid: String, picked: Boolean = false, restores: Boolean = false) =
        LineMatch.Link(uid, picked, restores)

    @Test
    fun matchesByNameAliasAndMergedItem() {
        assertEquals(linked("rice"), one(line("Rice 1kg")))
        assertEquals(linked("rice"), one(line("Basmati")))
        assertEquals(linked("rice"), one(line("Sona"), context(aliases = mapOf("sona" to "rice"))))
    }

    @Test
    fun eachSkipRuleGivesNoLink() {
        assertEquals(LineMatch.NoLink, one(line("Rice"), context(household = false)))
        assertEquals(LineMatch.NoLink, one(line("Rice", tracked = false)))
        assertEquals(LineMatch.NoLink, one(line("12 kg")))
        assertEquals(LineMatch.NoLink, one(line("Rice", systemAdded = true)))
        assertEquals(LineMatch.NoLink, one(line("Rice"), context(refund = true)))
        assertEquals(LineMatch.NoLink, one(line("Rice"), context(notStock = setOf("rice"))))
    }

    @Test
    fun twoLinesWithOneNewNameShareOneItem() {
        val result = StockMatching.match(listOf(line("Salt"), line("salt 1 kg", unit = StockUnit.KG)), context())
        val expected = LineMatch.NewItem(0, "Salt", "salt", StockUnit.KG, 1L)
        assertEquals(listOf(expected, expected), result)
        assertEquals(StockUnit.PCS, (one(line("Soap")) as LineMatch.NewItem).unit)
    }

    @Test
    fun newItemNameIsCutTo80() {
        val made = one(line("a".repeat(100))) as LineMatch.NewItem
        assertEquals(80, made.name.length)
    }

    @Test
    fun newLinkToAnArchivedItemRestoresItExceptOnMoveAndUndo() {
        assertEquals(linked("oats", restores = true), one(line("Oats")))
        assertEquals(linked("oats", restores = true), one(line("Oats"), context(MatchReason.BILL_APPROVAL)))
        assertEquals(linked("oats"), one(line("Oats"), context(MatchReason.MOVE)))
        assertEquals(linked("oats"), one(line("Oats"), context(MatchReason.UNDO)))
        assertEquals(LineMatch.NoLink, one(line("Oats"), context(notStock = setOf("oats"))))
    }

    @Test
    fun keptLinksSurviveTheSwitchBeingOff() {
        val link = StockLink("oats", false)
        val saved = SavedLine("Oats", 1L, link)
        val off = context(MatchReason.EDIT, household = false)
        assertEquals(LineMatch.Keep(link), one(line("Oats", link, tracked = false, saved = saved), off))
        val notStock = StockLink(null, true)
        assertEquals(LineMatch.Keep(notStock), one(line("Rice", notStock), off))
    }

    @Test
    fun unpickedLinkOnANewEntryIsOnlyASuggestion() {
        val link = StockLink("rice", false)
        assertEquals(LineMatch.NoLink, one(line("Brand", link), context(household = false)))
        assertEquals(LineMatch.NoLink, one(line("Brand", link, tracked = false)))
        assertEquals(linked("rice"), one(line("Brand", link)))
    }

    @Test
    fun oldUnlinkedLineStaysUnlinkedUntilRenamed() {
        val saved = SavedLine("Rice", 1L, none)
        val edit = context(MatchReason.EDIT)
        assertEquals(LineMatch.Keep(none), one(line("Rice", saved = saved), edit))
        assertEquals(linked("rice"), one(line("Rice 2", saved = saved.copy(name = "Flour")), edit))
        assertEquals(linked("rice"), one(line("Rice", saved = saved.copy(categoryId = 2L)), edit))
        assertEquals(linked("rice"), one(line("Rice", saved = saved), context(MatchReason.UNDO)))
    }

    @Test
    fun changedNameDropsTheStoredUnpickedLink() {
        val link = StockLink("rice", false)
        val result = one(line("Oats", link, saved = SavedLine("Rice", 1L, link)), context(MatchReason.EDIT))
        assertEquals(linked("oats", restores = true), result)
    }

    @Test
    fun unknownItemClearsLinkAndMarkAndMatchesByName() {
        assertEquals(linked("rice"), one(line("Rice", StockLink("gone", true)), context(MatchReason.MOVE)))
    }

    @Test
    fun pickedItemIsKeptWhateverTheName() {
        assertEquals(linked("rice", picked = true), one(line("Brand", StockLink("rice", true), tracked = false)))
        assertEquals(linked("rice", picked = true), one(line("Brand", StockLink("old", true))))
    }

    @Test
    fun aBillEditAsksOnlyWhatWouldStartCounting() {
        val riceLink = StockLink("rice", false)
        val notStock = StockLink(null, true)
        val lines = listOf(
            line("Rice"),
            line("Salt"),
            line("Rice", saved = SavedLine("Rice", 1L, none, included = false)),
            line("Rice", saved = SavedLine("Rice", 1L, none)),
            line("Rice", riceLink, saved = SavedLine("Rice", 1L, riceLink)),
            line("Oats", riceLink, saved = SavedLine("Rice", 1L, riceLink)),
            line("Brand", StockLink("rice", true)),
            line("Soap", notStock),
            line("Soap", tracked = false),
        )
        val unticked = listOf(
            LineMatch.NoLink, LineMatch.NoLink, LineMatch.NoLink, LineMatch.Keep(none), LineMatch.Keep(riceLink),
            linked("oats", restores = true), linked("rice", picked = true), LineMatch.Keep(notStock), LineMatch.NoLink,
        )
        val edit = context(MatchReason.BILL_EDIT)

        assertEquals(BillEdit(unticked, setOf(0, 1, 2)), StockMatching.billEdit(lines, edit))
        assertEquals(unticked, StockMatching.match(lines, edit))
        val ticked = StockMatching.billEdit(lines, edit, setOf(1, 3))
        assertEquals(setOf(0, 1, 2), ticked.asked)
        assertEquals(LineMatch.NewItem(1, "Salt", "salt", StockUnit.PCS, 1L), ticked.decisions[1])
        assertEquals(LineMatch.Keep(none), ticked.decisions[3])
    }

    @Test
    fun aBillEditAsksAboutAHeldLinkAndAnUntickedLineDoesNotStartANewItem() {
        val link = StockLink("oats", false)
        val held = line("Oats", link, saved = SavedLine("Oats", 1L, link, included = false))
        val edit = context(MatchReason.BILL_EDIT)
        assertEquals(BillEdit(listOf(LineMatch.NoLink), setOf(0)), StockMatching.billEdit(listOf(held), edit))
        assertEquals(
            listOf(linked("oats", restores = true)),
            StockMatching.billEdit(listOf(held), edit, setOf(0)).decisions,
        )
        val off = context(MatchReason.BILL_EDIT, household = false)
        assertEquals(BillEdit(listOf(LineMatch.NoLink), emptySet()), StockMatching.billEdit(listOf(held), off, setOf(0)))
        assertEquals(
            listOf(LineMatch.NoLink, LineMatch.NewItem(1, "salt", "salt", StockUnit.PCS, 1L)),
            StockMatching.billEdit(listOf(line("Salt"), line("salt")), edit, setOf(1)).decisions,
        )
    }

    @Test
    fun aLinkedLineWhoseExpenseIsGoneIsAskedAbout() {
        val link = StockLink("rice", false)
        val saved = SavedLine("Rice", 1L, link, hasExpense = false)
        assertFalse(saved.counted)
        val lines = listOf(line("Rice", link, saved = saved))
        val edit = context(MatchReason.BILL_EDIT)

        assertEquals(BillEdit(listOf(LineMatch.NoLink), setOf(0)), StockMatching.billEdit(lines, edit))
        assertEquals(listOf(linked("rice")), StockMatching.billEdit(lines, edit, setOf(0)).decisions)
    }

    @Test
    fun aPurchaseACountCoversIsNotAsked() {
        val counted = LocalDateTime.of(2026, 12, 5, 10, 0)
        fun asked(at: LocalDateTime, items: List<MatchItem>) = StockMatching.billEdit(
            listOf(line("Rice")),
            context(MatchReason.BILL_EDIT).copy(items = items, purchaseAt = at),
        ).asked
        val own = listOf(rice.copy(lastCountAt = counted.plusSeconds(20)))
        val merged = listOf(rice, old.copy(lastCountAt = counted))

        for (items in listOf(own, merged)) {
            assertEquals(emptySet<Int>(), asked(counted.minusDays(1), items))
            assertEquals(emptySet<Int>(), asked(counted.plusSeconds(40), items))
            assertEquals(setOf(0), asked(counted.plusMinutes(1), items))
        }
    }

    @Test
    fun trackingFollowsTheMainGroupUnlessSet() {
        fun category(id: Long, parent: Long?, track: Boolean?) =
            Category(id, "c$id", CategoryKind.EXPENSE, "misc", 0, parentId = parent, trackStock = track)
        val all = listOf(category(1, null, true), category(2, 1, null), category(3, 1, false), category(4, null, null))
            .associateBy { it.id }
        assertTrue(StockMatching.isTracked(2, all))
        assertFalse(StockMatching.isTracked(3, all))
        assertFalse(StockMatching.isTracked(4, all))
        assertFalse(StockMatching.isTracked(null, all))
    }
}
