package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.SyncStateEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.review.SkippedBulkChangeNotice
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal const val ADMIN_SKIPPED_BULK_NOTICE_KEY = "admin_skipped_bulk_changes"
internal const val ADMIN_SKIPPED_BULK_NOTICE_PREFIX = "admin_skipped_bulk_change:"

/**
 * `entity_versions.snapshot_format` of a new version: the repeating rule header is format 2 (v7); every other
 * entity is still format 1. Stored rows are never rewritten, so old rule rows stay format 1.
 */
internal fun historySnapshotFormat(entityType: String): Int =
    if (entityType == RepeatingHistoryTypes.RULE) RepeatingHistoryTypes.RULE_FORMAT else 1

data class VersionedChange(
    val event: EntityVersionEntity,
    val month: Int? = null,
    /** For an edit that can move a record between months: the month it was in (also checked for a lock). */
    val previousMonth: Int? = null,
    val expectedBaseVersion: Int? = null,
    val sourceIsPrivate: Boolean? = null,
    val validate: suspend () -> Unit = {},
    val applyCurrent: suspend () -> Unit,
)

enum class WriteResult {
    APPLIED,
    PENDING_APPROVAL,
    BLOCKED_MONTH_CLOSED,
    BLOCKED_READ_ONLY,
    STALE_BASE,
}

fun WriteResult.requireAccepted() {
    val message = when (this) {
        WriteResult.APPLIED, WriteResult.PENDING_APPROVAL -> return
        WriteResult.BLOCKED_MONTH_CLOSED -> "This month is closed. Reopen the month to make changes."
        WriteResult.BLOCKED_READ_ONLY -> "Read-only family members cannot change shared entries."
        WriteResult.STALE_BASE -> "This entry changed while you were editing it. Review the latest version and try again."
    }
    throw IntegrityException(message)
}

data class BulkWriteResult(
    val applied: Int,
    val pendingApproval: Int,
    val skippedClosedMonths: Int,
    val bulkId: String = "",
)

@Singleton
// REVIEW: role, version and privacy decisions control shared financial data.
class VersionedWriter @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val identityProvider: IdentityProvider,
    private val spaceProvider: SpaceProvider,
    private val snapshotJson: SnapshotJsonCodec,
) {
    suspend fun change(
        entityType: String,
        entityUid: String,
        isPrivate: Boolean,
        kind: String,
        entity: Any,
        deleted: Boolean = false,
        month: Int? = null,
        previousMonth: Int? = null,
        expectedBaseVersion: Int? = null,
        sourceIsPrivate: Boolean? = null,
        snapshotOverride: String? = null,
        validate: suspend () -> Unit = {},
        applyCurrent: suspend () -> Unit,
    ): VersionedChange = VersionedChange(
        event = EntityVersionEntity(
            entityType = entityType,
            entityUid = entityUid,
            version = 0,
            status = "PENDING",
            baseVersion = 0,
            kind = kind,
            deleted = deleted,
            snapshot = snapshotOverride ?: snapshotJson.encode(entity),
            snapshotFormat = historySnapshotFormat(entityType),
            authorId = "",
            authorName = "",
            createdAt = 0,
            isPrivate = isPrivate,
            eventUid = UUID.randomUUID().toString(),
        ),
        month = month,
        previousMonth = previousMonth,
        expectedBaseVersion = expectedBaseVersion,
        sourceIsPrivate = sourceIsPrivate,
        validate = validate,
        applyCurrent = applyCurrent,
    )

    suspend fun apply(change: VersionedChange): WriteResult = db.withTransaction {
        writeInTransaction(change, identityProvider.current())
    }

    /**
     * A change that follows from one this transaction has already applied (an account change updating the records
     * that point at the account). Such a record can be in the other space, so the selected space isn't asked for.
     */
    internal suspend fun applyFollowing(change: VersionedChange): WriteResult = db.withTransaction {
        writeInTransaction(change, identityProvider.current(), inSelectedSpace = false)
    }

    suspend fun requireAdmin() {
        val identity = identityProvider.current()
        if (identity.appMode == AppMode.SHARED && identity.role != FamilyRole.ADMIN) {
            throw IntegrityException("Only the Family Admin can do this.")
        }
    }

    suspend fun currentIdentity(): WriteIdentity = identityProvider.current()

    /**
     * Whether a write of this space would wait for the Admin, for work that must be left out then. A space move
     * is written as a shared change, so ask with false for one.
     */
    suspend fun willWaitForApproval(isPrivate: Boolean): Boolean =
        waitsForApproval(isPrivate, identityProvider.current())

    private fun waitsForApproval(isPrivate: Boolean, identity: WriteIdentity): Boolean =
        !isPrivate && identity.appMode == AppMode.SHARED && identity.role == FamilyRole.REVIEWER

    suspend fun applyBulk(changes: List<VersionedChange>, bulkId: String = UUID.randomUUID().toString()): BulkWriteResult =
        db.withTransaction {
            val identity = identityProvider.current()
            val admin = identity.appMode != AppMode.SHARED || identity.role == FamilyRole.ADMIN
            if (!admin && changes.any { !it.event.isPrivate } && identity.role == FamilyRole.READ_ONLY) {
                throw IntegrityException("Read-only family members cannot change shared entries.")
            }
            val stale = changes.any { change ->
                val expected = change.expectedBaseVersion ?: return@any false
                val latest = db.entityVersionDao().latestApprovedForSpace(
                    change.event.entityType,
                    change.event.entityUid,
                    change.sourceIsPrivate ?: change.event.isPrivate,
                )?.version ?: 0
                expected != latest
            }
            if (stale) throw IntegrityException("Some entries changed while you were editing them. Review the current entries and try again.")
            var applied = 0
            var pending = 0
            var skippedClosed = 0
            for (change in changes) {
                val result = writeInTransaction(
                    change.copy(
                        event = change.event.copy(
                            kind = if (change.event.kind in setOf("MAKE_PRIVATE", "MAKE_SHARED", "UNDO", "ADD_FROM_MOVE")) {
                                change.event.kind
                            } else {
                                "BULK"
                            },
                            bulkId = bulkId,
                        ),
                    ),
                    identity,
                )
                when (result) {
                    WriteResult.APPLIED -> applied++
                    WriteResult.PENDING_APPROVAL -> pending++
                    WriteResult.BLOCKED_MONTH_CLOSED -> skippedClosed++
                    WriteResult.BLOCKED_READ_ONLY,
                    WriteResult.STALE_BASE -> throw IntegrityException("This bulk change is no longer valid. Review the current entries and try again.")
                }
            }
            // Only a member's skipped entries are counted for the Admin; the Admin's own are not.
            if (skippedClosed > 0 && !admin) {
                val existing = db.syncStateDao().get(ADMIN_SKIPPED_BULK_NOTICE_KEY)
                    ?.value?.toIntOrNull() ?: 0
                db.syncStateDao().upsert(
                    SyncStateEntity(ADMIN_SKIPPED_BULK_NOTICE_KEY, (existing + skippedClosed).toString()),
                )
            }
            BulkWriteResult(applied, pending, skippedClosed, bulkId)
        }

    suspend fun recordSkippedBulkNotice(notice: SkippedBulkChangeNotice) = db.withTransaction {
        if (notice.skippedEntries <= 0) return@withTransaction
        val existing = db.syncStateDao().get(ADMIN_SKIPPED_BULK_NOTICE_KEY)
            ?.value?.toIntOrNull() ?: 0
        db.syncStateDao().upsert(
            SyncStateEntity(ADMIN_SKIPPED_BULK_NOTICE_KEY, (existing + notice.skippedEntries).toString()),
        )
        db.syncStateDao().upsert(
            SyncStateEntity(
                ADMIN_SKIPPED_BULK_NOTICE_PREFIX + notice.id,
                Json.encodeToString(notice),
            ),
        )
    }

    suspend fun <T> applySystem(write: suspend () -> T): T = db.withTransaction { write() }

    private suspend fun writeInTransaction(
        change: VersionedChange,
        identity: WriteIdentity,
        inSelectedSpace: Boolean = true,
    ): WriteResult {
        change.validate()
        val event = change.event
        val spaceChange = event.kind == "MAKE_PRIVATE" || event.kind == "MAKE_SHARED"
        val privateCapable = event.entityType in PRIVATE_ENTITY_TYPES
        // Besides a space change, the one write into the other space: a stock item made by a move.
        val madeByMove = event.kind == "ADD_FROM_MOVE" && event.entityType == "stock_item"
        if (inSelectedSpace && !spaceChange && !madeByMove && privateCapable &&
            event.isPrivate != (spaceProvider.current.value == Space.PRIVATE)
        ) {
            throw IntegrityException("This entry is not in the currently selected space.")
        }
        val admin = identity.appMode != AppMode.SHARED ||
            identity.role == FamilyRole.ADMIN
        if (!event.isPrivate && event.entityType in ADMIN_ONLY_ENTITY_TYPES && !admin) {
            return WriteResult.BLOCKED_READ_ONLY
        }
        val sourceIsPrivate = change.sourceIsPrivate ?: event.isPrivate
        val sourceVersion = db.entityVersionDao()
            .latestApprovedForSpace(event.entityType, event.entityUid, sourceIsPrivate)
        val baseVersion = sourceVersion?.version ?: 0
        if (change.expectedBaseVersion != null && change.expectedBaseVersion != baseVersion) {
            return WriteResult.STALE_BASE
        }
        // A closed month is locked for every role, the Admin included (owner rule 2026-12-01). Closing and
        // reopening it (month_lock, Admin only) is the one write a closed month allows.
        val touchedMonths = listOfNotNull(change.month, change.previousMonth).distinct()
        if (event.entityType != "month_lock" && touchedMonths.any { db.monthLockDao().getByMonth(it) != null }) {
            return WriteResult.BLOCKED_MONTH_CLOSED
        }
        if (!event.isPrivate && !admin && identity.role == FamilyRole.READ_ONLY) {
            return WriteResult.BLOCKED_READ_ONLY
        }
        val eventUid = event.eventUid.ifBlank { UUID.randomUUID().toString() }
        if (db.entityVersionDao().hasEventUid(eventUid)) return WriteResult.APPLIED

        val makePrivate = event.kind == "MAKE_PRIVATE"
        val makeShared = event.kind == "MAKE_SHARED"
        // A Reviewer's move to shared waits for the Admin like any other shared change (D3.13).
        val pending = waitsForApproval(event.isPrivate, identity)
        val now = clock.millis()
        if (pending) {
            // No request without a change: an edit that leaves the entry as it is has nothing to approve.
            val stored = storedBefore(event, sourceVersion)
            if (isNoChange(event, event.snapshot, sourceVersion, stored)) return WriteResult.APPLIED
            db.entityVersionDao().insert(
                event.copy(
                    id = 0,
                    version = 0,
                    status = "PENDING",
                    baseVersion = baseVersion,
                    authorId = identity.memberId,
                    authorName = identity.displayName,
                    createdAt = now,
                    decidedBy = null,
                    decidedAt = null,
                    eventUid = eventUid,
                ),
            )
            return WriteResult.PENDING_APPROVAL
        }

        // Read before the write: the second way to recognise a save that changes nothing (isNoChange).
        val before = storedBefore(
            event,
            db.entityVersionDao().latestApprovedForSpace(event.entityType, event.entityUid, event.isPrivate),
        )
        change.applyCurrent()
        // Prefer the stored row (it reflects DB defaults). When the row is not visible to the lookup
        // (e.g. a transaction_member whose transaction is not stored), fall back to the change's own
        // snapshot, which encodes exactly the entity applyCurrent() wrote.
        val snapshot = if (event.deleted) {
            event.snapshot
        } else {
            snapshotJson.current(event.entityType, event.entityUid) ?: event.snapshot
        }
        val targetPrivate = event.isPrivate
        val targetLatest = db.entityVersionDao()
            .latestApprovedForSpace(event.entityType, event.entityUid, targetPrivate)
        // No version without a change, also for automatic posts: the row was written above, History stays as is.
        if (isNoChange(event, snapshot, targetLatest, before)) return WriteResult.APPLIED
        val targetBase = targetLatest?.version ?: 0
        val approved = event.copy(
            id = 0,
            version = targetBase + 1,
            status = "APPROVED",
            baseVersion = targetBase,
            snapshot = snapshot,
            authorId = identity.memberId,
            authorName = identity.displayName,
            createdAt = now,
            decidedBy = identity.memberId,
            decidedAt = now,
            isPrivate = targetPrivate,
            eventUid = eventUid,
        )
        if (makePrivate) {
            db.entityVersionDao().insert(
                approved.copy(
                    version = baseVersion + 1,
                    baseVersion = baseVersion,
                    deleted = true,
                    snapshot = tombstone(event.entityUid),
                    isPrivate = false,
                ),
            )
            val privateBase = db.entityVersionDao()
                .latestApprovedForSpace(event.entityType, event.entityUid, true)?.version ?: 0
            db.entityVersionDao().insert(
                approved.copy(
                    id = 0,
                    version = privateBase + 1,
                    status = "APPROVED",
                    baseVersion = privateBase,
                    kind = "MAKE_PRIVATE",
                    deleted = false,
                    snapshot = snapshot,
                    isPrivate = true,
                    eventUid = UUID.randomUUID().toString(),
                ),
            )
        } else if (makeShared) {
            db.entityVersionDao().insert(approved.copy(isPrivate = false))
            db.entityVersionDao().insert(
                approved.copy(
                    id = 0,
                    version = baseVersion + 1,
                    status = "APPROVED",
                    baseVersion = baseVersion,
                    kind = "MAKE_SHARED",
                    deleted = true,
                    snapshot = tombstone(event.entityUid),
                    isPrivate = true,
                    eventUid = UUID.randomUUID().toString(),
                ),
            )
        } else {
            db.entityVersionDao().insert(approved)
        }
        return WriteResult.APPLIED
    }

    /** The stored record as it is now, when [event] could turn out to change nothing against [latest]; else null. */
    private suspend fun storedBefore(event: EntityVersionEntity, latest: EntityVersionEntity?): String? =
        if (event.deleted || event.kind !in NO_CHANGE_KINDS || latest == null) {
            null
        } else {
            snapshotJson.current(event.entityType, event.entityUid)
        }

    /**
     * True when an edit (EDIT, or a BULK change) would write no new version: [snapshot] is the latest approved
     * version of the same space, or the stored record is the same before ([before]) and after the save and every
     * field that version has is unchanged. The second way covers fields added after the version was written, whose
     * stored values the user never set. Adds, deletes, restores, undo and space moves are always changes.
     * `updatedAt` alone is not a change.
     */
    private fun isNoChange(
        event: EntityVersionEntity,
        snapshot: String,
        latest: EntityVersionEntity?,
        before: String?,
    ): Boolean {
        if (event.deleted || event.kind !in NO_CHANGE_KINDS) return false
        if (latest == null || latest.deleted || latest.snapshotFormat != event.snapshotFormat) return false
        return runCatching {
            val old = withoutUpdatedAt(Json.parseToJsonElement(latest.snapshot))
            val new = withoutUpdatedAt(Json.parseToJsonElement(snapshot))
            old == new || before != null &&
                withoutUpdatedAt(Json.parseToJsonElement(before)) == new && keptIn(old, new)
        }.getOrDefault(false)
    }

    /** True when every field of [old], inside lists too, has the same value in [new]. */
    private fun keptIn(old: JsonElement, new: JsonElement): Boolean = when (old) {
        is JsonObject -> new is JsonObject && old.all { (key, value) -> new[key]?.let { keptIn(value, it) } == true }
        is JsonArray -> new is JsonArray && new.size == old.size && old.indices.all { keptIn(old[it], new[it]) }
        else -> old == new
    }

    private fun withoutUpdatedAt(element: JsonElement): JsonElement =
        if (element is JsonObject) JsonObject(element.filterKeys { it != "updatedAt" }) else element

    private fun tombstone(uid: String): String = JsonObject(
        mapOf("uid" to JsonPrimitive(uid), "tombstone" to JsonPrimitive(true)),
    ).toString()

    private companion object {
        val PRIVATE_ENTITY_TYPES = setOf(
            "account", "transaction", "bill", "budget", "transaction_member", "investment_value",
            // v8.
            "stock_item", "shopping_item", "payment_method", "purpose",
            "voucher", "reward_program",
            // Repeating rule header and its children follow the rule's space (v7).
            RepeatingHistoryTypes.RULE, RepeatingHistoryTypes.VERSION, RepeatingHistoryTypes.CYCLE,
            RepeatingHistoryTypes.PAUSE, RepeatingHistoryTypes.MEMBER,
        )
        val NO_CHANGE_KINDS = setOf("EDIT", "BULK")
        val ADMIN_ONLY_ENTITY_TYPES = setOf("category", "budget", "month_lock", "member")
    }
}
