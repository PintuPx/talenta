package com.homebudget.app.ui.common.help

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The step-by-step articles of the Help list. */
@RunWith(AndroidJUnit4::class)
class HelpArticlesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val titles = mapOf(
        HelpIds.EXPENSE_RECORD to "Record an expense",
        HelpIds.EXPENSE_EDIT to "Edit an expense",
        HelpIds.EXPENSE_CHECK to "Check a saved expense",
        HelpIds.EXPENSE_RECORD_REFUND to "Record a refund",
        HelpIds.TRANSACTIONS_RECORD_TRANSFER to "Record a transfer",
        HelpIds.TRANSACTIONS_WHICH_TYPE to "Expense, transfer or card payment?",
        HelpIds.ACCOUNTS_SET_UP to "Set up accounts and payment methods",
        HelpIds.ACCOUNTS_CREATE to "Create an account",
        HelpIds.ACCOUNTS_EDIT to "Edit an account",
        HelpIds.ACCOUNTS_BALANCE to "How an account balance is worked out",
        HelpIds.ACCOUNTS_PAY_CARD to "Pay a credit card",
    )

    private fun textOf(id: String) = context.getString(HelpTopics.find(id)!!.text)

    @Test
    fun everyArticleHasItsTitleAndAText() {
        titles.forEach { (id, title) ->
            assertEquals(title, context.getString(HelpTopics.find(id)!!.title))
            assertTrue(id, textOf(id).length > 100)
        }
    }

    @Test
    fun stepsAreNumberedWithoutAGap() {
        titles.keys.forEach { id ->
            val numbers = textOf(id).lines().mapNotNull { Regex("^(\\d+)\\. ").find(it)?.groupValues?.get(1)?.toInt() }
            assertEquals(id, (1..numbers.size).toList(), numbers)
        }
        // The two that explain an idea have no steps.
        val withoutSteps = titles.keys.filter { id -> textOf(id).lines().none { it.startsWith("1. ") } }
        assertEquals(listOf(HelpIds.TRANSACTIONS_WHICH_TYPE, HelpIds.ACCOUNTS_BALANCE), withoutSteps)
    }

    @Test
    fun everyTopicNamedAfterSeeExists() {
        val known = HelpIds.all.map { context.getString(HelpTopics.find(it)!!.title) }.toSet()
        val named = titles.keys.flatMap { id -> Regex("\\bSee ([^.]+)\\.").findAll(textOf(id)).map { it.groupValues[1] } }
        assertTrue(named.isNotEmpty())
        named.forEach { assertTrue(it, it in known) }
    }

    @Test
    fun theRefundArticleSaysThereIsNoLink() {
        assertTrue(textOf(HelpIds.EXPENSE_RECORD_REFUND).contains("The refund isn't linked to the original expense"))
    }

    /** Accounts opens with its sections: a text that says to tap an account names the section first. */
    @Test
    fun theWayToAnAccountGoesThroughItsSection() {
        HelpIds.all.forEach { assertFalse(it, Regex("Financial setup, Accounts, tap (the|an|its|your) ").containsMatchIn(textOf(it))) }
        listOf(
            HelpIds.PAYMENT_METHODS_ABOUT, HelpIds.PAYMENT_METHODS_CREATE,
            HelpIds.PAYMENT_METHODS_LINK_ACCOUNTS, HelpIds.PAYMENT_METHODS_DEFAULT_ACCOUNT,
            HelpIds.PAYMENT_METHODS_EDIT_DEACTIVATE, HelpIds.EXPENSE_METHOD_UNAVAILABLE,
        ).forEach { assertTrue(it, textOf(it).contains("Financial setup, Accounts, open the section with ")) }
        listOf(HelpIds.EXPENSE_PAY_WITH_UPI, HelpIds.ACCOUNTS_SET_UP).forEach { assertTrue(it, textOf(it).contains("open Bank Accounts")) }
    }

    @Test
    fun articlesUseTheNamesOfTheMenu() {
        titles.keys.map(::textOf).forEach { text ->
            listOf("%", "[", "TODO", "Accounts tab", "Home").forEach { assertFalse("$it in: $text", text.contains(it)) }
        }
        listOf(HelpIds.ACCOUNTS_SET_UP, HelpIds.ACCOUNTS_CREATE, HelpIds.ACCOUNTS_EDIT, HelpIds.ACCOUNTS_PAY_CARD).forEach {
            assertTrue(it, textOf(it).contains("Open Settings, Financial setup, Accounts"))
        }
    }
}
