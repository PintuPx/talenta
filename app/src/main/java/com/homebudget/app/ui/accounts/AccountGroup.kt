package com.homebudget.app.ui.accounts

import com.homebudget.app.domain.model.AccountType

/**
 * The groups of the Accounts main screen (M050-14), each opening its own drill-in list.
 * Only Bank Accounts and Credit Cards are built in 0.5.0; "Cards, Vouchers & Rewards" has no feature
 * behind it and is not part of the app.
 */
enum class AccountGroup(val title: String) {
    /** Cash, Savings, Current, Investment and Other accounts. */
    BANK("Bank Accounts"),

    /** Credit cards. */
    CARDS("Credit Cards"),
    ;

    companion object {
        fun of(type: AccountType): AccountGroup = if (type == AccountType.CREDIT_CARD) CARDS else BANK

        /** The group named by a route argument; null for an unknown name (the main screen is shown). */
        fun fromRoute(name: String): AccountGroup? = entries.firstOrNull { it.name == name }
    }
}
