package com.homebudget.app.domain.category

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategorySearchTest {
    private val expense = CategoryKind.EXPENSE

    private fun cat(
        id: Long,
        name: String,
        parent: Long? = null,
        sort: Int = 0,
        active: Boolean = true,
        kind: CategoryKind = expense,
    ) = Category(id = id, name = name, kind = kind, iconKey = "i", colorArgb = 0, sortOrder = sort, active = active, parentId = parent)

    private fun names(list: List<Category>) = list.map { it.name }

    @Test
    fun normalizeHandlesWidthCaseAndSpaces() {
        assertEquals("food", CategorySearch.normalize("Ｆｏｏｄ"))
        assertEquals("a b c", CategorySearch.normalize("  A \t B\n  C "))
        assertEquals("", CategorySearch.normalize("   "))
    }

    @Test
    fun blankQueryGivesNothing() {
        assertTrue(CategorySearch.search("  ", listOf(cat(1, "Food")), expense, emptyMap()).isEmpty())
    }

    @Test
    fun tiersPrefixThenWordStartThenSubstringThenMainGroup() {
        val all = listOf(
            cat(1, "Eating out", sort = 1),
            cat(2, "Takeaway eat", sort = 2),
            cat(3, "Repeat", sort = 3),
            cat(4, "Eat"),
            cat(5, "Lunch", parent = 4),
        )
        val hits = CategorySearch.search("eat", all, expense, emptyMap())
        // "Eat" (prefix, sort 0) and "Eating out" (prefix) come first; word start; substring; via main group.
        assertEquals(listOf("Eat", "Eating out", "Takeaway eat", "Repeat", "Lunch"), hits.map { it.category.name })
        assertEquals("Eat › Lunch", hits.last().label)
        assertEquals("Eat", hits.first().label)
    }

    @Test
    fun recencyOrdersWithinTierUnusedLast() {
        val all = listOf(cat(1, "Fuel A", sort = 1), cat(2, "Fuel B", sort = 2), cat(3, "Fuel C", sort = 3))
        val usage = mapOf(3L to CategoryUsage(100, 1), 2L to CategoryUsage(200, 1))
        val hits = CategorySearch.search("fuel", all, expense, usage)
        assertEquals(listOf("Fuel B", "Fuel C", "Fuel A"), hits.map { it.category.name })
    }

    @Test
    fun matchesViaMainGroupName() {
        val all = listOf(cat(1, "Transport"), cat(2, "Bus", parent = 1))
        val hits = CategorySearch.search("trans", all, expense, emptyMap())
        assertEquals(listOf("Transport", "Bus"), hits.map { it.category.name })
        assertEquals("Transport › Bus", hits[1].label)
    }

    @Test
    fun filtersInactiveOtherKindAndInactiveParent() {
        val all = listOf(
            cat(1, "Main"),
            cat(2, "Main off", active = false),
            cat(3, "Main income", kind = CategoryKind.INCOME),
            cat(4, "Main kid", parent = 2),
            cat(5, "Main kid off", parent = 1, active = false),
            cat(6, "Main ok", parent = 1),
        )
        assertEquals(listOf("Main", "Main ok"), names(CategorySearch.candidates(all, expense)))
        assertEquals(listOf("Main", "Main ok"), CategorySearch.search("main", all, expense, emptyMap()).map { it.category.name })
    }

    @Test
    fun hasExactMatchIgnoresCaseAndWidth() {
        val all = listOf(cat(1, "Food"), cat(2, "Old", active = false))
        assertTrue(CategorySearch.hasExactMatch("  FOOD ", all, expense))
        assertFalse(CategorySearch.hasExactMatch("Foo", all, expense))
        assertFalse(CategorySearch.hasExactMatch("Old", all, expense))
    }

    @Test
    fun similarExistingRules() {
        val all = listOf(cat(1, "Fuel", sort = 1), cat(2, "Bus", sort = 2), cat(3, "Gas", sort = 3), cat(4, "Coffee", sort = 4))
        assertEquals("Fuel", CategorySearch.similarExisting("fuel", all, expense)?.name)
        assertEquals("Fuel", CategorySearch.similarExisting("Fuels", all, expense)?.name)
        assertEquals("Bus", CategorySearch.similarExisting("Buses", all, expense)?.name)
        assertEquals("Coffee", CategorySearch.similarExisting("Cofee", all, expense)?.name)
        assertNull(CategorySearch.similarExisting("Gym", all, expense))
        assertNull(CategorySearch.similarExisting("Gap", all, expense)) // distance 1 but under 4 letters
        assertNull(CategorySearch.similarExisting("Tea", all, expense))
    }

    @Test
    fun similarExistingPrefersExactOverEarlierSimilar() {
        val all = listOf(cat(1, "Fuels", sort = 1), cat(2, "Fuel", sort = 2))
        assertEquals("Fuel", CategorySearch.similarExisting("Fuel", all, expense)?.name)
    }

    @Test
    fun recentOrderSkipsUnusedAndBreaksTies() {
        val all = listOf(cat(1, "A", sort = 1), cat(2, "B", sort = 2), cat(3, "C", sort = 3), cat(4, "D", sort = 4))
        val usage = mapOf(
            1L to CategoryUsage(50, 1),
            2L to CategoryUsage(50, 5),
            3L to CategoryUsage(90, 1),
        )
        assertEquals(listOf("C", "B", "A"), names(CategorySearch.recentOrder(all, expense, usage)))
        // Equal time and uses fall back to default order.
        val tie = mapOf(1L to CategoryUsage(5, 2), 2L to CategoryUsage(5, 2))
        assertEquals(listOf("A", "B"), names(CategorySearch.recentOrder(all, expense, tie)))
    }

    @Test
    fun defaultOrderPutsGroupsUnderMainAndDropsOrphans() {
        val all = listOf(
            cat(10, "Z main", sort = 2),
            cat(11, "A main", sort = 1),
            cat(12, "Z child 2", parent = 10, sort = 2),
            cat(13, "Z child 1", parent = 10, sort = 1),
            cat(14, "A child", parent = 11),
            cat(15, "Orphan", parent = 99),
        )
        assertEquals(
            listOf("A main", "A child", "Z main", "Z child 1", "Z child 2"),
            names(CategorySearch.defaultOrder(all, expense)),
        )
    }
}
