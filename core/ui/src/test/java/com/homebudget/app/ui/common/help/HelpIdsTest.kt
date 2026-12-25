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
        "card.statement_amount" to HelpCategory.FINANCIAL_CONCEPTS,
        "card.paid_so_far" to HelpCategory.FINANCIAL_CONCEPTS,
        "card.left_to_pay" to HelpCategory.FINANCIAL_CONCEPTS,
        "card.cycle_spending" to HelpCategory.FINANCIAL_CONCEPTS,
        "payment.payment_type" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.include_in_total" to HelpCategory.FIELDS,
        "card.balance_date" to HelpCategory.FIELDS,
        "card.statement_day" to HelpCategory.FIELDS,
        "card.due_after" to HelpCategory.FIELDS,
        "repeating.amount_mode" to HelpCategory.FIELDS,
        "repeating.bill_date" to HelpCategory.FIELDS,
        "repeating.when_due" to HelpCategory.PROCESSES,
        "repeating.remind_me" to HelpCategory.FIELDS,
        "repeating.snooze" to HelpCategory.PROCESSES,
        "repeating.notifications_off" to HelpCategory.PRIVACY,
        "calendar.status" to HelpCategory.STATUSES,
        "settings.private_mode" to HelpCategory.PRIVACY,
        "accounts.credit_card" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.record_payment" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.gift_reloadable" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.reload" to HelpCategory.PROCESSES,
        "accounts.vouchers" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.reward_points" to HelpCategory.FINANCIAL_CONCEPTS,
        "transactions.move_private_shared" to HelpCategory.PRIVACY,
        "transactions.edit_approved_bill" to HelpCategory.PROCESSES,
        "repeating.ask_or_auto" to HelpCategory.PROCESSES,
        "repeating.calendar" to HelpCategory.PROCESSES,
        "settings.backup_and_data" to HelpCategory.PROCESSES,
        "settings.core_help" to HelpCategory.FIELDS,
        "payment_methods.about" to HelpCategory.FINANCIAL_CONCEPTS,
        "payment_methods.create" to HelpCategory.PROCESSES,
        "payment_methods.link_accounts" to HelpCategory.PROCESSES,
        "payment_methods.default_account" to HelpCategory.FIELDS,
        "payment_methods.edit_deactivate" to HelpCategory.PROCESSES,
        "payment_methods.no_balance" to HelpCategory.FINANCIAL_CONCEPTS,
        "expense.pay_with_upi" to HelpCategory.PROCESSES,
        "expense.pay_with_amazon_pay" to HelpCategory.PROCESSES,
        "expense.wrong_default_account" to HelpCategory.PROCESSES,
        "expense.method_unavailable" to HelpCategory.PROCESSES,
        "expense.purpose" to HelpCategory.FIELDS,
        "reports.payment_methods" to HelpCategory.PROCESSES,
        "reports.payment_method_missing" to HelpCategory.PROCESSES,
        "reports.purpose_page" to HelpCategory.PROCESSES,
        "shopping.priority" to HelpCategory.FIELDS,
        "shopping.buy_by" to HelpCategory.FIELDS,
        "stock.recorded_and_estimated" to HelpCategory.STATUSES,
        "stock.check_quantity" to HelpCategory.STATUSES,
        "stock.forecast_limits" to HelpCategory.PROCESSES,
        "stock.not_in_stock" to HelpCategory.STATUSES,
        "expense.record" to HelpCategory.PROCESSES,
        "expense.edit" to HelpCategory.PROCESSES,
        "expense.check" to HelpCategory.PROCESSES,
        "expense.record_refund" to HelpCategory.PROCESSES,
        "transactions.record_transfer" to HelpCategory.PROCESSES,
        "transactions.which_type" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.set_up" to HelpCategory.PROCESSES,
        "accounts.create" to HelpCategory.PROCESSES,
        "accounts.edit" to HelpCategory.PROCESSES,
        "accounts.balance" to HelpCategory.FINANCIAL_CONCEPTS,
        "accounts.pay_card" to HelpCategory.PROCESSES,
    )

    @Test
    fun theIdsAndTheirCategoriesAreExact() {
        assertEquals(expected, HelpIds.categories)
        assertEquals(61, HelpIds.all.size)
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
