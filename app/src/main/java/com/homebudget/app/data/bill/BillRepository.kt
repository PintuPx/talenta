package com.homebudget.app.data.bill

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.ItemRuleEntity
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.domain.family.equalShares
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.db.toEntity
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.finance.LineQuantity
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.data.repository.BulkWriteResult
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.TransactionShares
import com.homebudget.app.data.repository.VersionedChange
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteResult
import com.homebudget.app.data.repository.requireAccepted
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillSplit
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.CategorySuggester
import com.homebudget.app.domain.review.SkippedBulkChangeNotice
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.bill.ParsedReceipt
import com.homebudget.app.domain.bill.ReceiptParser
import com.homebudget.app.domain.bill.SensitiveInfo
import com.homebudget.app.domain.model.Bill
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.family.FamilyRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Clock
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** What reading a bill photo produced: parsed fields plus line items with suggested categories. */
data class BillReading(
    val receipt: ParsedReceipt,
    val items: List<BillItem>,
    val sensitiveKinds: Set<SensitiveInfo.Kind> = emptySet(),
)

data class PastCategoryChangeResult(
    val foundEntries: Int,
    val changedEntries: Int,
    val skippedClosedMonths: Int,
    val writeResult: BulkWriteResult,
    /** Entries on bills paid from an investment account, left unchanged until their Paid from is changed. */
    val skippedInvestmentEntries: Int = 0,
    /** The author is the Admin (or the app is in Individual mode): only they can reopen a closed month. */
    val authorCanReopenMonths: Boolean = true,
)

@Singleton
class BillRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val images: BillImageStore,
    private val recognizer: BillTextRecognizer,
    private val writer: VersionedWriter,
    private val expenseFamily: ExpenseFamilyRepository,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    private val dao = db.billDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE
    private val bulkUndos = ConcurrentHashMap<String, PendingBulkUndo>()

    fun observeBills(): Flow<List<Bill>> =
        spaceProvider.current.flatMapLatest { dao.observeAllInSpace(it == Space.PRIVATE) }
            .map { l -> l.map { it.toDomain() } }

    fun observeBill(id: Long): Flow<Bill?> =
        spaceProvider.current.flatMapLatest { dao.observeByIdInSpace(id, it == Space.PRIVATE) }
            .map { it?.toDomain() }

    suspend fun get(id: Long): Bill? = dao.getByIdInSpace(id, privateSpace)?.toDomain()

    suspend fun items(billId: Long): List<BillItem> =
        dao.getItemsInSpace(billId, privateSpace).map { it.toDomain() }

    suspend fun transactionCount(billId: Long): Int =
        db.transactionDao().getForBillInSpace(billId, privateSpace).size

    /** The account and groups a posted bill's entries use now; allowed even if archived or retired later. */
    data class KeptTargets(val accountId: Long?, val categoryIds: Set<Long>)

    suspend fun keptTargets(billId: Long): KeptTargets {
        val bill = dao.getByIdInSpace(billId, privateSpace) ?: return KeptTargets(null, emptySet())
        return keptTargets(bill.id, bill.status, bill.isPrivate)
    }

    private suspend fun keptTargets(billId: Long, status: BillStatus, isPrivate: Boolean): KeptTargets {
        if (status != BillStatus.POSTED) return KeptTargets(null, emptySet())
        val posted = db.transactionDao().getForBillInSpace(billId, isPrivate)
        return KeptTargets(posted.firstOrNull()?.accountId, posted.mapNotNullTo(HashSet()) { it.categoryId })
    }

    /**
     * Creates a draft bill, optionally with a photo already imported by [BillImageStore.import].
     * The bill belongs to [space] (default: the space selected now); if another space is selected when
     * the write runs, it is refused with an [IntegrityException] and nothing is saved.
     */
    suspend fun createDraft(imageFile: String?, accountId: Long?, space: Space? = null): Long {
        val inPrivate = (space ?: spaceProvider.current.value) == Space.PRIVATE
        if (accountId != null && db.accountDao().getByIdInSpace(accountId, inPrivate) == null) {
            throw IntegrityException("Account not found")
        }
        val now = clock.millis()
        val entity = Bill(
            billDate = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES),
            accountId = accountId,
            imageFile = imageFile,
            createdAt = now,
            updatedAt = now,
            // v6: only Scan bill (createFromPhoto) passes a photo here; set once, never changed later.
            scanned = imageFile != null,
        ).toEntity().copy(isPrivate = inPrivate)
        var insertedId = 0L
        val result = writer.apply(
            writer.change(
                "bill", entity.uid, entity.isPrivate, "ADD", entity,
                validate = {
                    if ((spaceProvider.current.value == Space.PRIVATE) != inPrivate) {
                        throw IntegrityException("This entry is not in the currently selected space.")
                    }
                },
            ) { insertedId = dao.insert(entity) },
        )
        result.requireAccepted()
        return if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId
    }

    /**
     * Runs on-device text recognition on the bill photo and turns it into line items with suggested
     * categories. Only the recognised text is stored; items are returned for the user to review.
     */
    suspend fun read(billId: Long): BillReading {
        val bill = dao.getByIdInSpace(billId, privateSpace) ?: throw IntegrityException("Bill not found")
        val file = bill.imageFile?.let(images::file) ?: throw IOException("This bill has no photo")
        val receipt = ReceiptParser.parse(recognizer.recognize(file))
        val sensitiveKinds = SensitiveInfo.find(receipt.text)
        val safeReceipt = receipt.copy(text = SensitiveInfo.mask(receipt.text))
        val updated = bill.copy(ocrText = safeReceipt.text.take(MAX_OCR_TEXT), updatedAt = clock.millis())
        writer.apply(writer.change("bill", updated.uid, updated.isPrivate, "EDIT", updated, month = billMonth(updated)) {
            dao.update(updated)
        }).requireAccepted()

        val categories = db.categoryDao().getAll().map { it.toDomain() }
        val learned = learnedRules()
        val items = receipt.items.mapIndexed { i, item ->
            BillItem(
                billId = billId,
                position = i,
                description = item.description.take(MAX_DESCRIPTION),
                amount = item.amount,
                categoryId = CategorySuggester.suggest(item.description, learned, categories),
            )
        }
        return BillReading(safeReceipt, items, sensitiveKinds)
    }

    suspend fun learnedRules(): Map<String, Long> = db.itemRuleDao().getAll().associate { it.key to it.categoryId }

    suspend fun countPastCategoryMatches(description: String, categoryId: Long, excludeBillId: Long? = null): Int {
        val key = CategorySuggester.key(description)
        if (key.length < 2) return 0
        val currentSpace = privateSpace
        val postedBills = db.billDao().getAll()
            .filter { it.isPrivate == currentSpace && it.status == BillStatus.POSTED }
            .mapTo(HashSet()) { it.id }
        // The app's own Missed item lines are never matched (the same in the two functions below).
        return db.billDao().getAllItems().count { item ->
            item.billId in postedBills && item.billId != excludeBillId && item.included && !item.systemAdded &&
                item.categoryId != categoryId && CategorySuggester.key(item.description) == key
        }
    }

    /**
     * True when a posted bill that Change past entries would regroup is still blocked by a closed month
     * (its own month or one of its entries' months). Read-only; the same test changePastCategories makes.
     */
    suspend fun hasClosedMonthMatches(description: String, categoryId: Long, excludeBillId: Long? = null): Boolean {
        val key = CategorySuggester.key(description)
        if (key.length < 2) return false
        val currentSpace = privateSpace
        val allItems = db.billDao().getAllItems().groupBy { it.billId }
        return db.billDao().getAll()
            .filter { it.id != excludeBillId && it.isPrivate == currentSpace && it.status == BillStatus.POSTED }
            .any { bill ->
                val matches = allItems[bill.id].orEmpty().any {
                    it.included && !it.systemAdded && it.categoryId != categoryId &&
                        CategorySuggester.key(it.description) == key
                }
                matches && (db.transactionDao().getForBillInSpace(bill.id, bill.isPrivate).map { transactionMonth(it) } +
                    billMonth(bill)).distinct().any { db.monthLockDao().getByMonth(it) != null }
            }
    }

    // REVIEW: this rebuilds posted transaction splits and preserves one versioned bulk operation.
    suspend fun changePastCategories(
        description: String,
        categoryId: Long,
        previousCategoryId: Long? = null,
        requireSharedSpace: Boolean = false,
        excludeBillId: Long? = null,
        /** Refuse (before writing anything) when a closed month would make this skip entries; used by Apply on a notice. */
        refuseClosedMonths: Boolean = false,
    ): PastCategoryChangeResult = db.withTransaction {
        val key = CategorySuggester.key(description)
        if (key.length < 2) throw IntegrityException("Item name is too short to change past entries")
        val category = db.categoryDao().getById(categoryId)
            ?: throw IntegrityException("Category not found")
        if (category.kind != CategoryKind.EXPENSE) throw IntegrityException("Category is not an expense group")
        val parentActive = category.parentId?.let { db.categoryDao().getById(it)?.active } != false
        if (!category.active || !parentActive) throw IntegrityException("This group is no longer used. Choose another")

        val currentSpace = privateSpace
        if (requireSharedSpace && currentSpace) {
            throw IntegrityException("Switch off Private mode to apply the skipped family entries.")
        }
        val postedBills = db.billDao().getAll()
            .filter { it.id != excludeBillId && it.isPrivate == currentSpace && it.status == BillStatus.POSTED }
        val allItems = db.billDao().getAllItems().groupBy { it.billId }
        val identity = writer.currentIdentity()
        if (requireSharedSpace && (identity.appMode != AppMode.SHARED || identity.role != FamilyRole.ADMIN)) {
            throw IntegrityException("Only the Family Admin can apply skipped family entries.")
        }
        if (refuseClosedMonths && hasClosedMonthMatches(description, categoryId, excludeBillId)) {
            throw IntegrityException("Reopen the closed months and try again")
        }
        val changes = mutableListOf<VersionedChange>()
        val undoChanges = mutableListOf<VersionedChange>()
        val undoByBill = mutableListOf<BillUndo>()
        var foundEntries = 0
        var skippedEntries = 0
        var skippedInvestment = 0

        postedBills.forEach { bill ->
            val billItems = allItems[bill.id].orEmpty()
            val matching = billItems.filter {
                it.included && !it.systemAdded && it.categoryId != categoryId &&
                    CategorySuggester.key(it.description) == key
            }
            if (matching.isEmpty()) return@forEach
            foundEntries += matching.size
            val month = billMonth(bill)
            val oldTransactions = db.transactionDao().getForBillInSpace(bill.id, bill.isPrivate)
            // The whole bill is skipped when the bill's month or any of its entries' months is closed,
            // so a bill is never regrouped in part.
            val touchedMonths = (oldTransactions.map { transactionMonth(it) } + month).distinct()
            if (touchedMonths.any { db.monthLockDao().getByMonth(it) != null }) {
                skippedEntries += matching.size
                return@forEach
            }
            // A bill paid from an investment account must get another Paid from before its expenses change
            // (the same rule as approve), so it is left out.
            val paidFrom = bill.accountId?.let { db.accountDao().getByIdInSpace(it, bill.isPrivate) }
            if (paidFrom?.type == AccountType.INVESTMENT) {
                skippedInvestment += matching.size
                return@forEach
            }
            // A note still equal to the automatic text of its old lines is refreshed; a typed note is kept.
            val oldAutoNotes = BillSplit.postingLines(billItems.map { it.toDomain() })
                .associate { it.categoryId to BillSplit.note(it) }

            val updatedItems = billItems.map { item ->
                if (item in matching) item.copy(categoryId = categoryId) else item
            }
            val undoStart = undoChanges.size
            matching.forEach { old ->
                val updated = old.copy(categoryId = categoryId)
                changes += writer.change(
                    "bill_item",
                    updated.uid,
                    bill.isPrivate,
                    "EDIT",
                    updated,
                    month = month,
                ) { db.billDao().updateItem(updated) }
                undoChanges += writer.change(
                    "bill_item",
                    old.uid,
                    bill.isPrivate,
                    "UNDO",
                    old,
                    month = month,
                ) { db.billDao().updateItem(old) }
            }

            val oldByCategory = oldTransactions.associateBy { it.categoryId }
            val newLines = BillSplit.postingLines(updatedItems.map { it.toDomain() })
            val newByCategory = newLines.associateBy { it.categoryId }
            // One expense per group, as approve keeps it: when two expenses share a group (an older bill
            // whose expense was regrouped by hand), the first takes the group's amount and the other is
            // removed, so the group is never counted twice.
            val firstInGroup = oldTransactions.groupBy { it.categoryId }.mapValues { it.value.first().id }
            oldTransactions.forEach { old ->
                val line = if (firstInGroup[old.categoryId] == old.id) old.categoryId?.let(newByCategory::get) else null
                if (line == null) {
                    changes += writer.change(
                        "transaction",
                        old.uid,
                        old.isPrivate,
                        "DELETE",
                        old,
                        deleted = true,
                        month = transactionMonth(old),
                    ) { db.transactionDao().delete(old.id) }
                    undoChanges += writer.change(
                        "transaction",
                        old.uid,
                        old.isPrivate,
                        "UNDO",
                        old,
                        month = transactionMonth(old),
                    ) { db.transactionDao().insert(old) }
                    // Its "For" share rows go with it, and come back on Undo (after the entry).
                    db.familyAllocationDao().getTransactionMembers(old.uid).forEach { share ->
                        changes += writer.change(
                            "transaction_member", share.uid, share.isPrivate, "DELETE", share,
                            deleted = true, month = transactionMonth(old),
                        ) { db.familyAllocationDao().deleteTransactionMember(share.id) }
                        undoChanges += writer.change(
                            "transaction_member", share.uid, share.isPrivate, "UNDO", share,
                            month = transactionMonth(old),
                        ) { db.familyAllocationDao().insertTransactionMember(share) }
                    }
                } else {
                    val updated = old.copy(
                        amount = line.amount,
                        note = if (old.note == oldAutoNotes[old.categoryId]) BillSplit.note(line) else old.note,
                        payee = bill.merchant.trim().take(100),
                        updatedAt = clock.millis(),
                    )
                    if (updated.amount != old.amount || updated.note != old.note || updated.payee != old.payee) {
                        changes += writer.change(
                            "transaction",
                            updated.uid,
                            updated.isPrivate,
                            "EDIT",
                            updated,
                            month = transactionMonth(old),
                        ) { db.transactionDao().update(updated) }
                        undoChanges += writer.change(
                            "transaction",
                            old.uid,
                            old.isPrivate,
                            "UNDO",
                            old,
                            month = transactionMonth(old),
                        ) { db.transactionDao().update(old) }
                    }
                }
            }
            newLines.filter { it.categoryId !in oldByCategory }.forEach { line ->
                val accountId = bill.accountId
                    ?: throw IntegrityException("A posted bill has no payment account")
                val now = clock.millis()
                val added = TransactionEntity(
                    type = TransactionType.EXPENSE,
                    amount = line.amount,
                    accountId = accountId,
                    toAccountId = null,
                    categoryId = line.categoryId,
                    isRefund = false,
                    occurredAt = bill.billDate,
                    note = BillSplit.note(line),
                    payee = bill.merchant.trim().take(100),
                    createdAt = now,
                    updatedAt = now,
                    billId = bill.id,
                    isPrivate = bill.isPrivate,
                )
                changes += writer.change(
                    "transaction",
                    added.uid,
                    added.isPrivate,
                    "ADD",
                    added,
                    month = month,
                ) { db.transactionDao().insert(added) }
                undoChanges += writer.change(
                    "transaction",
                    added.uid,
                    added.isPrivate,
                    "UNDO",
                    added,
                    deleted = true,
                    month = month,
                ) {
                    db.transactionDao().getAll().firstOrNull { it.uid == added.uid }?.let {
                        db.transactionDao().delete(it.id)
                    }
                }
                // Undo removes these For rows before the expense.
                val fromCategories = matching.mapNotNullTo(HashSet()) { it.categoryId }
                carriedShares(added, fromCategories, oldTransactions).forEach { share ->
                    changes += writer.change(
                        "transaction_member", share.uid, share.isPrivate, "ADD", share, month = month,
                    ) { db.familyAllocationDao().insertTransactionMember(share) }
                    undoChanges.add(
                        undoChanges.size - 1,
                        writer.change(
                            "transaction_member", share.uid, share.isPrivate, "UNDO", share,
                            deleted = true, month = month,
                        ) {
                            db.familyAllocationDao().getTransactionMember(share.uid)?.let {
                                db.familyAllocationDao().deleteTransactionMember(it.id)
                            }
                        },
                    )
                }
            }
            undoByBill += BillUndo(bill.id, bill.isPrivate, undoChanges.subList(undoStart, undoChanges.size).toList())
        }

        val result = writer.applyBulk(changes)
        resyncShares(changes.filter { it.event.entityType == "transaction" }.map { it.event.entityUid })
        // Only a member's skipped entries need the Admin's notice; the Admin is locked out of closed months too.
        val authorIsAdmin = identity.appMode != AppMode.SHARED || identity.role == FamilyRole.ADMIN
        if (skippedEntries > 0 && !authorIsAdmin) {
            val previousCategory = previousCategoryId?.let { db.categoryDao().getById(it) }
            writer.recordSkippedBulkNotice(
                SkippedBulkChangeNotice(
                    id = UUID.randomUUID().toString(),
                    memberName = identity.displayName,
                    itemDescription = description,
                    previousCategoryId = previousCategory?.id ?: categoryId,
                    previousCategoryName = previousCategory?.name ?: category.name,
                    categoryId = categoryId,
                    categoryName = category.name,
                    skippedEntries = skippedEntries,
                    sourceBillId = excludeBillId,
                ),
            )
        }
        if (changes.isNotEmpty() && (result.applied > 0 || result.pendingApproval > 0)) {
            bulkUndos[result.bulkId] = PendingBulkUndo(undoByBill, DataMaintenanceRepository.replacements(db).value)
        }
        PastCategoryChangeResult(
            foundEntries = foundEntries,
            changedEntries = foundEntries - skippedEntries - skippedInvestment,
            skippedClosedMonths = skippedEntries,
            skippedInvestmentEntries = skippedInvestment,
            authorCanReopenMonths = authorIsAdmin,
            writeResult = result.copy(skippedClosedMonths = result.skippedClosedMonths + skippedEntries),
        )
    }

    /**
     * The For rows of a new group's expense [added]: the people of the old expense(s) its lines came from
     * ([fromCategories]), their union, split for the new amount. Used by Change past entries and by
     * re-approve; an expense that already exists keeps its own people and gets none from here.
     */
    private suspend fun carriedShares(
        added: TransactionEntity,
        fromCategories: Set<Long>,
        oldTransactions: List<TransactionEntity>,
    ): List<TransactionMemberEntity> {
        val personUids = oldTransactions.filter { it.categoryId in fromCategories }
            .flatMapTo(HashSet()) { old ->
                db.familyAllocationDao().getTransactionMembers(old.uid).map { it.personUid }
            }
        if (personUids.isEmpty()) return emptyList()
        val people = db.familyAllocationDao().getPeople().filter { it.uid in personUids }
        val amounts = equalShares(added.amount, people.size)
        return people.mapIndexed { index, person ->
            TransactionMemberEntity(
                transactionUid = added.uid,
                personUid = person.uid,
                shareAmount = amounts[index],
                isPrivate = added.isPrivate,
            )
        }
    }

    /**
     * Undo of Change past entries. A bill whose month (or an entry's month) was closed since is left as it
     * is, whole, as the change itself would leave it; [BulkWriteResult.skippedClosedMonths] counts its
     * entries so the caller can say that nothing, or only part, was undone.
     */
    // REVIEW: undo creates inverse versions and cancels only requests that are still pending.
    suspend fun undoPastCategoryChange(bulkId: String): BulkWriteResult = db.withTransaction {
        val undo = bulkUndos[bulkId] ?: throw IntegrityException("Undo is no longer available")
        // Restore or Clear all data since the change: its rows are from the old data.
        if (undo.replacements != DataMaintenanceRepository.replacements(db).value) {
            bulkUndos.remove(bulkId)
            throw IntegrityException("The data was restored or cleared, so undo is no longer possible.")
        }
        val originalVersions = db.entityVersionDao().getForBulk(bulkId)
        db.entityVersionDao().deletePendingBulk(bulkId)
        val approvedEntities = originalVersions
            .filter { it.status == "APPROVED" }
            .mapTo(HashSet()) { it.entityType to it.entityUid }
        val changes = mutableListOf<VersionedChange>()
        var skippedEntries = 0
        undo.bills.forEach { bill ->
            val revert = bill.changes.filter { (it.event.entityType to it.event.entityUid) in approvedEntities }
            if (revert.isEmpty()) return@forEach
            val months = revert.flatMap { listOfNotNull(it.month, it.previousMonth) } +
                db.transactionDao().getForBillInSpace(bill.billId, bill.isPrivate).map { transactionMonth(it) }
            if (months.distinct().any { db.monthLockDao().getByMonth(it) != null }) {
                skippedEntries += revert.count { it.event.entityType == "bill_item" }.coerceAtLeast(1)
                return@forEach
            }
            changes += revert
        }
        val result = writer.applyBulk(changes)
        resyncShares(changes.filter { it.event.entityType == "transaction" }.map { it.event.entityUid })
        bulkUndos.remove(bulkId)
        result.copy(skippedClosedMonths = result.skippedClosedMonths + skippedEntries)
    }

    /**
     * Keeps family member shares equal to their transaction amount after a bill regroup or its undo
     * changed that amount; otherwise the shares no longer add up and the backup fails validation.
     * Uses the same people, so saveTransactionShares recomputes the exact Long split.
     */
    private suspend fun resyncShares(transactionUids: List<String>) {
        if (transactionUids.isEmpty()) return
        val wanted = transactionUids.toHashSet()
        db.transactionDao().getAll().filter { it.uid in wanted }.forEach { tx ->
            val shares = expenseFamily.transactionShares(tx.uid, tx.isPrivate)
            if (shares.isEmpty() || shares.sumOf { it.amount } == tx.amount) return@forEach
            expenseFamily.saveTransactionShares(
                transactionUid = tx.uid,
                totalMinor = tx.amount,
                personUids = shares.mapTo(HashSet()) { it.personUid },
                privateSpace = tx.isPrivate,
                month = transactionMonth(tx),
            )
        }
    }

    private data class PendingBulkUndo(val bills: List<BillUndo>, val replacements: Long)

    private data class BillUndo(val billId: Long, val isPrivate: Boolean, val changes: List<VersionedChange>)

    suspend fun rememberCategory(description: String, categoryId: Long) = db.withTransaction {
        val key = CategorySuggester.key(description)
        if (key.length < 2) throw IntegrityException("Item name is too short to learn a group")
        val category = db.categoryDao().getById(categoryId) ?: throw IntegrityException("Category not found")
        if (category.kind != CategoryKind.EXPENSE) throw IntegrityException("Category is not an expense group")
        // Item rules are shared with the household; the Private space learns none.
        if (privateSpace) return@withTransaction
        val rules = db.itemRuleDao()
        val existing = rules.get(key)
        val updated = ItemRuleEntity(
            key = key,
            categoryId = categoryId,
            useCount = if (existing?.categoryId == categoryId) existing.useCount + 1 else 1,
            updatedAt = clock.millis(),
        )
        val saved = existing?.let { updated.copy(uid = it.uid) } ?: updated
        writer.apply(
            writer.change("item_rule", saved.uid, false, if (existing == null) "ADD" else "EDIT", saved) {
                rules.upsert(saved)
            },
        ).requireAccepted()
    }

    /** Saves the bill fields and replaces its line items. Only drafts can be saved without approving. */
    suspend fun saveDraft(bill: Bill, items: List<BillItem>) = db.withTransaction {
        val existing = dao.getByIdInSpace(bill.id, privateSpace) ?: throw IntegrityException("Bill not found")
        if (existing.status == BillStatus.POSTED) {
            throw IntegrityException("This bill has already been added. Use \"Update transactions\" to save changes.")
        }
        writeBill(bill.copy(status = BillStatus.DRAFT, imageFile = existing.imageFile, ocrText = existing.ocrText, createdAt = existing.createdAt), items)
    }

    /**
     * Approves the bill: saves it, replaces any transactions previously created from it with one
     * expense per category (see [BillSplit]), and remembers each item's category for next time.
     * Everything happens in one database transaction. Returns the number of transactions created.
     */
    suspend fun approve(
        bill: Bill,
        items: List<BillItem>,
        preserveLearnedKeys: Set<String> = emptySet(),
    ): Int = db.withTransaction {
        val existing = dao.getByIdInSpace(bill.id, privateSpace) ?: throw IntegrityException("Bill not found")
        val categories = db.categoryDao().getAll().map { it.toDomain() }.associateBy { it.id }
        val accountEntity = bill.accountId?.let { db.accountDao().getByIdInSpace(it, privateSpace) }
        val accountId = accountEntity?.id
        // Older rows stay editable: a posted bill keeps the account and groups its current entries use.
        val kept = keptTargets(existing.id, existing.status, existing.isPrivate)
        BillSplit.problems(
            items, accountId, categories,
            accountArchived = accountEntity != null && accountEntity.archived && accountId != kept.accountId,
            keptCategoryIds = kept.categoryIds,
            accountIsInvestment = accountEntity?.type == AccountType.INVESTMENT,
        ).firstOrNull()?.let { throw IntegrityException(it) }

        val now = clock.millis()
        val txDao = db.transactionDao()
        // Read before the bill's lines are rewritten: the old automatic notes decide which notes were typed.
        val oldTransactions = txDao.getForBillInSpace(bill.id, existing.isPrivate)
        val oldItems = if (existing.status == BillStatus.POSTED) {
            dao.getItemsInSpace(bill.id, existing.isPrivate).map { it.toDomain() }
        } else emptyList()
        val oldAutoNotes = BillSplit.postingLines(oldItems).associate { it.categoryId to BillSplit.note(it) }
        val oldItemsById = oldItems.associateBy { it.id }
        writeBill(
            bill.copy(status = BillStatus.POSTED, imageFile = existing.imageFile, ocrText = existing.ocrText, createdAt = existing.createdAt),
            items,
        )
        val lines = BillSplit.postingLines(items)
        // Re-approve updates the bill's expenses in place, one per group: same group -> same expense (id,
        // uid, For people, a typed note); a new group -> a new expense; a group with no lines left -> its
        // expense and its share rows are deleted.
        val pool = oldTransactions.groupBy { it.categoryId }.mapValues { it.value.toMutableList() }
        val edited = mutableListOf<String>()
        lines.forEach { line ->
            val match = pool[line.categoryId]?.removeFirstOrNull()
            if (match != null) {
                val updated = match.copy(
                    // A bill's expense is always a plain expense (an older row may carry a refund flag).
                    type = TransactionType.EXPENSE,
                    isRefund = false,
                    toAccountId = null,
                    recurringId = null,
                    amount = line.amount,
                    accountId = accountId!!,
                    occurredAt = FloatingTime.toStored(bill.billDate),
                    note = if (match.note == oldAutoNotes[line.categoryId]) BillSplit.note(line) else match.note,
                    payee = bill.merchant.trim().take(100),
                    updatedAt = now,
                )
                if (updated != match.copy(updatedAt = now)) {
                    writer.apply(
                        writer.change(
                            "transaction", updated.uid, updated.isPrivate, "EDIT", updated,
                            month = transactionMonth(updated), previousMonth = transactionMonth(match),
                        ) { txDao.update(updated) },
                    ).requireAccepted()
                    edited += updated.uid
                }
                return@forEach
            }
            val transaction = TransactionEntity(
                    type = TransactionType.EXPENSE,
                    amount = line.amount,
                    accountId = accountId!!,
                    toAccountId = null,
                    categoryId = line.categoryId,
                    isRefund = false,
                    occurredAt = FloatingTime.toStored(bill.billDate),
                    note = BillSplit.note(line),
                    payee = bill.merchant.trim().take(100),
                    createdAt = now,
                    updatedAt = now,
                    billId = bill.id,
                    isPrivate = existing.isPrivate,
                )
            writer.apply(
                writer.change(
                    "transaction", transaction.uid, transaction.isPrivate, "ADD", transaction,
                    month = transactionMonth(transaction),
                ) { txDao.insert(transaction) },
            ).requireAccepted()
            // Lines moved here from another group bring that expense's For people, as Change past entries does.
            val movedFrom = items.filter { it.included && it.categoryId == line.categoryId }
                .mapNotNullTo(HashSet()) { item ->
                    oldItemsById[item.id]?.takeIf { it.included && it.categoryId != line.categoryId }?.categoryId
                }
            carriedShares(transaction, movedFrom, oldTransactions).forEach { share ->
                writer.apply(
                    writer.change(
                        "transaction_member", share.uid, share.isPrivate, "ADD", share,
                        month = transactionMonth(transaction),
                    ) { db.familyAllocationDao().insertTransactionMember(share) },
                ).requireAccepted()
            }
        }
        pool.values.flatten().forEach { leftover ->
            writer.apply(
                writer.change(
                    "transaction", leftover.uid, leftover.isPrivate, "DELETE", leftover,
                    deleted = true, month = transactionMonth(leftover),
                ) { txDao.delete(leftover.id) },
            ).requireAccepted()
            TransactionShares.deleteFor(db, writer, leftover.uid, transactionMonth(leftover))
        }
        resyncShares(edited)

        val rules = db.itemRuleDao()
        // The app's Missed item line is not the user's item, so it teaches no rule.
        if (!existing.isPrivate) items.filter { it.included && !it.systemAdded && it.categoryId != null }.forEach { item ->
            val key = CategorySuggester.key(item.description)
            if (key.length >= 2 && key !in preserveLearnedKeys) {
                val previous = rules.get(key)
                val count = previous?.takeIf { it.categoryId == item.categoryId }?.useCount ?: 0
                val updated = ItemRuleEntity(
                    key = key,
                    categoryId = item.categoryId!!,
                    useCount = count + 1,
                    updatedAt = now,
                )
                val rule = previous?.let { updated.copy(uid = it.uid) } ?: updated
                writer.apply(
                    writer.change("item_rule", rule.uid, false, if (previous == null) "ADD" else "EDIT", rule) {
                        rules.upsert(rule)
                    },
                ).requireAccepted()
            }
        }
        lines.size
    }

    /**
     * Keep for warranty on its own: sets or clears (Stop keeping) the keep-until date of a saved bill
     * without touching its lines or expenses, so a posted bill can stop being kept and then be deleted.
     * Recorded in History like any bill change; closed months apply. A Reviewer's change on a shared bill
     * returns [WriteResult.PENDING_APPROVAL]: the stored bill is unchanged until the Admin approves.
     */
    suspend fun setKeepUntil(billId: Long, keepUntil: java.time.LocalDateTime?): WriteResult = db.withTransaction {
        val existing = dao.getByIdInSpace(billId, privateSpace) ?: throw IntegrityException("Bill not found")
        val bill = existing.toDomain()
        if (keepUntil != null && keepUntil.toLocalDate() < bill.billDate.toLocalDate()) {
            throw IntegrityException("The keep-until date can't be before the bill date.")
        }
        val updated = bill.copy(keepUntil = keepUntil, updatedAt = clock.millis()).toEntity()
            .copy(uid = existing.uid, isPrivate = existing.isPrivate, scanned = existing.scanned)
        if (updated == existing.copy(updatedAt = updated.updatedAt)) return@withTransaction WriteResult.APPLIED
        writer.apply(
            writer.change("bill", updated.uid, updated.isPrivate, "EDIT", updated, month = billMonth(updated)) {
                dao.update(updated)
            },
        ).also { it.requireAccepted() }
    }

    /** Removes a bill's photo file (after the database change that deleted the bill has committed). */
    fun deleteStoredPhoto(name: String?) = images.delete(name)

    /**
     * Deletes the bill, its line items, the transactions created from it and its photo. A delete that waits
     * for the Admin's approval keeps the photo: approving removes it, rejecting leaves the bill as it was.
     */
    suspend fun delete(billId: Long): Int {
        var image: String? = null
        val removed = db.withTransaction {
            val bill = dao.getByIdInSpace(billId, privateSpace) ?: return@withTransaction 0
            if (bill.keepUntil != null) throw IntegrityException(KEPT_FOR_WARRANTY)
            val transactions = db.transactionDao().getForBillInSpace(billId, bill.isPrivate)
            transactions.forEach { transaction ->
                writer.apply(
                    writer.change(
                        "transaction", transaction.uid, transaction.isPrivate, "DELETE", transaction,
                        deleted = true, month = transactionMonth(transaction),
                    ) { db.transactionDao().delete(transaction.id) },
                ).requireAccepted()
                TransactionShares.deleteFor(db, writer, transaction.uid, transactionMonth(transaction))
            }
            dao.getItemsInSpace(billId, bill.isPrivate).forEach { item ->
                writer.apply(
                    // Bill lines inherit their bill's space; recording them as shared would leak private lines.
                    writer.change("bill_item", item.uid, bill.isPrivate, "DELETE", item, deleted = true) {
                        dao.deleteItem(item.id)
                    },
                ).requireAccepted()
            }
            val result = writer.apply(
                writer.change("bill", bill.uid, bill.isPrivate, "DELETE", bill, deleted = true, month = billMonth(bill)) {
                    dao.delete(billId)
                },
            )
            result.requireAccepted()
            if (result == WriteResult.APPLIED) image = bill.imageFile
            transactions.size
        }
        images.delete(image)
        return removed
    }

    private suspend fun writeBill(bill: Bill, items: List<BillItem>) {
        val existing = dao.getByIdInSpace(bill.id, privateSpace) ?: throw IntegrityException("Bill not found")
        val receipt = bill.receiptNumber?.trim()?.ifEmpty { null }
        if (receipt != null && receipt.length > MAX_RECEIPT_NUMBER) {
            throw IntegrityException("A receipt number has at most $MAX_RECEIPT_NUMBER characters")
        }
        val keptUntil = bill.keepUntil
        if (keptUntil != null && keptUntil.toLocalDate() < bill.billDate.toLocalDate()) {
            throw IntegrityException("The keep-until date can't be before the bill date.")
        }
        val updatedBill = bill.copy(
            merchant = bill.merchant.trim().take(100),
            receiptNumber = receipt,
            updatedAt = clock.millis(),
        ).toEntity().copy(
            uid = existing.uid,
            isPrivate = existing.isPrivate,
            // Set once when Scan bill creates the bill and never changed (it decides the bill card).
            scanned = existing.scanned,
        )
        writer.apply(
            writer.change("bill", updatedBill.uid, updatedBill.isPrivate, "EDIT", updatedBill, month = billMonth(updatedBill), previousMonth = billMonth(existing)) {
                dao.update(updatedBill)
            },
        ).requireAccepted()

        val oldItems = dao.getItemsInSpace(bill.id, existing.isPrivate).associateBy { it.id }
        val retainedIds = mutableSetOf<Long>()
        items.forEachIndexed { index, item ->
            val old = oldItems[item.id]
            if (item.id != 0L && old == null) throw IntegrityException("A bill line no longer exists")
            val unit = item.unit?.trim()?.ifEmpty { null }
            LineQuantity.problem(item.quantityMilli, unit)?.let { throw IntegrityException(it) }
            val entity = item.copy(
                id = old?.id ?: 0,
                billId = bill.id,
                position = index,
                description = item.description.trim().take(MAX_DESCRIPTION),
                unit = unit,
            ).toEntity().let { fresh ->
                if (old == null) fresh else fresh.copy(uid = old.uid)
            }
            if (old != null) retainedIds += old.id
            val kind = if (old == null) "ADD" else "EDIT"
            writer.apply(
                // Bill lines inherit their bill's space; recording them as shared would leak private lines.
                writer.change("bill_item", entity.uid, existing.isPrivate, kind, entity) {
                    if (old == null) dao.insertItem(entity) else dao.updateItem(entity)
                },
            ).requireAccepted()
        }
        oldItems.values.filter { it.id !in retainedIds }.forEach { item ->
            writer.apply(
                writer.change("bill_item", item.uid, existing.isPrivate, "DELETE", item, deleted = true) {
                    dao.deleteItem(item.id)
                },
            ).requireAccepted()
        }
    }

    private fun billMonth(bill: BillEntity): Int {
        val month = YearMonth.from(FloatingTime.fromStored(bill.billDate))
        return month.year * 100 + month.monthValue
    }

    private fun billMonth(bill: Bill): Int = bill.billDate.year * 100 + bill.billDate.monthValue

    private fun transactionMonth(transaction: TransactionEntity): Int =
        YearMonth.from(FloatingTime.fromStored(transaction.occurredAt)).year * 100 +
            FloatingTime.fromStored(transaction.occurredAt).monthValue

    companion object {
        const val MAX_DESCRIPTION = 80
        const val MAX_OCR_TEXT = 20_000
        const val MAX_RECEIPT_NUMBER = 30
        const val KEPT_FOR_WARRANTY = "This bill is kept for warranty. Tap Stop keeping first."
        const val PART_OF_A_BILL =
            "This expense is part of a bill. Remove its lines in Edit bill, or delete the whole bill in Bills."
    }
}
