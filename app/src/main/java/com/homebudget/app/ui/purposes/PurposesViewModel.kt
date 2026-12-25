package com.homebudget.app.ui.purposes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.purpose.PurposeRules
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** The Add or Rename dialog. [id] 0 adds. [inactiveMatchId] is an inactive purpose that already has the typed name. */
data class PurposeEditor(
    val id: Long = 0,
    val name: String = "",
    val error: String? = null,
    val inactiveMatchId: Long? = null,
)

/** The open dialog as saved state; one from the other space is dropped. */
@Serializable
internal data class PurposeEditorDraft(val id: Long = 0, val name: String = "", val privateSpace: Boolean = false)

data class PurposesUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val query: String = "",
    val active: List<Purpose> = emptyList(),
    val inactive: List<Purpose> = emptyList(),
    val editor: PurposeEditor? = null,
    /** The date line under each purpose, by id. */
    val dates: Map<Long, String> = emptyMap(),
)

internal const val PURPOSE_NAME_TAKEN = "A purpose with this name already exists."
internal const val PURPOSE_USED = "This is used by an expense or bill, now or in History. Make it inactive instead."
private const val PURPOSE_SAVE_FAILED = "Could not save the purpose"

private val dayMonth = DateTimeFormatter.ofPattern("d MMM")
private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy")

/** "12 Oct – 28 Nov 2026", one date when both are the same, "No expenses yet" without any. */
internal fun purposeDatesText(dates: ClosedRange<LocalDate>?): String {
    if (dates == null) return "No expenses yet"
    val first = dates.start
    val last = dates.endInclusive
    return when {
        first == last -> last.format(dayMonthYear)
        first.year == last.year -> "${first.format(dayMonth)} – ${last.format(dayMonthYear)}"
        else -> "${first.format(dayMonthYear)} – ${last.format(dayMonthYear)}"
    }
}

/** Add, rename, activate and delete, shared by the list and the purpose page. */
internal class PurposeActions(
    private val savedStateHandle: SavedStateHandle,
    private val repository: PurposeRepository,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider,
    private val scope: CoroutineScope,
) {
    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private var editorInPrivateSpace = inPrivateSpace()

    private val _editor = MutableStateFlow(
        savedStateHandle.readDraft(EDITOR_KEY, PurposeEditorDraft.serializer())
            ?.takeIf { it.privateSpace == editorInPrivateSpace }
            ?.let { PurposeEditor(it.id, it.name) },
    )
    val editor: StateFlow<PurposeEditor?> = _editor.asStateFlow()

    private var saving = false

    init {
        scope.launch {
            spaceProvider.current.collect { if (editorInPrivateSpace != inPrivateSpace()) set(null) }
        }
    }

    private fun set(value: PurposeEditor?) {
        editorInPrivateSpace = inPrivateSpace()
        _editor.value = value
        savedStateHandle.writeDraft(
            EDITOR_KEY,
            PurposeEditorDraft.serializer(),
            value?.let { PurposeEditorDraft(it.id, it.name, editorInPrivateSpace) },
        )
    }

    fun openNew() = set(PurposeEditor())
    fun openRename(purpose: Purpose) = set(PurposeEditor(purpose.id, purpose.name))
    fun dismiss() = set(null)

    fun setName(name: String) {
        val current = _editor.value ?: return
        set(current.copy(name = name, error = null, inactiveMatchId = null))
    }

    fun save() {
        val e = _editor.value ?: return
        if (saving) return
        PurposeRules.nameProblem(e.name)?.let {
            set(e.copy(error = it))
            return
        }
        saving = true
        val privateSpace = editorInPrivateSpace
        // The editor belongs to one space: when that changes meanwhile, nothing more is saved or shown.
        fun finish(value: PurposeEditor?) {
            if (privateSpace == inPrivateSpace()) set(value)
        }
        scope.launch {
            try {
                val same = PurposeRules.findSame(repository.observePurposes().first(), e.name, e.id)
                if (privateSpace != inPrivateSpace()) return@launch
                when {
                    same != null -> finish(taken(e, same.id, same.active))
                    e.id == 0L -> when (val result = repository.create(e.name, if (privateSpace) Space.PRIVATE else Space.SHARED)) {
                        is PurposeCreate.Created -> finish(null)
                        is PurposeCreate.Existing -> finish(taken(e, result.id, result.active))
                    }
                    else -> {
                        repository.rename(e.id, e.name)
                        finish(null)
                    }
                }
            } catch (ex: IntegrityException) {
                finish(e.copy(error = ex.message ?: PURPOSE_SAVE_FAILED))
            } finally {
                saving = false
            }
        }
    }

    /** Adding the name of an inactive purpose offers to make it active; renaming never does. */
    private fun taken(e: PurposeEditor, matchId: Long, matchActive: Boolean) =
        e.copy(error = PURPOSE_NAME_TAKEN, inactiveMatchId = matchId.takeIf { e.id == 0L && !matchActive })

    fun makeMatchActive() {
        val id = _editor.value?.inactiveMatchId ?: return
        set(null)
        setActive(id, true)
    }

    fun setActive(id: Long, active: Boolean) {
        scope.launch {
            try {
                repository.setActive(id, active)
            } catch (ex: IntegrityException) {
                messages.show(ex.message ?: PURPOSE_SAVE_FAILED)
            }
        }
    }

    fun delete(id: Long, onDeleted: () -> Unit = {}) {
        scope.launch {
            try {
                if (repository.deleteIfUnused(id)) {
                    messages.show("Purpose deleted")
                    onDeleted()
                } else {
                    messages.show(PURPOSE_USED)
                }
            } catch (ex: IntegrityException) {
                messages.show(ex.message ?: "Could not delete the purpose")
            }
        }
    }

    private companion object {
        const val EDITOR_KEY = "purpose_editor"
    }
}

@HiltViewModel
class PurposesViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    repository: PurposeRepository,
    transactionRepository: TransactionRepository,
    messages: UserMessages,
    spaceProvider: SpaceProvider,
) : ViewModel() {

    private val actions = PurposeActions(savedStateHandle, repository, messages, spaceProvider, viewModelScope)

    private val query = savedStateHandle.getStateFlow(QUERY_KEY, "")

    val state: StateFlow<PurposesUiState> = combine(
        repository.observePurposes(),
        transactionRepository.observeAll(),
        query,
        actions.editor,
    ) { purposes, txns, q, editor ->
        val (active, inactive) = PurposeRules.search(purposes, q).partition { it.active }
        PurposesUiState(
            loading = false,
            query = q,
            active = active,
            inactive = inactive,
            editor = editor,
            dates = purposes.associate { it.id to purposeDatesText(FinanceRules.purposeDates(txns, it.id)) },
        )
    }
        .catch { emit(PurposesUiState(loading = false, error = "Could not load purposes")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PurposesUiState())

    fun setQuery(q: String) {
        savedStateHandle[QUERY_KEY] = q
    }

    fun openNew() = actions.openNew()
    fun openRename(purpose: Purpose) = actions.openRename(purpose)
    fun setName(name: String) = actions.setName(name)
    fun save() = actions.save()
    fun makeMatchActive() = actions.makeMatchActive()
    fun dismiss() = actions.dismiss()
    fun setActive(id: Long, active: Boolean) = actions.setActive(id, active)
    fun delete(id: Long) = actions.delete(id)

    private companion object {
        const val QUERY_KEY = "purposes_query"
    }
}
