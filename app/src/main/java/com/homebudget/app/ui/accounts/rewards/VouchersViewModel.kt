package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.VoucherRepository
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.rewards.StoredValueRules
import com.homebudget.app.domain.rewards.VoucherGroup
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

data class VouchersUiState(
    val loading: Boolean = true,
    /** Only the groups that have vouchers, in the order they are shown. */
    val groups: Map<VoucherGroup, List<Voucher>> = emptyMap(),
    val today: LocalDate = LocalDate.now(),
    val error: String? = null,
)

@HiltViewModel
class VouchersViewModel @Inject constructor(
    repository: VoucherRepository,
    todayProvider: TodayProvider,
) : ViewModel() {
    val state: StateFlow<VouchersUiState> = combine(
        repository.observeVouchers(),
        todayProvider.today,
    ) { vouchers, today ->
        val byGroup = vouchers.groupBy { StoredValueRules.voucherGroup(it, today) }
        val ordered = VoucherGroup.entries.mapNotNull { group -> byGroup[group]?.let { group to it } }.toMap()
        VouchersUiState(loading = false, groups = ordered, today = today)
    }.catch { emit(VouchersUiState(loading = false, error = "Could not load the vouchers")) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, VouchersUiState(today = todayProvider.today.value))
}
