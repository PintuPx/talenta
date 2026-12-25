package com.homebudget.app.ui.accounts

import com.homebudget.app.domain.model.AccountType

/**
 * The groups of the Accounts main screen (M050-14), each opening its own drill-in list.
 * Gift Cards and Reloadable Cards are rows of the "Cards, Vouchers & Rewards" section instead of group rows.
 */
enum class AccountGroup(val title: String) {
    /** Cash, Savings, Current, Investment and Other accounts. */
    BANK("Bank Accounts"),

    /** Credit cards. */
    CARDS("Credit Cards"),
    GIFT("Gift Cards"),
    RELOADABLE("Reloadable Cards"),
    ;

    companion object {
        fun of(type: AccountType): AccountGroup = when (type) {
            AccountType.CREDIT_CARD -> CARDS
            AccountType.GIFT_CARD -> GIFT
            AccountType.RELOADABLE_CARD -> RELOADABLE
            else -> BANK
        }

        /** The group named by a route argument; null for an unknown name (the main screen is shown). */
        fun fromRoute(name: String): AccountGroup? = entries.firstOrNull { it.name == name }
    }
}
