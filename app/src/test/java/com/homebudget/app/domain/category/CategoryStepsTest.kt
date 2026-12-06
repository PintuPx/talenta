package com.homebudget.app.domain.category

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryStepsTest {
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

    private val all = listOf(
        cat(1, "Zeta", sort = 1),
        cat(2, "Alpha", sort = 0),
        cat(3, "Alpha two", sort = 0),
        cat(4, "Zeta b", parent = 1, sort = 1),
        cat(5, "Zeta a", parent = 1, sort = 0),
        cat(6, "Alpha only", parent = 2),
    )

    @Test
    fun mainsFollowRearrangeOrderThenId() {
        assertEquals(listOf("Alpha", "Alpha two", "Zeta"), names(CategorySteps(all).mains))
    }

    @Test
    fun groupsFollowRearrangeOrder() {
        assertEquals(listOf("Zeta a", "Zeta b"), names(CategorySteps(all).groups(1)))
        assertTrue(CategorySteps(all).groups(3).isEmpty())
    }

    @Test
    fun hasGroupsOnlyForMainsWithGroups() {
        val s = CategorySteps(all)
        assertTrue(s.hasGroups(1))
        assertFalse(s.hasGroups(3))
    }

    @Test
    fun initialOpenMainIsTheParentOfASelectedGroup() {
        val s = CategorySteps(all)
        assertEquals(1L, s.initialOpenMain(4))
        assertNull(s.initialOpenMain(1))
        assertNull(s.initialOpenMain(null))
        assertNull(s.initialOpenMain(999))
    }

    @Test
    fun forKindKeepsActiveCategoriesOfThatKindInDefaultOrder() {
        val mixed = all + listOf(
            cat(7, "Income main", kind = CategoryKind.INCOME),
            cat(8, "Off", active = false),
            cat(9, "Child of off", parent = 8),
            cat(10, "Zeta off", parent = 1, active = false),
        )
        val s = CategorySteps.forKind(mixed, expense)
        assertEquals(listOf("Alpha", "Alpha two", "Zeta"), names(s.mains))
        assertEquals(listOf("Zeta a", "Zeta b"), names(s.groups(1)))
        assertTrue(s.groups(8).isEmpty())
        val flat = names(s.mains.flatMap { listOf(it) + s.groups(it.id) })
        assertEquals(names(CategorySearch.defaultOrder(mixed, expense)), flat)
    }
}
