package com.homebudget.app.ui.accounts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RuleUse
import com.homebudget.app.data.repository.RulesUseAccountException
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import com.homebudget.app.domain.investment.InvestmentRepository
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.finance.OpeningSign
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.AmountParseResult
import com.homebudget.app.domain.money.AmountParser
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/**
 * One account row. [owed] is set for credit cards only (D2.1: [FinanceRules.cardOwed] of the balance, 0 when nothing is
 * owed); a positive card balance is "in credit" ([inCredit]). [nextDue] is the forecast payment due date of an
 * ACTIVE card with a billing cycle (D2.6); [canRecordPayment] is true only for an active card (D2.9).
 */
data class AccountWithBalance(
    val account: Account,
    val balance: Long,
    val currentValueMinor: Long? = null,
    val contributionsBalance: Long = balance,
    val owed: Long? = null,
    val nextDue: LocalDate? = null,
    val canRecordPayment: Boolean = false,
    /** Last closed statement of an active card; null for any other account. */
    val statement: CardStatementFigures? = null,
    /** The statement's due date when it has passed and an amount is still unpaid. */
    val wasDue: LocalDate? = null,
) {
    /** The amount a card is in credit (positive balance); null for other accounts and for a card that owes or is at 0. */
    val inCredit: Long? get() = if (owed != null && balance > 0) balance else null

    /**
     * Investment gain (positive) or loss on the adjusted value (D2.3, D2.5): the balance, which is the saved value
     * plus the transfers dated after it, minus the ledger ([contributionsBalance]). Null without a saved value.
     */
    val gainLoss: Long? get() =
        if (account.type == AccountType.INVESTMENT && currentValueMinor != null) {
            FinanceRules.investmentGain(balance, contributionsBalance)
        } else {
            null
        }
}

/** "3 accounts" / "1 account" for Bank Accounts; "2 cards" / "1 card" for the card groups (active accounts only). */
fun AccountGroup.countText(count: Int): String = when (this) {
    AccountGroup.BANK -> if (count == 1) "1 account" else "$count accounts"
    AccountGroup.CARDS, AccountGroup.GIFT, AccountGroup.RELOADABLE -> if (count == 1) "1 card" else "$count cards"
}

/** The main screen row of a group: how many active accounts it has and their [balance] ([FinanceRules.groupBalance]). */
data class AccountGroupSummary(val group: AccountGroup, val count: Int, val balance: Long) {
    val countText: String get() = group.countText(count)

    /** What TalkBack reads for the row before its amount: "Bank Accounts, 3 accounts". */
    val spoken: String get() = "${group.title}, $countText"
}

data class AccountsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val active: List<AccountWithBalance> = emptyList(),
    val archived: List<AccountWithBalance> = emptyList(),
    val total: Long = 0,
    /** The account chosen with "Set as default"; null while the first-active-account fallback applies. */
    val defaultAccountId: Long? = null,
) {
    fun activeIn(group: AccountGroup): List<AccountWithBalance> = active.filter { AccountGroup.of(it.account.type) == group }
    fun archivedIn(group: AccountGroup): List<AccountWithBalance> = archived.filter { AccountGroup.of(it.account.type) == group }

    /** The group rows of the main screen: always both, also with no accounts. */
    val groups: List<AccountGroupSummary>
        get() = listOf(AccountGroup.BANK, AccountGroup.CARDS).map { g ->
            val rows = activeIn(g)
            val balances = rows.associate { it.account.id to it.balance }
            AccountGroupSummary(g, rows.size, FinanceRules.groupBalance(rows.map { it.account }, balances))
        }
}

/**
 * "Move repeating entries?" (M031-04): shown when the type is changed to Investment while [rules] use the account.
 * [targets] are the accounts they can move to (empty: "Add another account first"); [targetId] is the one picked.
 */
data class MoveRulesPrompt(
    val accountName: String,
    val rules: List<RuleUse>,
    val targets: List<Account>,
    val targetId: Long?,
)

/**
 * Editor state. For credit cards the user enters the amount OWED as a positive number
 * ([openingText]); it is stored as a negative opening balance.
 */
data class AccountEditorState(
    val id: Long = 0,
    val name: String = "",
    val type: AccountType = AccountType.SAVINGS,
    val openingText: String = "",
    val includeInTotal: Boolean = true,
    val archived: Boolean = false,
    val nameError: String? = null,
    val openingError: String? = null,
) {
    val isNew: Boolean get() = id == 0L
}

/**
 * The account editor as saved state: typed text (a sum included), choices and which account is open.
 * [privateSpace] is the space it was typed in, so a private draft is never restored into the shared space.
 */
@Serializable
internal data class AccountEditorDraft(
    val id: Long = 0,
    val name: String = "",
    val type: String = AccountType.SAVINGS.name,
    val openingText: String = "",
    val includeInTotal: Boolean = true,
    val archived: Boolean = false,
    val privateSpace: Boolean = false,
)

/** The date used when a caller passes no [TodayProvider] (older tests): the system date, read once. The app always injects the real one. */
private object SystemToday : TodayProvider {
    override val today: StateFlow<LocalDate> = MutableStateFlow(LocalDate.now()).asStateFlow()
    override fun tick() = Unit
}

@HiltViewModel
class AccountsViewModel @Inject constructor(
    private val repository: AccountRepository,
    private val investments: InvestmentRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    private val todayProvider: TodayProvider = SystemToday,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
) : ViewModel() {

    /** Today's date for due dates and the value dialog ("Value on <date>"); moves on after midnight. */
    val today: StateFlow<LocalDate> = todayProvider.today

    /** Decimals the current currency allows in an opening balance (0 or 2, D2.2). */
    private val fractionDigits: StateFlow<Int> = currencyProvider.currencyCode
        .map { MoneyFormatter(it).fractionDigits }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY).fractionDigits)

    private class Loaded(
        val accounts: List<Account>,
        val balances: Map<Long, Long>,
        val ledgerBalances: Map<Long, Long>,
        val values: Map<Long, Long>,
        val defaultId: Long?,
    )

    val state: StateFlow<AccountsUiState> = combine(
        combine(
            repository.observeAccounts(),
            repository.observeBalances(),
            repository.observeLedgerBalances(),
            investments.observeLatestValues(),
            repository.storedDefaultAccountId(),
        ) { accounts, balances, ledgerBalances, values, defaultId ->
            Loaded(accounts, balances, ledgerBalances, values.associate { it.accountId to it.valueMinor }, defaultId)
        },
        repository.observeCardStatements(todayProvider.today),
        todayProvider.today,
    ) { loaded, statements, day ->
        val rows = loaded.accounts.map { account ->
            val balance = loaded.balances[account.id] ?: account.openingBalance
            val card = account.type == AccountType.CREDIT_CARD
            val active = !account.archived
            AccountWithBalance(
                account = account,
                balance = balance,
                currentValueMinor = loaded.values[account.id],
                contributionsBalance = loaded.ledgerBalances[account.id] ?: account.openingBalance,
                owed = if (card) FinanceRules.cardOwed(balance) else null,
                nextDue = if (card && active) account.card?.cycle?.let { FinanceRules.nextDueDate(it, day) } else null,
                canRecordPayment = card && active,
                statement = statements[account.id],
                wasDue = statements[account.id]?.let { FinanceRules.wasDueDate(it, day) },
            )
        }
        AccountsUiState(
            loading = false,
            active = rows.filter { !it.account.archived },
            archived = rows.filter { it.account.archived },
            total = FinanceRules.totalBalance(loaded.accounts, loaded.balances),
            defaultAccountId = loaded.defaultId,
        )
    }
        .catch { emit(AccountsUiState(loading = false, error = "Could not load accounts")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())

    private val _editor = MutableStateFlow<AccountEditorState?>(null)
    val editor: StateFlow<AccountEditorState?> = _editor.asStateFlow()

    /** "Move repeating entries?" (M031-04) while it is showing over the editor; not kept over a rotation (Save shows it again). */
    private val _movePrompt = MutableStateFlow<MoveRulesPrompt?>(null)
    val movePrompt: StateFlow<MoveRulesPrompt?> = _movePrompt.asStateFlow()

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the open editor was opened in; a later change of space must not re-stamp its draft. */
    private var editorInPrivateSpace = false

    private fun openEditor(e: AccountEditorState) {
        editorInPrivateSpace = inPrivateSpace()
        setEditor(e)
    }

    /** Closes an editor opened in the other space and drops its draft; true when it did. */
    private fun closeEditorFromOtherSpace(): Boolean {
        if (_editor.value == null || editorInPrivateSpace == inPrivateSpace()) return false
        setEditor(null)
        return true
    }

    private fun setEditor(e: AccountEditorState?) {
        _editor.value = e
        if (e == null) _movePrompt.value = null
        persistEditor()
    }

    private fun editEditor(transform: (AccountEditorState) -> AccountEditorState) {
        if (closeEditorFromOtherSpace()) return
        _editor.update { it?.let(transform) }
        persistEditor()
    }

    private fun persistEditor() {
        val e = _editor.value
        savedStateHandle.writeDraft(
            EDITOR_KEY,
            AccountEditorDraft.serializer(),
            e?.let { AccountEditorDraft(it.id, it.name, it.type.name, it.openingText, it.includeInTotal, it.archived, editorInPrivateSpace) },
        )
    }

    init {
        // After rotation or process death the editor comes back from the saved state. A draft from the other
        // space is dropped; an account that no longer exists closes the editor quietly.
        val draft = savedStateHandle.readDraft(EDITOR_KEY, AccountEditorDraft.serializer())
        val type = draft?.let { d -> AccountType.entries.firstOrNull { it.name == d.type } }
        when {
            draft == null || type == null || draft.privateSpace != inPrivateSpace() -> savedStateHandle.writeDraft(EDITOR_KEY, AccountEditorDraft.serializer(), null)
            else -> {
                editorInPrivateSpace = draft.privateSpace
                val restored = AccountEditorState(
                    id = draft.id, name = draft.name, type = type, openingText = draft.openingText,
                    includeInTotal = draft.includeInTotal, archived = draft.archived,
                )
                if (draft.id == 0L) {
                    _editor.value = restored
                } else {
                    viewModelScope.launch {
                        val exists = runCatching { repository.observeAccounts().first().any { it.id == draft.id } }.getOrDefault(false)
                        if (exists && _editor.value == null && draft.privateSpace == inPrivateSpace()) _editor.value = restored
                        persistEditor()
                    }
                }
            }
        }
    }

    /** True while the "Choose a new default account" dialog is showing after the default was archived. */
    private val _choosingNewDefault = MutableStateFlow(false)
    val choosingNewDefault: StateFlow<Boolean> = _choosingNewDefault.asStateFlow()

    init {
        viewModelScope.launch { spaceProvider.current.collect { closeEditorFromOtherSpace() } }
        // The default account question lists the accounts of one space, so it closes when the space changes.
        viewModelScope.launch { spaceProvider.current.drop(1).collect { _choosingNewDefault.value = false } }
    }

    fun setDefault(accountId: Long) {
        viewModelScope.launch {
            try {
                repository.setDefaultAccount(accountId)
                _choosingNewDefault.value = false
                userMessages.show("Default account updated")
            } catch (ex: IntegrityException) {
                userMessages.show(ex.message ?: "Could not set the default account")
            }
        }
    }

    /** Skip: forget the archived default so the first active account is preselected again. */
    fun skipNewDefault() {
        _choosingNewDefault.value = false
        viewModelScope.launch { repository.clearDefaultAccount() }
    }

    fun startCreate() { openEditor(AccountEditorState()) }

    fun startEdit(a: Account) {
        val shown = OpeningSign.shown(a.openingBalance, a.type)
        openEditor(
            AccountEditorState(
                id = a.id, name = a.name, type = a.type,
                openingText = if (shown == 0L) "" else Money.toEditableSignedText(shown),
                includeInTotal = a.includeInTotal, archived = a.archived,
            ),
        )
    }

    fun dismissEditor() { setEditor(null) }
    fun updateEditor(transform: (AccountEditorState) -> AccountEditorState) = editEditor(transform)

    /**
     * The card screen's Type field picked another type (D2.10): opens the dialog with the typed values. [json] is the
     * [AccountEditorHandoff] (its opening text is already in the dialog's sign); the caller then calls
     * `onAccountHandoffHandled`. Unreadable text changes nothing.
     */
    fun applyHandoff(json: String?) {
        val handoff = AccountEditorHandoff.decode(json) ?: return
        val type = AccountType.entries.firstOrNull { it.name == handoff.type }?.takeIf { it != AccountType.CREDIT_CARD }
            ?: AccountType.SAVINGS
        openEditor(
            AccountEditorState(
                id = handoff.id, name = handoff.name, type = type, openingText = handoff.openingText,
                includeInTotal = handoff.includeInTotal, archived = handoff.archived,
            ),
        )
    }

    /**
     * The Type choice of the dialog. Picking Credit card closes the dialog and returns the [AccountEditorHandoff] JSON
     * for the card screen (name and typed opening value, re-signed with [resignOpeningText]); while the opening field
     * holds an invalid or unfinished amount the type stays and the field shows its error. Any other pick sets the type;
     * leaving a card (an old draft) re-signs the shown value the same way (D2.1). Null = nothing to open.
     */
    fun chooseType(type: AccountType): String? {
        if (closeEditorFromOtherSpace()) return null
        val e = _editor.value ?: return null
        if (type == e.type) return null
        val flipsSign = (type == AccountType.CREDIT_CARD) != (e.type == AccountType.CREDIT_CARD)
        val openingText = if (flipsSign) {
            resignOpeningText(e.openingText) ?: run {
                val message = openingMessage(openingResult(e.openingText)) ?: "Enter a valid amount"
                setEditor(e.copy(openingError = message))
                return null
            }
        } else {
            e.openingText
        }
        if (type == AccountType.CREDIT_CARD) {
            val json = AccountEditorHandoff(
                id = e.id, name = e.name, type = AccountType.CREDIT_CARD.name, openingText = openingText,
                includeInTotal = e.includeInTotal, archived = e.archived,
            ).encode()
            setEditor(null)
            return json
        }
        editEditor { it.copy(type = type, openingText = openingText, openingError = null) }
        return null
    }

    /** The opening text as a sum result with the currency's decimals; empty means 0, as before. */
    private fun openingResult(text: String): ExpressionResult =
        AmountExpression.evaluate(text, allowNegative = true, maxFractionDigits = fractionDigits.value).let {
            if (it is ExpressionResult.Empty) ExpressionResult.Valid(0, rounded = false, wasExpression = false) else it
        }

    /** The message for a refused opening amount; a fraction in a 0-decimal currency has its own wording (D2.2). */
    private fun openingMessage(result: ExpressionResult): String? =
        if (result is ExpressionResult.TooManyDecimals && fractionDigits.value == 0) NO_DECIMALS else amountWarning(result, fractionDigits.value)

    /** Live warning under the opening balance field; null while a sum is simply unfinished. */
    fun openingTypingWarning(text: String): String? =
        openingResult(text).let { if (it is ExpressionResult.Unfinished) null else openingMessage(it) }

    /** Called when the opening balance field is left: a typed sum is replaced by its result. */
    fun commitOpening() = editEditor { e ->
        val r = openingResult(e.openingText)
        if (r is ExpressionResult.Valid && r.wasExpression) e.copy(openingText = Money.toEditableSignedText(r.minor)) else e
    }

    fun saveEditor() = submitEditor(moveRulesTo = null)

    /** Move and change type: saves with the repeating entries moved to the account picked in the prompt. */
    fun confirmMove() {
        val target = _movePrompt.value?.targetId ?: return
        submitEditor(moveRulesTo = target)
    }

    fun chooseMoveTarget(accountId: Long) { _movePrompt.update { p -> p?.copy(targetId = accountId) } }

    /** Cancel (or OK when there is no other account): the dialog stays open with its typed values and the old type. */
    fun dismissMovePrompt() { _movePrompt.value = null }

    /** A save (or Move and change type) is running; a second tap is ignored until it ends. */
    private var submitting = false

    private fun submitEditor(moveRulesTo: Long?) {
        if (submitting) return
        if (closeEditorFromOtherSpace()) return
        val e = _editor.value ?: return
        val nameError = if (e.name.isBlank()) "Enter a name" else null
        val result = openingResult(e.openingText)
        val entered = (result as? ExpressionResult.Valid)?.minor
        val openingError = when {
            entered == null -> openingMessage(result)
            e.type == AccountType.INVESTMENT && entered < 0 -> "Investment contributions cannot start below zero."
            else -> null
        }
        if (nameError != null || openingError != null || entered == null) {
            setEditor(e.copy(nameError = nameError, openingError = openingError))
            return
        }
        val opening = OpeningSign.stored(entered, e.type)
        val archivingDefault = e.archived && !e.isNew && state.value.defaultAccountId == e.id
        submitting = true
        viewModelScope.launch {
            try {
                // The editor has no expiry date field: a gift or reloadable card keeps the stored one.
                val expiresOn = if (e.isNew || !e.type.isStoredValueCard) {
                    null
                } else {
                    repository.observeAccounts().first().firstOrNull { it.id == e.id }?.expiresOn
                }
                repository.save(
                    Account(e.id, e.name, e.type, opening, e.includeInTotal, e.archived, expiresOn = expiresOn),
                    moveRulesTo,
                )
                setEditor(null)
                userMessages.show(if (e.isNew) "Account added" else "Account updated")
                if (archivingDefault) _choosingNewDefault.value = true
            } catch (ex: RulesUseAccountException) {
                showMovePrompt(e, ex.rules)
            } catch (ex: IntegrityException) {
                _movePrompt.value = null
                val message = ex.message
                val aboutOpening = message != null && (
                    message.startsWith("This currency has no decimals") ||
                        message.startsWith("Investment contributions") ||
                        message.startsWith("Opening balance")
                    )
                editEditor { if (aboutOpening) it.copy(openingError = message) else it.copy(nameError = message) }
            } finally {
                // After a success the editor is already closed, so a late second tap finds nothing to submit.
                submitting = false
            }
        }
    }

    /** Lists the entries and the accounts they can move to: active, not Investment, not this account (M031-04). */
    private suspend fun showMovePrompt(e: AccountEditorState, rules: List<RuleUse>) {
        val targets = runCatching { repository.observeAccounts().first() }.getOrDefault(emptyList())
            .filter { !it.archived && it.type != AccountType.INVESTMENT && it.id != e.id }
        // A gift or reloadable card can be picked, but is never picked for the person.
        val preferred = state.value.defaultAccountId?.takeIf { id -> targets.any { it.id == id && !it.type.isStoredValueCard } }
            ?: targets.firstOrNull { !it.type.isStoredValueCard }?.id
        _movePrompt.value = MoveRulesPrompt(e.name.trim(), rules, targets, preferred)
    }

    fun deleteEditing() {
        if (closeEditorFromOtherSpace()) return
        val e = _editor.value ?: return
        viewModelScope.launch {
            if (repository.deleteIfUnused(e.id)) {
                setEditor(null)
                userMessages.show("Account deleted")
            } else {
                userMessages.show("This account has saved records. Archive it instead to hide it.")
            }
        }
    }

    fun saveInvestmentValue(accountId: Long, valueText: String, fractionDigits: Int): Boolean {
        val parsed = AmountParser.parse(valueText, fractionDigits)
        val valid = (parsed as? AmountParseResult.Valid)?.minor
            ?.takeIf { it in 0L..Money.MAX_AMOUNT }
        if (valid == null) {
            userMessages.show(
                if (parsed is AmountParseResult.TooManyDecimals && fractionDigits == 0) NO_DECIMALS else "Enter a valid investment value.",
            )
            return false
        }
        viewModelScope.launch {
            try {
                investments.recordValue(accountId, valid)
                userMessages.show("Investment value saved")
            } catch (e: IntegrityException) {
                userMessages.show(e.message ?: "Could not save investment value.")
            }
        }
        return true
    }

    private companion object {
        const val EDITOR_KEY = "accounts_editor"
        const val NO_DECIMALS = "This currency has no decimals"
    }
}
