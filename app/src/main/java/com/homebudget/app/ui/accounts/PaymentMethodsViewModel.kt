package com.homebudget.app.ui.accounts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

data class PaymentMethodsUiState(
    val loading: Boolean = true,
    /** While [editor] is open, the message of that form; else why the methods could not be loaded. */
    val error: String? = null,
    val active: List<PaymentMethod> = emptyList(),
    val inactive: List<PaymentMethod> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val editor: PaymentMethodEditor? = null,
)

/**
 * The Add or Edit form, also the saved draft. [type] is a [PaymentMethodType] name, "" until picked.
 * [privateSpace] is the space it was typed in, so a private draft is never restored into the shared space.
 */
@Serializable
data class PaymentMethodEditor(
    val id: Long = 0,
    val name: String = "",
    val type: String = "",
    val accountIds: Set<Long> = emptySet(),
    val openedFromAccountId: Long? = null,
    val makeDefault: Boolean = false,
    val active: Boolean = true,
    val privateSpace: Boolean = false,
)

@HiltViewModel
class PaymentMethodsViewModel @Inject constructor(
    private val repository: PaymentMethodRepository,
    accountRepository: AccountRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private data class Data(
        val loading: Boolean = true,
        val error: String? = null,
        val methods: List<PaymentMethod> = emptyList(),
        val accounts: List<Account> = emptyList(),
    )

    private val data: StateFlow<Data> = combine(
        repository.observeMethods(),
        accountRepository.observeAccounts(),
    ) { methods, accounts -> Data(loading = false, methods = methods, accounts = accounts) }
        .catch { emit(Data(loading = false, error = "Could not load payment methods")) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Data())

    private val editor = MutableStateFlow<PaymentMethodEditor?>(null)
    private val formError = MutableStateFlow<String?>(null)

    val state: StateFlow<PaymentMethodsUiState> = combine(data, editor, formError) { loaded, form, message ->
        PaymentMethodsUiState(
            loading = loaded.loading,
            error = if (form != null) message ?: loaded.error else loaded.error,
            active = loaded.methods.filter { it.active },
            inactive = loaded.methods.filter { !it.active },
            accounts = loaded.accounts,
            editor = form,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PaymentMethodsUiState())

    /** A save or delete is running; a second tap is ignored until it ends. */
    private var submitting = false

    init {
        val draft = savedStateHandle.readDraft(EDITOR_KEY, PaymentMethodEditor.serializer())
        if (draft == null || draft.privateSpace != inPrivateSpace()) {
            close()
        } else {
            editor.value = draft
            if (draft.id != 0L) {
                viewModelScope.launch {
                    // A method that no longer exists closes the form quietly.
                    val loaded = data.first { !it.loading }
                    if (loaded.error == null && loaded.methods.none { it.id == draft.id } && editor.value?.id == draft.id) close()
                }
            }
        }
        viewModelScope.launch {
            spaceProvider.current.collect { closeEditorFromOtherSpace() }
        }
    }

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private fun closeEditorFromOtherSpace(): Boolean {
        val form = editor.value ?: return false
        if (form.privateSpace == inPrivateSpace()) return false
        close()
        return true
    }

    private fun stored(id: Long): PaymentMethod? = data.value.methods.firstOrNull { it.id == id }

    private fun open(form: PaymentMethodEditor) {
        savedStateHandle.writeDraft(START_KEY, PaymentMethodEditor.serializer(), form)
        set(form)
    }

    private fun set(form: PaymentMethodEditor) {
        formError.value = null
        editor.value = form
        savedStateHandle.writeDraft(EDITOR_KEY, PaymentMethodEditor.serializer(), form)
    }

    private fun close() {
        editor.value = null
        formError.value = null
        savedStateHandle.writeDraft(EDITOR_KEY, PaymentMethodEditor.serializer(), null)
        savedStateHandle.writeDraft(START_KEY, PaymentMethodEditor.serializer(), null)
    }

    private fun edit(transform: (PaymentMethodEditor) -> PaymentMethodEditor) {
        if (closeEditorFromOtherSpace()) return
        val form = editor.value ?: return
        set(transform(form))
    }

    fun openNew(openedFromAccountId: Long? = null) {
        open(
            PaymentMethodEditor(
                accountIds = setOfNotNull(openedFromAccountId),
                openedFromAccountId = openedFromAccountId,
                privateSpace = inPrivateSpace(),
            ),
        )
    }

    /** [openedFromAccountId] is null from "Not linked to an account", which hides "Make default for". */
    fun openEdit(id: Long, openedFromAccountId: Long? = null) {
        val method = stored(id) ?: return
        open(
            PaymentMethodEditor(
                id = method.id,
                name = method.name,
                type = method.type.name,
                accountIds = method.accountIds,
                openedFromAccountId = openedFromAccountId,
                makeDefault = openedFromAccountId != null && openedFromAccountId in method.defaultAccountIds,
                active = method.active,
                privateSpace = inPrivateSpace(),
            ),
        )
    }

    fun setName(name: String) = edit { it.copy(name = name.take(PaymentMethodRules.MAX_NAME)) }

    fun setType(type: PaymentMethodType) = edit { it.copy(type = type.name) }

    /** The last linked account stays ticked, unless the stored method already has none (S4). */
    fun toggleAccount(accountId: Long) = edit { form ->
        if (accountId in form.accountIds) {
            if (form.accountIds.size == 1 && needsAccount(form)) {
                form
            } else {
                form.copy(
                    accountIds = form.accountIds - accountId,
                    makeDefault = form.makeDefault && accountId != form.openedFromAccountId,
                )
            }
        } else {
            form.copy(accountIds = form.accountIds + accountId)
        }
    }

    private fun needsAccount(form: PaymentMethodEditor): Boolean =
        form.id == 0L || stored(form.id)?.accountIds?.isEmpty() != true

    fun setDefault(makeDefault: Boolean) = edit { it.copy(makeDefault = makeDefault) }

    fun setActive(active: Boolean) = edit { it.copy(active = active) }

    /** True when the open form differs from how it was opened, so leaving it asks first. */
    fun hasChanges(): Boolean {
        val form = editor.value ?: return false
        return form != savedStateHandle.readDraft(START_KEY, PaymentMethodEditor.serializer())
    }

    fun dismiss() = close()

    fun save() {
        if (submitting || closeEditorFromOtherSpace()) return
        val form = editor.value ?: return
        if (data.value.loading) return
        val method = if (form.id == 0L) null else stored(form.id)
        if (form.id != 0L && method == null) {
            formError.value = "This payment method no longer exists."
            return
        }
        val type = PaymentMethodType.entries.firstOrNull { it.name == form.type }
        val problem = PaymentMethodRules.nameProblem(form.name)
            ?: when {
                type == null -> "Choose a type."
                form.accountIds.isEmpty() && needsAccount(form) -> "Choose at least one account."
                else -> null
            }
        if (problem != null || type == null) {
            formError.value = problem
            return
        }
        val base = method ?: PaymentMethod(name = "", type = type)
        val changed = base.copy(
            name = form.name.trim(),
            type = type,
            active = form.active,
            accountIds = form.accountIds,
            defaultAccountIds = defaultsFor(form, method),
        )
        submit(failure = "Could not save the payment method.") {
            repository.save(changed)
            close()
            userMessages.show(if (form.id == 0L) "Payment method added" else "Payment method updated")
        }
    }

    /**
     * The stored defaults that are still linked, with the account the form was opened from added or removed.
     * An inactive method is no default, and an archived account has none.
     */
    private fun defaultsFor(form: PaymentMethodEditor, method: PaymentMethod?): Set<Long> {
        if (!form.active) return emptySet()
        var defaults = method?.defaultAccountIds.orEmpty().intersect(form.accountIds)
        val opened = form.openedFromAccountId
        if (opened != null) {
            defaults = if (form.makeDefault && opened in form.accountIds) defaults + opened else defaults - opened
        }
        val archived = data.value.accounts.filter { it.archived }.map { it.id }.toSet()
        return defaults - archived
    }

    fun delete() {
        if (submitting || closeEditorFromOtherSpace()) return
        val id = editor.value?.id?.takeIf { it != 0L } ?: return
        submit(failure = "Could not delete the payment method.") {
            if (repository.deleteIfUnused(id)) {
                close()
                userMessages.show("Payment method deleted")
            } else {
                formError.value = USED
            }
        }
    }

    private fun submit(failure: String, action: suspend () -> Unit) {
        submitting = true
        formError.value = null
        viewModelScope.launch {
            try {
                action()
            } catch (ex: IntegrityException) {
                formError.value = ex.message ?: failure
            } finally {
                submitting = false
            }
        }
    }

    private companion object {
        const val EDITOR_KEY = "payment_method_editor"
        const val START_KEY = "payment_method_editor_start"
        const val USED = "This is used by an expense or bill, now or in History. Make it inactive instead."
    }
}
