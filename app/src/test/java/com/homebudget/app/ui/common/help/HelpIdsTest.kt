package com.homebudget.app.ui.common.help

import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpIdsTest {
    private val expected = mapOf(
        "expense.refund" to HelpCategory.FINANCIAL_CONCEPTS,
        "payment.full_outstanding" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.include_in_total" to HelpCategory.FIELDS,
        "card.balance_date" to HelpCategory.FIELDS,
        "card.statement_day" to HelpCategory.FIELDS,
        "card.due_after" to HelpCategory.FIELDS,
        "repeating.amount_mode" to HelpCategory.FIELDS,
        "repeating.bill_date" to HelpCategory.FIELDS,
        "repeating.when_due" to HelpCategory.PROCESSES,
        "calendar.status" to HelpCategory.STATUSES,
        "settings.private_mode" to HelpCategory.PRIVACY,
        "accounts.credit_card" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.record_payment" to HelpCategory.FINANCIAL_CONCEPTS,
        "transactions.move_private_shared" to HelpCategory.PRIVACY,
        "repeating.ask_or_auto" to HelpCategory.PROCESSES,
        "repeating.calendar" to HelpCategory.PROCESSES,
        "settings.backup_and_data" to HelpCategory.PROCESSES,
        "settings.core_help" to HelpCategory.FIELDS,
    )

    @Test
    fun theIdsAndTheirCategoriesAreExact() {
        assertEquals(expected, HelpIds.categories)
        assertEquals(18, HelpIds.all.size)
        assertEquals(HelpIds.all.size, HelpIds.all.toSet().size)
    }

    @Test
    fun everyIdHasOneCategoryAndResourceNames() {
        HelpIds.all.forEach { id ->
            assertNotNull(id, HelpIds.categoryOf(id))
            val base = "help_" + id.replace('.', '_')
            assertEquals(base + "_title", HelpIds.titleResourceName(id))
            assertEquals(base + "_text", HelpIds.textResourceName(id))
        }
    }

    @Test
    fun everyIdHasStringResources() {
        assertEquals(HelpIds.all.toSet(), HelpTopics.ids)
        HelpIds.all.forEach { assertNotNull(it, HelpTopics.find(it)) }
    }

    @Test
    fun idsStringResourcesAndMenuTopicsAreTheSameSet() {
        assertEquals(HelpIds.categories.keys, HelpTopics.ids)
        assertEquals(HelpIds.all.toSet(), HelpMenu.root.allTopicIds().toSet())
        assertEquals(HelpIds.all.size, HelpMenu.root.allTopicIds().size)
    }

    @Test
    fun everyCategoryHasAtLeastOneTopic() {
        HelpCategory.entries.forEach { c -> assertTrue(c.name, HelpIds.categories.values.any { it == c }) }
    }

    @Test
    fun unknownIdResolvesToNull() {
        assertNull(HelpIds.categoryOf("nope.nothing"))
        assertNull(HelpIds.categoryOf(""))
        assertNull(HelpTopics.find("nope.nothing"))
    }
}
