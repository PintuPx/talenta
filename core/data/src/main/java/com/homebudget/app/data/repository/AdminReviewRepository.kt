package com.homebudget.app.data.repository

import com.homebudget.app.data.db.PaymentMethodSnapshot
import com.homebudget.app.data.db.PurposeSnapshot
import com.homebudget.app.data.db.linkEntities
import com.homebudget.app.domain.finance.ExpenseLineRules
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.purpose.PurposeRules
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import androidx.room.withTransaction
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AccountSnapshot
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillItemSnapshot
import com.homebudget.app.data.db.BillSnapshot
import com.homebudget.app.data.db.BudgetSnapshot
import com.homebudget.app.data.db.CategorySnapshot
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.ExpenseLineSnapshot
import com.homebudget.app.data.db.lineEntities
import com.homebudget.app.data.db.FamilyPersonSnapshot
import com.homebudget.app.data.db.FamilyTagMemberSnapshot
import com.homebudget.app.data.db.FamilyTagSnapshot
import com.homebudget.app.data.db.ItemRuleSnapshot
import com.homebudget.app.data.db.InvestmentValueSnapshot
import com.homebudget.app.data.db.LocalEntityReferences
import com.homebudget.app.data.db.MemberSnapshot
import com.homebudget.app.data.db.MonthLockSnapshot
import com.homebudget.app.data.db.RecurringCycleSnapshot
import com.homebudget.app.data.db.RecurringPauseSnapshot
import com.homebudget.app.data.db.RecurringRuleMemberSnapshot
import com.homebudget.app.data.db.RecurringRuleSnapshot
import com.homebudget.app.data.db.RecurringRuleVersionSnapshot
import com.homebudget.app.data.db.RewardProgramSnapshot
import com.homebudget.app.data.db.TransactionSnapshot
import com.homebudget.app.data.db.TransactionMemberSnapshot
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.data.db.VoucherSnapshot
import com.homebudget.app.data.db.SyncStateEntity
import com.homebudget.app.data.db.toEntity
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.model.isStoredValueCard
import com.homebudget.app.domain.money.Money
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.review.AdminReviewRepository as AdminReviewRepositoryContract
import com.homebudget.app.domain.review.AdminReviewRequest
import com.homebudget.app.domain.review.ApproveOutcome
import com.homebudget.app.domain.review.ProposedChange
import com.homebudget.app.domain.review.REVIEW_DATE_FIELDS
import com.homebudget.app.domain.review.SkippedBulkChangeNotice
import com.homebudget.app.domain.review.isPickedOnlyInReview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Clock
import java.time.DateTimeException
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val REVIEW_DATE: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

@Singleton
class RoomAdminReviewRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val bills: BillRepository,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
) : AdminReviewRepositoryContract {
    private val versions = db.entityVersionDao()
    private val snapshotCodec = Json { ignoreUnknownKeys = true }
    /**
     * Writes every key. For the records where a default is a choice of its own (a null Track stock, an unarchived
     * voucher, an empty note): a missing key would later read as a change.
     */
    private val fullCodec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val followUps = AccountFollowUps(db, clock, writer)
    private val cardModes = CardPaymentModes(db, clock, writer)
    private val checks = ApprovalChecks(db, clock)

    override fun observePending(): Flow<List<AdminReviewRequest>> =
        combine(versions.observePendingShared(), versions.observeAll()) { pending, all ->
            val uidLabels = loadEntityLabels()
            val money = MoneyFormatter(currencyProvider.currencyCode.first())
            val optionLabels = pending.groupBy { it.entityType to it.entityUid }
                .mapValues { optionLabels(it.value, uidLabels, money) }
            pending.map { request ->
                val latest = all.filter {
                    !it.isPrivate && it.entityType == request.entityType && it.entityUid == request.entityUid &&
                        it.status == "APPROVED"
                }.maxByOrNull { it.version }
                val base = all.firstOrNull {
                    !it.isPrivate && it.entityType == request.entityType && it.entityUid == request.entityUid &&
                        it.version == request.baseVersion && it.status == "APPROVED"
                }
                val displayBase = if (latest?.version != request.baseVersion) latest?.snapshot ?: base?.snapshot else base?.snapshot
                val changes = changes(displayBase, request.snapshot, uidLabels, money)
                    .labelled(optionLabels.getValue(request.entityType to request.entityUid))
                val displayedChanges = changes.map {
                    val fieldLabel = if (request.entityType == "voucher" && it.field == "merchant") "Shop"
                    else it.field.asFieldLabel()
                    ProposedChange(fieldLabel, it.oldValue, it.newValue, it.field)
                } + when (request.kind) {
                    "MAKE_PRIVATE" -> listOf(ProposedChange("Space", "Shared", "Private", "isPrivate"))
                    "MAKE_SHARED" -> listOf(ProposedChange("Space", "Private", "Shared", "isPrivate"))
                    else -> emptyList()
                }
                AdminReviewRequest(
                    id = request.id,
                    entryId = entryKey(request.entityType, request.entityUid),
                    entityType = request.entityType,
                    entityUid = request.entityUid,
                    entryLabel = label(request, uidLabels),
                    memberLabel = request.authorName,
                    baseVersion = request.baseVersion,
                    latestVersion = latest?.version ?: 0,
                    changes = displayedChanges,
                    currentDeleted = latest?.deleted == true,
                    deletionRequested = request.deleted,
                )
            }
        }

    override fun observeSkippedBulkChanges(): Flow<List<SkippedBulkChangeNotice>> =
        db.syncStateDao().observeAll().map { rows ->
            rows.filter { it.key.startsWith(ADMIN_SKIPPED_BULK_NOTICE_PREFIX) }
                .map { snapshotCodec.decodeFromString<SkippedBulkChangeNotice>(it.value) }
                .sortedBy { it.id }
        }

    override suspend fun applySkippedBulkChange(noticeId: String) {
        writer.requireAdmin()
        val key = ADMIN_SKIPPED_BULK_NOTICE_PREFIX + noticeId
        val notice = db.syncStateDao().get(key)
            ?.value?.let { snapshotCodec.decodeFromString<SkippedBulkChangeNotice>(it) }
            ?: throw IntegrityException("This skipped change is no longer available.")
        // The Admin is locked out of closed months too, so applying while any are still closed would skip
        // the same entries again. The notice and its data stay until the months are reopened. The refusal
        // runs after the space and Admin checks, so Private mode is named first.
        bills.changePastCategories(
            description = notice.itemDescription,
            categoryId = notice.categoryId,
            previousCategoryId = notice.previousCategoryId,
            requireSharedSpace = true,
            excludeBillId = notice.sourceBillId,
            refuseClosedMonths = true,
        )
        ignoreSkippedBulkChange(noticeId)
    }

    override suspend fun ignoreSkippedBulkChange(noticeId: String) = db.withTransaction {
        writer.requireAdmin()
        val key = ADMIN_SKIPPED_BULK_NOTICE_PREFIX + noticeId
        val notice = db.syncStateDao().get(key)
            ?.value?.let { snapshotCodec.decodeFromString<SkippedBulkChangeNotice>(it) }
            ?: return@withTransaction
        db.syncStateDao().delete(key)
        val countKey = ADMIN_SKIPPED_BULK_NOTICE_KEY
        val count = db.syncStateDao().get(countKey)?.value?.toIntOrNull() ?: 0
        val remaining = (count - notice.skippedEntries).coerceAtLeast(0)
        if (remaining == 0) db.syncStateDao().delete(countKey)
        else db.syncStateDao().upsert(SyncStateEntity(countKey, remaining.toString()))
    }

    // REVIEW: merge and current-row application are data-critical and must be reviewed.
    override suspend fun approve(
        entryId: String,
        resolutions: Map<String, String>,
        confirmDeleteKeptBill: Boolean,
    ): ApproveOutcome {
        val (entityType, entityUid) = parseEntryKey(entryId)
        // Read outside the database transaction; the options must read as the screen showed them.
        val money = MoneyFormatter(currencyProvider.currencyCode.first())
        var billPhotoToDelete: String? = null
        val outcome = db.withTransaction {
            writer.requireAdmin()
            if (versions.getPendingForEntity(entityType, entityUid).isEmpty()) {
                return@withTransaction ApproveOutcome.APPROVED
            }
            val uidLabels = loadEntityLabels()
            val move = moveRequests(entityType, entityUid)
            if (move.isNotEmpty()) {
                // A move is decided as one: every part of it, or none.
                checks.requireWholeMove(move)
                move.map { it.entityType to it.entityUid }.distinct().forEach { (type, uid) ->
                    approveEntry(type, uid, emptyMap(), uidLabels, money)
                }
                return@withTransaction ApproveOutcome.APPROVED
            }
            val bill = keptBillDelete(entityType, entityUid)
            if (bill != null && bill.deletesBill) {
                // Deleting the bill would leave an expense or line behind that the delete doesn't include
                // (for example one with another member's edit still pending), so nothing is written.
                if (!bill.coversBill) throw IntegrityException("Review the other changes to this bill first")
                // A kept bill is deleted only after the Admin confirmed, and then as one: its expenses,
                // shares, lines and the bill itself. Cancel leaves all of them as they are.
                if (!confirmDeleteKeptBill) {
                    // The Admin isn't asked to confirm a delete that a closed month would refuse.
                    (bill.parts + ("bill" to bill.billUid)).forEach { (type, uid) ->
                        checks.requireOpenMonths(type, uid, null)
                    }
                    return@withTransaction ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION
                }
                bill.parts.forEach { (type, uid) -> approveEntry(type, uid, emptyMap(), uidLabels, money) }
                billPhotoToDelete = approveEntry(
                    "bill", bill.billUid, if (entityType == "bill") resolutions else emptyMap(), uidLabels, money,
                )
            } else {
                if (bill != null && entityType != "bill") {
                    throw IntegrityException("Review the changes to this entry's bill first.")
                }
                billPhotoToDelete = approveEntry(entityType, entityUid, resolutions, uidLabels, money)
                // The bill stays (an edit was merged with its delete), so the rest of that delete goes.
                bill?.parts?.forEach { (type, uid) ->
                    rejectRequests(versions.getPendingForEntity(type, uid), "The bill was not deleted")
                }
            }
            ApproveOutcome.APPROVED
        }
        if (outcome == ApproveOutcome.APPROVED) bills.deleteStoredPhoto(billPhotoToDelete)
        return outcome
    }

    /**
     * Merges and applies the pending requests of one entry, inside the caller's database transaction.
     * Returns the photo file of a deleted bill, to remove after that transaction has committed.
     */
    private suspend fun approveEntry(
        entityType: String,
        entityUid: String,
        resolutions: Map<String, String>,
        uidLabels: Map<String, String>,
        money: MoneyFormatter,
    ): String? {
        val identity = writer.currentIdentity()
        val pending = versions.getPendingForEntity(entityType, entityUid)
        if (pending.isEmpty()) return null
        val makePrivate = pending.all { it.kind == "MAKE_PRIVATE" }
        val makeShared = pending.all { it.kind == "MAKE_SHARED" }
        if (pending.any { (it.kind == "MAKE_PRIVATE") != makePrivate } ||
            pending.any { (it.kind == "MAKE_SHARED") != makeShared }
        ) {
            throw IntegrityException("Review these space changes separately.")
        }
        if (makeShared) return approveMakeShared(entityType, entityUid, pending)
        val latest = versions.latestApproved(entityType, entityUid)
        // The entry has left the shared space since the request.
        if (latest != null && (parseObject(latest.snapshot)["tombstone"] as? JsonPrimitive)?.content == "true") {
            throw IntegrityException(ApprovalChecks.ENTRY_CHANGED)
        }
        val pendingBases = pending.associateWith { request ->
            if (request.baseVersion == 0) JsonObject(emptyMap())
            else versions.approvedVersion(entityType, entityUid, request.baseVersion)
                ?.snapshot?.let(::parseObject)
                ?: throw IntegrityException("The base version for this request is unavailable")
        }
        val currentObject = latest?.snapshot?.let(::parseObject)
            ?: pending.first().snapshot.let(::parseObject)
        val nextVersion = versions.maxApprovedVersion(entityType, entityUid) + 1
        val labels = optionLabels(pending, uidLabels, money)
        val proposedByField = pending.flatMap { request ->
            changes(pendingBases.getValue(request), parseObject(request.snapshot), uidLabels, money)
                .labelled(labels)
                .map { change -> request to change }
        }.groupBy({ it.second.field }, { it })
        val merged = currentObject.toMutableMap()
        val chosenValues = mutableMapOf<String, JsonElement>()
        proposedByField.forEach { (field, options) ->
            val distinctOptions = options.distinctBy { canonical(field, it.second.newElement) }
            val resolution = resolutions[field]
            val selected = if (resolution == null && distinctOptions.size == 1) {
                distinctOptions.first().second.newElement
            } else {
                distinctOptions.firstOrNull { it.second.newValue == resolution }?.second?.newElement
                    // The screen compares with the latest version, so it can also offer a value a request left unchanged.
                    ?: labels[field]?.entries?.firstOrNull { isPickedOnlyInReview(field) && it.value == resolution }?.key
                    ?: customValue(
                        resolution?.takeUnless { isPickedOnlyInReview(field) }
                            ?: throw IntegrityException("Choose a value for $field"),
                        currentObject[field] ?: distinctOptions.first().second.newElement,
                    )
            }
            merged[field] = selected
            chosenValues[field] = selected
        }
        if (makePrivate) merged["isPrivate"] = JsonPrimitive(true)
        val onlyDeletes = pending.all { it.deleted }
        // The photo file of a deleted bill goes after the database transaction has committed.
        val photo = if (entityType == "bill" && onlyDeletes) {
            db.billDao().getAll().firstOrNull { it.uid == entityUid }?.imageFile
        } else null
        val decisionTime = clock.millis()
        var approvedSnapshot = JsonObject(merged).toString()
        writer.applySystem {
            if (onlyDeletes) {
                applySnapshot(entityType, entityUid, approvedSnapshot, deleted = true)
            } else {
                approvedSnapshot = applySnapshot(
                    entityType,
                    entityUid,
                    approvedSnapshot,
                    deleted = false,
                    allowPrivate = makePrivate,
                )
            }
            pending.forEach { request ->
                val requestChanges = changes(pendingBases.getValue(request), parseObject(request.snapshot))
                val accepted = !request.deleted && requestChanges.all { change ->
                    chosenValues[change.field]?.let { canonical(change.field, it) } ==
                        canonical(change.field, change.newElement)
                } || onlyDeletes && request.deleted
                versions.update(
                    request.copy(
                        status = if (accepted) "APPROVED" else "REJECTED",
                        kind = if (accepted) "MERGED_REQUEST" else request.kind,
                        decidedBy = identity.memberId,
                        decidedAt = decisionTime,
                        decisionNote = if (accepted) "Merged by Admin" else "Conflicting change was not selected",
                    )
                )
            }
            if (makePrivate) {
                versions.insert(
                    EntityVersionEntity(
                        entityType = entityType,
                        entityUid = entityUid,
                        version = nextVersion,
                        status = "APPROVED",
                        baseVersion = latest?.version ?: 0,
                        kind = "MAKE_PRIVATE",
                        deleted = true,
                        snapshot = tombstone(entityUid),
                        snapshotFormat = historySnapshotFormat(entityType),
                        authorId = identity.memberId,
                        authorName = identity.displayName,
                        createdAt = decisionTime,
                        decidedBy = identity.memberId,
                        decidedAt = decisionTime,
                        decisionNote = "Made private",
                        isPrivate = false,
                        eventUid = UUID.randomUUID().toString(),
                    ),
                )
                val privateBase = versions.latestApprovedForSpace(entityType, entityUid, true)?.version ?: 0
                versions.insert(
                    EntityVersionEntity(
                        entityType = entityType,
                        entityUid = entityUid,
                        version = privateBase + 1,
                        status = "APPROVED",
                        baseVersion = privateBase,
                        kind = "MAKE_PRIVATE",
                        deleted = false,
                        snapshot = approvedSnapshot,
                        snapshotFormat = historySnapshotFormat(entityType),
                        authorId = identity.memberId,
                        authorName = identity.displayName,
                        createdAt = decisionTime,
                        decidedBy = identity.memberId,
                        decidedAt = decisionTime,
                        decisionNote = "Made private",
                        isPrivate = true,
                        eventUid = UUID.randomUUID().toString(),
                    ),
                )
            } else {
                versions.insert(
                    EntityVersionEntity(
                        entityType = entityType,
                        entityUid = entityUid,
                        version = nextVersion,
                        status = "APPROVED",
                        baseVersion = latest?.version ?: 0,
                        kind = when {
                            onlyDeletes -> "DELETE"
                            latest == null -> "ADD"
                            latest.deleted -> "RESTORE"
                            else -> "EDIT"
                        },
                        deleted = onlyDeletes,
                        snapshot = approvedSnapshot,
                        snapshotFormat = historySnapshotFormat(entityType),
                        authorId = identity.memberId,
                        authorName = identity.displayName,
                        createdAt = decisionTime,
                        decidedBy = identity.memberId,
                        decidedAt = decisionTime,
                        decisionNote = "Reviewed and merged",
                        isPrivate = false,
                        eventUid = UUID.randomUUID().toString(),
                    ),
                )
            }
        }
        return photo
    }

    /**
     * A Reviewer's move of a private entry to the shared space (D3.13). The row becomes shared as the request
     * says; History gets the shared version and a tombstone in the private space, as an Admin's own move writes.
     */
    private suspend fun approveMakeShared(
        entityType: String,
        entityUid: String,
        pending: List<EntityVersionEntity>,
    ): String? {
        val identity = writer.currentIdentity()
        val request = pending.maxByOrNull { it.id } ?: return null
        val sharedBase = versions.maxApprovedVersion(entityType, entityUid)
        val privateBase = versions.latestApprovedForSpace(entityType, entityUid, true)?.version ?: 0
        val decisionTime = clock.millis()
        writer.applySystem {
            val approvedSnapshot = applySnapshot(
                entityType, entityUid, request.snapshot, deleted = false, fromPrivate = true,
            )
            pending.forEach { moved ->
                versions.update(
                    moved.copy(
                        status = "APPROVED",
                        kind = "MERGED_REQUEST",
                        decidedBy = identity.memberId,
                        decidedAt = decisionTime,
                        decisionNote = "Moved to shared",
                    ),
                )
            }
            versions.insert(
                EntityVersionEntity(
                    entityType = entityType,
                    entityUid = entityUid,
                    version = sharedBase + 1,
                    status = "APPROVED",
                    baseVersion = sharedBase,
                    kind = "MAKE_SHARED",
                    deleted = false,
                    snapshot = approvedSnapshot,
                    snapshotFormat = historySnapshotFormat(entityType),
                    authorId = request.authorId,
                    authorName = request.authorName,
                    createdAt = decisionTime,
                    decidedBy = identity.memberId,
                    decidedAt = decisionTime,
                    decisionNote = "Moved to shared",
                    isPrivate = false,
                    eventUid = UUID.randomUUID().toString(),
                ),
            )
            versions.insert(
                EntityVersionEntity(
                    entityType = entityType,
                    entityUid = entityUid,
                    version = privateBase + 1,
                    status = "APPROVED",
                    baseVersion = privateBase,
                    kind = "MAKE_SHARED",
                    deleted = true,
                    snapshot = tombstone(entityUid),
                    snapshotFormat = historySnapshotFormat(entityType),
                    authorId = request.authorId,
                    authorName = request.authorName,
                    createdAt = decisionTime,
                    decidedBy = identity.memberId,
                    decidedAt = decisionTime,
                    decisionNote = "Moved to shared",
                    isPrivate = true,
                    eventUid = UUID.randomUUID().toString(),
                ),
            )
        }
        return null
    }

    /**
     * The pending delete of a kept bill (keep-until set) that the entry is part of, or null. The entry is
     * the bill itself, or one of the expense, share and line deletes the same member sent with it. A line
     * removed or For changed without deleting the bill is not part of one.
     */
    private suspend fun keptBillDelete(entityType: String, entityUid: String): KeptBillDelete? {
        val allTransactions = db.transactionDao().getAll()
        val allItems = db.billDao().getAllItems()
        val allBills = db.billDao().getAll()
        val bill = if (entityType == "bill") {
            allBills.firstOrNull { it.uid == entityUid }
        } else {
            val billId = when (entityType) {
                "transaction" -> allTransactions.firstOrNull { it.uid == entityUid }?.billId
                "transaction_member" -> db.familyAllocationDao().getTransactionMember(entityUid)?.let { share ->
                    allTransactions.firstOrNull { it.uid == share.transactionUid }?.billId
                }
                "bill_item" -> allItems.firstOrNull { it.uid == entityUid }?.billId
                else -> null
            }
            allBills.firstOrNull { it.id == billId }
        }
        if (bill?.keepUntil == null) return null
        val billRequests = versions.getPendingForEntity("bill", bill.uid)
        val deleteAuthors = billRequests.filter { it.deleted }.mapTo(HashSet()) { it.authorId }
        if (deleteAuthors.isEmpty()) return null
        val expenses = allTransactions.filter { it.billId == bill.id }
        val rows = expenses.map { "transaction" to it.uid } +
            allItems.filter { it.billId == bill.id }.map { "bill_item" to it.uid }
        val candidates = rows + expenses.flatMap { db.familyAllocationDao().getTransactionMembers(it.uid) }
            .map { "transaction_member" to it.uid }
        val parts = candidates.filter { (type, uid) ->
            val requests = versions.getPendingForEntity(type, uid)
            requests.isNotEmpty() && requests.all { it.deleted && it.authorId in deleteAuthors }
        }
        if (entityType != "bill" && (entityType to entityUid) !in parts) return null
        return KeptBillDelete(
            bill.uid, parts,
            deletesBill = billRequests.all { it.deleted },
            coversBill = parts.containsAll(rows),
        )
    }

    /**
     * The pending requests of the move the entry is part of, in the order they were written (bill, expense,
     * its For rows); empty when the entry has no move request.
     */
    private suspend fun moveRequests(entityType: String, entityUid: String): List<EntityVersionEntity> {
        val kinds = setOf("MAKE_PRIVATE", "MAKE_SHARED")
        val own = versions.getPendingForEntity(entityType, entityUid).filter { it.kind in kinds }
        val together = own.mapNotNull { it.bulkId }.distinct().flatMap { versions.getForBulk(it) }
            .filter { it.status == "PENDING" && !it.isPrivate && it.kind in kinds }
        return (own + together).distinctBy { it.id }.sortedBy { it.id }
    }

    override suspend fun reject(entryId: String, reason: String?) {
        val (entityType, entityUid) = parseEntryKey(entryId)
        db.withTransaction {
            writer.requireAdmin()
            val own = versions.getPendingForEntity(entityType, entityUid)
            // Rejecting one part of a kept bill's delete rejects the whole delete: otherwise the rest could
            // still be approved and leave the bill added with its expenses gone.
            val bill = keptBillDelete(entityType, entityUid)
                ?.takeIf { entityType != "bill" || own.any { it.deleted } }
            val rest = bill?.let { found ->
                found.parts.flatMap { (type, uid) -> versions.getPendingForEntity(type, uid) } +
                    versions.getPendingForEntity("bill", found.billUid).filter { it.deleted }
            }.orEmpty()
            // A move is rejected as one too.
            val move = moveRequests(entityType, entityUid)
            rejectRequests((own + rest + move).distinctBy { it.id }, reason?.take(300))
        }
    }

    private suspend fun rejectRequests(requests: List<EntityVersionEntity>, note: String?) {
        val identity = writer.currentIdentity()
        val now = clock.millis()
        writer.applySystem {
            requests.forEach { request ->
                versions.update(
                    request.copy(
                        status = "REJECTED",
                        decidedBy = identity.memberId,
                        decidedAt = now,
                        decisionNote = note,
                    )
                )
            }
        }
    }

    /**
     * Deletes a For row with its expense and records it in History. Written like the approval's own
     * versions, not through [VersionedWriter.apply], so it doesn't depend on the space the Admin is in.
     */
    private suspend fun deleteShare(share: TransactionMemberEntity, month: Int) {
        if (db.monthLockDao().getByMonth(month) != null) {
            throw IntegrityException("This month is closed. Reopen the month to make changes.")
        }
        val identity = writer.currentIdentity()
        val now = clock.millis()
        val event = writer.change(
            "transaction_member", share.uid, share.isPrivate, "DELETE", share, deleted = true, month = month,
        ) {}.event
        db.familyAllocationDao().deleteTransactionMember(share.id)
        versions.insert(
            event.copy(
                version = versions.maxApprovedVersion(event.entityType, event.entityUid) + 1,
                status = "APPROVED",
                baseVersion = versions.latestApproved(event.entityType, event.entityUid)?.version ?: 0,
                authorId = identity.memberId,
                authorName = identity.displayName,
                createdAt = now,
                decidedBy = identity.memberId,
                decidedAt = now,
            ),
        )
    }

    /** Decides the requests still pending for a For row that went with its expense. */
    private suspend fun settleShareRequests(shareUid: String) {
        val identity = writer.currentIdentity()
        val now = clock.millis()
        versions.getPendingForEntity("transaction_member", shareUid).forEach { request ->
            versions.update(
                request.copy(
                    status = if (request.deleted) "APPROVED" else "REJECTED",
                    kind = if (request.deleted) "MERGED_REQUEST" else request.kind,
                    decidedBy = identity.memberId,
                    decidedAt = now,
                    decisionNote = if (request.deleted) "Merged by Admin" else "The expense was deleted",
                ),
            )
        }
    }

    private suspend fun applySnapshot(
        entityType: String,
        entityUid: String,
        snapshotJson: String,
        deleted: Boolean,
        allowPrivate: Boolean = false,
        /** The row is private now and the snapshot moves it to the shared space (an approved MAKE_SHARED). */
        fromPrivate: Boolean = false,
    ): String {
        checks.beforeWrite(entityType, entityUid, snapshotJson, deleted, isMove = allowPrivate || fromPrivate)
        val accounts = db.accountDao().getAll()
        val categories = db.categoryDao().getAll()
        val bills = db.billDao().getAll()
        val recurring = db.recurringDao().getAll()
        val localRefs = LocalEntityReferences(
            accountIdsByUid = accounts.associate { it.uid to it.id },
            categoryIdsByUid = categories.associate { it.uid to it.id },
            billIdsByUid = bills.associate { it.uid to it.id },
            recurringRuleIdsByUid = recurring.associate { it.uid to it.id },
            stockItemIdsByUid = db.stockDao().getAllItems().associate { it.uid to it.id },
            paymentMethodIdsByUid = db.paymentMethodDao().getAll().associate { it.uid to it.id },
            purposeIdsByUid = db.purposeDao().getAll().associate { it.uid to it.id },
        )
        when (entityType) {
            "account" -> {
                val decoded = snapshotCodec.decodeFromString<AccountSnapshot>(snapshotJson)
                // v8: a version from before the expiry date has no such key, so the stored date stays. Only gift
                // and reloadable cards keep one.
                val stored = accounts.firstOrNull { it.uid == entityUid }
                val expiresOn = if (stored != null && "expiresOn" !in parseObject(snapshotJson)) {
                    stored.expiresOn
                } else {
                    decoded.expiresOn
                }
                val snapshot = decoded.copy(
                    expiresOn = expiresOn.takeIf { AccountType.valueOf(decoded.type).isStoredValueCard },
                )
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = accounts.firstOrNull { it.uid == entityUid }
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                val oldInvestment = old?.takeIf { it.type == AccountType.INVESTMENT }
                if (
                    allowPrivate &&
                    snapshot.isPrivate &&
                    oldInvestment != null &&
                    db.investmentValueDao().getAll().any { it.accountId == oldInvestment.id && !it.isPrivate }
                ) {
                    throw IntegrityException("Make the investment's saved values private before making its account private.")
                }
                if (
                    fromPrivate &&
                    !snapshot.isPrivate &&
                    oldInvestment != null &&
                    db.investmentValueDao().getAll().any { it.accountId == oldInvestment.id && it.isPrivate }
                ) {
                    throw IntegrityException("This investment has private saved values, so its account can't become shared.")
                }
                if (old != null && old.type.name != snapshot.type) {
                    if (old.type == AccountType.INVESTMENT &&
                        snapshot.type != AccountType.INVESTMENT.name &&
                        db.investmentValueDao().getAll().any { it.accountId == old.id }
                    ) {
                        throw IntegrityException("This investment has saved values and must remain an investment account.")
                    }
                    if (old.type != AccountType.INVESTMENT &&
                        snapshot.type == AccountType.INVESTMENT.name &&
                        db.transactionDao().countNonTransferForAccountInSpace(old.id, old.isPrivate) > 0
                    ) {
                        throw IntegrityException("An account with income or expense history cannot become an investment account.")
                    }
                }
                if (!deleted) requireCardFields(snapshot, accounts.map { it.uid to it.isPrivate })
                // v8: payment method links and card payment types follow the account, as when it is saved directly.
                if (deleted) old?.let {
                    val plan = followUps.plan(it, null)
                    db.accountDao().delete(it.id)
                    followUps.run(plan)
                }
                else if (old == null) {
                    val id = db.accountDao().insert(snapshot.toEntity())
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    val updated = followUps.movedRow(old, snapshot.toEntity(old.id))
                    val plan = followUps.plan(old, updated)
                    db.accountDao().update(updated)
                    followUps.run(plan)
                    return snapshotCodec.encodeToString(
                        snapshot.copy(id = old.id, defaultPaymentAccountUid = updated.defaultPaymentAccountUid),
                    )
                }
            }
            "category" -> {
                val decoded = snapshotCodec.decodeFromString<CategorySnapshot>(snapshotJson)
                requireEntityUid(decoded.uid, entityUid)
                val old = categories.firstOrNull { it.uid == entityUid }
                // A version written before Track stock has no such key: the stored value stays.
                val snapshot = if (old == null || "trackStock" in parseObject(snapshotJson)) {
                    decoded
                } else {
                    // Only an expense category keeps it.
                    decoded.copy(trackStock = old.trackStock.takeIf { decoded.kind == CategoryKind.EXPENSE.name })
                }
                if (deleted) old?.let { db.categoryDao().delete(it.id) }
                else if (old == null) {
                    val id = db.categoryDao().insert(snapshot.toEntity(localRefs))
                    return fullCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.categoryDao().update(snapshot.toEntity(localRefs, old.id))
                    return fullCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            "transaction" -> {
                val snapshot = snapshotCodec.decodeFromString<TransactionSnapshot>(snapshotJson)
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = db.transactionDao().getAll().firstOrNull { it.uid == entityUid }
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                // Lines (v6) are deleted with their transaction (CASCADE) and written with it here.
                if (deleted) old?.let {
                    db.transactionDao().delete(it.id)
                    // Its "For" share rows go with it (no foreign key), recorded in History.
                    val date = FloatingTime.fromStored(it.occurredAt)
                    db.familyAllocationDao().getTransactionMembers(it.uid).forEach { share ->
                        deleteShare(share, date.year * 100 + date.monthValue)
                        settleShareRequests(share.uid)
                    }
                }
                else if (old == null) {
                    val id = db.transactionDao().insert(snapshot.toEntity(localRefs))
                    val lines = writeSnapshotLines(snapshot, localRefs, id)
                    return snapshotCodec.encodeToString(snapshot.copy(id = id, lines = lines))
                } else {
                    db.transactionDao().update(snapshot.toEntity(localRefs, old.id))
                    val lines = writeSnapshotLines(snapshot, localRefs, old.id)
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id, lines = lines))
                }
            }
            "bill" -> {
                // The receipt number is stored trimmed (blank = none), as saving a bill does.
                val snapshot = snapshotCodec.decodeFromString<BillSnapshot>(snapshotJson).let {
                    it.copy(receiptNumber = it.receiptNumber?.trim()?.ifEmpty { null })
                }
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = bills.firstOrNull { it.uid == entityUid }
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (!deleted) {
                    // The same checks as saving a bill (BillRepository.writeBill), since a member's own
                    // checks don't run again here.
                    if ((snapshot.receiptNumber?.trim()?.length ?: 0) > BillRepository.MAX_RECEIPT_NUMBER) {
                        throw IntegrityException(
                            "A receipt number has at most ${BillRepository.MAX_RECEIPT_NUMBER} characters",
                        )
                    }
                    val keepUntilDate = snapshot.keepUntil?.let { FloatingTime.fromStored(it).toLocalDate() }
                    if (keepUntilDate != null && keepUntilDate < FloatingTime.fromStored(snapshot.billDate).toLocalDate()) {
                        throw IntegrityException("The keep-until date can't be before the bill date.")
                    }
                }
                if (deleted) old?.let { db.billDao().delete(it.id) }
                else if (old == null) {
                    val id = db.billDao().insert(snapshot.toEntity(localRefs))
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    // Scanned is set once when the bill is created and never changed; an older pending edit
                    // decodes it as false, so the stored value is kept.
                    db.billDao().update(snapshot.copy(scanned = old.scanned).toEntity(localRefs, old.id))
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id, scanned = old.scanned))
                }
            }
            "bill_item" -> {
                val snapshot = snapshotCodec.decodeFromString<BillItemSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.billDao().getAllItems().firstOrNull { it.uid == entityUid }
                old?.let { item ->
                    bills.firstOrNull { it.id == item.billId }?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                }
                if (!deleted) {
                    val targetBillId = localRefs.billIdsByUid[snapshot.billUid]
                        ?: throw IntegrityException("The bill for this line is unavailable")
                    bills.firstOrNull { it.id == targetBillId }?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                }
                if (deleted) old?.let { db.billDao().deleteItem(it.id) }
                else if (old == null) {
                    val id = db.billDao().insertItem(snapshot.toEntity(localRefs))
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.billDao().updateItem(snapshot.toEntity(localRefs, old.id))
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            "budget" -> {
                val snapshot = snapshotCodec.decodeFromString<BudgetSnapshot>(snapshotJson)
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = db.budgetDao().getAll().firstOrNull { it.uid == entityUid }
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.budgetDao().delete(it.id) }
                else if (old == null) {
                    val id = db.budgetDao().insert(snapshot.toEntity(localRefs))
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.budgetDao().update(snapshot.toEntity(localRefs, old.id))
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            RepeatingHistoryTypes.RULE -> {
                val old = recurring.firstOrNull { it.uid == entityUid }
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                val isHeader = (Json.parseToJsonElement(snapshotJson) as? JsonObject)?.containsKey("executionMode") == true
                if (!isHeader) {
                    // A request written before the repeating rule was rebuilt (format 1): it can still be deleted,
                    // but not applied as a change to the new rule.
                    if (!deleted) {
                        throw IntegrityException("This request was made before repeating transactions changed. Reject it and ask for it again.")
                    }
                    old?.let { db.recurringDao().delete(it.id) }
                    return snapshotJson
                }
                val snapshot = snapshotCodec.decodeFromString<RecurringRuleSnapshot>(snapshotJson)
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                // A rule is deleted by setting deletedAt and endCycle (cycles and entries stay); only a snapshot
                // without them is a real removal.
                if (deleted && snapshot.deletedAt == null) old?.let { db.recurringDao().delete(it.id) }
                else if (old == null) {
                    val id = db.recurringDao().insert(snapshot.toEntity(id = 0))
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    val updated = snapshot.toEntity(old.id)
                    if (updated.deletedAt == null) cardModes.requireAllowed(old, updated.executionMode)
                    db.recurringDao().update(updated)
                    // As a direct delete: snoozes from the end on are cancelled; those of kept cycles stay.
                    val end = snapshot.endCycle
                    if (old.deletedAt == null && snapshot.deletedAt != null && end != null) {
                        db.reminderDao().cancelSnoozedFrom(old.id, end, clock.millis())
                    }
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            RepeatingHistoryTypes.VERSION -> {
                val decoded = snapshotCodec.decodeFromString<RecurringRuleVersionSnapshot>(snapshotJson)
                val snapshot = if (deleted) decoded else checkedVersionSettings(decoded, accounts.associate { it.uid to it.type })
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.recurringDao().getVersionByUid(entityUid)
                val rule = recurring.firstOrNull { it.uid == snapshot.ruleUid }
                    ?: if (deleted) null else throw IntegrityException("Approve the repeating transaction first.")
                rule?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (!deleted) {
                    // A shared rule never uses a private account (checked again here: the member's checks don't rerun).
                    listOfNotNull(snapshot.accountUid, snapshot.toAccountUid).forEach { uid ->
                        val account = accounts.firstOrNull { it.uid == uid }
                            ?: throw IntegrityException("An account of this repeating transaction is missing.")
                        if (account.isPrivate && !fromPrivate && rule?.isPrivate != true) {
                            throw IntegrityException("A shared repeating transaction can't use a private account.")
                        }
                    }
                    rule?.let {
                        val version = snapshot.toEntity(localRefs, id = 0)
                        cardModes.beforeApprovedVersion(it, version.type, version.toAccountId)
                    }
                }
                val versionsBefore = rule?.let { db.recurringDao().getVersions(it.id) }.orEmpty()
                var storedId = old?.id ?: 0L
                if (deleted) old?.let { db.recurringDao().deleteVersion(it.id) }
                else if (old == null) storedId = db.recurringDao().insertVersion(snapshot.toEntity(localRefs, id = 0))
                else db.recurringDao().updateVersion(snapshot.toEntity(localRefs, old.id))
                // As a direct edit, from the first cycle of the changed version on.
                val fromCycle = listOfNotNull(old?.effectiveFromCycle, snapshot.effectiveFromCycle.takeUnless { deleted })
                    .minOrNull()
                if (rule != null && fromCycle != null) {
                    cancelOutdatedSnoozes(
                        db.reminderDao(), rule.id, versionsBefore, db.recurringDao().getVersions(rule.id),
                        fromCycle, clock.millis(),
                    )
                }
                if (!deleted) return snapshotCodec.encodeToString(snapshot.copy(id = storedId))
            }
            RepeatingHistoryTypes.CYCLE -> {
                val snapshot = snapshotCodec.decodeFromString<RecurringCycleSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.recurringDao().getCycleByUid(entityUid)
                val rule = recurring.firstOrNull { it.uid == snapshot.ruleUid }
                    ?: if (deleted) null else throw IntegrityException("Approve the repeating transaction first.")
                rule?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                // Undo skip removes the cycle's record, or gives it back its entry; refused as the direct undo is.
                val undoesSkip = old?.state == CycleState.SKIPPED && (deleted || snapshot.state != CycleState.SKIPPED.name)
                if (undoesSkip && rule?.deletedAt != null) throw IntegrityException(SKIP_STAYS_AFTER_DELETE)
                if (deleted) old?.let {
                    db.recurringDao().deleteCycle(it.id)
                    if (rule != null) cardModes.afterReopened(rule, it.cycle)
                }
                else if (old == null) {
                    val id = db.recurringDao().insertCycle(snapshot.toEntity(localRefs, id = 0))
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.recurringDao().updateCycle(snapshot.toEntity(localRefs, old.id))
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            RepeatingHistoryTypes.PAUSE -> {
                val snapshot = snapshotCodec.decodeFromString<RecurringPauseSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.recurringDao().getPauseByUid(entityUid)
                val rule = recurring.firstOrNull { it.uid == snapshot.ruleUid }
                    ?: if (deleted) null else throw IntegrityException("Approve the repeating transaction first.")
                rule?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.recurringDao().deletePause(it.id) }
                else if (old == null) {
                    val id = db.recurringDao().insertPause(snapshot.toEntity(localRefs, id = 0))
                    // As a direct pause: its waiting snoozes are cancelled, so none returns after a resume.
                    if (rule != null && snapshot.toCycle == null) {
                        db.reminderDao().cancelSnoozedFrom(rule.id, snapshot.fromCycle, clock.millis())
                    }
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.recurringDao().updatePause(snapshot.toEntity(localRefs, old.id))
                    return snapshotCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            RepeatingHistoryTypes.MEMBER -> {
                val snapshot = snapshotCodec.decodeFromString<RecurringRuleMemberSnapshot>(snapshotJson)
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = db.recurringDao().getMemberByUid(entityUid)
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.recurringDao().deleteMember(it.id) }
                else {
                    if (recurring.none { it.uid == snapshot.ruleUid }) {
                        throw IntegrityException("Approve the repeating transaction first.")
                    }
                    if (db.familyAllocationDao().getPerson(snapshot.personUid) == null) {
                        throw IntegrityException("This person is no longer available.")
                    }
                    // The DAO has no update: replace the row, keeping its uid.
                    old?.let { db.recurringDao().deleteMember(it.id) }
                    db.recurringDao().insertMember(snapshot.toEntity())
                }
            }
            "item_rule" -> {
                val snapshot = snapshotCodec.decodeFromString<ItemRuleSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.itemRuleDao().getAll().firstOrNull { it.uid == entityUid }
                if (deleted) old?.let { db.itemRuleDao().delete(it.key) }
                else {
                    old?.takeIf { it.key != snapshot.key }?.let { db.itemRuleDao().delete(it.key) }
                    db.itemRuleDao().upsert(snapshot.toEntity(localRefs))
                }
            }
            "month_lock" -> {
                val snapshot = snapshotCodec.decodeFromString<MonthLockSnapshot>(snapshotJson)
                requireEntityUid(snapshot.entityUid, entityUid)
                val old = db.monthLockDao().getByMonth(snapshot.month)
                if (deleted) db.monthLockDao().delete(snapshot.month)
                else if (old == null) db.monthLockDao().insert(snapshot.toEntity())
                else db.monthLockDao().update(snapshot.toEntity())
            }
            "member" -> {
                val snapshot = snapshotCodec.decodeFromString<MemberSnapshot>(snapshotJson)
                requireEntityUid(snapshot.entityUid, entityUid)
                val old = db.memberDao().getById(snapshot.memberId)
                if (deleted) old?.let { db.memberDao().delete(it.memberId) }
                else if (old == null) db.memberDao().insert(snapshot.toEntity())
                else db.memberDao().update(snapshot.toEntity())
            }
            "family_person" -> {
                val snapshot = snapshotCodec.decodeFromString<FamilyPersonSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.familyAllocationDao().getPerson(entityUid)
                if (deleted) old?.let {
                    db.familyAllocationDao().updatePerson(it.copy(active = false, updatedAt = clock.millis()))
                } else if (old == null) {
                    // v8: a new member goes last.
                    val added = snapshot.copy(sortOrder = db.familyAllocationDao().nextPersonSortOrder())
                    db.familyAllocationDao().insertPerson(added.toEntity())
                    return snapshotCodec.encodeToString(added)
                } else {
                    // A version written before member order keeps the member's place.
                    val updated = snapshot.toEntity(old.id, old.sortOrder)
                    db.familyAllocationDao().updatePerson(updated)
                    return snapshotCodec.encodeToString(snapshot.copy(sortOrder = updated.sortOrder))
                }
            }
            "family_tag" -> {
                val snapshot = snapshotCodec.decodeFromString<FamilyTagSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.familyAllocationDao().getTag(entityUid)
                if (deleted) old?.let {
                    db.familyAllocationDao().updateTag(it.copy(active = false, updatedAt = clock.millis()))
                } else if (old == null) {
                    db.familyAllocationDao().insertTag(snapshot.toEntity())
                } else {
                    db.familyAllocationDao().updateTag(snapshot.toEntity(old.id))
                }
            }
            "family_tag_member" -> {
                val snapshot = snapshotCodec.decodeFromString<FamilyTagMemberSnapshot>(snapshotJson)
                requireEntityUid(snapshot.uid, entityUid)
                val old = db.familyAllocationDao().getTagMember(entityUid)
                if (deleted) old?.let { db.familyAllocationDao().deleteTagMember(it.id) }
                else if (old == null) {
                    db.familyAllocationDao().insertTagMember(snapshot.toEntity())
                } else {
                    db.familyAllocationDao().updateTagMember(snapshot.toEntity(old.id))
                }
            }
            "transaction_member" -> {
                val snapshot = snapshotCodec.decodeFromString<TransactionMemberSnapshot>(snapshotJson)
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = db.familyAllocationDao().getTransactionMember(entityUid)
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.familyAllocationDao().deleteTransactionMember(it.id) }
                else if (old == null) {
                    // A share whose expense is not there (yet) would be an orphan row.
                    if (db.transactionDao().getAll().none { it.uid == snapshot.transactionUid }) {
                        throw IntegrityException("Approve the new expense first.")
                    }
                    db.familyAllocationDao().insertTransactionMember(snapshot.toEntity())
                } else {
                    db.familyAllocationDao().updateTransactionMember(snapshot.toEntity(old.id))
                }
            }
            "investment_value" -> {
                val snapshot = snapshotCodec.decodeFromString<InvestmentValueSnapshot>(snapshotJson)
                requireSpaceChangeUid(snapshot.uid, entityUid, snapshot.isPrivate, allowPrivate)
                val old = db.investmentValueDao().getAll().firstOrNull { it.uid == entityUid }
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.investmentValueDao().delete(it.id) }
                else if (old == null) {
                    val id = db.investmentValueDao().insert(snapshot.toEntity(localRefs))
                    return snapshotCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    throw IntegrityException("Investment value records cannot be edited.")
                }
            }
            "voucher" -> {
                val decoded = snapshotCodec.decodeFromString<VoucherSnapshot>(snapshotJson)
                requireSpaceChangeUid(decoded.uid, entityUid, decoded.isPrivate, allowPrivate)
                // Stored as saving stores it.
                val snapshot = decoded.copy(
                    name = decoded.name.trim(),
                    merchant = decoded.merchant.trim(),
                    usedOn = decoded.usedOn.takeIf { decoded.state == VoucherState.USED.name },
                )
                val old = db.voucherDao().getByUid(entityUid)
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.voucherDao().delete(it.id) }
                else if (old == null) {
                    val id = db.voucherDao().insert(snapshot.toEntity())
                    return fullCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.voucherDao().update(snapshot.toEntity(old.id))
                    return fullCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            "reward_program" -> {
                val decoded = snapshotCodec.decodeFromString<RewardProgramSnapshot>(snapshotJson)
                requireSpaceChangeUid(decoded.uid, entityUid, decoded.isPrivate, allowPrivate)
                val snapshot = decoded.copy(
                    name = decoded.name.trim(),
                    pointsAsOf = decoded.pointsAsOf.takeIf { decoded.points != null },
                )
                val old = db.rewardProgramDao().getByUid(entityUid)
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) old?.let { db.rewardProgramDao().delete(it.id) }
                else if (old == null) {
                    val id = db.rewardProgramDao().insert(snapshot.toEntity())
                    return fullCodec.encodeToString(snapshot.copy(id = id))
                } else {
                    db.rewardProgramDao().update(snapshot.toEntity(old.id))
                    return fullCodec.encodeToString(snapshot.copy(id = old.id))
                }
            }
            "payment_method" -> {
                val decoded = snapshotCodec.decodeFromString<PaymentMethodSnapshot>(snapshotJson)
                requireSpaceChangeUid(decoded.uid, entityUid, decoded.isPrivate, allowPrivate)
                val dao = db.paymentMethodDao()
                val old = dao.getByUid(entityUid)
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) {
                    old?.let {
                        dao.deleteLinksForMethod(it.id)
                        dao.delete(it.id)
                    }
                } else {
                    // As saving: an inactive method has no default, and an archived account has none.
                    val archived = accounts.filter { it.archived }.mapTo(HashSet()) { it.uid }
                    val snapshot = decoded.copy(
                        name = decoded.name.trim(),
                        // A new method goes last.
                        sortOrder = if (old != null) decoded.sortOrder else {
                            (dao.getAll().filterNot { it.isPrivate }.maxOfOrNull { it.sortOrder } ?: -1) + 1
                        },
                        accountUids = decoded.accountUids.distinct().sorted(),
                        defaultAccountUids = if (decoded.active) {
                            decoded.defaultAccountUids.filterNot { it in archived }.distinct().sorted()
                        } else {
                            emptyList()
                        },
                    )
                    val id = if (old == null) {
                        dao.insert(snapshot.toEntity(id = 0))
                    } else {
                        dao.update(snapshot.toEntity(old.id))
                        old.id
                    }
                    val oldLinks = dao.getLinksForMethod(id)
                    val links = snapshot.linkEntities(localRefs, id, oldLinks.associate { it.accountId to it.id })
                    val linked = links.mapTo(HashSet()) { it.accountId }
                    val removed = oldLinks.filter { it.accountId !in linked }.map { it.id }
                    if (removed.isNotEmpty()) dao.deleteLinksByIds(removed)
                    val (added, kept) = links.partition { it.id == 0L }
                    if (kept.isNotEmpty()) dao.updateLinks(kept)
                    if (added.isNotEmpty()) dao.insertLinks(added)
                    // At most one default per account; the earlier one gets its own History version.
                    clearEarlierDefaults(
                        db, clock, writer, id, links.filter { it.isDefault }.mapTo(HashSet()) { it.accountId },
                    )
                    return fullCodec.encodeToString(snapshot.copy(id = id))
                }
            }
            "purpose" -> {
                val decoded = snapshotCodec.decodeFromString<PurposeSnapshot>(snapshotJson)
                requireSpaceChangeUid(decoded.uid, entityUid, decoded.isPrivate, allowPrivate)
                val dao = db.purposeDao()
                val old = dao.getByUid(entityUid)
                old?.let { requireSharedRow(it.isPrivate && !fromPrivate) }
                if (deleted) {
                    old?.let { dao.delete(it.id) }
                } else {
                    val snapshot = decoded.copy(name = PurposeRules.normalize(decoded.name))
                    val id = if (old == null) {
                        dao.insert(snapshot.toEntity(id = 0))
                    } else {
                        dao.update(snapshot.toEntity(old.id))
                        old.id
                    }
                    return fullCodec.encodeToString(snapshot.copy(id = id))
                }
            }
            else -> throw IntegrityException("Unsupported review entity type: $entityType")
        }
        return snapshotJson
    }

    /** Names for Admin Review, which shows the shared space, so they are read from that space. */
    private suspend fun loadEntityLabels(): Map<String, String> {
        val labels = mutableMapOf<String, String>()
        db.accountDao().getAll().filterNot { it.isPrivate }.forEach { labels[it.uid] = it.name }
        db.categoryDao().getAll().forEach { labels[it.uid] = it.name }
        db.transactionDao().getAll().filterNot { it.isPrivate }.forEach {
            labels[it.uid] = it.payee.ifBlank { it.note.ifBlank { "Transaction ${it.id}" } }
        }
        val bills = db.billDao().getAll().filterNot { it.isPrivate }
        bills.forEach { labels[it.uid] = it.merchant.ifBlank { "Bill ${it.id}" } }
        val billIds = bills.mapTo(HashSet()) { it.id }
        db.billDao().getAllItems().filter { it.billId in billIds }.forEach { labels[it.uid] = it.description }
        db.budgetDao().getAll().filterNot { it.isPrivate }.forEach { labels[it.uid] = "Budget ${it.month}" }
        // A repeating transaction is named after its latest version's payee or note.
        val latestVersions = db.recurringDao().getAllVersions().groupBy { it.ruleId }
            .mapValues { (_, list) -> list.maxByOrNull { it.effectiveFromCycle } }
        db.recurringDao().getAllInSpace(false).forEach {
            val latest = latestVersions[it.id]
            labels[it.uid] = latest?.payee?.ifBlank { latest.note }?.takeIf(String::isNotBlank)
                ?: "Repeating transaction ${it.id}"
        }
        db.itemRuleDao().getAll().forEach { labels[it.uid] = it.key }
        db.memberDao().getAll().forEach { labels[it.memberId] = it.name }
        db.familyAllocationDao().getAllPeopleForBackup().forEach { labels[it.uid] = it.name }
        db.familyAllocationDao().getAllTagsForBackup().forEach { labels[it.uid] = it.name }
        db.paymentMethodDao().getAll().filterNot { it.isPrivate }.forEach { labels[it.uid] = it.name }
        db.purposeDao().getAll().filterNot { it.isPrivate }.forEach { labels[it.uid] = it.name }
        return labels
    }

    private fun changes(
        oldJson: String?,
        newJson: String,
        uidLabels: Map<String, String> = emptyMap(),
        money: MoneyFormatter = MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY),
    ): List<RawChange> =
        changes(oldJson?.let(::parseObject) ?: JsonObject(emptyMap()), parseObject(newJson), uidLabels, money)

    private fun changes(
        old: JsonObject,
        new: JsonObject,
        uidLabels: Map<String, String> = emptyMap(),
        money: MoneyFormatter = MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY),
    ): List<RawChange> =
        (old.keys + new.keys).asSequence()
            .filterNot(::isInternalField)
            .distinct()
            .mapNotNull { field ->
                val before = old[field] ?: JsonNull
                val after = new[field] ?: JsonNull
                if (canonical(field, before) == canonical(field, after)) null else RawChange(
                    field,
                    before.display(field, uidLabels, money),
                    after.display(field, uidLabels, money),
                    after,
                )
            }
            .toList()

    /**
     * What a stored value means to the user, for comparing: item lines without their ids, in their order.
     * Every other field is compared as stored.
     */
    private fun canonical(field: String, value: JsonElement): JsonElement {
        // v8: an older bill line version has no "stockPicked", which means no choice was made.
        if (field == "stockPicked" && value == JsonNull) return JsonPrimitive(false)
        if (field != ExpenseLinesText.FIELD || value !is JsonArray) return value
        val lines = value.filterIsInstance<JsonObject>()
            .sortedBy { (it["position"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0 }
        return JsonArray(
            lines.map { line ->
                fun text(key: String) =
                    (line[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
                JsonObject(
                    mapOf(
                        "item" to JsonPrimitive(text("item")),
                        "categoryUid" to (line["categoryUid"] ?: JsonNull),
                        "amount" to (line["amount"] ?: JsonNull),
                        "quantityMilli" to (line["quantityMilli"] ?: JsonNull),
                        "unit" to JsonPrimitive(text("unit")),
                        "systemAdded" to JsonPrimitive((line["systemAdded"] as? JsonPrimitive)?.content == "true"),
                    ),
                )
            },
        )
    }

    /**
     * The text of each proposed value of one entry, per field: different values never share a text (two
     * groups with the same name get "(2)"), so each stays its own option and Approve finds the chosen one.
     */
    private fun optionLabels(
        requests: List<EntityVersionEntity>,
        uidLabels: Map<String, String>,
        money: MoneyFormatter,
    ): Map<String, Map<JsonElement, String>> {
        val result = mutableMapOf<String, MutableMap<JsonElement, String>>()
        requests.sortedBy { it.id }.forEach { request ->
            parseObject(request.snapshot).forEach { (field, value) ->
                if (!isInternalField(field)) {
                    val labels = result.getOrPut(field) { mutableMapOf() }
                    val key = canonical(field, value)
                    if (key !in labels) {
                        val text = value.display(field, uidLabels, money)
                        var label = text
                        var n = 2
                        while (label in labels.values) label = "$text (${n++})"
                        labels[key] = label
                    }
                }
            }
        }
        return result
    }

    private fun List<RawChange>.labelled(labels: Map<String, Map<JsonElement, String>>): List<RawChange> =
        map { it.copy(newValue = labels[it.field]?.get(canonical(it.field, it.newElement)) ?: it.newValue) }

    private fun label(version: EntityVersionEntity, uidLabels: Map<String, String>): String {
        val snapshot = parseObject(version.snapshot)
        val value = listOf("name", "merchant", "payee", "description", "note", "key", "month", "memberId", "accountUid", "ruleUid", "personUid")
            .firstNotNullOfOrNull {
                snapshot[it]?.display(it, uidLabels)?.takeIf(String::isNotBlank)
            }
        return value ?: "${version.entityType.replace('_', ' ')} ${version.entityUid.take(8)}"
    }

    private fun isInternalField(field: String): Boolean =
        field in setOf(
            "id", "uid", "createdAt", "created_at", "updatedAt", "updated_at", "isPrivate", "is_private",
            "imageFile", "image_file", "ocrText", "ocr_text", "sortOrder", "sort_order",
        ) || field.endsWith("_uid") || field.endsWith("_id")

    private fun String.asFieldLabel(): String = when (this) {
        "accountUid" -> "Account"
        "toAccountUid" -> "Destination account"
        "categoryUid" -> "Category"
        "parentUid" -> "Parent category"
        "billUid" -> "Bill"
        "recurringUid" -> "Repeating transaction"
        "defaultPaymentAccountUid" -> "Default payment account"
        "paymentDueDays" -> "Payment due after"
        "expiresOn" -> "Expiry date"
        "ruleUid" -> "Repeating transaction"
        "personUid" -> "Person"
        "memberId" -> "Member"
        "paymentMethodUid" -> "Payment method"
        "purposeUid" -> "Purpose"
        "accountUids" -> "Accounts"
        "defaultAccountUids" -> "Default for"
        ExpenseLinesText.FIELD -> ExpenseLinesText.LABEL
        else -> replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace('_', ' ')
            .lowercase()
            .replaceFirstChar { it.uppercase() }
    }

    private fun customValue(value: String, typeFromCurrent: JsonElement?): JsonElement =
        if (typeFromCurrent is JsonPrimitive && typeFromCurrent.isString) JsonPrimitive(value)
        else try {
            Json.parseToJsonElement(value)
        } catch (e: IllegalArgumentException) {
            throw IntegrityException(ApprovalChecks.INVALID_VALUE)
        }

    private fun parseObject(json: String): JsonObject =
        Json.parseToJsonElement(json) as? JsonObject
            ?: throw IntegrityException("The saved review snapshot is not an object")

    private fun requireSpaceChangeUid(
        snapshotUid: String,
        requestedUid: String,
        isPrivate: Boolean,
        allowPrivate: Boolean,
    ) {
        requireEntityUid(snapshotUid, requestedUid)
        if (isPrivate && !allowPrivate) requireSharedRow(true)
    }

    private fun tombstone(uid: String): String = JsonObject(
        mapOf("uid" to JsonPrimitive(uid), "tombstone" to JsonPrimitive(true)),
    ).toString()

    /**
     * Replaces the stored lines of transaction [transactionId] with the snapshot's lines (v6), keeping the
     * ids of lines whose uid is unchanged. The member's own checks don't run again at approval, so the
     * line rules are checked here too. Returns the lines as stored, for the approved snapshot.
     */
    private suspend fun writeSnapshotLines(
        snapshot: TransactionSnapshot,
        localRefs: LocalEntityReferences,
        transactionId: Long,
    ): List<ExpenseLineSnapshot> {
        val lineDao = db.expenseLineDao()
        val existing = lineDao.getForTransaction(transactionId)
        if (snapshot.lines.isNotEmpty()) {
            // The same rules as saving, so an approved change can't store lines a backup would refuse.
            ExpenseLineRules.problem(
                isExpense = snapshot.type == TransactionType.EXPENSE.name,
                isRefund = snapshot.isRefund,
                isRepeating = snapshot.recurringUid != null,
                hasOwnGroup = snapshot.categoryUid != null,
                fromBill = snapshot.billUid != null,
                amount = snapshot.amount,
                lines = snapshot.lines.map { ExpenseLineRules.Line(it.item, it.amount, it.quantityMilli, it.unit) },
            )?.let { throw IntegrityException(it) }
            if (snapshot.lines.map { it.uid }.toSet().size != snapshot.lines.size) {
                throw IntegrityException("An item appears twice")
            }
        }
        val ownIds = existing.associate { it.uid to it.id }
        // Stored as saving stores them: item and unit trimmed.
        val wanted = snapshot.lineEntities(localRefs, transactionId, ownIds).map { line ->
            line.copy(item = line.item.trim(), unit = line.unit?.trim()?.ifEmpty { null })
        }
        // A group that is no longer used stays allowed only if the expense's lines already had it.
        val keptGroups = existing.mapTo(HashSet()) { it.categoryId }
        wanted.forEach { line ->
            val category = db.categoryDao().getById(line.categoryId)
            if (category == null || category.kind != CategoryKind.EXPENSE) {
                throw IntegrityException("An item's group is missing or not an expense group")
            }
            val retired = !category.active ||
                category.parentId?.let { db.categoryDao().getById(it)?.active == false } == true
            if (retired && line.categoryId !in keptGroups) {
                throw IntegrityException("This category is no longer used")
            }
        }
        val wantedUids = wanted.map { it.uid }.toSet()
        lineDao.deleteByIds(existing.filter { it.uid !in wantedUids }.map { it.id })
        lineDao.updateAll(wanted.filter { it.id != 0L })
        lineDao.insertAll(wanted.filter { it.id == 0L })
        val stockUidsById = localRefs.stockItemIdsByUid.entries.associate { it.value to it.key }
        return lineDao.getForTransaction(transactionId).map { stored ->
            ExpenseLineSnapshot(
                id = stored.id, uid = stored.uid, position = stored.position, item = stored.item,
                categoryUid = snapshot.lines.first { it.uid == stored.uid }.categoryUid,
                amount = stored.amount, quantityMilli = stored.quantityMilli, unit = stored.unit,
                systemAdded = stored.systemAdded,
                stockItemUid = stored.stockItemId?.let { stockUidsById[it] }, stockPicked = stored.stockPicked,
                packMilli = stored.packMilli, packUnit = stored.packUnit?.name,
            )
        }
    }

    /**
     * The card rules of saving an account, checked again at approval: card fields only on a credit card, a limit
     * of 1..MAX, a statement day of 1..31 with a due period of 0..60 days (both or none), and a default payment
     * account that exists, is another account and is shared.
     */
    private fun requireCardFields(snapshot: AccountSnapshot, accounts: List<Pair<String, Boolean>>) {
        val hasCardFields = snapshot.creditLimit != null || snapshot.balanceDate != null ||
            snapshot.statementDay != null || snapshot.paymentDueDays != null || snapshot.defaultPaymentAccountUid != null
        if (snapshot.type != AccountType.CREDIT_CARD.name) {
            if (hasCardFields) throw IntegrityException("Only a credit card has card settings.")
            return
        }
        snapshot.creditLimit?.let {
            if (it !in 1..Money.MAX_AMOUNT) throw IntegrityException("The credit limit is out of range.")
        }
        if ((snapshot.statementDay == null) != (snapshot.paymentDueDays == null)) {
            throw IntegrityException("Set both the statement day and the payment due days, or neither.")
        }
        snapshot.statementDay?.let { if (it !in 1..31) throw IntegrityException("The statement day must be 1 to 31.") }
        snapshot.paymentDueDays?.let { if (it !in 0..60) throw IntegrityException("The payment due days must be 0 to 60.") }
        snapshot.defaultPaymentAccountUid?.let { uid ->
            val target = accounts.firstOrNull { it.first == uid }
                ?: throw IntegrityException("The default payment account is missing.")
            if (uid == snapshot.uid) throw IntegrityException("A card can't be its own default payment account.")
            if (target.second && !snapshot.isPrivate) {
                throw IntegrityException("A shared card can't use a private default payment account.")
            }
        }
    }

    /**
     * The v8 settings of a repeating version, checked again at approval. A card payment type stays only on a transfer
     * into a credit card whose amount changes each time; the account may no longer be a card. [accountTypes] is by uid.
     */
    private fun checkedVersionSettings(
        snapshot: RecurringRuleVersionSnapshot,
        accountTypes: Map<String, AccountType>,
    ): RecurringRuleVersionSnapshot {
        if (snapshot.reminderDays != null && snapshot.reminderDays !in setOf(0, 1, 3, 7)) {
            throw IntegrityException(ApprovalChecks.INVALID_VALUE)
        }
        val paymentType = snapshot.cardPaymentType ?: return snapshot
        if (CardPaymentType.entries.none { it.name == paymentType }) {
            throw IntegrityException(ApprovalChecks.INVALID_VALUE)
        }
        val allowed = snapshot.type == TransactionType.TRANSFER.name &&
            snapshot.amountMode == AmountMode.VARIABLE.name &&
            accountTypes[snapshot.toAccountUid] == AccountType.CREDIT_CARD
        return if (allowed) snapshot else snapshot.copy(cardPaymentType = null)
    }

    private fun requireSharedRow(isPrivate: Boolean) {
        if (isPrivate) throw IntegrityException("A private-space row cannot be changed through shared review")
    }

    private fun requireEntityUid(snapshotUid: String, requestedUid: String) {
        if (snapshotUid != requestedUid) throw IntegrityException("The snapshot does not match the requested entry")
    }

    private fun JsonElement.display(
        field: String,
        uidLabels: Map<String, String>,
        money: MoneyFormatter = MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY),
    ): String = when {
        this is JsonArray && field == ExpenseLinesText.FIELD ->
            ExpenseLinesText.format(this, money) { uid -> uidLabels[uid] ?: "Linked entry ${uid.take(8)}" }
        this is JsonArray && field in HistoryFieldFormatter.UID_LIST_FIELDS ->
            joinToString { item ->
                val uid = (item as? JsonPrimitive)?.content.orEmpty()
                uidLabels[uid] ?: "Linked entry ${uid.take(8)}"
            }.ifEmpty { "—" }
        this == JsonNull -> displayPlain(field, uidLabels) // JsonNull is a JsonPrimitive too.
        this is JsonPrimitive && !isString && field == "valueMinor" -> content.toLongOrNull()?.let(money::format) ?: content
        this is JsonPrimitive && !isString && field in REVIEW_DATE_FIELDS -> storedDate(content)
        else -> displayPlain(field, uidLabels)
    }

    /** A number that is no date is shown as it is; approving it is refused. */
    private fun storedDate(content: String): String {
        val seconds = content.toLongOrNull() ?: return content
        return try {
            FloatingTime.fromStored(seconds).toLocalDate().format(REVIEW_DATE)
        } catch (e: DateTimeException) {
            content
        }
    }

    private fun JsonElement.displayPlain(field: String, uidLabels: Map<String, String>): String = when (this) {
        JsonNull -> "—"
        is JsonPrimitive -> if (field.endsWith("Uid") || field == "memberId") {
            uidLabels[content] ?: "Linked entry ${content.take(8)}"
        } else {
            content
        }
        is JsonObject -> "[details]"
        else -> toString()
    }

    private fun entryKey(type: String, uid: String) = "$type:$uid"

    private fun parseEntryKey(entryId: String): Pair<String, String> {
        val separator = entryId.indexOf(':')
        if (separator <= 0 || separator == entryId.lastIndex) throw IntegrityException("Invalid review entry")
        return entryId.substring(0, separator) to entryId.substring(separator + 1)
    }

    /**
     * [parts] are the (entity type, uid) deletes sent with the bill's; [deletesBill] when no edit of the
     * bill competes; [coversBill] when they include every expense and line the bill has.
     */
    private data class KeptBillDelete(
        val billUid: String,
        val parts: List<Pair<String, String>>,
        val deletesBill: Boolean,
        val coversBill: Boolean,
    )

    private data class RawChange(
        val field: String,
        val oldValue: String,
        val newValue: String,
        val newElement: JsonElement,
    )
}
