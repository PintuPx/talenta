package com.homebudget.app.ui.accounts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import com.homebudget.app.domain.investment.InvestmentRepository
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.AmountParseResult
import com.homebudget.app.domain.money.AmountParser
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountWithBalance(
    val account: Account,
    val balance: Long,
    val currentValueMinor: Long? = null,
    val contributionsBalance: Long = balance,
)

data class AccountsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val active: List<AccountWithBalance> = emptyList(),
    val archived: List<AccountWithBalance> = emptyList(),
    val total: Long = 0,
    /** The account chosen with "Set as default"; null while the first-active-account fallback applies. */
    val defaultAccountId: Long? = null,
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

@HiltViewModel
class AccountsViewModel @Inject constructor(
    private val repository: AccountRepository,
    private val investments: InvestmentRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    val state: StateFlow<AccountsUiState> = combine(
        repository.observeAccounts(),
        repository.observeBalances(),
        repository.observeLedgerBalances(),
        investments.observeLatestValues(),
        repository.storedDefaultAccountId(),
    ) { accounts, balances, ledgerBalances, values, defaultId ->
        val latestValues = values.associateBy { it.accountId }
        val rows = accounts.map { account ->
            AccountWithBalance(
                account,
                balances[account.id] ?: account.openingBalance,
                latestValues[account.id]?.valueMinor,
                ledgerBalances[account.id] ?: account.openingBalance,
            )
        }
        AccountsUiState(
            loading = false,
            active = rows.filter { !it.account.archived },
            archived = rows.filter { it.account.archived },
            total = FinanceRules.totalBalance(accounts, balances),
            defaultAccountId = defaultId,
        )
    }
        .catch { emit(AccountsUiState(loading = false, error = "Could not load accounts")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())

    private val _editor = MutableStateFlow<AccountEditorState?>(null)
    val editor: StateFlow<AccountEditorState?> = _editor.asStateFlow()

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
        val shown = if (a.type == AccountType.CREDIT_CARD) -a.openingBalance else a.openingBalance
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

    /** The opening text as a sum result; empty means 0, as before. */
    private fun openingResult(text: String): ExpressionResult =
        AmountExpression.evaluate(text, allowNegative = true, maxFractionDigits = 2).let {
            if (it is ExpressionResult.Empty) ExpressionResult.Valid(0, rounded = false, wasExpression = false) else it
        }

    /** Live warning under the opening balance field; null while a sum is simply unfinished. */
    fun openingTypingWarning(text: String): String? =
        openingResult(text).let { if (it is ExpressionResult.Unfinished) null else amountWarning(it, 2) }

    /** Called when the opening balance field is left: a typed sum is replaced by its result. */
    fun commitOpening() = editEditor { e ->
        val r = openingResult(e.openingText)
        if (r is ExpressionResult.Valid && r.wasExpression) e.copy(openingText = Money.toEditableSignedText(r.minor)) else e
    }

    fun saveEditor() {
        if (closeEditorFromOtherSpace()) return
        val e = _editor.value ?: return
        val nameError = if (e.name.isBlank()) "Enter a name" else null
        val result = openingResult(e.openingText)
        val entered = (result as? ExpressionResult.Valid)?.minor
        val openingError = when {
            entered == null -> amountWarning(result, 2)
            e.type == AccountType.INVESTMENT && entered < 0 -> "Investment contributions cannot start below zero."
            else -> null
        }
        if (nameError != null || openingError != null || entered == null) {
            setEditor(e.copy(nameError = nameError, openingError = openingError))
            return
        }
        val opening = if (e.type == AccountType.CREDIT_CARD) -entered else entered
        val archivingDefault = e.archived && !e.isNew && state.value.defaultAccountId == e.id
        viewModelScope.launch {
            try {
                repository.save(Account(e.id, e.name, e.type, opening, e.includeInTotal, e.archived))
                setEditor(null)
                userMessages.show(if (e.isNew) "Account added" else "Account updated")
                if (archivingDefault) _choosingNewDefault.value = true
            } catch (ex: IntegrityException) {
                editEditor { it.copy(nameError = ex.message) }
            }
        }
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
            userMessages.show("Enter a valid investment value.")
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
    }
}
