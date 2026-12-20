package com.homebudget.app.data.backup

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.room.withTransaction
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.FamilyTagEntity
import com.homebudget.app.data.db.FamilyTagMemberEntity
import com.homebudget.app.data.db.ItemRuleEntity
import com.homebudget.app.data.db.InvestmentValueEntity
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.db.MonthLockEntity
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.RecurringPauseEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.SnapshotReferences
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.data.db.toSnapshot
import com.homebudget.app.domain.backup.BackupRecurringRule
import com.homebudget.app.domain.backup.BackupRecurringRuleMember
import com.homebudget.app.domain.backup.BackupRuleCycle
import com.homebudget.app.domain.backup.BackupRulePause
import com.homebudget.app.domain.backup.BackupRuleVersion
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.LegacyRule
import com.homebudget.app.domain.recurring.LegacyRuleMapping
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.domain.backup.BackupBill
import com.homebudget.app.domain.backup.BackupBillItem
import com.homebudget.app.domain.backup.BackupItemRule
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BudgetEntity
import com.homebudget.app.data.db.CategoryEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.domain.backup.BackupAccount
import com.homebudget.app.domain.backup.BackupBudget
import com.homebudget.app.domain.backup.BackupCategory
import com.homebudget.app.domain.backup.BackupEntityVersion
import com.homebudget.app.domain.backup.BackupCodec
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupFile
import com.homebudget.app.domain.backup.BackupMember
import com.homebudget.app.domain.backup.BackupMonthLock
import com.homebudget.app.domain.backup.BackupFamilyPerson
import com.homebudget.app.domain.backup.BackupFamilyTag
import com.homebudget.app.domain.backup.BackupFamilyTagMember
import com.homebudget.app.domain.backup.BackupTransactionMember
import com.homebudget.app.domain.backup.BackupInvestmentValue
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.backup.BackupTransaction
import com.homebudget.app.domain.backup.BackupExpenseLine
import com.homebudget.app.domain.backup.BackupValidator
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Local backup storage through the Storage Access Framework. [target]/[source] are content:// URIs. */
class SafBackupStorage @Inject constructor(
    @ApplicationContext private val context: Context,
) : BackupStorage {
    override suspend fun write(target: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(target.toUri(), "wt")
            ?: throw IOException("Cannot open the selected file for writing")
        out.use { it.write(bytes) }
    }

    override suspend fun read(source: String): ByteArray = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source.toUri())
            ?: throw IOException("Cannot open the selected file")
        input.use { stream ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(chunk)
                if (n < 0) break
                buffer.write(chunk, 0, n)
                if (buffer.size() > BackupCodec.MAX_BYTES) throw IOException("The file is too large to be a backup")
            }
            buffer.toByteArray()
        }
    }

    /** Deletes the document; a document that no longer exists is not an error. */
    override suspend fun delete(target: String) {
        withContext(Dispatchers.IO) {
            val uri = target.toUri()
            try {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } catch (e: FileNotFoundException) {
                // Already gone.
            } catch (e: IllegalArgumentException) {
                // Not a document URI: delete it through the provider's own delete.
                context.contentResolver.delete(uri, null, null)
            }
        }
    }
}

/**
 * What a restore did. [legacyRules]: the file was format 9 or older and had repeating transactions, which now ask
 * first (Q13: the success message adds "Repeating transactions now ask first.").
 */
data class ImportSummary(
    val accounts: Int,
    val categories: Int,
    val transactions: Int,
    val legacyRules: Boolean = false,
)

/** Result of [BackupRepository.exportTo] (rows 229, 234; D4.4). */
sealed interface ExportResult {
    /** The backup was written: [transactions] entries, [sizeBytes] bytes. */
    data class Saved(val transactions: Int, val sizeBytes: Int) : ExportResult {
        /** Above 80 % of [BackupCodec.MAX_BYTES]: the success message also gives the size (D4.4). */
        val nearLimit: Boolean get() = sizeBytes.toLong() * 5 > BackupCodec.MAX_BYTES.toLong() * 4
    }

    /** Larger than [BackupCodec.MAX_BYTES] ([sizeBytes]); nothing was written. */
    data class TooLarge(val sizeBytes: Int) : ExportResult

    /** Writing failed; any half-written file was deleted. [reason] is user-presentable. */
    data class Failed(val reason: String) : ExportResult
}

@Singleton
class BackupRepository @Inject constructor(
    private val db: AppDatabase,
    private val storage: BackupStorage,
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val billImages: BillImageStore,
    private val writer: VersionedWriter,
    /** 0.5.0 rows 234, 240: encode, decode, validation and image checks run here (A4.3). */
    @IoDispatcher private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val snapshotJson = Json { encodeDefaults = true }

    /** Reads a consistent snapshot of all data. */
    suspend fun createSnapshot(): BackupFile {
        val currency = settings.settings.first().currencyCode
        return db.withTransaction {
            val accountUids = db.accountDao().getAll().associate { it.id to it.uid }
            val linesByTransaction = db.expenseLineDao().getAll().groupBy { it.transactionId }
            val versionsByRule = db.recurringDao().getAllVersions().groupBy { it.ruleId }
            val cyclesByRule = db.recurringDao().getAllCycles().groupBy { it.ruleId }
            val pausesByRule = db.recurringDao().getAllPauses().groupBy { it.ruleId }
            BackupFile(
                exportedAtEpochMillis = clock.millis(),
                currencyCode = currency,
                accounts = db.accountDao().getAll().map {
                    BackupAccount(
                        it.id, it.name, it.type.name, it.openingBalance, it.includeInTotal, it.archived, it.sortOrder, it.createdAt, it.updatedAt, it.uid, it.isPrivate,
                        creditLimit = it.creditLimit,
                        balanceDate = it.balanceDate?.let { at -> FloatingTime.fromStored(at).toLocalDate().toString() },
                        statementDay = it.statementDay, paymentDueDays = it.paymentDueDays,
                        defaultPaymentAccountUid = it.defaultPaymentAccountUid,
                    )
                },
                categories = db.categoryDao().getAll().map {
                    BackupCategory(it.id, it.name, it.kind.name, it.iconKey, it.colorArgb, it.sortOrder, it.active, it.createdAt, it.updatedAt, it.parentId, it.uid)
                },
                transactions = db.transactionDao().getAll().map {
                    BackupTransaction(
                        id = it.id, type = it.type.name, amount = it.amount, accountId = it.accountId,
                        toAccountId = it.toAccountId, categoryId = it.categoryId, isRefund = it.isRefund,
                        occurredAtIso = FloatingTime.fromStored(it.occurredAt).truncatedTo(ChronoUnit.SECONDS).toString(),
                        note = it.note, payee = it.payee, createdAt = it.createdAt, updatedAt = it.updatedAt,
                        billId = it.billId, recurringId = it.recurringId,
                        uid = it.uid, isPrivate = it.isPrivate,
                        recurringCycle = it.recurringCycle,
                        lines = linesByTransaction[it.id].orEmpty().map { line ->
                            BackupExpenseLine(
                                id = line.id, uid = line.uid, position = line.position, item = line.item,
                                categoryId = line.categoryId, amount = line.amount, quantityMilli = line.quantityMilli,
                                unit = line.unit, systemAdded = line.systemAdded,
                            )
                        },
                    )
                },
                recurringRules = db.recurringDao().getAll().map { rule ->
                    BackupRecurringRule(
                        id = rule.id, createdAt = rule.createdAt, updatedAt = rule.updatedAt,
                        uid = rule.uid, isPrivate = rule.isPrivate,
                        executionMode = rule.executionMode.name, trackedFromCycle = rule.trackedFromCycle,
                        deletedAt = rule.deletedAt, endCycle = rule.endCycle,
                        versions = versionsByRule[rule.id].orEmpty().map { it.toBackup() },
                        cycles = cyclesByRule[rule.id].orEmpty().map { it.toBackup() },
                        pauses = pausesByRule[rule.id].orEmpty().map { it.toBackup() },
                    )
                },
                recurringRuleMembers = db.recurringDao().getAllMembers().map {
                    BackupRecurringRuleMember(it.id, it.uid, it.ruleUid, it.personUid, it.isPrivate)
                },
                budgets = db.budgetDao().getAll().map { BackupBudget(it.id, it.month, it.categoryId, it.limitAmount, it.uid, it.isPrivate) },
                bills = db.billDao().getAll().map {
                    BackupBill(
                        id = it.id, merchant = it.merchant,
                        billDate = FloatingTime.fromStored(it.billDate).truncatedTo(ChronoUnit.SECONDS).toString(),
                        total = it.total, accountId = it.accountId, imageFile = it.imageFile, ocrText = it.ocrText,
                        status = it.status.name, createdAt = it.createdAt, updatedAt = it.updatedAt,
                        uid = it.uid, isPrivate = it.isPrivate,
                        scanned = it.scanned, receiptNumber = it.receiptNumber,
                        keepUntil = it.keepUntil?.let { at -> FloatingTime.fromStored(at).truncatedTo(ChronoUnit.SECONDS).toString() },
                    )
                },
                billItems = db.billDao().getAllItems().map {
                    BackupBillItem(
                        it.id, it.billId, it.position, it.description, it.amount, it.categoryId, it.included, it.uid,
                        quantityMilli = it.quantityMilli, unit = it.unit, systemAdded = it.systemAdded,
                    )
                },
                itemRules = db.itemRuleDao().getAll().map { BackupItemRule(it.key, it.categoryId, it.useCount, it.updatedAt, it.uid) },
                entityVersions = db.entityVersionDao().getAll().map { it.toBackup() },
                monthLocks = db.monthLockDao().getAll().map { BackupMonthLock(it.month, it.closedAt, it.closedBy) },
                members = db.memberDao().getAll().map { it.toBackup() },
                familyPeople = db.familyAllocationDao().getAllPeopleForBackup().map {
                    BackupFamilyPerson(it.id, it.name, it.active, it.createdAt, it.updatedAt, it.uid)
                },
                familyTags = db.familyAllocationDao().getAllTagsForBackup().map {
                    BackupFamilyTag(it.id, it.name, it.active, it.createdAt, it.updatedAt, it.uid)
                },
                familyTagMembers = db.familyAllocationDao().getAllTagMembersForBackup().map {
                    BackupFamilyTagMember(it.id, it.tagUid, it.personUid, it.createdAt, it.uid)
                },
                transactionMembers = db.familyAllocationDao().getAllTransactionMembersForBackup().map {
                    BackupTransactionMember(it.id, it.transactionUid, it.personUid, it.shareAmount, it.isPrivate, it.uid)
                },
                investmentValues = db.investmentValueDao().getAllForBackup().map {
                    BackupInvestmentValue(it.id, accountUids.getValue(it.accountId), it.valueMinor, it.recordedAt, it.isPrivate, it.uid)
                },
            )
        }
    }

    /**
     * Writes a backup of all data to [target]. The size is checked before writing (over [BackupCodec.MAX_BYTES] ->
     * [ExportResult.TooLarge], nothing written, so a restore of the same file can never be refused for size); every
     * write error becomes [ExportResult.Failed] after the half-written file is deleted (rows 229, 234).
     */
    suspend fun exportTo(target: String): ExportResult {
        val snapshot = createSnapshot()
        // The validator is the restore contract: a snapshot it refuses would make an unrestorable backup, so nothing is written.
        withContext(io) { BackupValidator.validate(snapshot) }?.let {
            return ExportResult.Failed("The backup was not created because it could not be restored: $it")
        }
        val bytes = withContext(io) { BackupCodec.encode(snapshot) }
        return writeBackup(bytes, snapshot.transactions.size, target)
    }

    /**
     * The size in bytes of the backup [exportTo] would write now (the same snapshot, encoded the same way, on the IO
     * dispatcher), or null when it cannot be worked out. Nothing is written; never a guess (D4.4).
     */
    suspend fun estimateExportSize(): Int? =
        try {
            val snapshot = createSnapshot()
            withContext(io) { BackupCodec.encode(snapshot) }.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /** Deletes the empty file the system picker created for an export that did not run (row 249). Best effort. */
    suspend fun discardUnusedFile(target: String) = deleteQuietly(target)

    /** The size check and the write of an encoded backup; separate from [exportTo] so both can be tested without a 50 MB database. */
    internal suspend fun writeBackup(bytes: ByteArray, transactions: Int, target: String): ExportResult {
        if (bytes.size > BackupCodec.MAX_BYTES) return ExportResult.TooLarge(bytes.size)
        try {
            storage.write(target, bytes)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { deleteQuietly(target) }
            throw e
        } catch (e: Exception) {
            deleteQuietly(target)
            val reason = if (e is SecurityException) {
                "Permission to write the file was denied"
            } else {
                "The backup could not be written. Choose another location and try again."
            }
            return ExportResult.Failed(reason)
        }
        return ExportResult.Saved(transactions, bytes.size)
    }

    /** Best effort: the half-written file is only a leftover; a failing delete must not hide the write error. */
    private suspend fun deleteQuietly(target: String) {
        try {
            storage.delete(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing more can be done for this file.
        }
    }

    /**
     * At start-up (D4.1, row 240): when [SettingsRepository.pendingRestoreCurrency] is still set, a restore replaced
     * the data but was interrupted before the currency was set; sets that currency, then clears the marker.
     */
    suspend fun resumePendingRestore() {
        val code = settings.pendingRestoreCurrency() ?: return
        if (code in MoneyFormatter.SUPPORTED) settings.setCurrency(code)
        settings.setPendingRestoreCurrency(null)
    }

    /** Reads and fully validates a backup. The database is not modified; any failure is an [BackupDecodeResult.Invalid]. */
    suspend fun inspect(source: String): BackupDecodeResult {
        val bytes = try {
            storage.read(source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return BackupDecodeResult.Invalid(e.message ?: "The file could not be read")
        } catch (e: SecurityException) {
            return BackupDecodeResult.Invalid("Permission to read the file was denied")
        } catch (e: Exception) {
            return BackupDecodeResult.Invalid("Cannot restore from this file")
        }
        return try {
            withContext(io) { BackupCodec.decode(bytes, BackupValidator::validate) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackupDecodeResult.Invalid("Cannot restore from this file")
        }
    }

    /**
     * Replaces ALL current data with the validated backup in one database transaction. Replacing
     * (rather than merging) makes repeated imports of the same file idempotent: it never duplicates.
     * If anything fails, the transaction rolls back and existing data is untouched.
     */
    // REVIEW: backups include private data and Family restores replace both current rows and history.
    suspend fun restore(file: BackupFile): ImportSummary {
        withContext(io) { BackupValidator.validate(file) }?.let { throw IllegalArgumentException(it) }
        val settingsAtRestore = settings.settings.first()
        val existingMembers = db.memberDao().getAll()
        val familyAdmin = if (settingsAtRestore.appMode == AppMode.SHARED) {
            val memberId = settingsAtRestore.currentMemberId
                ?: throw IllegalArgumentException("Only the Family Admin can restore a backup")
            existingMembers.firstOrNull { it.memberId == memberId && it.active && it.role == "ADMIN" }
                ?: throw IllegalArgumentException("Only the Family Admin can restore a backup")
        } else {
            null
        }
        if (familyAdmin != null && file.formatVersion >= 5 &&
            file.members.none { it.memberId == familyAdmin.memberId && it.active && it.role == "ADMIN" }
        ) {
            throw IllegalArgumentException("This backup does not belong to this Family")
        }

        val legacyRules = file.formatVersion < 10
        val withUids = file.withRestorableUids()
        // Photos are not in the backup; keep a bill's photo reference only if that file exists here.
        // Before v9 a photo was the only sign of a scan (as in the v6 migration); decided before the
        // photo reference may be dropped, so the bill stays scanned without its photo.
        val bills = withContext(io) {
            withUids.bills.map {
                it.copy(
                    scanned = if (file.formatVersion >= 9) it.scanned else it.imageFile != null,
                    imageFile = it.imageFile?.takeIf { name -> billImages.file(name) != null },
                )
            }
        }
        val ruleRows = restoredRuleRows(withUids.recurringRules, legacyRules)
        val accountIdsByUid = withUids.accounts.associate { it.uid to it.id }
        val members = if (file.formatVersion >= 5) {
            withUids.members.map { it.toEntity() }
        } else {
            existingMembers
        }
        // D4.1: the marker goes first, so a restore interrupted after the commit still gets its currency at start-up.
        settings.setPendingRestoreCurrency(file.currencyCode)
        try {
          writer.applySystem {
            db.withTransaction {
                DataMaintenanceRepository.deleteAllRows(db)
                db.accountDao().insertAll(withUids.accounts.map {
                    AccountEntity(
                        id = it.id, name = it.name.trim(), type = AccountType.valueOf(it.type),
                        openingBalance = it.openingBalance, includeInTotal = it.includeInTotal,
                        archived = it.archived, sortOrder = it.sortOrder, createdAt = it.createdAt,
                        updatedAt = it.updatedAt, uid = it.uid, isPrivate = it.isPrivate,
                        creditLimit = it.creditLimit,
                        balanceDate = it.balanceDate?.let { d -> FloatingTime.toStored(LocalDate.parse(d).atStartOfDay()) },
                        statementDay = it.statementDay, paymentDueDays = it.paymentDueDays,
                        defaultPaymentAccountUid = it.defaultPaymentAccountUid,
                    )
                })
                // Main groups before groups so the parent foreign key is satisfied.
                db.categoryDao().insertAll(withUids.categories.sortedBy { it.parentId != null }.map {
                    CategoryEntity(
                        id = it.id, name = it.name.trim(), kind = CategoryKind.valueOf(it.kind),
                        iconKey = it.iconKey, colorArgb = it.colorArgb, sortOrder = it.sortOrder,
                        active = it.active, createdAt = it.createdAt, updatedAt = it.updatedAt,
                        parentId = it.parentId, uid = it.uid,
                    )
                })
                db.billDao().insertAll(bills.map {
                    BillEntity(
                        id = it.id, merchant = it.merchant, billDate = FloatingTime.toStored(LocalDateTime.parse(it.billDate)),
                        total = it.total, accountId = it.accountId, imageFile = it.imageFile, ocrText = it.ocrText,
                        status = BillStatus.valueOf(it.status), createdAt = it.createdAt, updatedAt = it.updatedAt,
                        uid = it.uid, isPrivate = it.isPrivate,
                        scanned = it.scanned, receiptNumber = it.receiptNumber?.trim()?.ifEmpty { null },
                        keepUntil = it.keepUntil?.let { at -> FloatingTime.toStored(LocalDateTime.parse(at)) },
                    )
                })
                db.recurringDao().insertAll(ruleRows.rules)
                db.recurringDao().insertVersions(ruleRows.versions)
                db.recurringDao().insertCycles(ruleRows.cycles)
                db.recurringDao().insertPauses(ruleRows.pauses)
                db.transactionDao().insertAll(withUids.transactions.map {
                    TransactionEntity(
                        id = it.id, type = TransactionType.valueOf(it.type), amount = it.amount, accountId = it.accountId,
                        toAccountId = it.toAccountId, categoryId = it.categoryId, isRefund = it.isRefund,
                        occurredAt = FloatingTime.toStored(LocalDateTime.parse(it.occurredAtIso)),
                        note = it.note, payee = it.payee, createdAt = it.createdAt, updatedAt = it.updatedAt,
                        billId = it.billId, recurringId = it.recurringId, recurringCycle = it.recurringCycle,
                        uid = it.uid, isPrivate = it.isPrivate,
                    )
                })
                // v9: lines after their expenses (foreign key); the validator checked they add up.
                db.expenseLineDao().insertAll(withUids.transactions.flatMap { t ->
                    t.lines.map {
                        ExpenseLineEntity(
                            id = it.id, transactionId = t.id, position = it.position, item = it.item,
                            categoryId = it.categoryId, amount = it.amount, quantityMilli = it.quantityMilli,
                            // The validator checks the trimmed unit, so the trimmed one is stored.
                            unit = it.unit?.trim()?.ifEmpty { null }, systemAdded = it.systemAdded, uid = it.uid,
                        )
                    }
                })
                db.budgetDao().insertAll(withUids.budgets.map {
                    BudgetEntity(it.id, it.month, it.categoryId, it.limitAmount, it.uid, it.isPrivate)
                })
                db.billDao().insertItems(withUids.billItems.map {
                    BillItemEntity(
                        it.id, it.billId, it.position, it.description, it.amount, it.categoryId, it.included, it.uid,
                        quantityMilli = it.quantityMilli, unit = it.unit, systemAdded = it.systemAdded,
                    )
                })
                db.itemRuleDao().insertAll(withUids.itemRules.map {
                    ItemRuleEntity(it.key, it.categoryId, it.useCount, it.updatedAt, it.uid)
                })
                db.monthLockDao().insertAll(withUids.monthLocks.map {
                    MonthLockEntity(it.month, it.closedAt, it.closedBy)
                })
                db.memberDao().insertAll(members)
                if (file.formatVersion >= 6) {
                    db.familyAllocationDao().insertPeople(withUids.familyPeople.map {
                        FamilyPersonEntity(it.id, it.name, it.active, it.createdAt, it.updatedAt, it.uid)
                    })
                    db.familyAllocationDao().insertTags(withUids.familyTags.map {
                        FamilyTagEntity(it.id, it.name, it.active, it.createdAt, it.updatedAt, it.uid)
                    })
                    db.familyAllocationDao().insertTagMembers(withUids.familyTagMembers.map {
                        FamilyTagMemberEntity(it.id, it.tagUid, it.personUid, it.createdAt, it.uid)
                    })
                    db.familyAllocationDao().insertTransactionMembers(withUids.transactionMembers.map {
                        TransactionMemberEntity(
                            it.id, it.transactionUid, it.personUid, it.shareAmount, it.isPrivate, it.uid,
                        )
                    })
                }
                if (file.formatVersion >= 10) {
                    db.recurringDao().insertMembers(withUids.recurringRuleMembers.map {
                        RecurringRuleMemberEntity(it.id, it.uid, it.ruleUid, it.personUid, it.isPrivate)
                    })
                }
                if (file.formatVersion >= 7) {
                    db.investmentValueDao().insertAll(withUids.investmentValues.map { value ->
                        InvestmentValueEntity(
                            id = value.id,
                            accountId = accountIdsByUid.getValue(value.accountUid),
                            valueMinor = value.valueMinor,
                            recordedAt = value.recordedAt,
                            isPrivate = value.isPrivate,
                            uid = value.uid,
                        )
                    })
                }
                if (file.formatVersion >= 5) {
                    db.entityVersionDao().insertAll(withUids.entityVersions.map { it.toEntity() })
                    if (familyAdmin != null) {
                        db.entityVersionDao().insertAll(
                            buildInitialVersions().map { restored ->
                                val previous = withUids.entityVersions
                                    .asSequence()
                                    .filter {
                                        it.entityType == restored.entityType && it.entityUid == restored.entityUid &&
                                            it.status == "APPROVED" && it.kind != "MERGED_REQUEST"
                                    }
                                    .maxOfOrNull { it.version } ?: 0
                                restored.copy(
                                    version = previous + 1,
                                    baseVersion = previous,
                                    kind = "RESTORE",
                                    authorId = familyAdmin.memberId,
                                    authorName = familyAdmin.name,
                                    createdAt = clock.millis(),
                                )
                            },
                        )
                    }
                } else {
                    db.entityVersionDao().insertAll(buildInitialVersions())
                }
            }
          }
        } catch (e: Throwable) {
            // Rolled back: nothing was replaced, so no currency is pending.
            withContext(NonCancellable) { settings.setPendingRestoreCurrency(null) }
            throw e
        }
        // Every row was replaced (and committed): pending Undo and the discarded entry hold ids of the old data.
        DataMaintenanceRepository.markDataReplaced(db)
        withContext(io) { billImages.deleteAllExcept(bills.mapNotNullTo(HashSet()) { it.imageFile }) }
        settings.setCurrency(file.currencyCode)
        settings.setPendingRestoreCurrency(null)
        return ImportSummary(
            withUids.accounts.size, withUids.categories.size, withUids.transactions.size,
            legacyRules = legacyRules && withUids.recurringRules.isNotEmpty(),
        )
    }

    private fun BackupFile.withRestorableUids(): BackupFile {
        // One "used" set per list, so a blank or repeated uid within that list gets a fresh one.
        fun <T> List<T>.uniqueUids(uidOf: (T) -> String, copyUid: (T, String) -> T): List<T> {
            val used = HashSet<String>()
            return map { value ->
                val uid = uidOf(value).takeIf { it.isNotBlank() && used.add(it) } ?: UUID.randomUUID().toString().also(used::add)
                copyUid(value, uid)
            }
        }
        return copy(
            accounts = accounts.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            categories = categories.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            transactions = transactions.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            bills = bills.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            billItems = billItems.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            budgets = budgets.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            recurringRules = recurringRules.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            itemRules = itemRules.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            familyPeople = familyPeople.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            familyTags = familyTags.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            familyTagMembers = familyTagMembers.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            transactionMembers = transactionMembers.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
            investmentValues = investmentValues.uniqueUids({ it.uid }, { v, uid -> v.copy(uid = uid) }),
        )
    }

    private suspend fun buildInitialVersions(): List<EntityVersionEntity> {
        val accounts = db.accountDao().getAll()
        val categories = db.categoryDao().getAll()
        val bills = db.billDao().getAll()
        val recurring = db.recurringDao().getAll()
        val ruleVersions = db.recurringDao().getAllVersions()
        val ruleCycles = db.recurringDao().getAllCycles()
        val rulePauses = db.recurringDao().getAllPauses()
        val ruleMembers = db.recurringDao().getAllMembers()
        val privateRuleIds = recurring.filter { it.isPrivate }.map { it.id }.toSet()
        val references = SnapshotReferences(
            accountUidsById = accounts.associate { it.id to it.uid },
            categoryUidsById = categories.associate { it.id to it.uid },
            billUidsById = bills.associate { it.id to it.uid },
            recurringRuleUidsById = recurring.associate { it.id to it.uid },
        )
        val versions = mutableListOf<EntityVersionEntity>()
        fun add(type: String, uid: String, json: String, private: Boolean = false, format: Int = 1) {
            versions += EntityVersionEntity(
                entityType = type,
                entityUid = uid,
                version = 1,
                status = "APPROVED",
                baseVersion = 0,
                kind = "ADD",
                deleted = false,
                snapshot = json,
                snapshotFormat = format,
                authorId = "me",
                authorName = "You",
                createdAt = clock.millis(),
                isPrivate = private,
                eventUid = UUID.randomUUID().toString(),
            )
        }
        accounts.forEach { add("account", it.uid, snapshotJson.encodeToString(it.toSnapshot()), it.isPrivate) }
        categories.forEach { add("category", it.uid, snapshotJson.encodeToString(it.toSnapshot(references))) }
        val linesByTransaction = db.expenseLineDao().getAll().groupBy { it.transactionId }
        db.transactionDao().getAll().forEach {
            val lines = linesByTransaction[it.id].orEmpty()
            add("transaction", it.uid, snapshotJson.encodeToString(it.toSnapshot(references, lines)), it.isPrivate)
        }
        bills.forEach { add("bill", it.uid, snapshotJson.encodeToString(it.toSnapshot(references)), it.isPrivate) }
        db.billDao().getAllItems().forEach {
            add("bill_item", it.uid, snapshotJson.encodeToString(it.toSnapshot(references)))
        }
        db.budgetDao().getAll().forEach {
            add("budget", it.uid, snapshotJson.encodeToString(it.toSnapshot(references)), it.isPrivate)
        }
        recurring.forEach {
            add(RepeatingHistoryTypes.RULE, it.uid, snapshotJson.encodeToString(it.toSnapshot()), it.isPrivate, RepeatingHistoryTypes.RULE_FORMAT)
        }
        ruleVersions.forEach {
            add(RepeatingHistoryTypes.VERSION, it.uid, snapshotJson.encodeToString(it.toSnapshot(references)), it.ruleId in privateRuleIds)
        }
        ruleCycles.forEach {
            add(RepeatingHistoryTypes.CYCLE, it.uid, snapshotJson.encodeToString(it.toSnapshot(references)), it.ruleId in privateRuleIds)
        }
        rulePauses.forEach {
            add(RepeatingHistoryTypes.PAUSE, it.uid, snapshotJson.encodeToString(it.toSnapshot(references)), it.ruleId in privateRuleIds)
        }
        ruleMembers.forEach {
            add(RepeatingHistoryTypes.MEMBER, it.uid, snapshotJson.encodeToString(it.toSnapshot()), it.isPrivate)
        }
        db.itemRuleDao().getAll().forEach {
            add("item_rule", it.uid, snapshotJson.encodeToString(it.toSnapshot(references)))
        }
        db.monthLockDao().getAll().forEach {
            add("month_lock", it.month.toString(), snapshotJson.encodeToString(it.toSnapshot()))
        }
        db.memberDao().getAll().forEach {
            add("member", it.memberId, snapshotJson.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getAllPeopleForBackup().forEach {
            add("family_person", it.uid, snapshotJson.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getAllTagsForBackup().forEach {
            add("family_tag", it.uid, snapshotJson.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getAllTagMembersForBackup().forEach {
            add("family_tag_member", it.uid, snapshotJson.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getAllTransactionMembersForBackup().forEach {
            add("transaction_member", it.uid, snapshotJson.encodeToString(it.toSnapshot()), it.isPrivate)
        }
        db.investmentValueDao().getAllForBackup().forEach {
            add("investment_value", it.uid, snapshotJson.encodeToString(it.toSnapshot(references)), it.isPrivate)
        }
        return versions
    }
}

private fun EntityVersionEntity.toBackup() = BackupEntityVersion(
    id = id,
    entityType = entityType,
    entityUid = entityUid,
    version = version,
    status = status,
    baseVersion = baseVersion,
    kind = kind,
    deleted = deleted,
    snapshot = snapshot,
    snapshotFormat = snapshotFormat,
    authorId = authorId,
    authorName = authorName,
    createdAt = createdAt,
    decidedBy = decidedBy,
    decidedAt = decidedAt,
    decisionNote = decisionNote,
    bulkId = bulkId,
    isPrivate = isPrivate,
    eventUid = eventUid,
    archived = archived,
)

private fun BackupEntityVersion.toEntity() = EntityVersionEntity(
    id = id,
    entityType = entityType,
    entityUid = entityUid,
    version = version,
    status = status,
    baseVersion = baseVersion,
    kind = kind,
    deleted = deleted,
    snapshot = snapshot,
    snapshotFormat = snapshotFormat,
    authorId = authorId,
    authorName = authorName,
    createdAt = createdAt,
    decidedBy = decidedBy,
    decidedAt = decidedAt,
    decisionNote = decisionNote,
    bulkId = bulkId,
    isPrivate = isPrivate,
    eventUid = eventUid,
    archived = archived,
)

private fun MemberEntity.toBackup() = BackupMember(
    memberId = memberId,
    email = email,
    name = name,
    role = role,
    active = active,
    appVersionCode = appVersionCode,
    appVersionName = appVersionName,
    syncFormat = syncFormat,
    lastSeenAt = lastSeenAt,
)

private fun BackupMember.toEntity() = MemberEntity(
    memberId = memberId,
    email = email,
    name = name,
    role = role,
    active = active,
    appVersionCode = appVersionCode,
    appVersionName = appVersionName,
    syncFormat = syncFormat,
    lastSeenAt = lastSeenAt,
)

private fun RecurringRuleVersionEntity.toBackup() = BackupRuleVersion(
    id = id, uid = uid, effectiveFromCycle = effectiveFromCycle, type = type.name, amountMode = amountMode.name,
    amount = amount, accountId = accountId, toAccountId = toAccountId, categoryId = categoryId, isRefund = isRefund,
    note = note, payee = payee, frequency = frequency.name, interval = interval,
    startAt = FloatingTime.fromStored(startAt).truncatedTo(ChronoUnit.SECONDS).toString(),
    billOffsetDays = billOffsetDays, anchorCycle = anchorCycle, createdAt = createdAt,
)

private fun RecurringCycleEntity.toBackup() = BackupRuleCycle(id, uid, cycle, state.name, createdAt, updatedAt)

private fun RecurringPauseEntity.toBackup() = BackupRulePause(id, uid, fromCycle, toCycle, pausedAt, resumedAt)

private fun derivedUid(kind: String, parentUid: String): String =
    UUID.nameUUIDFromBytes("$kind:$parentUid".toByteArray(Charsets.UTF_8)).toString()

/** Rows of the repeating rules to restore (all four tables). */
private class RestoredRuleRows(
    val rules: List<RecurringRuleEntity>,
    val versions: List<RecurringRuleVersionEntity>,
    val cycles: List<RecurringCycleEntity>,
    val pauses: List<RecurringPauseEntity>,
)

/**
 * v10 rules are restored as written. Format 9 and older rules (one flat configuration) go through
 * [LegacyRuleMapping] (D3.3 + G1): Ask me first, one version from cycle 0, no cycle records, no people. A stray
 * destination account on income/expense, or category/refund flag on a transfer, is dropped (D3.10).
 */
private fun restoredRuleRows(rules: List<BackupRecurringRule>, legacy: Boolean): RestoredRuleRows {
    val ruleRows = ArrayList<RecurringRuleEntity>()
    val versions = ArrayList<RecurringRuleVersionEntity>()
    val cycles = ArrayList<RecurringCycleEntity>()
    val pauses = ArrayList<RecurringPauseEntity>()
    for (r in rules) {
        if (!legacy) {
            ruleRows += RecurringRuleEntity(
                id = r.id, uid = r.uid, isPrivate = r.isPrivate, createdAt = r.createdAt, updatedAt = r.updatedAt,
                executionMode = ExecutionMode.valueOf(requireNotNull(r.executionMode)),
                trackedFromCycle = r.trackedFromCycle, deletedAt = r.deletedAt, endCycle = r.endCycle,
            )
            r.versions.mapTo(versions) {
                RecurringRuleVersionEntity(
                    id = it.id, uid = it.uid, ruleId = r.id, effectiveFromCycle = it.effectiveFromCycle,
                    anchorCycle = it.anchorCycle, type = TransactionType.valueOf(it.type),
                    amountMode = AmountMode.valueOf(it.amountMode), amount = it.amount, accountId = it.accountId,
                    toAccountId = it.toAccountId, categoryId = it.categoryId, isRefund = it.isRefund,
                    note = it.note, payee = it.payee, frequency = Frequency.valueOf(it.frequency),
                    interval = it.interval, startAt = FloatingTime.toStored(LocalDateTime.parse(it.startAt)),
                    billOffsetDays = it.billOffsetDays, createdAt = it.createdAt,
                )
            }
            r.cycles.mapTo(cycles) {
                RecurringCycleEntity(it.id, it.uid, r.id, it.cycle, CycleState.valueOf(it.state), it.createdAt, it.updatedAt)
            }
            r.pauses.mapTo(pauses) {
                RecurringPauseEntity(it.id, it.uid, r.id, it.fromCycle, it.toCycle, it.pausedAt, it.resumedAt)
            }
        } else {
            val type = TransactionType.valueOf(requireNotNull(r.type))
            val mapped = LegacyRuleMapping.map(
                LegacyRule(
                    type = type, amount = requireNotNull(r.amount), accountId = requireNotNull(r.accountId),
                    toAccountId = r.toAccountId.takeIf { type == TransactionType.TRANSFER },
                    categoryId = r.categoryId.takeIf { type != TransactionType.TRANSFER },
                    isRefund = r.isRefund && type != TransactionType.TRANSFER,
                    note = r.note, payee = r.payee, frequency = Frequency.valueOf(requireNotNull(r.frequency)),
                    interval = requireNotNull(r.interval), startAt = LocalDateTime.parse(requireNotNull(r.startAt)),
                    postedCount = requireNotNull(r.postedCount), active = requireNotNull(r.active),
                    amountChanges = r.amountChanges, updatedAt = r.updatedAt,
                ),
            )
            ruleRows += RecurringRuleEntity(
                id = r.id, uid = r.uid, isPrivate = r.isPrivate, createdAt = r.createdAt, updatedAt = r.updatedAt,
                executionMode = mapped.mode, trackedFromCycle = mapped.trackedFrom,
            )
            val v = mapped.version
            // Same file, same rows: the version and pause take the rule's id and a uid derived from the rule's uid,
            // so restoring one old file twice gives identical data.
            versions += RecurringRuleVersionEntity(
                id = r.id, uid = derivedUid("rule-version", r.uid), ruleId = r.id, effectiveFromCycle = v.effectiveFrom, anchorCycle = v.anchorCycle, type = v.type,
                amountMode = v.amountMode, amount = v.amount, accountId = v.accountId, toAccountId = v.toAccountId,
                categoryId = v.categoryId, isRefund = v.isRefund, note = v.note, payee = v.payee,
                frequency = v.frequency, interval = v.interval, startAt = FloatingTime.toStored(v.startAt),
                billOffsetDays = v.billOffsetDays, createdAt = r.updatedAt,
            )
            mapped.pause?.let {
                pauses += RecurringPauseEntity(
                    id = r.id, uid = derivedUid("rule-pause", r.uid), ruleId = r.id, fromCycle = it.fromCycle, toCycle = it.toCycle, pausedAt = it.pausedAt, resumedAt = it.resumedAt,
                )
            }
        }
    }
    return RestoredRuleRows(ruleRows, versions, cycles, pauses)
}
