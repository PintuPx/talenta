package com.homebudget.app.domain.help

import org.junit.Assert.assertEquals
import org.junit.Test

/** Searching the Help topics by title and text (made-up topics). */
class HelpSearchTest {
    private val refunds = HelpEntry("expense.refund", "Refunds", "Money returned for a purchase.", order = 0)
    private val payCard = HelpEntry("accounts.pay_card", "Pay a credit card", "Tap Record payment on the card.", order = 1)
    private val purpose = HelpEntry("expense.purpose", "Purpose of an expense", "A refund can have a purpose too.", order = 2)
    private val recordRefund = HelpEntry("expense.record_refund", "Record a refund", "Turn on\nThis is a refund.", order = 3)
    private val balance = HelpEntry("accounts.balance", "Account balance", "Payments and refunds change it.", order = 4)
    private val all = listOf(refunds, payCard, purpose, recordRefund, balance)

    private fun find(query: String, entries: List<HelpEntry> = all) = HelpSearch.search(query, entries)

    @Test
    fun anEmptyOrBlankQueryFindsNothing() {
        assertEquals(emptyList<String>(), find(""))
        assertEquals(emptyList<String>(), find("   "))
        assertEquals(emptyList<String>(), find("\n\t"))
    }

    @Test
    fun titleMatchesComeFirstAndEachPartIsInMenuOrder() {
        assertEquals(
            listOf("expense.refund", "expense.record_refund", "expense.purpose", "accounts.balance"),
            find("refund"),
        )
    }

    @Test
    fun theOrderComesFromTheMenuNotFromTheList() {
        assertEquals(find("refund"), find("refund", all.reversed()))
    }

    @Test
    fun capitalsAndExtraSpacesMakeNoDifference() {
        assertEquals(listOf("accounts.pay_card"), find("PAY card"))
        assertEquals(find("PAY card"), find("  card   pay "))
        assertEquals(listOf("expense.refund"), find("Refunds").take(1))
    }

    @Test
    fun aWordIsFoundInsideALongerWord() {
        // "pay" is in the title of one topic and in "Payments" of another.
        assertEquals(listOf("accounts.pay_card", "accounts.balance"), find("pay"))
        assertEquals(listOf("expense.purpose"), find("urpos"))
    }

    @Test
    fun everyWordMustBeFound() {
        assertEquals(emptyList<String>(), find("refund zzz"))
        assertEquals(emptyList<String>(), find("zzz"))
    }

    @Test
    fun oneWordMayBeInTheTitleAndAnotherInTheText() {
        assertEquals(listOf("expense.refund"), find("refunds purchase"))
    }

    @Test
    fun aTopicFoundOnlyByItsTextIsListed() {
        assertEquals(listOf("accounts.pay_card"), find("tap"))
    }

    @Test
    fun aLineBreakInTheTextSeparatesWords() {
        assertEquals(listOf("expense.record_refund"), find("turn on this"))
    }

    @Test
    fun fullWidthLettersMatchNormalOnes() {
        assertEquals(find("card"), find("\uFF43\uFF41\uFF52\uFF44"))
    }

    @Test
    fun aTopicIsListedOnce() {
        val twice = listOf(refunds, refunds.copy(order = 9))
        assertEquals(listOf("expense.refund"), find("refund", twice))
    }
}
