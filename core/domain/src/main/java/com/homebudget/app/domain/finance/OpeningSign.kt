package com.homebudget.app.domain.finance

import com.homebudget.app.domain.model.AccountType

/**
 * The opening balance is stored as the signed net position for every type (D2.1). A credit card
 * shows it as the amount owed, so its shown value is the negated stored value; every other type
 * shows the stored value. A type change keeps the stored value and only re-signs what is shown.
 */
object OpeningSign {
    /** The value the editor shows for a stored opening balance of an account of [type]. */
    fun shown(stored: Long, type: AccountType): Long = if (type == AccountType.CREDIT_CARD) -stored else stored

    /** The value stored for a [shown] (typed) opening balance of an account of [type]. */
    fun stored(shown: Long, type: AccountType): Long = if (type == AccountType.CREDIT_CARD) -shown else shown
}
