package com.homebudget.app.domain.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpSelectionTest {
    private val all = HelpCategory.entries.toSet()

    @Test
    fun enumOrderAndWording() {
        assertEquals(
            listOf("Financial concepts", "Statuses and indicators", "Processes and workflows", "Fields and options", "Privacy and permissions"),
            HelpCategory.entries.map { it.displayName },
        )
        assertEquals("Balances, refunds, transfers, credit cards and financial calculations.", HelpCategory.FINANCIAL_CONCEPTS.description)
        assertEquals("Forecast, Open, Overdue, Paused and other status labels.", HelpCategory.STATUSES.description)
        assertEquals("Month close, recurring entries, approvals and backup/restore steps.", HelpCategory.PROCESSES.description)
        assertEquals("What a field or setting means, such as Include in total or Balance date.", HelpCategory.FIELDS.description)
        assertEquals("Private mode, sharing, roles, access and data visibility.", HelpCategory.PRIVACY.description)
    }

    @Test
    fun countFromZeroToFive() {
        for (n in 0..5) assertEquals(n, HelpSelection.count(HelpCategory.entries.take(n).toSet()))
    }

    @Test
    fun masterState() {
        assertEquals(HelpMasterState.NONE, HelpSelection.masterState(emptySet()))
        for (n in 1..4) assertEquals(HelpMasterState.SOME, HelpSelection.masterState(HelpCategory.entries.take(n).toSet()))
        assertEquals(HelpMasterState.ALL, HelpSelection.masterState(all))
    }

    @Test
    fun summaryIsInEnumOrder() {
        assertEquals("No categories selected", HelpSelection.summary(emptySet()))
        assertEquals("Fields and options", HelpSelection.summary(setOf(HelpCategory.FIELDS)))
        assertEquals(
            "Financial concepts, Privacy and permissions",
            HelpSelection.summary(setOf(HelpCategory.PRIVACY, HelpCategory.FINANCIAL_CONCEPTS)),
        )
        assertEquals("All categories enabled", HelpSelection.summary(all))
    }

    @Test
    fun toggleFlipsOnlyThatCategory() {
        val one = HelpSelection.toggle(all, HelpCategory.STATUSES)
        assertFalse(HelpCategory.STATUSES in one)
        assertEquals(4, one.size)
        assertEquals(all, HelpSelection.toggle(one, HelpCategory.STATUSES))
        assertTrue(HelpSelection.toggle(emptySet(), HelpCategory.PRIVACY) == setOf(HelpCategory.PRIVACY))
    }

    @Test
    fun toggleAllClearsAtFiveOtherwiseSelectsAll() {
        assertEquals(emptySet<HelpCategory>(), HelpSelection.toggleAll(all))
        assertEquals(all, HelpSelection.toggleAll(emptySet()))
        for (n in 1..4) assertEquals(all, HelpSelection.toggleAll(HelpCategory.entries.take(n).toSet()))
    }
}
