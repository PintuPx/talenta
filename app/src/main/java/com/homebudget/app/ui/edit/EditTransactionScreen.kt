package com.homebudget.app.ui.edit

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.State
import androidx.compose.runtime.MutableState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import java.time.LocalDate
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
import com.homebudget.app.ui.common.AccountMethodField
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.BackGuardWithDuplicate
import com.homebudget.app.ui.common.ItemSheet
import com.homebudget.app.ui.common.ItemSheetState
import com.homebudget.app.ui.common.LineStockActions
import com.homebudget.app.ui.common.LineStockSheetPart
import com.homebudget.app.ui.common.StockFormEvent
import com.homebudget.app.ui.common.StockMarkLine
import com.homebudget.app.ui.common.TakeOffDialog
import com.homebudget.app.ui.common.itemIconDescription
import com.homebudget.app.ui.common.itemSheetTitle
import com.homebudget.app.ui.common.quantitySuffix
import androidx.compose.material.icons.filled.Inventory2
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.AmountOperatorRowUnderField
import com.homebudget.app.ui.common.isKeyboardDocked
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.CategoryPanel
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.PurposeField
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.domain.category.categoryNames
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.ui.common.amountPreview
import com.homebudget.app.ui.common.icon
import com.homebudget.app.ui.common.methodMark
import com.homebudget.app.ui.common.rememberAmountInputController
import com.homebudget.app.ui.common.storedChoiceOf
import com.homebudget.app.ui.monthclose.LockedMonthNotice
import com.homebudget.app.ui.common.RepeatingName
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
    /** "Repeat this payment" for that credit card. */
    onRepeatPayment: (Long) -> Unit = {},
    onOpenHistory: (String) -> Unit = {},
    onManageMembers: () -> Unit = {},
    /** Opens the expense this form's entry was already saved as. */
    onOpenSaved: (Long) -> Unit = {},
    /** Set stock or Add stock item for a line; the new item comes back in [addedStockItem]. */
    onStockScreen: (StockFormEvent) -> Unit = {},
    addedStockItem: String? = null,
    onAddedStockItemHandled: () -> Unit = {},
    vm: EditTransactionViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var moveMenuOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.done.collect { onDone() } }
    LaunchedEffect(vm) { vm.stockScreens.collect { onStockScreen(it) } }
    LaunchedEffect(addedStockItem) {
        addedStockItem?.let { vm.onStockItemAdded(it); onAddedStockItemHandled() }
    }
    // Going to the background or to another screen: typing not yet written to the saved state is written now.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.flushDraft() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.readNotifications() }
    val context = LocalContext.current
    val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.readNotifications() }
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
                                state.isCardPayment -> "Record payment"
                                state.isRaise -> "Raise transaction"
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
                            Box {
                                IconButton(onClick = { moveMenuOpen = true }, modifier = Modifier.testTag("moreMenu")) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
                                }
                                DropdownMenu(expanded = moveMenuOpen, onDismissRequest = { moveMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text(if (state.inPrivateSpace) "Move to shared" else "Make private") },
                                        onClick = { moveMenuOpen = false; vm.requestMove() },
                                        modifier = Modifier.testTag("moveEntry"),
                                    )
                                }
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
                        onRepeat = vm::setRepeat, onOpenRecurring = onOpenRecurring,
                        onManageMembers = onManageMembers,
                        onDelete = { confirmDelete = true },
                        onOptionalExpanded = vm::setOptionalExpanded,
                        onAddItems = vm::addItems, onAddLine = vm::addLine, onRemoveLine = vm::removeLine,
                        onLineItem = vm::setLineItem, onLineAmount = vm::setLineAmount, onCommitLineAmount = vm::commitLineAmount,
                        onLineAmountFocus = vm::onLineAmountFocus, onApplyItemSheet = vm::applyItemSheet,
                        onLineCategory = vm::setLineCategory, onLineFocusHandled = vm::onLineFocusHandled,
                        onPickAccount = vm::pickAccount, onPurpose = vm::setPurpose,
                        onCreatePurpose = vm::createPurpose, onMakePurposeActive = vm::makePurposeActive,
                        onMissedAddAndSave = vm::addMissedItemAndSave, onMissedAdd = vm::addMissedItem,
                        onUseLinesTotal = vm::useLinesTotal, onConfirmDuplicate = vm::confirmDuplicate,
                        onDismissDialog = vm::dismissDialog,
                        onAmountMode = vm::setAmountMode, onExecutionMode = vm::setExecutionMode, onBillOffset = vm::setBillOffsetDays,
                        onReminder = { days ->
                            val turnedOn = state.reminderDays == null && days != null
                            vm.setReminderDays(days)
                            // Asked when Remind me is turned on, never at app start. After a refusal the choice is still saved.
                            if (turnedOn && !state.notificationsOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onNotificationSettings = { openNotificationSettings(context) },
                        onPaymentType = vm::setPaymentType, onConfirmRepeatedPayment = vm::confirmRepeatedPayment,
                        onRepeatPayment = { state.cardPaymentFor?.let(onRepeatPayment) },
                        onPause = vm::pauseRule, onResume = vm::resumeRule,
                        onConfirmRuleChanges = vm::confirmRuleChanges,
                        stock = LineStockActions(
                            onAddToStock = vm::addLineToStock, onChoose = vm::chooseStockItem, onNotStock = vm::notAStockItem,
                            onLoadChoices = vm::loadStockChoices, onSheetClosed = vm::onItemSheetClosed,
                        ),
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
    } else if (confirmDelete && state.isRule && state.ruleOutstanding.isNotEmpty()) {
        // M050-21: outstanding items are kept (can still be raised) or skipped.
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (state.ruleName.isBlank() || state.ruleName == RepeatingName.FALLBACK) "Delete repeating transaction?" else "Delete ${state.ruleName}?") },
            text = { Text(outstandingText(state.ruleOutstanding)) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { confirmDelete = false; vm.delete(keepOutstanding = true) }, modifier = Modifier.testTag("deleteKeep")) { Text("Keep them") }
                    TextButton(onClick = { confirmDelete = false; vm.delete(keepOutstanding = false) }, modifier = Modifier.testTag("deleteSkip")) { Text("Skip them") }
                    TextButton(onClick = { confirmDelete = false }, modifier = Modifier.testTag("deleteCancel")) { Text("Cancel") }
                }
            },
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

    state.takeOffOffer?.let { TakeOffDialog(it, onYes = vm::takeBoughtItemsOff, onNo = vm::keepListAsItIs) }

    state.savedDifferentlyId?.let { id ->
        SavedDifferentlyDialog(
            onOpen = { vm.dismissSavedDifferently(); onOpenSaved(id) },
            onKeepEditing = vm::dismissSavedDifferently,
        )
    }

    state.moveDialog?.let { d ->
        AlertDialog(
            onDismissRequest = vm::dismissMoveDialog,
            title = { Text(d.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(d.message)
                    d.others.forEach { Text(it) }
                    d.footer?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = if (d.refusal) vm::dismissMoveDialog else vm::confirmMove, modifier = Modifier.testTag("moveConfirm")) {
                    Text(if (d.refusal) "OK" else if (d.toPrivate) "Make private" else "Move to shared")
                }
            },
            dismissButton = if (d.refusal) null else ({
                TextButton(onClick = vm::dismissMoveDialog, modifier = Modifier.testTag("moveCancel")) { Text("Cancel") }
            }),
        )
    }
}

/** "2 outstanding items: Thu, 5 Nov 2026 and Sat, 5 Dec 2026. Transactions already added are kept." */
internal fun outstandingText(dates: List<LocalDate>): String {
    val days = dates.map { it.format(DateFormats.dayHeader) }
    val joined = if (days.size == 1) days[0] else days.dropLast(1).joinToString(", ") + " and " + days.last()
    val head = if (days.size == 1) "1 outstanding item" else "${days.size} outstanding items"
    return "$head: $joined. Transactions already added are kept."
}

data class EditFormActions(
    val onType: (TransactionType) -> Unit = {},
    val onAmount: (String) -> Unit = {},
    val onCommitAmount: () -> Unit = {},
    val onAccount: (Long) -> Unit = {},
    /** A tap in the Account list of an expense: the account, and its method or none. */
    val onPickAccount: (accountId: Long, methodId: Long?) -> Unit = { _, _ -> },
    val onPurpose: (Long?) -> Unit = {},
    val onCreatePurpose: (String) -> Unit = {},
    val onMakePurposeActive: (Long) -> Unit = {},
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
    val onAmountMode: (AmountMode) -> Unit = {},
    val onExecutionMode: (ExecutionMode) -> Unit = {},
    /** Bill date chosen: days before the due date, or null for none. */
    val onBillOffset: (Int?) -> Unit = {},
    /** Remind me chosen: days before the dates, or null for off. */
    val onReminder: (Int?) -> Unit = {},
    val onNotificationSettings: () -> Unit = {},
    val onPaymentType: (CardPaymentType) -> Unit = {},
    /** "Save anyway" on the repeated payment question. */
    val onConfirmRepeatedPayment: () -> Unit = {},
    val onRepeatPayment: () -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    /** "Save" on the "Save changes?" confirmation of a rule edit. */
    val onConfirmRuleChanges: () -> Unit = {},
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
    /** The Stock part of the item sheet. */
    val stock: LineStockActions = LineStockActions(),
)

private enum class FormDialog { ACCOUNT, TO_ACCOUNT, CATEGORY, DATE, TIME, REPEAT, LINE_CATEGORY, BILL_DATE, REMINDER }

internal const val READ_ONLY_MONTH_CLOSED = "Read-only: month closed"
internal const val REMOVE_ITEM_LINES_FIRST = "Remove the item lines first."
private val FormPadding = 16.dp

/** Save found this new entry stored already with other values; nothing was written. */
@Composable
internal fun SavedDifferentlyDialog(onOpen: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        text = { Text("This expense was already saved with different details. Your changes here haven't been saved.") },
        confirmButton = {
            TextButton(onClick = onOpen, modifier = Modifier.testTag("openSaved")) { Text("Open saved expense") }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing, modifier = Modifier.testTag("savedKeepEditing")) { Text("Keep editing") }
        },
    )
}

/** Label of the Save button; the first matching rule wins. */
internal fun saveLabel(state: EditFormState): String = when {
    state.isRule -> "Save repeating transaction"
    state.isEdit -> "Save changes"
    state.repeat != null -> "Save and repeat"
    state.type == TransactionType.EXPENSE && state.isRefund -> "Save refund"
    state.type == TransactionType.INCOME -> "Save income"
    state.type == TransactionType.EXPENSE -> "Save expense"
    state.isCardPayment -> "Save payment"
    else -> "Save transfer"
}

/**
 * Stateless form, so it can be UI-tested without Hilt or a database.
 *
 * One scrolling list: required fields first, then the collapsible Optional information. The action bar is
 * pinned below the list, above the keyboard; a closed month has no bar, and in landscape the bar is hidden
 * while the keyboard is docked at the bottom, so the field being typed stays visible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTransactionForm(state: EditFormState, actions: EditFormActions, modifier: Modifier = Modifier) {
    var dialogName by rememberSaveable { mutableStateOf<String?>(null) }
    // The line group picker is "LINE_CATEGORY:<line uid>".
    val dialog = dialogName?.let { name -> runCatching { FormDialog.valueOf(name.substringBefore(':')) }.getOrNull() }
    val dialogLineUid = dialogName?.substringAfter(':', "")?.ifEmpty { null }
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

    val scroll = rememberScrollState()
    LaunchedEffect(state.errors) {
        if (state.errors.isNotEmpty() && state.errors.keys != setOf(TxField.PURPOSE)) scroll.animateScrollTo(0)
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val keyboardDocked = isKeyboardDocked()

    // With a docked keyboard the operator row sits under the form (and under the bar), so it ends up directly
    // above the keyboard. Otherwise each amount field shows its own row under itself.
    Column(modifier.fillMaxSize().imePadding()) {
        // The bar takes its own space below the list, so a field scrolled into view (or focused while the
        // keyboard is up) always ends above the bar, never under it.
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
                OptionalSection(state, actions, readOnlyReason, billReason, ::open)
            }
        }
        if (!locked && !(landscape && keyboardDocked)) ActionBar(state, actions)
        AmountOperatorRow(amountInput)
    }

    when (dialog) {
        FormDialog.ACCOUNT -> ChoiceDialog(
            title = if (state.isCardPayment) "Paid from" else if (state.type == TransactionType.TRANSFER) "From account" else "Account",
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
        FormDialog.REMINDER -> ChoiceDialog(
            title = "Remind me",
            options = REMINDER_CHOICES,
            selected = state.reminderDays,
            label = ::reminderLabel,
            onSelect = { actions.onReminder(it); close() },
            onDismiss = { close() },
        )
        FormDialog.BILL_DATE -> {
            var none by rememberSaveable { mutableStateOf(state.billOffsetDays == null) }
            var days by rememberSaveable { mutableStateOf(state.billOffsetDays?.toString().orEmpty()) }
            AlertDialog(
                onDismissRequest = { close() },
                title = { Text("Bill date") },
                text = {
                    BillDateDialogContent(
                        none = none,
                        onNoneChange = { none = it },
                        days = days,
                        onDaysChange = { days = it },
                        maxDays = state.billOffsetMax,
                    )
                },
                confirmButton = {
                    BillDateOkButton(onClick = { actions.onBillOffset(billOffsetOf(none, days)); close() })
                },
                dismissButton = { TextButton(onClick = { close() }) { Text("Cancel") } },
            )
        }
        null -> Unit
    }

    when (state.pendingDialog) {
        SaveDialog.MISSED_ITEM -> MissedItemDialog(state, actions)
        SaveDialog.DUPLICATE -> DuplicateDialog(state, actions)
        SaveDialog.RULE_CHANGES -> RuleChangesDialog(state, actions)
        SaveDialog.REPEATED_PAYMENT -> RepeatedPaymentDialog(state, actions)
        null -> Unit
    }
}

/**
 * Body of the Bill date dialog. Kept separate from the AlertDialog only because Robolectric's Compose tests never go
 * idle with a text field inside an AlertDialog window (a test-environment limit), so tests render this directly.
 */
@Composable
internal fun BillDateDialogContent(
    none: Boolean,
    onNoneChange: (Boolean) -> Unit,
    days: String,
    onDaysChange: (String) -> Unit,
    maxDays: Int,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton) { onNoneChange(true) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = none, onClick = null)
            Spacer(Modifier.width(8.dp))
            Text("No bill date")
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton) { onNoneChange(false) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = !none, onClick = null)
            Spacer(Modifier.width(8.dp))
            Text("Days before the due date")
        }
        OutlinedTextField(
            value = days,
            onValueChange = { v -> onDaysChange(v.filter(Char::isDigit).take(3)) },
            enabled = !none,
            label = { Text("Days (0 to $maxDays)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("billDays"),
        )
    }
}

/** The Bill date dialog's OK button (separate from the dialog window for the same test reason as [BillDateDialogContent]). */
@Composable
internal fun BillDateOkButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("billDateOk")) { Text("OK") }
}

/** The days the Bill date dialog reports: none when "No bill date" is chosen, else the typed days (null if empty). */
internal fun billOffsetOf(none: Boolean, days: String): Int? = if (none) null else days.toIntOrNull()

/** "Save changes?" before an edit that leaves earlier cycles on the old values (Q10). */
@Composable
private fun RuleChangesDialog(state: EditFormState, actions: EditFormActions) {
    val text = state.ruleConfirmText
    if (text == null) {
        // After process death the text is gone: close the stale dialog.
        LaunchedEffect(Unit) { actions.onDismissDialog() }
        return
    }
    AlertDialog(
        onDismissRequest = actions.onDismissDialog,
        title = { Text("Save changes?") },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = actions.onConfirmRuleChanges, modifier = Modifier.testTag("ruleChangesSave")) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDialog, modifier = Modifier.testTag("ruleChangesCancel")) { Text("Cancel") }
        },
    )
}

/** Asked before an equal card payment is saved a second time within 24 hours. */
@Composable
private fun RepeatedPaymentDialog(state: EditFormState, actions: EditFormActions) {
    val earlier = state.repeatedPayment
    if (earlier == null) {
        // After process death the details are gone: close the stale dialog.
        LaunchedEffect(Unit) { actions.onDismissDialog() }
        return
    }
    val amount = LocalMoneyFormatter.current.format(earlier.amount)
    val at = "${earlier.at.format(DateFormats.date)}, ${earlier.at.format(DateFormats.time)}"
    AlertDialog(
        onDismissRequest = actions.onDismissDialog,
        title = { Text("Save this payment again?") },
        text = { Text("A payment of $amount from ${earlier.sourceName} to ${earlier.cardName} was already saved on $at. Save another?") },
        confirmButton = {
            TextButton(onClick = actions.onConfirmRepeatedPayment, modifier = Modifier.testTag("repeatedPaymentSave")) { Text("Save anyway") }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDialog, modifier = Modifier.testTag("repeatedPaymentCancel")) { Text("Cancel") }
        },
    )
}

/** Label with its icon and Help icon in a row above the control, and one grey helper line (M050-23, M050-26). */
@Composable
private fun LabeledControlHeader(icon: ImageVector, label: String, helpId: String, helper: String) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleSmall)
            HelpIcon(helpId)
        }
        Text(helper, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    val moneyFormatter = LocalMoneyFormatter.current
    state.raiseCaption?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("raiseCaption"))
    }
    if (!state.typeLocked) {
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
    }
    if (state.isRule && state.paused) PausedBanner(state, actions)
    if (state.showRuleFields) {
        LabeledControlHeader(
            Icons.Filled.Payments, "Fixed / Variable", HelpIds.REPEATING_AMOUNT_MODE,
            "Choose Fixed for a known amount, or Variable when the amount changes.",
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            AmountMode.entries.forEachIndexed { i, mode ->
                SegmentedButton(
                    selected = state.amountMode == mode,
                    onClick = { actions.onAmountMode(mode) },
                    // A refund can't have a variable amount.
                    enabled = !locked && !(mode == AmountMode.VARIABLE && state.isRefund),
                    shape = SegmentedButtonDefaults.itemShape(i, AmountMode.entries.size),
                    label = { Text(if (mode == AmountMode.FIXED) "Fixed" else "Variable") },
                    modifier = Modifier.testTag(if (mode == AmountMode.FIXED) "amountFixed" else "amountVariable"),
                )
            }
        }
        CardPaymentTypeField(state, actions, locked, onRepeatForm = true)
        if (state.estimateMode) {
            Surface(
                tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag("variableInfo"),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(
                        if (state.paymentType != null) {
                            "This transaction will repeat with a variable amount. The estimate is used only when the statement figure is not available."
                        } else {
                            "This transaction will repeat with a variable amount. The estimate only fills the amount when you raise it."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    if (state.isCardPayment) {
        CardPaymentPanel(state)
        CardPaymentTypeField(state, actions, locked)
    }

    AmountField(
        value = state.amountText,
        onValueChange = actions.onAmount,
        onCommit = actions.onCommitAmount,
        label = if (state.estimateMode) "Estimate (optional)" else if (state.showLines) "Total" else "Amount",
        prefix = state.currencySymbol,
        error = state.errors[TxField.AMOUNT] ?: state.amountTypingWarning,
        preview = amountPreview(state.amountResult) { moneyFormatter.format(it) },
        decimalKeyboard = state.fractionDigits > 0,
        controller = amountInput,
        modifier = Modifier.fillMaxWidth().readOnlySemantics(readOnlyReason),
        testTag = "amount",
        readOnly = locked,
    )
    AmountOperatorRowUnderField(amountInput, "amount")

    if (state.type != TransactionType.TRANSFER && !state.showLines) {
        val cat = state.category
        val names = cat?.let { c -> categoryNames(c, state.allCategories) }
        SelectField(
            label = "Category",
            value = names?.name.orEmpty(),
            supporting = names?.main,
            spokenValue = names?.takeIf { it.main != null }?.spoken,
            wrap = true,
            onClick = { actions.onCategoryQuery(""); open(FormDialog.CATEGORY) },
            error = state.errors[TxField.CATEGORY],
            leading = cat?.let { { CategoryBadge(CategoryIcons.of(it.iconKey), Color(it.colorArgb), null, size = 28) } },
            modifier = Modifier.testTag("category"),
            readOnlyReason = readOnlyReason,
        )
    }
    ItemLinesSection(state, actions, amountInput, locked, openLineGroup)

    val noSource = state.isCardPayment && state.paymentSources.isEmpty()
    if (state.offersMethods) {
        AccountMethodField(
            label = "Account",
            groups = state.accountGroups,
            selectedAccount = state.account,
            selectedMethod = state.selectedMethod,
            selectedMark = methodMark(state.selectedMethod, state.accountId),
            storedChoice = storedChoiceOf(state.storedPair, state.allAccounts, state.paymentMethods),
            isRefund = state.isRefund,
            error = state.errors[TxField.ACCOUNT],
            readOnlyReason = readOnlyReason,
            onPick = actions.onPickAccount,
            modifier = Modifier.testTag("account"),
        )
        if (state.methodNotCopied) FormNote(METHOD_NOT_COPIED, "methodNotCopied")
    } else SelectField(
        label = if (state.isCardPayment) "Paid from" else if (state.type == TransactionType.TRANSFER) "From account" else "Account",
        value = state.account?.name ?: "",
        onClick = { open(FormDialog.ACCOUNT) },
        error = if (noSource) "No account can pay this card. Add a Cash, Savings, Current or Other account first."
        else state.errors[TxField.ACCOUNT],
        supporting = if (state.isCardPayment && !noSource) {
            state.account?.let { a -> "Balance ${moneyFormatter.format(state.balances[a.id] ?: 0L)}" } ?: "Choose the account you pay from"
        } else null,
        leading = state.account?.let { { Icon(it.type.icon(), contentDescription = null) } },
        modifier = Modifier.testTag("account"),
        readOnlyReason = readOnlyReason,
    )

    if (state.type == TransactionType.TRANSFER) {
        SelectField(
            label = "To account",
            value = state.toAccount?.name ?: "",
            onClick = { open(FormDialog.TO_ACCOUNT) },
            error = state.errors[TxField.TO_ACCOUNT],
            supporting = if (state.isCardPayment) {
                "Owed ${moneyFormatter.format(state.cardOwed)}" + (state.cardDue?.takeIf { state.cardStatement !is CardStatementFigures.Available }?.let { " · Due ${it.format(DateFormats.dayHeader)}" } ?: "")
            } else null,
            leading = state.toAccount?.let { { Icon(it.type.icon(), contentDescription = null) } },
            modifier = Modifier.testTag("toAccount"),
            readOnlyReason = if (state.isCardPayment) "The card you are paying" else readOnlyReason,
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
            error = state.scheduleError,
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
    if (state.raiseDueMonthClosed) {
        Text(
            "The due month is closed, so this is added to the current month.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("raiseClosedNote"),
        )
    }
    if (state.balanceDateWarning) {
        Text(
            "This is before the card's balance date. The opening debt may already include it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("balanceDateWarning"),
        )
    }
    if (state.isCardPayment && !state.isRaise) RepeatPaymentRow(actions, locked)
}

/** Paused rule: "Paused since Tue, 10 Nov 2026. Nothing is due while paused." with Resume (48 dp). */
@Composable
private fun PausedBanner(state: EditFormState, actions: EditFormActions) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().testTag("pausedBanner"),
    ) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.pausedSince?.let { "Paused since ${it.format(DateFormats.dayHeader)}" } ?: "Paused",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text("Nothing is due while paused.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = actions.onResume, modifier = Modifier.heightIn(min = 48.dp).testTag("resume")) { Text("Resume") }
        }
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
        state.linesAllowed && !locked -> OutlinedButton(
            onClick = actions.onAddItems,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("addItems"),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("Add items")
                }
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
    val linesSum = FinanceRules.linesTotal(
        state.lines.map { (LineQuantity.evaluate(it.amountText, state.fractionDigits) as? ExpressionResult.Valid)?.minor ?: 0L },
    )
    // Nothing can be saved into a closed month, so the stock choices are locked while the date is in one.
    val stockLocked = locked || state.dateMonthClosed
    val sheetUidState = rememberSaveable { mutableStateOf<String?>(null) }
    var sheetUid by sheetUidState
    // Stable holders, so a line card is recomposed only when its own values change (not on every key press elsewhere).
    val currentActions = rememberUpdatedState(actions)
    val currentOpenGroup = rememberUpdatedState(openLineGroup)
    state.lines.withIndex().firstOrNull { it.value.uid == sheetUid }?.let { (index, line) ->
        ItemSheet(
            title = itemSheetTitle(line.item, index + 1),
            initial = ItemSheetState.forLine(line.amountText, line.quantityMilli, line.unit, state.fractionDigits),
            currencySymbol = state.currencySymbol,
            readOnly = locked,
            onDismiss = { sheetUid = null; actions.stock.onSheetClosed() },
            onDone = { actions.onApplyItemSheet(line.uid, it); sheetUid = null; actions.stock.onSheetClosed() },
            stock = { LineStockSheetPart(line.uid, state.stock, actions.stock, readOnly = stockLocked) },
        )
    }
    Column(Modifier.fillMaxWidth().testTag("itemLines"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Items · " + if (count == 1) "1 line" else "$count lines",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.testTag("linesHeader"),
        )
        state.lines.forEachIndexed { index, line ->
            key(line.uid) {
                ItemLineCard(
                    line = line,
                    mark = state.stock.marks[line.uid],
                    n = index + 1,
                    error = state.lineErrors[line.uid],
                    requestFocus = state.pendingFocusUid == line.uid,
                    locked = locked,
                    stockLocked = stockLocked,
                    fractionDigits = state.fractionDigits,
                    currencySymbol = state.currencySymbol,
                    groups = groups,
                    amountInput = amountInput,
                    actions = currentActions,
                    onOpenGroup = currentOpenGroup,
                    openSheetUid = sheetUidState,
                )
            }
        }
        if (!locked) {
            OutlinedButton(
                onClick = actions.onAddLine,
                enabled = count < TransactionRepository.MAX_LINES,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("addLine"),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text("Add line")
            }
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

/** One item line. Its parameters are compared, so typing in another field or line leaves it as it is. */
@Composable
private fun ItemLineCard(
    line: EditLineState,
    mark: StockMark?,
    n: Int,
    error: String?,
    requestFocus: Boolean,
    locked: Boolean,
    stockLocked: Boolean,
    fractionDigits: Int,
    currencySymbol: String,
    groups: LineCategoryLookup,
    amountInput: com.homebudget.app.ui.common.AmountInputController,
    actions: State<EditFormActions>,
    onOpenGroup: State<(String) -> Unit>,
    openSheetUid: MutableState<String?>,
) {
    val formatter = LocalMoneyFormatter.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            runCatching { focus.requestFocus() }
            actions.value.onLineFocusHandled()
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
                    onValueChange = { actions.value.onLineItem(line.uid, it) },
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
                    onClick = { openSheetUid.value = line.uid },
                    modifier = Modifier.size(48.dp).padding(top = 4.dp).testTag("line${n}ItemDetails"),
                ) {
                    Icon(Icons.Filled.Inventory2, contentDescription = itemIconDescription(n))
                }
                if (!locked) {
                    IconButton(
                        onClick = { actions.value.onRemoveLine(line.uid) },
                        modifier = Modifier.size(48.dp).padding(top = 4.dp).testTag("line${n}Remove"),
                    ) {
                        Icon(Icons.Filled.RemoveCircleOutline, contentDescription = "Remove line $n")
                    }
                }
            }
            val result = LineQuantity.evaluate(line.amountText, fractionDigits)
            val suffix = quantitySuffix(line.quantityMilli, line.unit)
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AmountField(
                    value = line.amountText,
                    onValueChange = { actions.value.onLineAmount(line.uid, it) },
                    onCommit = { actions.value.onCommitLineAmount(line.uid) },
                    label = "Amount",
                    prefix = currencySymbol,
                    error = if (result is ExpressionResult.Unfinished || result is ExpressionResult.NotPositive || result is ExpressionResult.Empty) null
                    else com.homebudget.app.ui.common.amountWarning(result, fractionDigits),
                    preview = amountPreview(result) { formatter.format(it) },
                    decimalKeyboard = fractionDigits > 0,
                    controller = amountInput,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Line $n amount" },
                    testTag = "line${n}Amount",
                    readOnly = locked,
                    onFocus = { actions.value.onLineAmountFocus(line.uid) },
                    operatorRowKey = "line:${line.uid}",
                )
                if (suffix != null) {
                    Text(
                        suffix,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 20.dp).testTag("line${n}Quantity"),
                    )
                }
            }
            AmountOperatorRowUnderField(amountInput, "line:${line.uid}")
            val cat = groups.category(line.categoryId)
            val names = groups.names(line.categoryId)
            SelectField(
                label = "Group",
                value = names?.name.orEmpty(),
                supporting = names?.main,
                spokenValue = names?.takeIf { it.main != null }?.spoken,
                wrap = true,
                onClick = { actions.value.onCategoryQuery(""); onOpenGroup.value(line.uid) },
                leading = cat?.let { { CategoryBadge(CategoryIcons.of(it.iconKey), Color(it.colorArgb), null, size = 28) } },
                modifier = Modifier.semantics { contentDescription = "Line $n group" }.testTag("line${n}Group"),
                readOnlyReason = if (locked) READ_ONLY_MONTH_CLOSED else null,
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("line${n}Error"))
            }
            mark?.let { StockMarkLine(it, onClick = { openSheetUid.value = line.uid }, readOnly = stockLocked) }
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
            enabled = !state.saving && !state.saveBlocked && !state.changingPurpose,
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
            if (state.isRule) {
                // Pause and Delete sit above the pinned Save; a paused rule is resumed from its banner.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!state.paused) {
                        OutlinedButton(
                            onClick = actions.onPause,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("pause"),
                        ) { Text("Pause") }
                    }
                    delete(Modifier.weight(1f))
                }
                save(Modifier.fillMaxWidth())
            } else if (state.isEdit) {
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
        if (state.showRuleFields) RuleFields(state, actions, readOnlyReason, open)
    }

    // People: an entry's shares, or a rule's For people (expense rules only; income and transfer rules have none).
    val forApplies = when {
        state.type == TransactionType.TRANSFER -> false
        state.repeat != null -> state.type == TransactionType.EXPENSE
        else -> true
    }
    if (forApplies && FeatureFlags.FAMILY_EXPENSES && state.familyPeople.isEmpty()) {
        // Without members the people choices were hidden entirely, so tags alone gave no way to mark an entry.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("For (optional)", style = MaterialTheme.typography.titleSmall)
            Text(
                if (state.familyTags.isEmpty()) "Add family members to mark who this is for."
                else "Add family members and put them in your tags to mark who this is for.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = actions.onManageMembers, enabled = !locked, modifier = Modifier.testTag("manageMembers")) { Text("Add members") }
            LeftOutNote(state)
        }
    }
    if (forApplies && state.familyPeople.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("For (optional)", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.isTagPicked(ALL_FAMILY_TAG_UID),
                    enabled = !locked,
                    onClick = { actions.onToggleFamilyTag(ALL_FAMILY_TAG_UID) },
                    label = { Text("All") },
                )
                state.familyTags.forEach { tag ->
                    // The number is the tag's active members, so a tap's effect is known before it is made.
                    val activeCount = state.activeTagMembers(tag.uid).size
                    // A tag is a group of people: with no active member it is not offered.
                    if (activeCount > 0) {
                        FilterChip(
                            selected = state.isTagPicked(tag.uid),
                            enabled = !locked,
                            onClick = { actions.onToggleFamilyTag(tag.uid) },
                            label = { Text("${tag.name} ($activeCount)") },
                        )
                    }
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
            LeftOutNote(state)
        }
    }
    if (state.offersMethods) {
        // The form scrolls to its top for every other problem; this field is far below it.
        val purposeInView = remember { BringIntoViewRequester() }
        LaunchedEffect(state.errors) {
            if (state.errors.keys == setOf(TxField.PURPOSE)) purposeInView.bringIntoView()
        }
        Row(Modifier.bringIntoViewRequester(purposeInView), verticalAlignment = Alignment.CenterVertically) {
            PurposeField(
                purposes = state.purposes,
                selectedId = state.purposeId,
                keptId = state.storedPurposeId,
                readOnlyReason = readOnlyReason ?: billReason,
                error = state.errors[TxField.PURPOSE],
                onSelect = actions.onPurpose,
                onCreate = actions.onCreatePurpose,
                onMakeActive = actions.onMakePurposeActive,
                modifier = Modifier.weight(1f),
            )
            HelpIcon(HelpIds.EXPENSE_PURPOSE)
        }
        if (state.purposeNotCopied) FormNote(PURPOSE_NOT_COPIED, "purposeNotCopied")
    } else if (state.type == TransactionType.EXPENSE) {
        FormNote(SET_ON_EACH_EXPENSE, "setOnEachExpense")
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
        RefundRow(state, actions, locked)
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

@Composable
private fun FormNote(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(tag),
    )
}

/** Bill date (not on income) and When due of a repeating entry or rule. */
@Composable
private fun RuleFields(state: EditFormState, actions: EditFormActions, readOnlyReason: String?, open: (FormDialog) -> Unit) {
    if (state.type != TransactionType.INCOME) {
        LabeledControlHeader(
            Icons.Filled.CalendarToday, "Bill date", HelpIds.REPEATING_BILL_DATE,
            "Optional: when the bill usually arrives.",
        )
        SelectField(
            label = "",
            value = when (val days = state.billOffsetDays) {
                null -> "No bill date"
                0 -> "On the due date"
                1 -> "1 day before the due date"
                else -> "$days days before the due date"
            },
            onClick = { open(FormDialog.BILL_DATE) },
            modifier = Modifier.testTag("billDate"),
            readOnlyReason = readOnlyReason,
        )
    }
    LabeledControlHeader(
        Icons.Filled.Schedule, "When due", HelpIds.REPEATING_WHEN_DUE,
        "Choose whether Talenta asks before adding the entry or adds it automatically.",
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val modes = if (state.asksFirstOnly) listOf(ExecutionMode.ASK) else ExecutionMode.entries
        modes.forEachIndexed { i, mode ->
            SegmentedButton(
                selected = state.whenDue == mode,
                onClick = { actions.onExecutionMode(mode) },
                enabled = readOnlyReason == null,
                shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                label = { Text(if (mode == ExecutionMode.ASK) "Ask me first" else "Automatically add") },
                modifier = Modifier.testTag(if (mode == ExecutionMode.ASK) "whenAsk" else "whenAuto"),
            )
        }
    }
    Text(
        if (state.whenDue == ExecutionMode.AUTO) "Added on the due date when only one is due." else "Waits for you to raise it.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "Decides what happens on the due date, for all open cycles.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.autoNeedsFixed) {
        Text(AUTO_NEEDS_FIXED, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("autoNeedsFixed"))
    }
    LabeledControlHeader(
        Icons.Filled.Notifications, "Remind me", HelpIds.REPEATING_REMIND_ME,
        "Applies from the next cycle. Paid and skipped cycles don't change.",
    )
    SelectField(
        label = "",
        value = reminderLabel(state.reminderDays),
        onClick = { open(FormDialog.REMINDER) },
        modifier = Modifier.testTag("remindMe"),
        readOnlyReason = readOnlyReason,
    )
    if (state.reminderDays != null && !state.notificationsOn) {
        Text(
            "Notifications are off, so reminders won't show. Your choice is saved.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("notificationsOff"),
        )
        TextButton(onClick = actions.onNotificationSettings, modifier = Modifier.testTag("notificationSettings")) { Text("Open settings") }
    }
}

internal fun reminderLabel(days: Int?): String = when (days) {
    null -> "Off"
    0 -> "On the day"
    1 -> "1 day before"
    else -> "$days days before"
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // A phone without that screen: the text above still says that notifications are off.
    }
}

/** Says who a tag tap or Duplicate did not pick. */
@Composable
private fun LeftOutNote(state: EditFormState) {
    val names = state.leftOutNames
    if (names.isNotEmpty()) {
        Text("Inactive people were left out: ${names.joinToString(", ")}.", style = MaterialTheme.typography.bodySmall)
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
) {
    val formatter = LocalMoneyFormatter.current
    var titleWidthPx by remember { mutableIntStateOf(0) }
    // The title line's height: the info button is centred on this line only, never on the notes under it.
    var titleLineHeightPx by remember { mutableIntStateOf(0) }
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
                    // At least as tall as the info button, so the button stays clear of the notes below.
                    Box(
                        Modifier.heightIn(min = 48.dp).onSizeChanged { titleLineHeightPx = it.height },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            "This is a refund",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.onSizeChanged { titleWidthPx = it.width },
                        )
                    }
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
                // A help icon of its own (not part of the toggle), so tapping it never switches the refund on. Like every
                // HelpIcon it is hidden when the Financial concepts help is off; the text stays in Settings > Help.
                HelpIcon(
                    HelpIds.EXPENSE_REFUND,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(titleWidthPx, (titleLineHeightPx - 48.dp.roundToPx()) / 2) },
                )
            }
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
