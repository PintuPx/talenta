package com.homebudget.app.ui.accounts

import com.homebudget.app.domain.model.AccountType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTypeChoicesTest {

    private val hidden = listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)

    @Test
    fun giftAndReloadableCardsAreNotOffered() {
        // What the card screen lists, and the account editor for an ordinary account.
        for (current in AccountType.entries - hidden.toSet()) {
            val choices = accountTypeChoices(current)
            hidden.forEach { assertFalse("$it offered for $current", it in choices) }
            assertTrue(current in choices)
        }
    }

    @Test
    fun anAccountOfSuchATypeStillShowsItsOwnType() {
        for (current in hidden) {
            val choices = accountTypeChoices(current)
            assertTrue(current in choices)
            hidden.filter { it != current }.forEach { assertFalse(it in choices) }
        }
    }
}
