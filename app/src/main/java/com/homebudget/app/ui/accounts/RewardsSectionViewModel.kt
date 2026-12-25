package com.homebudget.app.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.RewardProgramRepository
import com.homebudget.app.data.repository.VoucherRepository
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.rewards.RewardCounts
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

/** The "Cards, Vouchers & Rewards" section of the Accounts page, for the selected space. */
data class RewardsSectionState(
    val counts: RewardCounts = RewardCounts(),
    val giftTotal: Long = 0,
    val reloadableTotal: Long = 0,
    val reloadDue: Boolean = false,
    val activePrograms: List<RewardProgram> = emptyList(),
    val inactivePrograms: List<RewardProgram> = emptyList(),
    val error: String? = null,
    val loading: Boolean = false,
    /** A record of the kind exists, counted or not: with nothing counted, its list must stay reachable. */
    val anyGift: Boolean = false,
    val anyReloadable: Boolean = false,
    val anyVoucher: Boolean = false,
)

/** Reads only. Separate from [AccountsViewModel], so a failure here leaves the rest of the page alone. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RewardsSectionViewModel @Inject constructor(
    private val accounts: AccountRepository,
    private val vouchers: VoucherRepository,
    private val programs: RewardProgramRepository,
    private val recurring: RecurringRepository,
    private val spaceProvider: SpaceProvider,
    private val todayProvider: TodayProvider,
) : ViewModel() {

    private class Loaded(
        val accounts: List<Account>,
        val balances: Map<Long, Long>,
        val vouchers: List<Voucher>,
        val programs: List<RewardProgram>,
        val rules: List<RuleFacts>,
    )

    val state: StateFlow<RewardsSectionState> = spaceProvider.current
        .flatMapLatest { space ->
            val start = todayProvider.today.value
            val loaded = combine(
                accounts.observeAccounts(),
                accounts.observeBalances(),
                vouchers.observeVouchers(),
                programs.observePrograms(),
                recurring.observeCalendar(space, start, start, start),
            ) { accountList, balances, voucherList, programList, rules ->
                Loaded(accountList, balances, voucherList, programList, rules)
            }
            combine(loaded, todayProvider.today) { data, today -> sectionState(data, today) }
                .catch { emit(RewardsSectionState(error = "Could not load cards, vouchers and rewards")) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RewardsSectionState(loading = true))

    private fun sectionState(loaded: Loaded, today: LocalDate): RewardsSectionState {
        val gift = loaded.accounts.filter { it.type == AccountType.GIFT_CARD }
        val reloadable = loaded.accounts.filter { it.type == AccountType.RELOADABLE_CARD }
        return RewardsSectionState(
            counts = StoredValueRules.counts(loaded.accounts, loaded.vouchers, loaded.programs, today),
            giftTotal = FinanceRules.groupBalance(gift, loaded.balances),
            reloadableTotal = FinanceRules.groupBalance(reloadable, loaded.balances),
            reloadDue = reloadable.any { !it.archived && StoredValueRules.dueReloads(it.id, loaded.rules, today).isNotEmpty() },
            activePrograms = loaded.programs.filter { it.active },
            inactivePrograms = loaded.programs.filter { !it.active },
            anyGift = gift.isNotEmpty(),
            anyReloadable = reloadable.isNotEmpty(),
            anyVoucher = loaded.vouchers.isNotEmpty(),
        )
    }
}
