package com.homebudget.app.data.repository

import androidx.room.withTransaction
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.PaymentMethodAccountEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.PaymentMethodWithAccounts
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.payment.PaymentMethodRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.serialization.json.JsonPrimitive
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

private const val TYPE = "payment_method"
private const val GONE = "Payment method no longer exists"

/** Payment methods of the current space. A method holds no money. */
@Singleton
class PaymentMethodRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
    private val writer: VersionedWriter,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
) {
    private val dao = db.paymentMethodDao()
    private val privateSpace get() = spaceProvider.current.value == Space.PRIVATE

    /** Active first, then sort order, then id. */
    fun observeMethods(): Flow<List<PaymentMethod>> =
        spaceProvider.current.flatMapLatest { space ->
            val inPrivate = space == Space.PRIVATE
            combine(dao.observeInSpace(inPrivate), dao.observeLinksInSpace(inPrivate)) { methods, links ->
                val byMethod = links.groupBy { it.methodId }
                methods.map { it.toDomain(byMethod[it.id].orEmpty()) }
                    .sortedWith(compareByDescending<PaymentMethod> { it.active }.thenBy { it.sortOrder }.thenBy { it.id })
            }
        }

    /** A method a saved entry has: of this space, or a shared one for a private entry. Only to show it. */
    suspend fun forEntry(id: Long): PaymentMethod? =
        dao.getById(id)?.takeIf { privateSpace || !it.isPrivate }?.let { it.toDomain(dao.getLinksForMethod(id)) }

    /**
     * Saves the method, its links and its defaults as one change. An account given this method as default loses
     * its earlier default. An inactive method is stored without defaults. Returns 0 for a new method that waits
     * for approval.
     */
    suspend fun save(method: PaymentMethod): Long = db.withTransaction {
        val name = method.name.trim()
        PaymentMethodRules.nameProblem(name)?.let { throw IntegrityException(it) }
        val inPrivate = privateSpace
        val existing = if (method.id == 0L) null else stored(method.id) ?: throw IntegrityException(GONE)
        val oldLinks = existing?.let { dao.getLinksForMethod(it.id) }.orEmpty()
        val oldByAccount = oldLinks.associateBy { it.accountId }
        if (method.accountIds.isEmpty() && (existing == null || oldLinks.isNotEmpty())) {
            throw IntegrityException("Choose at least one account.")
        }
        if (!method.accountIds.containsAll(method.defaultAccountIds)) {
            throw IntegrityException("The default account must be one of the linked accounts.")
        }
        val defaults = if (method.active) method.defaultAccountIds.toMutableSet() else mutableSetOf()
        for (accountId in method.accountIds) {
            val account = db.accountDao().getByIdInSpace(accountId, inPrivate)
                ?: throw IntegrityException("Account no longer exists")
            if (!PaymentMethodRules.isEligible(account.type)) {
                throw IntegrityException("An investment account can't have a payment method.")
            }
            if (!account.archived) continue
            val old = oldByAccount[accountId] ?: throw IntegrityException("An archived account can't be linked.")
            if (accountId in defaults) {
                // A stored default on an archived account is ignored and dropped; a new one is refused.
                if (!old.isDefault) throw IntegrityException("An archived account can't have a default payment method.")
                defaults.remove(accountId)
            }
        }
        val now = clock.millis()
        val entity = existing?.copy(name = name, type = method.type, active = method.active, updatedAt = now)
            ?: PaymentMethodEntity(
                name = name,
                type = method.type,
                active = method.active,
                sortOrder = (dao.getAll().filter { it.isPrivate == inPrivate }.maxOfOrNull { it.sortOrder } ?: -1) + 1,
                isPrivate = inPrivate,
                createdAt = now,
                updatedAt = now,
            )
        val links = method.accountIds.sorted().map { accountId ->
            PaymentMethodAccountEntity(
                id = oldByAccount[accountId]?.id ?: 0,
                methodId = entity.id,
                accountId = accountId,
                isDefault = accountId in defaults,
            )
        }
        var id = entity.id
        val result = writer.apply(
            writer.change(
                TYPE, entity.uid, entity.isPrivate, if (existing == null) "ADD" else "EDIT",
                PaymentMethodWithAccounts(entity, links),
            ) {
                if (existing == null) id = dao.insert(entity) else dao.update(entity)
                val removed = oldLinks.filter { it.accountId !in method.accountIds }.map { it.id }
                if (removed.isNotEmpty()) dao.deleteLinksByIds(removed)
                val (added, kept) = links.map { it.copy(methodId = id) }.partition { it.id == 0L }
                if (kept.isNotEmpty()) dao.updateLinks(kept)
                if (added.isNotEmpty()) dao.insertLinks(added)
            },
        )
        result.requireAccepted()
        // A change that waits for approval changes nothing yet: the approval clears the earlier defaults.
        if (result != WriteResult.APPLIED) return@withTransaction method.id
        clearEarlierDefaults(db, clock, writer, id, defaults)
        id
    }

    /** Making a method inactive or active removes its defaults; they are never restored. */
    suspend fun setActive(id: Long, active: Boolean): Unit = db.withTransaction {
        val existing = stored(id) ?: throw IntegrityException(GONE)
        if (existing.active == active) return@withTransaction
        val entity = existing.copy(active = active, updatedAt = clock.millis())
        val links = dao.getLinksForMethod(id).map { it.copy(isDefault = false) }
        writer.apply(
            writer.change(TYPE, entity.uid, entity.isPrivate, "EDIT", PaymentMethodWithAccounts(entity, links)) {
                dao.update(entity)
                if (links.isNotEmpty()) dao.updateLinks(links)
            },
        ).requireAccepted()
    }

    /** False when an expense or bill has the method, now or in a stored History version. */
    suspend fun deleteIfUnused(id: Long): Boolean = db.withTransaction {
        val existing = stored(id) ?: throw IntegrityException(GONE)
        if (db.isPaymentMethodUsed(existing)) return@withTransaction false
        writer.apply(
            writer.change(TYPE, existing.uid, existing.isPrivate, "DELETE", existing, deleted = true) {
                dao.deleteLinksForMethod(id)
                dao.delete(id)
            },
        ).requireAccepted()
        true
    }

    private suspend fun stored(id: Long): PaymentMethodEntity? =
        dao.getById(id)?.takeIf { it.isPrivate == privateSpace }
}

/**
 * Keeps at most one default method per account: every method other than [methodId] loses its default for
 * [accountIds], each with its own History version. Call it in the transaction of the change that set the default,
 * after that change applied.
 */
internal suspend fun clearEarlierDefaults(
    db: AppDatabase,
    clock: Clock,
    writer: VersionedWriter,
    methodId: Long,
    accountIds: Set<Long>,
) {
    val dao = db.paymentMethodDao()
    val earlier = accountIds.sorted()
        .flatMap { dao.getLinksForAccount(it) }
        .filter { it.isDefault && it.methodId != methodId }
        .groupBy { it.methodId }
    val now = clock.millis()
    for ((otherId, links) in earlier) {
        val other = dao.getById(otherId) ?: continue
        val entity = other.copy(updatedAt = now)
        val cleared = links.map { it.copy(isDefault = false) }
        val clearedById = cleared.associateBy { it.id }
        val after = dao.getLinksForMethod(otherId).map { clearedById[it.id] ?: it }
        writer.applyFollowing(
            writer.change(TYPE, entity.uid, entity.isPrivate, "EDIT", PaymentMethodWithAccounts(entity, after)) {
                dao.update(entity)
                dao.updateLinks(cleared)
            },
        ).requireAccepted()
    }
}

/** The one place that knows how a stored snapshot names another record by uid. */
internal fun snapshotUidFragment(field: String, uid: String): String = "\"$field\":${JsonPrimitive(uid)}"

/** Entry types whose History versions keep a method or purpose from being deleted; its own versions don't. */
internal val ENTRY_SNAPSHOT_TYPES = listOf("transaction", "bill")

/** Used by a stored expense or bill, or named in any version of one, of any status and in either space. */
internal suspend fun AppDatabase.isPaymentMethodUsed(method: PaymentMethodEntity): Boolean =
    paymentMethodDao().isUsedNow(method.id) ||
        entityVersionDao().isNamedInSnapshots(ENTRY_SNAPSHOT_TYPES, snapshotUidFragment("paymentMethodUid", method.uid))
