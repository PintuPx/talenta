package com.homebudget.app.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.FeatureFlags
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.finance.MissedItemResult
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.ItemSheet
import com.homebudget.app.ui.common.ItemSheetState
import com.homebudget.app.ui.common.itemIconDescription
import com.homebudget.app.ui.common.itemSheetTitle
import com.homebudget.app.ui.common.quantitySuffix
import androidx.compose.material.icons.filled.Inventory2
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.CategoryPanel
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.icon
import com.homebudget.app.ui.common.rememberAmountInputController
import com.homebudget.app.ui.monthclose.LockedMonthNotice
import com.homebudget.app.ui.theme.LocalFinanceColors
import com.homebudget.app.ui.transactions.typeLabel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import com.homebudget.app.data.bill.BillRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTransactionScreen(
    onDone: () -> Unit,
    onDuplicate: (Long) -> Unit,
    onManageCategories: () -> Unit,
    onOpenBill: (Long) -> Unit,
    onCreateCategory: (name: String, kind: String) -> Unit = { _, _ -> },
    createdCategoryId: Long? = null,
    onCreatedCategoryHandled: () -> Unit = {},
    billChanged: Boolean = false,
    onBillChangedHandled: () -> Unit = {},
    onOpenRecurring: (Long) -> Unit = {},
    onOpenHistory: (String) -> Unit = {},
    onManageMembers: () -> Unit = {},
    vm: EditTransactionViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.done.collect { onDone() } }
    LaunchedEffect(billChanged) {
        if (billChanged) { vm.reloadAfterBillChange(); onBillChangedHandled() }
    }
    LaunchedEffect(createdCategoryId) {
        createdCategoryId?.let { vm.setCategory(it); onCreatedCategoryHandled() }
    }

    BackGuardWithDuplicate(
        onBack = vm::onBack, onLeave = onDone, onDuplicate = { onDuplicate(vm.state.value.editingId) },
        canDuplicate = { !vm.state.value.loading },
    ) { requestBack, requestDuplicate ->
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when {
                                state.isRule -> "Repeating transaction"
                                state.isEdit -> "Edit transaction"
                                else -> "New transaction"
                            }
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = requestBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = {
                        if (state.isEdit && !state.isRule) {
                            TextButton(onClick = {
                                scope.launch { vm.historyUid()?.let(onOpenHistory) }
                            }) { Text("History") }
                            IconButton(onClick = requestDuplicate) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Duplicate transaction")
                            }
                        }
                    },
                )
            },
        ) { padding ->
            when {
                state.loading -> LoadingState(Modifier.padding(padding))
                state.notFound -> EmptyState(
                    Icons.Filled.ErrorOutline, "Transaction not found", "It may have been deleted.",
                    Modifier.padding(padding),
                    action = { TextButton(onClick = onDone) { Text("Go back") } },
                )
                else -> EditTransactionForm(
                    state = state,
                    actions = EditFormActions(
                        onType = vm::setType, onAmount = vm::setAmount, onCommitAmount = vm::commitAmount, onAccount = vm::setAccount,
                        onToAccount = vm::setToAccount, onCategory = vm::setCategory, onCategoryQuery = vm::setCategoryQuery,
                        onCreateCategory = onCreateCategory, onRefund = vm::setRefund,
                        onDate = vm::setDate, onTime = vm::setTime, onNote = vm::setNote, onPayee = vm::setPayee,
                        onToggleFamilyMember = vm::toggleFamilyMember, onToggleFamilyTag = vm::toggleFamilyTag,
                        onSave = vm::save, onManageCategories = onManageCategories, onOpenBill = onOpenBill,
                        onRepeat = vm::setRepeat, onAmountChanges = vm::setAmountChanges, onOpenRecurring = onOpenRecurring,
                        onManageMembers = onManageMembers,
                        onDelete = { confirmDelete = true },
                        onOptionalExpanded = vm::setOptionalExpanded,
                        onAddItems = vm::addItems, onAddLine = vm::addLine, onRemoveLine = vm::removeLine,
                        onLineItem = vm::setLineItem, onLineAmount = vm::setLineAmount, onCommitLineAmount = vm::commitLineAmount,
                        onLineAmountFocus = vm::onLineAmountFocus, onApplyItemSheet = vm::applyItemSheet,
                        onLineCategory = vm::setLineCategory, onLineFocusHandled = vm::onLineFocusHandled,
                        onMissedAddAndSave = vm::addMissedItemAndSave, onMissedAdd = vm::addMissedItem,
                        onUseLinesTotal = vm::useLinesTotal, onConfirmDuplicate = vm::confirmDuplicate,
                        onDismissDialog = vm::dismissDialog,
                    ),
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    if (confirmDelete && state.billCard != null) {
        // An expense of a scanned bill is never deleted on its own.
        val billId = state.billCard?.billId
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Part of a bill") },
            text = { Text(BillRepository.PART_OF_A_BILL) },
            confirmButton = {
                TextButton(
                    onClick = { confirmDelete = false; billId?.let(onOpenBill) },
                    modifier = Modifier.testTag("deleteEditBill"),
                ) { Text("Edit bill") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    } else if (confirmDelete) {
        ConfirmDialog(
            title = if (state.isRule) "Delete repeating transaction?" else "Delete transaction?",
            message = if (state.isRule) "No more transactions will be added. Transactions it already added are kept."
            else "This transaction will be removed and balances recalculated. You can undo right after deleting.",
            confirmLabel = "Delete",
            onConfirm = { confirmDelete = false; vm.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * Handles Back (the system gesture and the top-bar arrow) for the Expense screen. [onBack] says what to do;
 * "Discard changes?" is remembered across rotation and process death. Save and Delete never come here.
 */
@Composable
fun BackGuard(
    onBack: () -> BackDecision,
    onLeave: () -> Unit,
    content: @Composable (requestBack: () -> Unit) -> Unit,
) = BackGuardWithDuplicate(onBack, onLeave, onDuplicate = onLeave) { requestBack, _ -> content(requestBack) }

/**
 * [BackGuard] plus Duplicate: [requestDuplicate] asks the same question as Back ("Discard changes?" when
 * something changed) and calls [onDuplicate] only after Discard, or at once when nothing would be lost.
 */
@Composable
fun BackGuardWithDuplicate(
    onBack: () -> BackDecision,
    onLeave: () -> Unit,
    onDuplicate: () -> Unit,
    /** False while the form is still loading: Discard from a Duplicate question then does nothing and the dialog stays. */
    canDuplicate: () -> Boolean = { true },
    content: @Composable (requestBack: () -> Unit, requestDuplicate: () -> Unit) -> Unit,
) {
    // 0 = not asking, 1 = asking before Back, 2 = asking before Duplicate; kept across rotation and process death.
    var asking by rememberSaveable { mutableStateOf(0) }
    val requestBack = {
        when (onBack()) {
            BackDecision.ASK_DISCARD -> asking = 1
            BackDecision.LEAVE, BackDecision.LEAVE_AND_KEEP -> onLeave()
        }
    }
    val requestDuplicate = {
        when (onBack()) {
            BackDecision.ASK_DISCARD -> asking = 2
            BackDecision.LEAVE, BackDecision.LEAVE_AND_KEEP -> onDuplicate()
        }
    }
    BackHandler { requestBack() }
    content(requestBack, requestDuplicate)
    if (asking != 0) {
        AlertDialog(
            onDismissRequest = { asking = 0 },
            title = { Text("Discard changes?") },
            text = { Text("What you changed on this screen will be lost.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val then = asking
                        if (then == 2 && !canDuplicate()) return@TextButton
                        asking = 0
                        if (then == 2) onDuplicate() else onLeave()
                    },
                    modifier = Modifier.testTag("discard"),
                ) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { asking = 0 }, modifier = Modifier.testTag("keepEditing")) { Text("Keep editing") }
            },
        )
    }
}

data class EditFormActions(
    val onType: (TransactionType) -> Unit = {},
    val onAmount: (String) -> Unit = {},
    val onCommitAmount: () -> Unit = {},
    val onAccount: (Long) -> Unit = {},
    val onToAccount: (Long) -> Unit = {},
    val onCategory: (Long) -> Unit = {},
    val onCategoryQuery: (String) -> Unit = {},
    val onCreateCategory: (name: String, kind: String) -> Unit = { _, _ -> },
    val onRefund: (Boolean) -> Unit = {},
    val onDate: (java.time.LocalDate) -> Unit = {},
    val onTime: (LocalTime) -> Unit = {},
    val onNote: (String) -> Unit = {},
    val onPayee: (String) -> Unit = {},
    val onToggleFamilyMember: (String) -> Unit = {},
    val onToggleFamilyTag: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onManageCategories: () -> Unit = {},
    val onOpenBill: (Long) -> Unit = {},
    val onRepeat: (RepeatOption?) -> Unit = {},
    val onAmountChanges: (Boolean) -> Unit = {},
    val onOpenRecurring: (Long) -> Unit = {},
    val onManageMembers: () -> Unit = {},
    /** Delete in the action bar (only shown when editing). The screen asks for confirmation. */
    val onDelete: () -> Unit = {},
    val onOptionalExpanded: (Boolean) -> Unit = {},
    val onAddItems: () -> Unit = {},
    val onAddLine: () -> Unit = {},
    val onRemoveLine: (uid: String) -> Unit = {},
    val onLineItem: (uid: String, text: String) -> Unit = { _, _ -> },
    val onLineAmount: (uid: String, text: String) -> Unit = { _, _ -> },
    val onCommitLineAmount: (uid: String) -> Unit = {},
    val onLineAmountFocus: (uid: String) -> Unit = {},
    val onApplyItemSheet: (uid: String, result: com.homebudget.app.ui.common.ItemSheetResult) -> Unit = { _, _ -> },
    val onLineCategory: (uid: String, categoryId: Long) -> Unit = { _, _ -> },
    val onLineFocusHandled: () -> Unit = {},
    /** Missed item dialog: Add and Save, Add. */
    val onMissedAddAndSave: () -> Unit = {},
    val onMissedAdd: () -> Unit = {},
    val onUseLinesTotal: () -> Unit = {},
    val onConfirmDuplicate: () -> Unit = {},
    /** Cancel on the Missed item or Duplicate dialog. */
    val onDismissDialog: () -> Unit = {},
)

private enum class FormDialog { ACCOUNT, TO_ACCOUNT, CATEGORY, DATE, TIME, REPEAT, LINE_CATEGORY }

internal const val READ_ONLY_MONTH_CLOSED = "Read-only: month closed"
internal const val REMOVE_ITEM_LINES_FIRST = "Remove the item lines first."
private val FormPadding = 16.dp

/** Label of the Save button; the first matching rule wins. */
internal fun saveLabel(state: EditFormState): String = when {
    state.isRule -> "Save repeating transaction"
    state.isEdit -> "Save changes"
    state.repeat != null -> "Save and repeat"
    state.type == TransactionType.EXPENSE && state.isRefund -> "Save refund"
    state.type == TransactionType.INCOME -> "Save income"
    state.type == TransactionType.EXPENSE -> "Save expense"
    else -> "Save transfer"
}

/**
 * Stateless form, so it can be UI-tested without Hilt or a database.
 *
 * One scrolling list: required fields first, then the action bar's slot, then the collapsible Optional
 * information. The action bar is drawn pinned above the keyboard as soon as its slot scrolls into view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTransactionForm(state: EditFormState, actions: EditFormActions, modifier: Modifier = Modifier) {
    var dialogName by rememberSaveable { mutableStateOf<String?>(null) }
    // The line group picker is "LINE_CATEGORY:<line uid>".
    val dialog = dialogName?.let { name -> runCatching { FormDialog.valueOf(name.substringBefore(':')) }.getOrNull() }
    val dialogLineUid = dialogName?.substringAfter(':', "")?.ifEmpty { null }
    var showRefundInfo by rememberSaveable { mutableStateOf(false) }
    val amountInput = rememberAmountInputController()
    val focusManager = LocalFocusManager.current
    val locked = state.monthLocked
    val readOnlyReason = if (locked) READ_ONLY_MONTH_CLOSED else null
    // Fields that come from a scanned bill: read-only, with the reason read out (For and note stay editable).
    val billReason = if (state.billLocked) BILL_FIELDS_FROM_BILL else null
    // Opening any picker, sheet or dialog ends amount typing first: the sum is committed and the operator row goes.
    fun open(d: FormDialog) {
        focusManager.clearFocus()
        dialogName = d.name
    }
    fun close() { dialogName = null }
    fun openLineGroup(uid: String) {
        focusManager.clearFocus()
        dialogName = "${FormDialog.LINE_CATEGORY.name}:$uid"
    }

    val density = LocalDensity.current
    val scroll = rememberScrollState()
    // Height of the whole form area (list and bar together), so it does not change when the bar appears.
    var areaPx by remember { mutableIntStateOf(0) }
    var slotTopPx by remember { mutableIntStateOf(Int.MAX_VALUE / 2) }
    var barPx by remember { mutableIntStateOf(0) }
    val paddingPx = with(density) { FormPadding.roundToPx() }
    val pinned by remember(locked) { derivedStateOf { !locked && slotTopPx + paddingPx - scroll.value <= areaPx } }
    LaunchedEffect(state.errors) {
        if (state.errors.isNotEmpty()) scroll.animateScrollTo(0)
    }

    // The operator row sits under the form (and under the bar), so it ends up directly above the keyboard.
    Column(modifier.fillMaxSize().imePadding()) {
        // The bar takes its own space below the list, so a field scrolled into view (or focused while the
        // keyboard is up) always ends above the bar, never under it.
        Column(Modifier.weight(1f).fillMaxWidth().onSizeChanged { areaPx = it.height }) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).testTag("form"),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(FormPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (locked || state.dateMonthClosed) {
                        LockedMonthNotice(
                            monthLabel = state.date.month.name.lowercase().replaceFirstChar { it.uppercase() },
                            // Only the picked date is closed: the entry itself can still be changed.
                            advice = if (locked) null else "Pick a date in an open month.",
                        )
                    }
                    if (state.billLoading) BillCardPlaceholder()
                    state.billCard?.let { BillCard(state, it, actions.onOpenBill) }
                    RequiredFields(state, actions, amountInput, readOnlyReason ?: billReason, ::open, ::openLineGroup)

                    // The action bar's slot: holds its space in the list; the bar itself is drawn pinned.
                    if (!locked) {
                        Spacer(
                            Modifier
                                .fillMaxWidth()
                                .height(with(density) { barPx.toDp() })
                                .onGloballyPositioned { slotTopPx = it.positionInParent().y.toInt() }
                                .testTag("actionBarSlot"),
                        )
                    }

                    OptionalSection(state, actions, readOnlyReason, billReason, showRefundInfo, { showRefundInfo = !showRefundInfo }, ::open)
                }
            }
            if (pinned) {
                ActionBar(state, actions, Modifier.onSizeChanged { barPx = it.height })
            }
        }
        AmountOperatorRow(amountInput)
    }

    when (dialog) {
        FormDialog.ACCOUNT -> ChoiceDialog(
            title = if (state.type == TransactionType.TRANSFER) "From account" else "Account",
            options = state.selectableAccounts,
            selected = state.account,
            label = { it.name },
            onSelect = { actions.onAccount(it.id); close() },
            onDismiss = { close() },
        )
        FormDialog.TO_ACCOUNT -> ChoiceDialog(
            title = "To account",
            options = state.selectableAccounts.filter { it.id != state.accountId },
            selected = state.toAccount,
            label = { it.name },
            onSelect = { actions.onToAccount(it.id); close() },
            onDismiss = { close() },
        )
        FormDialog.CATEGORY -> {
            val kind = if (state.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            CategoryPanel(
                categories = state.selectableCategories,
                kind = kind,
                usage = state.categoryUsage,
                selectedId = state.categoryId,
                query = state.categoryQuery,
                onQueryChange = actions.onCategoryQuery,
                onSelect = { actions.onCategory(it.id); close() },
                onCreate = { name -> actions.onCategoryQuery(""); close(); actions.onCreateCategory(name, kind.name) },
                onManage = { actions.onCategoryQuery(""); close(); actions.onManageCategories() },
                onDismiss = { actions.onCategoryQuery(""); close() },
            )
        }
        FormDialog.LINE_CATEGORY -> {
            val line = state.lines.firstOrNull { it.uid == dialogLineUid }
            if (line == null) {
                LaunchedEffect(Unit) { close() }
            } else {
                CategoryPanel(
                    categories = state.categoriesForLine(line),
                    kind = CategoryKind.EXPENSE,
                    usage = state.categoryUsage,
                    selectedId = line.categoryId,
                    query = state.categoryQuery,
                    onQueryChange = actions.onCategoryQuery,
                    onSelect = { actions.onLineCategory(line.uid, it.id); close() },
                    onCreate = null,
                    onManage = { actions.onCategoryQuery(""); close(); actions.onManageCategories() },
                    onDismiss = { actions.onCategoryQuery(""); close() },
                )
            }
        }
        FormDialog.DATE -> {
            val pickerState = rememberDatePickerState(
                initialSelectedDateMillis = state.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            )
            DatePickerDialog(
                onDismissRequest = { close() },
                confirmButton = {
                    TextButton(onClick = {
                        pickerState.selectedDateMillis?.let {
                            actions.onDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                        }
                        close()
                    }) { Text("OK") }
                },
                dismissButton = { TextButton(onClick = { close() }) { Text("Cancel") } },
            ) { DatePicker(state = pickerState) }
        }
        FormDialog.TIME -> {
            val timeState = rememberTimePickerState(initialHour = state.time.hour, initialMinute = state.time.minute)
            AlertDialog(
                onDismissRequest = { close() },
                title = { Text("Time") },
                text = { TimePicker(state = timeState) },
                confirmButton = {
                    TextButton(onClick = { actions.onTime(LocalTime.of(timeState.hour, timeState.minute)); close() }) { Text("OK") }
                },
                dismissButton = { TextButton(onClick = { close() }) { Text("Cancel") } },
            )
        }
        FormDialog.REPEAT -> ChoiceDialog(
            title = "Repeat",
            options = (if (state.isRule) emptyList() else listOf<RepeatOption?>(null)) + RepeatOption.entries,
            selected = if (state.customSchedule != null) null else state.repeat,
            label = { it?.label ?: "Does not repeat" },
            onSelect = { actions.onRepeat(it); close() },
            onDismiss = { close() },
        )
        null -> Unit
    }

    when (state.pendingDialog) {
        SaveDialog.MISSED_ITEM -> MissedItemDialog(state, actions)
        SaveDialog.DUPLICATE -> DuplicateDialog(state, actions)
        null -> Unit
    }
}

/** The Missed item check on Save: "Add a Missed item?" when the lines are short, or the lines-are-more choice. */
@Composable
private fun MissedItemDialog(state: EditFormState, actions: EditFormActions) {
    val formatter = LocalMoneyFormatter.current
    val check = state.missedItemCheck()
    val total = (state.amountResult as? ExpressionResult.Valid)?.minor
    when {
        check is MissedItemResult.Short && total != null -> {
            val group = state.allCategories.firstOrNull { it.id == check.categoryId }?.name.orEmpty()
            val full = state.lines.size >= TransactionRepository.MAX_LINES
            AlertDialog(
                onDismissRequest = actions.onDismissDialog,
                title = { Text("Add a Missed item?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("The lines are ${formatter.format(check.difference)} less than the total of ${formatter.format(total)}.")
                        Text(
                            "Add a Missed item line of ${formatter.format(check.difference)} in $group " +
                                "${missedReasonText(check.reason)}?",
                        )
                        if (full) {
                            Text(
                                "This expense already has ${TransactionRepository.MAX_LINES} lines, the most it can have. " +
                                    "Change a line's amount instead.",
                                modifier = Modifier.testTag("missedFull"),
                            )
                        }
                    }
                },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = actions.onMissedAddAndSave, enabled = !full, modifier = Modifier.testTag("missedAddAndSave")) { Text("Add and Save") }
                        TextButton(onClick = actions.onMissedAdd, enabled = !full, modifier = Modifier.testTag("missedAdd")) { Text("Add") }
                        TextButton(onClick = actions.onDismissDialog, modifier = Modifier.testTag("missedCancel")) { Text("Cancel") }
                    }
                },
            )
        }
        check is MissedItemResult.Over && total != null -> AlertDialog(
            onDismissRequest = actions.onDismissDialog,
            title = { Text("Lines are more than the total") },
            text = {
                Text(
                    "The lines are ${formatter.format(check.difference)} more than the total of ${formatter.format(total)} " +
                        "(lines ${formatter.format(state.linesSum)}).",
                )
            },
            confirmButton = {
                TextButton(onClick = actions.onUseLinesTotal, modifier = Modifier.testTag("missedUseTotal")) { Text("Use the lines' total") }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismissDialog, modifier = Modifier.testTag("missedCancel")) { Text("Cancel") }
            },
        )
        // The form no longer needs the check (for example after being restored): close the stale dialog.
        else -> LaunchedEffect(Unit) { actions.onDismissDialog() }
    }
}

/** "Duplicate this expense on <date> at <time>?" for a copy that is still the same as the original. */
@Composable
private fun DuplicateDialog(state: EditFormState, actions: EditFormActions) {
    val what = when (state.type) {
        TransactionType.EXPENSE -> "expense"
        TransactionType.INCOME -> "income"
        TransactionType.TRANSFER -> "transfer"
    }
    AlertDialog(
        onDismissRequest = actions.onDismissDialog,
        title = { Text("Duplicate this $what on ${state.date.format(DateFormats.date)} at ${state.time.format(DateFormats.time)}?") },
        confirmButton = {
            TextButton(onClick = actions.onConfirmDuplicate, modifier = Modifier.testTag("duplicateConfirm")) { Text("Duplicate") }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDialog, modifier = Modifier.testTag("duplicateCancel")) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RequiredFields(
    state: EditFormState,
    actions: EditFormActions,
    amountInput: com.homebudget.app.ui.common.AmountInputController,
    readOnlyReason: String?,
    open: (FormDialog) -> Unit,
    openLineGroup: (String) -> Unit,
) {
    val locked = readOnlyReason != null
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        TransactionType.entries.forEachIndexed { i, t ->
            SegmentedButton(
                selected = state.type == t,
                onClick = { actions.onType(t) },
                enabled = !locked,
                shape = SegmentedButtonDefaults.itemShape(i, TransactionType.entries.size),
                label = { Text(typeLabel(t)) },
            )
        }
    }

    val moneyFormatter = LocalMoneyFormatter.current
    AmountField(
        value = state.amountText,
        onValueChange = actions.onAmount,
        onCommit = actions.onCommitAmount,
        label = if (state.showLines) "Total" else "Amount",
        prefix = state.currencySymbol,
        error = state.errors[TxField.AMOUNT] ?: state.amountTypingWarning,
        preview = amountPreview(state.amountResult) { moneyFormatter.format(it) },
        decimalKeyboard = state.fractionDigits > 0,
        controller = amountInput,
        modifier = Modifier.fillMaxWidth().readOnlySemantics(readOnlyReason),
        testTag = "amount",
        readOnly = locked,
    )

    if (state.type != TransactionType.TRANSFER && !state.showLines) {
        val cat = state.category
        SelectField(
            label = "Category",
            value = state.categoryLabel,
            onClick = { actions.onCategoryQuery(""); open(FormDialog.CATEGORY) },
            error = state.errors[TxField.CATEGORY],
            leading = cat?.let { { CategoryBadge(CategoryIcons.of(it.iconKey), Color(it.colorArgb), null, size = 28) } },
            modifier = Modifier.testTag("category"),
            readOnlyReason = readOnlyReason,
        )
    }
    ItemLinesSection(state, actions, amountInput, locked, openLineGroup)

    SelectField(
        label = if (state.type == TransactionType.TRANSFER) "From account" else "Account",
        value = state.account?.name ?: "",
        onClick = { open(FormDialog.ACCOUNT) },
        error = state.errors[TxField.ACCOUNT],
        leading = state.account?.let { { Icon(it.type.icon(), contentDescription = null) } },
        readOnlyReason = readOnlyReason,
    )

    if (state.type == TransactionType.TRANSFER) {
        SelectField(
            label = "To account",
            value = state.toAccount?.name ?: "",
            onClick = { open(FormDialog.TO_ACCOUNT) },
            error = state.errors[TxField.TO_ACCOUNT],
            leading = state.toAccount?.let { { Icon(it.type.icon(), contentDescription = null) } },
            readOnlyReason = readOnlyReason,
        )
        val hint = when {
            state.toAccount?.type == AccountType.CREDIT_CARD ->
                "Credit-card payment: recorded as a transfer. The purchases were already counted as expenses, so this is not counted again."
            else -> "Transfers move money between your accounts and are never counted as income or expense."
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // A new entry dated in a closed month can still be moved to another date; a saved one stays read-only.
    val dateReadOnlyReason = if (state.isEdit) readOnlyReason else null
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectField(
            label = if (state.repeat != null) (if (state.isRule) "Next date" else "First date") else "Date",
            value = state.date.format(DateFormats.date),
            onClick = { open(FormDialog.DATE) },
            leading = { Icon(Icons.Filled.CalendarToday, contentDescription = null) },
            showArrow = false,
            modifier = Modifier.weight(1.2f).testTag("date"),
            readOnlyReason = dateReadOnlyReason,
        )
        SelectField(
            label = "Time",
            value = state.time.format(DateFormats.time),
            onClick = { open(FormDialog.TIME) },
            leading = { Icon(Icons.Filled.Schedule, contentDescription = null) },
            showArrow = false,
            modifier = Modifier.weight(1f).testTag("time"),
            readOnlyReason = dateReadOnlyReason,
        )
    }
}

/** Add items button, the reason line, or the item lines with their footer, in the place of the Group field. */
@Composable
private fun ItemLinesSection(
    state: EditFormState,
    actions: EditFormActions,
    amountInput: com.homebudget.app.ui.common.AmountInputController,
    locked: Boolean,
    openLineGroup: (String) -> Unit,
) {
    when {
        state.showLines -> ItemLines(state, actions, amountInput, locked, openLineGroup)
        state.linesAllowed && !locked -> Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = actions.onAddItems)
                .testTag("addItems"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Column {
                Text("Add items", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "split into item lines",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.linesUnavailableReason -> Text(
            "Item lines aren't available for repeating entries or refunds.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("linesUnavailable"),
        )
    }
}

@Composable
private fun ItemLines(
    state: EditFormState,
    actions: EditFormActions,
    amountInput: com.homebudget.app.ui.common.AmountInputController,
    locked: Boolean,
    openLineGroup: (String) -> Unit,
) {
    val formatter = LocalMoneyFormatter.current
    val count = state.lines.size
    val groups = remember(state.allCategories) { LineCategoryLookup(state.allCategories) }
    // Each line is worked out once, for its field and for the footer.
    val results = state.lines.map { LineQuantity.evaluate(it.amountText, state.fractionDigits) }
    val linesSum = FinanceRules.linesTotal(results.map { (it as? ExpressionResult.Valid)?.minor ?: 0L })
    var sheetUid by rememberSaveable { mutableStateOf<String?>(null) }
    state.lines.withIndex().firstOrNull { it.value.uid == sheetUid }?.let { (index, line) ->
        ItemSheet(
            title = itemSheetTitle(line.item, index + 1),
            initial = ItemSheetState.forLine(line.amountText, line.quantityMilli, line.unit, state.fractionDigits),
            currencySymbol = state.currencySymbol,
            readOnly = locked,
            onDismiss = { sheetUid = null },
            onDone = { actions.onApplyItemSheet(line.uid, it); sheetUid = null },
        )
    }
    Column(Modifier.fillMaxWidth().testTag("itemLines"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Items · " + if (count == 1) "1 line" else "$count lines",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.testTag("linesHeader"),
        )
        state.lines.forEachIndexed { index, line ->
            val n = index + 1
            val focus = remember(line.uid) { FocusRequester() }
            LaunchedEffect(state.pendingFocusUid, line.uid) {
                if (state.pendingFocusUid == line.uid) {
                    runCatching { focus.requestFocus() }
                    actions.onLineFocusHandled()
                }
            }
            Surface(tonalElevation = 1.dp, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().testTag("line$n")) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (line.systemAdded) {
                        Text("Added by the app", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = line.item,
                            onValueChange = { actions.onLineItem(line.uid, it) },
                            label = { Text("Item") },
                            singleLine = true,
                            readOnly = locked,
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focus)
                                .semantics { contentDescription = "Line $n item" }
                                .testTag("line${n}Item"),
                        )
                        IconButton(
                            onClick = { sheetUid = line.uid },
                            modifier = Modifier.size(48.dp).padding(top = 4.dp).testTag("line${n}ItemDetails"),
                        ) {
                            Icon(Icons.Filled.Inventory2, contentDescription = itemIconDescription(n))
                        }
                        if (!locked) {
                            IconButton(
                                onClick = { actions.onRemoveLine(line.uid) },
                                modifier = Modifier.size(48.dp).padding(top = 4.dp).testTag("line${n}Remove"),
                            ) {
                                Icon(Icons.Filled.RemoveCircleOutline, contentDescription = "Remove line $n")
                            }
                        }
                    }
                    val result = results[index]
                    val suffix = quantitySuffix(line.quantityMilli, line.unit)
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AmountField(
                            value = line.amountText,
                            onValueChange = { actions.onLineAmount(line.uid, it) },
                            onCommit = { actions.onCommitLineAmount(line.uid) },
                            label = "Amount",
                            prefix = state.currencySymbol,
                            error = if (result is ExpressionResult.Unfinished || result is ExpressionResult.NotPositive || result is ExpressionResult.Empty) null
                            else com.homebudget.app.ui.common.amountWarning(result, state.fractionDigits),
                            preview = amountPreview(result) { formatter.format(it) },
                            decimalKeyboard = state.fractionDigits > 0,
                            controller = amountInput,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Line $n amount" },
                            testTag = "line${n}Amount",
                            readOnly = locked,
                            onFocus = { actions.onLineAmountFocus(line.uid) },
                        )
                        if (suffix != null) {
                            Text(
                                suffix,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(top = 20.dp).testTag("line${n}Quantity"),
                            )
                        }
                    }
                    val cat = groups.category(line.categoryId)
                    SelectField(
                        label = "Group",
                        value = groups.label(line.categoryId),
                        onClick = { actions.onCategoryQuery(""); openLineGroup(line.uid) },
                        leading = cat?.let { { CategoryBadge(CategoryIcons.of(it.iconKey), Color(it.colorArgb), null, size = 28) } },
                        modifier = Modifier.semantics { contentDescription = "Line $n group" }.testTag("line${n}Group"),
                        readOnlyReason = if (locked) READ_ONLY_MONTH_CLOSED else null,
                    )
                    state.lineErrors[line.uid]?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("line${n}Error"))
                    }
                }
            }
        }
        if (!locked) {
            TextButton(
                onClick = actions.onAddLine,
                enabled = count < TransactionRepository.MAX_LINES,
                modifier = Modifier.testTag("addLine"),
            ) { Text("+ Add line") }
        }
        val total = (state.amountResult as? ExpressionResult.Valid)?.minor
        Column(Modifier.testTag("linesFooter")) {
            Text("Lines ${formatter.format(linesSum)}", style = MaterialTheme.typography.bodyMedium)
            if (total != null) {
                Text(
                    when {
                        linesSum < total -> "${formatter.format(total - linesSum)} less than the total"
                        linesSum > total -> "${formatter.format(linesSum - total)} more than the total"
                        else -> "✓ Lines match the total"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (linesSum == total) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun Modifier.readOnlySemantics(reason: String?): Modifier =
    if (reason == null) this else semantics { stateDescription = reason }

/** The pinned bar: Save, and Delete when editing. At large font sizes the buttons stack instead of cutting words. */
@Composable
private fun ActionBar(state: EditFormState, actions: EditFormActions, modifier: Modifier = Modifier) {
    // Save is green for income and red for expense (the type is also shown in the selector above
    // and in the button text, so color is never the only cue). Transfers keep the primary color.
    val fc = LocalFinanceColors.current
    val saveColors = when (state.type) {
        TransactionType.INCOME -> ButtonDefaults.buttonColors(containerColor = fc.income, contentColor = fc.onIncome)
        TransactionType.EXPENSE -> ButtonDefaults.buttonColors(containerColor = fc.expense, contentColor = fc.onExpense)
        TransactionType.TRANSFER -> ButtonDefaults.buttonColors()
    }
    val save: @Composable (Modifier) -> Unit = { m ->
        Button(
            onClick = actions.onSave,
            enabled = !state.saving,
            colors = saveColors,
            modifier = m.heightIn(min = 52.dp).testTag("save"),
        ) { Text(saveLabel(state)) }
    }
    val delete: @Composable (Modifier) -> Unit = { m ->
        OutlinedButton(
            onClick = actions.onDelete,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = m.heightIn(min = 52.dp).testTag("delete"),
        ) { Text("Delete") }
    }
    Surface(modifier.fillMaxWidth().testTag("actionBar"), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = FormPadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.generalError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (state.isEdit) {
                RowOrStack(first = { delete(Modifier) }, second = { save(Modifier) })
            } else {
                save(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * [first] and [second] side by side when both labels fit at full width ([second] takes the rest of the row);
 * otherwise stacked full width, [second] on top. Decided from the buttons' real text width, so it follows the
 * font size, the screen width and the label (e.g. "Save repeating transaction") instead of a fixed font scale.
 */
@Composable
private fun RowOrStack(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    val gap = 8.dp
    Layout(contents = listOf(first, second)) { (firstM, secondM), constraints ->
        val a = firstM.single()
        val b = secondM.single()
        val gapPx = gap.roundToPx()
        val maxWidth = constraints.maxWidth
        val aWidth = a.maxIntrinsicWidth(constraints.maxHeight)
        val bWidth = b.maxIntrinsicWidth(constraints.maxHeight)
        if (aWidth + gapPx + bWidth <= maxWidth) {
            val pa = a.measure(Constraints.fixedWidth(aWidth))
            val pb = b.measure(Constraints.fixedWidth(maxWidth - aWidth - gapPx))
            val h = maxOf(pa.height, pb.height)
            layout(maxWidth, h) {
                pa.placeRelative(0, (h - pa.height) / 2)
                pb.placeRelative(aWidth + gapPx, (h - pb.height) / 2)
            }
        } else {
            val pb = b.measure(Constraints.fixedWidth(maxWidth))
            val pa = a.measure(Constraints.fixedWidth(maxWidth))
            layout(maxWidth, pb.height + gapPx + pa.height) {
                pb.placeRelative(0, 0)
                pa.placeRelative(0, pb.height + gapPx)
            }
        }
    }
}

@Composable
private fun OptionalSection(
    state: EditFormState,
    actions: EditFormActions,
    readOnlyReason: String?,
    billReason: String?,
    showRefundInfo: Boolean,
    onToggleRefundInfo: () -> Unit,
    open: (FormDialog) -> Unit,
) {
    val locked = readOnlyReason != null
    val expanded = state.optionalExpanded
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { actions.onOptionalExpanded(!expanded) }
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .testTag("optionalHeader"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Optional information", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
    if (!expanded) return

    if (state.type != TransactionType.TRANSFER) {
        OutlinedTextField(
            value = state.payee,
            onValueChange = actions.onPayee,
            label = { Text(if (state.type == TransactionType.INCOME) "Payer (optional)" else "Payee / merchant (optional)") },
            singleLine = true,
            readOnly = locked || billReason != null,
            modifier = Modifier.fillMaxWidth().readOnlySemantics(readOnlyReason ?: billReason).testTag("payee"),
        )
        if (state.payeeSuggestions.isNotEmpty() && !locked && billReason == null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.payeeSuggestions.take(5).forEach { suggestion ->
                    AssistChip(
                        onClick = { actions.onPayee(suggestion) },
                        label = { Text(suggestion) },
                    )
                }
            }
        }
    }

    if (state.canRepeat) {
        SelectField(
            label = "Repeat",
            value = state.repeatLabel ?: "Does not repeat",
            onClick = { open(FormDialog.REPEAT) },
            leading = { Icon(Icons.Filled.Repeat, contentDescription = null) },
            modifier = Modifier.testTag("repeat"),
            readOnlyReason = readOnlyReason ?: if (state.repeatBlockedByLines) REMOVE_ITEM_LINES_FIRST else null,
        )
        if (state.repeatBlockedByLines) {
            Text(
                REMOVE_ITEM_LINES_FIRST,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("repeatBlockedNote").clearAndSetSemantics { },
            )
        }
        if (state.repeat != null) {
            Text(
                "Each time it is due, the transaction is added automatically when you open the app. " +
                    "Manage repeating transactions in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (FeatureFlags.CHANGING_BILL_AMOUNTS && state.type == TransactionType.EXPENSE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Amount changes")
                        Text(
                            "Ask for the amount each time this bill is due.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = state.amountChanges, onCheckedChange = actions.onAmountChanges, enabled = !locked)
                }
            }
        }
    }

    if (state.type != TransactionType.TRANSFER && !state.isRule && FeatureFlags.FAMILY_EXPENSES && state.familyPeople.isEmpty()) {
        // Without members the people choices were hidden entirely, so tags alone gave no way to mark an entry.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("For (optional)", style = MaterialTheme.typography.titleSmall)
            Text(
                if (state.familyTags.isEmpty()) "Add family members to mark who this is for."
                else "Add family members and put them in your tags to mark who this is for.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = actions.onManageMembers, enabled = !locked, modifier = Modifier.testTag("manageMembers")) { Text("Add members") }
        }
    }
    if (state.type != TransactionType.TRANSFER && !state.isRule && state.familyPeople.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("For (optional)", style = MaterialTheme.typography.titleSmall)
            val activeUids = state.familyPeople.mapTo(hashSetOf()) { it.uid }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val allSelected = state.selectedFamilyMemberUids.containsAll(activeUids)
                FilterChip(
                    selected = allSelected,
                    enabled = !locked,
                    onClick = { actions.onToggleFamilyTag(ALL_FAMILY_TAG_UID) },
                    label = { Text("All") },
                )
                state.familyTags.forEach { tag ->
                    val tagMembers = state.familyTagLinks.filter { it.tagUid == tag.uid }.map { it.personUid }.toSet()
                    // The number is the tag's active members, so a tap's effect is known before it is made.
                    val activeCount = tagMembers.count { it in activeUids }
                    FilterChip(
                        selected = tagMembers.isNotEmpty() && state.selectedFamilyMemberUids.containsAll(tagMembers),
                        enabled = tagMembers.isNotEmpty() && !locked,
                        onClick = { actions.onToggleFamilyTag(tag.uid) },
                        label = { Text("${tag.name} ($activeCount)") },
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.familyPeople.forEach { person ->
                    FilterChip(
                        selected = person.uid in state.selectedFamilyMemberUids,
                        enabled = !locked,
                        onClick = { actions.onToggleFamilyMember(person.uid) },
                        label = { Text(person.name) },
                    )
                }
            }
            val hasRemovedMembers = state.selectedFamilyMemberUids.any { selectedPerson ->
                state.familyPeople.none { it.uid == selectedPerson }
            }
            if (hasRemovedMembers) {
                Text(
                    "A removed member's share is kept on this entry.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    OutlinedTextField(
        value = state.note,
        onValueChange = actions.onNote,
        label = { Text("Note (optional)") },
        minLines = 2,
        readOnly = locked,
        modifier = Modifier.fillMaxWidth().readOnlySemantics(readOnlyReason).testTag("note"),
    )

    // Last optional field. Not offered for an expense made from a bill (unless an old one already is a refund).
    if (state.type == TransactionType.EXPENSE && (state.billId == null || state.isRefund || state.initiallyRefund)) {
        RefundRow(state, actions, locked, showRefundInfo, onToggleRefundInfo)
    }

    // The bill card replaces this chip for a scanned bill; a bill from Enter manually keeps it. A missing bill shows neither.
    state.billId?.takeIf { state.billCard == null && !state.billLoading && !state.billMissing }?.let { billId ->
        AssistChip(
            onClick = { actions.onOpenBill(billId) },
            enabled = !locked,
            label = { Text("Created from a bill · open bill") },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(18.dp)) },
        )
        Text(
            "Changes made here are not copied back to the bill. To change the split, edit the bill and update its transactions.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    state.sourceRecurringId?.let { ruleId ->
        AssistChip(
            onClick = { actions.onOpenRecurring(ruleId) },
            enabled = !locked,
            label = { Text("Added by a repeating transaction · manage") },
            leadingIcon = { Icon(Icons.Filled.Repeat, contentDescription = null, modifier = Modifier.size(18.dp)) },
        )
    }
}

/**
 * "This is a refund": one toggle for TalkBack (the row), an info button while off, and a line stating the
 * effect with the real amount, account and group while on.
 */
@Composable
private fun RefundRow(
    state: EditFormState,
    actions: EditFormActions,
    locked: Boolean,
    showInfo: Boolean,
    onToggleInfo: () -> Unit,
) {
    val formatter = LocalMoneyFormatter.current
    var titleWidthPx by remember { mutableIntStateOf(0) }
    // Item lines first: Refund on would hide them (a refund that is already on can still be switched off).
    val itemLinesBlock = state.refundBlockedByLines
    Column {
        Box(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = state.isRefund,
                        enabled = !locked && !itemLinesBlock,
                        role = Role.Switch,
                        onValueChange = actions.onRefund,
                    )
                    .readOnlySemantics(if (locked) READ_ONLY_MONTH_CLOSED else null)
                    .testTag("refundRow"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Room for the info button that sits right after the title while the switch is off.
                Column(Modifier.weight(1f).padding(end = if (state.isRefund) 8.dp else 48.dp)) {
                    Text(
                        "This is a refund",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.onSizeChanged { titleWidthPx = it.width },
                    )
                    if (state.isRefund) {
                        Text(
                            refundEffect(state) { formatter.format(it) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (itemLinesBlock) {
                        Text(
                            REMOVE_ITEM_LINES_FIRST,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("refundBlockedNote"),
                        )
                    }
                }
                Switch(checked = state.isRefund, onCheckedChange = null, enabled = !locked && !itemLinesBlock)
            }
            if (!state.isRefund) {
                // A button of its own (not part of the toggle), so tapping it never switches the refund on.
                IconButton(
                    onClick = onToggleInfo,
                    modifier = Modifier.align(Alignment.CenterStart).offset { IntOffset(titleWidthPx, 0) }.size(48.dp),
                ) {
                    Icon(Icons.Filled.Info, contentDescription = "About refunds")
                }
            }
        }
        if (showInfo && !state.isRefund) {
            Text(
                "Money returned to you for a purchase. It increases the account balance and reduces spending in this group.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("refundInfo"),
            )
        }
    }
}

/** "Adds ₹250.00 back to Cash and reduces spending in Groceries." Parts that are not chosen yet are left out. */
internal fun refundEffect(state: EditFormState, format: (Long) -> String): String {
    val amount = (state.amountResult as? ExpressionResult.Valid)?.minor
    val sb = StringBuilder("Adds ").append(if (amount != null) format(amount) else "the amount").append(" back")
    state.account?.let { sb.append(" to ").append(it.name) }
    if (state.category != null) sb.append(" and reduces spending in ").append(state.categoryLabel)
    return sb.append('.').toString()
}
