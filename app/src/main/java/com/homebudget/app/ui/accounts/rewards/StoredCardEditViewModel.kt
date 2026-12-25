package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.navigation.StoredCardEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import javax.inject.Inject

/** [valueText] is the remaining value of a new card and the starting value (opening balance) of a saved one. */
data class StoredCardForm(
    val id: Long = 0,
    val type: AccountType = AccountType.GIFT_CARD,
    val name: String = "",
    val valueText: String = "",
    val expiresOn: LocalDate? = null,
    val includeInTotal: Boolean = true,
    val nameError: String? = null,
    val valueError: String? = null,
    val saveError: String? = null,
    val saving: Boolean = false,
) {
    val isNew: Boolean get() = id == 0L
}

data class StoredCardEditUiState(
    /** Null while the card is being opened (or after the screen finished). */
    val form: StoredCardForm? = null,
    /** What is left on a saved card; read-only. */
    val remaining: Long? = null,
    val fractionDigits: Int = 2,
    val today: LocalDate = LocalDate.now(),
)

@Serializable
internal data class StoredCardDraft(
    val id: Long = 0,
    val type: String = AccountType.GIFT_CARD.name,
    val name: String = "",
    val valueText: String = "",
    val expiresOn: String? = null,
    val includeInTotal: Boolean = true,
    val privateSpace: Boolean = false,
)

/** Add or edit a gift or reloadable card, opened from [StoredCardEditRoute] (id 0 = a new card of the route's type). */
@HiltViewModel
class StoredCardEditViewModel @Inject constructor(
    private val repository: AccountRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<StoredCardEditRoute>()
    private val routeType =
        AccountType.entries.firstOrNull { it.name == route.type && it.isStoredValueCard } ?: AccountType.GIFT_CARD

    private val _form = MutableStateFlow<StoredCardForm?>(null)

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: saved, the card no longer exists, or the space changed. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private val fractionDigits: StateFlow<Int> = currencyProvider.currencyCode
        .map { MoneyFormatter(it).fractionDigits }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 2)

    val state: StateFlow<StoredCardEditUiState> = combine(
        _form,
        repository.observeBalances().catch { emit(emptyMap()) },
        fractionDigits,
        todayProvider.today,
    ) { form, balances, digits, today ->
        StoredCardEditUiState(form, form?.let { balances[it.id] }, digits, today)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StoredCardEditUiState(today = todayProvider.today.value))

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private var openedInPrivate = false

    init {
        val draft = savedStateHandle.readDraft(DRAFT_KEY, StoredCardDraft.serializer())
        if (draft != null && draft.id == route.id && draft.privateSpace == inPrivateSpace()) {
            openedInPrivate = draft.privateSpace
            if (draft.id == 0L) {
                _form.value = draft.toForm()
            } else {
                viewModelScope.launch {
                    if (stored(draft.id) != null) _form.value = draft.toForm() else finishQuietly()
                }
            }
        } else {
            savedStateHandle.writeDraft(DRAFT_KEY, StoredCardDraft.serializer(), null)
            openedInPrivate = inPrivateSpace()
            viewModelScope.launch { openFromRoute() }
        }
        viewModelScope.launch { spaceProvider.current.collect { closeFromOtherSpace() } }
    }

    private suspend fun stored(id: Long): Account? =
        runCatching { repository.observeAccounts().first().firstOrNull { it.id == id && it.type.isStoredValueCard } }.getOrNull()

    private suspend fun openFromRoute() {
        if (route.id == 0L) {
            setForm(StoredCardForm(type = routeType))
            return
        }
        val card = stored(route.id)
        if (card == null) {
            finishQuietly()
            return
        }
        setForm(
            StoredCardForm(
                id = card.id,
                type = card.type,
                name = card.name,
                valueText = Money.toEditableSignedText(card.openingBalance),
                expiresOn = card.expiresOn,
                includeInTotal = card.includeInTotal,
            ),
        )
    }

    private fun finishQuietly() {
        _form.value = null
        savedStateHandle.writeDraft(DRAFT_KEY, StoredCardDraft.serializer(), null)
        _finished.value = true
    }

    private fun closeFromOtherSpace(): Boolean {
        if (_form.value == null || openedInPrivate == inPrivateSpace()) return false
        finishQuietly()
        return true
    }

    private fun setForm(form: StoredCardForm) {
        _form.value = form
        persist()
    }

    private fun edit(transform: (StoredCardForm) -> StoredCardForm) {
        if (closeFromOtherSpace()) return
        _form.update { it?.let(transform) }
        persist()
    }

    private fun persist() {
        val draft = _form.value?.let {
            StoredCardDraft(it.id, it.type.name, it.name, it.valueText, it.expiresOn?.toString(), it.includeInTotal, openedInPrivate)
        }
        savedStateHandle.writeDraft(DRAFT_KEY, StoredCardDraft.serializer(), draft)
    }

    private fun StoredCardDraft.toForm() = StoredCardForm(
        id = id,
        type = AccountType.entries.firstOrNull { it.name == type && it.isStoredValueCard } ?: routeType,
        name = name,
        valueText = valueText,
        expiresOn = expiresOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        includeInTotal = includeInTotal,
    )

    fun setName(v: String) = edit { it.copy(name = v.take(MAX_NAME), nameError = null, saveError = null) }
    fun setValue(v: String) = edit { it.copy(valueText = v.take(AmountExpression.MAX_LENGTH), valueError = null, saveError = null) }
    fun setExpiresOn(date: LocalDate?) = edit { it.copy(expiresOn = date, saveError = null) }
    fun setIncludeInTotal(v: Boolean) = edit { it.copy(includeInTotal = v, saveError = null) }

    /** Called when the value field is left: a typed sum is replaced by its result. */
    fun commitValue() = edit { form ->
        val r = valueResult(form.valueText, fractionDigits.value)
        if (r is ExpressionResult.Valid && r.wasExpression) form.copy(valueText = Money.toEditableSignedText(r.minor)) else form
    }

    /** Live warning under the value field; null while a sum is simply unfinished. */
    fun valueTypingWarning(text: String): String? = valueResult(text, fractionDigits.value)
        .let { if (it is ExpressionResult.Unfinished) null else valueMessage(it, fractionDigits.value) }

    /** Empty means 0; below zero follows the bank account rules. */
    private fun valueResult(text: String, digits: Int): ExpressionResult =
        AmountExpression.evaluate(text, allowNegative = true, maxFractionDigits = digits).let {
            if (it is ExpressionResult.Empty) ExpressionResult.Valid(0, rounded = false, wasExpression = false) else it
        }

    private fun valueMessage(result: ExpressionResult, digits: Int): String? =
        if (result is ExpressionResult.TooManyDecimals && digits == 0) NO_DECIMALS else amountWarning(result, digits)

    fun save() {
        if (closeFromOtherSpace()) return
        val form = _form.value ?: return
        if (form.saving) return
        _form.value = form.copy(saving = true, saveError = null)
        viewModelScope.launch {
            val digits = runCatching { MoneyFormatter(currencyProvider.currencyCode.first()).fractionDigits }
                .getOrDefault(fractionDigits.value)
            val result = valueResult(form.valueText, digits)
            val value = (result as? ExpressionResult.Valid)?.minor
            val kind = if (form.type == AccountType.RELOADABLE_CARD) "reloadable card" else "gift card"
            val nameError = if (form.name.isBlank()) "Enter a name for the $kind." else null
            val valueError = if (value == null) valueMessage(result, digits) ?: "Enter a valid amount" else null
            if (nameError != null || value == null) {
                _form.update { it?.copy(saving = false, nameError = nameError, valueError = valueError) }
                return@launch
            }
            // Read again, so everything this form doesn't show (archived, order) is kept as it is now.
            val existing = if (form.isNew) null else stored(form.id)
            if (!form.isNew && existing == null) {
                finishQuietly()
                return@launch
            }
            if (closeFromOtherSpace()) return@launch
            val account = (existing ?: Account(name = form.name, type = form.type)).copy(
                name = form.name.trim(),
                openingBalance = value,
                includeInTotal = form.includeInTotal,
                expiresOn = form.expiresOn,
            )
            try {
                val id = repository.save(account, space = if (openedInPrivate) Space.PRIVATE else Space.SHARED)
                // A change that waits for approval leaves the stored card as it was.
                val pending = if (form.isNew) {
                    id == 0L
                } else {
                    val now = stored(form.id)
                    now != null && (
                        now.name != account.name || now.openingBalance != account.openingBalance ||
                            now.includeInTotal != account.includeInTotal || now.expiresOn != account.expiresOn
                        )
                }
                savedStateHandle.writeDraft(DRAFT_KEY, StoredCardDraft.serializer(), null)
                val word = kind.replaceFirstChar { it.uppercase() }
                userMessages.show(
                    when {
                        pending -> SENT_FOR_APPROVAL
                        form.isNew -> "$word added"
                        else -> "$word updated"
                    },
                )
                // saving stays true: the screen is closing and a second tap must not save again.
                _finished.value = true
            } catch (ex: IntegrityException) {
                val message = ex.message ?: "Could not save the $kind"
                _form.update {
                    when {
                        message.startsWith("Account name") -> it?.copy(saving = false, nameError = message)
                        message.startsWith("Opening balance") || message.startsWith(NO_DECIMALS) ->
                            it?.copy(saving = false, valueError = message)
                        else -> it?.copy(saving = false, saveError = message)
                    }
                }
            }
        }
    }

    private companion object {
        const val DRAFT_KEY = "stored_card_edit"
        const val NO_DECIMALS = "This currency has no decimals"
        const val MAX_NAME = 100
    }
}
