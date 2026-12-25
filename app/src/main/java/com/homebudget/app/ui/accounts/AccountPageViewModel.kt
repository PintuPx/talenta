package com.homebudget.app.ui.accounts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class AccountPageUiState(
    val loading: Boolean = true,
    val error: String? = null,
    /** The account was deleted or belongs to the other space. */
    val notFound: Boolean = false,
    val account: Account? = null,
    val balance: Long = 0,
    /** Credit cards only: [FinanceRules.cardOwed] of the balance. */
    val owed: Long? = null,
)

@HiltViewModel
class AccountPageViewModel @Inject constructor(
    repository: AccountRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** The `accountId` argument of `AccountPageRoute`. */
    private val accountId: Long = savedStateHandle.get<Long>("accountId") ?: 0L

    // The balance is the one the Accounts screen shows (saved investment values applied).
    val state: StateFlow<AccountPageUiState> = combine(
        repository.observeAccounts(),
        repository.observeBalances(),
    ) { accounts, balances ->
        val account = accounts.firstOrNull { it.id == accountId }
        if (account == null) {
            AccountPageUiState(loading = false, notFound = true)
        } else {
            val balance = balances[account.id] ?: account.openingBalance
            AccountPageUiState(
                loading = false,
                account = account,
                balance = balance,
                owed = if (account.type == AccountType.CREDIT_CARD) FinanceRules.cardOwed(balance) else null,
            )
        }
    }
        .catch { emit(AccountPageUiState(loading = false, error = "Could not load the account")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountPageUiState())
}
