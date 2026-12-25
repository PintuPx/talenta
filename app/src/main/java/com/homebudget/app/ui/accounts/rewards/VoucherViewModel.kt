package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.VoucherRepository
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.rewards.StoredValueRules
import com.homebudget.app.domain.rewards.VoucherGroup
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.navigation.VoucherRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** The open "Mark as used" dialog. */
data class UsedDialog(val date: LocalDate, val error: String? = null)

data class VoucherUiState(
    /** Null while loading, or once the voucher is gone. */
    val voucher: Voucher? = null,
    val group: VoucherGroup = VoucherGroup.ACTIVE,
    val usedDialog: UsedDialog? = null,
    /** True while a change is being written; a second tap does nothing. */
    val saving: Boolean = false,
    val today: LocalDate = LocalDate.now(),
)

@HiltViewModel
class VoucherViewModel @Inject constructor(
    private val repository: VoucherRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
) : ViewModel() {
    private val id = savedStateHandle.toRoute<VoucherRoute>().id

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: the voucher was deleted or isn't in this space. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private val dialog = MutableStateFlow(
        savedStateHandle.get<String>(USED_DATE_KEY)
            ?.let { text -> runCatching { LocalDate.parse(text) }.getOrNull() }
            ?.let { UsedDialog(it) },
    )
    private val saving = MutableStateFlow(false)

    private val voucher = repository.observeVouchers()
        .catch {
            userMessages.show("Could not load the voucher")
            emit(emptyList())
        }
        .map { list -> list.firstOrNull { it.id == id } }
        .onEach { if (it == null) _finished.value = true }

    val state: StateFlow<VoucherUiState> = combine(voucher, dialog, saving, todayProvider.today) { v, used, busy, today ->
        VoucherUiState(
            voucher = v,
            group = v?.let { StoredValueRules.voucherGroup(it, today) } ?: VoucherGroup.ACTIVE,
            usedDialog = used,
            saving = busy,
            today = today,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, VoucherUiState(today = todayProvider.today.value))

    private fun setDialog(value: UsedDialog?) {
        dialog.value = value
        if (value == null) savedStateHandle.remove<String>(USED_DATE_KEY) else savedStateHandle[USED_DATE_KEY] = value.date.toString()
    }

    fun openUsedDialog() = setDialog(UsedDialog(todayProvider.today.value))
    fun setUsedDate(date: LocalDate) = setDialog(UsedDialog(date))
    fun dismissUsedDialog() = setDialog(null)

    fun markUsed() {
        val open = dialog.value ?: return
        if (open.date.isAfter(todayProvider.today.value)) {
            setDialog(open.copy(error = "Choose today or an earlier date."))
            return
        }
        change("Voucher marked as used") { it.copy(state = VoucherState.USED, usedOn = open.date) }
    }

    fun markActive() = change("Voucher marked as active") { it.copy(state = VoucherState.ACTIVE, usedOn = null) }

    fun toggleArchived() = write {
        val before = current()
        repository.setArchived(id, !before.archived)
        when {
            repository.get(id) == before -> SENT_FOR_APPROVAL
            before.archived -> "Voucher restored"
            else -> "Voucher archived"
        }
    }

    fun delete() = write {
        repository.delete(id)
        if (repository.get(id) != null) SENT_FOR_APPROVAL else "Voucher deleted"
    }

    private fun change(done: String, transform: (Voucher) -> Voucher) = write {
        val before = current()
        repository.save(transform(before))
        setDialog(null)
        // A change that waits for approval leaves the stored voucher as it was.
        if (repository.get(id) == before) SENT_FOR_APPROVAL else done
    }

    private suspend fun current(): Voucher = repository.get(id) ?: throw IntegrityException("Voucher no longer exists")

    private fun write(block: suspend () -> String) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                userMessages.show(block())
            } catch (ex: IntegrityException) {
                setDialog(null)
                userMessages.show(ex.message ?: "Could not save the voucher")
            } finally {
                saving.value = false
            }
        }
    }

    private companion object {
        const val USED_DATE_KEY = "voucher_used_date"
    }
}
