package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.CategoryEntity
import com.homebudget.app.data.db.DefaultData
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.TransactionWithLines
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.db.toEntity
import com.homebudget.app.data.db.toStoredMonth
import com.homebudget.app.data.settings.DefaultAccountStore
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.finance.DateRange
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
import com.homebudget.app.domain.money.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.WeakHashMap
import java.time.Clock
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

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

@Singleton
class AccountRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    private val defaults: DefaultAccountStore = InMemoryDefaultAccountStore(),
) {
    private val dao = db.accountDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    private fun usableAsDefault(e: AccountEntity) = !e.archived && e.type != AccountType.INVESTMENT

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

    suspend fun setDefaultAccount(id: Long) {
        val e = dao.getByIdInSpace(id, privateSpace) ?: throw IntegrityException("Account no longer exists")
        if (e.archived) throw IntegrityException("An archived account cannot be the default")
        if (e.type == AccountType.INVESTMENT) throw IntegrityException("An investment account cannot be the default")
        defaults.setUid(spaceProvider.current.value, e.uid)
    }

    suspend fun clearDefaultAccount() {
        defaults.setUid(spaceProvider.current.value, null)
    }

    fun observeAccounts(): Flow<List<Account>> =
        spaceProvider.current.flatMapLatest { dao.observeInSpace(it == Space.PRIVATE) }
            .map { list -> list.map { it.toDomain() } }

    /** Ledger balance before applying any saved investment valuation. */
    fun observeLedgerBalances(): Flow<Map<Long, Long>> =
        combine(
            observeAccounts(),
            spaceProvider.current.flatMapLatest { db.transactionDao().observeInSpace(it == Space.PRIVATE) },
        ) { accounts, txns ->
            FinanceRules.accountBalances(accounts, txns.map { it.toDomain() })
        }

    /** Latest saved investment values replace ledger balances for account and total-balance displays. */
    fun observeBalances(): Flow<Map<Long, Long>> =
        combine(
            observeLedgerBalances(),
            spaceProvider.current.flatMapLatest { db.investmentValueDao().observeLatestInSpace(it == Space.PRIVATE) },
        ) { ledger, values ->
            ledger + values.associate { it.accountId to it.valueMinor }
        }

    suspend fun save(account: Account): Long {
        val name = account.name.trim()
        if (name.isEmpty()) throw IntegrityException("Account name is required")
        if (name.length > MAX_REPOSITORY_NAME) throw IntegrityException("Account name is too long")
        if (kotlin.math.abs(account.openingBalance) > Money.MAX_AMOUNT) throw IntegrityException("Opening balance is too large")
        if (account.type == AccountType.INVESTMENT && account.openingBalance < 0) {
            throw IntegrityException("Investment contributions cannot start below zero.")
        }
        val now = clock.millis()
        return if (account.id == 0L) {
            val entity = AccountEntity(
                name = name, type = account.type, openingBalance = account.openingBalance,
                includeInTotal = account.includeInTotal, archived = account.archived,
                sortOrder = dao.nextSortOrderInSpace(privateSpace), createdAt = now, updatedAt = now,
                isPrivate = privateSpace,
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
            val updated = existing.copy(
                name = name, type = account.type, openingBalance = account.openingBalance,
                includeInTotal = account.includeInTotal, archived = account.archived, updatedAt = now,
            )
            writer.apply(
                writer.change(
                    "account",
                    updated.uid,
                    updated.isPrivate,
                    "EDIT",
                    updated,
                    validate = {
                        if (existing.type != AccountType.INVESTMENT &&
                            account.type == AccountType.INVESTMENT &&
                            db.transactionDao().countNonTransferForAccountInSpace(account.id, existing.isPrivate) > 0
                        ) {
                            throw IntegrityException("An account with income or expense history cannot become an investment account.")
                        }
                        if (existing.type == AccountType.INVESTMENT &&
                            account.type != AccountType.INVESTMENT &&
                            db.investmentValueDao().getAll().any { it.accountId == account.id }
                        ) {
                            throw IntegrityException("This investment has saved values and must remain an investment account.")
                        }
                    },
                ) { dao.update(updated) },
            )
                .requireAccepted()
            account.id
        }
    }

    suspend fun setArchived(id: Long, archived: Boolean) {
        val e = dao.getByIdInSpace(id, privateSpace) ?: return
        val updated = e.copy(archived = archived, updatedAt = clock.millis())
        writer.apply(writer.change("account", updated.uid, updated.isPrivate, "EDIT", updated) { dao.update(updated) })
            .requireAccepted()
    }

    /** Deletes an account only if no transaction references it. Returns false if it is in use. */
    suspend fun deleteIfUnused(id: Long): Boolean = db.withTransaction {
        if (db.transactionDao().countForAccountInSpace(id, privateSpace) > 0 ||
            db.billDao().countForAccountInSpace(id, privateSpace) > 0 ||
            db.recurringDao().countForAccountInSpace(id, privateSpace) > 0 ||
            db.investmentValueDao().getAll().any { it.accountId == id }
        ) return@withTransaction false
        val account = dao.getByIdInSpace(id, privateSpace) ?: return@withTransaction false
        writer.apply(
            writer.change("account", account.uid, account.isPrivate, "DELETE", account, deleted = true) {
                dao.delete(id)
            },
        ).requireAccepted()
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
                parentId = category.parentId,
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
                // Expense lines (v6) use a group too, so they count as transactions of this category.
                if (db.transactionDao().countForCategory(category.id) > 0 ||
                    db.expenseLineDao().countForCategory(category.id) > 0
                ) {
                    throw IntegrityException("A category that has transactions cannot change between income and expense")
                }
                if (dao.countChildren(category.id) > 0) {
                    throw IntegrityException("A main group with groups cannot change between income and expense")
                }
            }
            val updated = existing.copy(
                name = name, kind = category.kind, iconKey = category.iconKey,
                colorArgb = category.colorArgb, active = category.active, updatedAt = now,
                parentId = category.parentId,
            )
            writer.apply(writer.change("category", updated.uid, false, "EDIT", updated) { dao.update(updated) })
                .requireAccepted()
            category.id
        }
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

@Singleton
class TransactionRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val expenseFamily: ExpenseFamilyRepository,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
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

    fun observeFiltered(f: TransactionFilter): Flow<List<Transaction>> =
        spaceProvider.current.flatMapLatest {
            dao.observeFilteredInSpace(
                start = f.range?.let { range -> FloatingTime.toStored(range.start) },
                end = f.range?.let { range -> FloatingTime.toStored(range.endExclusive) },
                type = f.type?.name,
                accountId = f.accountId,
                categoryId = f.categoryId,
                query = f.query.trim(),
                sort = f.sort.key,
                privateSpace = it == Space.PRIVATE,
            )
        }.map { l -> l.map { it.toDomain() } }

    /** The transaction with its expense lines (v6). */
    suspend fun get(id: Long): Transaction? =
        dao.getByIdInSpace(id, privateSpace)?.let { it.toDomain(lineDao.getForTransaction(it.id)) }

    suspend fun uid(id: Long): String? = dao.getByIdInSpace(id, privateSpace)?.uid

    suspend fun getForBill(billId: Long): List<Transaction> =
        dao.getForBillInSpace(billId, privateSpace).map { it.toDomain() }

    /**
     * Inserts or updates a transaction after enforcing integrity rules against the current database
     * state (accounts and categories exist, category kind matches the type, transfers are well-formed).
     * Runs in a single database transaction.
     */
    suspend fun save(
        tx: Transaction,
        privateOverride: Boolean? = null,
        memberUids: Set<String> = emptySet(),
    ): Long = db.withTransaction {
        val previous = if (tx.id == 0L) null else {
            dao.getByIdInSpace(tx.id, privateSpace) ?: throw IntegrityException("Transaction no longer exists")
        }
        val previousLines = previous?.let { lineDao.getForTransaction(it.id) }.orEmpty()
        val normalized = normalize(tx, previous, previousLines)
        val now = clock.millis()
        if (previous == null) {
            val entity = normalized.copy(createdAt = now, updatedAt = now).toEntity()
                .copy(isPrivate = privateOverride ?: privateSpace)
            BillLinks.check(db, old = null, new = entity)
            val lines = lineRows(normalized.lines, transactionId = 0, previous = emptyList())
            var insertedId = 0L
            val result = writer.apply(
                writer.change(
                    "transaction", entity.uid, entity.isPrivate, "ADD", TransactionWithLines(entity, lines),
                    month = monthOf(entity),
                    validate = { normalize(normalized) },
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
            if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId
        } else {
            val entity = normalized.copy(createdAt = previous.createdAt, updatedAt = now).toEntity()
                .copy(uid = previous.uid, isPrivate = privateOverride ?: previous.isPrivate)
            BillLinks.check(db, old = previous, new = entity)
            val lines = lineRows(normalized.lines, transactionId = previous.id, previous = previousLines)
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
            normalized.id
        }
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
    ): List<ExpenseLineEntity> {
        val previousByUid = previous.associateBy { it.uid }
        val used = HashSet<String>()
        return lines.mapIndexed { index, line ->
            val old = previousByUid[line.uid]?.takeIf { used.add(it.uid) }
            line.toEntity(transactionId, index).copy(id = old?.id ?: 0, uid = old?.uid ?: UUID.randomUUID().toString())
        }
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
     */
    private suspend fun normalize(
        tx: Transaction,
        keptAccounts: Set<Long> = emptySet(),
        keptCategory: Long? = null,
        restoring: Boolean = false,
        keptLineCategories: Set<Long> = emptySet(),
        keptRefund: Boolean = false,
    ): Transaction {
        if (tx.amount <= 0) throw IntegrityException("Amount must be greater than zero")
        if (tx.amount > Money.MAX_AMOUNT) throw IntegrityException("Amount is too large")
        val sourceAccount = db.accountDao().getByIdInSpace(tx.accountId, privateSpace)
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
        if (tx.note.length > 500 || tx.payee.length > 100) throw IntegrityException("Note or payee is too long")
        if (tx.lines.isNotEmpty()) return normalizeWithLines(tx, keptLineCategories, restoring)
        return when (tx.type) {
            TransactionType.TRANSFER -> {
                val to = tx.toAccountId ?: throw IntegrityException("Destination account is required")
                if (to == tx.accountId) throw IntegrityException("Source and destination must be different")
                val destination = db.accountDao().getByIdInSpace(to, privateSpace)
                    ?: throw IntegrityException("Destination account not found")
                if (destination.archived && !restoring && to !in keptAccounts) {
                    throw IntegrityException("This account is archived")
                }
                tx.copy(categoryId = null, isRefund = false, note = tx.note.trim(), payee = tx.payee.trim())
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
                    note = tx.note.trim(),
                    payee = tx.payee.trim(),
                )
            }
        }
    }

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
        val removed = existing.toDomain(existingLines)
        dropReplacedUndos()
        deletedTransactionUids[id] = existing.uid
        undoableDeletes.add(removed)
        deletedBillStates.remove(id)
        deletedShares.remove(id)
        // A pending (not yet approved) delete leaves the row in place, so the bill keeps its state.
        if (result == WriteResult.APPLIED) {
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
     * Re-inserts a previously deleted transaction with its original id and timestamps. A bill that
     * went back to draft on delete is marked posted again; if the bill was posted or changed again
     * in the meantime, Undo is refused so the bill is not counted twice. It is also refused when all
     * data was replaced (backup restore, Clear all data) since the delete: its ids are from the old data.
     */
    suspend fun restore(tx: Transaction, privateOverride: Boolean = privateSpace) {
        db.withTransaction {
            // After a replacement only a delete made since can be undone; a row already put back stays as is.
            if (dropReplacedUndos() > 0 && tx !in undoableDeletes &&
                dao.getByIdInSpace(tx.id, privateSpace)?.createdAt != tx.createdAt
            ) {
                throw IntegrityException("The data was restored or cleared, so undo is no longer possible.")
            }
            normalize(tx, restoring = true)
            if (dao.getByIdInSpace(tx.id, privateSpace) == null) {
                val billToRepost = tx.billId?.let { billId -> checkBillRestorable(tx, billId, privateOverride) }
                val restored = tx.toEntity()
                val entity = restored.copy(uid = deletedTransactionUids[tx.id] ?: restored.uid, isPrivate = privateOverride)
                // Undo puts the lines back with their original ids and uids (CASCADE removed them).
                val lines = tx.lines.mapIndexed { index, line -> line.toEntity(tx.id, index) }
                writer.apply(
                    writer.change(
                        "transaction", entity.uid, entity.isPrivate, "RESTORE", TransactionWithLines(entity, lines),
                        month = monthOf(entity),
                        validate = { normalize(tx, restoring = true) },
                    ) {
                        dao.insert(entity)
                        lineDao.insertAll(lines)
                    },
                ).requireAccepted()
                billToRepost?.let { writeBillStatus(it, BillStatus.POSTED) }
                deletedShares.remove(tx.id)?.let { TransactionShares.restore(db, writer, it, monthOf(entity)) }
                deletedTransactionUids.remove(tx.id)
                deletedBillStates.remove(tx.id)
            }
        }
        undoableDeletes.remove(tx)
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
        /** Add items limits (v6); item text matches a bill line's description limit. */
        const val MAX_LINES = ExpenseLineRules.MAX_LINES
        const val MAX_LINE_ITEM = ExpenseLineRules.MAX_ITEM
    }
}

/** Data maintenance operations that touch several tables. */
@Singleton
class DataMaintenanceRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val billImages: BillImageStore,
    private val writer: VersionedWriter,
) {
    /**
     * Deletes every record and bill photo, then restores the default categories (with grocery
     * groups) and Cash account. The database part is atomic.
     */
    suspend fun clearAllData() {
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
            db.investmentValueDao().deleteAll()
            db.familyAllocationDao().deleteAllTransactionMembers()
            db.familyAllocationDao().deleteAllTagMembers()
            db.familyAllocationDao().deleteAllTags()
            db.familyAllocationDao().deleteAllPeople()
            db.expenseLineDao().deleteAll()
            db.transactionDao().deleteAll()
            db.recurringDao().deleteAll()
            db.billDao().deleteAllItems()
            db.billDao().deleteAll()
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
