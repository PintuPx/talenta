package com.homebudget.app.ui.accounts

import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import org.junit.Assert.assertEquals
import org.junit.Test

/** The group of every account type, and group balances next to the total balance (made-up data). */
class AccountGroupTest {
    private val bank = Account(1, "Fake Bank", AccountType.SAVINGS)
    private val card = Account(2, "Fake Card", AccountType.CREDIT_CARD)
    private val gift = Account(3, "Fake Gift", AccountType.GIFT_CARD)
    private val travel = Account(4, "Fake Travel", AccountType.RELOADABLE_CARD)
    private val balances = mapOf(1L to 5_820_000L, 2L to -1_825_000L, 3L to 150_000L, 4L to 313_000L)

    @Test
    fun everyAccountTypeHasItsGroup() {
        val expected = mapOf(
            AccountType.CASH to AccountGroup.BANK,
            AccountType.SAVINGS to AccountGroup.BANK,
            AccountType.CURRENT to AccountGroup.BANK,
            AccountType.CREDIT_CARD to AccountGroup.CARDS,
            AccountType.INVESTMENT to AccountGroup.BANK,
            AccountType.OTHER to AccountGroup.BANK,
            AccountType.GIFT_CARD to AccountGroup.GIFT,
            AccountType.RELOADABLE_CARD to AccountGroup.RELOADABLE,
        )
        assertEquals(expected, AccountType.entries.associateWith { AccountGroup.of(it) })
    }

    @Test
    fun theMainPageHasGroupRowsOnlyForBankAndCards() {
        val state = AccountsUiState(
            loading = false,
            active = listOf(bank, card, gift, travel).map { AccountWithBalance(it, balances.getValue(it.id)) },
        )
        assertEquals(listOf(AccountGroup.BANK, AccountGroup.CARDS), state.groups.map { it.group })
        assertEquals(listOf(5_820_000L, -1_825_000L), state.groups.map { it.balance })
    }

    @Test
    fun theTotalCountsCardDebtAndBothCardKinds() {
        assertEquals(4_458_000L, FinanceRules.totalBalance(listOf(bank, card, gift, travel), balances))
    }

    @Test
    fun anExcludedGiftCardLowersTheTotalOnly() {
        val excluded = gift.copy(includeInTotal = false)

        assertEquals(4_308_000L, FinanceRules.totalBalance(listOf(bank, card, excluded, travel), balances))
        assertEquals(150_000L, FinanceRules.groupBalance(listOf(excluded), balances))
    }
}
