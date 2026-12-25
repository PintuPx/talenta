package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RewardProgramRepository
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.rewards.RewardRules
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.navigation.RewardProgramRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import javax.inject.Inject

/** Points with grouping, never as money. */
internal fun groupedPoints(points: Long): String = NumberFormat.getIntegerInstance().format(points)

internal fun pointsLabel(points: Long): String = "${groupedPoints(points)} ${if (points == 1L) "point" else "points"}"

/** The typed points (grouping marks allowed) and the message when they are not usable; both null when empty. */
internal fun parsePoints(text: String): Pair<Long?, String?> {
    val grouping = DecimalFormatSymbols.getInstance().groupingSeparator
    val digits = text.filterNot { it == ',' || it == grouping || it.isWhitespace() }
    if (text.isBlank()) return null to null
    if (digits.isEmpty() || !digits.all { it.isDigit() }) return null to "Enter whole points, for example 1250."
    val points = digits.toLongOrNull()
    return if (points == null || points > RewardRules.MAX_POINTS) {
        null to "Enter points from 0 to 1,000,000,000."
    } else {
        points to null
    }
}

/** The open "Update points" dialog. */
data class PointsDialog(
    val pointsText: String = "",
    val asOf: LocalDate,
    val pointsError: String? = null,
    val dateError: String? = null,
)

@Serializable
internal data class PointsDraft(val pointsText: String, val asOf: String)

data class RewardProgramUiState(
    /** Null while loading, or once the program is gone. */
    val program: RewardProgram? = null,
    /** Opens its History; null hides the row. */
    val uid: String? = null,
    val pointsDialog: PointsDialog? = null,
    /** True while a change is being written; a second tap does nothing. */
    val saving: Boolean = false,
    val today: LocalDate = LocalDate.now(),
)

@HiltViewModel
class RewardProgramViewModel @Inject constructor(
    private val repository: RewardProgramRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
) : ViewModel() {
    private val id = savedStateHandle.toRoute<RewardProgramRoute>().id

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: the program was deleted or isn't in this space. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private val dialog = MutableStateFlow(
        savedStateHandle.readDraft(DRAFT_KEY, PointsDraft.serializer())?.let { draft ->
            runCatching { PointsDialog(draft.pointsText, LocalDate.parse(draft.asOf)) }.getOrNull()
        },
    )
    private val saving = MutableStateFlow(false)

    private val program = repository.observePrograms()
        .map { list ->
            val found = list.firstOrNull { it.id == id }
            if (found == null) _finished.value = true
            found to found?.let { repository.uid(id) }
        }
        .catch {
            userMessages.show("Could not load the reward program")
            _finished.value = true
            emit(null to null)
        }

    val state: StateFlow<RewardProgramUiState> = combine(program, dialog, saving, todayProvider.today) { (p, uid), open, busy, today ->
        RewardProgramUiState(p, uid, open, busy, today)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RewardProgramUiState(today = todayProvider.today.value))

    private fun setDialog(value: PointsDialog?) {
        dialog.value = value
        savedStateHandle.writeDraft(DRAFT_KEY, PointsDraft.serializer(), value?.let { PointsDraft(it.pointsText, it.asOf.toString()) })
    }

    fun openPointsDialog() = setDialog(PointsDialog(asOf = todayProvider.today.value))
    fun setNewPoints(text: String) {
        dialog.value?.let { setDialog(it.copy(pointsText = text.take(MAX_TEXT), pointsError = null)) }
    }
    fun setNewPointsDate(date: LocalDate) {
        dialog.value?.let { setDialog(it.copy(asOf = date, dateError = null)) }
    }
    fun dismissPointsDialog() = setDialog(null)

    fun savePoints() {
        val open = dialog.value ?: return
        val (points, problem) = parsePoints(open.pointsText)
        val pointsError = problem ?: if (points == null) "Enter the new points balance." else null
        val dateError = if (open.asOf.isAfter(todayProvider.today.value)) "The date can't be later than today." else null
        if (points == null || dateError != null) {
            setDialog(open.copy(pointsError = pointsError, dateError = dateError))
            return
        }
        write {
            val before = current()
            val changed = before.copy(points = points, pointsAsOf = open.asOf)
            if (changed != before) repository.save(changed)
            setDialog(null)
            // A change that waits for approval leaves the stored program as it was.
            if (changed != before && repository.get(id) == before) SENT_FOR_APPROVAL else "Points updated"
        }
    }

    fun toggleActive() = write {
        val before = current()
        repository.setActive(id, !before.active)
        when {
            repository.get(id) == before -> SENT_FOR_APPROVAL
            before.active -> "Program made inactive"
            else -> "Program made active"
        }
    }

    fun delete() = write {
        repository.delete(id)
        if (repository.get(id) != null) SENT_FOR_APPROVAL else "Reward program deleted"
    }

    private suspend fun current(): RewardProgram =
        repository.get(id) ?: throw IntegrityException("Reward program no longer exists")

    private fun write(block: suspend () -> String) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                userMessages.show(block())
            } catch (ex: IntegrityException) {
                setDialog(null)
                userMessages.show(ex.message ?: "Could not save the reward program")
            } finally {
                saving.value = false
            }
        }
    }

    private companion object {
        const val DRAFT_KEY = "reward_points"
        const val MAX_TEXT = 20
    }
}
