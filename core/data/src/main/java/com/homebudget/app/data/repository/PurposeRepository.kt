package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.purpose.PurposeRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

private const val TYPE = "purpose"
private const val GONE = "Purpose no longer exists"

sealed interface PurposeCreate {
    /** [id] is 0 when the new purpose waits for approval. */
    data class Created(val id: Long) : PurposeCreate
    data class Existing(val id: Long, val active: Boolean) : PurposeCreate
}

/** Expense purposes of the current space. Names are unique in a space, ignoring case. */
@Singleton
class PurposeRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    private val dao = db.purposeDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    /** Active first, then name. */
    fun observePurposes(): Flow<List<Purpose>> =
        spaceProvider.current.flatMapLatest { dao.observeInSpace(it == Space.PRIVATE) }
            // The query sorts by name; the sort by state keeps that order.
            .map { list -> list.map { it.toDomain() }.sortedByDescending { it.active } }

    /** A purpose a saved entry has: of this space, or a shared one for a private entry. Only to show it. */
    suspend fun forEntry(id: Long): Purpose? =
        dao.getById(id)?.takeIf { privateSpace || !it.isPrivate }?.toDomain()

    /**
     * Adds a purpose, or returns the one that already has this name, active or not. [space] is the space the name was
     * typed in (null: the current one); when another one is selected by the time of writing, the writer refuses it.
     */
    suspend fun create(name: String, space: Space? = null): PurposeCreate = db.withTransaction {
        val clean = checkedName(name)
        val inPrivate = (space ?: spaceProvider.current.value) == Space.PRIVATE
        PurposeRules.findSame(inSpace(inPrivate), clean)?.let {
            return@withTransaction PurposeCreate.Existing(it.id, it.active)
        }
        val now = clock.millis()
        val entity = PurposeEntity(name = clean, isPrivate = inPrivate, createdAt = now, updatedAt = now)
        var insertedId = 0L
        val result = writer.apply(
            writer.change(TYPE, entity.uid, entity.isPrivate, "ADD", entity) { insertedId = dao.insert(entity) },
        )
        result.requireAccepted()
        PurposeCreate.Created(if (result == WriteResult.PENDING_APPROVAL) 0L else insertedId)
    }

    suspend fun rename(id: Long, name: String): Unit = db.withTransaction {
        val clean = checkedName(name)
        val existing = stored(id) ?: throw IntegrityException(GONE)
        // A change of case or spacing only keeps the name the purpose already has.
        if (!PurposeRules.sameName(clean, existing.name) &&
            PurposeRules.findSame(inSpace(existing.isPrivate), clean, exceptId = id) != null
        ) {
            throw IntegrityException("A purpose with this name already exists.")
        }
        write(existing.copy(name = clean, updatedAt = clock.millis()))
    }

    suspend fun setActive(id: Long, active: Boolean): Unit = db.withTransaction {
        val existing = stored(id) ?: throw IntegrityException(GONE)
        if (existing.active == active) return@withTransaction
        write(existing.copy(active = active, updatedAt = clock.millis()))
    }

    /** False when an expense or bill has the purpose, now or in a stored History version. */
    suspend fun deleteIfUnused(id: Long): Boolean = db.withTransaction {
        val existing = stored(id) ?: throw IntegrityException(GONE)
        if (db.isPurposeUsed(existing)) return@withTransaction false
        writer.apply(
            writer.change(TYPE, existing.uid, existing.isPrivate, "DELETE", existing, deleted = true) { dao.delete(id) },
        ).requireAccepted()
        true
    }

    private suspend fun write(entity: PurposeEntity) {
        writer.apply(
            writer.change(TYPE, entity.uid, entity.isPrivate, "EDIT", entity) { dao.update(entity) },
        ).requireAccepted()
    }

    private fun checkedName(name: String): String {
        val clean = PurposeRules.normalize(name)
        PurposeRules.nameProblem(clean)?.let { throw IntegrityException(it) }
        return clean
    }

    private suspend fun stored(id: Long): PurposeEntity? = dao.getById(id)?.takeIf { it.isPrivate == privateSpace }

    /** Active ones first, so an equal name is found on an active purpose where there is one. */
    private suspend fun inSpace(inPrivate: Boolean): List<Purpose> =
        dao.getAll().filter { it.isPrivate == inPrivate }.map { it.toDomain() }.sortedByDescending { it.active }
}

/** Used by a stored expense or bill, or named in any version of one, of any status and in either space. */
internal suspend fun AppDatabase.isPurposeUsed(purpose: PurposeEntity): Boolean =
    purposeDao().isUsedNow(purpose.id) ||
        entityVersionDao().isNamedInSnapshots(ENTRY_SNAPSHOT_TYPES, snapshotUidFragment("purposeUid", purpose.uid))
