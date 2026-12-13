package com.homebudget.app.ui.edit

import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RepeatOption
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

/** A repeat schedule outside the Repeat list, as saved in an [EditFormDraft]. */
@Serializable
data class DraftSchedule(val frequency: String, val interval: Int)

/** One item line of an expense, as saved in an [EditFormDraft]; mirrors [EditLineState]. */
@Serializable
data class DraftLine(
    val uid: String,
    val id: Long = 0,
    val item: String = "",
    val amountText: String = "",
    val categoryId: Long? = null,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    val groupPicked: Boolean = false,
    /** The typed `5*30` shown again when the amount field is entered; null in an older saved draft. */
    val typedText: String? = null,
)

/**
 * Everything the user can change on the Expense screen, as plain values. The view model writes it to the
 * saved state on every change (so a typed sum, an open choice or a half-filled form survives rotation
 * and process death) and the Discard / Restore step keeps one in memory. Dates and times are ISO text.
 */
@Serializable
data class EditFormDraft(
    val editingId: Long = 0,
    val recurringId: Long = 0,
    val type: String = TransactionType.EXPENSE.name,
    /** Exactly what is typed, including a sum that is not committed yet. */
    val amountText: String = "",
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val date: String = "",
    val time: String = "",
    val note: String = "",
    val payee: String = "",
    val selectedFamilyMemberUids: List<String> = emptyList(),
    val billId: Long? = null,
    val sourceRecurringId: Long? = null,
    /** [RepeatOption] name, or null for "does not repeat". */
    val repeat: String? = null,
    val customSchedule: DraftSchedule? = null,
    val amountChanges: Boolean = false,
    val optionalExpanded: Boolean = true,
    /** Item lines (Add items); empty for an older saved draft. */
    val lines: List<DraftLine> = emptyList(),
    /** Id of the expense this form was copied from by Duplicate; 0 for any other form (a Restored entry too). */
    val duplicateOfId: Long = 0,
    /** The space it was typed in; a draft of another space (or an older one without it) is dropped, never restored. */
    val privateSpace: Boolean? = null,
) {
    /** The same form ignoring whether the Optional information section is open and which space it was typed in. */
    fun sameFormAs(other: EditFormDraft): Boolean =
        copy(optionalExpanded = false, privateSpace = null) == other.copy(optionalExpanded = false, privateSpace = null)
}

private val draftJson = Json { ignoreUnknownKeys = true }

internal fun EditFormDraft.encode(): String = draftJson.encodeToString(EditFormDraft.serializer(), this)

internal fun decodeEditFormDraft(text: String?): EditFormDraft? =
    if (text.isNullOrEmpty()) null else runCatching { draftJson.decodeFromString(EditFormDraft.serializer(), text) }.getOrNull()

internal fun EditFormState.toDraft(): EditFormDraft = EditFormDraft(
    editingId = editingId,
    recurringId = recurringId,
    type = type.name,
    amountText = amountText,
    accountId = accountId,
    toAccountId = toAccountId,
    categoryId = categoryId,
    isRefund = isRefund,
    date = date.toString(),
    time = time.toString(),
    note = note,
    payee = payee,
    selectedFamilyMemberUids = selectedFamilyMemberUids.sorted(),
    billId = billId,
    sourceRecurringId = sourceRecurringId,
    repeat = repeat?.name,
    customSchedule = customSchedule?.let { DraftSchedule(it.frequency.name, it.interval) },
    amountChanges = amountChanges,
    optionalExpanded = optionalExpanded,
    lines = lines.map {
        DraftLine(it.uid, it.id, it.item, it.amountText, it.categoryId, it.quantityMilli, it.unit, it.systemAdded, it.groupPicked, it.typedText)
    },
    duplicateOfId = duplicateOfId,
)

/** Puts a draft's values into this state; a value that cannot be read falls back to the state's own. */
internal fun EditFormState.withDraft(d: EditFormDraft): EditFormState = copy(
    editingId = d.editingId,
    recurringId = d.recurringId,
    type = runCatching { TransactionType.valueOf(d.type) }.getOrDefault(type),
    amountText = d.amountText,
    accountId = d.accountId,
    toAccountId = d.toAccountId,
    categoryId = d.categoryId,
    isRefund = d.isRefund,
    date = runCatching { LocalDate.parse(d.date) }.getOrDefault(date),
    time = runCatching { LocalTime.parse(d.time) }.getOrDefault(time),
    note = d.note,
    payee = d.payee,
    selectedFamilyMemberUids = d.selectedFamilyMemberUids.toSet(),
    billId = d.billId,
    sourceRecurringId = d.sourceRecurringId,
    repeat = d.repeat?.let { name -> RepeatOption.entries.firstOrNull { it.name == name } },
    customSchedule = d.customSchedule?.let { s ->
        Frequency.entries.firstOrNull { it.name == s.frequency }?.let { RepeatSchedule(it, s.interval) }
    },
    amountChanges = d.amountChanges,
    optionalExpanded = d.optionalExpanded,
    lines = d.lines.map {
        EditLineState(it.uid, it.id, it.item, it.amountText, it.categoryId, it.quantityMilli, it.unit, it.systemAdded, it.groupPicked, it.typedText)
    },
    duplicateOfId = d.duplicateOfId,
)

/** What Back does on the Expense screen. */
enum class BackDecision {
    /** Nothing to lose: leave. */
    LEAVE,

    /** Ask "Discard changes?" first. */
    ASK_DISCARD,

    /** Leave at once, but keep a copy so the previous screen can offer Restore. */
    LEAVE_AND_KEEP,
}

/**
 * Back rule. A saved entry or rule asks only when something changed. A new entry (a duplicate counts as
 * new) asks only when it is a complete, valid entry; a half-filled one leaves at once and is kept for
 * Restore; an untouched one leaves silently.
 */
fun backDecision(editingSaved: Boolean, changed: Boolean, requiredFieldsValid: Boolean): BackDecision = when {
    !changed -> BackDecision.LEAVE
    editingSaved -> BackDecision.ASK_DISCARD
    requiredFieldsValid -> BackDecision.ASK_DISCARD
    else -> BackDecision.LEAVE_AND_KEEP
}

/**
 * Holds the one entry the user left half-filled, in memory only (never written to disk or saved state),
 * so the "Entry discarded - Restore" message can bring it back.
 */
@Singleton
class DiscardedEntryStore @Inject constructor() {
    private var heldToken = 0L
    private var held: EditFormDraft? = null
    private var lastToken = 0L
    private val _restoreRequests = MutableSharedFlow<Long>(extraBufferCapacity = 4)

    /** Emits the token of an entry the user asked to restore. */
    val restoreRequests: SharedFlow<Long> = _restoreRequests.asSharedFlow()

    /** Keeps [draft] (replacing an earlier one) and returns its token; tokens only ever grow. */
    @Synchronized
    fun keep(draft: EditFormDraft): Long {
        lastToken += 1
        heldToken = lastToken
        held = draft
        return lastToken
    }

    /** Asks the navigation host to reopen the entry; ignored when a newer entry replaced it. */
    fun requestRestore(token: Long) {
        val current = synchronized(this) { held != null && heldToken == token }
        if (current) _restoreRequests.tryEmit(token)
    }

    /** Drops the held entry: its ids belong to data that has been replaced. */
    @Synchronized
    fun clear() {
        held = null
    }

    /** Hands out and clears the entry for [token]; null when it is gone or was replaced. */
    @Synchronized
    fun take(token: Long): EditFormDraft? {
        val draft = held
        if (token <= 0 || draft == null || heldToken != token) return null
        held = null
        return draft
    }
}
