package com.homebudget.app.ui.bills

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillReading
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.PurposeRepository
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
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.bill.SensitiveInfo
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.ui.common.LineStockForm
import com.homebudget.app.ui.common.LineStockUi
import com.homebudget.app.ui.common.StockFormEvent
import com.homebudget.app.ui.common.StockFormLines
import com.homebudget.app.ui.common.StockFormTools
import com.homebudget.app.ui.common.TakeOffQuestion
import com.homebudget.app.ui.common.stockLineInput
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.payment.AccountChoiceGroup
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.domain.payment.Prefill
import com.homebudget.app.domain.payment.StoredPair
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.common.methodProblem
import com.homebudget.app.ui.common.purposeProblem
import com.homebudget.app.ui.navigation.BillRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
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
/** Change past entries: entries left out because their bill's stock purchase dates would change. */
internal fun stockSkippedNote(count: Int): String = when {
    count <= 0 -> ""
    count == 1 -> " 1 left as it was because its stock dates would change. Edit the bill to change it."
    else -> " $count left as they were because their stock dates would change. Edit the bill to change them."
}
/** Approve or Save draft failed in storage; the review stays as typed. */
internal const val BILL_STORAGE_ERROR = "Couldn't save the bill. Your changes are still here. Try again."
internal const val UNDO_UNAVAILABLE = "Undo is no longer available."
internal const val DELETE_REQUEST_SENT = "Change request sent. The bill stays until the Admin approves it."
internal const val KEEP_REQUEST_SENT =
    "Change request sent. This bill stays kept for warranty until the Admin approves it."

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
    /** The stock item of the line and its pack size, carried through review (no input for them here). */
    val link: StockLink = StockLink(null, false),
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

/** A changed name or group drops a link the user didn't pick, item and mark together; a picked one stays. */
private fun BillLineUi.dropStaleLink(before: BillLineUi): BillLineUi =
    if (!link.picked && (description.trim() != before.description.trim() || categoryId != before.categoryId)) {
        copy(link = StockLink(null, false))
    } else this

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
    val stockItemUid: String? = null,
    val stockPicked: Boolean = false,
    val packMilli: Long? = null,
    val packUnit: String? = null,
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
    val paymentMethodId: Long? = null,
    val purposeId: Long? = null,
    /** The user picked from the Paid from list. */
    val accountPicked: Boolean = false,
    val totalText: String = "",
    val receiptNumber: String = "",
    val keepEnabled: Boolean = false,
    val keepUntil: String? = null,
    val lines: List<DraftBillLine> = emptyList(),
    val preserveLearnedKeys: Set<String> = emptySet(),
    val dirty: Boolean = false,
    val showProblems: Boolean = false,
    val missedItemDialog: Boolean = false,
    val userEdited: Boolean = false,
    /** Whether the bill was approved when this was typed; null in an older draft. */
    val approved: Boolean? = null,
    /** The space it was typed in; a draft of another space (or an older one without it) is dropped, never restored. */
    val privateSpace: Boolean? = null,
)

private val draftJson = Json { ignoreUnknownKeys = true }

internal fun BillReviewState.toDraft() = BillReviewDraft(
    merchant = merchant, date = date.toString(), time = time.toString(), accountId = accountId, totalText = totalText,
    paymentMethodId = paymentMethodId, purposeId = purposeId, accountPicked = accountPicked,
    receiptNumber = receiptNumber, keepEnabled = keepEnabled, keepUntil = keepUntil?.toString(),
    lines = lines.map {
        DraftBillLine(
            it.key, it.id, it.description, it.amountText, it.categoryId, it.included, it.suggested, it.quantityMilli, it.unit, it.systemAdded, it.typedText,
            stockItemUid = it.link.itemUid, stockPicked = it.link.picked, packMilli = it.packMilli, packUnit = it.packUnit,
        )
    },
    preserveLearnedKeys = preserveLearnedKeys, dirty = dirty, showProblems = showProblems, missedItemDialog = missedItemDialog,
    userEdited = userEdited, approved = isPosted,
)

internal fun BillReviewState.withDraft(d: BillReviewDraft) = copy(
    merchant = d.merchant,
    date = runCatching { LocalDate.parse(d.date) }.getOrDefault(date),
    time = runCatching { LocalTime.parse(d.time) }.getOrDefault(time),
    accountId = d.accountId,
    paymentMethodId = d.paymentMethodId,
    purposeId = d.purposeId,
    accountPicked = d.accountPicked,
    totalText = d.totalText,
    receiptNumber = d.receiptNumber,
    keepEnabled = d.keepEnabled,
    keepUntil = d.keepUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    lines = d.lines.map {
        BillLineUi(
            it.key, it.description, it.amountText, it.categoryId, it.included, it.suggested, it.quantityMilli, it.unit,
            it.systemAdded, it.typedText, it.id,
            link = StockLink(it.stockItemUid, it.stockPicked), packMilli = it.packMilli, packUnit = it.packUnit,
        )
    },
    preserveLearnedKeys = d.preserveLearnedKeys,
    dirty = d.dirty, showProblems = d.showProblems, missedItemDialog = d.missedItemDialog,
    userEdited = d.userEdited,
)

private fun decodeBillDraft(text: String?): BillReviewDraft? =
    if (text.isNullOrEmpty()) null else runCatching { draftJson.decodeFromString(BillReviewDraft.serializer(), text) }.getOrNull()

private const val TURNED_BY_ADMIN_ONLY =
    "The text was read from the turned photo, but the saved photo can only be turned by the Admin."

private fun nothingRecognised(text: String): String =
    if (text.isBlank()) "No text was found. Try a sharper, well-lit photo, or add the items yourself."
    else "Text was read, but no item lines with prices were recognised. Add the items yourself."

private val SPACE_RUNS = Regex("\\s+")
private fun comparedName(name: String) = name.trim().replace(SPACE_RUNS, " ").lowercase()

/**
 * The [read] lines with no line of the same name and amount in [existing] (name to amount; a null amount matches
 * nothing). Each existing line accounts for one read line only.
 */
internal fun unmatchedReadLines(existing: List<Pair<String, Long?>>, read: List<BillItem>): List<BillItem> {
    val unused = existing.mapNotNullTo(ArrayList()) { (name, amount) -> amount?.let { comparedName(name) to it } }
    return read.filterNot { unused.remove(comparedName(it.description) to it.amount) }
}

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
    val paymentMethodId: Long? = null,
    val purposeId: Long? = null,
    /** The user picked from the Paid from list. */
    val accountPicked: Boolean = false,
    /** Methods and purposes of the space, and those a private bill keeps from the shared one. */
    val paymentMethods: List<PaymentMethod> = emptyList(),
    val purposes: List<Purpose> = emptyList(),
    /** Method with account, and purpose, of an approved bill: they may stay when inactive. A draft must have usable ones. */
    val storedPair: StoredPair? = null,
    val storedPurposeId: Long? = null,
    /** A new or reactivated purpose is being saved; Save draft or Approve waits, so it isn't left out. */
    val changingPurpose: Boolean = false,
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
    /** The fields hold the user's own work (typed now or saved before), so rotating the photo asks first. */
    val userEdited: Boolean = false,
    /** Goes up each time the saved photo is turned, so it is loaded again. */
    val photoVersion: Int = 0,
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
    /** Open "Add items to stock?" dialog. Not in the saved draft: after process death it is closed and asked again. */
    val stockQuestion: BillStockQuestion? = null,
    /** The lines and date of an approved bill as stored, for the stock marks; from the database, never in the draft. */
    val storedLines: Map<Long, SavedLine> = emptyMap(),
    val storedDate: LocalDate? = null,
    /** Stock marks and the item sheet's Stock part. Not in the saved draft. */
    val stock: LineStockUi = LineStockUi(),
    /** "Take N bought items off the list?" after the first approval. Not in the saved draft. */
    val takeOffOffer: ListOffer? = null,
) {
    /** The lines whose stock Approve looks at; a line left out of the bill is not bought. */
    internal val stockLines: StockFormLines
        get() = if (loading || notFound) StockFormLines() else StockFormLines(
            lines = lines.filter { it.included }.associate {
                it.key.toString() to stockLineInput(
                    it.description, it.categoryId, it.quantityMilli, it.unit, it.packMilli, it.packUnit, it.link, it.systemAdded,
                    storedLines[it.id],
                )
            },
            categories = allCategories,
            approvedBill = isPosted,
            months = setOfNotNull(YearMonth.from(date), storedDate?.let(YearMonth::from)),
        )

    val categoriesById: Map<Long, Category> get() = allCategories.associateBy { it.id }
    val account: Account? get() = allAccounts.firstOrNull { it.id == accountId }
    /** No investment account is offered: a bill is never paid from one (money into an investment is a transfer). */
    val selectableAccounts: List<Account>
        get() = allAccounts.filter { (!it.archived || it.id == accountId) && it.type != AccountType.INVESTMENT }

    val selectedMethod: PaymentMethod? get() = paymentMethods.firstOrNull { it.id == paymentMethodId }
    val accountGroups: List<AccountChoiceGroup>
        get() = PaymentMethodRules.choicesWithStored(selectableAccounts, allAccounts, paymentMethods, storedPair)

    /** Why the method can't be used with the account, and why the purpose can't be used; null when fine. */
    val accountError: String? get() = methodProblem(selectedMethod, account, storedPair)
    val purposeError: String? get() = purposeProblem(purposes, purposeId, storedPurposeId)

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
                link = l.link, packMilli = l.packMilli, packUnit = l.packUnit,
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
        } + listOfNotNull(accountError, purposeError)
    val isPosted: Boolean get() = status == BillStatus.POSTED
}

/** Lines of an edited approved bill that may be added to stock; [ticked] holds their indexes. */
data class BillStockQuestion(val lines: List<StockQuestionLine>, val ticked: Set<Int> = emptySet())

/** The bill and items the stock question was asked about, saved as they are once it is answered. */
private data class BillPost(
    val bill: Bill,
    val items: List<BillItem>,
    val preserveLearnedKeys: Set<String>,
    val update: Boolean,
)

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
    private val methodRepository: PaymentMethodRepository,
    private val purposeRepository: PurposeRepository,
    private val stockTools: StockFormTools? = null,
) : ViewModel() {

    private val billId = savedStateHandle.toRoute<BillRoute>().id
    private val _state = MutableStateFlow(
        BillReviewState(billId = billId, categoryQuery = savedStateHandle.get<String>(CATEGORY_QUERY_KEY).orEmpty()),
    )
    val state: StateFlow<BillReviewState> = _state.asStateFlow()

    private val _done = Channel<Unit>(Channel.CONFLATED)
    val done = _done.receiveAsFlow()

    private var nextKey = 1L

    /** Set while the stock question is open. */
    private var askedPost: BillPost? = null

    /** True when the review came back from the saved state; the database then only fills what the draft lacks. */
    private val restored: Boolean

    /** The restored review was typed before the bill was approved. */
    private val typedBeforeApproval: Boolean

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the review was opened in, read once: a later change of space must not re-stamp the draft. */
    private val openedInPrivateSpace = inPrivateSpace()

    /** The saved bill's account: a private bill may keep a shared one, which the form must still show. */
    private val storedAccountId = MutableStateFlow<Long?>(null)

    /** The same for its payment method and purpose. */
    private val keptChoice = MutableStateFlow<Pair<PaymentMethod?, Purpose?>>(null to null)

    private val lineStock = stockTools?.let {
        LineStockForm(it, viewModelScope, savedStateHandle) { key, link -> key.toLongOrNull()?.let { k -> setLineLink(k, link) } }
    }
    private val takeOff = stockTools?.let { TakeOffQuestion(it.shopping, messages::show) }

    /** Set stock or Add stock item, asked for in the item sheet. */
    val stockScreens: Flow<StockFormEvent> = lineStock?.screens ?: emptyFlow()

    init {
        lineStock?.let { form ->
            form.follow(_state.map { it.stockLines })
            viewModelScope.launch { form.ui.collect { ui -> _state.update { it.copy(stock = ui) } } }
        }
        viewModelScope.launch { takeOff?.offer?.collect { offer -> _state.update { it.copy(takeOffOffer = offer) } } }
        // Drafts remember their space: one typed in the other space is dropped.
        val draft = decodeBillDraft(savedStateHandle.get<String>(DRAFT_KEY))?.takeIf { it.privateSpace == inPrivateSpace() }
        if (draft == null) savedStateHandle.remove<String>(DRAFT_KEY)
        restored = draft != null
        typedBeforeApproval = draft?.approved == false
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
            combine(
                accounts.observeAccounts(), accounts.observeAccountsInSpace(Space.SHARED), storedAccountId,
                categories.observeCategories(),
            ) { own, shared, stored, c ->
                val others = if (!inPrivateSpace()) emptyList() else {
                    shared.filter { account -> account.id == stored && own.none { it.id == account.id } }
                }
                (own + others) to c
            }
                .collect { (a, c) -> _state.update { it.copy(allAccounts = a, allCategories = c) } }
        }
        viewModelScope.launch {
            combine(methodRepository.observeMethods(), purposeRepository.observePurposes(), keptChoice) { methods, purposes, (method, purpose) ->
                (methods + listOfNotNull(method).filter { m -> methods.none { it.id == m.id } }) to
                    (purposes + listOfNotNull(purpose).filter { p -> purposes.none { it.id == p.id } })
            }.collect { (methods, purposes) -> _state.update { it.copy(paymentMethods = methods, purposes = purposes) } }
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
        val storedLines = bills.savedLines(billId)
        storedAccountId.value = bill.accountId
        val startAccountId = bill.accountId ?: accounts.defaultAccountId().first()
        val posted = bill.status == BillStatus.POSTED
        keptChoice.value = bill.paymentMethodId?.let { methodRepository.forEntry(it) } to bill.purposeId?.let { purposeRepository.forEntry(it) }
        // A draft without a method starts like a new expense; with several and no default the user chooses.
        val start = if (posted || bill.paymentMethodId != null) null
        else accounts.observeAccounts().first().firstOrNull { it.id == startAccountId }
            ?.let { PaymentMethodRules.prefill(it, methodRepository.observeMethods().first()) }
        // Closed by the system after Approve, for example while the shopping list question was open: the review is saved,
        // and its lines have no stored ids yet, so the bill is shown as stored.
        val keepTyped = restored && !(posted && typedBeforeApproval)
        // A method or purpose deleted while an unsaved review waited is cleared.
        val typed = _state.value
        val methodGone = typed.paymentMethodId?.let { methodRepository.forEntry(it) == null } == true
        val purposeGone = typed.purposeId?.let { purposeRepository.forEntry(it) == null } == true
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
                storedPair = if (posted) StoredPair(bill.paymentMethodId, bill.accountId) else null,
                storedPurposeId = bill.purposeId.takeIf { posted },
                storedLines = storedLines,
                storedDate = bill.billDate.toLocalDate().takeIf { posted },
            )
            if (keepTyped) fromDatabase.copy(
                // Its account is asked for again too, so the user sees the choice.
                accountId = fromDatabase.accountId.takeIf { !methodGone },
                paymentMethodId = fromDatabase.paymentMethodId.takeIf { !methodGone },
                purposeId = fromDatabase.purposeId.takeIf { !purposeGone },
            ) else fromDatabase.copy(
                merchant = bill.merchant,
                date = bill.billDate.toLocalDate(),
                time = bill.billDate.toLocalTime(),
                accountId = startAccountId.takeIf { start != Prefill.Choose },
                paymentMethodId = bill.paymentMethodId ?: (start as? Prefill.Method)?.methodId,
                purposeId = bill.purposeId,
                accountPicked = bill.paymentMethodId != null,
                totalText = bill.total?.let(Money::toEditableText) ?: "",
                lines = items.map { item -> item.toLine() },
                receiptNumber = bill.receiptNumber.orEmpty(),
                keepEnabled = bill.keepUntil != null,
                keepUntil = bill.keepUntil?.toLocalDate(),
                userEdited = bill.merchant.isNotBlank() || bill.total != null || bill.receiptNumber != null || items.isNotEmpty(),
                preserveLearnedKeys = emptySet(),
                dirty = false,
                showProblems = false,
                missedItemDialog = false,
            )
        }
        // A fresh photo bill: read it straight away (not when the review came back from a draft).
        if (!restored && bill.status == BillStatus.DRAFT && bill.imageFile != null && bill.ocrText == null && items.isEmpty()) readText()
    }

    private fun BillItem.toLine() = BillLineUi(
        nextKey++, description, if (amount > 0) Money.toEditableText(amount) else "", categoryId, included,
        quantityMilli = quantityMilli, unit = unit, systemAdded = systemAdded, id = id,
        link = link, packMilli = packMilli, packUnit = packUnit,
    )

    /** Reads the photo on the device and replaces the line items with what was found. */
    fun readText() = read(turn = null)

    /** Rotate: turns the saved photo a quarter turn clockwise and reads it again. */
    fun rotatePhoto() = read(turn = 90)

    private fun read(turn: Int?) {
        if (_state.value.reading) return
        viewModelScope.launch {
            _state.update { it.copy(reading = true, readMessage = null) }
            try {
                val reading = bills.read(billId, turn)
                val r = reading.receipt
                _state.update { s ->
                    if (s.isPosted) return@update withReadingAdded(s, reading, turn)
                    // Rotating replaces what an earlier, wrong-way-up reading filled in, never the user's own work.
                    val replaceRead = turn != null && !s.userEdited
                    // A quarter turn may still be the wrong way up: finding nothing does not wipe typed lines.
                    val keepLines = turn != null && s.userEdited && reading.items.isEmpty()
                    s.copy(
                        merchant = if (replaceRead) r.merchant.orEmpty() else s.merchant.ifBlank { r.merchant.orEmpty() },
                        date = r.date ?: s.date,
                        time = r.time ?: s.time,
                        totalText = r.total?.let(Money::toEditableText) ?: if (replaceRead) "" else s.totalText,
                        lines = if (keepLines) s.lines else reading.items.map { item -> item.toLine().copy(suggested = item.categoryId != null) },
                        photoVersion = if (reading.photoTurned) s.photoVersion + 1 else s.photoVersion,
                        ocrText = r.text,
                        sensitiveKinds = reading.sensitiveKinds,
                        dirty = true,
                        readMessage = when {
                            turn != null && !reading.photoTurned -> TURNED_BY_ADMIN_ONLY
                            keepLines -> "No item lines were found this way up, so your lines were kept."
                            reading.items.isEmpty() -> nothingRecognised(r.text)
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

    /** A reading of an approved bill changes nothing on it: lines it doesn't have yet are added as left out. */
    private fun withReadingAdded(s: BillReviewState, reading: BillReading, turn: Int?): BillReviewState {
        val added = unmatchedReadLines(s.lines.map { it.description to s.amountOf(it) }, reading.items)
            .map { it.toLine().copy(included = false, suggested = it.categoryId != null) }
        val message = when {
            reading.items.isEmpty() -> nothingRecognised(reading.receipt.text)
            added.isEmpty() -> "Your bill is unchanged. No new lines were found."
            added.size == 1 -> "Your bill is unchanged. 1 new line was added as left out."
            else -> "Your bill is unchanged. ${added.size} new lines were added as left out."
        }
        return s.copy(
            lines = s.lines + added,
            photoVersion = if (reading.photoTurned) s.photoVersion + 1 else s.photoVersion,
            ocrText = reading.receipt.text,
            sensitiveKinds = reading.sensitiveKinds,
            dirty = s.dirty || added.isNotEmpty(),
            readMessage = when {
                turn == null || reading.photoTurned -> message
                // Lines were added all the same, so that is said too.
                added.isNotEmpty() -> "$TURNED_BY_ADMIN_ONLY $message"
                else -> TURNED_BY_ADMIN_ONLY
            },
        )
    }

    private fun edit(block: (BillReviewState) -> BillReviewState) =
        _state.update { block(it).copy(dirty = true, userEdited = true) }

    fun setMerchant(v: String) = edit { it.copy(merchant = v.take(100)) }
    fun setDate(v: LocalDate) = edit { it.copy(date = v) }
    fun setTime(v: LocalTime) = edit { it.copy(time = v) }
    /** One tap in the Paid from list: the account, and its method or none. */
    fun pickAccount(accountId: Long, methodId: Long?) =
        edit { it.copy(accountId = accountId, paymentMethodId = methodId, accountPicked = true) }
    fun setPurpose(id: Long?) = edit { it.copy(purposeId = id) }

    /** Saves a new purpose at once and picks it; a name that exists picks that purpose. */
    fun createPurpose(name: String) = changePurpose {
        when (val result = purposeRepository.create(name, if (openedInPrivateSpace) Space.PRIVATE else Space.SHARED)) {
            is PurposeCreate.Created -> result.id.takeIf { it != 0L }
            is PurposeCreate.Existing -> result.id
        }
    }

    fun makePurposeActive(id: Long) = changePurpose {
        purposeRepository.setActive(id, true)
        // Still inactive: the change waits for approval.
        id.takeIf { purposeRepository.observePurposes().first().any { p -> p.id == id && p.active } }
    }

    /** Runs [change] and picks the purpose it returns; null = it waits for approval. */
    private fun changePurpose(change: suspend () -> Long?) {
        if (_state.value.changingPurpose) return
        _state.update { it.copy(changingPurpose = true) }
        viewModelScope.launch {
            try {
                val id = change()
                if (id != null) setPurpose(id) else messages.show(SENT_FOR_APPROVAL)
            } catch (e: IntegrityException) {
                messages.show(e.message ?: "Could not save the purpose")
            } finally {
                _state.update { it.copy(changingPurpose = false) }
            }
        }
    }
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

    // The item sheet's Stock part: a choice goes to the line at once, not with Done.

    private fun setLineLink(key: Long, link: StockLink) = editLine(key) { it.copy(link = link) }

    fun addLineToStock(key: String) = lineStock?.addToStock(key) ?: Unit
    fun chooseStockItem(key: String, itemUid: String) = lineStock?.choose(key, itemUid) ?: Unit
    fun notAStockItem(key: String) = lineStock?.notStock(key) ?: Unit
    fun loadStockChoices() = lineStock?.loadChoices() ?: Unit
    fun onItemSheetClosed() = lineStock?.sheetClosed() ?: Unit

    /** Add stock item made the item: the line that asked for it gets it, after a restored review has loaded. */
    fun onStockItemAdded(itemUid: String) {
        viewModelScope.launch {
            _state.first { !it.loading }
            lineStock?.itemAdded(itemUid)
        }
    }

    fun takeBoughtItemsOff() = takeOff?.yes() ?: Unit
    fun keepListAsItIs() = takeOff?.no() ?: Unit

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
        edit { s -> s.copy(lines = s.lines.map { if (it.key == key) block(it).dropStaleLink(it) else it }) }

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
                        if (current.key == pending.lineKey) current.copy(categoryId = pending.categoryId, suggested = false).dropStaleLink(current)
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
                            if (current.key == pending.lineKey) current.copy(categoryId = pending.categoryId, suggested = false).dropStaleLink(current)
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
                } + investmentSkippedNote(result.skippedInvestmentEntries) + stockSkippedNote(result.skippedStockEntries)
                val undoAction = if (bulk.applied > 0 || bulk.pendingApproval > 0) {
                    suspend {
                        try {
                            bills.undoPastCategoryChange(bulk.bulkId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IntegrityException) {
                            // Says why nothing was undone.
                            messages.show(e.message ?: UNDO_UNAVAILABLE)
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
        s.copy(
            lines = s.lines.map {
                if (it.included && it.categoryId == null) it.copy(categoryId = categoryId, suggested = false).dropStaleLink(it) else it
            },
        )
    }

    private fun currentBill(s: BillReviewState) = Bill(
        id = billId,
        merchant = s.merchant,
        billDate = LocalDateTime.of(s.date, s.time),
        total = s.total,
        accountId = s.accountId,
        paymentMethodId = s.paymentMethodId,
        purposeId = s.purposeId,
        status = s.status,
        receiptNumber = s.receiptNumber.trim().ifEmpty { null },
        keepUntil = if (s.keepEnabled) s.keepUntil?.atStartOfDay() else null,
    )

    fun saveDraft(thenClose: Boolean = true) {
        if (_state.value.saving || _state.value.changingPurpose || _state.value.isPosted) return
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: IntegrityException) {
                messages.show(e.message ?: "Could not save the bill")
            } catch (e: Exception) {
                messages.show(BILL_STORAGE_ERROR)
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    /** Validates, then adds (or replaces) the bill's expense transactions. */
    fun approve() {
        if (_state.value.saving || _state.value.changingPurpose || _state.value.stockQuestion != null) return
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
                userEdited = true,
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
        _state.update { it.copy(totalText = Money.toEditableText(s.itemsTotal), dirty = true, userEdited = true, missedItemDialog = false) }
        approve()
    }

    /** An edited approved bill first asks about stock when there is something to ask; nothing is saved until then. */
    private fun postBill(s: BillReviewState) {
        val post = BillPost(currentBill(s), s.items, s.preserveLearnedKeys, update = s.isPosted)
        whileSaving {
            val asked = if (post.update) bills.stockQuestion(post.bill, post.items) else emptyList()
            if (asked.isEmpty()) {
                save(post, emptySet())
            } else {
                askedPost = post
                _state.update { it.copy(stockQuestion = BillStockQuestion(asked)) }
            }
        }
    }

    private fun editStockTicks(block: (BillStockQuestion) -> Set<Int>) = _state.update { s ->
        s.copy(stockQuestion = s.stockQuestion?.let { it.copy(ticked = block(it)) })
    }

    fun toggleStockLine(index: Int) = editStockTicks { if (index in it.ticked) it.ticked - index else it.ticked + index }
    fun selectAllStockLines() = editStockTicks { q -> q.lines.mapTo(HashSet()) { it.index } }
    fun selectNoStockLines() = editStockTicks { emptySet() }

    /** Back or a tap outside: nothing is saved and the review stays as typed. */
    fun dismissStockQuestion() {
        askedPost = null
        _state.update { it.copy(stockQuestion = null) }
    }

    fun addToStockAndSave() {
        val ticked = _state.value.stockQuestion?.ticked.orEmpty()
        if (ticked.isNotEmpty()) answerStockQuestion(ticked)
    }

    fun saveWithoutAdding() = answerStockQuestion(emptySet())

    private fun answerStockQuestion(addToStock: Set<Int>) {
        // Taken once, so a second tap does nothing.
        val post = askedPost ?: return
        dismissStockQuestion()
        whileSaving { save(post, addToStock) }
    }

    private suspend fun save(post: BillPost, addToStock: Set<Int>) {
        val approval = bills.approve(post.bill, post.items, post.preserveLearnedKeys, addToStock)
        val n = approval.count
        if (!post.update) takeOff?.ask(approval.offer)
        messages.show(
            if (post.update) "Bill updated: $n ${if (n == 1) "expense" else "expenses"}"
            else "Added $n ${if (n == 1) "expense" else "expenses"} from the bill"
        )
        _state.update { it.copy(dirty = false) }
        _done.send(Unit)
    }

    private fun whileSaving(block: suspend () -> Unit) {
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IntegrityException) {
                _state.update { it.copy(showProblems = true) }
                messages.show(e.message ?: "Could not add the bill")
            } catch (e: Exception) {
                messages.show(BILL_STORAGE_ERROR)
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
