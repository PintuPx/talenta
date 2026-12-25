package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RewardProgramEntity
import com.homebudget.app.data.db.VoucherEntity
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.rewards.RewardRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** v8 vouchers of the selected space. They are benefits: nothing here touches a balance, budget or report. */
@Singleton
class VoucherRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider,
    /** Decides the decimals a value may have, as for an account's opening balance. */
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
) {
    private val dao get() = db.voucherDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    /** Archived and used ones included. */
    fun observeVouchers(): Flow<List<Voucher>> =
        spaceProvider.current.flatMapLatest { space ->
            dao.observeInSpace(space == Space.PRIVATE).map { rows -> rows.map { it.toDomain() } }
        }

    suspend fun get(id: Long): Voucher? = dao.getById(id)?.takeIf { it.isPrivate == privateSpace }?.toDomain()

    /**
     * Adds ([Voucher.id] 0) or changes a voucher and returns its id, 0 for a new one that waits for approval. A
     * voucher that isn't used loses its used date. [Voucher.archived] is only changed by [setArchived].
     * [space] is the space the form was opened in (null: the current one); when another one is selected by the time of
     * writing, the writer refuses it.
     */
    suspend fun save(voucher: Voucher, space: Space? = null): Long = db.withTransaction {
        val privateSpace = (space ?: spaceProvider.current.value) == Space.PRIVATE
        val name = voucher.name.trim()
        val merchant = voucher.merchant.trim()
        val used = voucher.state == VoucherState.USED
        val usedOn = voucher.usedOn.takeIf { used }
        RewardRules.voucherProblem(
            name, merchant, voucher.note, voucher.valueMinor, voucher.validFrom, voucher.expiresOn, used, usedOn,
        )?.let { throw IntegrityException(it) }
        if (usedOn != null && usedOn.isAfter(LocalDate.now(clock))) {
            throw IntegrityException(ApprovalChecks.USED_AFTER_TODAY)
        }
        voucher.valueMinor?.let {
            requireDecimals(it, MoneyFormatter(currencyProvider.currencyCode.first()).fractionDigits)
        }
        val now = clock.millis()
        val existing = if (voucher.id == 0L) null else stored(voucher.id)
        val values = VoucherEntity(
            name = name, merchant = merchant, valueMinor = voucher.valueMinor,
            validFrom = voucher.validFrom?.toStoredDay(), expiresOn = voucher.expiresOn?.toStoredDay(),
            state = voucher.state, usedOn = usedOn?.toStoredDay(), note = voucher.note, isPrivate = privateSpace,
            createdAt = now, updatedAt = now,
        )
        if (existing == null) {
            var id = 0L
            val result = writer.apply(
                writer.change("voucher", values.uid, values.isPrivate, "ADD", values) { id = dao.insert(values) },
            )
            result.requireAccepted()
            if (result == WriteResult.PENDING_APPROVAL) 0L else id
        } else {
            update(
                values.copy(
                    id = existing.id, uid = existing.uid, archived = existing.archived,
                    isPrivate = existing.isPrivate, createdAt = existing.createdAt,
                ),
            )
            existing.id
        }
    }

    /** Hides a voucher in the archive or brings it back; its state and used date stay. */
    suspend fun setArchived(id: Long, archived: Boolean): Unit = db.withTransaction {
        update(stored(id).copy(archived = archived, updatedAt = clock.millis()))
    }

    /** Removes the voucher; its History stays. No balance or entry depends on it. */
    suspend fun delete(id: Long): Unit = db.withTransaction {
        val entity = stored(id)
        writer.apply(
            writer.change("voucher", entity.uid, entity.isPrivate, "DELETE", entity, deleted = true) { dao.delete(id) },
        ).requireAccepted()
    }

    private suspend fun stored(id: Long): VoucherEntity =
        dao.getById(id)?.takeIf { it.isPrivate == privateSpace } ?: throw IntegrityException("Voucher no longer exists")

    private suspend fun update(entity: VoucherEntity) {
        writer.apply(
            writer.change("voucher", entity.uid, entity.isPrivate, "EDIT", entity) { dao.update(entity) },
        ).requireAccepted()
    }
}

/** v8 reward points programs of the selected space. Points are a plain count, never money. */
@Singleton
class RewardProgramRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider,
) {
    private val dao get() = db.rewardProgramDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    /** Inactive ones included. */
    fun observePrograms(): Flow<List<RewardProgram>> =
        spaceProvider.current.flatMapLatest { space ->
            dao.observeInSpace(space == Space.PRIVATE).map { rows -> rows.map { it.toDomain() } }
        }

    suspend fun get(id: Long): RewardProgram? = dao.getById(id)?.takeIf { it.isPrivate == privateSpace }?.toDomain()

    /**
     * Adds ([RewardProgram.id] 0) or changes a program and returns its id, 0 for a new one that waits for approval.
     * Without points there is no points date. [RewardProgram.active] of an existing one stays as stored, unless
     * [withActive] is set: the edit form shows the switch and saves it in the same write.
     * [space] is the space the form was opened in (null: the current one); when another one is selected by the time of
     * writing, the writer refuses it.
     */
    suspend fun save(program: RewardProgram, withActive: Boolean = false, space: Space? = null): Long = db.withTransaction {
        val privateSpace = (space ?: spaceProvider.current.value) == Space.PRIVATE
        val name = program.name.trim()
        val pointsAsOf = program.pointsAsOf.takeIf { program.points != null }
        RewardRules.programProblem(name, program.note, program.points, pointsAsOf)?.let { throw IntegrityException(it) }
        if (pointsAsOf != null && pointsAsOf.isAfter(LocalDate.now(clock))) {
            throw IntegrityException(ApprovalChecks.POINTS_AFTER_TODAY)
        }
        val now = clock.millis()
        val existing = if (program.id == 0L) null else stored(program.id)
        val values = RewardProgramEntity(
            name = name, points = program.points, pointsAsOf = pointsAsOf?.toStoredDay(),
            expiresOn = program.expiresOn?.toStoredDay(), active = program.active, note = program.note,
            isPrivate = privateSpace, createdAt = now, updatedAt = now,
        )
        if (existing == null) {
            var id = 0L
            val result = writer.apply(
                writer.change("reward_program", values.uid, values.isPrivate, "ADD", values) { id = dao.insert(values) },
            )
            result.requireAccepted()
            if (result == WriteResult.PENDING_APPROVAL) 0L else id
        } else {
            update(
                values.copy(
                    id = existing.id, uid = existing.uid, active = if (withActive) program.active else existing.active,
                    isPrivate = existing.isPrivate, createdAt = existing.createdAt,
                ),
            )
            existing.id
        }
    }

    /** An inactive program is kept, with its History. */
    suspend fun setActive(id: Long, active: Boolean): Unit = db.withTransaction {
        update(stored(id).copy(active = active, updatedAt = clock.millis()))
    }

    /** The program's uid, which opens its History; null when it isn't in this space. */
    suspend fun uid(id: Long): String? = dao.getById(id)?.takeIf { it.isPrivate == privateSpace }?.uid

    /** Removes the program; its History stays. No balance or entry depends on it. */
    suspend fun delete(id: Long): Unit = db.withTransaction {
        val entity = stored(id)
        writer.apply(
            writer.change("reward_program", entity.uid, entity.isPrivate, "DELETE", entity, deleted = true) {
                dao.delete(id)
            },
        ).requireAccepted()
    }

    private suspend fun stored(id: Long): RewardProgramEntity =
        dao.getById(id)?.takeIf { it.isPrivate == privateSpace }
            ?: throw IntegrityException("Reward program no longer exists")

    private suspend fun update(entity: RewardProgramEntity) {
        writer.apply(
            writer.change("reward_program", entity.uid, entity.isPrivate, "EDIT", entity) { dao.update(entity) },
        ).requireAccepted()
    }
}
