package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RewardProgramRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.rewards.RewardRules
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.navigation.RewardProgramEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import javax.inject.Inject

data class RewardProgramForm(
    val id: Long = 0,
    val name: String = "",
    val pointsText: String = "",
    val pointsAsOf: LocalDate? = null,
    val expiresOn: LocalDate? = null,
    val active: Boolean = true,
    val note: String = "",
    val nameError: String? = null,
    val pointsError: String? = null,
    val pointsAsOfError: String? = null,
    val saveError: String? = null,
    /** True from the tap on Save until the screen closes; a second tap does nothing. */
    val saving: Boolean = false,
) {
    val isNew: Boolean get() = id == 0L
}

data class RewardProgramEditUiState(
    /** Null while the program is being opened (or after the screen finished). */
    val form: RewardProgramForm? = null,
    val today: LocalDate = LocalDate.now(),
)

/** [privateSpace] is the space the form was typed in. The dates are ISO text. */
@Serializable
internal data class RewardProgramDraft(
    val id: Long = 0,
    val name: String = "",
    val pointsText: String = "",
    val pointsAsOf: String? = null,
    val expiresOn: String? = null,
    val active: Boolean = true,
    val note: String = "",
    val privateSpace: Boolean = false,
)

@HiltViewModel
class RewardProgramEditViewModel @Inject constructor(
    private val repository: RewardProgramRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<RewardProgramEditRoute>()

    private val _form = MutableStateFlow<RewardProgramForm?>(null)

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: saved, the program no longer exists, or the space changed. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    val state: StateFlow<RewardProgramEditUiState> = combine(_form, todayProvider.today) { f, today ->
        RewardProgramEditUiState(f, today)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RewardProgramEditUiState(today = todayProvider.today.value))

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    private var openedInPrivate = false
    private val openedSpace get() = if (openedInPrivate) Space.PRIVATE else Space.SHARED

    init {
        val draft = savedStateHandle.readDraft(DRAFT_KEY, RewardProgramDraft.serializer())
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
            savedStateHandle.writeDraft(DRAFT_KEY, RewardProgramDraft.serializer(), null)
            viewModelScope.launch { openFromRoute() }
        }
        // A form typed in one space is never saved into the other: it closes and its draft goes.
        viewModelScope.launch { spaceProvider.current.collect { closeFromOtherSpace() } }
    }

    private suspend fun openFromRoute() {
        openedInPrivate = inPrivateSpace()
        if (route.id == 0L) {
            setForm(RewardProgramForm())
            return
        }
        val program = runCatching { repository.get(route.id) }.getOrNull()
        if (program == null) {
            finishQuietly()
            return
        }
        setForm(
            RewardProgramForm(
                id = program.id, name = program.name, pointsText = program.points?.let(::groupedPoints).orEmpty(),
                pointsAsOf = program.pointsAsOf, expiresOn = program.expiresOn, active = program.active, note = program.note,
            ),
        )
    }

    private fun finishQuietly() {
        _form.value = null
        savedStateHandle.writeDraft(DRAFT_KEY, RewardProgramDraft.serializer(), null)
        _finished.value = true
    }

    private fun closeFromOtherSpace(): Boolean {
        if (_form.value == null || openedInPrivate == inPrivateSpace()) return false
        finishQuietly()
        return true
    }

    private fun setForm(f: RewardProgramForm) {
        _form.value = f
        savedStateHandle.writeDraft(DRAFT_KEY, RewardProgramDraft.serializer(), f.toDraft(openedInPrivate))
    }

    private fun edit(transform: (RewardProgramForm) -> RewardProgramForm) {
        if (closeFromOtherSpace()) return
        val f = _form.value ?: return
        setForm(transform(f))
    }

    fun setName(v: String) = edit { it.copy(name = v.take(RewardRules.MAX_NAME), nameError = null, saveError = null) }

    /** Clearing the points clears their date. */
    fun setPoints(v: String) = edit {
        it.copy(
            pointsText = v.take(MAX_POINTS_TEXT), pointsAsOf = it.pointsAsOf.takeIf { _ -> v.isNotBlank() },
            pointsError = null, pointsAsOfError = null, saveError = null,
        )
    }

    fun setPointsAsOf(d: LocalDate?) = edit { it.copy(pointsAsOf = d, pointsAsOfError = null, saveError = null) }
    fun setExpiresOn(d: LocalDate?) = edit { it.copy(expiresOn = d, saveError = null) }
    fun setActive(v: Boolean) = edit { it.copy(active = v, saveError = null) }
    fun setNote(v: String) = edit { it.copy(note = v.take(RewardRules.MAX_NOTE), saveError = null) }

    fun save() {
        if (closeFromOtherSpace()) return
        val f = _form.value ?: return
        if (f.saving) return
        val (points, pointsError) = parsePoints(f.pointsText)
        val checked = f.copy(
            nameError = if (f.name.isBlank()) "Enter a name" else null,
            pointsError = pointsError,
            pointsAsOfError = when {
                points == null -> null
                f.pointsAsOf == null -> "Enter the date of the points."
                f.pointsAsOf.isAfter(todayProvider.today.value) -> "The date can't be later than today."
                else -> null
            },
            saveError = null,
        )
        if (checked.nameError != null || checked.pointsError != null || checked.pointsAsOfError != null) {
            setForm(checked)
            return
        }
        _form.value = checked.copy(saving = true)
        viewModelScope.launch {
            try {
                val pending = store(f, points)
                savedStateHandle.writeDraft(DRAFT_KEY, RewardProgramDraft.serializer(), null)
                userMessages.show(
                    when {
                        pending -> SENT_FOR_APPROVAL
                        f.isNew -> "Reward program saved"
                        else -> "Reward program updated"
                    },
                )
                // saving stays true: the screen is closing and a second tap must not save again.
                _finished.value = true
            } catch (ex: IntegrityException) {
                _form.value = _form.value?.copy(saving = false, saveError = ex.message ?: "Could not save the reward program")
            }
        }
    }

    /** Writes the form; true when the change waits for approval. */
    private suspend fun store(f: RewardProgramForm, points: Long?): Boolean {
        val before = if (f.isNew) null else repository.get(f.id) ?: throw IntegrityException("Reward program no longer exists")
        val typed = (before ?: RewardProgram(name = f.name, active = f.active)).copy(
            name = f.name.trim(), points = points, pointsAsOf = f.pointsAsOf.takeIf { points != null },
            expiresOn = f.expiresOn, active = f.active, note = f.note,
        )
        if (before == null) return repository.save(typed, space = openedSpace) == 0L
        if (typed == before) return false
        // One write, so also one request when it waits for approval.
        repository.save(typed, withActive = true, space = openedSpace)
        return repository.get(f.id) == before
    }

    private fun RewardProgramForm.toDraft(privateSpace: Boolean) = RewardProgramDraft(
        id = id, name = name, pointsText = pointsText, pointsAsOf = pointsAsOf?.toString(),
        expiresOn = expiresOn?.toString(), active = active, note = note, privateSpace = privateSpace,
    )

    private fun RewardProgramDraft.toForm() = RewardProgramForm(
        id = id, name = name, pointsText = pointsText,
        pointsAsOf = pointsAsOf?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        expiresOn = expiresOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        active = active, note = note,
    )

    private companion object {
        const val DRAFT_KEY = "reward_program_edit"
        const val MAX_POINTS_TEXT = 20
    }
}
