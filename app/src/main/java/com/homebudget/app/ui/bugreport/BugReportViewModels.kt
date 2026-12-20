package com.homebudget.app.ui.bugreport

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.domain.bugreport.BugReportDraft
import com.homebudget.app.domain.bugreport.BugReportFormatter
import com.homebudget.app.ui.common.UserMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BugReportListItem(val id: String, val title: String, val updatedAt: Long)

data class BugReportListState(val loading: Boolean = true, val items: List<BugReportListItem> = emptyList())

@HiltViewModel
class BugReportListViewModel @Inject constructor(store: BugReportStore) : ViewModel() {
    val state: StateFlow<BugReportListState> = store.observeAll()
        .map { list -> BugReportListState(false, list.map { BugReportListItem(it.id, titleOf(it), it.updatedAt) }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BugReportListState())

    companion object {
        const val EMPTY_TITLE = "(empty)"
        private const val MAX_TITLE = 80

        fun titleOf(draft: BugReportDraft): String =
            draft.whatHappened.trim().lineSequence().firstOrNull().orEmpty().trim().take(MAX_TITLE).ifEmpty { EMPTY_TITLE }
    }
}

data class BugReportEditState(
    val loaded: Boolean = false,
    val isNew: Boolean = true,
    val whatHappened: String = "",
    val steps: String = "",
    val expected: String = "",
    /** The "Attach the last crash report" box is only shown when a crash report exists. */
    val crashAvailable: Boolean = false,
    val includeCrashReport: Boolean = false,
    /** Exactly the text that Share sends. */
    val preview: String = "",
    val showPreview: Boolean = false,
    val confirmDelete: Boolean = false,
    val confirmRemoveOldest: Boolean = false,
    val busy: Boolean = false,
)

sealed interface BugReportEvent {
    data class Share(val subject: String, val text: String) : BugReportEvent
    data object Closed : BugReportEvent
}

@HiltViewModel
class BugReportEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val store: BugReportStore,
    crashReports: CrashReportProvider,
    deviceInfo: DeviceInfoProvider,
    private val messages: UserMessages,
) : ViewModel() {
    private val info = deviceInfo.info()
    private val crashText: String? = crashReports.pending()

    /** Type-safe navigation stores the route argument under its property name. */
    private val routeId: String = savedStateHandle.get<String>("id").orEmpty()
    private var draftId: String = savedStateHandle.get<String>(KEY_ID) ?: routeId
    private var createdAt = 0L
    private var shareAfterConfirm = false

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<BugReportEditState> = _state.asStateFlow()

    private val _events = Channel<BugReportEvent>(Channel.BUFFERED)
    val events: Flow<BugReportEvent> = _events.receiveAsFlow()

    init {
        if (draftId.isNotEmpty() && !savedStateHandle.contains(KEY_WHAT)) {
            viewModelScope.launch {
                val d = store.get(draftId)
                if (d != null) {
                    createdAt = d.createdAt
                    setFields(d.whatHappened, d.steps, d.expected, d.includeCrashReport && crashText != null)
                    _state.update { it.copy(loaded = true, isNew = false).withPreview() }
                } else {
                    draftId = ""
                    savedStateHandle[KEY_ID] = ""
                    _state.update { it.copy(loaded = true, isNew = true).withPreview() }
                    messages.show("That report is no longer saved")
                }
            }
        }
    }

    private fun initialState(): BugReportEditState {
        val restored = savedStateHandle.contains(KEY_WHAT)
        return BugReportEditState(
            loaded = draftId.isEmpty() || restored,
            isNew = draftId.isEmpty(),
            whatHappened = savedStateHandle.get<String>(KEY_WHAT).orEmpty(),
            steps = savedStateHandle.get<String>(KEY_STEPS).orEmpty(),
            expected = savedStateHandle.get<String>(KEY_EXPECTED).orEmpty(),
            crashAvailable = crashText != null,
            includeCrashReport = crashText != null && (savedStateHandle.get<Boolean>(KEY_ATTACH) ?: false),
        ).withPreview()
    }

    private fun setFields(what: String, steps: String, expected: String, attach: Boolean) {
        savedStateHandle[KEY_WHAT] = what
        savedStateHandle[KEY_STEPS] = steps
        savedStateHandle[KEY_EXPECTED] = expected
        savedStateHandle[KEY_ATTACH] = attach
        _state.update { it.copy(whatHappened = what, steps = steps, expected = expected, includeCrashReport = attach) }
    }

    private fun BugReportEditState.toDraft() = BugReportDraft(
        id = draftId, createdAt = createdAt, updatedAt = 0L,
        whatHappened = whatHappened, steps = steps, expected = expected, includeCrashReport = includeCrashReport,
    )

    private fun BugReportEditState.withPreview() = copy(preview = BugReportFormatter.format(toDraft(), info, crashText))

    fun onWhatHappened(text: String) {
        val t = text.take(BugReportFormatter.MAX_FIELD)
        savedStateHandle[KEY_WHAT] = t
        _state.update { it.copy(whatHappened = t).withPreview() }
    }

    fun onSteps(text: String) {
        val t = text.take(BugReportFormatter.MAX_FIELD)
        savedStateHandle[KEY_STEPS] = t
        _state.update { it.copy(steps = t).withPreview() }
    }

    fun onExpected(text: String) {
        val t = text.take(BugReportFormatter.MAX_FIELD)
        savedStateHandle[KEY_EXPECTED] = t
        _state.update { it.copy(expected = t).withPreview() }
    }

    fun onIncludeCrash(include: Boolean) {
        if (crashText == null) return
        savedStateHandle[KEY_ATTACH] = include
        _state.update { it.copy(includeCrashReport = include).withPreview() }
    }

    fun togglePreview() = _state.update { it.copy(showPreview = !it.showPreview) }

    fun save() = persist(share = false, removeOldest = false)

    fun share() = persist(share = true, removeOldest = false)

    fun confirmRemoveOldest() {
        _state.update { it.copy(confirmRemoveOldest = false) }
        persist(share = shareAfterConfirm, removeOldest = true)
    }

    fun dismissRemoveOldest() = _state.update { it.copy(confirmRemoveOldest = false) }

    private fun persist(share: Boolean, removeOldest: Boolean) {
        if (_state.value.busy || !_state.value.loaded) return
        // The crash-report box alone doesn't count; also stops a saved report being edited to empty.
        if (BugReportFormatter.isEmpty(_state.value.toDraft())) {
            messages.show("Write something first: the report is empty")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                if (draftId.isEmpty() && !removeOldest && store.count() >= BugReportFormatter.MAX_SAVED) {
                    shareAfterConfirm = share
                    _state.update { it.copy(confirmRemoveOldest = true) }
                    return@launch
                }
                val saved = store.save(_state.value.toDraft(), removeOldestIfFull = removeOldest)
                draftId = saved.id
                createdAt = saved.createdAt
                savedStateHandle[KEY_ID] = saved.id
                _state.update { it.copy(isNew = false).withPreview() }
                if (share) {
                    _events.trySend(BugReportEvent.Share(BugReportFormatter.subject(info), _state.value.preview))
                } else {
                    messages.show("Report saved")
                }
            } catch (e: Exception) {
                // No report text in logs or messages.
                messages.show("Could not save the report")
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun askDelete() = _state.update { it.copy(confirmDelete = true) }

    fun dismissDelete() = _state.update { it.copy(confirmDelete = false) }

    fun confirmDelete() {
        _state.update { it.copy(confirmDelete = false) }
        viewModelScope.launch {
            try {
                if (draftId.isNotEmpty()) store.delete(draftId)
                _events.trySend(BugReportEvent.Closed)
            } catch (e: Exception) {
                messages.show("Could not delete the report")
            }
        }
    }

    private companion object {
        const val KEY_ID = "draftId"
        const val KEY_WHAT = "what"
        const val KEY_STEPS = "steps"
        const val KEY_EXPECTED = "expected"
        const val KEY_ATTACH = "attach"
    }
}
