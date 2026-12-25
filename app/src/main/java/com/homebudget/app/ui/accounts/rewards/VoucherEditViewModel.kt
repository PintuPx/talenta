package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.VoucherRepository
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.rewards.RewardRules
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.navigation.VoucherEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import javax.inject.Inject

data class VoucherForm(
    val id: Long = 0,
    val name: String = "",
    val shop: String = "",
    val valueText: String = "",
    val validFrom: LocalDate? = null,
    val expiresOn: LocalDate? = null,
    val note: String = "",
    val nameError: String? = null,
    val valueError: String? = null,
    val expiryError: String? = null,
    val saveError: String? = null,
    /** True from the tap on Save until the screen closes; a second tap does nothing. */
    val saving: Boolean = false,
) {
    val isNew: Boolean get() = id == 0L
}

data class VoucherEditUiState(
    /** Null while the voucher is being opened (or after the screen finished). */
    val form: VoucherForm? = null,
    /** 0 or 2: the decimals the currency has. */
    val fractionDigits: Int = 2,
    val today: LocalDate = LocalDate.now(),
)

/** [privateSpace] is the space the form was typed in. The dates are ISO text. */
@Serializable
internal data class VoucherDraft(
    val id: Long = 0,
    val name: String = "",
    val shop: String = "",
    val valueText: String = "",
    val validFrom: String? = null,
    val expiresOn: String? = null,
    val note: String = "",
    val privateSpace: Boolean = false,
)

@HiltViewModel
class VoucherEditViewModel @Inject constructor(
    private val repository: VoucherRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<VoucherEditRoute>()

    private val _form = MutableStateFlow<VoucherForm?>(null)

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: saved, the voucher no longer exists, or the space changed. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private val fractionDigits: StateFlow<Int> = currencyProvider.currencyCode
        .map { MoneyFormatter(it).fractionDigits }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 2)

    val state: StateFlow<VoucherEditUiState> = combine(_form, fractionDigits, todayProvider.today) { f, digits, today ->
        VoucherEditUiState(f, digits, today)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, VoucherEditUiState(today = todayProvider.today.value))

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private var openedInPrivate = false
    private val openedSpace get() = if (openedInPrivate) Space.PRIVATE else Space.SHARED

    init {
        val draft = savedStateHandle.readDraft(DRAFT_KEY, VoucherDraft.serializer())
        if (draft != null && draft.id == route.id && draft.privateSpace == inPrivateSpace()) {
            openedInPrivate = draft.privateSpace
            val restored = draft.toForm()
            if (draft.id == 0L) {
                _form.value = restored
            } else {
                viewModelScope.launch {
                    if (runCatching { repository.get(draft.id) }.getOrNull() != null) _form.value = restored else finishQuietly()
                }
            }
        } else {
            savedStateHandle.writeDraft(DRAFT_KEY, VoucherDraft.serializer(), null)
            viewModelScope.launch { openFromRoute() }
        }
        // A form typed in one space is never saved into the other: it closes and its draft goes.
        viewModelScope.launch { spaceProvider.current.collect { closeFromOtherSpace() } }
    }

    private suspend fun openFromRoute() {
        openedInPrivate = inPrivateSpace()
        if (route.id == 0L) {
            setForm(VoucherForm(validFrom = todayProvider.today.value))
            return
        }
        val voucher = runCatching { repository.get(route.id) }.getOrNull()
        if (voucher == null) {
            finishQuietly()
            return
        }
        setForm(
            VoucherForm(
                id = voucher.id, name = voucher.name, shop = voucher.merchant,
                valueText = voucher.valueMinor?.let { Money.toEditableText(it) }.orEmpty(),
                validFrom = voucher.validFrom, expiresOn = voucher.expiresOn, note = voucher.note,
            ),
        )
    }

    private fun finishQuietly() {
        _form.value = null
        savedStateHandle.writeDraft(DRAFT_KEY, VoucherDraft.serializer(), null)
        _finished.value = true
    }

    private fun closeFromOtherSpace(): Boolean {
        if (_form.value == null || openedInPrivate == inPrivateSpace()) return false
        finishQuietly()
        return true
    }

    private fun setForm(f: VoucherForm) {
        _form.value = f
        savedStateHandle.writeDraft(DRAFT_KEY, VoucherDraft.serializer(), f.toDraft(openedInPrivate))
    }

    private fun edit(transform: (VoucherForm) -> VoucherForm) {
        if (closeFromOtherSpace()) return
        val f = _form.value ?: return
        setForm(transform(f))
    }

    fun setName(v: String) = edit { it.copy(name = v.take(RewardRules.MAX_NAME), nameError = null, saveError = null) }
    fun setShop(v: String) = edit { it.copy(shop = v.take(RewardRules.MAX_MERCHANT), saveError = null) }
    fun setValue(v: String) = edit { it.copy(valueText = v.take(AmountExpression.MAX_LENGTH), valueError = null, saveError = null) }
    fun setValidFrom(d: LocalDate?) = edit { it.copy(validFrom = d, expiryError = null, saveError = null) }
    fun setExpiresOn(d: LocalDate?) = edit { it.copy(expiresOn = d, expiryError = null, saveError = null) }
    fun setNote(v: String) = edit { it.copy(note = v.take(RewardRules.MAX_NOTE), saveError = null) }

    /** Called when the value field is left: a typed sum is replaced by its result. */
    fun commitValue() = edit { f ->
        val r = evaluate(f.valueText, fractionDigits.value)
        if (r is ExpressionResult.Valid && r.wasExpression) f.copy(valueText = Money.toEditableText(r.minor)) else f
    }

    /** Live warning under the value field; null while a sum is unfinished or the field is empty. */
    fun valueTypingWarning(text: String): String? =
        evaluate(text, fractionDigits.value).let {
            if (it is ExpressionResult.Unfinished || it == ExpressionResult.Empty) null else valueMessage(it, fractionDigits.value)
        }

    private fun evaluate(text: String, digits: Int) =
        AmountExpression.evaluate(text, allowNegative = false, maxFractionDigits = digits)

    private fun valueMessage(result: ExpressionResult, digits: Int): String? = when {
        result is ExpressionResult.TooManyDecimals && digits == 0 -> "This currency has no decimals"
        result is ExpressionResult.NotPositive -> "The value must be more than zero, or left empty."
        else -> amountWarning(result, digits)
    }

    fun save() {
        if (closeFromOtherSpace()) return
        val f = _form.value ?: return
        if (f.saving) return
        _form.value = f.copy(saving = true, saveError = null)
        viewModelScope.launch {
            val digits = runCatching { MoneyFormatter(currencyProvider.currencyCode.first()).fractionDigits }
                .getOrDefault(fractionDigits.value)
            if (closeFromOtherSpace()) return@launch
            val value = evaluate(f.valueText, digits)
            val checked = f.copy(
                nameError = if (f.name.isBlank()) "Enter a name" else null,
                valueError = valueMessage(value, digits),
                expiryError = if (f.validFrom != null && f.expiresOn != null && f.validFrom.isAfter(f.expiresOn)) {
                    "The expiry date can't be before the valid-from date."
                } else {
                    null
                },
            )
            if (checked.nameError != null || checked.valueError != null || checked.expiryError != null) {
                setForm(checked.copy(saving = false))
                return@launch
            }
            try {
                val before = if (f.isNew) null else repository.get(f.id) ?: throw IntegrityException("Voucher no longer exists")
                val typed = (before ?: Voucher(name = f.name)).copy(
                    name = f.name.trim(), merchant = f.shop.trim(), valueMinor = (value as? ExpressionResult.Valid)?.minor,
                    validFrom = f.validFrom, expiresOn = f.expiresOn, note = f.note,
                )
                // Nothing changed: nothing to write or to approve. A new one that waits for approval has no id; a
                // changed one stays as it was.
                val pending = when {
                    before == null -> repository.save(typed, openedSpace) == 0L
                    typed == before -> false
                    else -> {
                        repository.save(typed, openedSpace)
                        repository.get(f.id) == before
                    }
                }
                savedStateHandle.writeDraft(DRAFT_KEY, VoucherDraft.serializer(), null)
                userMessages.show(
                    when {
                        pending -> SENT_FOR_APPROVAL
                        f.isNew -> "Voucher saved"
                        else -> "Voucher updated"
                    },
                )
                // saving stays true: the screen is closing and a second tap must not save again.
                _finished.value = true
            } catch (ex: IntegrityException) {
                _form.value = _form.value?.copy(saving = false, saveError = ex.message ?: "Could not save the voucher")
            }
        }
    }

    private fun VoucherForm.toDraft(privateSpace: Boolean) = VoucherDraft(
        id = id, name = name, shop = shop, valueText = valueText, validFrom = validFrom?.toString(),
        expiresOn = expiresOn?.toString(), note = note, privateSpace = privateSpace,
    )

    private fun VoucherDraft.toForm() = VoucherForm(
        id = id, name = name, shop = shop, valueText = valueText,
        validFrom = validFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        expiresOn = expiresOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        note = note,
    )

    private companion object {
        const val DRAFT_KEY = "voucher_edit"
    }
}
