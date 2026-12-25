package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.model.pathLabel
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.VersionFacts
import com.homebudget.app.domain.rewards.DueReload
import com.homebudget.app.domain.rewards.StoredValueRules
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.amountWarning
import com.homebudget.app.ui.common.readDraft
import com.homebudget.app.ui.common.writeDraft
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import com.homebudget.app.ui.navigation.ReloadRoute
import com.homebudget.app.ui.common.CANT_RECORD_REPEATING
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import javax.inject.Inject

enum class ReloadSource { ACCOUNT, OUTSIDE }

enum class ReloadField { AMOUNT, DATE, ACCOUNT, CATEGORY, FORM }

/** What "Repeat this reload" opens the repeat form with; 0 = none. */
data class ReloadRepeat(
    val ruleId: Long,
    val cardId: Long,
    /** False = from outside, an income on the card. */
    val fromAccount: Boolean,
    val accountId: Long,
    val categoryId: Long,
    val amount: Long,
)

data class ReloadFormState(
    val cardId: Long,
    val cardName: String,
    val remaining: Long,
    val source: ReloadSource,
    val sourceLocked: Boolean,
    val amountText: String,
    val date: LocalDate,
    val accountId: Long?,
    val categoryId: Long?,
    val note: String,
    /** The scheduled reload the form was opened with; kept while a different reload is being recorded. */
    val due: DueReload?,
    val recordDifferent: Boolean,
    val saving: Boolean,
    val errors: Map<ReloadField, String>,
)

data class ReloadUiState(
    /** Null while the form is being opened or after it closed. */
    val form: ReloadFormState? = null,
    val accounts: List<Account> = emptyList(),
    val categories: List<Category> = emptyList(),
    val categoryNames: Map<Long, String> = emptyMap(),
    /** Why a reload that is due is not filled in, or null. */
    val notice: String? = null,
    /** Null = no "Repeat this reload" row. */
    val repeat: ReloadRepeat? = null,
    val fractionDigits: Int = 2,
    val today: LocalDate = LocalDate.now(),
)

/** The scheduled cycle the form was filled from, as it was then. Dates and enums are text. */
@Serializable
internal data class ReloadDueDraft(
    val ruleId: Long,
    val cycle: Int,
    val dueAt: String,
    val status: String,
    val type: String,
    val amountMode: String,
    val amount: Long?,
    val accountId: Long,
    val toAccountId: Long?,
    val categoryId: Long?,
    val payee: String,
    val note: String,
    val startAt: String,
    val frequency: String,
    val interval: Int,
) {
    val dueDateTime: LocalDateTime get() = LocalDateTime.parse(dueAt)
    val source: ReloadSource
        get() = if (type == TransactionType.TRANSFER.name) ReloadSource.ACCOUNT else ReloadSource.OUTSIDE

    fun toDueReload() = DueReload(
        ruleId = ruleId,
        cycle = cycle,
        due = dueDateTime.toLocalDate(),
        status = CycleStatus.valueOf(status),
        version = VersionFacts(
            startAt = LocalDateTime.parse(startAt),
            frequency = Frequency.valueOf(frequency),
            interval = interval,
            type = TransactionType.valueOf(type),
            amountMode = AmountMode.valueOf(amountMode),
            amount = amount,
            accountId = accountId,
            toAccountId = toAccountId,
            categoryId = categoryId,
            payee = payee,
            note = note,
        ),
    )
}

/** The typed form as saved state; [privateSpace] keeps a private draft out of the shared space. */
@Serializable
internal data class ReloadDraft(
    val cardId: Long,
    val privateSpace: Boolean,
    val source: ReloadSource = ReloadSource.ACCOUNT,
    val amountText: String = "",
    val date: String,
    val time: String,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val note: String = "",
    val payee: String = "",
    val due: ReloadDueDraft? = null,
    val recordDifferent: Boolean = false,
) {
    /** The due cycle this save records; null for an ordinary reload. */
    val recording: ReloadDueDraft? get() = if (recordDifferent) null else due
}

/** The Reload form of a reloadable card (B20). Validates for friendly messages; the repository checks again. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReloadViewModel @Inject constructor(
    private val accounts: AccountRepository,
    private val categories: CategoryRepository,
    private val transactions: TransactionRepository,
    private val recurring: RecurringRepository,
    private val monthLocks: MonthLockRepository,
    private val userMessages: UserMessages,
    private val savedStateHandle: SavedStateHandle,
    private val todayProvider: TodayProvider,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) : ViewModel() {

    private val cardId = savedStateHandle.toRoute<ReloadRoute>().cardId

    /** The space the form was opened in; a change of space closes it. */
    private val openedSpace = spaceProvider.current.value

    private val draft = MutableStateFlow<ReloadDraft?>(null)
    private val saving = MutableStateFlow(false)
    private val errors = MutableStateFlow<Map<ReloadField, String>>(emptyMap())

    private val _finished = MutableStateFlow(false)

    /** True when the screen should close: saved, the card is gone, or the space changed. */
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private class Lists(val accounts: List<Account>, val categories: List<Category>, val balances: Map<Long, Long>)

    private class Schedule(val rules: List<RuleFacts>?, val canRecord: Boolean, val today: LocalDate)

    private val lists = combine(
        accounts.observeAccounts().catch { emit(emptyList()) },
        categories.observeCategories().catch { emit(emptyList()) },
        accounts.observeBalances().catch { emit(emptyMap()) },
    ) { a, c, b -> Lists(a, c, b) }

    private val schedule = combine(
        todayProvider.today.flatMapLatest { today -> calendar(today).map<List<RuleFacts>, List<RuleFacts>?> { it }.catch { emit(null) } },
        recurring.observeCanRecordDueInCurrentSpace().catch { emit(false) },
        todayProvider.today,
    ) { rules, canRecord, today -> Schedule(rules, canRecord, today) }

    private val fractionDigits = currencyProvider.currencyCode
        .map { MoneyFormatter(it).fractionDigits }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 2)

    val state: StateFlow<ReloadUiState> = combine(
        combine(draft, saving, errors) { d, s, e -> Triple(d, s, e) },
        lists,
        schedule,
        fractionDigits,
    ) { (d, isSaving, shown), l, s, digits ->
        uiState(d, isSaving, shown, l, s, digits)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ReloadUiState(today = todayProvider.today.value))

    init {
        val restored = savedStateHandle.readDraft(DRAFT_KEY, ReloadDraft.serializer())
            ?.takeIf { it.cardId == cardId && it.privateSpace == (openedSpace == Space.PRIVATE) }
        if (restored != null) {
            draft.value = restored
        } else {
            savedStateHandle.writeDraft(DRAFT_KEY, ReloadDraft.serializer(), null)
            viewModelScope.launch { open() }
        }
        viewModelScope.launch { spaceProvider.current.collect { if (it != openedSpace) close() } }
        viewModelScope.launch {
            accounts.observeAccounts().catch { }.collect { all -> if (all.none { it.id == cardId }) close() }
        }
    }

    private fun calendar(today: LocalDate) = recurring.observeCalendar(openedSpace, today, today, today)

    private suspend fun open() {
        val today = todayProvider.today.value
        val rules = calendar(today).first()
        val next = if (recurring.observeCanRecordDueInCurrentSpace().first()) {
            StoredValueRules.nextToRecord(StoredValueRules.dueReloads(cardId, rules, today))
        } else {
            null
        }
        val opened = if (next == null) {
            emptyDraft()
        } else {
            val rule = rules.first { it.ruleId == next.ruleId }
            dueDraft(loaded(next, CycleSchedule.dueAt(rule, next.cycle)))
        }
        if (!_finished.value) setDraft(opened)
    }

    private fun loaded(due: DueReload, dueAt: LocalDateTime) = ReloadDueDraft(
        ruleId = due.ruleId,
        cycle = due.cycle,
        dueAt = dueAt.toString(),
        status = due.status.name,
        type = due.version.type.name,
        amountMode = due.version.amountMode.name,
        amount = due.version.amount,
        accountId = due.version.accountId,
        toAccountId = due.version.toAccountId,
        categoryId = due.version.categoryId,
        payee = due.version.payee,
        note = due.version.note,
        startAt = due.version.startAt.toString(),
        frequency = due.version.frequency.name,
        interval = due.version.interval,
    )

    private fun now(): LocalTime = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)

    /** An ordinary reload: today, nothing typed, the default account when it can pay this card. */
    private suspend fun emptyDraft(): ReloadDraft {
        val default = accounts.defaultAccountId().first()
        val valid = accountChoices(accounts.observeAccounts().first(), kept = null)
            .firstOrNull { it.id == default && !it.type.isStoredValueCard }
        return ReloadDraft(
            cardId = cardId,
            privateSpace = openedSpace == Space.PRIVATE,
            date = todayProvider.today.value.toString(),
            time = now().toString(),
            accountId = valid?.id,
        )
    }

    /** Filled from the scheduled reload; dated its due date when that is not after today and its month is open. */
    private suspend fun dueDraft(due: ReloadDueDraft): ReloadDraft {
        val today = todayProvider.today.value
        val dueDate = due.dueDateTime.toLocalDate()
        val onDue = !dueDate.isAfter(today) && !monthLocks.isClosed(YearMonth.from(dueDate))
        return ReloadDraft(
            cardId = cardId,
            privateSpace = openedSpace == Space.PRIVATE,
            source = due.source,
            amountText = due.amount?.takeIf { due.amountMode == AmountMode.FIXED.name }
                ?.let { Money.toEditableText(it) }.orEmpty(),
            date = (if (onDue) dueDate else today).toString(),
            time = (if (onDue) due.dueDateTime.toLocalTime() else now()).toString(),
            accountId = due.accountId.takeIf { due.source == ReloadSource.ACCOUNT },
            categoryId = due.categoryId.takeIf { due.source == ReloadSource.OUTSIDE },
            note = due.note,
            payee = due.payee,
            due = due,
        )
    }

    private fun accountChoices(all: List<Account>, kept: Long?) = all.filter {
        it.id != cardId && (it.id == kept || (!it.archived && it.type != AccountType.INVESTMENT))
    }

    private fun categoryChoices(all: List<Category>, kept: Long?) =
        all.filter { it.kind == CategoryKind.INCOME && (it.active || it.id == kept) }

    /** The account and category of the scheduled reload stay usable when archived or retired later, as on the calendar. */
    private fun ReloadDraft.keptAccount() = recording?.takeIf { it.source == ReloadSource.ACCOUNT }?.accountId
    private fun ReloadDraft.keptCategory() = recording?.categoryId

    private fun uiState(
        d: ReloadDraft?,
        isSaving: Boolean,
        shown: Map<ReloadField, String>,
        l: Lists,
        s: Schedule,
        digits: Int,
    ): ReloadUiState {
        val card = l.accounts.firstOrNull { it.id == cardId }
        if (d == null || card == null) return ReloadUiState(fractionDigits = digits, today = s.today)
        val form = ReloadFormState(
            cardId = cardId,
            cardName = card.name,
            remaining = l.balances[cardId] ?: card.openingBalance,
            source = d.source,
            sourceLocked = d.recording != null,
            amountText = d.amountText,
            date = LocalDate.parse(d.date),
            accountId = d.accountId,
            categoryId = d.categoryId,
            note = d.note,
            due = d.due?.toDueReload(),
            recordDifferent = d.recordDifferent,
            saving = isSaving,
            errors = shown,
        )
        return ReloadUiState(
            form = form,
            accounts = accountChoices(l.accounts, d.keptAccount()),
            categories = categoryChoices(l.categories, d.keptCategory()),
            categoryNames = l.categories.associateBy { it.id }
                .let { byId -> byId.keys.associateWith { byId.pathLabel(it).orEmpty() } },
            notice = if (d.due == null) s.rules?.let { notice(it, s) } else null,
            repeat = s.rules?.let { repeatOf(d, it, digits) },
            fractionDigits = digits,
            today = s.today,
        )
    }

    private fun notice(rules: List<RuleFacts>, s: Schedule): String? {
        val due = StoredValueRules.dueReloads(cardId, rules, s.today)
        if (StoredValueRules.nextToRecord(due) != null) {
            return if (s.canRecord) null else CANT_RECORD_REPEATING
        }
        return due.firstOrNull { it.awaitingApproval }
            ?.let { "The reload due ${it.due.format(DateFormats.date)} is awaiting approval." }
    }

    private fun repeatOf(d: ReloadDraft, rules: List<RuleFacts>, digits: Int): ReloadRepeat? {
        val saved = StoredValueRules.reloadRules(cardId, rules)
        return when (saved.size) {
            0 -> ReloadRepeat(
                ruleId = 0,
                cardId = cardId,
                fromAccount = d.source == ReloadSource.ACCOUNT,
                accountId = d.accountId.takeIf { d.source == ReloadSource.ACCOUNT } ?: 0,
                categoryId = d.categoryId.takeIf { d.source == ReloadSource.OUTSIDE } ?: 0,
                amount = (evaluate(d.amountText, digits) as? ExpressionResult.Valid)?.minor ?: 0,
            )
            1 -> ReloadRepeat(saved.single().ruleId, cardId, d.source == ReloadSource.ACCOUNT, 0, 0, 0)
            else -> null
        }
    }

    private fun evaluate(text: String, digits: Int) =
        AmountExpression.evaluate(text, allowNegative = false, maxFractionDigits = digits)

    private fun setDraft(d: ReloadDraft?) {
        draft.value = d
        savedStateHandle.writeDraft(DRAFT_KEY, ReloadDraft.serializer(), d)
    }

    private fun close() {
        setDraft(null)
        _finished.value = true
    }

    // ---- field edits ----

    private fun edit(field: ReloadField?, transform: (ReloadDraft) -> ReloadDraft) {
        if (saving.value || _finished.value) return
        val current = draft.value ?: return
        setDraft(transform(current))
        errors.update { it - ReloadField.FORM - listOfNotNull(field).toSet() }
    }

    fun setSource(source: ReloadSource) = edit(null) { if (it.recording != null) it else it.copy(source = source) }
    fun setAmount(text: String) = edit(ReloadField.AMOUNT) { it.copy(amountText = text.take(AmountExpression.MAX_LENGTH)) }
    fun setDate(date: LocalDate) = edit(ReloadField.DATE) { it.copy(date = date.toString()) }
    fun setAccount(id: Long) = edit(ReloadField.ACCOUNT) { it.copy(accountId = id) }
    fun setCategory(id: Long) = edit(ReloadField.CATEGORY) { it.copy(categoryId = id) }
    fun setNote(text: String) = edit(null) { it.copy(note = text.take(MAX_NOTE)) }

    /** Called when the amount field is left: a typed sum is replaced by its result. */
    fun commitAmount() = edit(null) { d ->
        val r = evaluate(d.amountText, fractionDigits.value)
        if (r is ExpressionResult.Valid && r.wasExpression) d.copy(amountText = Money.toEditableText(r.minor)) else d
    }

    /** "Record a different reload" (true) empties the form; false fills it from the scheduled one again. */
    fun setRecordDifferent(different: Boolean) {
        if (saving.value) return
        val current = draft.value ?: return
        val due = current.due ?: return
        if (current.recordDifferent == different) return
        viewModelScope.launch {
            val next = if (different) emptyDraft().copy(due = due, recordDifferent = true) else dueDraft(due)
            if (!saving.value && !_finished.value) {
                setDraft(next)
                errors.value = emptyMap()
            }
        }
    }

    fun save() {
        if (saving.value || _finished.value) return
        val d = draft.value ?: return
        if (spaceProvider.current.value != openedSpace) {
            close()
            return
        }
        saving.value = true
        errors.value = emptyMap()
        viewModelScope.launch {
            var saved = false
            try {
                saved = validateAndSave(d)
            } catch (e: IntegrityException) {
                errors.value = mapOf(ReloadField.FORM to (e.message ?: "Could not save the reload"))
            } finally {
                // saving stays true after a success: the screen is closing and a second tap must not save again.
                if (!saved) saving.value = false
            }
        }
    }

    private suspend fun validateAndSave(d: ReloadDraft): Boolean {
        val digits = MoneyFormatter(currencyProvider.currencyCode.first()).fractionDigits
        val amount = evaluate(d.amountText, digits)
        val date = LocalDate.parse(d.date)
        val found = mutableMapOf<ReloadField, String>()
        if (amount !is ExpressionResult.Valid) {
            found[ReloadField.AMOUNT] =
                if (amount == ExpressionResult.Empty) "Enter the amount" else amountWarning(amount, digits) ?: "Enter a valid amount"
        }
        if (date.isAfter(todayProvider.today.value)) {
            found[ReloadField.DATE] = "The date cannot be after today."
        } else if (monthLocks.isClosed(YearMonth.from(date))) {
            val month = date.month.name.lowercase().replaceFirstChar { it.uppercase() }
            found[ReloadField.DATE] = "$month is closed. Pick a date in an open month."
        }
        if (d.source == ReloadSource.ACCOUNT) {
            val choices = accountChoices(accounts.observeAccounts().first(), d.keptAccount())
            if (choices.none { it.id == d.accountId }) found[ReloadField.ACCOUNT] = "Choose an account"
        } else {
            val choices = categoryChoices(categories.observeCategories().first(), d.keptCategory())
            if (choices.none { it.id == d.categoryId }) found[ReloadField.CATEGORY] = "Choose an income category"
        }
        if (found.isNotEmpty() || amount !is ExpressionResult.Valid) {
            errors.value = found
            return false
        }
        val transfer = d.source == ReloadSource.ACCOUNT
        val tx = Transaction(
            type = if (transfer) TransactionType.TRANSFER else TransactionType.INCOME,
            amount = amount.minor,
            accountId = if (transfer) d.accountId!! else cardId,
            toAccountId = if (transfer) cardId else null,
            categoryId = if (transfer) null else d.categoryId,
            occurredAt = LocalDateTime.of(date, LocalTime.parse(d.time)),
            note = d.note,
            payee = d.payee,
        )
        // A loaded due reload is only ever saved for its cycle: if it was recorded elsewhere, the repository refuses.
        val due = d.recording
        val id = if (due != null) recurring.saveForCycle(tx, due.ruleId, due.cycle) else transactions.save(tx)
        userMessages.show(if (id == 0L) SENT_FOR_APPROVAL else "Reload saved")
        savedStateHandle.writeDraft(DRAFT_KEY, ReloadDraft.serializer(), null)
        _finished.value = true
        return true
    }

    private companion object {
        const val DRAFT_KEY = "reloadDraft"
        const val MAX_NOTE = 500
    }
}
