package com.homebudget.app.ui.bills

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import com.homebudget.app.ui.common.AmountField
import com.homebudget.app.ui.common.ItemSheet
import com.homebudget.app.ui.common.ItemSheetState
import com.homebudget.app.ui.common.LineStockActions
import com.homebudget.app.ui.common.LineStockSheetPart
import com.homebudget.app.ui.common.StockFormEvent
import com.homebudget.app.ui.common.StockMarkLine
import com.homebudget.app.ui.common.TakeOffDialog
import com.homebudget.app.domain.inventory.StockMark
import com.homebudget.app.ui.common.itemIconDescription
import com.homebudget.app.ui.common.itemSheetTitle
import com.homebudget.app.ui.common.quantitySuffix
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import java.time.LocalDate
import com.homebudget.app.ui.common.AmountInputController
import com.homebudget.app.ui.common.AmountOperatorRow
import com.homebudget.app.ui.common.AmountOperatorRowUnderField
import com.homebudget.app.ui.common.rememberAmountInputController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.finance.MissedItemResult
import com.homebudget.app.ui.common.AccountMethodField
import com.homebudget.app.ui.common.PurposeField
import com.homebudget.app.ui.common.methodMark
import com.homebudget.app.ui.common.storedChoiceOf
import com.homebudget.app.ui.edit.missedReasonText
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.bill.BillTextSelection
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.bill.SensitiveInfo
import com.homebudget.app.ui.common.CategoryBadge
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.CategoryPanel
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.SelectField
import com.homebudget.app.ui.common.icon
import com.homebudget.app.ui.theme.LocalFinanceColors
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset

/** Reading the photo of an approved bill again only adds lines (see the view model). */
private const val APPROVED_READ_NOTE =
    "New lines are added as left out. Your lines, the date and the total stay as they are."

private sealed interface ReviewDialog {
    data object Date : ReviewDialog
    data object Time : ReviewDialog
    data class Category(val lineKey: Long) : ReviewDialog
    data object ApplyToUnassigned : ReviewDialog
    data object Delete : ReviewDialog
    data object ReRead : ReviewDialog
    data object Discard : ReviewDialog
    data object Photo : ReviewDialog
    data class BillText(val selectedItemKey: Long?) : ReviewDialog
    data object KeepUntilDate : ReviewDialog
    data object StopKeeping : ReviewDialog
    data object Rotate : ReviewDialog
}

/** Keeps the open dialog across rotation and process death as short text (a line is named by its stable key). */
private val ReviewDialogSaver = Saver<ReviewDialog?, String>(
    save = { d ->
        when (d) {
            null -> ""
            ReviewDialog.Date -> "Date"
            ReviewDialog.Time -> "Time"
            is ReviewDialog.Category -> "Category:${d.lineKey}"
            ReviewDialog.ApplyToUnassigned -> "ApplyToUnassigned"
            ReviewDialog.Delete -> "Delete"
            ReviewDialog.ReRead -> "ReRead"
            ReviewDialog.Discard -> "Discard"
            ReviewDialog.Photo -> "Photo"
            is ReviewDialog.BillText -> "BillText:${d.selectedItemKey ?: ""}"
            ReviewDialog.KeepUntilDate -> "KeepUntilDate"
            ReviewDialog.StopKeeping -> "StopKeeping"
            ReviewDialog.Rotate -> "Rotate"
        }
    },
    restore = { text ->
        val (name, arg) = text.substringBefore(':') to text.substringAfter(':', "")
        when (name) {
            "Date" -> ReviewDialog.Date
            "Time" -> ReviewDialog.Time
            "Category" -> arg.toLongOrNull()?.let { ReviewDialog.Category(it) }
            "ApplyToUnassigned" -> ReviewDialog.ApplyToUnassigned
            "Delete" -> ReviewDialog.Delete
            "ReRead" -> ReviewDialog.ReRead
            "Discard" -> ReviewDialog.Discard
            "Photo" -> ReviewDialog.Photo
            "BillText" -> ReviewDialog.BillText(arg.toLongOrNull())
            "KeepUntilDate" -> ReviewDialog.KeepUntilDate
            "StopKeeping" -> ReviewDialog.StopKeeping
            "Rotate" -> ReviewDialog.Rotate
            else -> null
        }
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillReviewScreen(
    onDone: () -> Unit,
    onManageCategories: () -> Unit,
    onCreateCategory: (name: String, kind: String) -> Unit = { _, _ -> },
    createdCategoryId: Long? = null,
    onCreatedCategoryHandled: () -> Unit = {},
    vm: BillReviewViewModel = hiltViewModel(),
    /** Leaving without the bill having changed; [onDone] is for a bill that was saved, approved or deleted. */
    onClose: () -> Unit = onDone,
    /** Set stock or Add stock item for a line; the new item comes back in [addedStockItem]. */
    onStockScreen: (StockFormEvent) -> Unit = {},
    addedStockItem: String? = null,
    onAddedStockItemHandled: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var dialog by rememberSaveable(stateSaver = ReviewDialogSaver) { mutableStateOf<ReviewDialog?>(null) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(vm) { vm.done.collect { onDone() } }
    LaunchedEffect(vm) { vm.stockScreens.collect { onStockScreen(it) } }
    LaunchedEffect(addedStockItem) {
        addedStockItem?.let { vm.onStockItemAdded(it); onAddedStockItemHandled() }
    }
    LaunchedEffect(createdCategoryId) {
        createdCategoryId?.let { vm.onCategoryCreated(it); onCreatedCategoryHandled() }
    }
    // "Stop keeping" is saved at once, so leaving afterwards reports a changed bill.
    var stopKeepingAsked by rememberSaveable { mutableStateOf(false) }
    val savedInPlace = stopKeepingAsked && !state.storedKept
    val leave = { if (savedInPlace) onDone() else onClose() }
    BackHandler(enabled = state.dirty || savedInPlace) { if (state.dirty) dialog = ReviewDialog.Discard else leave() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.isPosted) "Bill" else "Review bill") },
                navigationIcon = {
                    IconButton(onClick = { if (state.dirty) dialog = ReviewDialog.Discard else leave() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (!state.loading && !state.notFound) {
                        IconButton(onClick = { dialog = ReviewDialog.Delete }) { Icon(Icons.Filled.Delete, contentDescription = "Delete bill") }
                    }
                },
            )
        },
        bottomBar = { if (!state.loading && !state.notFound) ActionBar(state, vm) },
    ) { padding ->
        when {
            state.loading -> LoadingState(Modifier.padding(padding))
            state.notFound -> EmptyState(
                Icons.Filled.ErrorOutline, "Bill not found", "It may have been deleted.", Modifier.padding(padding),
                action = { TextButton(onClick = leave) { Text("Go back") } },
            )
            else -> ReviewContent(state, vm, onDialog = {
                focusManager.clearFocus()
                if (it is ReviewDialog.Category || it is ReviewDialog.ApplyToUnassigned) vm.setCategoryQuery("")
                dialog = it
            }, modifier = Modifier.padding(padding))
        }
    }

    when (val d = dialog) {
        ReviewDialog.Date -> ReviewDatePicker(state.date, onPick = vm::setDate, onDismiss = { dialog = null })
        ReviewDialog.KeepUntilDate -> ReviewDatePicker(
            state.keepUntil ?: state.date.plusYears(KEEP_YEARS), onPick = vm::setKeepUntil, onDismiss = { dialog = null },
        )
        ReviewDialog.StopKeeping -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Stop keeping this bill?") },
            text = { Text("It can then be deleted.") },
            confirmButton = { TextButton(onClick = { dialog = null; stopKeepingAsked = true; vm.stopKeeping() }) { Text("Stop keeping") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        ReviewDialog.Time -> {
            val picker = rememberTimePickerState(initialHour = state.time.hour, initialMinute = state.time.minute)
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Time") },
                text = { TimePicker(state = picker) },
                confirmButton = { TextButton(onClick = { vm.setTime(LocalTime.of(picker.hour, picker.minute)); dialog = null }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        is ReviewDialog.Category -> CategoryPanel(
            categories = state.selectableCategories,
            kind = CategoryKind.EXPENSE,
            usage = state.categoryUsage,
            selectedId = state.lines.firstOrNull { it.key == d.lineKey }?.categoryId,
            query = state.categoryQuery,
            onQueryChange = vm::setCategoryQuery,
            onSelect = { vm.setCategoryQuery(""); vm.setCategory(d.lineKey, it.id); dialog = null },
            onCreate = { name ->
                vm.setCategoryQuery("")
                vm.rememberCategoryLine(d.lineKey)
                dialog = null
                onCreateCategory(name, CategoryKind.EXPENSE.name)
            },
            onManage = { vm.setCategoryQuery(""); dialog = null; onManageCategories() },
            onDismiss = { vm.setCategoryQuery(""); dialog = null },
            title = "Choose group or main group",
        )
        ReviewDialog.ApplyToUnassigned -> CategoryPanel(
            categories = state.selectableCategories,
            kind = CategoryKind.EXPENSE,
            usage = state.categoryUsage,
            selectedId = null,
            query = state.categoryQuery,
            onQueryChange = vm::setCategoryQuery,
            onSelect = { vm.setCategoryQuery(""); vm.applyToUnassigned(it.id); dialog = null },
            onCreate = null,
            onManage = null,
            onDismiss = { vm.setCategoryQuery(""); dialog = null },
            title = "Group for all unassigned lines",
        )
        ReviewDialog.Delete -> ConfirmDialog(
            title = "Delete bill?",
            message = if (state.transactionCount > 0) {
                "The bill, its photo and the ${state.transactionCount} expense transactions created from it will be deleted. This cannot be undone."
            } else {
                "The bill and its photo will be deleted. This cannot be undone."
            },
            confirmLabel = "Delete",
            onConfirm = { dialog = null; vm.delete() },
            onDismiss = { dialog = null },
        )
        ReviewDialog.ReRead -> ConfirmDialog(
            title = "Read the bill again?",
            message = if (state.isPosted) APPROVED_READ_NOTE else
                "The current line items will be replaced by what is read from the photo.",
            confirmLabel = "Read again",
            destructive = false,
            onConfirm = { dialog = null; vm.readText() },
            onDismiss = { dialog = null },
        )
        ReviewDialog.Rotate -> ConfirmDialog(
            title = "Rotate and read again?",
            message = if (state.isPosted) "The photo is turned a quarter turn and read again. $APPROVED_READ_NOTE" else
                "The photo is turned a quarter turn and read again. Your line items may be replaced by what is read.",
            confirmLabel = "Rotate",
            destructive = false,
            onConfirm = { dialog = null; vm.rotatePhoto() },
            onDismiss = { dialog = null },
        )
        ReviewDialog.Discard -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Discard changes?") },
            text = { Text(if (state.isPosted) "Your changes have not been applied to the expenses." else "Your changes to this bill have not been saved.") },
            confirmButton = {
                if (!state.isPosted) {
                    TextButton(onClick = { dialog = null; vm.saveDraft() }) { Text("Save draft") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = null }) { Text("Keep editing") }
                    TextButton(onClick = { dialog = null; leave() }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                }
            },
        )
        ReviewDialog.Photo -> state.imageFile?.let { PhotoViewer(it, state.photoVersion, vm.images) { dialog = null } }
        is ReviewDialog.BillText -> {
            val text = state.ocrText
            if (text.isNullOrBlank()) {
                dialog = null
            } else {
                BillTextPickerSheet(
                    text = text,
                    selectedItemKey = d.selectedItemKey,
                    fractionDigits = state.fractionDigits,
                    onUseShopName = { vm.setMerchant(it); dialog = null },
                    onUseItemName = { key, value -> vm.setDescription(key, value); dialog = null },
                    onUseAmount = { key, minor -> vm.setAmount(key, Money.toEditableText(minor)); dialog = null },
                    onDismiss = { dialog = null },
                )
            }
        }
        null -> Unit
    }

    if (state.missedItemDialog) BillMissedItemDialog(state, vm)

    state.takeOffOffer?.let { TakeOffDialog(it, onYes = vm::takeBoughtItemsOff, onNo = vm::keepListAsItIs) }

    state.stockQuestion?.let { question ->
        BillStockQuestionDialog(
            lines = question.lines,
            ticked = question.ticked,
            onToggle = vm::toggleStockLine,
            onSelectNone = vm::selectNoStockLines,
            onSelectAll = vm::selectAllStockLines,
            onAdd = vm::addToStockAndSave,
            onSkip = vm::saveWithoutAdding,
            onDismiss = vm::dismissStockQuestion,
        )
    }

    state.pendingCategoryChange?.let { change ->
        val learnedGroup = state.categoriesById[change.learnedCategoryId]?.name ?: "another group"
        AlertDialog(
            onDismissRequest = vm::cancelCategoryChange,
            title = { Text("Change category?") },
            text = { Text("${change.itemDescription} is currently $learnedGroup.") },
            confirmButton = {
                Row {
                    TextButton(
                        onClick = { vm.resolveCategoryChange(always = false) },
                        enabled = !state.saving,
                    ) {
                        Text("Only this time")
                    }
                    TextButton(
                        onClick = { vm.resolveCategoryChange(always = true) },
                        enabled = !state.saving,
                    ) {
                        Text("Always")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = vm::cancelCategoryChange, enabled = !state.saving) { Text("Cancel") }
            },
        )
    }

    state.pendingPastCategoryChange?.let { change ->
        val previousGroup = state.categoriesById[change.previousCategoryId]?.name ?: "the current group"
        val newGroup = state.categoriesById[change.categoryId]?.name ?: "the new group"
        AlertDialog(
            onDismissRequest = vm::cancelPastCategoryChange,
            title = { Text("Change past entries too?") },
            text = {
                Text(
                    "${change.foundEntries} past entries for ${change.itemDescription} use $previousGroup. " +
                        "Change them to $newGroup as well?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = vm::resolvePastCategoryChange,
                    enabled = !state.saving,
                ) {
                    Text("Change past entries too")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = vm::cancelPastCategoryChange,
                    enabled = !state.saving,
                ) {
                    Text("Not now")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewDatePicker(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val picker = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state = picker) }
}

/** The Missed item check on Approve: "Add a Missed item?" when the lines are short, or the lines-are-more choice. */
@Composable
private fun BillMissedItemDialog(state: BillReviewState, vm: BillReviewViewModel) {
    val formatter = LocalMoneyFormatter.current
    val check = state.missedItemCheck()
    val total = state.total
    when {
        check is MissedItemResult.Short && total != null -> {
            val group = state.categoriesById[check.categoryId]?.name.orEmpty()
            AlertDialog(
                onDismissRequest = vm::dismissMissedItem,
                title = { Text("Add a Missed item?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("The lines are ${formatter.format(check.difference)} less than the bill total of ${formatter.format(total)}.")
                        Text(
                            "Add a Missed item line of ${formatter.format(check.difference)} in $group " +
                                "${missedReasonText(check.reason)}?",
                        )
                    }
                },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = vm::addMissedItemAndApprove, modifier = Modifier.testTag("missedAddAndApprove")) { Text("Add and Approve") }
                        TextButton(onClick = vm::addMissedItem, modifier = Modifier.testTag("missedAdd")) { Text("Add") }
                        TextButton(onClick = vm::dismissMissedItem, modifier = Modifier.testTag("missedCancel")) { Text("Cancel") }
                    }
                },
            )
        }
        check is MissedItemResult.Over && total != null -> AlertDialog(
            onDismissRequest = vm::dismissMissedItem,
            title = { Text("Lines are more than the bill total") },
            text = {
                Text(
                    "The lines are ${formatter.format(check.difference)} more than the bill total of ${formatter.format(total)} " +
                        "(lines ${formatter.format(state.itemsTotal)}).",
                )
            },
            confirmButton = {
                TextButton(onClick = vm::useLinesTotal, modifier = Modifier.testTag("missedUseTotal")) { Text("Use the lines' total") }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissMissedItem, modifier = Modifier.testTag("missedCancel")) { Text("Cancel") }
            },
        )
        // The lines changed so the check no longer applies: close the stale dialog.
        else -> LaunchedEffect(Unit) { vm.dismissMissedItem() }
    }
}

@Composable
private fun ReviewContent(state: BillReviewState, vm: BillReviewViewModel, onDialog: (ReviewDialog) -> Unit, modifier: Modifier) {
    val categories = state.categoriesById
    var selectedLineKey by rememberSaveable { mutableStateOf(state.lines.firstOrNull { it.included }?.key) }
    val amountInput = rememberAmountInputController()
    var sheetKey by rememberSaveable { mutableStateOf<Long?>(null) }
    state.lines.withIndex().firstOrNull { it.value.key == sheetKey }?.let { (index, line) ->
        ItemSheet(
            title = itemSheetTitle(line.description, index + 1),
            initial = ItemSheetState.forLine(line.amountText, line.quantityMilli, line.unit, state.fractionDigits),
            currencySymbol = state.currencySymbol,
            readOnly = false,
            onDismiss = { sheetKey = null; vm.onItemSheetClosed() },
            onDone = { vm.applyItemSheet(line.key, it); sheetKey = null; vm.onItemSheetClosed() },
            stock = {
                LineStockSheetPart(
                    line.key.toString(), state.stock,
                    LineStockActions(
                        onAddToStock = vm::addLineToStock, onChoose = vm::chooseStockItem, onNotStock = vm::notAStockItem,
                        onLoadChoices = vm::loadStockChoices, onSheetClosed = vm::onItemSheetClosed,
                    ),
                    readOnly = state.stock.monthClosed,
                )
            },
        )
    }
    Column(modifier.imePadding()) {
    LazyColumn(
        Modifier.weight(1f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { PhotoCard(state, vm.images, onOpenPhoto = { onDialog(ReviewDialog.Photo) }, onRead = {
            if (state.lines.isEmpty()) vm.readText() else onDialog(ReviewDialog.ReRead)
        }, onRotate = {
            if (state.userEdited) onDialog(ReviewDialog.Rotate) else vm.rotatePhoto()
        }) }

        if (state.sensitiveKinds.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = "Sensitive information warning",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            "This photo seems to show ${SensitiveInfo.describe(state.sensitiveKinds)}. Consider retaking it without that.",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }

        if (state.ocrText?.isNotBlank() == true) {
            item {
                OutlinedButton(
                    onClick = { onDialog(ReviewDialog.BillText(selectedLineKey)) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Bill text")
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.merchant,
                    onValueChange = vm::setMerchant,
                    label = { Text("Shop / merchant") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.receiptNumber,
                    onValueChange = vm::setReceiptNumber,
                    label = { Text("Receipt no. (optional)") },
                    supportingText = { Text(state.receiptError ?: "Up to ${BillRepository.MAX_RECEIPT_NUMBER} characters. Not unique, never used as the bill's ID.") },
                    isError = state.receiptError != null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("billReceiptNumber"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectField(
                        label = "Date", value = state.date.format(DateFormats.date), onClick = { onDialog(ReviewDialog.Date) },
                        leading = { Icon(Icons.Filled.CalendarToday, contentDescription = null) }, showArrow = false,
                        modifier = Modifier.weight(1.2f),
                    )
                    SelectField(
                        label = "Time", value = state.time.format(DateFormats.time), onClick = { onDialog(ReviewDialog.Time) },
                        leading = { Icon(Icons.Filled.Schedule, contentDescription = null) }, showArrow = false,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    AccountMethodField(
                        label = "Paid from",
                        groups = state.accountGroups,
                        selectedAccount = state.account,
                        selectedMethod = state.selectedMethod,
                        selectedMark = methodMark(state.selectedMethod, state.accountId),
                        storedChoice = storedChoiceOf(state.storedPair, state.allAccounts, state.paymentMethods),
                        isRefund = false,
                        error = if (!state.showProblems) null else if (state.accountId == null) "Required" else state.accountError,
                        readOnlyReason = null,
                        onPick = vm::pickAccount,
                        modifier = Modifier.weight(1.2f),
                    )
                    AmountField(
                        value = state.totalText,
                        onValueChange = vm::setTotal,
                        onCommit = vm::commitTotal,
                        label = "Bill total",
                        prefix = state.currencySymbol,
                        error = if (state.showProblems || !stillTyping(state.amountResult(state.totalText))) state.totalError else null,
                        preview = null,
                        decimalKeyboard = true,
                        controller = amountInput,
                        modifier = Modifier.weight(1f),
                        testTag = "billTotal",
                    )
                }
                AmountOperatorRowUnderField(amountInput, "billTotal")
                if (state.accountIsInvestment) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Text(
                            "This bill is paid from an investment account. Pick another Paid from account to approve it again; " +
                                "to move money out of an investment, use a transfer.",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp).testTag("billInvestmentNotice"),
                        )
                    }
                    Text(
                        "Choose a bank, cash or card account.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PurposeField(
                    purposes = state.purposes,
                    selectedId = state.purposeId,
                    keptId = state.storedPurposeId,
                    readOnlyReason = null,
                    error = if (state.showProblems) state.purposeError else null,
                    onSelect = vm::setPurpose,
                    onCreate = vm::createPurpose,
                    onMakeActive = vm::makePurposeActive,
                    tag = "billPurpose",
                )
                KeepForWarranty(
                    state,
                    onToggle = { on ->
                        if (on) vm.startKeeping()
                        else if (state.storedKept) onDialog(ReviewDialog.StopKeeping) else vm.stopKeeping()
                    },
                    onPickDate = { onDialog(ReviewDialog.KeepUntilDate) },
                )
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Line items (${state.lines.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (state.lines.any { it.included && it.categoryId == null }) {
                    TextButton(onClick = { onDialog(ReviewDialog.ApplyToUnassigned) }) { Text("Fill blanks") }
                }
                TextButton(onClick = { vm.addLine() }) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Add line")
                }
            }
        }

        if (state.lines.isEmpty()) {
            item {
                Text(
                    if (state.imageFile == null) "Add each item on the bill with its amount and group."
                    else "No items yet. Read the photo, or add the items yourself.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        itemsIndexed(state.lines, key = { _, line -> line.key }) { index, line ->
            LineCard(
                line = line,
                mark = state.stock.marks[line.key.toString()],
                markReadOnly = state.stock.monthClosed,
                lineNumber = index + 1,
                onItemDetails = { sheetKey = line.key },
                onAmountFocus = { vm.onAmountFocus(line.key) },
                categories = categories,
                currencySymbol = state.currencySymbol,
                amountError = if (state.showProblems || (line.amountText.isNotEmpty() && !stillTyping(state.lineAmountResult(line.amountText)))) state.amountError(line) else null,
                categoryMissing = state.showProblems && line.included && line.categoryId == null,
                onDescription = { vm.setDescription(line.key, it) },
                onAmount = { vm.setAmount(line.key, it) },
                onCommitAmount = { vm.commitAmount(line.key) },
                amountInput = amountInput,
                onIncluded = { vm.setIncluded(line.key, it) },
                onPickCategory = { onDialog(ReviewDialog.Category(line.key)) },
                onRemove = { vm.removeLine(line.key) },
                onSelect = { selectedLineKey = line.key },
            )
        }

        item { TotalsCard(state) }

        if (state.split.isNotEmpty()) item { SplitCard(state) }

        if (state.showProblems && state.problems.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Before approving:", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        state.problems.take(8).forEach { Text("• $it", color = MaterialTheme.colorScheme.onErrorContainer) }
                        if (state.problems.size > 8) Text("…and ${state.problems.size - 8} more", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        state.ocrText?.takeIf { it.isNotBlank() }?.let { text ->
            item { OcrTextSection(text) }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
    AmountOperatorRow(amountInput)
    }
}

/** Keep for warranty: the switch, the end date, and the lock label (text, never an icon alone). */
@Composable
private fun KeepForWarranty(state: BillReviewState, onToggle: (Boolean) -> Unit, onPickDate: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = state.keepEnabled, role = Role.Switch, onValueChange = onToggle)
                .testTag("billKeepSwitch"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Keep for warranty", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Can't be deleted until you stop keeping it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = state.keepEnabled, onCheckedChange = null)
        }
        val until = state.keepUntil
        if (state.keepEnabled && until != null) {
            SelectField(
                label = "Keep until", value = until.format(DateFormats.date), onClick = onPickDate,
                leading = { Icon(Icons.Filled.CalendarToday, contentDescription = null) }, showArrow = false,
                error = state.keepError,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(keepLabel(until), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("billKeepLabel"))
            }
            Text(
                "5 years after the bill date by default. It never unlocks the bill by itself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PhotoCard(
    state: BillReviewState,
    images: BillImageStore,
    onOpenPhoto: () -> Unit,
    onRead: () -> Unit,
    onRotate: () -> Unit,
) {
    if (state.imageFile == null) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BillThumbnail(
                state.imageFile, images, 72,
                Modifier.clickable(onClickLabel = "View bill photo", onClick = onOpenPhoto),
                version = state.photoVersion,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.reading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                        Text("Reading the bill on your device…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Text(
                        state.readMessage ?: if (state.ocrText == null) "Not read yet" else "Tap the photo to compare it with the items",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onRead, enabled = !state.reading) {
                        Icon(Icons.Filled.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (state.ocrText == null) "Read text" else "Read again")
                    }
                    OutlinedButton(onClick = onRotate, enabled = !state.saving, modifier = Modifier.testTag("rotatePhoto")) {
                        Icon(Icons.Filled.Rotate90DegreesCw, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Rotate")
                    }
                }
            }
        }
    }
}

/** One bill line: Item | Amount, then Group and Main group (e.g. Veggie · ₹40 → Vegetables → Groceries). */
@Composable
private fun LineCard(
    line: BillLineUi,
    mark: StockMark?,
    markReadOnly: Boolean,
    lineNumber: Int,
    onItemDetails: () -> Unit,
    onAmountFocus: () -> Unit,
    categories: Map<Long, Category>,
    currencySymbol: String,
    amountError: String?,
    categoryMissing: Boolean,
    onDescription: (String) -> Unit,
    onAmount: (String) -> Unit,
    onCommitAmount: () -> Unit,
    amountInput: AmountInputController,
    onIncluded: (Boolean) -> Unit,
    onPickCategory: () -> Unit,
    onRemove: () -> Unit,
    onSelect: () -> Unit,
) {
    val category = line.categoryId?.let(categories::get)
    val main = category?.parentId?.let(categories::get) ?: category
    val group = category?.takeIf { it.parentId != null }
    val contentAlpha = if (line.included) 1f else 0.5f
    Card(
        onClick = onSelect,
        modifier = Modifier.testTag("bill-line"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 10.dp).graphicsLayer { alpha = contentAlpha }) {
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(
                    checked = line.included,
                    onCheckedChange = onIncluded,
                    modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = "Include ${line.description.ifBlank { "line" }}" },
                )
                OutlinedTextField(
                    value = line.description,
                    onValueChange = onDescription,
                    label = { Text("Item") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                AmountField(
                    value = line.amountText,
                    onValueChange = onAmount,
                    onCommit = onCommitAmount,
                    label = "Amount",
                    prefix = currencySymbol,
                    error = amountError,
                    preview = null,
                    decimalKeyboard = true,
                    controller = amountInput,
                    modifier = Modifier.width(116.dp),
                    testTag = "billLineAmount",
                    imeAction = ImeAction.Next,
                    onFocus = onAmountFocus,
                    operatorRowKey = "billLine:${line.key}",
                )
                IconButton(onClick = onRemove, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove ${line.description.ifBlank { "line" }}")
                }
            }
            AmountOperatorRowUnderField(amountInput, "billLine:${line.key}")
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    quantitySuffix(line.quantityMilli, line.unit).orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).testTag("billLineQuantity"),
                )
                IconButton(onClick = onItemDetails, modifier = Modifier.testTag("billLineItemDetails")) {
                    Icon(Icons.Filled.Inventory2, contentDescription = itemIconDescription(lineNumber))
                }
            }
            Row(Modifier.padding(start = 12.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectField(
                    label = "Group",
                    value = group?.name ?: if (main != null) "—" else "",
                    onClick = onPickCategory,
                    leading = group?.let { g -> { CategoryBadge(CategoryIcons.of(g.iconKey), Color(g.colorArgb), null, size = 24) } },
                    error = if (categoryMissing) "Choose a group" else null,
                    showArrow = false,
                    modifier = Modifier.weight(1f),
                    wrap = true,
                )
                SelectField(
                    label = "Main group",
                    value = main?.name ?: "",
                    onClick = onPickCategory,
                    showArrow = false,
                    wrap = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (line.suggested && category != null) {
                Row(Modifier.padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.size(4.dp))
                    Text("Suggested. Tap Group to change it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (line.systemAdded) {
                Text("Added by the app", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
            }
            if (!line.included) {
                Text("Excluded: this line will not be added", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
            }
            mark?.let { StockMarkLine(it, onClick = onItemDetails, modifier = Modifier.padding(start = 16.dp), readOnly = markReadOnly) }
        }
    }
}

@Composable
internal fun TotalsCard(state: BillReviewState) {
    val fmt = LocalMoneyFormatter.current
    val fc = LocalFinanceColors.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AmountRow("Items total", fmt.format(state.itemsTotal))
            state.total?.let { AmountRow("Bill total", fmt.format(it)) }
            val diff = state.difference
            when {
                diff == null || diff == 0L -> if (diff == 0L) Text("Items match the bill total ✓", style = MaterialTheme.typography.bodySmall, color = fc.income)
                diff > 0 -> Text(
                    "Lines ${fmt.format(state.itemsTotal)} · ${fmt.format(diff)} less than the bill total",
                    style = MaterialTheme.typography.bodySmall, color = fc.warning,
                )
                else -> Text(
                    "Lines ${fmt.format(state.itemsTotal)} · ${fmt.format(-diff)} more than the bill total",
                    style = MaterialTheme.typography.bodySmall, color = fc.warning,
                )
            }
        }
    }
}

@Composable
private fun AmountRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
    }
}

/** How the bill is split: each main group, with its groups underneath. */
@Composable
private fun SplitCard(state: BillReviewState) {
    val fmt = LocalMoneyFormatter.current
    val categories = state.categoriesById
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Split", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(
                "Approving adds ${state.postingCount} ${if (state.postingCount == 1) "expense" else "expenses"}, one per group.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.split.forEach { group ->
                val main = categories[group.mainGroupId]
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    main?.let { CategoryBadge(CategoryIcons.of(it.iconKey), Color(it.colorArgb), null, size = 28) }
                    Spacer(Modifier.size(8.dp))
                    AmountRow(main?.name ?: "Unknown", fmt.format(group.amount), bold = true)
                }
                group.lines.forEach { line ->
                    val c = categories[line.categoryId]
                    val name = if (line.categoryId == group.mainGroupId) "${c?.name ?: "Unknown"} (no group)" else c?.name ?: "Unknown"
                    Row(Modifier.padding(start = 36.dp)) {
                        Text(
                            "$name · ${line.itemCount} ${if (line.itemCount == 1) "item" else "items"}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(fmt.format(line.amount), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            val unassigned = state.lines.count { it.included && it.categoryId == null }
            if (unassigned > 0) {
                Text("$unassigned ${if (unassigned == 1) "line has" else "lines have"} no group yet", style = MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.warning)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun BillTextPickerSheet(
    text: String,
    selectedItemKey: Long?,
    fractionDigits: Int,
    onUseShopName: (String) -> Unit,
    onUseItemName: (Long, String) -> Unit,
    onUseAmount: (Long, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedLine by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Bill text",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val lines = BillTextSelection.splitLines(text)
            if (lines.isEmpty()) {
                Text(
                    "No recognised text is available.",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.height(280.dp)) {
                    itemsIndexed(lines) { index, line ->
                        TextButton(
                            onClick = { selectedLine = line },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("bill-text-line-$index"),
                        ) {
                            Text(line, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            selectedLine?.let { line ->
                HorizontalDivider()
                Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(line, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onUseShopName(line) }) {
                        Text("Use as shop name")
                    }
                    if (selectedItemKey != null) {
                        TextButton(onClick = { onUseItemName(selectedItemKey, line) }) {
                            Text("Use as item name")
                        }
                        BillTextSelection.extractAmountMinor(line, fractionDigits)?.let { minor ->
                            TextButton(onClick = { onUseAmount(selectedItemKey, minor) }) {
                                Text("Use as amount")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OcrTextSection(text: String) {
    var expanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide text read from the bill" else "Show text read from the bill")
            }
            if (expanded) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) {
                    Text("Copy all")
                }
            }
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(12.dp)
                        .testTag("ocr-text"),
                )
            }
            Text(
                "Long-press the text to select and copy part of it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ActionBar(state: BillReviewState, vm: BillReviewViewModel) {
    val fc = LocalFinanceColors.current
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!state.isPosted) {
                OutlinedButton(onClick = { vm.saveDraft() }, enabled = !state.saving && !state.changingPurpose, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text("Save draft", maxLines = 1)
                }
            }
            val n = state.postingCount
            Button(
                onClick = vm::approve,
                enabled = !state.saving && !state.reading && !state.changingPurpose,
                colors = ButtonDefaults.buttonColors(containerColor = fc.expense, contentColor = fc.onExpense),
                modifier = Modifier.weight(if (state.isPosted) 1f else 1.4f).height(48.dp).testTag("approve"),
            ) {
                Text(
                    when {
                        state.isPosted -> "Update expenses ($n)"
                        n == 0 -> "Approve & add"
                        else -> "Approve & add $n"
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

/** Full-screen bill photo with pinch-to-zoom and pan. */
@Composable
private fun PhotoViewer(imageFile: String, version: Int, images: BillImageStore, onClose: () -> Unit) {
    val bitmap by produceState<ImageBitmap?>(null, imageFile, version) {
        value = images.loadBitmap(imageFile, BillImageStore.MAX_EDGE)?.asImageBitmap()
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            bitmap?.let {
                Image(
                    it,
                    contentDescription = "Bill photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .transformable(transform)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )
            } ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.5f), androidx.compose.foundation.shape.CircleShape)) {
                Icon(Icons.Filled.Close, contentDescription = "Close photo", tint = Color.White)
            }
        }
    }
}

/** An unfinished sum or a value not above zero yet is not flagged while typing, only on Approve. */
private fun stillTyping(r: ExpressionResult): Boolean =
    r is ExpressionResult.Unfinished || r is ExpressionResult.NotPositive
