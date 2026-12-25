package com.homebudget.app.domain.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpMenuTest {
    private val accounts = listOf("settings", "settings.financial_setup", "accounts")

    @Test
    fun theFirstLevelHasTheNamesOfTheTabs() {
        assertEquals(listOf("Dashboard", "Transactions", "Reports", "Household", "Settings"), HelpMenu.full.children.map { it.title })
    }

    @Test
    fun everyNodeIdIsUnique() {
        val ids = HelpMenu.full.allNodeIds()
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun everyTopicIsInExactlyOneNode() {
        val ids = HelpMenu.full.allTopicIds()
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids, HelpMenu.root.allTopicIds())
    }

    @Test
    fun topLevelFollowsTheMainMenuAndEmptyGroupsAreLeftOut() {
        assertEquals(
            listOf("home", "transactions", "reports", "household", "settings"),
            HelpMenu.full.children.map { it.id },
        )
        assertEquals(listOf("transactions", "reports", "household", "settings"), HelpMenu.root.children.map { it.id })
    }

    @Test
    fun settingsSectionsFollowTheSettingsScreenOrder() {
        val settings = HelpMenu.full.child("settings")!!
        assertEquals(
            listOf("Financial setup", "Household management", "Financial operations and data", "Preferences and security", "Help and information"),
            settings.children.map { it.title },
        )
        assertEquals(
            listOf("Financial setup", "Financial operations and data", "Preferences and security", "Help and information"),
            HelpMenu.root.child("settings")!!.children.map { it.title },
        )
        assertEquals(
            listOf("Repeating transactions", "Backup and data"),
            HelpMenu.resolve(listOf("settings", "settings.operations"))!!.children.map { it.title },
        )
    }

    @Test
    fun noShownGroupIsEmpty() {
        fun check(node: HelpNode) {
            assertFalse(node.id, node.isEmpty)
            node.children.forEach(::check)
        }
        HelpMenu.root.children.forEach(::check)
        assertTrue(HelpMenu.full.child("home")!!.isEmpty)
    }

    @Test
    fun prunedKeepsOrderAndDropsOnlyEmptyBranches() {
        val tree = HelpNode(
            "r", "R",
            children = listOf(
                HelpNode("a", "A", children = listOf(HelpNode("a1", "A1"))),
                HelpNode("b", "B", children = listOf(HelpNode("b1", "B1", topicIds = listOf("t1")), HelpNode("b2", "B2"))),
                HelpNode("c", "C", topicIds = listOf("t2")),
            ),
        ).pruned()
        assertEquals(listOf("b", "c"), tree.children.map { it.id })
        assertEquals(listOf("b1"), tree.child("b")!!.children.map { it.id })
    }

    @Test
    fun resolveFollowsAPathAndRejectsAnUnknownOne() {
        assertEquals("Accounts", HelpMenu.resolve(accounts)!!.title)
        assertNull("Accounts is no longer on the first level", HelpMenu.resolve(listOf("accounts")))
        assertEquals(HelpMenu.root, HelpMenu.resolve(emptyList()))
        assertNull(HelpMenu.resolve(listOf("home")))
        assertNull(HelpMenu.resolve(listOf("nope")))
        assertNotNull(HelpMenu.resolve(listOf("settings", "settings.help")))
    }

    @Test
    fun shoppingAndStockTopicsAreInTheHouseholdGroup() {
        val household = HelpMenu.resolve(listOf("household"))!!
        assertEquals("Household", household.title)
        assertEquals(
            listOf(
                "shopping.priority",
                "shopping.buy_by",
                "stock.recorded_and_estimated",
                "stock.check_quantity",
                "stock.forecast_limits",
                "stock.not_in_stock",
            ),
            household.topicIds,
        )
    }

    @Test
    fun theStepByStepArticlesComeFirstInTheirGroups() {
        assertEquals(
            listOf(
                "expense.record",
                "expense.edit",
                "expense.check",
                "expense.record_refund",
                "transactions.record_transfer",
                "transactions.which_type",
            ),
            HelpMenu.resolve(listOf("transactions"))!!.topicIds.take(6),
        )
        assertEquals(
            listOf(
                "accounts.set_up",
                "accounts.create",
                "accounts.edit",
                "accounts.balance",
                "accounts.pay_card",
            ),
            HelpMenu.resolve(accounts)!!.topicIds.take(5),
        )
    }

    @Test
    fun placeOfNamesTheGroupsAboveATopic() {
        assertEquals(listOf("Transactions"), HelpMenu.placeOf("expense.record"))
        assertEquals(listOf("Settings", "Financial setup", "Accounts"), HelpMenu.placeOf("accounts.pay_card"))
        assertEquals(emptyList<String>(), HelpMenu.placeOf("nope.nothing"))
        HelpMenu.root.allTopicIds().forEach { assertTrue(it, HelpMenu.placeOf(it).isNotEmpty()) }
    }

    @Test
    fun paymentMethodAndPurposeTopicsAreInTheirGroups() {
        assertEquals(
            listOf(
                "expense.pay_with_upi",
                "expense.pay_with_amazon_pay",
                "expense.wrong_default_account",
                "expense.method_unavailable",
                "expense.purpose",
            ),
            HelpMenu.resolve(listOf("transactions"))!!.topicIds.takeLast(5),
        )
        assertEquals(
            listOf("reports.payment_methods", "reports.payment_method_missing", "reports.purpose_page"),
            HelpMenu.resolve(listOf("reports"))!!.topicIds,
        )
        assertEquals(
            listOf(
                "payment_methods.about",
                "payment_methods.create",
                "payment_methods.link_accounts",
                "payment_methods.default_account",
                "payment_methods.edit_deactivate",
                "payment_methods.no_balance",
            ),
            HelpMenu.resolve(accounts)!!.topicIds.takeLast(6),
        )
    }
}
