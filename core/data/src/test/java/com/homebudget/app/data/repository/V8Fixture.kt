package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.backup.ExportResult
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.PaymentMethodAccountEntity
import com.homebudget.app.data.db.PaymentMethodEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertTrue
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Repositories over an in-memory database for the storage v8 tests: a shared family whose Admin ([asAdmin]) and
 * member ([asMember]) write it, so a change can be made directly or approved. Made-up data only.
 */
class V8Fixture {
    val context: Context = ApplicationProvider.getApplicationContext()
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
        .addCallback(SeedDefaultsCallback())
        .allowMainThreadQueries()
        .build()

    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    val spaceState = MutableStateFlow(Space.SHARED)
    val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    val codec = SnapshotJsonCodec(db)
    val writer = VersionedWriter(
        db, clock,
        object : IdentityProvider {
            override suspend fun current() = identity
        },
        space, codec,
    )
    val images = BillImageStore(context)
    val family = RoomExpenseFamilyRepository(db, clock, writer)
    val bills = BillRepository(
        db, clock, images,
        object : BillTextRecognizer {
            override suspend fun recognize(image: File): List<OcrLine> = emptyList()
        },
        writer, family, space,
    )
    val transactions = TransactionRepository(db, clock, writer, family, space)
    val accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
    val categories = CategoryRepository(db, clock, writer, space)
    val review = RoomAdminReviewRepository(db, clock, writer, bills)
    val monthLocks = RoomMonthLockRepository(db, clock, writer)
    val recurring = RecurringRepository(db, transactions, clock, writer, space, monthLocks)

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files[source] ?: throw java.io.IOException("missing")
        override suspend fun delete(target: String) { files.remove(target) }
    }

    val backup: BackupRepository = BackupRepository(
        db, MemoryStorage(), SettingsRepository(InMemoryPreferences()), clock, images, writer,
    )

    fun close() = db.close()

    fun asAdmin(inSpace: Space = Space.SHARED) {
        identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
        spaceState.value = inSpace
    }

    fun asMember(inSpace: Space = Space.SHARED) {
        identity = WriteIdentity("member-1", "member-1", FamilyRole.REVIEWER, AppMode.SHARED)
        spaceState.value = inSpace
    }

    /** Exports everything, reads the file back and restores it: each step must succeed. */
    suspend fun exportAndRestore() {
        asAdmin()
        val result = backup.exportTo("backup")
        assertTrue(result.toString(), result is ExportResult.Saved)
        val decoded = backup.inspect("backup")
        assertTrue(decoded.toString(), decoded is BackupDecodeResult.Valid)
        backup.restore((decoded as BackupDecodeResult.Valid).file)
    }

    suspend fun account(
        name: String,
        type: AccountType = AccountType.SAVINGS,
        isPrivate: Boolean = false,
    ): Long = db.accountDao().insert(
        AccountEntity(
            name = name, type = type, openingBalance = 0, includeInTotal = true, archived = false,
            sortOrder = 80, createdAt = 1, updatedAt = 1, isPrivate = isPrivate,
        ),
    )

    suspend fun storedAccount(id: Long): AccountEntity = db.accountDao().getById(id)!!

    /** The account as a screen of the current space reads it. */
    suspend fun domainAccount(id: Long): Account = accounts.observeAccounts().first().first { it.id == id }

    suspend fun categoryId(name: String): Long = db.categoryDao().getAll().first { it.name == name }.id

    /** A method linked to [links] (account id to "is the default of that account"). */
    suspend fun method(
        name: String,
        vararg links: Pair<Long, Boolean>,
        isPrivate: Boolean = false,
    ): PaymentMethodEntity {
        val entity = PaymentMethodEntity(
            name = name, type = PaymentMethodType.UPI, isPrivate = isPrivate, createdAt = 1, updatedAt = 1,
        )
        val id = db.paymentMethodDao().insert(entity)
        db.paymentMethodDao().insertLinks(
            links.map { (accountId, isDefault) ->
                PaymentMethodAccountEntity(methodId = id, accountId = accountId, isDefault = isDefault)
            },
        )
        return entity.copy(id = id)
    }

    /** account id to "is default", of one method. */
    suspend fun links(method: PaymentMethodEntity): Map<Long, Boolean> =
        db.paymentMethodDao().getLinksForMethod(method.id).associate { it.accountId to it.isDefault }

    /** A stored expense of 1,000 on [accountId], written straight to the table. */
    suspend fun expenseRow(
        accountId: Long,
        methodId: Long? = null,
        isPrivate: Boolean = false,
        toAccountId: Long? = null,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            type = if (toAccountId == null) TransactionType.EXPENSE else TransactionType.TRANSFER,
            amount = 1_000, accountId = accountId, toAccountId = toAccountId,
            categoryId = if (toAccountId == null) categoryId("Vegetables") else null,
            isRefund = false, occurredAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, 10, 9, 30)),
            note = "", payee = "Fake Shop", createdAt = 1, updatedAt = 1, isPrivate = isPrivate,
            paymentMethodId = methodId,
        ),
    )

    /** A stored draft bill on [accountId], written straight to the table. */
    suspend fun draftBillRow(accountId: Long, methodId: Long? = null, isPrivate: Boolean = false): Long =
        db.billDao().insert(
            BillEntity(
                merchant = "Fake Stationery",
                billDate = FloatingTime.toStored(LocalDateTime.of(2026, 11, 10, 9, 30)),
                total = null, accountId = accountId, imageFile = null, ocrText = null, status = BillStatus.DRAFT,
                createdAt = 1, updatedAt = 1, isPrivate = isPrivate, paymentMethodId = methodId,
            ),
        )

    suspend fun versions(entityType: String, entityUid: String? = null): List<EntityVersionEntity> =
        db.entityVersionDao().getAll().filter {
            it.entityType == entityType && (entityUid == null || it.entityUid == entityUid)
        }

    /** The stored record as History text, without [removedKeys] wherever they are: a version written before them. */
    suspend fun snapshotWithout(entityType: String, uid: String, vararg removedKeys: String): String =
        strip(Json.parseToJsonElement(codec.current(entityType, uid)!!), removedKeys.toSet()).toString()

    private fun strip(element: JsonElement, keys: Set<String>): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.filterKeys { it !in keys }.mapValues { strip(it.value, keys) })
        is JsonArray -> JsonArray(element.map { strip(it, keys) })
        else -> element
    }

    /** Stores [snapshot] as the only approved version of a record, or as a member's waiting request. */
    suspend fun plantVersion(entityType: String, uid: String, snapshot: String, status: String = "APPROVED") {
        db.entityVersionDao().insert(
            EntityVersionEntity(
                entityType = entityType, entityUid = uid,
                version = if (status == "APPROVED") 1 else 0, status = status, baseVersion = 0,
                kind = "EDIT", deleted = false, snapshot = snapshot, snapshotFormat = 1,
                authorId = "member-1", authorName = "member-1", createdAt = 1,
                eventUid = "planted-$entityType-$uid",
            ),
        )
    }
}
