package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.rewards.StoredValueRules
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

data class StoredCardRow(
    val id: Long,
    val name: String,
    val remaining: Long,
    val expiresOn: LocalDate?,
    val expired: Boolean,
    /** Reloadable cards only: the date of the oldest due reload. */
    val due: LocalDate?,
)

/** The cards of one type. */
data class StoredCards(
    val active: List<StoredCardRow> = emptyList(),
    val archived: List<StoredCardRow> = emptyList(),
    val total: Long = 0,
)

/** Both types are held, so the screen picks its own with [cards] and the ViewModel needs no route argument. */
data class StoredCardListUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val gift: StoredCards = StoredCards(),
    val reloadable: StoredCards = StoredCards(),
) {
    fun cards(type: AccountType): StoredCards = if (type == AccountType.RELOADABLE_CARD) reloadable else gift
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StoredCardListViewModel @Inject constructor(
    private val accounts: AccountRepository,
    private val recurring: RecurringRepository,
    todayProvider: TodayProvider,
    spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    val state: StateFlow<StoredCardListUiState> =
        combine(spaceProvider.current, todayProvider.today) { space, today -> space to today }
            .flatMapLatest { (space, today) ->
                combine(
                    accounts.observeAccounts(),
                    accounts.observeBalances(),
                    recurring.observeCalendar(space, today.minusYears(1), today.plusYears(2), today),
                ) { all, balances, rules ->
                    fun cardsOf(type: AccountType): StoredCards {
                        val ofType = all.filter { it.type == type }
                        fun row(a: Account) = StoredCardRow(
                            id = a.id,
                            name = a.name,
                            remaining = balances[a.id] ?: a.openingBalance,
                            expiresOn = a.expiresOn,
                            expired = StoredValueRules.isExpired(a.expiresOn, today),
                            due = if (type == AccountType.RELOADABLE_CARD) {
                                StoredValueRules.dueReloads(a.id, rules, today).firstOrNull()?.due
                            } else {
                                null
                            },
                        )
                        val (archived, active) = ofType.partition { it.archived }
                        return StoredCards(active.map(::row), archived.map(::row), FinanceRules.groupBalance(ofType, balances))
                    }
                    StoredCardListUiState(
                        loading = false,
                        gift = cardsOf(AccountType.GIFT_CARD),
                        reloadable = cardsOf(AccountType.RELOADABLE_CARD),
                    )
                }.catch { emit(StoredCardListUiState(loading = false, error = "Could not load the cards")) }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StoredCardListUiState())
}
