package com.homebudget.app.domain.category

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The label rule: the group name is the main label, its main group the caption. */
class CategoryNamesTest {
    private val main = Category(1, "Household maintenance", CategoryKind.EXPENSE, "home", 0xFF336699)
    private val group = Category(2, "Electrical supplies", CategoryKind.EXPENSE, "home", 0xFF336699, parentId = 1)
    private val byId = listOf(main, group).associateBy { it.id }

    @Test
    fun aGroupIsNamedByItselfWithItsMainGroupUnderIt() {
        val names = categoryNames(group, byId)
        assertEquals("Electrical supplies", names.name)
        assertEquals("Household maintenance", names.main)
        assertEquals("Electrical supplies, in Household maintenance", names.spoken)
        assertEquals(names, categoryNames(group, listOf(main, group)))
    }

    @Test
    fun aMainGroupShowsJustItsName() {
        val names = categoryNames(main, byId)
        assertEquals("Household maintenance", names.name)
        assertNull(names.main)
        assertEquals("Household maintenance", names.spoken)
    }

    @Test
    fun aGroupWhoseMainGroupIsUnknownShowsJustItsName() {
        assertNull(categoryNames(group, emptyMap()).main)
    }
}
