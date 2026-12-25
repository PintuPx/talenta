package com.homebudget.app.ui.accounts

import com.homebudget.app.FeatureFlags
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.isStoredValueCard

/**
 * The types a Type list offers. Gift and reloadable cards are hidden until their screens exist, and Investment
 * follows its feature flag; [current], the type the account already has, is always listed.
 */
internal fun accountTypeChoices(current: AccountType): List<AccountType> = AccountType.entries.filter {
    it == current || (!it.isStoredValueCard && (FeatureFlags.INVESTMENTS || it != AccountType.INVESTMENT))
}
