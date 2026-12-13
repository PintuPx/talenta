package com.homebudget.app.ui

import androidx.compose.runtime.Composable
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.ui.edit.EditFormActions
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.ui.edit.EditTransactionForm
import com.homebudget.app.ui.theme.AppTheme

/**
 * Test double for the form's view model: [get] and [set] hold the state outside the composition (so a test
 * can recreate the composition and keep it), and the actions change it the way the real view model does.
 */
internal fun harnessActions(
    get: () -> EditFormState,
    set: (EditFormState) -> Unit,
    onSave: () -> Unit = {},
    onDelete: () -> Unit = {},
): EditFormActions = EditFormActions(
    onType = { set(get().copy(type = it)) },
    onAmount = { set(get().copy(amountText = it)) },
    onCommitAmount = {
        val s = get()
        val r = s.amountResult
        if (r is ExpressionResult.Valid && r.wasExpression) set(s.copy(amountText = Money.toEditableText(r.minor)))
    },
    onCategory = { set(get().copy(categoryId = it)) },
    onCategoryQuery = { set(get().copy(categoryQuery = it)) },
    onRefund = { set(get().copy(isRefund = it)) },
    onNote = { set(get().copy(note = it)) },
    onPayee = { set(get().copy(payee = it)) },
    onOptionalExpanded = { set(get().copy(optionalExpanded = it)) },
    onToggleFamilyMember = { uid ->
        val s = get()
        set(s.copy(selectedFamilyMemberUids = if (uid in s.selectedFamilyMemberUids) s.selectedFamilyMemberUids - uid else s.selectedFamilyMemberUids + uid))
    },
    onSave = onSave,
    onDelete = onDelete,
    onAddItems = { set(get().copy(lines = listOf(EditLineState(uid = "u1")), categoryId = null)) },
    onAddLine = { get().let { set(it.copy(lines = it.lines + EditLineState(uid = "u${it.lines.size + 1}"))) } },
    onRemoveLine = { uid -> get().let { set(it.copy(lines = it.lines.filter { l -> l.uid != uid })) } },
    onLineItem = { uid, text -> get().let { set(it.copy(lines = it.lines.map { l -> if (l.uid == uid) l.copy(item = text) else l })) } },
    onLineAmount = { uid, text -> get().let { set(it.copy(lines = it.lines.map { l -> if (l.uid == uid) l.copy(amountText = text) else l })) } },
    onLineCategory = { uid, id -> get().let { set(it.copy(lines = it.lines.map { l -> if (l.uid == uid) l.copy(categoryId = id) else l })) } },
    onDismissDialog = { set(get().copy(pendingDialog = null)) },
)

@Composable
internal fun HarnessForm(get: () -> EditFormState, set: (EditFormState) -> Unit, onSave: () -> Unit = {}, onDelete: () -> Unit = {}) {
    AppTheme { EditTransactionForm(state = get(), actions = harnessActions(get, set, onSave, onDelete)) }
}
