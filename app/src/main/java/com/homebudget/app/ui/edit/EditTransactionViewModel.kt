package com.homebudget.app.ui.edit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.domain.bill.BillSplit
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.family.ExpensePerson
import com.homebudget.app.domain.family.ExpensePersonTag
import com.homebudget.app.domain.family.ExpenseTag
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.data.repository.PAYMENT_SOURCE_TYPES
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.payment.AccountChoiceGroup
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.domain.payment.StoredPair
import com.homebudget.app.data.repository.WriteResult
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.EditBoundary
import com.homebudget.app.domain.recurring.EditPlan
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.PauseRules
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.ScheduleChange
import com.homebudget.app.domain.recurring.VersionFacts
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.category.CategoryNames
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.bill.CategorySuggester
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.finance.MissedItem
import com.homebudget.app.domain.finance.MissedItemGroupReason
import com.homebudget.app.domain.finance.MissedItemLine
import com.homebudget.app.domain.finance.MissedItemResult
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.PurchaseContext
import com.homebudget.app.domain.shopping.PurchaseSaveResult
import com.homebudget.app.domain.shopping.SavedCheck
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.validation.TransactionDraft
import com.homebudget.app.domain.validation.TransactionValidator
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.domain.validation.ValidationResult
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.LineStockForm
import com.homebudget.app.ui.common.LineStockUi
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.common.StockFormEvent
import com.homebudget.app.ui.common.StockFormLines
import com.homebudget.app.ui.common.StockFormTools
import com.homebudget.app.ui.common.TakeOffQuestion
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.expenseSavedText
import com.homebudget.app.ui.common.stockLineInput
import com.homebudget.app.reminder.NoReminders
import com.homebudget.app.reminder.ReminderChanges
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.navigation.EditTransactionRoute
import com.homebudget.app.ui.common.RepeatingName
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.YearMonth
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject

const val ALL_FAMILY_TAG_UID = "all"
private const val CATEGORY_QUERY_KEY = "categoryQuery"
private const val FORM_KEY = "editForm"
private const val FORM_BASELINE_KEY = "editFormBaseline"
private const val SAVE_DIALOG_KEY = "editFormDialog"
private const val LAST_SUGGESTION_KEY = "editFormLastSuggestion"

/** How long typing must pause before the form is written to the saved state. */
internal const val DRAFT_SAVE_DELAY_MS = 500L
internal const val MAX_CATEGORY_QUERY = 60

/** A confirmation the form asks for on Save; kept in the saved state so it survives rotation and process death. */
enum class SaveDialog { MISSED_ITEM, DUPLICATE, RULE_CHANGES, REPEATED_PAYMENT }

/** An equal card payment already saved in the 24 hours before the new one. */
data class RepeatedPayment(val amount: Long, val sourceName: String, val cardName: String, val at: LocalDateTime)

/**
 * Shows the payment type on a repeating form only for a Variable transfer into a credit card; elsewhere the choice is
 * cleared. Record payment and Raise set their own and are left alone.
 */
internal fun EditFormState.withPaymentTypeFor(stored: CardPaymentType?): EditFormState {
    if (isCardPayment) return this
    val shown = estimateMode && type == TransactionType.TRANSFER && toAccount?.type == AccountType.CREDIT_CARD
    return copy(paymentType = if (shown) paymentType ?: stored ?: CardPaymentType.STATEMENT_DUE else null)
}

/** A question or refusal about moving an entry between shared and private (M050-24); lives in the view model, not the draft. */
data class MoveDialog(
    val toPrivate: Boolean,
    val title: String,
    val message: String,
    /** Other entries of the same bill, "Stationery ₹290.00"; only on the bill confirmation. */
    val others: List<String> = emptyList(),
    /** Closing line of the bill confirmation. */
    val footer: String? = null,
    /** A refusal has only OK; otherwise the dialog asks Cancel / confirm. */
    val refusal: Boolean = false,
)

internal const val AUTO_NEEDS_FIXED = "Automatically add needs a fixed amount. Choose Fixed, or Ask me first."
internal const val REPEAT_LINK_REFUSAL =
    "This entry was added by a repeating transaction. It stays in the same space as the repeating transaction."

internal const val ALREADY_SAVED = "Already saved"
internal const val SAVE_FAILED = "Couldn't save. Your changes are still here. Try again."

/** The app clock's today for a view model built without one (tests); the app injects the real [TodayProvider]. */
private object SystemTodayProvider : TodayProvider {
    private val flow = MutableStateFlow(LocalDate.now())
    override val today: StateFlow<LocalDate> = flow.asStateFlow()
    override fun tick() { flow.value = LocalDate.now() }
}

/**
 * One item line of an expense on the form. [quantityMilli] and [unit] have no screen yet but are carried
 * unchanged from load to save. [groupPicked] is true once the group was chosen (or loaded) rather than
 * inherited or suggested, so a suggestion never overwrites a choice.
 */
data class EditLineState(
    val uid: String,
    val id: Long = 0,
    val item: String = "",
    val amountText: String = "",
    val categoryId: Long? = null,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    val groupPicked: Boolean = false,
    /** What was typed in the amount before it was replaced by its result (`5*30`); screen state only, never saved to the database. */
    val typedText: String? = null,
    /** The stock item of the line; carried from load to save, no field on the screen yet. */
    val link: StockLink = StockLink(null, false),
    val packMilli: Long? = null,
    val packUnit: String? = null,
    /** The shopping list item the line was made from. */
    val listUid: String? = null,
)

/** Item text of the line added by the Missed item check. */
internal const val MISSED_ITEM_TEXT = "Missed item"

/** A repeat schedule given as frequency and interval, for schedules the Repeat list does not offer. */
data class RepeatSchedule(val frequency: Frequency, val interval: Int)

data class EditFormState(
    val loading: Boolean = true,
    val notFound: Boolean = false,
    val editingId: Long = 0,
    val type: TransactionType = TransactionType.EXPENSE,
    val amountText: String = "",
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val date: LocalDate = LocalDate.now(),
    val time: LocalTime = LocalTime.now().truncatedTo(ChronoUnit.MINUTES),
    val note: String = "",
    val payee: String = "",
    val payeeSuggestions: List<String> = emptyList(),
    val errors: Map<TxField, String> = emptyMap(),
    val generalError: String? = null,
    val saving: Boolean = false,
    val fractionDigits: Int = 2,
    val currencySymbol: String = "",
    val allAccounts: List<Account> = emptyList(),
    val allCategories: List<Category> = emptyList(),
    val familyPeople: List<ExpensePerson> = emptyList(),
    val familyTags: List<ExpenseTag> = emptyList(),
    val familyTagLinks: List<ExpensePersonTag> = emptyList(),
    val selectedFamilyMemberUids: Set<String> = emptySet(),
    val inactiveFamilyPeople: List<ExpensePerson> = emptyList(),
    /** Inactive people a tag tap or Duplicate did not pick; the form names them. */
    val leftOutMemberUids: Set<String> = emptySet(),
    /** Bill this transaction was created from; kept when the transaction is edited. */
    val billId: Long? = null,
    /** Repeating rule that added this transaction (shown as a link), if any. */
    val sourceRecurringId: Long? = null,
    /** > 0 when this form edits a repeating transaction rule rather than a transaction. */
    val recurringId: Long = 0,
    /**
     * The form is read-only for a closed month: a saved entry by its stored date, a new one by the date on
     * the form. A repeating rule is never locked.
     */
    val monthLocked: Boolean = false,
    /** The date on the form is in a closed month: the notice shows and Save is refused. Never set for a rule. */
    val dateMonthClosed: Boolean = false,
    /** The month [dateMonthClosed] answers for; it lags the date on the form until the lookup returns. */
    val dateMonthCheckedFor: YearMonth? = null,
    /** The saved entry's date in the database; null for a new entry and a rule. Not saved in the draft. */
    val storedDate: LocalDate? = null,
    /** People who already have a share of the saved entry: they stay picked when inactive. Not saved in the draft. */
    val storedMemberUids: Set<String> = emptySet(),
    /** Groups the saved entry's item lines already use: they may stay when no longer used. Not saved in the draft. */
    val storedLineCategories: Set<Long> = emptySet(),
    /** Repeat choice; null = does not repeat. Always set when editing a rule. */
    val repeat: RepeatOption? = null,
    /**
     * A rule's own schedule when it is not one of the [RepeatOption]s (e.g. restored from a backup).
     * Kept and saved unchanged until the user picks another repeat choice.
     */
    val customSchedule: RepeatSchedule? = null,
    /** Fixed / Variable of a repeating entry or rule (Variable: the amount is an optional estimate). */
    val amountMode: AmountMode = AmountMode.FIXED,
    /** When due: Ask me first / Automatically add. */
    val executionMode: ExecutionMode = ExecutionMode.ASK,
    /** Bill date: days before the due date; null = no bill date. */
    val billOffsetDays: Int? = null,
    /** Remind me: days before the bill and due dates; null = off. */
    val reminderDays: Int? = null,
    /** Whether the phone shows notifications of Talenta. Read again on return; not saved in the draft. */
    val notificationsOn: Boolean = true,
    /** > 0 while the form is Record payment mode for that credit card. */
    val cardPaymentFor: Long? = null,
    /** > 0 while the form raises that cycle of that repeating transaction. */
    val raiseRuleId: Long = 0,
    val raiseCycle: Int = 0,
    /** "House rent · Due Sat, 5 Dec 2026 · Every month" under the Raise title; not saved in the draft. */
    val raiseCaption: String? = null,
    /** The raised cycle's due month is closed, so the entry is added to the current month. Not saved in the draft. */
    val raiseDueMonthClosed: Boolean = false,
    /** The source account of the raised cycle's version: offered even when archived. Not saved in the draft. */
    val raiseSourceId: Long? = null,
    /** Account balances, for the card's Owed line and Paid from balances. Not saved in the draft. */
    val balances: Map<Long, Long> = emptyMap(),
    /** Today, from the app's clock. Not saved in the draft. */
    val today: LocalDate = LocalDate.now(),
    /** Rule editor: the rule's name for the delete dialog (payee, else note, else category). */
    val ruleName: String = "",
    /** Rule editor: the rule has an open pause; [pausedSince] is its date. */
    val paused: Boolean = false,
    val pausedSince: LocalDate? = null,
    /** Rule editor: due dates of the outstanding items a delete leaves behind (M050-21). */
    val ruleOutstanding: List<LocalDate> = emptyList(),
    /** Next date error (E5), shown under the date. */
    val scheduleError: String? = null,
    /** Text of the "Save changes?" confirmation (Q10); null when none is open. */
    val ruleConfirmText: String? = null,
    /** The space the form was opened in: decides Make private / Move to shared. */
    val inPrivateSpace: Boolean = false,
    /** Move entry question or refusal open on top of the form. */
    val moveDialog: MoveDialog? = null,
    /** How recently and how often each category is used in the current space, for the category panel. */
    val categoryUsage: Map<Long, CategoryUsage> = emptyMap(),
    /** Text typed in the category panel's search field. */
    val categoryQuery: String = "",
    /** The Optional information section is open; open by default on every entry (owner, 2026-12-08). */
    val optionalExpanded: Boolean = true,
    /** The entry was a refund when it was opened; an expense from a bill can only stay a refund then. */
    val initiallyRefund: Boolean = false,
    /** Item lines (Add items); kept in the form even while hidden, saved only while [showLines]. */
    val lines: List<EditLineState> = emptyList(),
    /** Line uid -> message shown on that line after a failed Save. */
    val lineErrors: Map<String, String> = emptyMap(),
    /** Line whose item field should take focus (once); not saved. */
    val pendingFocusUid: String? = null,
    /** Confirmation open on top of the form. */
    val pendingDialog: SaveDialog? = null,
    /** Expense this form was copied from by Duplicate; 0 otherwise. */
    val duplicateOfId: Long = 0,
    /** The bill of a bill expense is being read (the form is locked until it is known); never saved in the draft. */
    val billLoading: Boolean = false,
    /** The bill card of an expense made from a scanned bill; null for any other expense. Not saved in the draft. */
    val billCard: BillCardState? = null,
    /** The expense names a bill that no longer exists: no card, and the fields are editable. */
    val billMissing: Boolean = false,
    /** Expense only: the payment method and purpose picked or filled in. */
    val paymentMethodId: Long? = null,
    val purposeId: Long? = null,
    /** The user picked from the Account list; a method the form filled in is not picked. */
    val accountPicked: Boolean = false,
    /** Duplicate left the method or purpose out; the form says so. */
    val methodNotCopied: Boolean = false,
    val purposeNotCopied: Boolean = false,
    /** The account stayed (Income to Expense, Refund off) but one of its methods must still be chosen. */
    val methodRequired: Boolean = false,
    /** Methods and purposes of the space, and those a private entry keeps from the shared one. Not saved in the draft. */
    val paymentMethods: List<PaymentMethod> = emptyList(),
    val purposes: List<Purpose> = emptyList(),
    /** Method with account, and purpose, of the saved expense: they may stay when inactive. Not saved in the draft. */
    val storedPair: StoredPair? = null,
    val storedPurposeId: Long? = null,
    /** A new or reactivated purpose is being saved; Save waits, so it isn't left out. */
    val changingPurpose: Boolean = false,
    /** Statement figures of the card being paid; not saved in the draft. */
    val cardStatement: CardStatementFigures? = null,
    /** What a card payment covers; null = the control is not shown. */
    val paymentType: CardPaymentType? = null,
    /** The payment the REPEATED_PAYMENT question is about; not saved in the draft. */
    val repeatedPayment: RepeatedPayment? = null,
    /** When due and To account of the rule as saved; null for a new one. Not saved in the draft. */
    val storedRuleMode: ExecutionMode? = null,
    val storedRuleToAccountId: Long? = null,
    /** The uid a new entry is stored under; empty for a saved entry, a rule and a raise. */
    val newUid: String = "",
    /** The saved expense that has this new entry's uid and other values; asks to open it. Not saved in the draft. */
    val savedDifferentlyId: Long? = null,
    /** The item lines as stored, by line uid; for the stock marks. Not saved in the draft. */
    val storedLines: Map<String, SavedLine> = emptyMap(),
    /** Stock marks and the item sheet's Stock part. Not saved in the draft. */
    val stock: LineStockUi = LineStockUi(),
    /** "Take N bought items off the list?" after the save. Not saved in the draft. */
    val takeOffOffer: ListOffer? = null,
) {
    /** Type, amount, group, account, date, time and payee come from the bill and change only in Edit bill. */
    val billLocked: Boolean get() = billLoading || billCard != null

    /** Item lines can be used: an expense that is not a refund, repeating entry (or made by a repeating rule), rule or bill expense. */
    val linesAllowed: Boolean
        get() = type == TransactionType.EXPENSE && !isRefund && repeat == null && !isRule && !isRaise && billId == null && sourceRecurringId == null
    val showLines: Boolean get() = linesAllowed && lines.isNotEmpty()

    /** The lines whose stock the save looks at. */
    internal val stockLines: StockFormLines
        get() = if (loading || !showLines) StockFormLines() else StockFormLines(
            lines = lines.associate {
                it.uid to stockLineInput(
                    it.item, it.categoryId, it.quantityMilli, it.unit, it.packMilli, it.packUnit, it.link, it.systemAdded, storedLines[it.uid],
                )
            },
            categories = allCategories,
        )

    /** Item lines are visible, so Refund can't be switched on (it would hide them); a refund already on can be switched off. */
    val refundBlockedByLines: Boolean get() = showLines && !isRefund

    /** Item lines are visible, so Repeat can't be chosen (it would hide them); a repeat already set can be changed. */
    val repeatBlockedByLines: Boolean get() = showLines && repeat == null

    /** Refund or Repeat is on (or this is a rule) on an expense that is not from a bill: say why items are unavailable. */
    val linesUnavailableReason: Boolean
        get() = type == TransactionType.EXPENSE && billId == null && (isRefund || repeat != null || isRule || isRaise || sourceRecurringId != null)

    /** Active expense groups, the ones a line may be put in. */
    val lineCategories: List<Category>
        get() = activeExpenseCategories(allCategories)

    /** What the line's group picker offers: the active groups plus the line's own (possibly inactive) group. */
    fun categoriesForLine(line: EditLineState): List<Category> {
        val own = allCategories.firstOrNull { it.id == line.categoryId } ?: return lineCategories
        val ids = lineCategories.mapTo(hashSetOf()) { it.id }
        return lineCategories + allCategories.filter { (it.id == own.id || it.id == own.parentId) && it.id !in ids }
    }

    /** Group name on a line; "<name> (inactive)" for its own group that is no longer used. */
    fun lineCategoryLabel(line: EditLineState): String = LineCategoryLookup(allCategories).label(line.categoryId)

    /** Evaluated amount of a line, null when it is not a valid amount above 0. */
    fun lineAmount(line: EditLineState): Long? =
        (LineQuantity.evaluate(line.amountText, fractionDigits) as? ExpressionResult.Valid)?.minor

    /** Sum of the lines that have a valid amount. */
    val linesSum: Long get() = FinanceRules.linesTotal(lines.map { lineAmount(it) ?: 0L })

    /** Label of the schedule that will be saved; null = does not repeat. */
    val repeatLabel: String?
        get() = customSchedule?.let { RepeatOption.label(it.frequency, it.interval) } ?: repeat?.label

    /**
     * The typed amount (a number or a sum) evaluated for this currency's decimals. Where it can become an
     * item line, a `quantity × rate` is read as a line's.
     */
    val amountResult: ExpressionResult
        get() = if (linesAllowed && lines.isEmpty()) {
            LineQuantity.evaluate(amountText, fractionDigits)
        } else {
            AmountExpression.evaluate(amountText, allowNegative = false, maxFractionDigits = fractionDigits)
        }

    /**
     * Warning shown while typing. An unfinished sum, or a value that is not above zero yet ("0" on the way
     * to "0.5"), is not flagged until the field is left or saved.
     */
    val amountTypingWarning: String?
        get() = amountResult.let {
            if (it is ExpressionResult.Unfinished || it is ExpressionResult.NotPositive) null else amountWarning(it, fractionDigits)
        }

    private val activePersonUids: Set<String> get() = familyPeople.mapTo(linkedSetOf()) { it.uid }

    /** The active people a tag (or the built-in All) stands for; a tag never picks an inactive one. */
    fun activeTagMembers(tagUid: String): Set<String> {
        val active = activePersonUids
        if (tagUid == ALL_FAMILY_TAG_UID) return active
        return familyTagLinks.filter { it.tagUid == tagUid && it.personUid in active }.mapTo(linkedSetOf()) { it.personUid }
    }

    /** A tag shows as picked only when the picked active people are exactly its active members. */
    fun isTagPicked(tagUid: String): Boolean {
        val members = activeTagMembers(tagUid)
        return members.isNotEmpty() && selectedFamilyMemberUids.intersect(activePersonUids) == members
    }

    /** Names of the left-out people who are still inactive. */
    val leftOutNames: List<String>
        get() = inactiveFamilyPeople.filter { it.uid in leftOutMemberUids }.map { it.name }

    val isRule: Boolean get() = recurringId != 0L

    /** Record payment mode (row 227): a transfer to [cardPaymentFor], no type selector, Repeat hidden. */
    val isCardPayment: Boolean get() = cardPaymentFor != null

    /** Raise mode (row 236): the entry for one cycle of a repeating transaction. */
    val isRaise: Boolean get() = raiseRuleId > 0

    /** The type cannot be changed (Record payment, Raise). */
    val typeLocked: Boolean get() = isCardPayment || isRaise

    /** Fixed / Variable, Bill date and When due apply: a repeating entry being created, or a rule. */
    val showRuleFields: Boolean get() = repeat != null && canRepeat

    /** Variable amount: the amount is an optional estimate. */
    val estimateMode: Boolean get() = showRuleFields && amountMode == AmountMode.VARIABLE

    private fun isCard(id: Long?) = id != null && allAccounts.any { it.id == id && it.type == AccountType.CREDIT_CARD }

    /** A repeating payment into a credit card asks first; only one already automatic into this same card may stay so. */
    val asksFirstOnly: Boolean
        get() = showRuleFields && type == TransactionType.TRANSFER && isCard(toAccountId) &&
            !(storedRuleMode == ExecutionMode.AUTO && storedRuleToAccountId == toAccountId)

    /** The When due choice as shown and saved. */
    val whenDue: ExecutionMode get() = if (asksFirstOnly) ExecutionMode.ASK else executionMode

    /** Automatically add never posts a variable amount, so the pair can't be saved. */
    val autoNeedsFixed: Boolean get() = showRuleFields && whenDue == ExecutionMode.AUTO && amountMode == AmountMode.VARIABLE

    /**
     * Accounts a card can be paid from (D2.8): active Cash, Savings, Current and Other of this space, plus
     * [raiseSourceId] when it was archived after the repeating entry was set up.
     */
    val paymentSources: List<Account>
        get() = allAccounts.filter { (!it.archived || it.id == raiseSourceId) && it.type in PAYMENT_SOURCE_TYPES }

    val card: Account? get() = allAccounts.firstOrNull { it.id == cardPaymentFor }

    /** Owed on the card today: max(0, -balance). */
    val cardOwed: Long get() = FinanceRules.cardOwed(balances[cardPaymentFor] ?: 0L)

    /** The card's next payment due date, only when it has a billing cycle. */
    val cardDue: LocalDate? get() = card?.card?.cycle?.let { FinanceRules.nextDueDate(it, today) }

    /** The statement's due date when it has passed and an amount is still unpaid. */
    val cardWasDue: LocalDate? get() = cardStatement?.let { FinanceRules.wasDueDate(it, today) }

    /** A new payment into a credit card: an equal one saved shortly before is asked about. */
    val asksRepeatedPayment: Boolean
        get() = type == TransactionType.TRANSFER && editingId == 0L && !isRule && !(repeat != null && canRepeat) &&
            toAccount?.type == AccountType.CREDIT_CARD

    /** Save is disabled: Automatically add with a Variable amount, or Record payment without a valid Paid from. */
    val saveBlocked: Boolean
        get() = autoNeedsFixed || (isCardPayment && paymentSources.none { it.id == accountId })

    /** Largest Bill date for the chosen repeat. */
    val billOffsetMax: Int
        get() {
            val f = customSchedule?.frequency ?: repeat?.frequency ?: return 0
            val i = customSchedule?.interval ?: repeat?.interval ?: 1
            return CycleSchedule.maxBillOffsetDays(f, i)
        }

    /** M050-11: an expense or transfer dated before the balance date of the card it uses. Not blocking. */
    val balanceDateWarning: Boolean
        get() = !isRule && type != TransactionType.INCOME &&
            listOfNotNull(account, if (type == TransactionType.TRANSFER) toAccount else null).any { a ->
                a.type == AccountType.CREDIT_CARD && a.card?.balanceDate?.let { date.isBefore(it) } == true
            }
    val isEdit: Boolean get() = editingId != 0L || isRule

    /** Repeat is offered for new transactions and for rules, not when editing a recorded transaction or a bill line. */
    val canRepeat: Boolean get() = !isCardPayment && !isRaise && (isRule || (editingId == 0L && billId == null))
    val account: Account? get() = allAccounts.firstOrNull { it.id == accountId }
    val toAccount: Account? get() = allAccounts.firstOrNull { it.id == toAccountId }
    val category: Category? get() = allCategories.firstOrNull { it.id == categoryId }

    /** Accounts offered in pickers: active ones plus any archived account already selected. */
    val selectableAccounts: List<Account>
        get() = if (isCardPayment) paymentSources else allAccounts.filter { !it.archived || it.id == accountId || it.id == toAccountId }
            .filter { type == TransactionType.TRANSFER || it.type != AccountType.INVESTMENT || it.id == accountId }

    /** Methods and a purpose belong to one expense: not to income, a transfer or a repeating entry. */
    val offersMethods: Boolean get() = type == TransactionType.EXPENSE && !showRuleFields
    val selectedMethod: PaymentMethod? get() = paymentMethods.firstOrNull { it.id == paymentMethodId }

    /** The Account list of an expense; it keeps the account of the saved or raised entry when that is archived. */
    val accountGroups: List<AccountChoiceGroup>
        get() = PaymentMethodRules.choicesWithStored(
            selectableAccounts, allAccounts, paymentMethods, storedPair ?: raiseSourceId?.let { StoredPair(null, it) },
        )

    /** The account is only a heading in the list, so one of its methods must be chosen. */
    val needsMethod: Boolean
        get() = methodRequired && offersMethods && !isRefund && paymentMethodId == null &&
            accountGroups.firstOrNull { it.account.id == accountId }?.selectable == false

    /**
     * Categories offered for the current type: active main groups and active groups of active main
     * groups, of the right kind, plus whatever is currently selected.
     */
    val selectableCategories: List<Category>
        get() {
            val kind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            val byId = allCategories.associateBy { it.id }
            return allCategories.filter { c ->
                val parentActive = c.parentId?.let { byId[it]?.active } ?: true
                c.kind == kind && ((c.active && parentActive) || c.id == categoryId || c.id == category?.parentId)
            }
        }

    /** "Vegetables · Groceries" for a group, otherwise the category name. */
    val categoryLabel: String
        get() {
            val c = category ?: return ""
            val parent = c.parentId?.let { p -> allCategories.firstOrNull { it.id == p } } ?: return c.name
            return "${c.name} · ${parent.name}"
        }
}

internal fun activeExpenseCategories(all: List<Category>): List<Category> {
    val byId = all.associateBy { it.id }
    return all.filter { c ->
        c.kind == CategoryKind.EXPENSE && c.active && (c.parentId?.let { byId[it]?.active } ?: true)
    }
}

/** The category names and states the item lines need, looked up once for all lines. */
internal class LineCategoryLookup(all: List<Category>) {
    private val byId = all.associateBy { it.id }
    private val activeIds = activeExpenseCategories(all).mapTo(hashSetOf()) { it.id }

    fun category(id: Long?): Category? = id?.let { byId[it] }

    /** Known, but not an active expense group. */
    fun retired(id: Long?): Boolean = category(id) != null && id !in activeIds

    /** Name (with "(inactive)" where it applies) and main group, for the line's Group field. */
    fun names(id: Long?): CategoryNames? {
        val c = category(id) ?: return null
        val name = if (c.id in activeIds) c.name else "${c.name} (inactive)"
        return CategoryNames(name, category(c.parentId)?.name)
    }

    fun label(id: Long?): String {
        val c = category(id) ?: return ""
        val parent = category(c.parentId)
        val name = if (parent == null) c.name else "${c.name} · ${parent.name}"
        return if (c.id in activeIds) name else "$name (inactive)"
    }
}

/** The message for a line in a group that is no longer used; only the saved entry's own lines may keep one. */
private fun retiredGroupProblem(lineNumber: Int) = "Line $lineNumber: this group is no longer used, pick another"

/** First problem on each line ("Line 3: pick a group"), by line uid. Empty when every line is fine. */
internal fun EditFormState.lineProblems(): Map<String, String> {
    val problems = linkedMapOf<String, String>()
    val groups = LineCategoryLookup(allCategories)
    lines.forEachIndexed { index, line ->
        val n = index + 1
        val result = LineQuantity.evaluate(line.amountText, fractionDigits)
        val message = when {
            result !is ExpressionResult.Valid -> {
                val warning = if (result is ExpressionResult.Empty || result is ExpressionResult.NotPositive) null else amountWarning(result, fractionDigits)
                "Line $n: " + (warning?.replaceFirstChar { it.lowercase() } ?: "enter an amount above ${currencySymbol}0.")
            }
            line.categoryId == null -> "Line $n: pick a group"
            groups.retired(line.categoryId) && line.categoryId !in storedLineCategories -> retiredGroupProblem(n)
            else -> LineQuantity.problem(line.quantityMilli, line.unit)?.let { "Line $n: $it" }
        }
        if (message != null) problems[line.uid] = message
    }
    return problems
}

/**
 * Called when a line's amount is committed (field left, Save, Add line). A typed `q × r` sets the amount
 * and quantity (the unit stays; a quantity that does not fit it is shown as the line's error); any other
 * sum is worked out and the line keeps its quantity and unit. The typed text is kept for the field.
 */
internal fun EditFormState.commitLine(uid: String): EditFormState {
    val index = lines.indexOfFirst { it.uid == uid }
    if (index < 0) return this
    val line = lines[index]
    val typed = LineQuantity.parse(line.amountText, fractionDigits)
    val updated = if (typed != null) {
        val reopened = line.amountText == LineQuantity.typedText(typed.amount, typed.quantityMilli, fractionDigits) &&
            line.quantityMilli == typed.quantityMilli
        if (reopened) line else line.copy(
            amountText = Money.toEditableText(typed.amount), typedText = line.amountText.trim(), quantityMilli = typed.quantityMilli,
        )
    } else {
        val r = AmountExpression.evaluate(line.amountText, allowNegative = false, maxFractionDigits = fractionDigits)
        if (r is ExpressionResult.Valid && r.wasExpression) line.copy(amountText = Money.toEditableText(r.minor), typedText = null) else line
    }
    val problem = LineQuantity.problem(updated.quantityMilli, updated.unit)
    return copy(
        lines = lines.map { if (it.uid == uid) updated else it },
        lineErrors = if (problem != null && typed != null) lineErrors + (uid to "Line ${index + 1}: $problem") else lineErrors,
    )
}

/**
 * Called when the Amount of an expense without lines is committed: a typed `q × r` makes the expense one
 * line (item empty, the typed text kept, the typed group moved to the line) and the amount becomes the Total.
 */
internal fun EditFormState.commitAmountToLine(): EditFormState {
    val typed = if (linesAllowed && lines.isEmpty() && !monthLocked) LineQuantity.parse(amountText, fractionDigits) else null
    if (typed == null) {
        val r = amountResult
        return if (r is ExpressionResult.Valid && r.wasExpression) copy(amountText = Money.toEditableText(r.minor)) else this
    }
    // The line takes the expense's group over; one that is no longer used is flagged on the line.
    val groups = LineCategoryLookup(allCategories)
    val group = categoryId?.takeIf { groups.category(it)?.kind == CategoryKind.EXPENSE }
    val line = EditLineState(
        uid = java.util.UUID.randomUUID().toString(), amountText = Money.toEditableText(typed.amount),
        categoryId = group, quantityMilli = typed.quantityMilli, groupPicked = group != null, typedText = amountText.trim(),
    )
    return copy(
        amountText = Money.toEditableText(typed.amount), categoryId = null, lines = listOf(line), pendingFocusUid = line.uid,
        errors = errors - TxField.AMOUNT - TxField.CATEGORY,
        lineErrors = if (groups.retired(group) && group !in storedLineCategories) {
            lineErrors + (line.uid to retiredGroupProblem(1))
        } else {
            lineErrors
        },
    )
}

/** What the Missed item check says for the form as it is now; null when it cannot run (no lines, or a line or the total is invalid). */
internal fun EditFormState.missedItemCheck(): MissedItemResult? {
    if (!showLines) return null
    val total = (amountResult as? ExpressionResult.Valid)?.minor ?: return null
    val checked = lines.map { line ->
        MissedItemLine(line.categoryId ?: return null, lineAmount(line) ?: return null)
    }
    return MissedItem.check(total, checked)
}

/** The reason text in the Missed item dialog, in brackets. */
internal fun missedReasonText(reason: MissedItemGroupReason): String = when (reason) {
    MissedItemGroupReason.MOST_LINES -> "(the group with the most lines)"
    MissedItemGroupReason.TIED_FIRST_LINE_FIRST -> "(tied for most lines; its first line comes first)"
    MissedItemGroupReason.FIRST_LINE, MissedItemGroupReason.NO_GROUP -> "(the first line's group)"
}

/** The values Duplicate confirmation compares: not date, time, bill or repeating links, nor ids and uids. */
private data class DuplicateKey(
    val type: TransactionType,
    val amount: Long?,
    val amountText: String?,
    val categoryId: Long?,
    val lines: List<List<Any?>>,
    val accountId: Long?,
    val paymentMethodId: Long?,
    val purposeId: Long?,
    val toAccountId: Long?,
    val payee: String,
    val note: String,
    val people: Set<String>,
    val refund: Boolean,
    val repeat: RepeatOption?,
    val schedule: RepeatSchedule?,
)

private fun EditFormState.duplicateKey(): DuplicateKey {
    val minor = (amountResult as? ExpressionResult.Valid)?.minor
    return DuplicateKey(
        type = type,
        amount = minor,
        amountText = if (minor == null) amountText.trim() else null,
        categoryId = if (showLines) null else categoryId,
        lines = if (showLines) lines.map {
            listOf(
                it.item.trim(), lineAmount(it), it.categoryId, it.quantityMilli, it.unit, it.systemAdded,
                // An unpicked link is only a suggestion.
                it.packMilli, it.packUnit, it.link.takeIf { link -> link.picked },
            )
        } else emptyList(),
        accountId = accountId,
        paymentMethodId = paymentMethodId,
        purposeId = purposeId,
        toAccountId = toAccountId,
        payee = payee.trim(),
        note = note.trim(),
        people = selectedFamilyMemberUids,
        refund = isRefund,
        repeat = repeat,
        schedule = customSchedule,
    )
}

/** True when [other] (the copied original) and this form agree on everything Duplicate confirmation compares. */
internal fun EditFormState.sameAsCopiedOriginal(other: EditFormState): Boolean = duplicateKey() == other.duplicateKey()

internal fun suggestPayees(payees: List<String>, query: String): List<String> {
    val normalizedQuery = query.trim()
    return payees
        .filter { payee ->
            payee.isNotBlank() &&
                (normalizedQuery.isEmpty() || payee.contains(normalizedQuery, ignoreCase = true)) &&
                !payee.equals(normalizedQuery, ignoreCase = true)
        }
        .distinctBy { it.lowercase() }
        .take(5)
}

/** One included line of a scanned bill, as the bill card shows it (read-only). */
data class BillCardLine(
    val description: String,
    val categoryId: Long?,
    val amount: Long,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    /** The line belongs to this expense's group. */
    val thisExpense: Boolean = false,
)

/** What the bill card on the Expense screen shows; the account and group names are looked up from the form's lists. */
data class BillCardState(
    val billId: Long,
    val merchant: String,
    val date: LocalDate,
    val accountId: Long?,
    val total: Long?,
    val linkedExpenses: Int,
    val receiptNumber: String?,
    val keepUntil: LocalDate?,
    val lines: List<BillCardLine>,
    /** The expense differs from what its bill gives for its group; nothing is changed automatically. */
    val mismatch: Boolean,
)

internal const val BILL_MISMATCH = "This expense doesn't match its bill. Open Edit bill and tap Update expenses to match it."
internal const val BILL_ENTRY_REMOVED = "This expense was removed by Edit bill."
internal const val BILL_FIELDS_FROM_BILL = "From the bill · change it in Edit bill"

/** The choices of Remind me: off, on the day, 1, 3 or 7 days before. */
internal val REMINDER_CHOICES = listOf(null, 0, 1, 3, 7)

@HiltViewModel
class EditTransactionViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val transactions: TransactionRepository,
    private val recurring: RecurringRepository,
    private val accounts: AccountRepository,
    private val categories: CategoryRepository,
    private val settings: SettingsRepository,
    private val userMessages: UserMessages,
    private val monthLocks: MonthLockRepository,
    private val expenseFamily: ExpenseFamilyRepository,
    private val bills: BillRepository,
    private val discardedEntries: DiscardedEntryStore = DiscardedEntryStore(),
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    private val todayProvider: TodayProvider = SystemTodayProvider,
    private val reminders: ReminderChanges = NoReminders,
    private val methodRepository: PaymentMethodRepository,
    private val purposeRepository: PurposeRepository,
    private val stockTools: StockFormTools? = null,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<EditTransactionRoute>()
    private val _state = MutableStateFlow(
        EditFormState(
            categoryQuery = savedStateHandle.get<String>(CATEGORY_QUERY_KEY).orEmpty(),
            inPrivateSpace = spaceProvider.current.value == Space.PRIVATE,
            today = todayProvider.today.value,
            pendingDialog = savedStateHandle.get<String>(SAVE_DIALOG_KEY)?.let { name -> SaveDialog.entries.firstOrNull { it.name == name } },
        ),
    )
    val state: StateFlow<EditFormState> = _state.asStateFlow()
    private var allPayees: List<String> = emptyList()
    private var baselineDraft: EditFormDraft? = null
    private var reloadAfterLoad = false

    /** The rule as it was when the editor opened or last refreshed; the Save diff is made against its latest version. */
    private var ruleFacts: RuleFacts? = null

    /** Accounts of the edited entry: a private entry may keep a shared one, which the form must still show. */
    private val keptAccountIds = MutableStateFlow<Set<Long>>(emptySet())

    /** The same for its payment method and purpose. */
    private val keptChoice = MutableStateFlow<Pair<PaymentMethod?, Purpose?>>(null to null)

    /** The account a new entry starts with; checked again when it is used. */
    private var defaultAccountId: Long? = null
    private var openedMode: ExecutionMode = ExecutionMode.ASK

    /** The Next date the editor proposed on opening (the first cycle an edit can change); a different date is a schedule change. */
    private var openedFirstDue: LocalDateTime? = null
    private var moneyFormatter: MoneyFormatter = MoneyFormatter("INR")

    /** The estimate of the raised cycle, used when the statement figure is unavailable. */
    private var raiseEstimate: Long? = null

    /** The newest figures of every card; the form takes them when it is not loading, saving or asking. */
    private var latestStatements: Map<Long, CardStatementFigures>? = null

    private fun inPrivateSpace() = spaceProvider.current.value == Space.PRIVATE

    /** The space the form was opened in, read once: a later change of space must not re-stamp the draft. */
    private val openedInPrivateSpace = inPrivateSpace()

    /** The draft with the space it was opened in, so it is never restored into the other space. */
    private fun EditFormDraft.stamped() = copy(privateSpace = openedInPrivateSpace)

    private val _done = Channel<Unit>(Channel.CONFLATED)
    val done = _done.receiveAsFlow()

    private val lineStock = stockTools?.let { LineStockForm(it, viewModelScope, savedStateHandle, ::setLineLink) }
    private val takeOff = stockTools?.let { TakeOffQuestion(it.shopping, userMessages::show) }

    /** Set stock or Add stock item, asked for in the item sheet. */
    val stockScreens: Flow<StockFormEvent> = lineStock?.screens ?: emptyFlow()

    init {
        lineStock?.let { form ->
            form.follow(_state.map { it.stockLines })
            viewModelScope.launch { form.ui.collect { ui -> _state.update { it.copy(stock = ui) } } }
        }
        viewModelScope.launch { takeOff?.offer?.collect { offer -> _state.update { it.copy(takeOffOffer = offer) } } }
        viewModelScope.launch {
            _state.map { Triple(YearMonth.from(it.date), it.storedDate?.let(YearMonth::from), it.isRule) }
                .distinctUntilChanged()
                .flatMapLatest { (month, storedMonth, isRule) ->
                    combine(monthLocks.observeClosed(month), monthLocks.observeClosed(storedMonth ?: month)) { date, stored ->
                        // A repeating rule is not an entry of a month, so no closed month locks it.
                        Triple(stored && !isRule, date && !isRule, month)
                    }
                }
                .collect { (locked, dateClosed, month) ->
                    _state.update { it.copy(monthLocked = locked, dateMonthClosed = dateClosed, dateMonthCheckedFor = month) }
                }
        }
        viewModelScope.launch {
            combine(
                accounts.observeAccounts(), accounts.observeAccountsInSpace(Space.SHARED), keptAccountIds,
                categories.observeCategories(),
            ) { own, shared, kept, c ->
                val others = if (!inPrivateSpace()) emptyList() else {
                    shared.filter { account -> account.id in kept && own.none { it.id == account.id } }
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
            accounts.defaultAccountId().collect { defaultAccountId = it }
        }
        viewModelScope.launch {
            accounts.observeBalances().collect { b -> _state.update { it.copy(balances = b) } }
        }
        viewModelScope.launch {
            todayProvider.today.collect { d -> _state.update { it.copy(today = d) } }
        }
        viewModelScope.launch {
            accounts.observeCardStatements(todayProvider.today).collect {
                latestStatements = it
                refreshStatement()
            }
        }
        viewModelScope.launch {
            categories.observeUsage().collect { u -> _state.update { it.copy(categoryUsage = u) } }
        }
        viewModelScope.launch {
            combine(expenseFamily.observeActivePeople(), expenseFamily.observeActiveTags()) { people, tags ->
                people to tags
            }.combine(expenseFamily.observeTagLinks()) { (people, tags), links ->
                Triple(people, tags, links)
            }.collect { (people, tags, links) ->
                _state.update { it.copy(familyPeople = people, familyTags = tags, familyTagLinks = links) }
            }
        }
        viewModelScope.launch {
            expenseFamily.observeInactivePeople().collect { people ->
                _state.update { it.copy(inactiveFamilyPeople = people) }
                dropInactivePicks()
            }
        }
        viewModelScope.launch {
            transactions.observePayees().collect { payees ->
                allPayees = payees
                _state.update { it.copy(payeeSuggestions = suggestPayees(payees, it.payee)) }
            }
        }
        viewModelScope.launch {
            load(accounts)
            loadBillCard()
            // Edit bill finished while the form was still loading (after process death): do the reload now.
            if (reloadAfterLoad) {
                reloadAfterLoad = false
                reloadAfterBillChange()
            }
        }
    }

    /**
     * The Expense screen of a bill expense is visible again after Edit bill. Reads the entry and its bill from
     * the database: an entry Edit bill removed closes the screen with a message; otherwise the fields that
     * come from the bill and the bill card are refreshed. What was typed in For and note is kept (the note
     * is refreshed only when it was not edited here), and the unsaved-changes baseline follows the reload.
     */
    fun reloadAfterBillChange() {
        val start = _state.value
        if (start.loading) {
            // The screen clears its "bill changed" flag at once, so remember it until loading has finished.
            reloadAfterLoad = true
            return
        }
        if (start.editingId == 0L || start.billId == null) return
        viewModelScope.launch {
            val source = transactions.get(start.editingId)
            if (source == null) {
                userMessages.show(BILL_ENTRY_REMOVED)
                _done.send(Unit)
                return@launch
            }
            val baseline = baselineDraft ?: decodeEditFormDraft(savedStateHandle.get<String>(FORM_BASELINE_KEY)) ?: start.toDraft()
            keepAccountsOf(source)
            keepChoiceOf(source)
            val amountText = Money.toEditableText(source.amount)
            _state.update { s ->
                val noteEdited = s.note != baseline.note
                val reloaded = s.copy(
                    type = source.type, amountText = amountText, accountId = source.accountId, toAccountId = source.toAccountId,
                    categoryId = source.categoryId, isRefund = source.isRefund, initiallyRefund = source.isRefund,
                    paymentMethodId = source.paymentMethodId, purposeId = source.purposeId,
                    accountPicked = source.paymentMethodId != null, methodRequired = false,
                    date = source.occurredAt.toLocalDate(), time = source.occurredAt.toLocalTime(), payee = source.payee,
                    storedDate = source.occurredAt.toLocalDate(),
                    billId = source.billId, note = if (noteEdited) s.note else source.note,
                    errors = emptyMap(), generalError = null,
                )
                baselineDraft = baseline.copy(
                    type = source.type.name, amountText = amountText, accountId = source.accountId, toAccountId = source.toAccountId,
                    paymentMethodId = source.paymentMethodId, purposeId = source.purposeId,
                    categoryId = source.categoryId, isRefund = source.isRefund, date = reloaded.date.toString(),
                    time = reloaded.time.toString(), payee = source.payee, billId = source.billId, note = source.note,
                )
                reloaded
            }
            baselineDraft?.let { savedStateHandle[FORM_BASELINE_KEY] = it.stamped().encode() }
            persist()
            loadBillCard()
        }
    }

    /** Reads the bill of an expense made from one; a scanned bill gets the card and locks the bill's fields. */
    private suspend fun loadBillCard() {
        val s = _state.value
        val billId = s.billId
        if (billId == null || s.editingId == 0L) {
            _state.update { it.copy(billLoading = false) }
            return
        }
        val bill = bills.get(billId)
        if (bill == null) {
            _state.update { it.copy(billLoading = false, billCard = null, billMissing = true) }
            return
        }
        if (!bill.scanned) {
            _state.update { it.copy(billLoading = false, billCard = null, billMissing = false) }
            return
        }
        val items = bills.items(billId).filter { it.included }
        val linked = bills.transactionCount(billId)
        _state.update { current ->
            val mine = current.categoryId
            val line = BillSplit.postingLines(items).firstOrNull { it.categoryId == mine }
            val amount = (current.amountResult as? ExpressionResult.Valid)?.minor
            val mismatch = line == null || amount != line.amount || current.isRefund || current.accountId != bill.accountId ||
                current.paymentMethodId != bill.paymentMethodId || current.purposeId != bill.purposeId ||
                LocalDateTime.of(current.date, current.time) != bill.billDate ||
                current.payee.trim() != bill.merchant.trim().take(100)
            current.copy(
                billLoading = false,
                billMissing = false,
                billCard = BillCardState(
                    billId = billId,
                    merchant = bill.merchant.trim(),
                    date = bill.billDate.toLocalDate(),
                    accountId = bill.accountId,
                    total = bill.total,
                    linkedExpenses = linked,
                    receiptNumber = bill.receiptNumber?.trim()?.ifEmpty { null },
                    keepUntil = bill.keepUntil?.toLocalDate(),
                    lines = items.map {
                        BillCardLine(it.description, it.categoryId, it.amount, it.quantityMilli, it.unit, it.categoryId == mine)
                    },
                    mismatch = mismatch,
                ),
            )
        }
    }

    /**
     * Shows the loaded form, remembers what it looked like when it opened (the Back rule compares against
     * it) and saves both. The baseline is taken in the same step that ends loading, so no edit can slip in.
     */
    private fun applyLoaded(baselineOf: (EditFormState) -> EditFormDraft = { it.toDraft() }, build: (EditFormState) -> EditFormState) {
        _state.update { s ->
            var built = build(s).let { if (it.billId != null && it.editingId > 0) it.copy(billLoading = true) else it }
            if (built.editingId == 0L && !built.isRule && !built.isRaise && built.newUid.isEmpty()) {
                built = built.copy(newUid = java.util.UUID.randomUUID().toString())
            }
            baselineDraft = baselineOf(built)
            suggestionOf(built)?.let { savedStateHandle[LAST_SUGGESTION_KEY] = it }
            built
        }
        baselineDraft?.let { savedStateHandle[FORM_BASELINE_KEY] = it.stamped().encode() }
        persist()
        dropInactivePicks()
        refreshStatement()
    }

    /**
     * Unpicks a person who became inactive (while the form was open, or before a draft was restored) and names
     * them, because Save would refuse the pick. A share already saved on this entry stays. The app made this
     * change, so it is taken out of the unsaved-changes baseline too.
     */
    private fun dropInactivePicks() {
        val s = _state.value
        if (s.loading || s.notFound) return
        val inactive = s.inactiveFamilyPeople.mapTo(hashSetOf()) { it.uid }
        val dropped = s.selectedFamilyMemberUids.filterTo(linkedSetOf()) { it in inactive && it !in s.storedMemberUids }
        if (dropped.isEmpty()) return
        baselineDraft = baselineDraft?.let { it.copy(selectedFamilyMemberUids = it.selectedFamilyMemberUids - dropped) }
        baselineDraft?.let { savedStateHandle[FORM_BASELINE_KEY] = it.stamped().encode() }
        mutate {
            it.copy(
                selectedFamilyMemberUids = it.selectedFamilyMemberUids - dropped,
                leftOutMemberUids = it.leftOutMemberUids + dropped,
            )
        }
    }

    // Card payment suggestion

    /** The amount the payment type suggests, "" for none; null when the form has no suggestion. */
    private fun suggestionOf(s: EditFormState): String? {
        val type = s.paymentType
        if (type == null || !s.isCardPayment) return null
        val amount = if (s.isRaise) {
            FinanceRules.raisedCardPaymentAmount(AmountMode.VARIABLE, raiseEstimate, type, s.cardStatement)
        } else {
            s.cardStatement?.let { FinanceRules.cardPaymentSuggestion(type, it) }
        }
        return amount?.let { Money.toEditableText(it) }.orEmpty()
    }

    /** Fills the amount only when it is empty or still the [previous] suggestion; a typed amount stays. */
    private fun EditFormState.withSuggestion(previous: String?): EditFormState {
        val next = suggestionOf(this) ?: return this
        return if (amountText.isBlank() || amountText == previous) copy(amountText = next, errors = errors - TxField.AMOUNT) else this
    }

    /** The amount [draft]'s own payment type suggests with the figures of [s]; null when [s] is about another card. */
    private fun suggestionFor(draft: EditFormDraft, s: EditFormState): String? {
        val type = CardPaymentType.entries.firstOrNull { it.name == draft.cardPaymentType }
        return if (draft.cardPaymentFor == s.cardPaymentFor) suggestionOf(s.copy(paymentType = type)) else null
    }

    private fun rememberSuggestion() {
        suggestionOf(_state.value)?.let { savedStateHandle[LAST_SUGGESTION_KEY] = it }
    }

    /**
     * New figures while the form is open: same rule as a change of payment type. They wait while the form loads,
     * saves or asks something, so an answer always applies to the amount the question showed. The app made this
     * change, so an untouched amount changes in the unsaved-changes baseline too.
     */
    private fun refreshStatement() {
        val statements = latestStatements ?: return
        val s = _state.value
        if (s.loading || s.saving || s.pendingDialog != null) return
        val figures = s.cardPaymentFor?.let { statements[it] }
        if (figures == s.cardStatement) return
        val previous = savedStateHandle.get<String>(LAST_SUGGESTION_KEY)
        val opened = baselineDraft
        val openedBefore = opened?.let { suggestionFor(it, s) }
        mutate { it.copy(cardStatement = figures).withSuggestion(previous) }
        rememberSuggestion()
        val now = _state.value
        val baseline = when {
            opened == null -> return
            // The form may show another payment type by now; the opened one follows its own figure.
            openedBefore != null && opened.amountText == openedBefore -> suggestionFor(opened, now) ?: opened.amountText
            now.amountText != s.amountText && opened.amountText == s.amountText -> now.amountText
            else -> return
        }
        baselineDraft = opened.copy(amountText = baseline).also { savedStateHandle[FORM_BASELINE_KEY] = it.stamped().encode() }
    }

    private suspend fun statementOf(cardId: Long?): CardStatementFigures? =
        cardId?.let { accounts.observeCardStatements(todayProvider.today).first()[it] }

    private fun storedPaymentType(): CardPaymentType? = ruleFacts?.versions?.last()?.cardPaymentType

    /** The write of typed text that is still waiting for a pause in typing. */
    private var pendingDraftSave: Job? = null

    private fun persist() {
        pendingDraftSave?.cancel()
        pendingDraftSave = null
        val s = _state.value
        if (s.loading || s.notFound) return
        savedStateHandle[FORM_KEY] = s.toDraft().stamped().encode()
    }

    /** A choice or a committed value: written to the saved state at once, with any typing still waiting. */
    private fun mutate(transform: (EditFormState) -> EditFormState) {
        _state.update(transform)
        persist()
    }

    /**
     * A key press in a text field: shown at once, but the whole form (every line) is written only after typing
     * pauses, so a long expense does not slow each key.
     */
    private fun mutateTyped(transform: (EditFormState) -> EditFormState) {
        _state.update(transform)
        pendingDraftSave?.cancel()
        pendingDraftSave = viewModelScope.launch {
            delay(DRAFT_SAVE_DELAY_MS)
            persist()
        }
    }

    /** Writes a waiting draft now: the screen is pausing (it may not come back) or is being left. */
    fun flushDraft() {
        if (pendingDraftSave != null) persist()
    }

    /** What the database says about a rule or a raised cycle, read before the form is shown (never part of the draft). */
    private class Extras(
        val facts: RuleFacts? = null,
        val raiseCaption: String? = null,
        val raiseDueMonthClosed: Boolean = false,
        val raiseSourceId: Long? = null,
        val ruleName: String = "",
    )

    /** Same name as the calendar (payee, note, category name, "Repeating transaction"). */
    private fun ruleLabel(v: VersionFacts, cats: List<Category>): String = RepeatingName.of(v, cats)

    private suspend fun extrasFor(d: EditFormDraft): Extras {
        val cats = categories.observeCategories().first()
        val facts = if (d.recurringId > 0) recurring.observeRule(d.recurringId).first() else null
        if (d.raiseRuleId > 0) {
            val details = recurring.cycleDetails(d.raiseRuleId, d.raiseCycle, todayProvider.today.value).first()
            if (details != null) {
                raiseEstimate = details.version.amount
                val caption = "${ruleLabel(details.version, cats)} · Due ${details.due.format(DateFormats.dayHeader)} · " +
                    RepeatOption.label(details.version.frequency, details.version.interval)
                return Extras(
                    raiseCaption = caption, raiseDueMonthClosed = details.dueMonthClosed,
                    raiseSourceId = details.version.accountId,
                )
            }
        }
        return Extras(facts = facts, ruleName = facts?.let { ruleLabel(it.versions.last(), cats) }.orEmpty())
    }

    /** Display facts of a rule (paused banner, outstanding items for Delete); the field values are not touched. */
    private fun EditFormState.withRuleFacts(f: RuleFacts?, name: String): EditFormState {
        if (f == null) return this
        val pause = PauseRules.openPause(f)
        return copy(
            ruleName = name,
            storedRuleMode = f.mode,
            storedRuleToAccountId = f.versions.last().toAccountId,
            paused = pause != null,
            pausedSince = pause?.let { Instant.ofEpochMilli(it.pausedAt).atZone(ZoneId.systemDefault()).toLocalDate() },
            ruleOutstanding = PauseRules.outstandingForDelete(f, todayProvider.today.value).map { CycleSchedule.due(f, it) },
        )
    }

    private fun qualifiesAsSource(all: List<Account>, id: Long?, keptId: Long? = null): Boolean =
        id != null && all.any { it.id == id && (!it.archived || it.id == keptId) && it.type in PAYMENT_SOURCE_TYPES }

    private suspend fun load(accounts: AccountRepository) {
        val fmt = MoneyFormatter(settings.settings.first().currencyCode)
        moneyFormatter = fmt
        val defaultAccount = accounts.defaultAccountId().first()
        defaultAccountId = defaultAccount
        // Needed by the first tap on Type, Refund or Repeat; the collectors keep them up to date.
        val startMethods = ownMethods()
        val startAccounts = accounts.observeAccounts().first()
        _state.update { it.copy(paymentMethods = startMethods, allAccounts = it.allAccounts.ifEmpty { startAccounts }) }
        // After rotation or process death the form comes back from the saved state, not from the database.
        // A draft typed in the other space is dropped (drafts remember their space).
        val saved = decodeEditFormDraft(savedStateHandle.get<String>(FORM_KEY))?.takeIf { it.privateSpace == inPrivateSpace() }
            ?.let { withoutGoneChoices(it) }
        if (saved == null) {
            savedStateHandle.remove<String>(FORM_KEY)
            savedStateHandle.remove<String>(FORM_BASELINE_KEY)
        }
        if (saved != null) {
            val check = savedCheckOf(saved, fmt.fractionDigits)
            if (check != SavedCheck.NotSaved) setDialog(null)
            if (check == SavedCheck.SameValues) {
                // Loading never ends, so nothing can be typed before the screen closes.
                userMessages.show(ALREADY_SAVED)
                _done.send(Unit)
                return
            }
            val baseline = decodeEditFormDraft(savedStateHandle.get<String>(FORM_BASELINE_KEY))?.let { withoutGoneChoices(it) } ?: saved
            // What the database holds is not part of the draft.
            val stored = saved.editingId.takeIf { it > 0 }?.let { transactions.get(it) }
            val storedMembers = stored?.let { tx -> transactions.memberShares(tx.id).mapTo(hashSetOf()) { it.personUid } }.orEmpty()
            stored?.let { keepAccountsOf(it); keepChoiceOf(it) }
            val extras = extrasFor(saved)
            ruleFacts = extras.facts
            openedMode = extras.facts?.mode ?: ExecutionMode.ASK
            openedFirstDue = extras.facts?.let { openedDueOf(it) }
            val statement = statementOf(saved.cardPaymentFor)
            val suggested = savedStateHandle.get<String>(LAST_SUGGESTION_KEY)
            val untouched = suggested != null && saved.amountText == suggested
            applyLoaded(
                baselineOf = { if (untouched && baseline.amountText == suggested) baseline.copy(amountText = it.amountText) else baseline },
            ) {
                it.withDraft(saved).copy(
                    loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                    initiallyRefund = baseline.isRefund,
                    storedDate = stored?.occurredAt?.toLocalDate(),
                    storedMemberUids = storedMembers + extras.facts?.memberUids.orEmpty(),
                    storedLineCategories = stored?.lines.orEmpty().mapTo(hashSetOf()) { line -> line.categoryId },
                    storedLines = savedLinesOf(stored),
                    raiseCaption = extras.raiseCaption, raiseDueMonthClosed = extras.raiseDueMonthClosed,
                    raiseSourceId = extras.raiseSourceId,
                    cardStatement = statement,
                ).let { s -> if (untouched) s.withSuggestion(suggested) else s }.withRuleFacts(extras.facts, extras.ruleName)
            }
            if (check is SavedCheck.Different) _state.update { it.copy(savedDifferentlyId = check.id) }
            return
        }
        // "Restore" after an entry was left half-filled: a new entry that starts with what was typed.
        val restored = (if (route.restoreToken > 0) discardedEntries.take(route.restoreToken) else null)
            ?.takeIf { it.privateSpace == inPrivateSpace() }
            ?.let { withoutGoneChoices(it) }
        if (restored != null) {
            // The form as a new entry of this type opens, start method included.
            val opening = _state.value.copy(type = TransactionType.valueOf(restored.type), accountId = defaultAccount).let {
                if (it.type == TransactionType.EXPENSE) it.withStartChoice(ownAccount(defaultAccount), ownMethods(), keepAccount = false) else it
            }
            val baseline = EditFormDraft(
                type = restored.type, accountId = opening.accountId, paymentMethodId = opening.paymentMethodId,
                date = opening.date.toString(), time = opening.time.toString(),
            )
            val extras = extrasFor(restored.copy(recurringId = 0))
            val statement = statementOf(restored.cardPaymentFor)
            applyLoaded(baselineOf = { baseline }) {
                it.withDraft(restored.copy(editingId = 0, recurringId = 0, duplicateOfId = 0)).copy(
                    loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                    raiseCaption = extras.raiseCaption, raiseDueMonthClosed = extras.raiseDueMonthClosed,
                    raiseSourceId = extras.raiseSourceId,
                    cardStatement = statement,
                )
            }
            return
        }
        if (route.recurringId > 0) {
            val extras = extrasFor(EditFormDraft(recurringId = route.recurringId))
            val facts = extras.facts
            if (facts == null || facts.deleted) {
                _state.update { it.copy(loading = false, notFound = true) }
                return
            }
            ruleFacts = facts
            openedMode = facts.mode
            val latest = facts.versions.last()
            val nextDue = openedDueOf(facts)
            openedFirstDue = nextDue
            val option = RepeatOption.of(latest.frequency, latest.interval)
            val all = accounts.observeAccounts().first()
            applyLoaded {
                it.copy(
                    loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                    recurringId = facts.ruleId, repeat = option ?: RepeatOption.MONTHLY,
                    customSchedule = RepeatSchedule(latest.frequency, latest.interval).takeIf { option == null },
                    type = latest.type, amountText = latest.amount?.let { a -> Money.toEditableText(a) }.orEmpty(),
                    accountId = latest.accountId, toAccountId = latest.toAccountId, categoryId = latest.categoryId,
                    isRefund = latest.isRefund, date = nextDue.toLocalDate(), time = nextDue.toLocalTime(),
                    note = latest.note, payee = latest.payee, amountMode = latest.amountMode, executionMode = facts.mode,
                    billOffsetDays = latest.billOffsetDays, reminderDays = latest.reminderDays, initiallyRefund = latest.isRefund,
                    selectedFamilyMemberUids = facts.memberUids, storedMemberUids = facts.memberUids, allAccounts = all,
                ).withPaymentTypeFor(latest.cardPaymentType).withRuleFacts(facts, extras.ruleName)
            }
            return
        }
        if (route.raiseRuleId > 0) {
            loadRaise(fmt)
            return
        }
        if (route.cardPaymentFor > 0) {
            val all = accounts.observeAccounts().first()
            val card = all.firstOrNull { it.id == route.cardPaymentFor && it.type == AccountType.CREDIT_CARD && !it.archived }
            if (card == null) {
                _state.update { it.copy(loading = false, notFound = true) }
                return
            }
            // D2.7: the card's default payment account when it still qualifies, else nothing (Save stays disabled).
            val source = card.card?.defaultPaymentAccountId?.takeIf { qualifiesAsSource(all, it) }
            if (route.repeat) {
                // "Repeat this payment": the ordinary new repeating transfer into this card.
                applyLoaded {
                    it.copy(
                        loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                        type = TransactionType.TRANSFER, toAccountId = card.id, accountId = source, repeat = RepeatOption.MONTHLY,
                    )
                }
                return
            }
            val statement = statementOf(card.id)
            applyLoaded {
                it.copy(
                    loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                    type = TransactionType.TRANSFER, cardPaymentFor = card.id, toAccountId = card.id, accountId = source,
                    cardStatement = statement, paymentType = CardPaymentType.STATEMENT_DUE,
                ).withSuggestion(previous = null)
            }
            return
        }
        if (route.listUids.isNotEmpty() && stockTools != null) {
            loadFromList(fmt, defaultAccount, stockTools)
            return
        }
        if (route.reloadInto > 0) {
            // "Repeat this reload": the ordinary new repeating entry, a transfer into the card or income on it.
            val all = accounts.observeAccounts().first()
            val card = all.firstOrNull { it.id == route.reloadInto && it.type == AccountType.RELOADABLE_CARD && !it.archived }
            if (card == null) {
                _state.update { it.copy(loading = false, notFound = true) }
                return
            }
            val outside = route.type == TransactionType.INCOME.name
            val source = all.firstOrNull {
                it.id == route.reloadFrom && it.id != card.id && !it.archived && it.type != AccountType.INVESTMENT
            }
            val category = categories.observeCategories().first()
                .firstOrNull { it.id == route.reloadCategory && it.active && it.kind == CategoryKind.INCOME }
            applyLoaded {
                it.copy(
                    loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                    type = if (outside) TransactionType.INCOME else TransactionType.TRANSFER,
                    accountId = if (outside) card.id else source?.id,
                    toAccountId = if (outside) null else card.id,
                    categoryId = if (outside) category?.id else null,
                    amountText = if (route.reloadAmount > 0) Money.toEditableText(route.reloadAmount) else "",
                    repeat = RepeatOption.MONTHLY,
                )
            }
            return
        }
        val sourceId = if (route.id > 0) route.id else route.duplicateOf
        val source = if (sourceId > 0) transactions.get(sourceId) else null
        if (sourceId > 0 && source == null) {
            _state.update { it.copy(loading = false, notFound = true) }
            return
        }
        // A duplicate is a new entry: it keeps nothing.
        if (route.id > 0) source?.let { keepAccountsOf(it); keepChoiceOf(it) }
        val sourceMemberUids = source?.let { tx ->
            transactions.memberShares(tx.id).mapTo(linkedSetOf()) { it.personUid }
        }.orEmpty()
        // Duplicate copies only active people and says who was left out.
        val leftOut = if (route.id == 0L && sourceMemberUids.isNotEmpty()) {
            sourceMemberUids - expenseFamily.observeActivePeople().first().mapTo(hashSetOf()) { it.uid }
        } else {
            emptySet()
        }
        val methods = ownMethods()
        val startAccount = ownAccount(defaultAccount)
        // Duplicate copies a method only while it can still be chosen for that account, and an active purpose.
        val methodCopied = PaymentMethodRules.keptByDuplicate(methods.firstOrNull { it.id == source?.paymentMethodId }, source?.accountId)
        val purposeCopied = purposeRepository.observePurposes().first().any { it.id == source?.purposeId && it.active }
        applyLoaded { s ->
            val base = s.copy(loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol)
            val loaded = if (source == null) {
                val type = runCatching { TransactionType.valueOf(route.type) }.getOrDefault(TransactionType.EXPENSE)
                val opened = base.copy(type = type, accountId = defaultAccount, repeat = if (route.repeat) RepeatOption.MONTHLY else null)
                if (type == TransactionType.EXPENSE) opened.withStartChoice(startAccount, methods, keepAccount = route.repeat) else opened
            } else {
                val isDuplicate = route.id == 0L
                base.copy(
                    editingId = if (isDuplicate) 0 else source.id,
                    type = source.type,
                    amountText = Money.toEditableText(source.amount),
                    accountId = source.accountId,
                    toAccountId = source.toAccountId,
                    categoryId = source.categoryId,
                    isRefund = source.isRefund,
                    paymentMethodId = source.paymentMethodId.takeIf { !isDuplicate || methodCopied },
                    purposeId = source.purposeId.takeIf { !isDuplicate || purposeCopied },
                    accountPicked = !isDuplicate && source.paymentMethodId != null,
                    methodNotCopied = isDuplicate && source.paymentMethodId != null && !methodCopied,
                    purposeNotCopied = isDuplicate && source.purposeId != null && !purposeCopied,
                    date = if (isDuplicate) LocalDate.now() else source.occurredAt.toLocalDate(),
                    time = if (isDuplicate) LocalTime.now().truncatedTo(ChronoUnit.MINUTES) else source.occurredAt.toLocalTime(),
                    note = source.note,
                    payee = source.payee,
                    selectedFamilyMemberUids = sourceMemberUids - leftOut,
                    leftOutMemberUids = leftOut,
                    billId = if (isDuplicate) null else source.billId,
                    sourceRecurringId = if (isDuplicate) null else source.recurringId,
                    initiallyRefund = source.isRefund,
                    duplicateOfId = if (isDuplicate) source.id else 0,
                    storedDate = if (isDuplicate) null else source.occurredAt.toLocalDate(),
                    storedMemberUids = if (isDuplicate) emptySet() else sourceMemberUids,
                    storedLineCategories = if (isDuplicate) emptySet() else source.lines.mapTo(hashSetOf()) { it.categoryId },
                    storedLines = savedLinesOf(source.takeUnless { isDuplicate }),
                    lines = source.lines.map { line ->
                        EditLineState(
                            uid = if (isDuplicate) java.util.UUID.randomUUID().toString() else line.uid,
                            id = if (isDuplicate) 0 else line.id,
                            item = line.item,
                            amountText = LineQuantity.typedText(line.amount, line.quantityMilli, fmt.fractionDigits)
                                ?: Money.toEditableText(line.amount),
                            categoryId = line.categoryId,
                            quantityMilli = line.quantityMilli,
                            unit = line.unit,
                            systemAdded = line.systemAdded,
                            groupPicked = true,
                            link = line.link,
                            packMilli = line.packMilli,
                            packUnit = line.packUnit,
                        )
                    },
                )
            }
            loaded
        }
    }

    private fun savedLinesOf(entry: Transaction?): Map<String, SavedLine> =
        entry?.lines.orEmpty().associate { it.uid to SavedLine(it.item, it.categoryId, it.link, systemAdded = it.systemAdded) }

    /** Create expense on the shopping list. An untouched form is unchanged, so the baseline has the lines too. */
    private suspend fun loadFromList(fmt: MoneyFormatter, defaultAccount: Long?, tools: StockFormTools) {
        val prefill = try {
            tools.shopping.forExpense(route.listUids.toSet())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            userMessages.show("Could not load the shopping list")
            null
        }
        val methods = ownMethods()
        val startAccount = ownAccount(defaultAccount)
        applyLoaded { s ->
            s.copy(
                loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                type = TransactionType.EXPENSE, accountId = defaultAccount,
                lines = prefill?.lines.orEmpty().map { it.toEditLine(java.util.UUID.randomUUID().toString()) },
            ).withStartChoice(startAccount, methods, keepAccount = false)
        }
        prefill?.missingText()?.let(userMessages::show)
    }

    private suspend fun ownMethods(): List<PaymentMethod> = methodRepository.observeMethods().first()

    private suspend fun ownAccount(id: Long?): Account? = accounts.observeAccounts().first().firstOrNull { it.id == id }

    /** What the saved expense has: it may stay, and is shown even when it belongs to the shared space. */
    private suspend fun keepChoiceOf(entry: Transaction) {
        val expense = entry.type == TransactionType.EXPENSE
        keptChoice.value = entry.paymentMethodId?.let { methodRepository.forEntry(it) } to entry.purposeId?.let { purposeRepository.forEntry(it) }
        _state.update {
            it.copy(
                storedPair = if (expense) StoredPair(entry.paymentMethodId, entry.accountId) else null,
                storedPurposeId = entry.purposeId.takeIf { expense },
            )
        }
    }

    /** Clears a method or purpose that was deleted while the draft waited. A new expense then asks for a method again. */
    private suspend fun withoutGoneChoices(d: EditFormDraft): EditFormDraft {
        val methodGone = d.paymentMethodId != null && methodRepository.forEntry(d.paymentMethodId) == null
        val purposeGone = d.purposeId != null && purposeRepository.forEntry(d.purposeId) == null
        return d.copy(
            paymentMethodId = d.paymentMethodId.takeIf { !methodGone },
            purposeId = d.purposeId.takeIf { !purposeGone },
            methodRequired = d.methodRequired || (methodGone && d.editingId == 0L),
        )
    }

    private fun keepAccountsOf(entry: Transaction) {
        keptAccountIds.value = setOfNotNull(entry.accountId, entry.toAccountId)
    }

    /** The first date a rule edit can change: the due date of the edit boundary (D3.4), never below the latest version. */
    private fun openedDueOf(f: RuleFacts): LocalDateTime {
        val boundary = maxOf(EditBoundary.editBoundary(f, todayProvider.today.value), f.versions.last().effectiveFrom)
        return CycleSchedule.dueAt(f, boundary)
    }

    /** Raise (row 236): prefilled from the cycle's version and the rule's active people; date rule Q5. */
    private suspend fun loadRaise(fmt: MoneyFormatter) {
        val today = todayProvider.today.value
        val details = recurring.cycleDetails(route.raiseRuleId, route.raiseCycle, today).first()
        if (details == null) {
            _state.update { it.copy(loading = false, notFound = true) }
            return
        }
        val v = details.version
        val all = accounts.observeAccounts().first()
        val cats = categories.observeCategories().first()
        val activePeople = expenseFamily.observeActivePeople().first().mapTo(hashSetOf()) { it.uid }
        // Q5: the due date when it is today or past and its month is open, otherwise today (D3.11).
        val onDue = !details.dueMonthClosed && !details.due.isAfter(today)
        val date = if (onDue) details.due else today
        val time = if (onDue) CycleSchedule.dueAt(details.rule, route.raiseCycle).toLocalTime()
        else LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        // A repayment to a credit card opens Record payment with the rule's source account (D2.7).
        val card = if (v.type == TransactionType.TRANSFER) {
            v.toAccountId?.let { id -> all.firstOrNull { it.id == id && it.type == AccountType.CREDIT_CARD && !it.archived } }
        } else null
        val source: Long? = if (card != null) {
            listOf(v.accountId, card.card?.defaultPaymentAccountId)
                .firstOrNull { qualifiesAsSource(all, it, keptId = v.accountId) }
        } else v.accountId
        val caption = "${ruleLabel(v, cats)} · Due ${details.due.format(DateFormats.dayHeader)} · " +
            RepeatOption.label(v.frequency, v.interval)
        // Only a Variable payment into a card is suggested again; a Fixed one keeps its amount.
        val paymentType = if (card != null && v.amountMode == AmountMode.VARIABLE) v.cardPaymentType ?: CardPaymentType.STATEMENT_DUE else null
        val statement = statementOf(card?.id)
        raiseEstimate = v.amount
        applyLoaded {
            it.copy(
                loading = false, fractionDigits = fmt.fractionDigits, currencySymbol = fmt.symbol,
                type = v.type, amountText = if (paymentType != null) "" else v.amount?.let { a -> Money.toEditableText(a) }.orEmpty(),
                accountId = source, toAccountId = v.toAccountId, categoryId = v.categoryId, isRefund = v.isRefund,
                initiallyRefund = v.isRefund, date = date, time = time, note = v.note, payee = v.payee,
                selectedFamilyMemberUids = if (v.type == TransactionType.EXPENSE) {
                    details.rule.memberUids.filterTo(linkedSetOf()) { uid -> uid in activePeople }
                } else emptySet(),
                cardPaymentFor = card?.id, raiseRuleId = route.raiseRuleId, raiseCycle = route.raiseCycle,
                raiseCaption = caption, raiseDueMonthClosed = details.dueMonthClosed, raiseSourceId = v.accountId,
                cardStatement = statement, paymentType = paymentType,
            ).withSuggestion(previous = null)
        }
    }

    suspend fun historyUid(): String? =
        _state.value.editingId.takeIf { it > 0 }?.let { transactions.uid(it) }

    fun setType(t: TransactionType) = mutate { s ->
        if (s.typeLocked) return@mutate s
        val kind = if (t == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val keepCategory = t != TransactionType.TRANSFER && s.category?.kind == kind
        val accountId = if (t != TransactionType.TRANSFER && s.account?.type == AccountType.INVESTMENT) {
            // The default account or none: never just the first one, which could be a gift or reloadable card.
            s.allAccounts.firstOrNull {
                it.id == defaultAccountId && !it.archived && it.type != AccountType.INVESTMENT && !it.type.isStoredValueCard
            }?.id
        } else {
            s.accountId
        }
        s.copy(
            type = t,
            accountId = accountId,
            categoryId = if (keepCategory) s.categoryId else null,
            isRefund = t == TransactionType.EXPENSE && s.isRefund,
            toAccountId = if (t == TransactionType.TRANSFER) s.toAccountId else null,
            selectedFamilyMemberUids = if (t == TransactionType.TRANSFER) emptySet() else s.selectedFamilyMemberUids,
            leftOutMemberUids = if (t == TransactionType.TRANSFER) emptySet() else s.leftOutMemberUids,
            errors = emptyMap(),
            generalError = null,
        ).afterTypeChange(s.type, defaultAccountId).withPaymentTypeFor(storedPaymentType())
    }

    fun setAmount(text: String) = mutateTyped {
        if (it.monthLocked || it.billLocked) return@mutateTyped it
        it.copy(amountText = text.take(AmountExpression.MAX_LENGTH), errors = it.errors - TxField.AMOUNT)
    }

    /** Called when the amount field is left: a typed sum is replaced by its result. */
    fun commitAmount() = mutate { s -> s.commitAmountToLine() }

    /** The account alone: income, transfers, card payments and repeating entries. */
    fun setAccount(id: Long) = mutate {
        val next = it.copy(accountId = id, errors = it.errors - TxField.ACCOUNT - TxField.TO_ACCOUNT)
        // The method belongs to the account: Repeat switched off again starts with one of the new account.
        if (it.type != TransactionType.EXPENSE || it.isRule || id == it.accountId) next
        else next.withStartChoice(next.account, next.paymentMethods, keepAccount = true)
    }

    /** One tap in the Account list of an expense: the account, and its method or none. */
    fun pickAccount(accountId: Long, methodId: Long?) = mutate {
        it.copy(
            accountId = accountId, paymentMethodId = methodId, accountPicked = true, methodRequired = false,
            methodNotCopied = false, errors = it.errors - TxField.ACCOUNT,
        )
    }

    fun setPurpose(id: Long?) = mutate { it.copy(purposeId = id, purposeNotCopied = false, errors = it.errors - TxField.PURPOSE) }

    /** Saves a new purpose at once and picks it; a name that exists picks that purpose. */
    fun createPurpose(name: String) = changePurpose {
        // The space the name was typed in, not the one selected by the time of writing.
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
                if (id != null) setPurpose(id) else userMessages.show(SENT_FOR_APPROVAL)
            } catch (e: IntegrityException) {
                _state.update { it.copy(errors = it.errors + (TxField.PURPOSE to e.message.orEmpty())) }
            } finally {
                _state.update { it.copy(changingPurpose = false) }
            }
        }
    }
    fun setToAccount(id: Long) = mutate {
        it.copy(toAccountId = id, errors = it.errors - TxField.TO_ACCOUNT).withPaymentTypeFor(storedPaymentType())
    }
    fun setCategory(id: Long) {
        mutate { it.copy(categoryId = id, errors = it.errors - TxField.CATEGORY) }
        setCategoryQuery("")
    }

    /** Text of the category panel's search field; kept across process death, cleared when the panel closes. */
    fun setCategoryQuery(text: String) {
        val q = text.take(MAX_CATEGORY_QUERY)
        savedStateHandle[CATEGORY_QUERY_KEY] = q
        _state.update { it.copy(categoryQuery = q) }
    }
    fun setRefund(r: Boolean) = mutate {
        // An expense made from a bill can't become a refund (an old one that already is can be switched off).
        if (r && it.billId != null && !it.initiallyRefund) it
        // Item lines first: turning Refund on would hide them and Save would delete them.
        else if (r && it.refundBlockedByLines) it
        else if (r == it.isRefund) it
        else it.copy(isRefund = r, amountMode = if (r) AmountMode.FIXED else it.amountMode, errors = it.errors - TxField.ACCOUNT)
            .afterRefundChange()
    }
    fun setDate(d: LocalDate) = mutate { it.copy(date = d, generalError = null, scheduleError = null) }
    fun setTime(t: LocalTime) = mutate { it.copy(time = t, scheduleError = null) }
    fun setNote(n: String) = mutateTyped { it.copy(note = n.take(500)) }
    fun setOptionalExpanded(expanded: Boolean) = mutate { it.copy(optionalExpanded = expanded) }
    fun setPayee(p: String) = mutateTyped {
        val payee = p.take(100)
        it.copy(payee = payee, payeeSuggestions = suggestPayees(allPayees, payee))
    }
    fun toggleFamilyMember(uid: String) = mutate { state ->
        val selected = if (uid in state.selectedFamilyMemberUids) {
            state.selectedFamilyMemberUids - uid
        } else {
            state.selectedFamilyMemberUids + uid
        }
        state.copy(
            selectedFamilyMemberUids = selected,
            leftOutMemberUids = if (selected.isEmpty()) emptySet() else state.leftOutMemberUids,
        )
    }

    /**
     * A picked tag is cleared; any other tag replaces the picked active people with exactly its own. A share
     * already kept for a removed member stays.
     */
    fun toggleFamilyTag(tagUid: String) = mutate { state ->
        val members = state.activeTagMembers(tagUid)
        if (members.isEmpty()) return@mutate state
        if (state.isTagPicked(tagUid)) {
            return@mutate state.copy(
                selectedFamilyMemberUids = state.selectedFamilyMemberUids - members,
                leftOutMemberUids = emptySet(),
            )
        }
        val active = state.familyPeople.mapTo(hashSetOf()) { it.uid }
        val kept = state.selectedFamilyMemberUids - active
        // All is not a list of people, so it leaves nobody out.
        val leftOut = state.familyTagLinks.filter { it.tagUid == tagUid }.map { it.personUid }
            .filterTo(linkedSetOf()) { it !in active && it !in kept }
        state.copy(selectedFamilyMemberUids = kept + members, leftOutMemberUids = leftOut)
    }
    fun setRepeat(r: RepeatOption?) = mutate { s ->
        if (s.isRule && r == null) s
        // Item lines first: turning Repeat on would hide them and Save would delete them.
        else if (r != null && s.repeatBlockedByLines) s
        else {
            // An expense that starts to repeat needs an account; its method is asked for only if Repeat goes off again.
            val based = if (r == null || s.repeat != null || s.accountId != null) s
            else s.withDefaultAccount(defaultAccountId).let { it.withStartChoice(it.account, it.paymentMethods, keepAccount = true) }
            val changed = based.copy(repeat = r, customSchedule = null, scheduleError = null).withPaymentTypeFor(storedPaymentType())
            val facts = ruleFacts
            // A rule's new schedule starts at the first date on or after the edit boundary (Q9).
            if (s.isRule && r != null && facts != null) {
                val due = EditBoundary.proposedFirstDue(facts, r.frequency, r.interval, todayProvider.today.value)
                changed.copy(date = due.toLocalDate(), time = due.toLocalTime())
            } else changed
        }
    }

    /** Fixed / Variable. A refund stays Fixed (a refund can't have a variable amount). */
    fun setAmountMode(mode: AmountMode) = mutate {
        if (mode == AmountMode.VARIABLE && it.isRefund) it
        else it.copy(amountMode = mode, generalError = null).withPaymentTypeFor(storedPaymentType())
    }

    /** When due: Ask me first / Automatically add. */
    fun setExecutionMode(mode: ExecutionMode) = mutate { it.copy(executionMode = mode, generalError = null) }

    /** Bill date: days before the due date, or null for none. */
    fun setBillOffsetDays(days: Int?) = mutate { it.copy(billOffsetDays = days?.coerceIn(0, it.billOffsetMax), generalError = null) }

    /** Remind me: one of [REMINDER_CHOICES], or null for off. */
    fun setReminderDays(days: Int?) {
        if (days in REMINDER_CHOICES) mutate { it.copy(reminderDays = days, generalError = null) }
    }

    /** The phone's notification setting may have changed while another screen was in front. */
    fun readNotifications() = _state.update { it.copy(notificationsOn = reminders.notificationsOn()) }

    /** Statement due or Full outstanding; on a payment it also fills the suggested amount. */
    fun setPaymentType(type: CardPaymentType) {
        if (_state.value.paymentType == null) return
        val previous = savedStateHandle.get<String>(LAST_SUGGESTION_KEY)
        mutate { it.copy(paymentType = type).withSuggestion(previous) }
        rememberSuggestion()
    }

    // Item lines

    /** Add items: the amount becomes the total and the form gets its first line. */
    fun addItems() = mutate { s ->
        if (!s.linesAllowed || s.lines.isNotEmpty() || s.monthLocked) return@mutate s
        val r = s.amountResult
        val amountText = if (r is ExpressionResult.Valid && r.wasExpression) Money.toEditableText(r.minor) else s.amountText
        val typed = s.categoryId?.takeIf { id -> s.lineCategories.any { it.id == id } }
        val line = EditLineState(uid = java.util.UUID.randomUUID().toString(), categoryId = typed, groupPicked = typed != null)
        s.copy(
            amountText = amountText, categoryId = null, lines = listOf(line), pendingFocusUid = line.uid,
            errors = s.errors - TxField.AMOUNT - TxField.CATEGORY,
        )
    }

    fun onLineFocusHandled() = _state.update { it.copy(pendingFocusUid = null) }

    fun addLine() = mutate { current ->
        // Adding a line commits the amounts typed so far (a `5*30` sets its quantity).
        val s = current.lines.fold(current) { acc, line -> acc.commitLine(line.uid) }
        if (s.lines.size >= TransactionRepository.MAX_LINES) return@mutate s
        val inherited = s.lines.lastOrNull()?.categoryId?.takeIf { id -> s.lineCategories.any { it.id == id } }
        s.copy(lines = s.lines + EditLineState(uid = java.util.UUID.randomUUID().toString(), categoryId = inherited))
    }

    /** Removing the last line goes back to one Amount and one Group: the total stays. */
    fun removeLine(uid: String) = mutate { s ->
        val line = s.lines.firstOrNull { it.uid == uid } ?: return@mutate s
        val rest = s.lines - line
        val errors = s.lineErrors - uid
        if (rest.isNotEmpty()) return@mutate s.copy(lines = rest, lineErrors = errors)
        val group = line.categoryId?.takeIf { id -> s.lineCategories.any { it.id == id } }
        s.copy(lines = emptyList(), lineErrors = emptyMap(), categoryId = group)
    }

    private fun changeLine(uid: String, typed: Boolean = false, transform: (EditFormState, EditLineState) -> EditLineState) {
        val change: (EditFormState) -> EditFormState = { s ->
            // Read-only lines (closed month, or fields that come from a bill) ignore input.
            if (s.monthLocked || s.billLocked) {
                s
            } else {
                s.copy(
                    lines = s.lines.map { if (it.uid == uid) transform(s, it) else it },
                    lineErrors = s.lineErrors - uid,
                )
            }
        }
        if (typed) mutateTyped(change) else mutate(change)
    }

    fun setLineItem(uid: String, text: String) = changeLine(uid, typed = true) { s, line ->
        val item = text.take(TransactionRepository.MAX_LINE_ITEM)
        // A group the user has not picked follows the item name (the same suggestions bill review starts from).
        val suggested = if (line.groupPicked) null else CategorySuggester.suggest(item, emptyMap(), s.allCategories)
        line.copy(item = item, categoryId = suggested ?: line.categoryId).withoutStaleLink(line)
    }

    fun setLineAmount(uid: String, text: String) = changeLine(uid, typed = true) { _, line ->
        line.copy(amountText = text.take(AmountExpression.MAX_LENGTH), typedText = null)
    }

    /**
     * Called when a line's amount field is left: a typed `q × r` sets the quantity, any other sum is
     * replaced by its result and the line keeps its quantity.
     */
    fun commitLineAmount(uid: String) = mutate { s -> s.commitLine(uid) }

    /** Called when a line's amount field gets focus: a field that shows the result of a typed `5*30` shows the typed text again. */
    fun onLineAmountFocus(uid: String) = mutate { s ->
        s.copy(
            lines = s.lines.map { line ->
                val typed = line.typedText
                val same = typed != null && LineQuantity.parse(typed, s.fractionDigits)?.amount == s.lineAmount(line)
                if (line.uid == uid && typed != null && same) line.copy(amountText = typed) else line
            },
        )
    }

    /** Done on the item sheet: the line gets the sheet's amount, quantity and unit (the typed text is dropped). */
    fun applyItemSheet(uid: String, result: com.homebudget.app.ui.common.ItemSheetResult) = changeLine(uid) { _, line ->
        line.copy(amountText = result.amountText, quantityMilli = result.quantityMilli, unit = result.unit, typedText = null)
    }

    fun setLineCategory(uid: String, id: Long) {
        changeLine(uid) { _, line -> line.copy(categoryId = id, groupPicked = true).withoutStaleLink(line) }
        setCategoryQuery("")
    }

    // The item sheet's Stock part: a choice goes to the line at once, not with Done.

    private fun setLineLink(uid: String, link: StockLink) = changeLine(uid) { _, line -> line.copy(link = link) }

    fun addLineToStock(uid: String) = lineStock?.addToStock(uid) ?: Unit
    fun chooseStockItem(uid: String, itemUid: String) = lineStock?.choose(uid, itemUid) ?: Unit
    fun notAStockItem(uid: String) = lineStock?.notStock(uid) ?: Unit
    fun loadStockChoices() = lineStock?.loadChoices() ?: Unit
    fun onItemSheetClosed() = lineStock?.sheetClosed() ?: Unit

    /** Add stock item made the item: the line that asked for it gets it, after a restored form has loaded. */
    fun onStockItemAdded(itemUid: String) {
        viewModelScope.launch {
            _state.first { !it.loading }
            lineStock?.itemAdded(itemUid)
        }
    }

    fun takeBoughtItemsOff() = takeOff?.yes() ?: Unit
    fun keepListAsItIs() = takeOff?.no() ?: Unit

    /** A link the user didn't pick belongs to the old name and group. */
    private fun EditLineState.withoutStaleLink(before: EditLineState): EditLineState {
        val changed = item.trim() != before.item.trim() || categoryId != before.categoryId
        return if (changed && !link.picked) copy(link = StockLink(null, false)) else this
    }

    // Confirmations on Save

    private fun setDialog(dialog: SaveDialog?) {
        if (dialog == null) savedStateHandle.remove<String>(SAVE_DIALOG_KEY) else savedStateHandle[SAVE_DIALOG_KEY] = dialog.name
        _state.update { it.copy(pendingDialog = dialog) }
    }

    /** Cancel on any confirmation: nothing changes. */
    fun dismissDialog() {
        setDialog(null)
        _state.update { it.copy(ruleConfirmText = null, repeatedPayment = null) }
        refreshStatement()
    }

    private fun appendMissedItem(): Boolean {
        val s = _state.value
        val offer = s.missedItemCheck() as? MissedItemResult.Short ?: return false
        val group = offer.categoryId ?: return false
        if (s.lines.size >= TransactionRepository.MAX_LINES) return false
        val line = EditLineState(
            uid = java.util.UUID.randomUUID().toString(), item = MISSED_ITEM_TEXT, amountText = Money.toEditableText(offer.difference),
            categoryId = group, systemAdded = true, groupPicked = true,
        )
        mutate { it.copy(lines = it.lines + line) }
        return true
    }

    /** "Add and Save" on the Missed item dialog. */
    fun addMissedItemAndSave() {
        setDialog(null)
        if (appendMissedItem()) attemptSave(skipDuplicateAsk = false)
    }

    /** "Add" on the Missed item dialog: the line is added, the form stays open. */
    fun addMissedItem() {
        setDialog(null)
        appendMissedItem()
    }

    /** "Use the lines' total": the total becomes the lines' sum, then Save goes on. */
    fun useLinesTotal() {
        setDialog(null)
        val s = _state.value
        val sum = s.linesSum
        if (s.missedItemCheck() !is MissedItemResult.Over || sum > Money.MAX_AMOUNT) return
        mutate { it.copy(amountText = Money.toEditableText(sum), errors = it.errors - TxField.AMOUNT) }
        attemptSave(skipDuplicateAsk = false)
    }

    /** "Duplicate" on the Duplicate confirmation. */
    fun confirmDuplicate() {
        setDialog(null)
        attemptSave(skipDuplicateAsk = true)
        refreshStatement() // Figures that waited, when nothing is being saved.
    }

    /** "Save anyway" on the repeated payment question. */
    fun confirmRepeatedPayment() {
        // Not dismissDialog(): new figures must not change the amount that was just confirmed.
        setDialog(null)
        _state.update { it.copy(repeatedPayment = null) }
        attemptSave(skipDuplicateAsk = true, skipRepeatedPaymentAsk = true)
        refreshStatement() // Figures that waited, when nothing is being saved.
    }

    fun save() = attemptSave(skipDuplicateAsk = false)

    private fun attemptSave(
        skipDuplicateAsk: Boolean,
        skipRuleConfirm: Boolean = false,
        skipRepeatedPaymentAsk: Boolean = false,
    ) {
        if (_state.value.saving || _state.value.loading || _state.value.changingPurpose) return
        // Save commits what was typed: a `5*30` in a line sets its quantity, in the Amount of an expense without lines it makes one line.
        mutate { current ->
            val withLines = current.commitAmountToLine()
            withLines.lines.fold(withLines) { acc, line -> acc.commitLine(line.uid) }
        }
        var s = _state.value
        if (s.autoNeedsFixed) {
            _state.update { it.copy(generalError = AUTO_NEEDS_FIXED) }
            return
        }
        if (s.isCardPayment && s.paymentSources.none { it.id == s.accountId }) {
            _state.update { it.copy(errors = mapOf(TxField.ACCOUNT to "Choose the account you pay from")) }
            return
        }
        if (s.type == TransactionType.EXPENSE && s.isRefund && s.billId != null && !s.initiallyRefund) {
            _state.update { it.copy(generalError = "An expense from a bill can't be a refund") }
            return
        }
        when (val amount = s.amountResult) {
            is ExpressionResult.Valid -> {
                val text = Money.toEditableText(amount.minor)
                if (text != s.amountText) {
                    s = s.copy(amountText = text)
                    mutate { it.copy(amountText = text) }
                }
            }
            ExpressionResult.Empty -> Unit
            else -> {
                val message = amountWarning(amount, s.fractionDigits) ?: return
                // Show every field's problem at once, with the sum's own message for the amount.
                val others = (TransactionValidator.validate(TransactionDraft(s.type, s.amountText, s.account, s.toAccount, s.category), s.fractionDigits)
                    as? ValidationResult.Invalid)?.errors?.filter { !s.showLines || it.field != TxField.CATEGORY }
                    ?.associate { e -> e.field to e.message }.orEmpty()
                _state.update { it.copy(optionalExpanded = it.optionalExpanded || TxField.PURPOSE in s.choiceErrors(), errors = s.choiceErrors() + others + (TxField.AMOUNT to message), lineErrors = if (s.showLines) s.lineProblems() else emptyMap()) }
                return
            }
        }
        val draft = TransactionDraft(s.type, s.amountText, s.account, s.toAccount, s.category)
        val validation = TransactionValidator.validate(draft, s.fractionDigits)
        // A Variable amount's estimate is optional: blank is fine, a typed one is checked like any amount.
        val estimateOnly = s.estimateMode && s.amountText.isBlank()
        // With item lines the lines carry the groups, so the expense's own group is not demanded.
        val fieldErrors = (validation as? ValidationResult.Invalid)?.errors.orEmpty()
            .filter { !s.showLines || it.field != TxField.CATEGORY }
            .filter { !(estimateOnly && it.field == TxField.AMOUNT) }
        val lineProblems = if (s.showLines) s.lineProblems() else emptyMap()
        val choiceErrors = s.choiceErrors()
        if (fieldErrors.isNotEmpty() || lineProblems.isNotEmpty() || choiceErrors.isNotEmpty()) {
            _state.update {
                it.copy(
                    errors = choiceErrors + fieldErrors.associate { e -> e.field to e.message }, lineErrors = lineProblems,
                    // The Purpose field must be visible to show its problem.
                    optionalExpanded = it.optionalExpanded || TxField.PURPOSE in choiceErrors,
                )
            }
            return
        }
        val amountMinor: Long? = if (estimateOnly) null
        else (validation as? ValidationResult.Valid)?.amountMinor ?: (s.amountResult as ExpressionResult.Valid).minor
        if (s.showRuleFields && s.type != TransactionType.INCOME) {
            val days = s.billOffsetDays
            if (days != null && days !in 0..s.billOffsetMax) {
                _state.update { it.copy(generalError = "The bill date must be 0 to ${s.billOffsetMax} days before the due date.") }
                return
            }
        }
        // Edit confirmation (Q10) and the Next date error (E5), asked before anything is written.
        val facts = ruleFacts
        if (s.isRule && facts != null && !skipRuleConfirm) {
            val edit = buildRuleEdit(s, facts, amountMinor)
            when (val plan = EditBoundary.editPlan(facts, edit, todayProvider.today.value)) {
                is EditPlan.Refused -> {
                    _state.update { it.copy(scheduleError = "Pick a date after ${plan.pickAfter.format(DateFormats.dayHeader)}.", errors = emptyMap(), lineErrors = emptyMap()) }
                    return
                }
                is EditPlan.NewVersion -> {
                    val text = ruleConfirmText(facts, plan, edit)
                    // The text first: a dialog without its text would close itself.
                    _state.update { it.copy(ruleConfirmText = text) }
                    setDialog(SaveDialog.RULE_CHANGES)
                    return
                }
                else -> Unit
            }
        }
        // Refused before any question: an answer such as "Add and Save" would change a form that can't be saved.
        // An answer for an earlier date is ignored here; the database is asked again before saving.
        if (!s.isRule && s.dateMonthClosed && s.dateMonthCheckedFor == YearMonth.from(s.date)) {
            _state.update { it.copy(generalError = closedDateMessage(s.date), errors = emptyMap(), lineErrors = emptyMap()) }
            return
        }
        if (s.showLines) {
            when (val check = s.missedItemCheck()) {
                is MissedItemResult.Short -> { setDialog(SaveDialog.MISSED_ITEM); return }
                is MissedItemResult.Over -> {
                    if (s.linesSum > Money.MAX_AMOUNT) {
                        _state.update { it.copy(errors = it.errors + (TxField.AMOUNT to "Amount is too large"), lineErrors = emptyMap()) }
                    } else {
                        setDialog(SaveDialog.MISSED_ITEM)
                    }
                    return
                }
                else -> check
            }
        }
        // A copied card payment is asked about below, so one save asks at most one of the two questions.
        if (!skipDuplicateAsk && !s.asksRepeatedPayment && isUnchangedDuplicate(s)) {
            setDialog(SaveDialog.DUPLICATE)
            return
        }
        // Saving stays true after a success until the screen closes (a second tap can't save twice); only a failure resets it.
        _state.update { it.copy(saving = true, generalError = null, errors = emptyMap(), lineErrors = emptyMap(), scheduleError = null) }
        viewModelScope.launch {
            var finished = false
            try {
                // Asked of the database: the form's flag may not have caught up with a date just picked.
                if (!s.isRule && monthLocks.isClosed(YearMonth.from(s.date))) {
                    _state.update { it.copy(generalError = closedDateMessage(s.date)) }
                    return@launch
                }
                if (s.asksRepeatedPayment) {
                    val earlier = if (skipRepeatedPaymentAsk) null else repeatedPaymentOf(s, amountMinor!!)
                    if (earlier != null) {
                        // The details first: a dialog without them would close itself.
                        _state.update { it.copy(repeatedPayment = earlier) }
                        setDialog(SaveDialog.REPEATED_PAYMENT)
                        return@launch
                    }
                    if (!skipDuplicateAsk && isUnchangedDuplicate(s)) {
                        setDialog(SaveDialog.DUPLICATE)
                        return@launch
                    }
                }
                val message = when {
                    s.isRule -> reminders.changingRules { saveRuleEdit(s, facts, amountMinor) }
                    s.repeat != null && s.canRepeat -> reminders.changingRules { saveNewRule(s, amountMinor) }
                    s.isRaise -> saveRaised(s, amountMinor!!)
                    else -> saveEntry(s, amountMinor!!) ?: return@launch
                }
                userMessages.show(message)
                _done.send(Unit)
                finished = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: IntegrityException) {
                _state.update { it.copy(generalError = e.message) }
            } catch (e: Exception) {
                // A storage error: the form stays. Nothing is logged, the message could carry what was typed.
                _state.update { it.copy(generalError = SAVE_FAILED) }
            } finally {
                if (!finished) {
                    _state.update { it.copy(saving = false) }
                    refreshStatement()
                }
            }
        }
    }

    private suspend fun repeatedPaymentOf(s: EditFormState, amount: Long): RepeatedPayment? {
        val at = transactions.recentCardPayment(s.accountId!!, s.toAccountId!!, amount, LocalDateTime.of(s.date, s.time)) ?: return null
        return RepeatedPayment(amount, s.account?.name.orEmpty(), s.toAccount?.name.orEmpty(), at)
    }

    private fun repeatFrequency(s: EditFormState) = s.customSchedule?.frequency ?: s.repeat!!.frequency
    private fun repeatInterval(s: EditFormState) = s.customSchedule?.interval ?: s.repeat!!.interval

    /** The rule editor's diff: only fields whose value differs from the latest version it opened (row 221 cause). */
    private fun buildRuleEdit(s: EditFormState, facts: RuleFacts, amount: Long?): RuleEdit {
        val latest = facts.versions.last()
        val transfer = s.type == TransactionType.TRANSFER
        val newTo = if (transfer) s.toAccountId else null
        val newCategory = if (transfer) null else s.categoryId
        val newRefund = s.type == TransactionType.EXPENSE && s.isRefund
        val newBill = if (s.type == TransactionType.INCOME) null else s.billOffsetDays
        val frequency = repeatFrequency(s)
        val interval = repeatInterval(s)
        val firstDue = LocalDateTime.of(s.date, s.time)
        val scheduleChanged = frequency != latest.frequency || interval != latest.interval || firstDue != openedFirstDue
        val people = if (s.type == TransactionType.EXPENSE) s.selectedFamilyMemberUids else emptySet()
        // A rule saved without a type reads as Statement due, so keeping that choice is not a change.
        val shownPaymentType = latest.cardPaymentType ?: CardPaymentType.STATEMENT_DUE
        return RuleEdit(
            type = s.type.takeIf { it != latest.type },
            amountMode = s.amountMode.takeIf { it != latest.amountMode },
            amount = Change(amount).takeIf { amount != latest.amount },
            accountId = s.accountId?.takeIf { it != latest.accountId },
            toAccountId = Change(newTo).takeIf { newTo != latest.toAccountId },
            categoryId = Change(newCategory).takeIf { newCategory != latest.categoryId },
            isRefund = newRefund.takeIf { it != latest.isRefund },
            payee = s.payee.trim().takeIf { it != latest.payee },
            note = s.note.trim().takeIf { it != latest.note },
            billOffsetDays = Change(newBill).takeIf { newBill != latest.billOffsetDays },
            schedule = if (scheduleChanged) ScheduleChange(firstDue, frequency, interval) else null,
            memberUids = people.takeIf { it != facts.memberUids },
            cardPaymentType = s.paymentType?.takeIf { it != shownPaymentType }?.let { Change(it) },
            reminderDays = Change(s.reminderDays).takeIf { s.reminderDays != latest.reminderDays },
        )
    }

    private fun amountPhrase(mode: AmountMode, amount: Long?): String = when {
        mode == AmountMode.FIXED && amount != null -> moneyFormatter.format(amount)
        amount != null -> "a variable amount (estimate ${moneyFormatter.format(amount)})"
        else -> "a variable amount"
    }

    /** "From Tue, 5 Jan 2027: ₹16,000.00. Earlier dates keep ₹15,000.00, including Sat, 5 Dec 2026 (still open)." (Q10). */
    private fun ruleConfirmText(facts: RuleFacts, plan: EditPlan.NewVersion, edit: RuleEdit): String {
        val latest = facts.versions.last()
        val amountChanged = edit.amount != null || edit.amountMode != null
        val from = plan.boundaryDue.format(DateFormats.dayHeader)
        val first = if (amountChanged) "From $from: ${amountPhrase(plan.version.amountMode, plan.version.amount)}."
        else "These changes apply from $from."
        val keeps = if (amountChanged) amountPhrase(latest.amountMode, latest.amount) else "their current details"
        val open = plan.openBefore.map { CycleSchedule.due(facts, it).format(DateFormats.dayHeader) }
        val including = if (open.isEmpty()) "" else ", including " + open.joinToString(", ") + " (still open)"
        return "$first Earlier dates keep $keeps$including."
    }

    private suspend fun saveRuleEdit(s: EditFormState, facts: RuleFacts?, amount: Long?): String {
        val current = facts ?: throw IntegrityException("This repeating transaction no longer exists.")
        val today = todayProvider.today.value
        // One write: a refused When due choice saves nothing of the edit.
        recurring.editRule(s.recurringId, buildRuleEdit(s, current, amount), today, mode = s.whenDue.takeIf { it != openedMode })
        return "Repeating transaction updated"
    }

    private suspend fun saveNewRule(s: EditFormState, amount: Long?): String {
        val id = recurring.saveRule(
            RuleDraft(
                type = s.type,
                amountMode = s.amountMode,
                amount = amount,
                accountId = s.accountId!!,
                toAccountId = if (s.type == TransactionType.TRANSFER) s.toAccountId else null,
                categoryId = if (s.type == TransactionType.TRANSFER) null else s.categoryId,
                isRefund = s.type == TransactionType.EXPENSE && s.isRefund,
                payee = s.payee,
                note = s.note,
                frequency = repeatFrequency(s),
                interval = repeatInterval(s),
                firstDue = LocalDateTime.of(s.date, s.time),
                billOffsetDays = if (s.type == TransactionType.INCOME) null else s.billOffsetDays,
                mode = s.whenDue,
                memberUids = if (s.type == TransactionType.EXPENSE) s.selectedFamilyMemberUids else emptySet(),
                cardPaymentType = s.paymentType,
                reminderDays = s.reminderDays,
            ),
        )
        if (id == 0L) return "Sent to the Family Admin for approval."
        return "Saved · ${(s.repeatLabel ?: s.repeat!!.label).lowercase()} · next on ${s.date.format(DateFormats.date)}"
    }

    private fun transactionOf(s: EditFormState, amount: Long) = Transaction(
        id = s.editingId,
        type = s.type,
        amount = amount,
        accountId = s.accountId!!,
        toAccountId = if (s.type == TransactionType.TRANSFER) s.toAccountId else null,
        categoryId = if (s.showLines || s.type == TransactionType.TRANSFER) null else s.categoryId,
        isRefund = s.type == TransactionType.EXPENSE && s.isRefund,
        occurredAt = LocalDateTime.of(s.date, s.time),
        note = s.note,
        payee = s.payee,
        billId = s.billId,
        recurringId = s.sourceRecurringId,
        paymentMethodId = s.paymentMethodId.takeIf { s.type == TransactionType.EXPENSE },
        purposeId = s.purposeId.takeIf { s.type == TransactionType.EXPENSE },
        lines = if (s.showLines) s.lines.map { line ->
            ExpenseLine(
                id = line.id, uid = line.uid, item = line.item.trim(), categoryId = line.categoryId!!,
                amount = s.lineAmount(line)!!, quantityMilli = line.quantityMilli, unit = line.unit,
                systemAdded = line.systemAdded, link = line.link, packMilli = line.packMilli, packUnit = line.packUnit,
            )
        } else emptyList(),
    )

    private fun membersOf(s: EditFormState): Set<String> =
        if (s.type == TransactionType.TRANSFER) emptySet() else s.selectedFamilyMemberUids

    /** The message to leave with; null when nothing was written and the form stays. */
    private suspend fun saveEntry(s: EditFormState, amount: Long): String? {
        val listUids = if (s.showLines) {
            s.lines.mapNotNull { line -> line.listUid?.let { line.uid to it } }.toMap()
        } else {
            emptyMap()
        }
        val result = transactions.savePurchase(
            transactionOf(s, amount),
            memberUids = membersOf(s),
            cardPayment = s.isCardPayment,
            purchase = PurchaseContext(s.newUid, listUids),
        )
        return when (result) {
            is PurchaseSaveResult.Saved -> if (s.isEdit) {
                "Transaction updated"
            } else {
                val taken = takeOff?.ask(result.offer)
                expenseSavedText(result.list, taken) ?: "Transaction saved"
            }
            PurchaseSaveResult.AlreadySaved -> ALREADY_SAVED
            is PurchaseSaveResult.SavedDifferently -> {
                _state.update { it.copy(savedDifferentlyId = result.id) }
                null
            }
        }
    }

    /** "Keep editing" (or leaving for the saved expense) on the saved-differently question. */
    fun dismissSavedDifferently() = _state.update { it.copy(savedDifferentlyId = null) }

    /** Whether a restored new entry was saved just before the app was killed. */
    private suspend fun savedCheckOf(d: EditFormDraft, fractionDigits: Int): SavedCheck {
        if (d.editingId != 0L || d.recurringId != 0L || d.raiseRuleId != 0L || d.newUid.isBlank()) return SavedCheck.NotSaved
        val s = EditFormState(fractionDigits = fractionDigits).withDraft(d)
        val amount = (s.amountResult as? ExpressionResult.Valid)?.minor
        val linesComplete = !s.showLines || s.lines.all { it.categoryId != null && s.lineAmount(it) != null }
        // A half-filled form is no transaction and never has the saved values.
        val tx = if (amount != null && s.accountId != null && linesComplete) transactionOf(s, amount) else null
        return transactions.savedCheck(d.newUid, tx, membersOf(s))
    }

    private suspend fun saveRaised(s: EditFormState, amount: Long): String {
        val id = recurring.saveForCycle(
            transactionOf(s, amount), s.raiseRuleId, s.raiseCycle,
            cardPayment = s.isCardPayment,
            memberUids = if (s.type == TransactionType.EXPENSE) s.selectedFamilyMemberUids else emptySet(),
        )
        return if (id == 0L) "Sent to the Family Admin for approval." else "Transaction saved"
    }

    /** "Save" on the edit confirmation (Q10). */
    fun confirmRuleChanges() {
        setDialog(null)
        _state.update { it.copy(ruleConfirmText = null) }
        attemptSave(skipDuplicateAsk = true, skipRuleConfirm = true)
    }

    /** Duplicate confirmation applies only to a form opened by Duplicate whose compared values still equal the copy. */
    private fun isUnchangedDuplicate(s: EditFormState): Boolean {
        if (s.duplicateOfId == 0L) return false
        val baseline = baselineDraft ?: decodeEditFormDraft(savedStateHandle.get<String>(FORM_BASELINE_KEY)) ?: return false
        return s.sameAsCopiedOriginal(s.withDraft(baseline))
    }

    /**
     * Back (the arrow or the system gesture). Tells the screen what to do; for a half-filled new entry it
     * also keeps a copy and shows "Entry discarded" with Restore.
     */
    fun onBack(): BackDecision {
        flushDraft()
        val s = _state.value
        // A saved entry in a closed month is read-only, so nothing can have changed; a new one keeps the normal rule.
        if (s.loading || s.notFound || (s.monthLocked && s.isEdit)) return BackDecision.LEAVE
        val draft = s.toDraft()
        val baseline = baselineDraft ?: decodeEditFormDraft(savedStateHandle.get<String>(FORM_BASELINE_KEY)) ?: draft
        val decision = backDecision(
            editingSaved = s.isEdit,
            changed = !draft.sameFormAs(baseline),
            requiredFieldsValid = requiredFieldsValid(s),
        )
        if (decision == BackDecision.LEAVE_AND_KEEP) {
            val token = discardedEntries.keep(draft.stamped())
            userMessages.show(UserMessage("Entry discarded", actionLabel = "Restore") { discardedEntries.requestRestore(token) })
        }
        return decision
    }

    private fun requiredFieldsValid(s: EditFormState): Boolean {
        if (s.needsMethod) return false
        val amount = s.amountResult as? ExpressionResult.Valid ?: return false
        val draft = TransactionDraft(s.type, Money.toEditableText(amount.minor), s.account, s.toAccount, s.category)
        if (s.showLines) {
            val onlyGroupMissing = (TransactionValidator.validate(draft, s.fractionDigits) as? ValidationResult.Invalid)
                ?.errors?.all { it.field == TxField.CATEGORY } ?: true
            return onlyGroupMissing && s.lineProblems().isEmpty()
        }
        return TransactionValidator.validate(draft, s.fractionDigits) is ValidationResult.Valid
    }

    /** Delete of a rule asks first (M050-21 when items are outstanding); [keepOutstanding] is the answer to Keep them / Skip them. */
    fun delete(keepOutstanding: Boolean = false) {
        val ruleId = _state.value.recurringId
        if (ruleId != 0L) {
            viewModelScope.launch {
                try {
                    recurring.delete(ruleId, keepOutstanding, todayProvider.today.value)
                } catch (e: IntegrityException) {
                    userMessages.show(e.message ?: "This repeating transaction can't be deleted")
                    return@launch
                }
                userMessages.show("Repeating transaction deleted. Transactions already added are kept.")
                _done.send(Unit)
            }
            return
        }
        val id = _state.value.editingId
        if (id == 0L) return
        viewModelScope.launch {
            val removed = try {
                // Deleting a repeating transaction's entry can bring its item back.
                reminders.changingRules { transactions.delete(id) }
            } catch (e: IntegrityException) {
                // An expense of a scanned or kept bill is not deleted on its own: the message says why.
                userMessages.show(e.message ?: "This transaction can't be deleted")
                return@launch
            }
            if (removed != null) {
                userMessages.show(
                    UserMessage("Transaction deleted", actionLabel = "Undo") {
                        runCatching { transactions.restore(removed) }
                            .onFailure { userMessages.show("Could not restore: ${it.message}") }
                    }
                )
            }
            _done.send(Unit)
        }
    }

    /** Pause or Resume is running (until refreshRuleFacts returns); a second tap is ignored. */
    private var pauseResumeBusy = false

    /** Pause (rule editor): outstanding items stay owed; the screen stays open and shows the paused banner. */
    fun pauseRule() {
        val id = _state.value.recurringId
        if (id == 0L || pauseResumeBusy) return
        pauseResumeBusy = true
        viewModelScope.launch {
            try {
                recurring.pause(id, todayProvider.today.value)
                refreshRuleFacts(id)
                userMessages.show("Paused. Nothing is due while paused.")
            } catch (e: IntegrityException) {
                _state.update { it.copy(generalError = e.message) }
            } finally {
                pauseResumeBusy = false
            }
        }
    }

    /** Resume (rule editor): adds no missed dates and asks nothing (D3.6). */
    fun resumeRule() {
        val id = _state.value.recurringId
        if (id == 0L || pauseResumeBusy) return
        pauseResumeBusy = true
        viewModelScope.launch {
            try {
                reminders.changingRules { recurring.resume(id, todayProvider.today.value) }
                refreshRuleFacts(id)
                userMessages.show("Resumed.")
            } catch (e: IntegrityException) {
                _state.update { it.copy(generalError = e.message) }
            } finally {
                pauseResumeBusy = false
            }
        }
    }

    private suspend fun refreshRuleFacts(id: Long) {
        val facts = recurring.observeRule(id).first() ?: return
        ruleFacts = facts
        val name = ruleLabel(facts.versions.last(), categories.observeCategories().first())
        _state.update { it.withRuleFacts(facts, name) }
    }

    // Move entry (row 224, D3.13)

    private fun monthText(date: LocalDate) =
        "${date.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${date.year}"

    /** The ⋮ menu item: refuses what can't move, otherwise asks (a bill lists its other entries). */
    fun requestMove() {
        val s = _state.value
        if (!s.isEdit || s.isRule || s.editingId == 0L || s.loading) return
        val toPrivate = !s.inPrivateSpace
        val refusal = when {
            s.sourceRecurringId != null -> "Can't move this entry" to REPEAT_LINK_REFUSAL
            s.monthLocked -> (if (toPrivate) "Can't move to private" else "Can't move to shared") to
                "${monthText(s.storedDate ?: s.date)} is closed. Reopen the month to make changes."
            else -> null
        }
        if (refusal != null) {
            _state.update { it.copy(moveDialog = MoveDialog(toPrivate, refusal.first, refusal.second, refusal = true)) }
            return
        }
        val billId = s.billId
        viewModelScope.launch {
            val others = if (billId == null) emptyList() else {
                transactions.getForBill(billId).filter { it.id != s.editingId }.map { tx ->
                    val label = s.allCategories.firstOrNull { it.id == tx.categoryId }?.name
                        ?: tx.payee.ifBlank { "Entry" }
                    "$label ${moneyFormatter.format(tx.amount)}"
                }
            }
            val what = if (billId != null) "bill" else "entry"
            val dialog = if (toPrivate) {
                MoveDialog(
                    toPrivate = true,
                    title = "Make this $what private?",
                    message = if (billId != null) "This entry is part of a bill. The bill and its other entries move too:"
                    else "It will show only in Private mode and leave shared balances, budgets and reports. Its people and item lines move with it.",
                    others = others,
                    footer = if (billId != null) "The bill photo, lines and receipt number move with it." else null,
                )
            } else {
                MoveDialog(
                    toPrivate = false,
                    title = "Move this $what to shared?",
                    message = if (billId != null) "This entry is part of a bill. The bill and its other entries move too:"
                    else "It will show in shared balances, budgets and reports. Its people and item lines move with it.",
                    others = others,
                    footer = if (billId != null) "The bill photo, lines and receipt number move with it." else null,
                )
            }
            _state.update { it.copy(moveDialog = dialog) }
        }
    }

    fun dismissMoveDialog() = _state.update { it.copy(moveDialog = null) }

    /** "Make private" / "Move to shared" on the confirmation: moves, closes the screen and says so. */
    fun confirmMove() {
        val s = _state.value
        val dialog = s.moveDialog ?: return
        if (dialog.refusal) return dismissMoveDialog()
        _state.update { it.copy(moveDialog = null) }
        viewModelScope.launch {
            try {
                val result = transactions.moveSpace(s.editingId, dialog.toPrivate)
                userMessages.show(
                    when {
                        result == WriteResult.PENDING_APPROVAL -> "Sent to the Family Admin for approval."
                        dialog.toPrivate -> "Moved to private"
                        else -> "Moved to shared"
                    },
                )
                _done.send(Unit)
            } catch (e: IntegrityException) {
                val title = if (dialog.toPrivate) "Can't move to private" else "Can't move to shared"
                _state.update { it.copy(moveDialog = MoveDialog(dialog.toPrivate, title, e.message.orEmpty(), refusal = true)) }
            }
        }
    }
}

private fun closedDateMessage(date: LocalDate): String =
    "${date.month.name.lowercase().replaceFirstChar { it.uppercase() }} is closed. Pick a date in an open month."
