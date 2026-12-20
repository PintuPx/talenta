package com.homebudget.app.ui.accounts.card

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
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.accounts.AccountEditorHandoff
import com.homebudget.app.ui.accounts.resignOpeningText
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.navigation.CardSetupRoute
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

/** The text of the cycle error, shown on the empty half (row 226, agreed wording). */
const val CARD_CYCLE_ERROR = "Set both the statement day and the payment due days, or leave both empty."

/**
 * The card form: typed text (a sum included), choices and the errors shown under the fields.
 * [openingText] is what is OWED, positive (stored as a negative opening balance). [balanceDateRequired]:
 * a new card, or a card that already has a date, must keep one (proposal Q5); an older card without one may stay empty.
 */
data class CardSetupForm(
    val id: Long = 0,
    val name: String = "",
    val limitText: String = "",
    val openingText: String = "",
    val balanceDate: LocalDate? = null,
    val balanceDateRequired: Boolean = true,
    val statementDay: Int? = null,
    val dueAfterDays: Int? = null,
    val defaultPaymentAccountId: Long? = null,
    val includeInTotal: Boolean = true,
    val archived: Boolean = false,
    val paymentExpanded: Boolean = false,
    val nameError: String? = null,
    val limitError: String? = null,
    val openingError: String? = null,
    val balanceDateError: String? = null,
    val statementDayError: String? = null,
    val dueAfterError: String? = null,
    val paymentError: String? = null,
    val saveError: String? = null,
    /** True from the tap on Save until the screen closes; a second tap does nothing. */
    val saving: Boolean = false,
) {
    val isNew: Boolean get() = id == 0L
}

data class CardSetupUiState(
    /** Null while the card is being opened (or after the screen finished). */
    val form: CardSetupForm? = null,
    /** Active Cash, Savings, Current and Other accounts of the space: the choices for the default payment account. */
    val paymentSources: List<Account> = emptyList(),
    /** 0 or 2: the decimals the currency has. */
    val fractionDigits: Int = 2,
    val today: LocalDate = LocalDate.now(),
)

/**
 * The card form as saved state, so rotation and process death keep it. [privateSpace] is the space it was typed
 * in, so a private draft is never restored into the shared space. The dates are ISO text.
 */
@Serializable
internal data class CardSetupDraft(
    val id: Long = 0,
    val name: String = "",
    val limitText: String = "",
    val openingText: String = "",
    val balanceDate: String? = null,
    val balanceDateRequired: Boolean = true,
    val statementDay: Int? = null,
    val dueAfterDays: Int? = null,
    val defaultPaymentAccountId: Long? = null,
    val includeInTotal: Boolean = true,
    val archived: Boolean = false,
    val paymentExpanded: Boolean = false,
    val privateSpace: Boolean = false,
)

/**
 * Credit card setup (row 226, M050-09, design § 3.3). Validates for friendly messages; the repository checks again.
 * Opens from [CardSetupRoute]: id 0 = a new card; [CardSetupRoute.handoff] carries values typed in the account dialog.
 */
@HiltViewModel
class CardSetupViewModel @Inject constructor(
    private val repository: AccountRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<CardSetupRoute>()

    private val _form = MutableStateFlow<CardSetupForm?>(null)
    val form: StateFlow<CardSetupForm?> = _form.asStateFlow()

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: saved, deleted, the card no longer exists, or the space changed. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private val fractionDigits: StateFlow<Int> = currencyProvider.currencyCode
        .map { MoneyFormatter(it).fractionDigits }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 2)

    private val paymentSources: StateFlow<List<Account>> = repository.observePaymentSources()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val state: StateFlow<CardSetupUiState> = combine(_form, paymentSources, fractionDigits, todayProvider.today) { f, sources, digits, today ->
        CardSetupUiState(f, sources, digits, today)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CardSetupUiState(today = todayProvider.today.value))

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the form was opened in; a later change of space must not re-stamp its draft. */
    private var openedInPrivate = false

    init {
        val draft = savedStateHandle.readDraft(DRAFT_KEY, CardSetupDraft.serializer())
        if (draft != null && draft.id == route.id && draft.privateSpace == inPrivateSpace()) {
            openedInPrivate = draft.privateSpace
            val restored = draft.toForm()
            if (draft.id == 0L) {
                _form.value = restored
            } else {
                viewModelScope.launch {
                    val exists = runCatching { repository.observeAccounts().first().any { it.id == draft.id } }.getOrDefault(false)
                    if (exists) _form.value = restored else finishQuietly()
                }
            }
        } else {
            savedStateHandle.writeDraft(DRAFT_KEY, CardSetupDraft.serializer(), null)
            viewModelScope.launch { openFromRoute() }
        }
        // A form typed in one space is never saved into the other: it closes and its draft goes.
        viewModelScope.launch { spaceProvider.current.collect { closeFromOtherSpace() } }
    }

    private suspend fun openFromRoute() {
        openedInPrivate = inPrivateSpace()
        val handoff = AccountEditorHandoff.decode(route.handoff)
        val account = if (route.id != 0L) {
            runCatching { repository.observeAccounts().first().firstOrNull { it.id == route.id } }.getOrNull()
        } else {
            null
        }
        if (route.id != 0L && account == null) {
            finishQuietly()
            return
        }
        val card = account?.card
        val owedMinor = account?.let { -it.openingBalance } ?: 0L
        val date = if (route.id == 0L) todayProvider.today.value else card?.balanceDate
        val opened = CardSetupForm(
            id = route.id,
            name = handoff?.name ?: account?.name.orEmpty(),
            limitText = card?.creditLimit?.let { Money.toEditableText(it) }.orEmpty(),
            openingText = handoff?.openingText ?: if (owedMinor == 0L) "" else Money.toEditableSignedText(owedMinor),
            balanceDate = date,
            balanceDateRequired = route.id == 0L || date != null,
            statementDay = card?.cycle?.statementDay,
            dueAfterDays = card?.cycle?.paymentDueDays,
            defaultPaymentAccountId = card?.defaultPaymentAccountId,
            includeInTotal = handoff?.includeInTotal ?: account?.includeInTotal ?: true,
            archived = handoff?.archived ?: account?.archived ?: false,
        )
        setForm(opened)
    }

    private fun finishQuietly() {
        _form.value = null
        savedStateHandle.writeDraft(DRAFT_KEY, CardSetupDraft.serializer(), null)
        _finished.value = true
    }

    /** Closes a form opened in the other space and drops its draft; true when it did. */
    private fun closeFromOtherSpace(): Boolean {
        if (_form.value == null || openedInPrivate == inPrivateSpace()) return false
        finishQuietly()
        return true
    }

    private fun setForm(f: CardSetupForm?) {
        _form.value = f
        persist()
    }

    private fun edit(transform: (CardSetupForm) -> CardSetupForm) {
        if (closeFromOtherSpace()) return
        _form.update { it?.let(transform) }
        persist()
    }

    private fun persist() {
        val f = _form.value
        savedStateHandle.writeDraft(DRAFT_KEY, CardSetupDraft.serializer(), f?.toDraft(openedInPrivate))
    }

    // ---- field edits (each clears the error under its own field) ----

    fun setName(v: String) = edit { it.copy(name = v.take(MAX_NAME), nameError = null, saveError = null) }
    fun setLimit(v: String) = edit { it.copy(limitText = v.take(AmountExpression.MAX_LENGTH), limitError = null, saveError = null) }
    fun setOpening(v: String) = edit { it.copy(openingText = v.take(AmountExpression.MAX_LENGTH), openingError = null, saveError = null) }
    fun setBalanceDate(d: LocalDate?) = edit { it.copy(balanceDate = d, balanceDateError = null, saveError = null) }
    fun setStatementDay(day: Int?) = edit { it.copy(statementDay = day, statementDayError = null, dueAfterError = null, saveError = null) }
    fun setDueAfterDays(days: Int?) = edit { it.copy(dueAfterDays = days, statementDayError = null, dueAfterError = null, saveError = null) }
    fun setDefaultPaymentAccount(id: Long?) = edit { it.copy(defaultPaymentAccountId = id, paymentError = null, saveError = null) }
    fun setIncludeInTotal(v: Boolean) = edit { it.copy(includeInTotal = v) }
    fun setArchived(v: Boolean) = edit { it.copy(archived = v) }
    fun setPaymentExpanded(v: Boolean) = edit { it.copy(paymentExpanded = v) }

    /** Called when the limit field is left: a typed sum is replaced by its result. */
    fun commitLimit() = edit { f ->
        val r = AmountExpression.evaluate(f.limitText, allowNegative = false, maxFractionDigits = fractionDigits.value)
        if (r is ExpressionResult.Valid && r.wasExpression) f.copy(limitText = Money.toEditableText(r.minor)) else f
    }

    /** Called when the opening field is left: a typed sum is replaced by its result. */
    fun commitOpening() = edit { f ->
        val r = openingResult(f.openingText, fractionDigits.value)
        if (r is ExpressionResult.Valid && r.wasExpression) f.copy(openingText = Money.toEditableSignedText(r.minor)) else f
    }

    /** Live warning under the limit field; null while a sum is simply unfinished or the field is empty. */
    fun limitTypingWarning(text: String): String? =
        AmountExpression.evaluate(text, allowNegative = false, maxFractionDigits = fractionDigits.value)
            .let { if (it is ExpressionResult.Unfinished || it == ExpressionResult.Empty) null else amountMessage(it, fractionDigits.value, LIMIT_NOT_POSITIVE) }

    /** Live warning under the opening field; null while a sum is simply unfinished. */
    fun openingTypingWarning(text: String): String? =
        openingResult(text, fractionDigits.value).let { if (it is ExpressionResult.Unfinished) null else amountMessage(it, fractionDigits.value, null) }

    /** Empty means 0 (nothing owed). */
    private fun openingResult(text: String, digits: Int): ExpressionResult =
        AmountExpression.evaluate(text, allowNegative = true, maxFractionDigits = digits).let {
            if (it is ExpressionResult.Empty) ExpressionResult.Valid(0, rounded = false, wasExpression = false) else it
        }

    private fun amountMessage(result: ExpressionResult, digits: Int, notPositive: String?): String? = when {
        result is ExpressionResult.TooManyDecimals && digits == 0 -> NO_DECIMALS
        result is ExpressionResult.NotPositive && notPositive != null -> notPositive
        else -> amountWarning(result, digits)
    }

    // ---- Type field (D2.10) ----

    /**
     * Another type was picked: the JSON of the [AccountEditorHandoff] for the account dialog, with the owed amount
     * re-signed for the other type; the draft is dropped. Null (and the opening field's error) when the amount is not a valid
     * amount yet: the person stays on this screen. Null too for Credit card itself (no change).
     */
    fun changeType(type: AccountType): String? {
        if (type == AccountType.CREDIT_CARD) return null
        if (closeFromOtherSpace()) return null
        val f = _form.value ?: return null
        val resigned = resignOpeningText(f.openingText)
        if (resigned == null) {
            val message = amountMessage(openingResult(f.openingText, Money.MAX_FRACTION_DIGITS), Money.MAX_FRACTION_DIGITS, null) ?: "Enter a valid amount"
            edit { it.copy(openingError = message) }
            return null
        }
        val json = AccountEditorHandoff(
            id = f.id, name = f.name, type = type.name, openingText = resigned,
            includeInTotal = f.includeInTotal, archived = f.archived,
        ).encode()
        savedStateHandle.writeDraft(DRAFT_KEY, CardSetupDraft.serializer(), null)
        return json
    }

    // ---- Save and Delete ----

    fun save() {
        if (closeFromOtherSpace()) return
        val f = _form.value ?: return
        if (f.saving) return
        _form.value = f.copy(saving = true, saveError = null)
        viewModelScope.launch {
            val digits = runCatching { MoneyFormatter(currencyProvider.currencyCode.first()).fractionDigits }.getOrDefault(fractionDigits.value)
            val sources = runCatching { repository.observePaymentSources().first() }.getOrNull()
            val checked = validate(f, digits, sources, todayProvider.today.value)
            if (checked.second) {
                _form.value = checked.first.copy(saving = false)
                persist()
                return@launch
            }
            try {
                repository.save(buildAccount(f, digits))
                savedStateHandle.writeDraft(DRAFT_KEY, CardSetupDraft.serializer(), null)
                userMessages.show(if (f.isNew) "Card added" else "Card updated")
                // saving stays true: the screen is closing and a second tap must not save again.
                _finished.value = true
            } catch (ex: IntegrityException) {
                _form.update { it?.copy(saving = false, saveError = ex.message ?: "Could not save the card") }
            }
        }
    }

    /** The form with its errors filled in, and whether there is any. */
    private fun validate(f: CardSetupForm, digits: Int, sources: List<Account>?, today: LocalDate): Pair<CardSetupForm, Boolean> {
        val nameError = if (f.name.isBlank()) "Enter a name" else null
        val limitError = limitMinor(f.limitText, digits).second
        val openingError = openingMinor(f.openingText, digits).second
        val balanceDateError = when {
            f.balanceDate == null && f.balanceDateRequired -> "Choose the balance date."
            f.balanceDate != null && f.balanceDate.isAfter(today) -> "The balance date cannot be after today."
            else -> null
        }
        val half = (f.statementDay == null) != (f.dueAfterDays == null)
        val statementDayError = if (half && f.statementDay == null) CARD_CYCLE_ERROR else null
        val dueAfterError = if (half && f.dueAfterDays == null) CARD_CYCLE_ERROR else null
        val paymentError = f.defaultPaymentAccountId?.let { id ->
            if (sources != null && sources.none { it.id == id }) "Choose an active Cash, Savings, Current or Other account, or None." else null
        }
        val any = listOf(nameError, limitError, openingError, balanceDateError, statementDayError, dueAfterError, paymentError).any { it != null }
        val errors = f.copy(
            nameError = nameError, limitError = limitError, openingError = openingError, balanceDateError = balanceDateError,
            statementDayError = statementDayError, dueAfterError = dueAfterError, paymentError = paymentError,
            paymentExpanded = f.paymentExpanded || paymentError != null,
        )
        return errors to any
    }

    /** The limit in minor units (null when empty) and its error. */
    private fun limitMinor(text: String, digits: Int): Pair<Long?, String?> {
        val r = AmountExpression.evaluate(text, allowNegative = false, maxFractionDigits = digits)
        return when (r) {
            is ExpressionResult.Empty -> null to null
            is ExpressionResult.Valid -> r.minor to null
            else -> null to (amountMessage(r, digits, LIMIT_NOT_POSITIVE) ?: "Enter a valid amount")
        }
    }

    /** What is owed in minor units (0 when empty; negative = in credit) and its error. */
    private fun openingMinor(text: String, digits: Int): Pair<Long?, String?> {
        val r = openingResult(text, digits)
        return if (r is ExpressionResult.Valid) r.minor to null else null to (amountMessage(r, digits, null) ?: "Enter a valid amount")
    }

    private fun buildAccount(f: CardSetupForm, digits: Int): Account {
        val owed = requireNotNull(openingMinor(f.openingText, digits).first)
        val cycle = if (f.statementDay != null && f.dueAfterDays != null) BillingCycle(f.statementDay, f.dueAfterDays) else null
        return Account(
            id = f.id,
            name = f.name,
            type = AccountType.CREDIT_CARD,
            openingBalance = -owed,
            includeInTotal = f.includeInTotal,
            archived = f.archived,
            card = CardDetails(
                creditLimit = limitMinor(f.limitText, digits).first,
                balanceDate = f.balanceDate,
                cycle = cycle,
                defaultPaymentAccountId = f.defaultPaymentAccountId,
            ),
        )
    }

    fun deleteEditing() {
        if (closeFromOtherSpace()) return
        val f = _form.value ?: return
        if (f.isNew) return
        viewModelScope.launch {
            if (repository.deleteIfUnused(f.id)) {
                savedStateHandle.writeDraft(DRAFT_KEY, CardSetupDraft.serializer(), null)
                userMessages.show("Account deleted")
                _finished.value = true
            } else {
                userMessages.show("This account has saved records. Archive it instead to hide it.")
            }
        }
    }

    private fun CardSetupForm.toDraft(privateSpace: Boolean) = CardSetupDraft(
        id = id, name = name, limitText = limitText, openingText = openingText, balanceDate = balanceDate?.toString(),
        balanceDateRequired = balanceDateRequired, statementDay = statementDay, dueAfterDays = dueAfterDays,
        defaultPaymentAccountId = defaultPaymentAccountId, includeInTotal = includeInTotal, archived = archived,
        paymentExpanded = paymentExpanded, privateSpace = privateSpace,
    )

    private fun CardSetupDraft.toForm() = CardSetupForm(
        id = id, name = name, limitText = limitText, openingText = openingText,
        balanceDate = balanceDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        balanceDateRequired = balanceDateRequired, statementDay = statementDay, dueAfterDays = dueAfterDays,
        defaultPaymentAccountId = defaultPaymentAccountId, includeInTotal = includeInTotal, archived = archived,
        paymentExpanded = paymentExpanded,
    )

    companion object {
        const val DRAFT_KEY = "card_setup"
        const val NO_DECIMALS = "This currency has no decimals"
        const val LIMIT_NOT_POSITIVE = "Credit limit must be more than 0."
        private const val MAX_NAME = 60
    }
}
