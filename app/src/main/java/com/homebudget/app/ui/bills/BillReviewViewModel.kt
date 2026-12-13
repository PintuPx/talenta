package com.homebudget.app.ui.bills

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.BulkWriteResult
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.WriteResult
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillSplit
import com.homebudget.app.domain.bill.CategorySuggester
import com.homebudget.app.domain.bill.SplitGroup
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.finance.MissedItem
import com.homebudget.app.domain.finance.MissedItemLine
import com.homebudget.app.domain.finance.MissedItemResult
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.bill.SensitiveInfo
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.navigation.BillRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import javax.inject.Inject

private const val CATEGORY_QUERY_KEY = "categoryQuery"
private const val CREATE_LINE_KEY = "createCategoryLine"
private const val DRAFT_KEY = "billReviewDraft"
/** How many characters of a receipt number may be typed; more than [BillRepository.MAX_RECEIPT_NUMBER] shows an error. */
private const val RECEIPT_TYPING_LIMIT = 60
internal const val KEEP_YEARS = 5L
internal const val KEEP_BEFORE_BILL_DATE = "The keep-until date can't be before the bill date."
internal fun investmentSkippedNote(count: Int): String = when {
    count <= 0 -> ""
    count == 1 -> " 1 entry on a bill paid from an investment account was left unchanged. Change its Paid from first."
    else -> " $count entries on bills paid from an investment account were left unchanged. Change their Paid from first."
}
internal const val UNDO_UNAVAILABLE = "Undo is no longer available."
internal const val DELETE_REQUEST_SENT = "Change request sent. The bill stays until the Admin approves it."
internal const val KEEP_REQUEST_SENT =
    "Change request sent. This bill stays kept for warranty until the Admin approves it."

/** Said when Undo of Change past entries met closed months: nothing, or only part, was undone. */
internal fun undoClosedMonthsMessage(undone: BulkWriteResult, authorCanReopenMonths: Boolean): String {
    val what = if (undone.applied + undone.pendingApproval == 0) {
        "Nothing was undone because the months are closed. "
    } else {
        "Only part was undone: ${undone.skippedClosedMonths} skipped because their months are closed. "
    }
    return what + if (authorCanReopenMonths) "Reopen the months and change them again." else "Only the Admin can change those."
}
internal const val MAX_CATEGORY_QUERY = 60

/** One editable line on the review page. [key] is a local id that stays stable while editing. */
data class BillLineUi(
    val key: Long,
    val description: String,
    val amountText: String,
    val categoryId: Long?,
    val included: Boolean = true,
    /** True while the category is the app's suggestion and the user has not changed it. */
    val suggested: Boolean = false,
    /** v6 fields carried through review so a save or approve does not wipe them. */
    val quantityMilli: Long? = null,
    val unit: String? = null,
    /** True for the line the Missed item check added; kept when the line is renamed or its amount changes. */
    val systemAdded: Boolean = false,
    /** What was typed in the amount before it became its result (`5*30`); screen state only, never saved. */
    val typedText: String? = null,
    /** The line's database id; 0 for a new line. Unchanged lines keep it so a save only edits what changed. */
    val id: Long = 0,
)

/** One line of a [BillReviewDraft]; mirrors [BillLineUi]. */
@Serializable
data class DraftBillLine(
    val key: Long,
    val id: Long = 0,
    val description: String = "",
    val amountText: String = "",
    val categoryId: Long? = null,
    val included: Boolean = true,
    val suggested: Boolean = false,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    val typedText: String? = null,
)

/**
 * Everything the user can change on the bill review, as plain values, written to the saved state on every
 * change so a half-edited bill survives rotation and process death. Dates and times are ISO text.
 */
@Serializable
data class BillReviewDraft(
    val merchant: String = "",
    val date: String = "",
    val time: String = "",
    val accountId: Long? = null,
    val totalText: String = "",
    val receiptNumber: String = "",
    val keepEnabled: Boolean = false,
    val keepUntil: String? = null,
    val lines: List<DraftBillLine> = emptyList(),
    val preserveLearnedKeys: Set<String> = emptySet(),
    val dirty: Boolean = false,
    val showProblems: Boolean = false,
    val missedItemDialog: Boolean = false,
    /** The space it was typed in; a draft of another space (or an older one without it) is dropped, never restored. */
    val privateSpace: Boolean? = null,
)

private val draftJson = Json { ignoreUnknownKeys = true }

internal fun BillReviewState.toDraft() = BillReviewDraft(
    merchant = merchant, date = date.toString(), time = time.toString(), accountId = accountId, totalText = totalText,
    receiptNumber = receiptNumber, keepEnabled = keepEnabled, keepUntil = keepUntil?.toString(),
    lines = lines.map {
        DraftBillLine(it.key, it.id, it.description, it.amountText, it.categoryId, it.included, it.suggested, it.quantityMilli, it.unit, it.systemAdded, it.typedText)
    },
    preserveLearnedKeys = preserveLearnedKeys, dirty = dirty, showProblems = showProblems, missedItemDialog = missedItemDialog,
)

internal fun BillReviewState.withDraft(d: BillReviewDraft) = copy(
    merchant = d.merchant,
    date = runCatching { LocalDate.parse(d.date) }.getOrDefault(date),
    time = runCatching { LocalTime.parse(d.time) }.getOrDefault(time),
    accountId = d.accountId,
    totalText = d.totalText,
    receiptNumber = d.receiptNumber,
    keepEnabled = d.keepEnabled,
    keepUntil = d.keepUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    lines = d.lines.map {
        BillLineUi(
            it.key, it.description, it.amountText, it.categoryId, it.included, it.suggested, it.quantityMilli, it.unit,
            it.systemAdded, it.typedText, it.id,
        )
    },
    preserveLearnedKeys = d.preserveLearnedKeys,
    dirty = d.dirty, showProblems = d.showProblems, missedItemDialog = d.missedItemDialog,
)

private fun decodeBillDraft(text: String?): BillReviewDraft? =
    if (text.isNullOrEmpty()) null else runCatching { draftJson.decodeFromString(BillReviewDraft.serializer(), text) }.getOrNull()

/** Item text of the line added by the Missed item check on a bill. */
internal const val BILL_MISSED_ITEM_TEXT = "Missed item"

data class BillReviewState(
    val loading: Boolean = true,
    val notFound: Boolean = false,
    val billId: Long = 0,
    val status: BillStatus = BillStatus.DRAFT,
    val imageFile: String? = null,
    val merchant: String = "",
    val date: LocalDate = LocalDate.now(),
    val time: LocalTime = LocalTime.NOON,
    val accountId: Long? = null,
    val totalText: String = "",
    val lines: List<BillLineUi> = emptyList(),
    val ocrText: String? = null,
    val sensitiveKinds: Set<SensitiveInfo.Kind> = emptySet(),
    val learnedCategories: Map<String, Long> = emptyMap(),
    val preserveLearnedKeys: Set<String> = emptySet(),
    val pendingCategoryChange: PendingCategoryChange? = null,
    val pendingPastCategoryChange: PendingPastCategoryChange? = null,
    val reading: Boolean = false,
    val readMessage: String? = null,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    val showProblems: Boolean = false,
    val transactionCount: Int = 0,
    val fractionDigits: Int = 2,
    val currencySymbol: String = "",
    val allAccounts: List<Account> = emptyList(),
    val allCategories: List<Category> = emptyList(),
    /** Account and groups the posted entries already use; allowed even if archived or retired since. */
    val keptAccountId: Long? = null,
    val keptCategoryIds: Set<Long> = emptySet(),
    /** How recently and how often each category is used in the current space, for the category panel. */
    val categoryUsage: Map<Long, CategoryUsage> = emptyMap(),
    /** Text typed in the category panel's search field. */
    val categoryQuery: String = "",
    /** True while the Missed item dialog is open; the dialog's content is recomputed from the lines. */
    val missedItemDialog: Boolean = false,
    val receiptNumber: String = "",
    /** Keep for warranty switch and its end date (the date is set whenever the switch is on). */
    val keepEnabled: Boolean = false,
    val keepUntil: LocalDate? = null,
    /** True when the saved bill is kept for warranty; turning the switch off then asks first. */
    val storedKept: Boolean = false,
) {
    val categoriesById: Map<Long, Category> get() = allCategories.associateBy { it.id }
    val account: Account? get() = allAccounts.firstOrNull { it.id == accountId }
    /** No investment account is offered: a bill is never paid from one (money into an investment is a transfer). */
    val selectableAccounts: List<Account>
        get() = allAccounts.filter { (!it.archived || it.id == accountId) && it.type != AccountType.INVESTMENT }

    /** True for a bill saved before 0.4.0 whose Paid from is an investment account; it must be changed to approve. */
    val accountIsInvestment: Boolean get() = account?.type == AccountType.INVESTMENT

    /** Friendly problem with the receipt number; null when fine. */
    val receiptError: String?
        get() = if (receiptNumber.trim().length > BillRepository.MAX_RECEIPT_NUMBER) {
            "A receipt number has at most ${BillRepository.MAX_RECEIPT_NUMBER} characters"
        } else null

    /** Problem with the keep-until date; null when fine or the switch is off. */
    val keepError: String?
        get() = if (keepEnabled && keepUntil != null && keepUntil < date) KEEP_BEFORE_BILL_DATE else null

    /** Active expense main groups and groups (plus anything already used on this bill). */
    val selectableCategories: List<Category>
        get() {
            val used = lines.mapNotNullTo(HashSet()) { it.categoryId }
            val byId = categoriesById
            val usedParents = used.mapNotNullTo(HashSet()) { byId[it]?.parentId }
            return allCategories.filter { c ->
                val parentActive = c.parentId?.let { byId[it]?.active } ?: true
                c.kind == CategoryKind.EXPENSE && ((c.active && parentActive) || c.id in used || c.id in usedParents)
            }
        }

    fun amountResult(text: String): ExpressionResult = AmountExpression.evaluate(text, false, fractionDigits)

    /** A line also takes `quantity × price`, whose quantity has 3 decimals whatever the currency has. */
    fun lineAmountResult(text: String): ExpressionResult = LineQuantity.evaluate(text, fractionDigits)

    fun amountOf(line: BillLineUi): Long? = (lineAmountResult(line.amountText) as? ExpressionResult.Valid)?.minor

    fun amountError(line: BillLineUi): String? = when (val r = lineAmountResult(line.amountText)) {
        is ExpressionResult.Valid -> null
        ExpressionResult.Empty -> "Required"
        ExpressionResult.TooManyDecimals -> "Too many decimals"
        ExpressionResult.TooLarge -> "Too large"
        ExpressionResult.NotPositive -> "Must be > 0"
        else -> amountWarning(r, fractionDigits)
    }

    /** Problem with the bill total text; null when empty or fine. */
    val totalError: String?
        get() = when (val r = amountResult(totalText)) {
            is ExpressionResult.Valid, ExpressionResult.Empty -> null
            ExpressionResult.TooManyDecimals -> "Too many decimals"
            ExpressionResult.TooLarge -> "Too large"
            ExpressionResult.NotPositive -> "Must be > 0"
            else -> amountWarning(r, fractionDigits)
        }

    val total: Long? get() = (amountResult(totalText) as? ExpressionResult.Valid)?.minor

    /** Lines as domain items; an invalid amount becomes 0 so that validation reports it. */
    val items: List<BillItem>
        get() = lines.mapIndexed { i, l ->
            BillItem(
                billId = billId, position = i, description = l.description, amount = amountOf(l) ?: 0,
                categoryId = l.categoryId, included = l.included, id = l.id,
                quantityMilli = l.quantityMilli, unit = l.unit, systemAdded = l.systemAdded,
            )
        }

    /** What the Missed item check says for the included lines; null when the bill total is unknown. */
    fun missedItemCheck(): MissedItemResult? {
        val t = total ?: return null
        return MissedItem.check(t, items.filter { it.included }.map { MissedItemLine(it.categoryId, it.amount) })
    }

    val itemsTotal: Long get() = BillSplit.includedTotal(items)

    /** Bill total minus included items, when the bill total is known (e.g. tax or charges not itemised). */
    val difference: Long? get() = total?.let { it - itemsTotal }

    val split: List<SplitGroup> get() = BillSplit.summary(items, categoriesById)
    val postingCount: Int get() = BillSplit.postingLines(items).size
    val problems: List<String>
        get() = BillSplit.problems(
            items, accountId, categoriesById,
            accountArchived = account?.archived == true && accountId != keptAccountId,
            keptCategoryIds = keptCategoryIds,
            accountIsInvestment = accountIsInvestment,
        ) + listOfNotNull(receiptError, keepError) + lines.mapIndexedNotNull { i, l ->
            LineQuantity.problem(l.quantityMilli, l.unit)?.let { "${l.description.ifBlank { "Line ${i + 1}" }}: $it" }
        }
    val isPosted: Boolean get() = status == BillStatus.POSTED
}

data class PendingCategoryChange(
    val lineKey: Long,
    val categoryId: Long,
    val itemDescription: String,
    val learnedCategoryId: Long,
)

data class PendingPastCategoryChange(
    val itemDescription: String,
    val previousCategoryId: Long,
    val categoryId: Long,
    val foundEntries: Int,
)

@HiltViewModel
class BillReviewViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val bills: BillRepository,
    private val accounts: AccountRepository,
    private val categories: CategoryRepository,
    private val settings: SettingsRepository,
    val images: BillImageStore,
    private val messages: UserMessages,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private val billId = savedStateHandle.toRoute<BillRoute>().id
    private val _state = MutableStateFlow(
        BillReviewState(billId = billId, categoryQuery = savedStateHandle.get<String>(CATEGORY_QUERY_KEY).orEmpty()),
    )
    val state: StateFlow<BillReviewState> = _state.asStateFlow()

    private val _done = Channel<Unit>(Channel.CONFLATED)
    val done = _done.receiveAsFlow()

    private var nextKey = 1L

    /** True when the review came back from the saved state; the database then only fills what the draft lacks. */
    private val restored: Boolean

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the review was opened in, read once: a later change of space must not re-stamp the draft. */
    private val openedInPrivateSpace = inPrivateSpace()

    init {
        // Drafts remember their space: one typed in the other space is dropped.
        val draft = decodeBillDraft(savedStateHandle.get<String>(DRAFT_KEY))?.takeIf { it.privateSpace == inPrivateSpace() }
        if (draft == null) savedStateHandle.remove<String>(DRAFT_KEY)
        restored = draft != null
        if (draft != null) {
            _state.update { it.withDraft(draft) }
            nextKey = (draft.lines.maxOfOrNull { it.key } ?: 0L) + 1
        }
        viewModelScope.launch {
            _state.map { s -> s.takeIf { !it.loading && !it.notFound }?.toDraft() }
                .distinctUntilChanged()
                .collect { d -> if (d != null) savedStateHandle[DRAFT_KEY] = draftJson.encodeToString(BillReviewDraft.serializer(), d.copy(privateSpace = openedInPrivateSpace)) }
        }
        viewModelScope.launch {
            combine(accounts.observeAccounts(), categories.observeCategories()) { a, c -> a to c }
                .collect { (a, c) -> _state.update { it.copy(allAccounts = a, allCategories = c) } }
        }
        viewModelScope.launch {
            categories.observeUsage().collect { u -> _state.update { it.copy(categoryUsage = u) } }
        }
        viewModelScope.launch { load() }
    }

    /** Text of the category panel's search field; kept across process death, cleared when the panel closes. */
    fun setCategoryQuery(text: String) {
        val q = text.take(MAX_CATEGORY_QUERY)
        savedStateHandle[CATEGORY_QUERY_KEY] = q
        _state.update { it.copy(categoryQuery = q) }
    }

    /** Remembers which line asked to create a category, so the new one can be given to it on return. */
    fun rememberCategoryLine(key: Long) { savedStateHandle[CREATE_LINE_KEY] = key }

    /** Gives the just-created category to the line that asked for it. */
    fun onCategoryCreated(id: Long) {
        val key = savedStateHandle.get<Long>(CREATE_LINE_KEY) ?: return
        savedStateHandle.remove<Long>(CREATE_LINE_KEY)
        setCategory(key, id)
    }

    private suspend fun load() {
        val fmt = MoneyFormatter(settings.settings.first().currencyCode)
        val bill = bills.get(billId)
        if (bill == null) {
            _state.update { it.copy(loading = false, notFound = true) }
            return
        }
        val items = bills.items(billId)
        val learnedCategories = bills.learnedRules()
        val txCount = if (bill.status == BillStatus.POSTED) bills.transactionCount(billId) else 0
        val kept = bills.keptTargets(billId)
        val startAccountId = bill.accountId ?: accounts.defaultAccountId().first()
        _state.update {
            // What the database owns is always loaded; the fields the user edits only when no draft came back.
            val fromDatabase = it.copy(
                loading = false,
                keptAccountId = kept.accountId,
                keptCategoryIds = kept.categoryIds,
                status = bill.status,
                imageFile = bill.imageFile,
                ocrText = bill.ocrText?.let(SensitiveInfo::mask),
                sensitiveKinds = bill.ocrText?.let(SensitiveInfo::find).orEmpty(),
                learnedCategories = learnedCategories,
                transactionCount = txCount,
                fractionDigits = fmt.fractionDigits,
                currencySymbol = fmt.symbol,
                storedKept = bill.keepUntil != null,
            )
            if (restored) fromDatabase else fromDatabase.copy(
                merchant = bill.merchant,
                date = bill.billDate.toLocalDate(),
                time = bill.billDate.toLocalTime(),
                accountId = startAccountId,
                totalText = bill.total?.let(Money::toEditableText) ?: "",
                lines = items.map { item -> item.toLine() },
                receiptNumber = bill.receiptNumber.orEmpty(),
                keepEnabled = bill.keepUntil != null,
                keepUntil = bill.keepUntil?.toLocalDate(),
            )
        }
        // A fresh photo bill: read it straight away (not when the review came back from a draft).
        if (!restored && bill.status == BillStatus.DRAFT && bill.imageFile != null && bill.ocrText == null && items.isEmpty()) readText()
    }

    private fun BillItem.toLine() = BillLineUi(
        nextKey++, description, if (amount > 0) Money.toEditableText(amount) else "", categoryId, included,
        quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded, id = id,
    )

    /** Reads the photo on the device and replaces the line items with what was found. */
    fun readText() {
        if (_state.value.reading) return
        viewModelScope.launch {
            _state.update { it.copy(reading = true, readMessage = null) }
            try {
                val reading = bills.read(billId)
                val r = reading.receipt
                _state.update { s ->
                    s.copy(
                        merchant = s.merchant.ifBlank { r.merchant.orEmpty() },
                        date = r.date ?: s.date,
                        time = r.time ?: s.time,
                        totalText = r.total?.let(Money::toEditableText) ?: s.totalText,
                        lines = reading.items.map { item -> item.toLine().copy(suggested = item.categoryId != null) },
                        ocrText = r.text,
                        sensitiveKinds = reading.sensitiveKinds,
                        dirty = true,
                        readMessage = when {
                            reading.items.isEmpty() && r.text.isBlank() ->
                                "No text was found. Try a sharper, well-lit photo, or add the items yourself."
                            reading.items.isEmpty() ->
                                "Text was read, but no item lines with prices were recognised. Add the items yourself."
                            else -> {
                                val suggested = reading.items.count { it.categoryId != null }
                                "Found ${reading.items.size} items; $suggested have a suggested group. Check each line before approving."
                            }
                        },
                    )
                }
            } catch (e: IOException) {
                _state.update { it.copy(readMessage = e.message ?: "The bill could not be read") }
            } catch (e: IntegrityException) {
                _state.update { it.copy(readMessage = e.message) }
            } finally {
                _state.update { it.copy(reading = false) }
            }
        }
    }

    private fun edit(block: (BillReviewState) -> BillReviewState) = _state.update { block(it).copy(dirty = true) }

    fun setMerchant(v: String) = edit { it.copy(merchant = v.take(100)) }
    fun setDate(v: LocalDate) = edit { it.copy(date = v) }
    fun setTime(v: LocalTime) = edit { it.copy(time = v) }
    fun setAccount(id: Long) = edit { it.copy(accountId = id) }
    fun setTotal(v: String) = edit { it.copy(totalText = v.take(AmountExpression.MAX_LENGTH)) }
    fun setReceiptNumber(v: String) = edit { it.copy(receiptNumber = v.take(RECEIPT_TYPING_LIMIT)) }
    fun setKeepUntil(v: LocalDate) = edit { it.copy(keepUntil = v) }

    /** Turns the Keep for warranty switch on; the end date starts at the bill date plus five years. */
    fun startKeeping() = edit { it.copy(keepEnabled = true, keepUntil = it.keepUntil ?: it.date.plusYears(KEEP_YEARS)) }

    /**
     * Turns it off. The caller asks "Stop keeping this bill?" first when the saved bill is kept; then the
     * saved bill stops being kept at once (so it can be deleted), without saving the rest of the form.
     */
    fun stopKeeping() {
        val before = _state.value
        if (!before.storedKept) {
            edit { it.copy(keepEnabled = false, keepUntil = null) }
            return
        }
        // Saved at once, so it doesn't count as an unsaved change of the form.
        _state.update { it.copy(keepEnabled = false, keepUntil = null) }
        viewModelScope.launch {
            try {
                if (bills.setKeepUntil(billId, null) == WriteResult.PENDING_APPROVAL) {
                    // Nothing changed yet: the switch goes back to what is stored.
                    _state.update { it.copy(keepEnabled = before.keepEnabled, keepUntil = before.keepUntil) }
                    messages.show(KEEP_REQUEST_SENT)
                } else {
                    _state.update { it.copy(storedKept = false) }
                    messages.show("This bill is no longer kept for warranty")
                }
            } catch (e: IntegrityException) {
                _state.update { it.copy(keepEnabled = before.keepEnabled, keepUntil = before.keepUntil) }
                messages.show(e.message ?: "Could not stop keeping this bill")
            }
        }
    }

    private fun committed(s: BillReviewState, text: String): String {
        val r = s.amountResult(text)
        return if (r is ExpressionResult.Valid && r.wasExpression) Money.toEditableText(r.minor) else text
    }

    /**
     * A line whose amount was left: a typed `q × r` sets the amount and quantity (the unit stays, a quantity
     * that does not fit it blocks Approve through the problems list); any other sum is worked out and the
     * line keeps its quantity. The typed text is kept for the field.
     */
    private fun committedLine(s: BillReviewState, line: BillLineUi): BillLineUi {
        val typed = LineQuantity.parse(line.amountText, s.fractionDigits)
        if (typed != null) {
            val reopened = line.amountText == LineQuantity.typedText(typed.amount, typed.quantityMilli, s.fractionDigits) &&
                line.quantityMilli == typed.quantityMilli
            return if (reopened) line else line.copy(
                amountText = Money.toEditableText(typed.amount), typedText = line.amountText.trim(), quantityMilli = typed.quantityMilli,
            )
        }
        val text = committed(s, line.amountText)
        return if (text != line.amountText) line.copy(amountText = text, typedText = null) else line
    }

    /** Called when a line amount field is left: a typed `q × r` sets the quantity, another sum is replaced by its result. */
    fun commitAmount(key: Long) = _state.update { s ->
        s.copy(lines = s.lines.map { if (it.key == key) committedLine(s, it) else it })
    }

    /** Called when a line amount field gets focus: a result of a typed `5*30` shows the typed text again. */
    fun onAmountFocus(key: Long) = _state.update { s ->
        s.copy(
            lines = s.lines.map { line ->
                val typed = line.typedText
                if (line.key == key && typed != null && LineQuantity.parse(typed, s.fractionDigits)?.amount == s.amountOf(line)) {
                    line.copy(amountText = typed)
                } else line
            },
        )
    }

    /** Done on the item sheet: the line gets the sheet's amount, quantity and unit. */
    fun applyItemSheet(key: Long, result: com.homebudget.app.ui.common.ItemSheetResult) = editLine(key) {
        it.copy(amountText = result.amountText, quantityMilli = result.quantityMilli, unit = result.unit, typedText = null)
    }

    /** Called when the bill total field is left. */
    fun commitTotal() = _state.update { s -> s.copy(totalText = committed(s, s.totalText)) }

    /** Replaces every typed sum (lines and total) by its result before saving or approving. */
    private fun normalizeSums(): BillReviewState {
        _state.update { s ->
            s.copy(
                totalText = committed(s, s.totalText),
                lines = s.lines.map { committedLine(s, it) },
            )
        }
        return _state.value
    }

    private fun editLine(key: Long, block: (BillLineUi) -> BillLineUi) =
        edit { s -> s.copy(lines = s.lines.map { if (it.key == key) block(it) else it }) }

    fun setDescription(key: Long, v: String) = editLine(key) { it.copy(description = v.take(BillRepository.MAX_DESCRIPTION)) }
    fun setAmount(key: Long, v: String) = editLine(key) { it.copy(amountText = v.take(AmountExpression.MAX_LENGTH), typedText = null) }
    fun setCategory(key: Long, id: Long) {
        val s = _state.value
        val line = s.lines.firstOrNull { it.key == key } ?: return
        if (line.categoryId == id) return
        // The app's Missed item line has no learned group, even if an older rule carries its name.
        val learnedCategoryId = if (line.systemAdded) null else s.learnedCategories[CategorySuggester.key(line.description)]
        if (learnedCategoryId != null && learnedCategoryId != id) {
            _state.update {
                it.copy(
                    pendingCategoryChange = PendingCategoryChange(key, id, line.description, learnedCategoryId),
                )
            }
        } else {
            editLine(key) { it.copy(categoryId = id, suggested = false) }
        }
    }

    fun resolveCategoryChange(always: Boolean) {
        val state = _state.value
        val pending = state.pendingCategoryChange ?: return
        val line = state.lines.firstOrNull { it.key == pending.lineKey } ?: run {
            _state.update { it.copy(pendingCategoryChange = null) }
            return
        }
        val key = CategorySuggester.key(line.description)
        if (!always) {
            edit {
                it.copy(
                    lines = it.lines.map { current ->
                        if (current.key == pending.lineKey) current.copy(categoryId = pending.categoryId, suggested = false)
                        else current
                    },
                    preserveLearnedKeys = it.preserveLearnedKeys + key,
                    pendingCategoryChange = null,
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                bills.rememberCategory(line.description, pending.categoryId)
                val foundEntries = bills.countPastCategoryMatches(line.description, pending.categoryId, excludeBillId = billId)
                edit {
                    it.copy(
                        lines = it.lines.map { current ->
                            if (current.key == pending.lineKey) current.copy(categoryId = pending.categoryId, suggested = false)
                            else current
                        },
                        learnedCategories = it.learnedCategories + (key to pending.categoryId),
                        pendingCategoryChange = null,
                        pendingPastCategoryChange = if (foundEntries > 0) {
                            PendingPastCategoryChange(
                                itemDescription = line.description,
                                previousCategoryId = pending.learnedCategoryId,
                                categoryId = pending.categoryId,
                                foundEntries = foundEntries,
                            )
                        } else {
                            null
                        },
                    )
                }
            } catch (e: IntegrityException) {
                messages.show(e.message ?: "Could not update the learned group")
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    fun cancelPastCategoryChange() = _state.update { it.copy(pendingPastCategoryChange = null) }

    fun resolvePastCategoryChange() {
        val pending = _state.value.pendingPastCategoryChange ?: return
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                val result = bills.changePastCategories(
                    pending.itemDescription,
                    pending.categoryId,
                    previousCategoryId = pending.previousCategoryId,
                    excludeBillId = billId,
                )
                val bulk = result.writeResult
                val message = when {
                    result.skippedClosedMonths > 0 && bulk.pendingApproval > 0 ->
                        "Change request sent for ${result.changedEntries} past entries; ${result.skippedClosedMonths} in closed months skipped."
                    result.skippedClosedMonths > 0 ->
                        "${result.changedEntries} changed, ${result.skippedClosedMonths} skipped because their months are closed. " +
                            if (result.authorCanReopenMonths) "Reopen the months and try again." else "Only the Admin can change those."
                    bulk.pendingApproval > 0 -> "Change request sent for ${result.changedEntries} past entries."
                    else -> "Changed ${result.changedEntries} past entries."
                } + investmentSkippedNote(result.skippedInvestmentEntries)
                val undoAction = if (bulk.applied > 0 || bulk.pendingApproval > 0) {
                    suspend {
                        try {
                            val undone = bills.undoPastCategoryChange(bulk.bulkId)
                            if (undone.skippedClosedMonths > 0) {
                                messages.show(undoClosedMonthsMessage(undone, result.authorCanReopenMonths))
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            messages.show(UNDO_UNAVAILABLE)
                        }
                        Unit
                    }
                } else {
                    null
                }
                messages.show(UserMessage(message, if (undoAction == null) null else "Undo", undoAction))
                _state.update { it.copy(pendingPastCategoryChange = null, dirty = true) }
            } catch (e: IntegrityException) {
                messages.show(e.message ?: "Could not change past entries")
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    fun cancelCategoryChange() = _state.update { it.copy(pendingCategoryChange = null) }
    fun setIncluded(key: Long, v: Boolean) = editLine(key) { it.copy(included = v) }
    fun removeLine(key: Long) = edit { s -> s.copy(lines = s.lines.filter { it.key != key }) }

    fun addLine(description: String = "", amount: Long? = null) = edit { s ->
        s.copy(lines = s.lines + BillLineUi(nextKey++, description, amount?.let(Money::toEditableText) ?: "", null))
    }

    /** Applies [categoryId] to every included line that has no category yet. */
    fun applyToUnassigned(categoryId: Long) = edit { s ->
        s.copy(lines = s.lines.map { if (it.included && it.categoryId == null) it.copy(categoryId = categoryId, suggested = false) else it })
    }

    private fun currentBill(s: BillReviewState) = Bill(
        id = billId,
        merchant = s.merchant,
        billDate = LocalDateTime.of(s.date, s.time),
        total = s.total,
        accountId = s.accountId,
        status = s.status,
        receiptNumber = s.receiptNumber.trim().ifEmpty { null },
        keepUntil = if (s.keepEnabled) s.keepUntil?.atStartOfDay() else null,
    )

    fun saveDraft(thenClose: Boolean = true) {
        if (_state.value.saving || _state.value.isPosted) return
        val s = normalizeSums()
        listOfNotNull(s.receiptError, s.keepError).firstOrNull()?.let { problem ->
            _state.update { it.copy(showProblems = true) }
            messages.show(problem)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                bills.saveDraft(currentBill(s), s.items)
                _state.update { it.copy(dirty = false) }
                messages.show("Bill saved as draft")
                if (thenClose) _done.send(Unit)
            } catch (e: IntegrityException) {
                messages.show(e.message ?: "Could not save the bill")
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    /** Validates, then adds (or replaces) the bill's expense transactions. */
    fun approve() {
        if (_state.value.saving) return
        val s = normalizeSums()
        if (s.problems.isNotEmpty()) {
            _state.update { it.copy(showProblems = true) }
            return
        }
        if (s.missedItemCheck().let { it is MissedItemResult.Short || it is MissedItemResult.Over }) {
            _state.update { it.copy(missedItemDialog = true) }
            return
        }
        postBill(s)
    }

    /** Cancel on the Missed item dialog: nothing changes. */
    fun dismissMissedItem() = _state.update { it.copy(missedItemDialog = false) }

    /** Appends the Missed item line for the current short difference; false when nothing was added. */
    private fun appendMissedItem(): Boolean {
        val offer = _state.value.missedItemCheck() as? MissedItemResult.Short ?: return false
        _state.update { s ->
            s.copy(
                lines = s.lines + BillLineUi(
                    nextKey++, BILL_MISSED_ITEM_TEXT, Money.toEditableText(offer.difference), offer.categoryId,
                    included = true, suggested = false, systemAdded = true,
                ),
                dirty = true,
                missedItemDialog = false,
            )
        }
        // No group can only happen if the problems check was bypassed: the line is added without a group.
        return offer.categoryId != null
    }

    /** "Add and Approve" on the Missed item dialog. */
    fun addMissedItemAndApprove() {
        if (appendMissedItem()) approve()
    }

    /** "Add" on the Missed item dialog: the line is added and the review stays open. */
    fun addMissedItem() {
        appendMissedItem()
    }

    /** "Use the lines' total": the bill total becomes the included lines' sum, then approve goes on. */
    fun useLinesTotal() {
        val s = _state.value
        if (s.missedItemCheck() !is MissedItemResult.Over || s.itemsTotal > Money.MAX_AMOUNT) {
            _state.update { it.copy(missedItemDialog = false) }
            return
        }
        _state.update { it.copy(totalText = Money.toEditableText(s.itemsTotal), dirty = true, missedItemDialog = false) }
        approve()
    }

    private fun postBill(s: BillReviewState) {
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                val n = bills.approve(currentBill(s), s.items, s.preserveLearnedKeys)
                messages.show(
                    if (s.isPosted) "Bill updated: $n ${if (n == 1) "expense" else "expenses"}"
                    else "Added $n ${if (n == 1) "expense" else "expenses"} from the bill"
                )
                _state.update { it.copy(dirty = false) }
                _done.send(Unit)
            } catch (e: IntegrityException) {
                _state.update { it.copy(showProblems = true) }
                messages.show(e.message ?: "Could not add the bill")
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    fun delete() {
        viewModelScope.launch {
            try {
                val n = bills.delete(billId)
                // A bill that is still there means the delete only waits for the Admin's approval.
                messages.show(
                    when {
                        bills.get(billId) != null -> DELETE_REQUEST_SENT
                        n > 0 -> "Bill and its $n ${if (n == 1) "expense" else "expenses"} deleted"
                        else -> "Bill deleted"
                    },
                )
                _done.send(Unit)
            } catch (e: IntegrityException) {
                // A bill kept for warranty is not deleted: the message says why and what to do.
                messages.show(e.message ?: "The bill could not be deleted")
            }
        }
    }
}
