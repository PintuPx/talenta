package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.rewards.StoredValueRules
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** One repeating reload on the card page. */
data class ReloadRuleRow(
    val ruleId: Long,
    /** Null = the amount changes each time. */
    val amount: Long?,
    /** Null while the rule is paused with no end. */
    val nextDate: LocalDate?,
    val frequency: String,
    val fromAccount: Boolean,
    val status: CycleStatus,
)

data class StoredCardPageUiState(
    /** Null unless the page's account is a gift or reloadable card. */
    val card: Account? = null,
    val remaining: Long = 0,
    val expired: Boolean = false,
    /** Reloadable cards: the date of the oldest due reload. */
    val due: LocalDate? = null,
    val reloads: List<ReloadRuleRow> = emptyList(),
    val canDelete: Boolean = false,
    val confirmingDelete: Boolean = false,
    val error: String? = null,
)

/** The card part of the account page. It reads the same `accountId` argument as the page; other accounts get an empty state. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StoredCardPageViewModel @Inject constructor(
    private val repository: AccountRepository,
    private val bills: BillRepository,
    private val recurring: RecurringRepository,
    private val userMessages: UserMessages,
    todayProvider: TodayProvider,
    savedStateHandle: SavedStateHandle,
    spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private val accountId: Long = savedStateHandle.get<Long>("accountId") ?: 0L
    private val confirmingDelete = MutableStateFlow(false)
    private var busy = false

    private val isCard = repository.observeAccounts()
        .map { list -> list.any { it.id == accountId && it.type.isStoredValueCard } }
        .distinctUntilChanged()

    private val cardState = combine(isCard, spaceProvider.current, todayProvider.today) { card, space, today ->
        Triple(card, space, today)
    }.flatMapLatest { (card, space, today) ->
        if (!card) {
            flowOf(StoredCardPageUiState())
        } else {
            val rules = recurring.observeCalendar(space, today.minusYears(1), today.plusYears(2), today)
            // Asked again whenever an entry (through the balances), a bill or a repeating rule changes.
            combine(
                repository.observeAccounts(),
                repository.observeBalances(),
                rules,
                bills.observeBills(),
            ) { accounts, balances, all, _ ->
                val account = accounts.firstOrNull { it.id == accountId }
                if (account == null) {
                    StoredCardPageUiState()
                } else {
                    val reloadable = account.type == AccountType.RELOADABLE_CARD
                    StoredCardPageUiState(
                        card = account,
                        remaining = balances[account.id] ?: account.openingBalance,
                        expired = StoredValueRules.isExpired(account.expiresOn, today),
                        // An archived card can't be reloaded, so it isn't shown as due, as on Accounts and in the list.
                        due = if (reloadable && !account.archived) {
                            StoredValueRules.dueReloads(account.id, all, today).firstOrNull()?.due
                        } else {
                            null
                        },
                        reloads = if (reloadable) {
                            StoredValueRules.reloadRules(account.id, all).map { reloadRow(account.id, it, today) }
                        } else {
                            emptyList()
                        },
                        canDelete = repository.isUnused(account.id),
                    )
                }
            }
        }
    }.catch { emit(StoredCardPageUiState(error = "Could not load the card")) }

    val state: StateFlow<StoredCardPageUiState> = combine(cardState, confirmingDelete) { card, confirming ->
        card.copy(confirmingDelete = confirming && card.canDelete)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StoredCardPageUiState())

    /** The state word is that of the oldest due cycle; with none due, of the next one. */
    private fun reloadRow(cardId: Long, rule: RuleFacts, today: LocalDate): ReloadRuleRow {
        val version = rule.versions.last()
        val first = CycleSchedule.firstCycleOnOrAfter(rule, today)
        val openPause = rule.pauses.any { it.toCycle == null && first >= it.fromCycle }
        val next = if (openPause) {
            null
        } else {
            generateSequence(first) { it + 1 }.take(LOOK_AHEAD).firstOrNull {
                CycleStatusRules.cycleStatus(rule, it, today) !in NOT_NEXT
            }
        }
        val status = StoredValueRules.dueReloads(cardId, listOf(rule), today).firstOrNull()?.status
            ?: if (CycleStatusRules.isPaused(rule, first)) {
                CycleStatus.PAUSED
            } else {
                CycleStatusRules.cycleStatus(rule, next ?: first, today)
            }
        return ReloadRuleRow(
            ruleId = rule.ruleId,
            amount = if (version.amountMode == AmountMode.VARIABLE) null else version.amount,
            nextDate = next?.let { CycleSchedule.due(rule, it) },
            frequency = frequencyWord(version.frequency, version.interval),
            fromAccount = version.type == TransactionType.TRANSFER,
            status = status,
        )
    }

    private fun frequencyWord(frequency: Frequency, interval: Int): String = if (interval != 1) {
        RepeatOption.label(frequency, interval)
    } else {
        when (frequency) {
            Frequency.DAILY -> "Daily"
            Frequency.WEEKLY -> "Weekly"
            Frequency.MONTHLY -> "Monthly"
            Frequency.YEARLY -> "Yearly"
        }
    }

    fun archive() = setArchived(true)

    fun restore() = setArchived(false)

    private fun setArchived(archived: Boolean) = act {
        repository.setArchived(accountId, archived)
        val now = stored()
        userMessages.show(
            when {
                now != null && now.archived != archived -> SENT_FOR_APPROVAL
                archived -> "Card archived"
                else -> "Card restored"
            },
        )
    }

    fun askDelete() {
        confirmingDelete.value = true
    }

    fun cancelDelete() {
        confirmingDelete.value = false
    }

    fun delete() {
        confirmingDelete.value = false
        act {
            userMessages.show(
                when {
                    !repository.deleteIfUnused(accountId) -> "This card has saved records. Archive it instead to hide it."
                    stored() != null -> SENT_FOR_APPROVAL
                    else -> "Card deleted"
                },
            )
        }
    }

    private suspend fun stored(): Account? = repository.observeAccounts().first().firstOrNull { it.id == accountId }

    /** One change at a time; only a repository refusal is shown. */
    private fun act(change: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                change()
            } catch (ex: IntegrityException) {
                userMessages.show(ex.message ?: "Could not change the card")
            } finally {
                busy = false
            }
        }
    }

    private companion object {
        /** Cycles looked at for the next date: enough to pass any run of recorded or skipped ones. */
        const val LOOK_AHEAD = 500
        val NOT_NEXT = setOf(CycleStatus.PAID, CycleStatus.RECEIVED, CycleStatus.SKIPPED, CycleStatus.PAUSED)
    }
}
