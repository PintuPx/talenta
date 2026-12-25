package com.homebudget.app.data.bill

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.ItemRuleEntity
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.data.repository.requireMethodAndPurpose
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
import com.homebudget.app.domain.bill.BillOrientation
import com.homebudget.app.data.repository.requireAccepted
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillSplit
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.CategorySuggester
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.payment.StoredPair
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.homebudget.app.data.db.storedStockLink
import com.homebudget.app.data.repository.PurchaseLine
import com.homebudget.app.data.repository.PurchaseStockSteps
import com.homebudget.app.data.repository.StoredLink
import com.homebudget.app.data.repository.heldStockLinks
import com.homebudget.app.data.repository.packOf
import com.homebudget.app.data.repository.requirePackSize
import com.homebudget.app.data.repository.stockItemUids
import com.homebudget.app.data.repository.storedStockLinks
import com.homebudget.app.domain.inventory.MatchReason
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.domain.inventory.SavedLine
import com.homebudget.app.domain.shopping.BillApproval

/** What reading a bill photo produced: parsed fields plus line items with suggested categories. */
data class BillReading(
    val receipt: ParsedReceipt,
    val items: List<BillItem>,
    val sensitiveKinds: Set<SensitiveInfo.Kind> = emptySet(),
    /** The saved photo was turned, so anything showing it must load it again. */
    val photoTurned: Boolean = false,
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
    /** Entries of bills left whole because a stock purchase date would change (Edit bill still changes them). */
    val skippedStockEntries: Int = 0,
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
    /** As for TransactionRepository: null (some tests) keeps the links lines have and does nothing else. */
    private val stockSteps: PurchaseStockSteps? = null,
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

    suspend fun items(billId: Long): List<BillItem> {
        val inPrivate = privateSpace
        val rows = dao.getItemsInSpace(billId, inPrivate)
        val itemUids = db.stockItemUids(rows.map { it.stockItemId }, inPrivate)
        return rows.map { it.toDomain(itemUids[it.stockItemId]) }
    }

    suspend fun transactionCount(billId: Long): Int =
        db.transactionDao().getForBillInSpace(billId, privateSpace).size

    /**
     * The account and groups a posted bill's entries use now, and the bill's stored payment method and purpose;
     * allowed even if archived, inactive or retired later.
     */
    data class KeptTargets(
        val accountId: Long?,
        val categoryIds: Set<Long>,
        val paymentMethodId: Long? = null,
        val purposeId: Long? = null,
    )

    suspend fun keptTargets(billId: Long): KeptTargets {
        val bill = dao.getByIdInSpace(billId, privateSpace) ?: return KeptTargets(null, emptySet())
        return keptTargets(bill)
    }

    private suspend fun keptTargets(bill: BillEntity): KeptTargets {
        if (bill.status != BillStatus.POSTED) return KeptTargets(null, emptySet())
        val posted = db.transactionDao().getForBillInSpace(bill.id, bill.isPrivate)
        return KeptTargets(
            posted.firstOrNull()?.accountId,
            posted.mapNotNullTo(HashSet()) { it.categoryId },
            bill.paymentMethodId,
            bill.purposeId,
        )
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
     *
     * With [turn] null, a bill lying sideways or upside down is detected and the saved photo is turned
     * upright. A [turn] (degrees clockwise) is the user's own choice: the photo is turned by exactly that.
     * The saved photo changes only when the bill's write is applied (not for a closed month, or while a
     * change waits for the Admin).
     *
     * @throws PhotoTurnException if the photo can't be turned or replaced.
     */
    suspend fun read(billId: Long, turn: Int? = null): BillReading {
        val bill = dao.getByIdInSpace(billId, privateSpace) ?: throw IntegrityException("Bill not found")
        val name = bill.imageFile ?: throw IOException("This bill has no photo")
        val file = images.file(name) ?: throw IOException("This bill has no photo")
        val shot = if (turn == null) readUpright(name, file) else readTurned(name, turn)
        try {
            return storeReading(billId, bill, name, shot)
        } finally {
            // Gone already when it replaced the saved photo.
            shot.turned?.delete()
        }
    }

    /** What was recognised, and the turned photo it was recognised on (null: the saved one). */
    private class Shot(val lines: List<OcrLine>, val turned: File?)

    private suspend fun readTurned(name: String, degrees: Int): Shot {
        val copy = try {
            images.rotatedCopy(name, degrees)
        } catch (e: IOException) {
            throw PhotoTurnException(e)
        }
        var keep = false
        try {
            return Shot(recognizer.recognize(copy), copy).also { keep = true }
        } catch (e: OutOfMemoryError) {
            throw PhotoTurnException(IOException("The turned photo could not be read", e))
        } finally {
            if (!keep) copy.delete()
        }
    }

    /**
     * Reads the saved photo and, only when that reading is sideways or too poor to judge, turned copies of
     * it ([BillOrientation]). The reading with the most upright letters wins.
     */
    private suspend fun readUpright(name: String, file: File): Shot {
        var best = Shot(recognizer.recognize(file), null)
        var bestLetters = BillOrientation.uprightLetters(best.lines)
        val correction = BillOrientation.correction(best.lines)
        val turns = when (correction) {
            null -> BillOrientation.TRIALS
            0 -> emptyList()
            else -> listOf(correction)
        }
        var finished = false
        try {
            for (degrees in turns) {
                val shot = try {
                    readTurned(name, degrees)
                } catch (e: IOException) {
                    continue // The first reading still stands.
                }
                val letters = BillOrientation.uprightLetters(shot.lines)
                // A guess among trials also needs enough text, so noise never turns a photo.
                if (letters > bestLetters && (correction != null || letters >= BillOrientation.MIN_LETTERS)) {
                    best.turned?.delete()
                    best = shot
                    bestLetters = letters
                } else {
                    shot.turned?.delete()
                }
            }
            finished = true
        } finally {
            if (!finished) best.turned?.delete()
        }
        return best
    }

    private suspend fun storeReading(billId: Long, bill: BillEntity, name: String, shot: Shot): BillReading {
        val receipt = ReceiptParser.parse(shot.lines)
        val sensitiveKinds = SensitiveInfo.find(receipt.text)
        val safeReceipt = receipt.copy(text = SensitiveInfo.mask(receipt.text))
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

        // Not cancellable: a cancelled caller must not roll the text back after the photo has moved.
        val photoTurned = withContext(NonCancellable) {
            db.withTransaction {
                // Loaded again: the bill may have changed while the text was recognised.
                val current = dao.getByIdInSpace(billId, bill.isPrivate) ?: throw IntegrityException("Bill not found")
                val updated = current.copy(ocrText = safeReceipt.text.take(MAX_OCR_TEXT), updatedAt = clock.millis())
                val written = writer.apply(writer.change("bill", updated.uid, updated.isPrivate, "EDIT", updated, month = billMonth(updated)) {
                    dao.update(updated)
                })
                written.requireAccepted()
                val turned = shot.turned?.takeIf { written == WriteResult.APPLIED }
                // Last step: a failed move rolls back the text and its History version.
                if (turned != null) {
                    try {
                        images.replace(name, turned)
                    } catch (e: IOException) {
                        throw PhotoTurnException(e)
                    }
                }
                turned != null
            }
        }
        return BillReading(safeReceipt, items, sensitiveKinds, photoTurned = photoTurned)
    }

    suspend fun learnedRules(): Map<String, Long> = db.itemRuleDao().getAll().associate { it.key to it.categoryId }

    suspend fun countPastCategoryMatches(description: String, categoryId: Long, excludeBillId: Long? = null): Int {
        val key = CategorySuggester.key(description)
        if (key.length < 2) return 0
        return pastCategoryMatches(key, categoryId, excludeBillId, privateSpace).size
    }

    /**
     * The lines Change past entries matches: included lines of posted bills of one space, not in [excludeBillId]
     * and not already in [categoryId]. The app's own Missed item lines are never matched. SQL only narrows the
     * lines to read; [CategorySuggester.key] decides.
     */
    private suspend fun pastCategoryMatches(
        key: String,
        categoryId: Long,
        excludeBillId: Long?,
        inPrivate: Boolean,
    ): List<BillItemEntity> {
        // The key's words in order, whatever stands between them. key() leaves no LIKE wildcard in a word;
        // escaping keeps the pattern literal if its rule ever changes.
        val pattern = key.split(' ').joinToString("%", prefix = "%", postfix = "%") { word ->
            word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        }
        return db.billDao().getPastCategoryCandidates(inPrivate, categoryId, excludeBillId, pattern)
            .filter { CategorySuggester.key(it.description) == key }
    }

    /** The bills of [lines], by id. */
    private suspend fun billsOf(lines: List<BillItemEntity>): List<BillEntity> =
        lines.map { it.billId }.distinct().sorted().chunked(MAX_IN_LIST).flatMap { db.billDao().getByIds(it) }

    /**
     * True when a posted bill that Change past entries would regroup is still blocked by a closed month
     * (its own month or one of its entries' months). Read-only; the same test changePastCategories makes.
     */
    suspend fun hasClosedMonthMatches(description: String, categoryId: Long, excludeBillId: Long? = null): Boolean {
        val key = CategorySuggester.key(description)
        if (key.length < 2) return false
        return billsOf(pastCategoryMatches(key, categoryId, excludeBillId, privateSpace))
            .any { bill ->
                (db.transactionDao().getForBillInSpace(bill.id, bill.isPrivate).map { transactionMonth(it) } +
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
        // Only the bills with a matching line, each with all of its lines.
        val postedBills = billsOf(pastCategoryMatches(key, categoryId, excludeBillId, currentSpace))
        val allItems = postedBills.map { it.id }.chunked(MAX_IN_LIST)
            .flatMap { db.billDao().getItemsForBills(it) }
            .groupBy { it.billId }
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
        var skippedStock = 0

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
            if (changesPurchaseDates(bill, billItems, updatedItems, oldTransactions)) {
                skippedStock += matching.size
                return@forEach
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
                    paymentMethodId = bill.paymentMethodId,
                    purposeId = bill.purposeId,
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
                    db.transactionDao().getByUid(added.uid)?.let {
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
            undoByBill += BillUndo(
                billId = bill.id,
                restoredCategoryIds = matching.mapNotNullTo(HashSet()) { it.categoryId },
                changes = undoChanges.subList(undoStart, undoChanges.size).toList(),
            )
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
            // Read after every write of this change: Undo compares the rows with this.
            val bills = undoByBill.map { it.copy(after = billState(it.billId, it.transactionUids)) }
            bulkUndos[result.bulkId] = PendingBulkUndo(bills, DataMaintenanceRepository.replacements(db).value)
        }
        PastCategoryChangeResult(
            foundEntries = foundEntries,
            changedEntries = foundEntries - skippedEntries - skippedInvestment - skippedStock,
            skippedClosedMonths = skippedEntries,
            skippedInvestmentEntries = skippedInvestment,
            authorCanReopenMonths = authorIsAdmin,
            skippedStockEntries = skippedStock,
            writeResult = result.copy(skippedClosedMonths = result.skippedClosedMonths + skippedEntries),
        )
    }

    /**
     * True when regrouping [items] as [updated] would give a stock-linked line of [bill] another purchase date,
     * or make it start or stop counting. A line's purchase is the first expense of its group (not a refund);
     * the change keeps the first expense of a group and dates a new one as the bill.
     */
    private fun changesPurchaseDates(
        bill: BillEntity,
        items: List<BillItemEntity>,
        updated: List<BillItemEntity>,
        oldTransactions: List<TransactionEntity>,
    ): Boolean {
        fun counts(entry: TransactionEntity) = entry.type == TransactionType.EXPENSE && !entry.isRefund
        val before = oldTransactions.filter(::counts).groupBy { it.categoryId }
            .mapValues { group -> group.value.minOf { it.occurredAt } }
        val first = oldTransactions.groupBy { it.categoryId }.mapValues { it.value.first() }
        val after: Map<Long?, Long?> = BillSplit.postingLines(updated.map { it.toDomain() }).associate { line ->
            val kept = first[line.categoryId]
            line.categoryId to if (kept == null) bill.billDate else kept.takeIf(::counts)?.occurredAt
        }
        return items.indices.any { i ->
            val item = items[i]
            item.stockItemId != null && item.included && !item.systemAdded &&
                before[item.categoryId] != after[updated[i].categoryId]
        }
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
     * Undo of Change past entries, whole or not at all. Before anything is written, every bill it would write to
     * must still be as the change left it ([BillState]) and none of its months may be closed; else an
     * [IntegrityException] says why, and neither the rows nor the pending requests change. Other bills and
     * entries don't matter.
     */
    // REVIEW: undo creates inverse versions and cancels only requests that are still pending.
    suspend fun undoPastCategoryChange(bulkId: String): BulkWriteResult = db.withTransaction {
        val undo = bulkUndos[bulkId] ?: throw IntegrityException("Undo is no longer available.")
        // Restore or Clear all data since the change: its rows are from the old data.
        if (undo.replacements != DataMaintenanceRepository.replacements(db).value) {
            bulkUndos.remove(bulkId)
            throw IntegrityException("The data was restored or cleared, so undo is no longer possible.")
        }
        val approvedEntities = db.entityVersionDao().getForBulk(bulkId)
            .filter { it.status == "APPROVED" }
            .mapTo(HashSet()) { it.entityType to it.entityUid }
        // A bill whose part of the change is only waiting for approval has no row to put back.
        val reverts = undo.bills.mapNotNull { bill ->
            val revert = bill.changes.filter { (it.event.entityType to it.event.entityUid) in approvedEntities }
            if (revert.isEmpty()) null else bill to revert
        }
        reverts.forEach { (bill, _) ->
            // A group that was deleted, or became an income group, can't take its lines back.
            val groupGone = bill.restoredCategoryIds.any { db.categoryDao().getById(it)?.kind != CategoryKind.EXPENSE }
            if (groupGone || billState(bill.billId, bill.transactionUids) != bill.after) {
                throw IntegrityException(UNDO_REFUSED_CHANGED)
            }
        }
        val months = reverts.flatMap { (bill, revert) ->
            revert.flatMap { listOfNotNull(it.month, it.previousMonth) } +
                db.transactionDao().getForBill(bill.billId).map { transactionMonth(it) } +
                listOfNotNull(db.billDao().getById(bill.billId)?.let { billMonth(it) })
        }
        if (months.distinct().any { db.monthLockDao().getByMonth(it) != null }) {
            throw IntegrityException(UNDO_REFUSED_MONTH_CLOSED)
        }
        db.entityVersionDao().deletePendingBulk(bulkId)
        val changes = reverts.flatMap { it.second }
        val result = try {
            writer.applyBulk(changes)
        } catch (e: SQLiteConstraintException) {
            // Something an old row points at was deleted since. The transaction rolls back.
            throw IntegrityException(UNDO_REFUSED_CHANGED)
        }
        resyncShares(changes.filter { it.event.entityType == "transaction" }.map { it.event.entityUid })
        bulkUndos.remove(bulkId)
        result
    }

    /**
     * The rows of bill [billId] in either space: the bill, its lines, its expenses and the For rows of those
     * expenses and of [changedUids] (expenses the change removed). `updatedAt` is left out, as are the bill's
     * keep-until date and read text: Undo writes no bill row, and neither affects what it puts back.
     */
    private suspend fun billState(billId: Long, changedUids: Set<String>): BillState {
        val transactions = db.transactionDao().getForBill(billId)
        val uids = (changedUids + transactions.map { it.uid }).sorted()
        return BillState(
            bill = db.billDao().getById(billId)?.copy(updatedAt = 0, keepUntil = null, ocrText = null),
            items = db.billDao().getItems(billId),
            transactions = transactions.map { it.copy(updatedAt = 0) },
            shares = uids.flatMap { db.familyAllocationDao().getTransactionMembers(it) }.sortedBy { it.id },
        )
    }

    /**
     * Keeps family member shares equal to their transaction amount after a bill regroup or its undo
     * changed that amount; otherwise the shares no longer add up and the backup fails validation.
     * Uses the same people, so saveTransactionShares recomputes the exact Long split.
     */
    private suspend fun resyncShares(transactionUids: List<String>) {
        if (transactionUids.isEmpty()) return
        // Both spaces, in id order.
        val transactions = transactionUids.distinct().chunked(MAX_IN_LIST)
            .flatMap { db.transactionDao().getByUids(it) }
            .sortedBy { it.id }
        transactions.forEach { tx ->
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

    private data class BillUndo(
        val billId: Long,
        /** The groups Undo puts lines back into. */
        val restoredCategoryIds: Set<Long>,
        val changes: List<VersionedChange>,
        /** Set once the whole change is written. */
        val after: BillState? = null,
    ) {
        val transactionUids: Set<String>
            get() = changes.filter { it.event.entityType == "transaction" }.mapTo(HashSet()) { it.event.entityUid }
    }

    private data class BillState(
        val bill: BillEntity?,
        val items: List<BillItemEntity>,
        val transactions: List<TransactionEntity>,
        val shares: List<TransactionMemberEntity>,
    )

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
        // A draft is not matched: each line keeps what it holds, by the item's row id.
        val links = db.storedStockLinks(items.map { it.link }, existing.isPrivate)
        writeBill(bill.copy(status = BillStatus.DRAFT, imageFile = existing.imageFile, ocrText = existing.ocrText, createdAt = existing.createdAt), items, links)
    }

    /**
     * The stored lines of an approved bill of the current space by item id, left-out ones included, for
     * `StockRepository.preview`. Empty for a draft and for a bill that is gone or in the other space.
     */
    suspend fun savedLines(billId: Long): Map<Long, SavedLine> = db.withTransaction {
        val bill = dao.getByIdInSpace(billId, privateSpace)
        if (bill == null || bill.status != BillStatus.POSTED) return@withTransaction emptyMap<Long, SavedLine>()
        savedLines(
            dao.getItemsInSpace(billId, bill.isPrivate),
            db.transactionDao().getForBillInSpace(billId, bill.isPrivate),
            bill.isPrivate,
        )
    }

    /**
     * The lines of [items] to ask about before [approve] adds them to stock, when an approved bill is edited.
     * Empty for a draft and when the change will wait for approval. It writes nothing.
     */
    suspend fun stockQuestion(bill: Bill, items: List<BillItem>): List<StockQuestionLine> = db.withTransaction {
        val existing = dao.getByIdInSpace(bill.id, privateSpace) ?: throw IntegrityException("Bill not found")
        val steps = stockSteps
        if (steps == null || existing.status != BillStatus.POSTED || writer.willWaitForApproval(existing.isPrivate)) {
            return@withTransaction emptyList<StockQuestionLine>()
        }
        val stored = dao.getItemsInSpace(bill.id, existing.isPrivate)
        val expenses = db.transactionDao().getForBillInSpace(bill.id, existing.isPrivate)
        steps.question(purchaseLines(items, stored, expenses, existing.isPrivate), existing.isPrivate, bill.billDate)
    }

    /**
     * Approves the bill: saves it, replaces any transactions previously created from it with one
     * expense per category (see [BillSplit]), and remembers each item's category for next time.
     * Everything happens in one database transaction. Returns the number of transactions, and on a first approval
     * the shopping list items the lines match.
     *
     * Approving an approved bill again adds no line to stock by itself: of the lines [stockQuestion] returns,
     * only those whose index in [items] is in [addToStock] are added. It is ignored for a draft.
     */
    suspend fun approve(
        bill: Bill,
        items: List<BillItem>,
        preserveLearnedKeys: Set<String> = emptySet(),
        addToStock: Set<Int> = emptySet(),
    ): BillApproval = db.withTransaction {
        val existing = dao.getByIdInSpace(bill.id, privateSpace) ?: throw IntegrityException("Bill not found")
        val categories = db.categoryDao().getAll().map { it.toDomain() }.associateBy { it.id }
        val accountEntity = bill.accountId?.let { billAccount(it, existing.accountId) }
        val accountId = accountEntity?.id
        // Older rows stay editable: a posted bill keeps the account and groups its current entries use.
        val kept = keptTargets(existing)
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
        val oldRows = if (existing.status == BillStatus.POSTED) {
            dao.getItemsInSpace(bill.id, existing.isPrivate)
        } else emptyList()
        val oldItems = oldRows.map { it.toDomain() }
        val oldAutoNotes = BillSplit.postingLines(oldItems).associate { it.categoryId to BillSplit.note(it) }
        val oldItemsById = oldItems.associateBy { it.id }
        // Stock links first, so the lines are written with them; a later refusal rolls new items back.
        val waits = writer.willWaitForApproval(existing.isPrivate)
        val reason = if (existing.status == BillStatus.POSTED) MatchReason.BILL_EDIT else MatchReason.BILL_APPROVAL
        val bought = purchaseLines(items, oldRows, oldTransactions, existing.isPrivate)
        val links = stockSteps?.link(
            bought, existing.isPrivate, reason, waitsForApproval = waits,
            addToStock = addToStock, purchaseAt = bill.billDate,
        ) ?: db.heldStockLinks(bought, existing.isPrivate)
        writeBill(
            bill.copy(status = BillStatus.POSTED, imageFile = existing.imageFile, ocrText = existing.ocrText, createdAt = existing.createdAt),
            items,
            links,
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
                    // The bill's choice, none included, replaces one changed on a single expense.
                    paymentMethodId = bill.paymentMethodId,
                    purposeId = bill.purposeId,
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
                    paymentMethodId = bill.paymentMethodId,
                    purposeId = bill.purposeId,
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
        val offer = stockSteps?.updateList(bought, links, reason, waitsForApproval = waits)?.offer
        BillApproval(lines.size, offer)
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

    /**
     * The account a saved bill is paid from: one of the current space, or, for a private bill, the shared account
     * it already has ([storedAccountId], read from the database), as a moved entry keeps its own.
     */
    private suspend fun billAccount(id: Long, storedAccountId: Long?): AccountEntity? =
        db.accountDao().getByIdInSpace(id, privateSpace)
            ?: if (privateSpace && id == storedAccountId) db.accountDao().getByIdInSpace(id, false) else null

    /** [items] of a saved bill as the stock and list steps see them; [stored] are its approved rows. */
    private suspend fun purchaseLines(
        items: List<BillItem>,
        stored: List<BillItemEntity>,
        expenses: List<TransactionEntity>,
        isPrivate: Boolean,
    ): List<PurchaseLine> {
        val saved = savedLines(stored, expenses, isPrivate)
        return items.map { item ->
            PurchaseLine(
                name = item.description.trim().take(MAX_DESCRIPTION),
                categoryId = item.categoryId,
                quantityMilli = item.quantityMilli,
                unit = LineQuantity.unitOf(item.unit?.trim()),
                pack = packOf(item.packMilli, item.packUnit),
                link = item.link,
                systemAdded = item.systemAdded,
                excluded = !item.included,
                saved = saved[item.id],
            )
        }
    }

    /** The [stored] rows of an approved bill by row id, with its [expenses]: what the stock rules compare with. */
    private suspend fun savedLines(
        stored: List<BillItemEntity>,
        expenses: List<TransactionEntity>,
        isPrivate: Boolean,
    ): Map<Long, SavedLine> {
        // The groups whose lines count now, as the stock query sees them (STOCK_PURCHASES_SQL).
        val paidGroups = expenses.filter { it.type == TransactionType.EXPENSE && !it.isRefund }
            .mapTo(HashSet()) { it.categoryId }
        val itemUids = db.stockItemUids(stored.map { it.stockItemId }, isPrivate)
        return stored.associate {
            it.id to SavedLine(
                it.description, it.categoryId,
                storedStockLink(it.stockItemId, it.stockPicked, itemUids[it.stockItemId]),
                it.included, it.systemAdded, hasExpense = it.categoryId in paidGroups,
            )
        }
    }

    /** [links] has one entry for each of [items]. */
    private suspend fun writeBill(bill: Bill, items: List<BillItem>, links: List<StoredLink>) {
        val existing = dao.getByIdInSpace(bill.id, privateSpace) ?: throw IntegrityException("Bill not found")
        // The same rule as approving (B7's [billAccount]).
        bill.accountId?.let { billAccount(it, existing.accountId) ?: throw IntegrityException("Account not found") }
        val receipt = bill.receiptNumber?.trim()?.ifEmpty { null }
        if (receipt != null && receipt.length > MAX_RECEIPT_NUMBER) {
            throw IntegrityException("A receipt number has at most $MAX_RECEIPT_NUMBER characters")
        }
        val keptUntil = bill.keepUntil
        if (keptUntil != null && keptUntil.toLocalDate() < bill.billDate.toLocalDate()) {
            throw IntegrityException("The keep-until date can't be before the bill date.")
        }
        // A draft being approved must have values that can be chosen today; an approved bill keeps its own.
        val approvingDraft = existing.status == BillStatus.DRAFT && bill.status == BillStatus.POSTED
        db.requireMethodAndPurpose(
            methodId = bill.paymentMethodId,
            purposeId = bill.purposeId,
            accountId = bill.accountId,
            privateSpace = existing.isPrivate,
            stored = StoredPair(existing.paymentMethodId, existing.accountId),
            storedPurposeId = existing.purposeId,
            approvingDraft = approvingDraft,
        )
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
            requirePackSize(item.packMilli, item.packUnit)
            val entity = item.copy(
                id = old?.id ?: 0,
                billId = bill.id,
                position = index,
                description = item.description.trim().take(MAX_DESCRIPTION),
                unit = unit,
            ).toEntity().let { fresh ->
                if (old == null) fresh else fresh.copy(uid = old.uid)
            }.copy(stockItemId = links[index].itemId, stockPicked = links[index].link.picked)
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
        /** SQLite before 3.32 (Android up to 11) takes at most 999 values in one statement. */
        private const val MAX_IN_LIST = 900
        const val MAX_DESCRIPTION = 80
        const val MAX_OCR_TEXT = 20_000
        const val MAX_RECEIPT_NUMBER = 30
        const val KEPT_FOR_WARRANTY = "This bill is kept for warranty. Tap Stop keeping first."
        const val UNDO_REFUSED_CHANGED =
            "Not undone, because one of these bills or entries was changed later. Undo left everything as it is."
        const val UNDO_REFUSED_MONTH_CLOSED =
            "Not undone, because a month of these bills or entries was closed later. Undo left everything as it is."
        const val PART_OF_A_BILL =
            "This expense is part of a bill. Remove its lines in Edit bill, or delete the whole bill in Bills."
    }
}
