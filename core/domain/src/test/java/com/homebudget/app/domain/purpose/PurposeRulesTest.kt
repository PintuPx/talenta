package com.homebudget.app.domain.purpose

import com.homebudget.app.domain.model.Purpose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PurposeRulesTest {

    private val trip = Purpose(id = 1, name = "Munnar Trip")
    private val repairs = Purpose(id = 2, name = "House repairs", active = false)
    private val all = listOf(trip, repairs)

    @Test
    fun `a name is trimmed and inner spaces are collapsed`() {
        assertEquals("munnar TRIP", PurposeRules.normalize(" munnar  TRIP "))
    }

    @Test
    fun `names are the same whatever the spaces and case`() {
        assertTrue(PurposeRules.sameName(" munnar  TRIP", "Munnar Trip"))
        assertFalse(PurposeRules.sameName("MunnarTrip", "Munnar Trip"))
    }

    @Test
    fun `an equal name is found, inactive ones too, but not the renamed one itself`() {
        assertEquals(trip, PurposeRules.findSame(all, " munnar  TRIP"))
        assertEquals(repairs, PurposeRules.findSame(all, "HOUSE REPAIRS"))
        assertNull(PurposeRules.findSame(all, "munnar trip", exceptId = 1))
        assertNull(PurposeRules.findSame(all, "Goa Trip"))
    }

    @Test
    fun `search matches part of the name and keeps the order`() {
        assertEquals(listOf(trip), PurposeRules.search(all, "  TRIP "))
        assertEquals(listOf(repairs), PurposeRules.search(all, "house  rep"))
        assertEquals(all, PurposeRules.search(all, "   "))
        assertTrue(PurposeRules.search(all, "wedding").isEmpty())
    }

    @Test
    fun `a name has 1 to 60 characters`() {
        assertNull(PurposeRules.nameProblem("x".repeat(60)))
        assertNotNull(PurposeRules.nameProblem("x".repeat(61)))
        assertNotNull(PurposeRules.nameProblem("   "))
    }
}
