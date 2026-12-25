package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.CategoryEntity
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.payment.StoredPair
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.VersionFacts
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.homebudget.app.data.db.CardColumns
import com.homebudget.app.data.db.cardColumns
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime
import com.homebudget.app.data.db.DefaultData
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.PaymentMethodAccountEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.PaymentMethodWithAccounts
import com.homebudget.app.data.db.TransactionWithLines
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.db.toEntity
import com.homebudget.app.data.db.toStoredMonth
import com.homebudget.app.data.settings.DefaultAccountStore
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.di.IoDispatcher
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.finance.CardStatementFigures
import com.homebudget.app.domain.finance.FinanceRules
import com.homebudget.app.domain.finance.ExpenseLineRules
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.family.ExpenseShare
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.money.Money
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.WeakHashMap
import java.time.Clock
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import com.homebudget.app.data.db.storedStockLink
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.inventory.MatchReason
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.shopping.PurchaseContext
import com.homebudget.app.domain.shopping.PurchaseSaveResult
import com.homebudget.app.domain.shopping.SavedCheck

/** Thrown when a write would break a financial-integrity rule. Message is user-presentable. */

/**
 * Longest account or category name the repositories accept. Looser than the screens (60 and 40)
 * so names saved by older versions can still be edited, and below the backup limit (200).
 */
internal const val MAX_REPOSITORY_NAME = 100

open class IntegrityException(message: String) : IllegalArgumentException(message)

/**
 * A family member or tag cannot be added because an inactive one has that name.
 * [uid] is the inactive entry, so the caller can offer to make it active again.
 */
class InactiveFamilyEntryException(val uid: String, val name: String, message: String) : IntegrityException(message)

/**
 * What a change of one account does to the records that point at it (v8), in the account's own database transaction
 * and only after the account change applied. [plan] reads before the account row is written; [run] writes after.
 * Used by both writers of accounts: [AccountRepository] and an approved change.
 */
internal class AccountFollowUps(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
) {
    /** One payment method that loses its link to the account ([remove]) or its default for it. */
    class MethodChange(
        val method: PaymentMethodEntity,
        val links: List<PaymentMethodAccountEntity>,
        val link: PaymentMethodAccountEntity,
        val remove: Boolean,
    )

    class Plan(
        val accountId: Long,
        val methods: List<MethodChange>,
        val clearCardPaymentType: Boolean,
        /** The account becomes a credit card: automatic transfers into it ask first from then on. */
        val becomesCard: Boolean,
        /** Cards of the space the account leaves that are paid from it. */
        val cards: List<AccountEntity>,
    )

    /**
     * [new] is the account as it will be stored, null for a delete. Deleted, Investment or moved to the other space:
     * the links go. Archived: the links stay, without the default. No longer a credit card: the payment type of the
     * rule versions paying into it goes. A new credit card: automatic transfers into it ask first. Moved: the cards left behind lose it as their payment account.
     */
    suspend fun plan(old: AccountEntity, new: AccountEntity?): Plan {
        val remove = new == null || new.type == AccountType.INVESTMENT || new.isPrivate != old.isPrivate
        val archived = new?.archived == true
        val dao = db.paymentMethodDao()
        val methods = if (!remove && !archived) {
            emptyList()
        } else {
            // Read now: a delete of the account row takes its links with it.
            dao.getLinksForAccount(old.id).filter { remove || it.isDefault }.mapNotNull { link ->
                val method = dao.getById(link.methodId) ?: return@mapNotNull null
                MethodChange(method, dao.getLinksForMethod(method.id), link, remove)
            }
        }
        val notACardAnyMore = new != null && old.type == AccountType.CREDIT_CARD && new.type != AccountType.CREDIT_CARD
        val becomesCard = new != null && old.type != AccountType.CREDIT_CARD && new.type == AccountType.CREDIT_CARD
        val cards = if (new == null || new.isPrivate == old.isPrivate) {
            emptyList()
        } else {
            db.accountDao().getAll().filter {
                it.id != old.id && it.isPrivate == old.isPrivate && it.type == AccountType.CREDIT_CARD &&
                    it.defaultPaymentAccountUid == old.uid
            }
        }
        return Plan(old.id, methods, notACardAnyMore, becomesCard, cards)
    }

    /**
     * [new] as it is to be stored. A card that moves to the other space doesn't keep a payment account that stays
     * behind. Changed before the write, so the move's own History version already has it.
     */
    suspend fun movedRow(old: AccountEntity, new: AccountEntity): AccountEntity {
        val source = new.defaultPaymentAccountUid
        if (source == null || new.isPrivate == old.isPrivate) return new
        val stays = db.accountDao().getAll().any { it.uid == source && it.isPrivate != new.isPrivate }
        return if (stays) new.copy(defaultPaymentAccountUid = null) else new
    }

    suspend fun run(plan: Plan) {
        val dao = db.paymentMethodDao()
        val now = clock.millis()
        for (change in plan.methods) {
            val method = change.method.copy(updatedAt = now)
            val cleared = change.link.copy(isDefault = false)
            val after = if (change.remove) {
                change.links.filter { it.id != change.link.id }
            } else {
                change.links.map { if (it.id == cleared.id) cleared else it }
            }
            writer.applyFollowing(
                writer.change("payment_method", method.uid, method.isPrivate, "EDIT", PaymentMethodWithAccounts(method, after)) {
                    dao.update(method)
                    if (change.remove) dao.deleteLinksByIds(listOf(change.link.id)) else dao.updateLinks(listOf(cleared))
                },
            ).requireAccepted()
        }
        for (card in plan.cards) {
            val cleared = card.copy(defaultPaymentAccountUid = null, updatedAt = now)
            writer.applyFollowing(
                writer.change("account", cleared.uid, cleared.isPrivate, "EDIT", cleared) {
                    db.accountDao().update(cleared)
                },
            ).requireAccepted()
        }
        if (plan.clearCardPaymentType) clearCardPaymentType(plan.accountId)
        if (plan.becomesCard) CardPaymentModes(db, clock, writer).afterAccountBecameCard(plan.accountId)
    }

    /** Every version of every rule that pays into [accountId], deleted rules included. */
    private suspend fun clearCardPaymentType(accountId: Long) {
        val recurring = db.recurringDao()
        val rules = recurring.getAll().associateBy { it.id }
        recurring.getAllVersions()
            .filter { it.toAccountId == accountId && it.cardPaymentType != null }
            .forEach { version ->
                val rule = rules[version.ruleId] ?: return@forEach
                val cleared = version.copy(cardPaymentType = null)
                writer.applyFollowing(
                    writer.change(RepeatingHistoryTypes.VERSION, cleared.uid, rule.isPrivate, "EDIT", cleared) {
                        recurring.updateVersion(cleared)
                    },
                ).requireAccepted()
            }
    }
}

/** Refuses an amount with decimals the currency doesn't have (D2.2); also refuses a stored fraction after a currency switch. */
internal fun requireDecimals(minor: Long, digits: Int) {
    var step = 1L
    repeat(Money.MAX_FRACTION_DIGITS - digits) { step *= 10 }
    if (minor % step != 0L) throw IntegrityException("This currency has no decimals. Enter a whole amount.")
}

@Singleton
class AccountRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    private val defaults: DefaultAccountStore = InMemoryDefaultAccountStore(),
    /** Decides the decimals an amount may have (0.5.0 D2.2); the default is the app currency. */
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
) {
    private val dao = db.accountDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE
    private val followUps = AccountFollowUps(db, clock, writer)

    /** Gift and reloadable cards are only ever chosen by the person, never filled in. */
    private fun usableAsDefault(e: AccountEntity) =
        !e.archived && e.type != AccountType.INVESTMENT && !e.type.isStoredValueCard

    private fun observeStoredDefault(): Flow<Long?> =
        spaceProvider.current.flatMapLatest { space ->
            combine(dao.observeInSpace(space == Space.PRIVATE), defaults.uid(space)) { list, uid ->
                uid?.let { u -> list.firstOrNull { it.uid == u && usableAsDefault(it) }?.id }
            }
        }

    /** The account chosen with "Set as default", only while it is still active and in this space. */
    fun storedDefaultAccountId(): Flow<Long?> = observeStoredDefault()

    /**
     * The account to preselect for new entries: the chosen default, else the first active
     * non-investment account in list order, else null.
     */
    fun defaultAccountId(): Flow<Long?> =
        combine(
            observeStoredDefault(),
            spaceProvider.current.flatMapLatest { dao.observeInSpace(it == Space.PRIVATE) },
        ) { stored, list -> stored ?: list.firstOrNull { usableAsDefault(it) }?.id }

    /** The account to preselect for new entries in [space], whatever space is selected now. */
    fun defaultAccountIdIn(space: Space): Flow<Long?> =
        combine(dao.observeInSpace(space == Space.PRIVATE), defaults.uid(space)) { list, uid ->
            uid?.let { u -> list.firstOrNull { it.uid == u && usableAsDefault(it) }?.id }
                ?: list.firstOrNull { usableAsDefault(it) }?.id
        }

    suspend fun setDefaultAccount(id: Long) {
        val e = dao.getByIdInSpace(id, privateSpace) ?: throw IntegrityException("Account no longer exists")
        if (e.archived) throw IntegrityException("An archived account cannot be the default")
        if (e.type == AccountType.INVESTMENT) throw IntegrityException("An investment account cannot be the default")
        if (e.type.isStoredValueCard) throw IntegrityException("A gift card or reloadable card cannot be the default")
        defaults.setUid(spaceProvider.current.value, e.uid)
    }

    suspend fun clearDefaultAccount() {
        defaults.setUid(spaceProvider.current.value, null)
    }

    fun observeAccounts(): Flow<List<Account>> =
        spaceProvider.current.flatMapLatest { dao.observeInSpace(it == Space.PRIVATE) }
            .map { list -> list.withDefaultPaymentIds() }

    /** Statement figures of the current space's active credit cards, by account id. */
    fun observeCardStatements(today: Flow<LocalDate>): Flow<Map<Long, CardStatementFigures>> =
        combine(
            observeAccounts(),
            spaceProvider.current.flatMapLatest { db.transactionDao().observeInSpace(it == Space.PRIVATE) },
            today,
        ) { accounts, txns, day ->
            val entries = txns.map { it.toDomain() }
            accounts
                .filter { !it.archived && it.type == AccountType.CREDIT_CARD }
                .associate { it.id to FinanceRules.cardStatementFigures(it, entries, day) }
        }.flowOn(Dispatchers.Default) // It goes through every entry.

    /** Accounts of [space], whatever space is selected now (an export reads the space it started in). */
    fun observeAccountsInSpace(space: Space): Flow<List<Account>> =
        dao.observeInSpace(space == Space.PRIVATE).map { list -> list.withDefaultPaymentIds() }

    /** Domain accounts; a card's default payment account (stored as a uid, same space) becomes its id. */
    private fun List<AccountEntity>.withDefaultPaymentIds(): List<Account> {
        val idByUid = associate { it.uid to it.id }
        return map { e -> e.toDomain(e.defaultPaymentAccountUid?.let { idByUid[it] }) }
    }

    /** Ledger balance before applying any saved investment valuation. */
    fun observeLedgerBalances(): Flow<Map<Long, Long>> =
        combine(
            observeAccounts(),
            spaceProvider.current.flatMapLatest { db.transactionDao().observeInSpace(it == Space.PRIVATE) },
        ) { accounts, txns ->
            FinanceRules.accountBalances(accounts, txns.map { it.toDomain() })
        }

    /**
     * Ledger balances with each investment's latest saved value applied (D2.3, [FinanceRules.balancesWithValuations]):
     * the value plus transfers dated after the day it was recorded (that day in this Clock's zone).
     */
    fun observeBalances(): Flow<Map<Long, Long>> =
        combine(
            observeAccounts(),
            spaceProvider.current.flatMapLatest { db.transactionDao().observeInSpace(it == Space.PRIVATE) },
            spaceProvider.current.flatMapLatest { db.investmentValueDao().observeLatestInSpace(it == Space.PRIVATE) },
        ) { accounts, txns, values ->
            FinanceRules.balancesWithValuations(
                accounts,
                txns.map { it.toDomain() },
                values.associate { it.accountId to (it.valueMinor to it.toDomain(clock.zone).valueDate) },
            )
        }

    /**
     * Active Cash, Savings, Current and Other accounts of the current space: the accounts a card can be
     * paid from and the choices for a card's default payment account (D2.5, D2.8).
     */
    fun observePaymentSources(): Flow<List<Account>> =
        observeAccounts().map { list -> list.filter { !it.archived && it.type in PAYMENT_SOURCE_TYPES } }

    /**
     * Repeating incomes and expenses of the current space with any version (active, paused or historical) whose
     * account is [accountId] as an income or expense, one [RuleUse] per rule; rules that only transfer from or to it
     * don't count. Deleted rules count too (Q-A1, [RuleUse.deleted]), whatever their cycles.
     * A type change to Investment is refused with [RulesUseAccountException] while this is not empty, unless
     * `save(..., moveRulesTo)` moves them.
     */
    suspend fun rulesBlockingInvestment(accountId: Long): List<RuleUse> {
        val space = privateSpace
        val recurring = db.recurringDao()
        val using = recurring.getVersionsForAccountInSpace(accountId, space)
            .filter { it.accountId == accountId && it.type != TransactionType.TRANSFER }
        if (using.isEmpty()) return emptyList()
        val rules = recurring.getAllInSpace(space).associateBy { it.id }
        return using.map { it.ruleId }.distinct().sorted().mapNotNull { ruleId ->
            val rule = rules[ruleId] ?: return@mapNotNull null
            val deleted = rule.deletedAt != null
            // Every income/expense version of every rule counts, deleted rules included (Q-A1, 2026-12-17): the backup
            // validator refuses an income/expense version on an Investment account whatever the rule's state.
            val latest = recurring.getVersions(ruleId).maxByOrNull { it.effectiveFromCycle } ?: return@mapNotNull null
            val label = latest.payee.trim().ifEmpty { latest.note.trim() }.ifEmpty {
                latest.categoryId?.let { db.categoryDao().getById(it)?.name }.orEmpty()
            }
            RuleUse(
                ruleId = ruleId,
                label = label,
                type = latest.type,
                frequency = latest.frequency,
                interval = latest.interval,
                startAt = FloatingTime.fromStored(latest.startAt),
                deleted = deleted,
            )
        }
    }

    /** True for an account a card can be paid from: active Cash, Savings, Current or Other (D2.5, D2.8). */
    private fun qualifiesAsPaymentSource(e: AccountEntity) = !e.archived && e.type in PAYMENT_SOURCE_TYPES

    /** The most decimals an amount may have in the current currency (0 or 2). */
    private suspend fun fractionDigits(): Int = MoneyFormatter(currencyProvider.currencyCode.first()).fractionDigits

    /**
     * The five card columns to store for [account]: all null unless it is a credit card; validated for a card
     * (limit 1..MAX with the currency's decimals, cycle days, balance date not after [today] and not cleared once set,
     * default payment account an active Cash/Savings/Current/Other account of [privateSpaceOfAccount]).
     * A card saved with `card == null` keeps what is stored (an older caller that knows nothing of cards).
     */
    private suspend fun cardColumnsFor(
        account: Account,
        existing: AccountEntity?,
        privateSpaceOfAccount: Boolean,
        today: LocalDate,
        digits: Int,
    ): CardColumns {
        if (account.type != AccountType.CREDIT_CARD) return CardColumns(null, null, null, null, null)
        if (account.card == null && existing != null && existing.type == AccountType.CREDIT_CARD) {
            return CardColumns(
                existing.creditLimit, existing.balanceDate, existing.statementDay,
                existing.paymentDueDays, existing.defaultPaymentAccountUid,
            )
        }
        val card = account.card ?: CardDetails()
        card.creditLimit?.let { limit ->
            if (limit < 1) throw IntegrityException("The credit limit must be more than zero, or left empty.")
            if (limit > Money.MAX_AMOUNT) throw IntegrityException("The credit limit is too large")
            requireDecimals(limit, digits)
        }
        card.cycle?.let { cycle ->
            if (cycle.statementDay !in 1..31) throw IntegrityException("The statement day must be from 1 to 31.")
            if (cycle.paymentDueDays !in 0..60) throw IntegrityException("The payment is due 0 to 60 days after the statement.")
        }
        card.balanceDate?.let { date ->
            if (date.isAfter(today)) throw IntegrityException("The balance date cannot be after today.")
        }
        if (card.balanceDate == null && existing != null && existing.type == AccountType.CREDIT_CARD && existing.balanceDate != null) {
            throw IntegrityException("The balance date is required once it is set.")
        }
        val defaultUid = card.defaultPaymentAccountId?.let { id ->
            val source = dao.getByIdInSpace(id, privateSpaceOfAccount)
                ?: throw IntegrityException("The account to pay this card from was not found.")
            if (!qualifiesAsPaymentSource(source)) {
                throw IntegrityException("Choose an active Cash, Savings, Current or Other account to pay this card from.")
            }
            source.uid
        }
        return cardColumns(account, defaultUid)
    }

    /**
     * Clears the default payment account of every card of the space that points at [source], which no longer
     * qualifies (type change, archive, delete); each card change is a History EDIT.
     */
    private suspend fun clearDefaultPaymentLinks(source: AccountEntity) {
        val cards = dao.getAll().filter {
            it.isPrivate == source.isPrivate && it.type == AccountType.CREDIT_CARD && it.defaultPaymentAccountUid == source.uid
        }
        val now = clock.millis()
        for (card in cards) {
            val cleared = card.copy(defaultPaymentAccountUid = null, updatedAt = now)
            writer.apply(
                writer.change("account", cleared.uid, cleared.isPrivate, "EDIT", cleared) { dao.update(cleared) },
            ).requireAccepted()
        }
    }

    /**
     * Saves [account]. [moveRulesTo] (row 218, M031-04): on a change to Investment, the account of every version of
     * every rule of [rulesBlockingInvestment] that uses this account as income or expense account becomes
     * [moveRulesTo] (batch 2 Q10, Q-A1), in the same database transaction as the type change; posted transactions are never
     * rewritten and each changed version is recorded in History as an EDIT. Ignored for any other save.
     * The stored opening balance is the signed net position and is kept on any type change (D2.1); the screens re-sign
     * what they show.
     * [space] is the space the form was opened in (null: the current one); when another one is selected by the time of
     * writing, the writer refuses it.
     */
    suspend fun save(account: Account, moveRulesTo: Long? = null, space: Space? = null): Long = db.withTransaction {
        val privateSpace = (space ?: spaceProvider.current.value) == Space.PRIVATE
        val name = account.name.trim()
        if (name.isEmpty()) throw IntegrityException("Account name is required")
        if (name.length > MAX_REPOSITORY_NAME) throw IntegrityException("Account name is too long")
        if (kotlin.math.abs(account.openingBalance) > Money.MAX_AMOUNT) throw IntegrityException("Opening balance is too large")
        if (account.type == AccountType.INVESTMENT && account.openingBalance < 0) {
            throw IntegrityException("Investment contributions cannot start below zero.")
        }
        val digits = fractionDigits()
        requireDecimals(account.openingBalance, digits)
        val today = LocalDate.now(clock)
        val now = clock.millis()
        // v8: only gift and reloadable cards keep an expiry date; a change to another type clears it here.
        val expiresOn = account.expiresOn?.takeIf { account.type.isStoredValueCard }?.toStoredDay()
        if (account.id == 0L) {
            val cols = cardColumnsFor(account, existing = null, privateSpaceOfAccount = privateSpace, today = today, digits = digits)
            val entity = AccountEntity(
                name = name, type = account.type, openingBalance = account.openingBalance,
                includeInTotal = account.includeInTotal, archived = account.archived,
                sortOrder = dao.nextSortOrderInSpace(privateSpace), createdAt = now, updatedAt = now,
                isPrivate = privateSpace,
                creditLimit = cols.creditLimit, balanceDate = cols.balanceDate, statementDay = cols.statementDay,
                paymentDueDays = cols.paymentDueDays, defaultPaymentAccountUid = cols.defaultPaymentAccountUid,
                expiresOn = expiresOn,
            )
            var insertedId = 0L
            val result = writer.apply(
                writer.change("account", entity.uid, entity.isPrivate, "ADD", entity) {
                    insertedId = dao.insert(entity)
                },
            )
            result.requireAccepted()
            if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId
        } else {
            val existing = dao.getByIdInSpace(account.id, privateSpace) ?: throw IntegrityException("Account no longer exists")
            val cols = cardColumnsFor(account, existing, existing.isPrivate, today, digits)
            val updated = existing.copy(
                name = name, type = account.type, openingBalance = account.openingBalance,
                includeInTotal = account.includeInTotal, archived = account.archived, updatedAt = now,
                creditLimit = cols.creditLimit, balanceDate = cols.balanceDate, statementDay = cols.statementDay,
                paymentDueDays = cols.paymentDueDays, defaultPaymentAccountUid = cols.defaultPaymentAccountUid,
                expiresOn = expiresOn,
            )
            var blocking = emptyList<RuleUse>()
            if (existing.type != AccountType.INVESTMENT && account.type == AccountType.INVESTMENT) {
                if (db.transactionDao().countNonTransferForAccountInSpace(account.id, existing.isPrivate) > 0) {
                    throw IntegrityException("An account with income or expense history cannot become an investment account.")
                }
                blocking = rulesBlockingInvestment(account.id)
                if (blocking.isNotEmpty()) {
                    if (moveRulesTo == null) throw RulesUseAccountException(blocking)
                    val target = dao.getByIdInSpace(moveRulesTo, existing.isPrivate)
                        ?: throw IntegrityException("The account to move the repeating transactions to was not found.")
                    if (target.id == existing.id || target.archived || target.type == AccountType.INVESTMENT) {
                        throw IntegrityException("Choose another active account that is not an investment account.")
                    }
                }
            }
            if (existing.type == AccountType.INVESTMENT &&
                account.type != AccountType.INVESTMENT &&
                db.investmentValueDao().getAll().any { it.accountId == account.id }
            ) {
                throw IntegrityException("This investment has saved values and must remain an investment account.")
            }
            val plan = followUps.plan(existing, updated)
            val result = writer.apply(
                writer.change("account", updated.uid, updated.isPrivate, "EDIT", updated) { dao.update(updated) },
            )
            result.requireAccepted()
            if (blocking.isNotEmpty() && moveRulesTo != null) moveRuleVersions(existing, blocking, moveRulesTo)
            if (!qualifiesAsPaymentSource(updated)) clearDefaultPaymentLinks(updated)
            // A change that waits for approval changes nothing yet: the approval does the rest.
            if (result == WriteResult.APPLIED) followUps.run(plan)
            account.id
        }
    }

    /** Points every income or expense version of [rules] that uses [from] at [targetId] (History EDIT per version). */
    private suspend fun moveRuleVersions(from: AccountEntity, rules: List<RuleUse>, targetId: Long) {
        val ruleIds = rules.mapTo(HashSet()) { it.ruleId }
        val recurring = db.recurringDao()
        recurring.getVersionsForAccountInSpace(from.id, from.isPrivate)
            .filter { it.ruleId in ruleIds && it.accountId == from.id && it.type != TransactionType.TRANSFER }
            .forEach { version ->
                val moved = version.copy(accountId = targetId)
                writer.apply(
                    writer.change(RepeatingHistoryTypes.VERSION, moved.uid, from.isPrivate, "EDIT", moved) {
                        recurring.updateVersion(moved)
                    },
                ).requireAccepted()
            }
    }

    suspend fun setArchived(id: Long, archived: Boolean): Unit = db.withTransaction {
        val e = dao.getByIdInSpace(id, privateSpace) ?: return@withTransaction
        val updated = e.copy(archived = archived, updatedAt = clock.millis())
        val plan = followUps.plan(e, updated)
        val result = writer.apply(
            writer.change("account", updated.uid, updated.isPrivate, "EDIT", updated) { dao.update(updated) },
        )
        result.requireAccepted()
        if (!qualifiesAsPaymentSource(updated)) clearDefaultPaymentLinks(updated)
        if (result == WriteResult.APPLIED) followUps.run(plan)
    }

    /** True when no transaction, bill, repeating rule version or investment value references the account. */
    suspend fun isUnused(id: Long): Boolean =
        db.transactionDao().countForAccount(id) == 0 &&
            db.billDao().countForAccount(id) == 0 &&
            db.recurringDao().countForAccount(id) == 0 &&
            db.investmentValueDao().getAll().none { it.accountId == id }

    /** Deletes an account only if no transaction, bill, repeating rule version or investment value references it. Returns false if it is in use. */
    suspend fun deleteIfUnused(id: Long): Boolean = db.withTransaction {
        if (!isUnused(id)) return@withTransaction false
        val account = dao.getByIdInSpace(id, privateSpace) ?: return@withTransaction false
        val plan = followUps.plan(account, null)
        val result = writer.apply(
            writer.change("account", account.uid, account.isPrivate, "DELETE", account, deleted = true) {
                dao.delete(id)
            },
        )
        result.requireAccepted()
        clearDefaultPaymentLinks(account)
        if (result == WriteResult.APPLIED) followUps.run(plan)
        true
    }
}

@Singleton
class CategoryRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    private val dao = db.categoryDao()

    fun observeCategories(): Flow<List<Category>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    /** Last-used time and use count per category, for the current space only. */
    fun observeUsage(): Flow<Map<Long, CategoryUsage>> =
        spaceProvider.current.flatMapLatest { db.transactionDao().observeCategoryUsage(it == Space.PRIVATE) }
            .map { rows -> rows.associate { it.categoryId to CategoryUsage(it.lastUsed, it.uses) } }

    /**
     * Inserts or updates a category. A group ([Category.parentId] set) must belong to an existing
     * main group of the same kind; groups cannot contain groups (two levels only).
     */
    suspend fun save(category: Category): Long = db.withTransaction {
        val name = category.name.trim()
        if (name.isEmpty()) throw IntegrityException("Category name is required")
        if (name.length > MAX_REPOSITORY_NAME) throw IntegrityException("Category name is too long")
        if (category.trackStock != null && category.kind != CategoryKind.EXPENSE) {
            throw IntegrityException("Only an expense category can track stock")
        }
        category.parentId?.let { parentId ->
            if (parentId == category.id) throw IntegrityException("A category cannot be its own main group")
            val parent = dao.getById(parentId) ?: throw IntegrityException("Main group not found")
            if (parent.parentId != null) throw IntegrityException("Groups can only be added to a main group")
            if (parent.kind != category.kind) throw IntegrityException("The main group is of a different type")
            if (category.id != 0L && dao.countChildren(category.id) > 0) {
                throw IntegrityException("This category has its own groups, so it cannot be moved into another main group")
            }
        }
        val now = clock.millis()
        if (category.id == 0L) {
            val entity = CategoryEntity(
                name = name, kind = category.kind, iconKey = category.iconKey, colorArgb = category.colorArgb,
                sortOrder = dao.nextSortOrder(category.kind.name), active = true, createdAt = now, updatedAt = now,
                parentId = category.parentId, trackStock = category.trackStock,
            )
            var insertedId = 0L
            val result = writer.apply(
                writer.change("category", entity.uid, false, "ADD", entity) { insertedId = dao.insert(entity) },
            )
            result.requireAccepted()
            if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId
        } else {
            val existing = dao.getById(category.id) ?: throw IntegrityException("Category no longer exists")
            if (existing.kind != category.kind) {
                kindChangeBlocker(existing.id)?.let { throw IntegrityException(it) }
            }
            val updated = existing.copy(
                name = name, kind = category.kind, iconKey = category.iconKey,
                colorArgb = category.colorArgb, active = category.active, updatedAt = now,
                parentId = category.parentId, trackStock = category.trackStock,
            )
            writer.apply(writer.change("category", updated.uid, false, "EDIT", updated) { dao.update(updated) })
                .requireAccepted()
            category.id
        }
    }

    /**
     * The text that explains why [newKind] cannot be saved for category [id] (D5.1), or null when the kind may
     * change. Counts budgets, ALL versions of repeating rules (live or deleted), transactions, expense lines and
     * bill lines, in both spaces whatever the current space is. Used by the editor before saving; [save] applies the same rule.
     */
    suspend fun kindChangeBlock(id: Long, newKind: CategoryKind): String? {
        val existing = dao.getById(id) ?: return null
        return if (existing.kind == newKind) null else kindChangeBlocker(id)
    }

    private suspend fun kindChangeBlocker(id: Long): String? {
        val inUse = db.budgetDao().countForCategory(id) > 0 ||
            db.recurringDao().countForCategory(id) > 0 ||
            db.transactionDao().countForCategory(id) > 0 ||
            db.expenseLineDao().countForCategory(id) > 0 ||
            db.billDao().countItemsForCategory(id) > 0 ||
            db.stockDao().countItemsForCategory(id) > 0
        if (inUse) return "This category is in use and can't change type."
        if (dao.countChildren(id) > 0) return "A main group with groups cannot change between income and expense"
        return null
    }

    /** Categories are deactivated rather than deleted so history keeps its labels. */
    suspend fun setActive(id: Long, active: Boolean) {
        val e = dao.getById(id) ?: return
        val updated = e.copy(active = active, updatedAt = clock.millis())
        writer.apply(writer.change("category", updated.uid, false, "EDIT", updated) { dao.update(updated) })
            .requireAccepted()
    }

    /**
     * Saves a new order for the categories of one kind under one main group ([parentId] null = the main
     * groups). [orderedIds] must be exactly the current siblings, active and inactive. Only rows whose
     * sort order changes are written.
     */
    /** Saves several [reorder] lists in one transaction: either all of them are saved or none. */
    suspend fun reorderAll(lists: List<Triple<CategoryKind, Long?, List<Long>>>) {
        db.withTransaction { lists.forEach { (kind, parentId, ids) -> reorder(kind, parentId, ids) } }
    }

    suspend fun reorder(kind: CategoryKind, parentId: Long?, orderedIds: List<Long>) {
        db.withTransaction {
            val siblings = dao.getSiblings(kind.name, parentId)
            if (orderedIds.size != siblings.size || orderedIds.toSet() != siblings.map { it.id }.toSet()) {
                throw IntegrityException("The category list changed. Open Rearrange again.")
            }
            val byId = siblings.associateBy { it.id }
            val now = clock.millis()
            orderedIds.forEachIndexed { index, id ->
                val existing = byId.getValue(id)
                if (existing.sortOrder != index) {
                    val updated = existing.copy(sortOrder = index, updatedAt = now)
                    writer.apply(writer.change("category", updated.uid, false, "EDIT", updated) { dao.update(updated) })
                        .requireAccepted()
                }
            }
        }
    }
}

/** Filter for the transaction list. Null fields mean "any". */
data class TransactionFilter(
    val range: DateRange? = null,
    val type: TransactionType? = null,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val query: String = "",
    val sort: TransactionSort = TransactionSort.NEWEST,
)

enum class TransactionSort(val key: Int, val label: String) {
    NEWEST(0, "Newest first"),
    OLDEST(1, "Oldest first"),
    LARGEST(2, "Largest amount"),
    SMALLEST(3, "Smallest amount"),
}

/** Which version of a stored entry: enough to tell whether entries already read are still the stored ones. */
data class EntryStamp(val id: Long, val updatedAt: Long, val amount: Long)

@Singleton
class TransactionRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val expenseFamily: ExpenseFamilyRepository,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    /** Stock and shopping list work of a save; null (some tests) keeps the links lines have and does nothing else. */
    private val stockSteps: PurchaseStockSteps? = null,
) {
    private val dao = db.transactionDao()
    private val lineDao = db.expenseLineDao()
    private val deletedTransactionUids = ConcurrentHashMap<Long, String>()

    /** "For" share rows removed with a deleted entry, put back by [restore] (Undo). */
    private val deletedShares = ConcurrentHashMap<Long, List<com.homebudget.app.data.db.TransactionMemberEntity>>()

    /** Bill state seen right after a bill transaction was deleted, so Undo can tell if the bill changed since. */
    private data class DeletedBillState(val billVersion: Int, val revertedToDraft: Boolean)
    private val deletedBillStates = ConcurrentHashMap<Long, DeletedBillState>()

    /** Deletes [restore] can still put back. They hold ids of the current data: see [dropReplacedUndos]. */
    private val undoableDeletes: MutableSet<Transaction> = ConcurrentHashMap.newKeySet()

    /** The replacement count the Undo state above belongs to. */
    private var undoReplacements = 0L
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    // Readers below carry each expense's item lines (v6), so FinanceRules.categoryParts sees them.
    fun observeAll(): Flow<List<Transaction>> =
        spaceProvider.current.flatMapLatest { dao.observeInSpaceWithLines(it == Space.PRIVATE) }
            .map { l -> l.map { it.toDomain() } }

    /** Transactions of [space], whatever space is selected now (an export reads the space it started in). */
    fun observeAllInSpace(space: Space): Flow<List<Transaction>> =
        dao.observeInSpaceWithLines(space == Space.PRIVATE).map { l -> l.map { it.toDomain() } }

    /** The stamps of the entries of [space] dated in [range], as stored now (the end is exclusive). */
    suspend fun entryStamps(space: Space, range: DateRange): Set<EntryStamp> =
        dao.getStampsInSpace(
            FloatingTime.toStored(range.start), FloatingTime.toStored(range.endExclusive), space == Space.PRIVATE,
        ).mapTo(HashSet()) { EntryStamp(it.id, it.updatedAt, it.amount) }

    fun observePayees(): Flow<List<String>> =
        spaceProvider.current.flatMapLatest { dao.observePayeesInSpace(it == Space.PRIVATE) }

    /** Shared transactions in [range], whatever space is selected (for the widget and launcher icon). */
    fun observeSharedRange(range: DateRange): Flow<List<Transaction>> =
        dao.observeBetweenInSpaceWithLines(FloatingTime.toStored(range.start), FloatingTime.toStored(range.endExclusive), false)
            .map { l -> l.map { it.toDomain() } }

    fun observeRange(range: DateRange): Flow<List<Transaction>> =
        spaceProvider.current.flatMapLatest {
            dao.observeBetweenInSpaceWithLines(FloatingTime.toStored(range.start), FloatingTime.toStored(range.endExclusive), it == Space.PRIVATE)
        }
            .map { l -> l.map { it.toDomain() } }

    /** True while the current space has at least one transaction in [range]. */
    fun observeHasAnyInRange(range: DateRange): Flow<Boolean> =
        spaceProvider.current.flatMapLatest {
            dao.observeAnyBetweenInSpace(FloatingTime.toStored(range.start), FloatingTime.toStored(range.endExclusive), it == Space.PRIVATE)
        }

    fun observeRecent(limit: Int): Flow<List<Transaction>> =
        spaceProvider.current.flatMapLatest { dao.observeRecentInSpaceWithLines(limit, it == Space.PRIVATE) }
            .map { l -> l.map { it.toDomain() } }

    /** The typed text as part of a LIKE pattern: `%`, `_` and the escape character match only themselves. */
    private fun escapeLike(text: String): String = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    fun observeFiltered(f: TransactionFilter): Flow<List<Transaction>> =
        spaceProvider.current.flatMapLatest {
            dao.observeFilteredInSpace(
                start = f.range?.let { range -> FloatingTime.toStored(range.start) },
                end = f.range?.let { range -> FloatingTime.toStored(range.endExclusive) },
                type = f.type?.name,
                accountId = f.accountId,
                categoryId = f.categoryId,
                query = escapeLike(f.query.trim()),
                sort = f.sort.key,
                privateSpace = it == Space.PRIVATE,
            )
        }.map { l -> l.map { it.toDomain() } }

    /** The transaction with its expense lines (v6), each with its stock item's uid. */
    suspend fun get(id: Long): Transaction? =
        dao.getByIdInSpace(id, privateSpace)?.let { entity ->
            val lines = lineDao.getForTransaction(entity.id)
            entity.toDomain(lines, db.stockItemUids(lines.map { it.stockItemId }, entity.isPrivate))
        }

    suspend fun uid(id: Long): String? = dao.getByIdInSpace(id, privateSpace)?.uid

    suspend fun getForBill(billId: Long): List<Transaction> =
        dao.getForBillInSpace(billId, privateSpace).map { it.toDomain() }

    /**
     * Inserts or updates a transaction after enforcing integrity rules against the current database
     * state (accounts and categories exist, category kind matches the type, transfers are well-formed).
     * Runs in a single database transaction.
     * [cardPayment] (0.5.0 D2.8): the transfer is a Record payment, so its source must be an active Cash, Savings,
     * Current or Other account of the space and its destination an active credit card (checked here, not only by the screen).
     */
    suspend fun save(
        tx: Transaction,
        privateOverride: Boolean? = null,
        memberUids: Set<String> = emptySet(),
        cardPayment: Boolean = false,
    ): Long = (write(tx, privateOverride, memberUids, cardPayment) as PurchaseSaveResult.Saved).id

    /**
     * [save] for the expense form. A new entry is stored under [PurchaseContext.newUid]: when that uid is stored
     * already nothing is written. A new expense also updates the shopping list and returns the list items to
     * ask about.
     */
    suspend fun savePurchase(
        tx: Transaction,
        privateOverride: Boolean? = null,
        memberUids: Set<String> = emptySet(),
        cardPayment: Boolean = false,
        purchase: PurchaseContext,
    ): PurchaseSaveResult = write(tx, privateOverride, memberUids, cardPayment, purchase = purchase)

    /**
     * Whether the entry of [newUid] is saved already; also for a form restored before anything is typed.
     * A half-filled form ([tx] null) never has the same values. In the other space only "saved" is told.
     */
    suspend fun savedCheck(newUid: String, tx: Transaction?, memberUids: Set<String>): SavedCheck = db.withTransaction {
        val found = newUid.takeIf { it.isNotBlank() }?.let { dao.getByUid(it) }
        when {
            found == null -> SavedCheck.NotSaved
            found.isPrivate != privateSpace -> SavedCheck.SameValues
            tx != null && sameValues(found, tx, memberUids) -> SavedCheck.SameValues
            else -> SavedCheck.Different(found.id)
        }
    }

    /**
     * [stored] has what a person can enter as [tx] and [memberUids] give it. Row ids, line uids, times of the
     * record and links that weren't picked are left out. Nothing is validated: what was allowed when saved
     * may no longer be.
     */
    private suspend fun sameValues(
        stored: com.homebudget.app.data.db.TransactionEntity,
        tx: Transaction,
        memberUids: Set<String>,
    ): Boolean {
        val expense = tx.type == TransactionType.EXPENSE
        val transfer = tx.type == TransactionType.TRANSFER
        val category = tx.categoryId.takeIf { !transfer && tx.lines.isEmpty() }
        val sameEntry = stored.type == tx.type && stored.amount == tx.amount && stored.accountId == tx.accountId &&
            stored.toAccountId == tx.toAccountId.takeIf { transfer } && stored.categoryId == category &&
            stored.occurredAt == FloatingTime.toStored(tx.occurredAt) && stored.note == tx.note.trim() &&
            stored.payee == tx.payee.trim() && stored.isRefund == (expense && tx.isRefund) &&
            stored.paymentMethodId == tx.paymentMethodId.takeIf { expense } &&
            stored.purposeId == tx.purposeId.takeIf { expense }
        if (!sameEntry) return false
        val people = db.familyAllocationDao().getTransactionMembers(stored.uid).mapTo(HashSet()) { it.personUid }
        if (people != if (transfer) emptySet<String>() else memberUids) return false

        val rows = lineDao.getForTransaction(stored.id).sortedWith(compareBy({ it.position }, { it.id }))
        if (rows.size != tx.lines.size) return false
        val items = db.stockDao().getAllItems().filter { it.isPrivate == stored.isPrivate }
        val byId = items.associateBy { it.id }
        val byUid = items.associateBy { it.uid }
        // A merge leaves stored lines on the old item, so both sides are compared by the main item.
        fun main(item: com.homebudget.app.data.db.InventoryItemEntity): Long {
            var current = item
            val seen = HashSet<Long>()
            while (seen.add(current.id)) current = current.mergedInto?.let(byId::get) ?: break
            return current.id
        }
        return rows.zip(tx.lines).all { (row, line) ->
            val uid = line.link.itemUid
            // A picked item that no longer exists here was cleared by the save.
            val picked = line.link.picked && (uid == null || uid in byUid)
            val samePick = picked == row.stockPicked &&
                (!picked || uid?.let { main(byUid.getValue(it)) } == row.stockItemId?.let(byId::get)?.let(::main))
            samePick && row.item == line.item.trim() && row.categoryId == line.categoryId &&
                row.amount == line.amount && row.quantityMilli == line.quantityMilli &&
                row.unit == line.unit?.trim()?.ifEmpty { null } && row.packMilli == line.packMilli &&
                row.packUnit?.name == line.packUnit
        }
    }

    /**
     * [save] for the new entry of a repeating cycle. [keptAccounts] and [keptCategory] are what the cycle's stored
     * rule version uses: they stay allowed when archived or retired later. Never take them from [tx].
     */
    internal suspend fun saveRepeating(
        tx: Transaction,
        keptAccounts: Set<Long>,
        keptCategory: Long?,
        privateOverride: Boolean,
        memberUids: Set<String>,
        cardPayment: Boolean = false,
    ): Long {
        require(tx.id == 0L) { "Only a new entry is saved for a repeating cycle" }
        val result = write(tx, privateOverride, memberUids, cardPayment, keptAccounts, keptCategory)
        return (result as PurchaseSaveResult.Saved).id
    }

    /**
     * The body of [save] and [savePurchase]; without [purchase] the result is always [PurchaseSaveResult.Saved].
     * [keptAccounts] and [keptCategory] apply to a new entry only; an edit keeps what the stored entry uses.
     */
    private suspend fun write(
        tx: Transaction,
        privateOverride: Boolean?,
        memberUids: Set<String>,
        cardPayment: Boolean,
        keptAccounts: Set<Long> = emptySet(),
        keptCategory: Long? = null,
        purchase: PurchaseContext? = null,
    ): PurchaseSaveResult = db.withTransaction {
        if (purchase != null && tx.id == 0L) {
            require(purchase.newUid.isNotBlank()) { "A new entry needs its uid" }
            val found = dao.getByUid(purchase.newUid)
            if (found != null) {
                return@withTransaction if (found.isPrivate != privateSpace || sameValues(found, tx, memberUids)) {
                    PurchaseSaveResult.AlreadySaved
                } else {
                    PurchaseSaveResult.SavedDifferently(found.id)
                }
            }
        }
        val previous = if (tx.id == 0L) null else {
            dao.getByIdInSpace(tx.id, privateSpace) ?: throw IntegrityException("Transaction no longer exists")
        }
        // The link to a repeating transaction is set only on create (saveForCycle, postDue); an edit never changes or
        // removes it, so an edited raised entry keeps its cycle Paid and can't be raised twice (review F1).
        val linked = if (previous == null) tx else {
            val badId = tx.recurringId != null && tx.recurringId != previous.recurringId
            val badCycle = tx.recurringCycle != null && tx.recurringCycle != previous.recurringCycle
            if (badId || badCycle) throw IntegrityException("The repeating link of an entry can't be changed.")
            tx.copy(recurringId = previous.recurringId, recurringCycle = previous.recurringCycle)
        }
        val previousLines = previous?.let { lineDao.getForTransaction(it.id) }.orEmpty()
        val normalized = if (previous == null) {
            normalize(linked, keptAccounts, keptCategory)
        } else {
            normalize(linked, previous, previousLines)
        }
        if (cardPayment) requireCardPayment(normalized, keptAccounts)
        // One entry per cycle of a repeating transaction (the unique index is the last guard).
        if (normalized.recurringId != null && normalized.recurringCycle != null) {
            val taken = dao.getForRecurringCycle(normalized.recurringId!!, normalized.recurringCycle!!)
            if (taken != null && taken.id != previous?.id) throw IntegrityException("This item already has a transaction.")
        }
        val now = clock.millis()
        if (previous == null) {
            val built = normalized.copy(createdAt = now, updatedAt = now).toEntity()
                .copy(isPrivate = privateOverride ?: privateSpace)
            val entity = if (purchase == null) built else built.copy(uid = purchase.newUid)
            BillLinks.check(db, old = null, new = entity)
            val waits = writer.willWaitForApproval(entity.isPrivate)
            val bought = purchaseLines(normalized.lines, emptyList(), entity.isPrivate, purchase?.listUidByLine.orEmpty())
            val links = linkLines(bought, entity.isPrivate, MatchReason.NEW_ENTRY, entity.isRefund, waits)
            val lines = lineRows(normalized.lines, transactionId = 0, previous = emptyList(), links = links)
            var insertedId = 0L
            val result = writer.apply(
                writer.change(
                    "transaction", entity.uid, entity.isPrivate, "ADD", TransactionWithLines(entity, lines),
                    month = monthOf(entity),
                    validate = { normalize(normalized, keptAccounts, keptCategory) },
                ) {
                    // One Room transaction (save runs in withTransaction): the expense and its lines together.
                    insertedId = dao.insert(entity)
                    lineDao.insertAll(lines.map { it.copy(transactionId = insertedId) })
                },
            )
            result.requireAccepted()
            expenseFamily.saveTransactionShares(
                transactionUid = entity.uid,
                totalMinor = entity.amount,
                personUids = if (entity.type == TransactionType.TRANSFER) emptySet() else memberUids,
                privateSpace = entity.isPrivate,
                month = monthOf(entity),
            )
            // No list change when the entry goes to a space other than the current one.
            val list = if (purchase != null && bought.isNotEmpty() && entity.isPrivate == privateSpace) {
                stockSteps?.updateList(bought, links, MatchReason.NEW_ENTRY, entity.isRefund, waits)
            } else {
                null
            }
            val id = if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId
            PurchaseSaveResult.Saved(id, list?.update, list?.offer)
        } else {
            val entity = normalized.copy(createdAt = previous.createdAt, updatedAt = now).toEntity()
                .copy(uid = previous.uid, isPrivate = privateOverride ?: previous.isPrivate)
            BillLinks.check(db, old = previous, new = entity)
            val bought = purchaseLines(normalized.lines, previousLines, entity.isPrivate)
            val links = linkLines(
                bought, entity.isPrivate, MatchReason.EDIT, entity.isRefund, writer.willWaitForApproval(entity.isPrivate),
            )
            val lines = lineRows(normalized.lines, transactionId = previous.id, previous = previousLines, links = links)
            writer.apply(
                writer.change(
                    "transaction", entity.uid, entity.isPrivate, "EDIT", TransactionWithLines(entity, lines),
                    month = monthOf(entity),
                    previousMonth = monthOf(previous),
                    validate = { normalize(normalized, previous, previousLines) },
                ) {
                    dao.update(entity)
                    writeLines(previous.id, previousLines, lines)
                },
            ).requireAccepted()
            expenseFamily.saveTransactionShares(
                transactionUid = entity.uid,
                totalMinor = entity.amount,
                personUids = if (entity.type == TransactionType.TRANSFER) emptySet() else memberUids,
                privateSpace = entity.isPrivate,
                month = monthOf(entity),
            )
            PurchaseSaveResult.Saved(normalized.id, list = null, offer = null)
        }
    }

    /**
     * A card payment is a transfer from an active Cash/Savings/Current/Other account to an active credit card (D2.8).
     * A source in [keptAccounts] (the raised repeating entry already uses it) may have been archived since.
     */
    private suspend fun requireCardPayment(tx: Transaction, keptAccounts: Set<Long>) {
        if (tx.type != TransactionType.TRANSFER) throw IntegrityException("A card payment must be a transfer to a credit card.")
        val source = db.accountDao().getByIdInSpace(tx.accountId, privateSpace)
            ?: throw IntegrityException("Account not found")
        if ((source.archived && source.id !in keptAccounts) || source.type !in PAYMENT_SOURCE_TYPES) {
            throw IntegrityException("Pay a card from an active Cash, Savings, Current or Other account.")
        }
        val card = tx.toAccountId?.let { db.accountDao().getByIdInSpace(it, privateSpace) }
            ?: throw IntegrityException("Destination account not found")
        if (card.archived || card.type != AccountType.CREDIT_CARD) {
            throw IntegrityException("A card payment must go to an active credit card.")
        }
    }

    /** Date-time of the latest equal payment in [newAt - 24 hours, newAt], both ends included, or null. */
    suspend fun recentCardPayment(sourceId: Long, cardId: Long, amount: Long, newAt: LocalDateTime): LocalDateTime? {
        val found = dao.latestTransferBetween(
            sourceId, cardId, amount,
            from = FloatingTime.toStored(newAt.minusHours(24)), to = FloatingTime.toStored(newAt),
            privateSpace = privateSpace,
        )
        return found?.let(FloatingTime::fromStored)
    }

    suspend fun memberShares(id: Long): List<ExpenseShare> {
        val entity = dao.getByIdInSpace(id, privateSpace) ?: return emptyList()
        return expenseFamily.transactionShares(entity.uid, privateSpace)
    }

    /**
     * Validates [tx] against the database (without saving) and returns it normalised (trimmed text,
     * irrelevant fields cleared). Throws [IntegrityException] with a user-presentable message.
     */
    suspend fun check(
        tx: Transaction,
        keepAccountIds: Set<Long> = emptySet(),
        keepCategoryId: Long? = null,
    ): Transaction = normalize(tx, keepAccountIds, keepCategoryId)

    private suspend fun normalize(
        tx: Transaction,
        previous: com.homebudget.app.data.db.TransactionEntity?,
        previousLines: List<ExpenseLineEntity> = emptyList(),
    ): Transaction = normalize(
        tx,
        keptAccounts = if (previous == null) emptySet() else setOfNotNull(previous.accountId, previous.toAccountId),
        keptCategory = previous?.categoryId,
        keptLineCategories = previousLines.mapTo(HashSet()) { it.categoryId },
        keptRefund = previous?.isRefund == true,
        stored = previous,
    )

    /**
     * Rows for [lines] of transaction [transactionId]. A line whose uid matches a stored line keeps that
     * row's id; any other line (new, duplicated from another entry, or a repeated uid) gets a fresh uid,
     * so a line never takes over another entry's row.
     */
    private fun lineRows(
        lines: List<ExpenseLine>,
        transactionId: Long,
        previous: List<ExpenseLineEntity>,
        links: List<StoredLink>,
    ): List<ExpenseLineEntity> {
        val previousByUid = previous.associateBy { it.uid }
        val used = HashSet<String>()
        return lines.mapIndexed { index, line ->
            val old = previousByUid[line.uid]?.takeIf { used.add(it.uid) }
            line.toEntity(transactionId, index).copy(
                id = old?.id ?: 0, uid = old?.uid ?: UUID.randomUUID().toString(),
                stockItemId = links[index].itemId, stockPicked = links[index].link.picked,
            )
        }
    }

    /**
     * [lines] as the stock and list steps see them, for an entry of the space [isPrivate]. [stored] are the rows
     * of this same saved entry; a row is taken by one line only, as in [lineRows].
     */
    private suspend fun purchaseLines(
        lines: List<ExpenseLine>,
        stored: List<ExpenseLineEntity>,
        isPrivate: Boolean,
        listUidByLine: Map<String, String> = emptyMap(),
    ): List<PurchaseLine> {
        val itemUids = db.stockItemUids(stored.map { it.stockItemId }, isPrivate)
        val byUid = stored.associateBy { it.uid }
        val used = HashSet<String>()
        return lines.map { line ->
            val old = byUid[line.uid]?.takeIf { used.add(it.uid) }
            PurchaseLine(
                name = line.item,
                categoryId = line.categoryId,
                quantityMilli = line.quantityMilli,
                unit = LineQuantity.unitOf(line.unit),
                pack = packOf(line.packMilli, line.packUnit),
                link = line.link,
                systemAdded = line.systemAdded,
                saved = old?.let {
                    SavedLine(it.item, it.categoryId, storedStockLink(it.stockItemId, it.stockPicked, itemUids[it.stockItemId]))
                },
                listUid = listUidByLine[line.uid],
            )
        }
    }

    /** What to store on [lines]: matched when the stock steps are there, else what they hold already. */
    private suspend fun linkLines(
        lines: List<PurchaseLine>,
        isPrivate: Boolean,
        reason: MatchReason,
        refund: Boolean,
        waits: Boolean,
        moveBulkId: String? = null,
    ): List<StoredLink> = if (lines.isEmpty()) {
        emptyList()
    } else {
        stockSteps?.link(lines, isPrivate, reason, refund, waits, moveBulkId) ?: db.heldStockLinks(lines, isPrivate)
    }

    /** Diffs the stored lines of [transactionId] to [lines]: unchanged uids keep their ids. */
    private suspend fun writeLines(transactionId: Long, previous: List<ExpenseLineEntity>, lines: List<ExpenseLineEntity>) {
        val keep = lines.mapTo(HashSet()) { it.uid }
        lineDao.deleteByIds(previous.filter { it.uid !in keep }.map { it.id })
        lineDao.updateAll(lines.filter { it.id != 0L })
        lineDao.insertAll(lines.filter { it.id == 0L }.map { it.copy(transactionId = transactionId) })
    }

    /**
     * Archived accounts and categories that are no longer used cannot receive new entries.
     * [keptAccounts] and [keptCategory] are what the edited entry already uses: they stay allowed
     * so old entries remain editable. [restoring] skips the check for Undo of a deleted row.
     * [keptRefund]: the edited entry is already a refund, so a bill-linked one saved before this rule
     * stays savable unchanged (or switched off) instead of being blocked.
     * A private entry moved from the shared space keeps its shared accounts ([keptAccounts] only).
     */
    private suspend fun normalize(
        tx: Transaction,
        keptAccounts: Set<Long> = emptySet(),
        keptCategory: Long? = null,
        restoring: Boolean = false,
        keptLineCategories: Set<Long> = emptySet(),
        keptRefund: Boolean = false,
        /** The saved row being edited: its method, account and purpose stay allowed unchanged. */
        stored: com.homebudget.app.data.db.TransactionEntity? = null,
    ): Transaction {
        if (tx.amount <= 0) throw IntegrityException("Amount must be greater than zero")
        if (tx.amount > Money.MAX_AMOUNT) throw IntegrityException("Amount is too large")
        // A new entry (id 0) only ever uses accounts of its own space.
        val movedAccounts = if (tx.id == 0L) emptySet() else keptAccounts
        val sourceAccount = entryAccount(tx.accountId, movedAccounts)
            ?: throw IntegrityException("Account not found")
        if (sourceAccount.archived && !restoring && tx.accountId !in keptAccounts) {
            throw IntegrityException("This account is archived")
        }
        if (tx.type != TransactionType.TRANSFER && sourceAccount.type == AccountType.INVESTMENT) {
            throw IntegrityException("Use a transfer to add or withdraw investment money.")
        }
        val linkedBill = tx.billId
        if (linkedBill != null && db.billDao().getByIdInSpace(linkedBill, privateSpace) == null) {
            throw IntegrityException("Bill not found")
        }
        // A bill's expenses must keep matching its total, so one of them can't become a refund.
        if (tx.billId != null && tx.type == TransactionType.EXPENSE && tx.isRefund && !keptRefund && !restoring) {
            throw IntegrityException("An expense from a bill can't be a refund")
        }
        val linkedRule = tx.recurringId
        if (linkedRule != null && db.recurringDao().getByIdInSpace(linkedRule, privateSpace) == null) {
            throw IntegrityException("Repeating transaction not found")
        }
        if (tx.recurringCycle != null && (linkedRule == null || tx.recurringCycle!! < 0)) {
            throw IntegrityException("A repeating cycle needs its repeating transaction")
        }
        if (tx.note.length > 500 || tx.payee.length > 100) throw IntegrityException("Note or payee is too long")
        // Payment method and purpose: expenses only; income and transfers are cleared below.
        if (tx.type == TransactionType.EXPENSE) {
            if (restoring) {
                db.requireMethodAndPurposeExist(tx.paymentMethodId, tx.purposeId, privateSpace)
            } else {
                db.requireMethodAndPurpose(
                    methodId = tx.paymentMethodId,
                    purposeId = tx.purposeId,
                    accountId = tx.accountId,
                    privateSpace = privateSpace,
                    stored = stored?.let { StoredPair(it.paymentMethodId, it.accountId) },
                    storedPurposeId = stored?.purposeId,
                )
            }
        }
        if (tx.lines.isNotEmpty()) return normalizeWithLines(tx, keptLineCategories, restoring)
        return when (tx.type) {
            TransactionType.TRANSFER -> {
                val to = tx.toAccountId ?: throw IntegrityException("Destination account is required")
                if (to == tx.accountId) throw IntegrityException("Source and destination must be different")
                val destination = entryAccount(to, movedAccounts)
                    ?: throw IntegrityException("Destination account not found")
                if (destination.archived && !restoring && to !in keptAccounts) {
                    throw IntegrityException("This account is archived")
                }
                tx.copy(
                    categoryId = null,
                    isRefund = false,
                    paymentMethodId = null,
                    purposeId = null,
                    note = tx.note.trim(),
                    payee = tx.payee.trim(),
                )
            }
            TransactionType.INCOME, TransactionType.EXPENSE -> {
                val catId = tx.categoryId ?: throw IntegrityException("Category is required")
                val cat = db.categoryDao().getById(catId) ?: throw IntegrityException("Category not found")
                val expected = if (tx.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                if (cat.kind != expected) throw IntegrityException("Category does not match the transaction type")
                // A group under a main group that is no longer used is hidden from pickers too.
                val retired = !cat.active || cat.parentId?.let { db.categoryDao().getById(it)?.active == false } == true
                if (retired && !restoring && catId != keptCategory) {
                    throw IntegrityException("This category is no longer used")
                }
                tx.copy(
                    toAccountId = null,
                    isRefund = tx.type == TransactionType.EXPENSE && tx.isRefund,
                    paymentMethodId = tx.paymentMethodId.takeIf { tx.type == TransactionType.EXPENSE },
                    purposeId = tx.purposeId.takeIf { tx.type == TransactionType.EXPENSE },
                    note = tx.note.trim(),
                    payee = tx.payee.trim(),
                )
            }
        }
    }

    /**
     * The account of an entry: one of the current space, or, for a private entry, a shared account it already has
     * ([keptAccounts]). A shared entry only ever uses shared accounts.
     */
    private suspend fun entryAccount(id: Long, keptAccounts: Set<Long>): AccountEntity? =
        db.accountDao().getByIdInSpace(id, privateSpace)
            ?: if (privateSpace && id in keptAccounts) db.accountDao().getByIdInSpace(id, false) else null

    /**
     * Add items (v6): an expense has either one group or lines, never both; lines add up to the amount,
     * each above 0, each in an active expense group. A line that already had a group which is no longer
     * used may keep it on edit ([keptLineCategories]); Undo ([restoring]) skips that check.
     */
    private suspend fun normalizeWithLines(
        tx: Transaction,
        keptLineCategories: Set<Long>,
        restoring: Boolean,
    ): Transaction {
        ExpenseLineRules.problem(
            isExpense = tx.type == TransactionType.EXPENSE,
            isRefund = tx.isRefund,
            isRepeating = tx.recurringId != null,
            hasOwnGroup = tx.categoryId != null,
            fromBill = tx.billId != null,
            amount = tx.amount,
            lines = tx.lines.map { ExpenseLineRules.Line(it.item, it.amount, it.quantityMilli, it.unit) },
        )?.let { throw IntegrityException(it) }
        val lines = tx.lines.map { line ->
            val item = line.item.trim()
            val unit = line.unit?.trim()?.ifEmpty { null }
            val cat = db.categoryDao().getById(line.categoryId) ?: throw IntegrityException("Category not found")
            if (cat.kind != CategoryKind.EXPENSE) throw IntegrityException("An item's group must be an expense group")
            val retired = !cat.active || cat.parentId?.let { db.categoryDao().getById(it)?.active == false } == true
            if (retired && !restoring && line.categoryId !in keptLineCategories) {
                throw IntegrityException("This category is no longer used")
            }
            requirePackSize(line.packMilli, line.packUnit)
            line.copy(item = item, unit = unit)
        }
        return tx.copy(
            toAccountId = null,
            isRefund = false,
            note = tx.note.trim(),
            payee = tx.payee.trim(),
            lines = lines,
        )
    }

    private fun monthOf(entity: com.homebudget.app.data.db.TransactionEntity): Int =
        YearMonth.from(FloatingTime.fromStored(entity.occurredAt)).toStoredMonth()

    /**
     * Deletes and returns the removed transaction so the UI can offer Undo via [restore]. When it was
     * the last transaction of a posted bill, the bill goes back to draft so it is not shown as counted.
     */
    suspend fun delete(id: Long): Transaction? = db.withTransaction {
        val existing = dao.getByIdInSpace(id, privateSpace) ?: return@withTransaction null
        BillLinks.check(db, old = existing, new = null)
        // Read before the delete: the lines go with the row (CASCADE) and come back on Undo.
        val existingLines = lineDao.getForTransaction(id)
        val result = writer.apply(
            writer.change(
                "transaction", existing.uid, existing.isPrivate, "DELETE", existing,
                deleted = true,
                month = monthOf(existing),
            ) { dao.delete(id) },
        )
        result.requireAccepted()
        val removed = existing.toDomain(
            existingLines, db.stockItemUids(existingLines.map { it.stockItemId }, existing.isPrivate),
        )
        dropReplacedUndos()
        deletedTransactionUids[id] = existing.uid
        undoableDeletes.add(removed)
        deletedBillStates.remove(id)
        deletedShares.remove(id)
        // A pending (not yet approved) delete leaves the row in place, so the bill keeps its state.
        if (result == WriteResult.APPLIED) {
            keepCycleRecorded(existing)
            deletedShares[id] = TransactionShares.deleteFor(db, writer, existing.uid, monthOf(existing))
            existing.billId?.let { billId ->
                db.billDao().getByIdInSpace(billId, existing.isPrivate)?.let { bill ->
                    val reverted = bill.status == BillStatus.POSTED &&
                        dao.getForBillInSpace(billId, existing.isPrivate).isEmpty()
                    if (reverted) writeBillStatus(bill, BillStatus.DRAFT)
                    deletedBillStates[id] = DeletedBillState(billVersion(bill), revertedToDraft = reverted)
                }
            }
        }
        removed
    }

    /**
     * Deleting the entry of a repeating transaction's cycle takes the link with the row but keeps the cycle's
     * RECORDED record, so Automatically add never posts the cycle again (D3.9, row 243). The record is written here
     * only when none exists (entries saved before it was recorded).
     */
    private suspend fun keepCycleRecorded(deleted: com.homebudget.app.data.db.TransactionEntity) {
        val ruleId = deleted.recurringId ?: return
        val cycle = deleted.recurringCycle ?: return
        val recurring = db.recurringDao()
        val rule = recurring.getById(ruleId) ?: return
        if (recurring.getCycle(ruleId, cycle) != null) return
        val now = clock.millis()
        val record = RecurringCycleEntity(ruleId = ruleId, cycle = cycle, state = CycleState.RECORDED, createdAt = now, updatedAt = now)
        writer.apply(
            writer.change(RepeatingHistoryTypes.CYCLE, record.uid, rule.isPrivate, "ADD", record) {
                recurring.insertCycle(record)
            },
        ).requireAccepted()
    }

    /**
     * The entry to restore when [tx] was added by a repeating transaction, with the note for the person, or null
     * when [tx] is restored as it is (D3.9). The link stays only while the cycle is free and the rule is live or the
     * cycle is kept; an entry from before v7 (no cycle) keeps its link while the rule exists.
     */
    private suspend fun relinkOrUnlink(tx: Transaction, isPrivate: Boolean): Pair<Transaction, String>? {
        val ruleId = tx.recurringId ?: return null
        val unlinked = tx.copy(recurringId = null, recurringCycle = null)
        val recurring = db.recurringDao()
        val rule = recurring.getByIdInSpace(ruleId, isPrivate)
            ?: return unlinked to "$UNLINKED_PREFIX its repeating transaction was deleted."
        val cycle = tx.recurringCycle ?: return null
        val taken = dao.getForRecurringCycle(ruleId, cycle)
        if (taken != null && taken.id != tx.id) {
            return unlinked to "$UNLINKED_PREFIX ${cycleDueText(ruleId, cycle, tx)} already has a transaction."
        }
        if (rule.deletedAt != null && recurring.getCycle(ruleId, cycle)?.state != CycleState.KEPT) {
            return unlinked to "$UNLINKED_PREFIX its repeating transaction was deleted."
        }
        return null
    }

    /** "Thu, 10 Dec 2026": the due date of cycle [cycle] of rule [ruleId], else the entry's own date. */
    private suspend fun cycleDueText(ruleId: Long, cycle: Int, tx: Transaction): String {
        val versions = db.recurringDao().getVersions(ruleId).map {
            VersionFacts(
                effectiveFrom = it.effectiveFromCycle, anchorCycle = it.anchorCycle,
                startAt = FloatingTime.fromStored(it.startAt), frequency = it.frequency, interval = it.interval,
                billOffsetDays = it.billOffsetDays, type = it.type, amountMode = it.amountMode, amount = it.amount,
                accountId = it.accountId,
            )
        }
        val date = if (versions.isEmpty()) tx.occurredAt.toLocalDate() else CycleSchedule.due(RuleFacts(ruleId, versions = versions), cycle)
        return date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH))
    }

    /**
     * Re-inserts a previously deleted transaction with its original id and timestamps. A bill that
     * went back to draft on delete is marked posted again; if the bill was posted or changed again
     * in the meantime, Undo is refused so the bill is not counted twice. It is also refused when all
     * data was replaced (backup restore, Clear all data) since the delete: its ids are from the old data.
     * Returns a note for the person, or null (0.5.0 D3.9, body by A5.2): an entry of a repeating transaction is
     * re-linked to its cycle when the cycle is free and the rule live or the cycle kept; otherwise it is restored
     * without the link and the note says why ("Restored without its repeating link: Thu, 10 Dec 2026 already has a
     * transaction." / "Restored without its repeating link: its repeating transaction was deleted.").
     */
    suspend fun restore(tx: Transaction, privateOverride: Boolean = privateSpace): String? {
        var note: String? = null
        db.withTransaction {
            // After a replacement only a delete made since can be undone; a row already put back stays as is.
            if (dropReplacedUndos() > 0 && tx !in undoableDeletes &&
                dao.getByIdInSpace(tx.id, privateSpace)?.createdAt != tx.createdAt
            ) {
                throw IntegrityException("The data was restored or cleared, so undo is no longer possible.")
            }
            val stored = dao.getByIdInSpace(tx.id, privateSpace)
            val missing = stored == null
            // What the entry has, or had when it was deleted here, stays allowed.
            val keptAccounts = when {
                stored != null -> setOfNotNull(stored.accountId, stored.toAccountId)
                tx in undoableDeletes -> setOfNotNull(tx.accountId, tx.toAccountId)
                else -> emptySet()
            }
            val relinked = if (missing) relinkOrUnlink(tx, privateOverride) else null
            val effective = relinked?.first ?: tx
            normalize(effective, keptAccounts, restoring = true)
            if (missing) {
                val billToRepost = effective.billId?.let { billId -> checkBillRestorable(effective, billId, privateOverride) }
                val restored = effective.toEntity()
                val entity = restored.copy(uid = deletedTransactionUids[tx.id] ?: restored.uid, isPrivate = privateOverride)
                // Undo puts the lines back with their original ids and uids (CASCADE removed them).
                // A kept link stays; one whose item is gone, and an unlinked line, are matched by name.
                val bought = purchaseLines(effective.lines, emptyList(), privateOverride)
                    .map { it.copy(saved = SavedLine(it.name, it.categoryId, it.link)) }
                val links = linkLines(
                    bought, privateOverride, MatchReason.UNDO, effective.isRefund,
                    writer.willWaitForApproval(privateOverride),
                )
                val lines = effective.lines.mapIndexed { index, line ->
                    line.toEntity(tx.id, index)
                        .copy(stockItemId = links[index].itemId, stockPicked = links[index].link.picked)
                }
                writer.apply(
                    writer.change(
                        "transaction", entity.uid, entity.isPrivate, "RESTORE", TransactionWithLines(entity, lines),
                        month = monthOf(entity),
                        validate = { normalize(effective, keptAccounts, restoring = true) },
                    ) {
                        dao.insert(entity)
                        lineDao.insertAll(lines)
                    },
                ).requireAccepted()
                billToRepost?.let { writeBillStatus(it, BillStatus.POSTED) }
                deletedShares.remove(tx.id)?.let { TransactionShares.restore(db, writer, it, monthOf(entity)) }
                deletedTransactionUids.remove(tx.id)
                deletedBillStates.remove(tx.id)
                note = relinked?.second
            }
        }
        undoableDeletes.remove(tx)
        return note
    }

    // ---- 0.5.0 Batch A contract (A0.4; bodies by A5.2). ----

    /**
     * Moves entry [id] of the current space to the private space ([toPrivate]) or the shared one (row 224, D3.13):
     * the entry, its For people and item lines; for a bill entry the bill and every entry of it, their lines and
     * people, the kept-bill data and the receipt number; all in one database transaction, History "Moved to private"
     * / "Moved to shared". Refused with an [IntegrityException] carrying the dialog text (the ViewModel checks first):
     * a private account used, a private bill, an entry of a repeating transaction, a paid cycle, a date in a closed
     * month (Q20). Returns [WriteResult.APPLIED], or [WriteResult.PENDING_APPROVAL] for a Reviewer (both directions;
     * nothing moves until the Admin approves).
     */
    suspend fun moveSpace(id: Long, toPrivate: Boolean): WriteResult = db.withTransaction {
        val entry = dao.getByIdInSpace(id, privateSpace) ?: throw IntegrityException("Transaction no longer exists")
        if (entry.isPrivate == toPrivate) {
            throw IntegrityException(if (toPrivate) "This entry is already private." else "This entry is already shared.")
        }
        val identity = writer.currentIdentity()
        if (!toPrivate && identity.appMode == AppMode.SHARED && identity.role == FamilyRole.READ_ONLY) {
            throw IntegrityException("Read-only family members cannot change shared entries.")
        }
        val bill = entry.billId?.let { billId ->
            db.billDao().getByIdInSpace(billId, entry.isPrivate)
                ?: throw IntegrityException("This entry is part of a bill that is not in this space, so it can't be moved.")
        }
        // A bill moves with every entry of it (they are one purchase); a plain entry moves alone.
        val entries = if (bill == null) listOf(entry) else {
            dao.getForBillInSpace(bill.id, entry.isPrivate).let { rows -> if (rows.any { it.id == entry.id }) rows else rows + entry }
        }
        if (entries.any { it.recurringId != null || it.recurringCycle != null }) {
            throw IntegrityException(
                "This entry was added by a repeating transaction. It stays in the same space as the repeating transaction.",
            )
        }
        if (!toPrivate) {
            // A shared entry never uses a private account (the one rule that holds in both directions of this move).
            val accountIds = (entries.flatMap { listOfNotNull(it.accountId, it.toAccountId) } + listOfNotNull(bill?.accountId)).distinct()
            for (accountId in accountIds) {
                val account = db.accountDao().getById(accountId)
                if (account != null && account.isPrivate) {
                    throw IntegrityException("This entry uses a private account (${account.name}). Change the account first.")
                }
            }
        }
        // Closed-month rule (Q20): moving changes both spaces' totals of the month, so a closed month refuses it.
        val months = entries.map { monthOf(it) } + listOfNotNull(bill?.let { billMonth(it) })
        if (months.distinct().any { db.monthLockDao().getByMonth(it) != null }) {
            WriteResult.BLOCKED_MONTH_CLOSED.requireAccepted()
        }
        if (!toPrivate) {
            // Nor a private payment method or purpose: of the entry, of its bill and of each entry of that bill.
            val methodIds = (entries.mapNotNull { it.paymentMethodId } + listOfNotNull(bill?.paymentMethodId)).distinct()
            for (methodId in methodIds) {
                val method = db.paymentMethodDao().getById(methodId)
                if (method != null && method.isPrivate) {
                    throw IntegrityException("This entry uses a private payment method (${method.name}). Change it first.")
                }
            }
            val purposeIds = (entries.mapNotNull { it.purposeId } + listOfNotNull(bill?.purposeId)).distinct()
            for (purposeId in purposeIds) {
                val purpose = db.purposeDao().getById(purposeId)
                if (purpose != null && purpose.isPrivate) {
                    throw IntegrityException("This entry uses a private purpose (${purpose.name}). Change or clear it first.")
                }
            }
        }
        val kind = if (toPrivate) "MAKE_PRIVATE" else "MAKE_SHARED"
        // Space moves are written as shared-space events; a move to shared names its private source (VersionedWriter).
        val source = !toPrivate
        val bulkId = UUID.randomUUID().toString()
        val storedLines = entries.associate { it.id to lineDao.getForTransaction(it.id) }
        val billRows = bill?.let { db.billDao().getItems(it.id) }.orEmpty()
        // A stock link never crosses spaces: the lines are matched again where they go, before anything moves.
        // Nothing of this while the move waits for approval.
        val relinked = if (writer.willWaitForApproval(false)) {
            null
        } else {
            val allRows = storedLines.values.flatten()
            val itemUids = db.stockItemUids(
                allRows.map { it.stockItemId } + billRows.map { it.stockItemId }, entry.isPrivate,
            )
            val moving = allRows.map { row ->
                PurchaseLine(
                    name = row.item,
                    categoryId = row.categoryId,
                    quantityMilli = row.quantityMilli,
                    unit = LineQuantity.unitOf(row.unit),
                    pack = packOf(row.packMilli, row.packUnit?.name),
                    link = storedStockLink(row.stockItemId, row.stockPicked, itemUids[row.stockItemId]),
                    systemAdded = row.systemAdded,
                )
            } + billRows.map { row ->
                val link = storedStockLink(row.stockItemId, row.stockPicked, itemUids[row.stockItemId])
                // A bill line without an item was left out of stock: a move never adds it.
                val leftOutOfStock = link.itemUid == null && !link.picked
                PurchaseLine(
                    name = row.description,
                    categoryId = row.categoryId,
                    quantityMilli = row.quantityMilli,
                    unit = LineQuantity.unitOf(row.unit),
                    pack = packOf(row.packMilli, row.packUnit?.name),
                    link = link,
                    systemAdded = row.systemAdded,
                    excluded = !row.included || bill?.status != BillStatus.POSTED || leftOutOfStock,
                )
            }
            val links = linkLines(moving, toPrivate, MatchReason.MOVE, refund = false, waits = false, moveBulkId = bulkId)
            val expenseLinks = allRows.indices.associate { allRows[it].id to links[it] }
            val billLinks = billRows.indices.associate { billRows[it].id to links[allRows.size + it] }
            expenseLinks to billLinks
        }
        val changes = buildList {
            bill?.let { row ->
                val moved = row.copy(isPrivate = toPrivate)
                add(writer.change("bill", row.uid, false, kind, moved, month = billMonth(row), sourceIsPrivate = source) { db.billDao().update(moved) })
            }
            // Only the bill lines whose link changes get a version of their own, in the destination space.
            for (row in billRows) {
                val link = relinked?.second?.get(row.id) ?: continue
                val line = row.copy(stockItemId = link.itemId, stockPicked = link.link.picked)
                if (line == row) continue
                add(
                    writer.change(
                        "bill_item", row.uid, false, kind, line,
                        month = billMonth(checkNotNull(bill)), sourceIsPrivate = source,
                    ) { db.billDao().updateItem(line) },
                )
            }
            for (row in entries) {
                val moved = row.copy(isPrivate = toPrivate)
                val stored = storedLines.getValue(row.id)
                val lines = stored.map { line ->
                    val link = relinked?.first?.get(line.id) ?: return@map line
                    line.copy(stockItemId = link.itemId, stockPicked = link.link.picked)
                }
                val written: Any = if (lines.isEmpty()) moved else TransactionWithLines(moved, lines)
                add(
                    writer.change("transaction", row.uid, false, kind, written, month = monthOf(row), sourceIsPrivate = source) {
                        dao.update(moved)
                        if (lines != stored) lineDao.updateAll(lines)
                    },
                )
                for (share in db.familyAllocationDao().getTransactionMembers(row.uid)) {
                    val movedShare = share.copy(isPrivate = toPrivate)
                    add(
                        writer.change("transaction_member", share.uid, false, kind, movedShare, month = monthOf(row), sourceIsPrivate = source) {
                            db.familyAllocationDao().updateTransactionMember(movedShare)
                        },
                    )
                }
            }
        }
        val result = writer.applyBulk(changes, bulkId)
        if (result.pendingApproval > 0) WriteResult.PENDING_APPROVAL else WriteResult.APPLIED
    }

    private fun billMonth(bill: BillEntity): Int = YearMonth.from(FloatingTime.fromStored(bill.billDate)).toStoredMonth()

    /**
     * Number of entries dated in [month] in each space, whatever space is selected now (Month close, D5.3: totals stay
     * per space; the confirmation adds "+ N private" while Private mode is off).
     */
    suspend fun monthEntryCounts(month: YearMonth): MonthEntryCounts {
        val start = FloatingTime.toStored(month.atDay(1).atStartOfDay())
        val end = FloatingTime.toStored(month.plusMonths(1).atDay(1).atStartOfDay())
        return MonthEntryCounts(
            sharedCount = dao.observeBetweenInSpace(start, end, false).first().size,
            privateCount = dao.observeBetweenInSpace(start, end, true).first().size,
        )
    }

    /** Forgets every pending Undo once all data was replaced; returns the current replacement count. */
    private fun dropReplacedUndos(): Long {
        val current = DataMaintenanceRepository.replacements(db).value
        if (current != undoReplacements) {
            undoableDeletes.clear()
            deletedTransactionUids.clear()
            deletedShares.clear()
            deletedBillStates.clear()
            undoReplacements = current
        }
        return current
    }

    /**
     * Returns the bill to mark posted again after restoring [tx], or null when the bill keeps its
     * status. Throws when restoring would count the bill twice or no longer matches the bill.
     */
    private suspend fun checkBillRestorable(tx: Transaction, billId: Long, isPrivate: Boolean): BillEntity? {
        val bill = db.billDao().getByIdInSpace(billId, isPrivate) ?: throw IntegrityException("Bill not found")
        val remaining = dao.getForBillInSpace(billId, isPrivate)
        val seen = deletedBillStates[tx.id]
        val changedSince = seen != null && seen.billVersion != billVersion(bill)
        return when (bill.status) {
            BillStatus.POSTED -> {
                // Posting again replaces every line, so a line for the same category means it is counted already.
                val counted = tx.categoryId != null && remaining.any { it.categoryId == tx.categoryId }
                if (changedSince || seen?.revertedToDraft == true || counted) {
                    throw IntegrityException("This bill was posted again, so undo is no longer possible.")
                }
                null
            }
            BillStatus.DRAFT -> {
                if (changedSince || remaining.isNotEmpty()) {
                    throw IntegrityException("This bill was changed, so undo is no longer possible.")
                }
                bill
            }
        }
    }

    /** Changes only the bill status, recording a bill EDIT in history like the bill screen does. */
    private suspend fun writeBillStatus(bill: BillEntity, status: BillStatus) {
        val updated = bill.copy(status = status, updatedAt = clock.millis())
        val month = YearMonth.from(FloatingTime.fromStored(updated.billDate)).toStoredMonth()
        writer.apply(
            writer.change("bill", updated.uid, updated.isPrivate, "EDIT", updated, month = month) {
                db.billDao().update(updated)
            },
        ).requireAccepted()
    }

    private suspend fun billVersion(bill: BillEntity): Int =
        db.entityVersionDao().latestApprovedForSpace("bill", bill.uid, bill.isPrivate)?.version ?: 0

    companion object {
        /** Start of the note [restore] returns when an entry comes back without its repeating link (D3.9). */
        const val UNLINKED_PREFIX = "Restored without its repeating link:"

        /** Add items limits (v6); item text matches a bill line's description limit. */
        const val MAX_LINES = ExpenseLineRules.MAX_LINES
        const val MAX_LINE_ITEM = ExpenseLineRules.MAX_ITEM
    }
}

/** Entries of one month in each space (`TransactionRepository.monthEntryCounts`). */
data class MonthEntryCounts(val sharedCount: Int, val privateCount: Int)

/** Data maintenance operations that touch several tables. */
@Singleton
class DataMaintenanceRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val billImages: BillImageStore,
    private val writer: VersionedWriter,
    /** 0.5.0 row 234: [clearAllData] runs its database and file work here (A5.3). */
    @IoDispatcher private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Deletes every record and bill photo, then restores the default categories (with grocery
     * groups) and Cash account. The database part is atomic.
     */
    suspend fun clearAllData(): Unit = withContext(io) {
        writer.requireAdmin()
        writer.applySystem {
            db.withTransaction {
                deleteAllRows(db)
                insertDefaults(db, clock.millis())
            }
        }
        // Only once the replacement is committed.
        markDataReplaced(db)
        billImages.deleteAllExcept(emptySet())
    }

    /** Goes up each time all data is replaced; anything holding ids from before then must drop them. */
    val dataReplacements: StateFlow<Long> get() = replacements(db)

    companion object {
        private val replacementCounts = WeakHashMap<AppDatabase, MutableStateFlow<Long>>()

        /** The replacement count of [db], shared by every repository over it. */
        fun replacements(db: AppDatabase): MutableStateFlow<Long> =
            synchronized(replacementCounts) { replacementCounts.getOrPut(db) { MutableStateFlow(0L) } }

        /** Call after the database transaction that replaces all data has committed. */
        fun markDataReplaced(db: AppDatabase) = replacements(db).update { it + 1 }

        /** Deletes all rows in child-to-parent order so foreign keys never block. */
        suspend fun deleteAllRows(db: AppDatabase) {
            // v8: the shopping list and the stock records first (they point at stock items and categories).
            db.shoppingDao().deleteAll()
            db.stockDao().deleteAllEvents()
            db.stockDao().deleteAllUse()
            db.stockDao().deleteAllAliases()
            db.stockDao().deleteAllNotStockNames()
            db.investmentValueDao().deleteAll()
            // 0.5.0 row 234: a rule's people go first (they reference people, and people are deleted below). A rule's
            // versions, cycles and pauses are deleted with it (ON DELETE CASCADE) before the accounts and categories
            // they reference are deleted.
            db.recurringDao().deleteAllMembers()
            db.familyAllocationDao().deleteAllTransactionMembers()
            db.familyAllocationDao().deleteAllTagMembers()
            db.familyAllocationDao().deleteAllTags()
            db.familyAllocationDao().deleteAllPeople()
            db.expenseLineDao().deleteAll()
            db.transactionDao().deleteAll()
            db.reminderDao().deleteAll()
            db.recurringDao().deleteAll()
            db.billDao().deleteAllItems()
            db.billDao().deleteAll()
            // After the expense and bill lines that point at them.
            db.stockDao().deleteAllItems()
            // After the transactions and bills; methods before accounts.
            db.paymentMethodDao().deleteAllLinks()
            db.paymentMethodDao().deleteAll()
            db.purposeDao().deleteAll()
            // v8: vouchers and reward programs link to nothing.
            db.voucherDao().deleteAll()
            db.rewardProgramDao().deleteAll()
            db.itemRuleDao().deleteAll()
            db.budgetDao().deleteAll()
            db.accountDao().deleteAll()
            db.categoryDao().deleteGroups()
            db.categoryDao().deleteAll()
            db.entityVersionDao().deleteAll()
            db.monthLockDao().deleteAll()
            db.memberDao().deleteAll()
            db.syncStateDao().deleteAll()
        }

        suspend fun insertDefaults(db: AppDatabase, now: Long) {
            val mains = DefaultData.categories(now)
            db.categoryDao().insertAll(mains)
            val groceries = db.categoryDao().getAll().first { it.name == DefaultData.GROCERIES && it.parentId == null }
            db.categoryDao().insertAll(DefaultData.groceryGroups(groceries.id, now))
            db.accountDao().insertAll(DefaultData.accounts(now))
        }
    }
}
