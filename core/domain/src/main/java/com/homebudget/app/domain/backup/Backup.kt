package com.homebudget.app.domain.backup

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.GregorianCalendar
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup file format: JSON, from format 11 inside a ZIP file (see [BackupCodec]). [formatVersion] is independent of the Room schema version so the file
 * format can stay stable across database migrations. Readers must reject newer formats.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT_ID,
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val exportedAtEpochMillis: Long,
    val currencyCode: String,
    val accounts: List<BackupAccount>,
    val categories: List<BackupCategory>,
    val transactions: List<BackupTransaction>,
    val budgets: List<BackupBudget> = emptyList(),
    /** v2. Bill photos themselves are NOT included; [BackupBill.imageFile] is only a reference. */
    val bills: List<BackupBill> = emptyList(),
    val billItems: List<BackupBillItem> = emptyList(),
    val itemRules: List<BackupItemRule> = emptyList(),
    /** v3. */
    val recurringRules: List<BackupRecurringRule> = emptyList(),
    /** v4. */
    val inventoryItems: List<BackupInventoryItem> = emptyList(),
    val purchaseRequests: List<BackupPurchaseRequest> = emptyList(),
    val proposals: List<BackupProposal> = emptyList(),
    /** v5. */
    val entityVersions: List<BackupEntityVersion> = emptyList(),
    val monthLocks: List<BackupMonthLock> = emptyList(),
    val members: List<BackupMember> = emptyList(),
    /** v6. Expense attribution is separate from the household sign-in roster. */
    val familyPeople: List<BackupFamilyPerson> = emptyList(),
    val familyTags: List<BackupFamilyTag> = emptyList(),
    val familyTagMembers: List<BackupFamilyTagMember> = emptyList(),
    val transactionMembers: List<BackupTransactionMember> = emptyList(),
    /** v7. */
    val investmentValues: List<BackupInvestmentValue> = emptyList(),
    /** v10. People of repeating expenses; rule versions, cycles and pauses are nested in [BackupRecurringRule]. */
    val recurringRuleMembers: List<BackupRecurringRuleMember> = emptyList(),
    /** v11. Household stock and the shopping list. [inventoryItems] and [purchaseRequests] stay unused. */
    val stockItems: List<BackupStockItem> = emptyList(),
    val stockUse: List<BackupStockUse> = emptyList(),
    val itemAliases: List<BackupItemAlias> = emptyList(),
    val notStockNames: List<BackupNotStockName> = emptyList(),
    val stockEvents: List<BackupStockEvent> = emptyList(),
    val shoppingItems: List<BackupShoppingItem> = emptyList(),
    /** v11. The Household stock switch; null = the backup doesn't say, so the switch is left as it is. */
    val householdStock: Boolean? = null,
    /** v11. */
    val paymentMethods: List<BackupPaymentMethod> = emptyList(),
    val paymentMethodAccounts: List<BackupPaymentMethodAccount> = emptyList(),
    val purposes: List<BackupPurpose> = emptyList(),
    val reminderOccurrences: List<BackupReminderOccurrence> = emptyList(),
    /** v11. */
    val vouchers: List<BackupVoucher> = emptyList(),
    val rewardPrograms: List<BackupRewardProgram> = emptyList(),
) {
    companion object {
        const val FORMAT_ID = "homebudget.backup"

        /** 1: Phase 1. 2: bill data. 3: recurring rules. 4: staged inventory/proposals. 5: v4 history. 6: family expense attribution. 7: investment values. 8: changing recurring amounts. 9: expense lines, bill line quantity/unit/system-added, bill scanned/receipt number/keep until. 10: card fields, repeating rules as header + versions + cycles + pauses + people, transaction cycle. 11: ZIP file; household stock and shopping list, payment methods, purposes, reminder records, card payment type, reminder days, member order, Track stock, gift and reloadable card expiry dates, vouchers and reward programs. */
        const val CURRENT_FORMAT_VERSION = 11
    }
}

@Serializable
data class BackupAccount(
    val id: Long, val name: String, val type: String, val openingBalance: Long,
    val includeInTotal: Boolean, val archived: Boolean, val sortOrder: Int,
    val createdAt: Long, val updatedAt: Long,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
    val isPrivate: Boolean = false,
    /** v10, credit card only: limit in minor units. */
    val creditLimit: Long? = null,
    /** v10, credit card only: ISO date (yyyy-MM-dd) the opening debt was counted. */
    val balanceDate: String? = null,
    /** v10, credit card only: 1..31, set together with [paymentDueDays] or both null. */
    val statementDay: Int? = null,
    /** v10, credit card only: 0..60. */
    val paymentDueDays: Int? = null,
    /** v10, credit card only: uid of the default "Paid from" account. */
    val defaultPaymentAccountUid: String? = null,
    /** v11, gift and reloadable cards only: ISO date (yyyy-MM-dd). */
    val expiresOn: String? = null,
)

@Serializable
data class BackupCategory(
    val id: Long, val name: String, val kind: String, val iconKey: String, val colorArgb: Long,
    val sortOrder: Int, val active: Boolean, val createdAt: Long, val updatedAt: Long,
    /** v2: main group id for a group. */
    val parentId: Long? = null,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
    /** v11. */
    val trackStock: Boolean? = null,
)

@Serializable
data class BackupTransaction(
    val id: Long, val type: String, val amount: Long, val accountId: Long,
    val toAccountId: Long? = null, val categoryId: Long? = null, val isRefund: Boolean = false,
    /** Floating local date-time in ISO-8601 (yyyy-MM-ddTHH:mm:ss), no zone. */
    @SerialName("occurredAt") val occurredAtIso: String,
    val note: String = "", val payee: String = "", val createdAt: Long, val updatedAt: Long,
    /** v2. */
    val billId: Long? = null,
    /** v3. */
    val recurringId: Long? = null,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
    val isPrivate: Boolean = false,
    /** v9. Item lines (Add items), nested so they always travel with their expense; empty in older formats. */
    val lines: List<BackupExpenseLine> = emptyList(),
    /** v10. The cycle of [recurringId] this entry was saved for; null for a plain or pre-v10 entry. */
    val recurringCycle: Int? = null,
    /** v11. */
    val paymentMethodId: Long? = null,
    val purposeId: Long? = null,
)

/** v9. One item line of an expense; [amount] in minor units, lines add up to the expense amount. */
@Serializable
data class BackupExpenseLine(
    val id: Long,
    val uid: String,
    val position: Int,
    val item: String,
    val categoryId: Long,
    val amount: Long,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    /** v11. [stockPicked] without an item means "Not a stock item". */
    val stockItemId: Long? = null,
    val stockPicked: Boolean = false,
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

@Serializable
data class BackupBudget(
    val id: Long,
    val month: Int,
    val categoryId: Long? = null,
    val limitAmount: Long,
    val uid: String = "",
    val isPrivate: Boolean = false,
)

@Serializable
data class BackupBill(
    val id: Long, val merchant: String,
    /** Floating local date-time in ISO-8601, like [BackupTransaction.occurredAtIso]. */
    val billDate: String,
    val total: Long? = null, val accountId: Long? = null, val imageFile: String? = null, val ocrText: String? = null,
    val status: String, val createdAt: Long, val updatedAt: Long,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
    val isPrivate: Boolean = false,
    /** v9. Older formats restore it as "has a photo", like the v6 migration. */
    val scanned: Boolean = false,
    val receiptNumber: String? = null,
    /** v9. Floating local date-time in ISO-8601, like [billDate]; null = not kept for warranty. */
    val keepUntil: String? = null,
    /** v11. */
    val paymentMethodId: Long? = null,
    val purposeId: Long? = null,
)

@Serializable
data class BackupBillItem(
    val id: Long, val billId: Long, val position: Int, val description: String, val amount: Long,
    val categoryId: Long? = null, val included: Boolean = true,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
    /** v9. */
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val systemAdded: Boolean = false,
    /** v11, as on [BackupExpenseLine]. */
    val stockItemId: Long? = null,
    val stockPicked: Boolean = false,
    val packMilli: Long? = null,
    val packUnit: String? = null,
)

/**
 * A repeating rule. v10: header ([executionMode], [trackedFromCycle], [deletedAt], [endCycle]) with nested [versions],
 * [cycles] and [pauses]; the flat fields below are then null. v9 and older: only the flat fields are set (the old
 * single-configuration rule), restored through `LegacyRuleMapping`.
 */
@Serializable
data class BackupRecurringRule(
    val id: Long,
    /** Flat legacy fields (format 9 and older; written as null in v10). */
    val type: String? = null,
    val amount: Long? = null,
    val accountId: Long? = null,
    val toAccountId: Long? = null, val categoryId: Long? = null, val isRefund: Boolean = false,
    val note: String = "", val payee: String = "",
    val frequency: String? = null, val interval: Int? = null,
    /** Floating local date-time in ISO-8601 of the first occurrence. */
    val startAt: String? = null,
    val postedCount: Int? = null, val active: Boolean? = null, val createdAt: Long, val updatedAt: Long,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
    val isPrivate: Boolean = false,
    /** v8. */
    val amountChanges: Boolean = false,
    /** v10: ASK or AUTO. */
    val executionMode: String? = null,
    /** v10: cycles below this are pre-v7 history. */
    val trackedFromCycle: Int = 0,
    /** v10: instant (ms) of the soft delete; set together with [endCycle]. */
    val deletedAt: Long? = null,
    /** v10: first cycle that no longer exists after a delete. */
    val endCycle: Int? = null,
    val versions: List<BackupRuleVersion> = emptyList(),
    val cycles: List<BackupRuleCycle> = emptyList(),
    val pauses: List<BackupRulePause> = emptyList(),
)

/** v10. One effective-dated configuration of a rule; [anchorCycle] is the cycle whose due date-time is [startAt] (G1). */
@Serializable
data class BackupRuleVersion(
    val id: Long,
    val uid: String,
    val effectiveFromCycle: Int,
    val type: String,
    val amountMode: String,
    val amount: Long? = null,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val isRefund: Boolean = false,
    val note: String = "",
    val payee: String = "",
    val frequency: String,
    val interval: Int,
    /** Floating local date-time in ISO-8601. */
    val startAt: String,
    val billOffsetDays: Int? = null,
    val anchorCycle: Int,
    val createdAt: Long,
    /** v11. */
    val cardPaymentType: String? = null,
    val reminderDays: Int? = null,
)

/** v10. A stored cycle record: SKIPPED, RECORDED or KEPT. */
@Serializable
data class BackupRuleCycle(
    val id: Long,
    val uid: String,
    val cycle: Int,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v10. Cycles in [[fromCycle], [toCycle]) are paused; [toCycle] null = paused now. */
@Serializable
data class BackupRulePause(
    val id: Long,
    val uid: String,
    val fromCycle: Int,
    val toCycle: Int? = null,
    val pausedAt: Long,
    val resumedAt: Long? = null,
)

/** v10. A person a repeating expense is for. */
@Serializable
data class BackupRecurringRuleMember(
    val id: Long,
    val uid: String,
    val ruleUid: String,
    val personUid: String,
    val isPrivate: Boolean = false,
)

@Serializable
data class BackupInventoryItem(
    val id: Long, val name: String, val unit: String, val quantityMilli: Long, val lowStockMilli: Long = 0,
    val note: String = "", val archived: Boolean = false, val createdAt: Long, val updatedAt: Long,
)

@Serializable
data class BackupPurchaseRequest(
    val id: Long, val itemId: Long, val quantityMilli: Long, val note: String = "", val status: String,
    val requestedBy: String = "", val decisionNote: String = "", val createdAt: Long, val updatedAt: Long,
)

@Serializable
data class BackupProposal(
    val id: Long, val uuid: String, val kind: String, val status: String, val authorId: String, val authorName: String,
    val payload: String, val summary: String, val reason: String = "", val createdAt: Long,
    val decidedAt: Long? = null, val resultId: Long? = null,
)

@Serializable
data class BackupItemRule(
    val key: String,
    val categoryId: Long,
    val useCount: Int,
    val updatedAt: Long,
    val uid: String = "",
)

@Serializable
data class BackupEntityVersion(
    val id: Long = 0,
    val entityType: String,
    val entityUid: String,
    val version: Int,
    val status: String,
    val baseVersion: Int,
    val kind: String,
    val deleted: Boolean,
    val snapshot: String,
    val snapshotFormat: Int,
    val authorId: String,
    val authorName: String,
    val createdAt: Long,
    val decidedBy: String? = null,
    val decidedAt: Long? = null,
    val decisionNote: String? = null,
    val bulkId: String? = null,
    val isPrivate: Boolean = false,
    val eventUid: String,
    val archived: Boolean = false,
)

@Serializable
data class BackupMonthLock(
    val month: Int,
    val closedAt: Long,
    val closedBy: String,
)

@Serializable
data class BackupMember(
    val memberId: String,
    val email: String,
    val name: String,
    val role: String,
    val active: Boolean,
    val appVersionCode: Int,
    val appVersionName: String,
    val syncFormat: Int,
    val lastSeenAt: Long? = null,
)

@Serializable
data class BackupFamilyPerson(
    val id: Long,
    val name: String,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val uid: String,
    /** v11. Null in older formats; members are then numbered by name during restore. */
    val sortOrder: Int? = null,
)

@Serializable
data class BackupFamilyTag(
    val id: Long,
    val name: String,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val uid: String,
)

@Serializable
data class BackupFamilyTagMember(
    val id: Long,
    val tagUid: String,
    val personUid: String,
    val createdAt: Long,
    val uid: String,
)

@Serializable
data class BackupTransactionMember(
    val id: Long,
    val transactionUid: String,
    val personUid: String,
    val shareAmount: Long,
    val isPrivate: Boolean,
    val uid: String,
)

@Serializable
data class BackupInvestmentValue(
    val id: Long,
    val accountUid: String,
    val valueMinor: Long,
    val recordedAt: Long,
    val isPrivate: Boolean,
    val uid: String,
)

/** v11. A household stock item (`inventory_items`). Quantities are thousandths of the unit. */
@Serializable
data class BackupStockItem(
    val id: Long,
    val uid: String,
    val name: String,
    /** Restored as written; never compared with [name]. */
    val nameKey: String,
    val unit: String,
    val packMilli: Long? = null,
    val packUnit: String? = null,
    val categoryId: Long? = null,
    val lowStockMilli: Long = 0,
    val keepDays: Int? = null,
    val note: String = "",
    val verified: Boolean = false,
    val active: Boolean = true,
    val mergedInto: Long? = null,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v11. [quantityMilli] is used per [days] days from [fromDate] (yyyy-MM-dd) onwards. */
@Serializable
data class BackupStockUse(
    val id: Long,
    val itemId: Long,
    val fromDate: String,
    val quantityMilli: Long,
    val unit: String,
    val days: Int,
    val isPrivate: Boolean = false,
)

/** v11. Another name ([key]) of a stock item. */
@Serializable
data class BackupItemAlias(
    val id: Long,
    val key: String,
    val itemId: Long,
    val isPrivate: Boolean = false,
)

/** v11. A name that is not a stock item. */
@Serializable
data class BackupNotStockName(
    val key: String,
    val isPrivate: Boolean = false,
)

/** v11. A count, waste or return. The id decides the order of events of the same minute, so it is kept. */
@Serializable
data class BackupStockEvent(
    val id: Long,
    val uid: String,
    val itemId: Long,
    val kind: String,
    val quantityMilli: Long,
    val unit: String,
    /** Floating local date-time in ISO-8601, cut to the minute. */
    val at: String,
    val isPrivate: Boolean = false,
)

/** v11. An entry of the shopping list; it holds no money. */
@Serializable
data class BackupShoppingItem(
    val id: Long,
    val uid: String,
    val name: String,
    val quantityMilli: Long? = null,
    val unit: String? = null,
    val priority: String,
    val categoryId: Long? = null,
    /** yyyy-MM-dd. */
    val buyBy: String? = null,
    val stockItemId: Long? = null,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v11. */
@Serializable
data class BackupPaymentMethod(
    val id: Long,
    val uid: String,
    val name: String,
    val type: String,
    val active: Boolean = true,
    val sortOrder: Int = 0,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v11. An account linked to a payment method. [isDefault]: the method is the default of this account. */
@Serializable
data class BackupPaymentMethodAccount(
    val id: Long,
    val methodId: Long,
    val accountId: Long,
    val isDefault: Boolean = false,
)

/** v11. */
@Serializable
data class BackupPurpose(
    val id: Long,
    val uid: String,
    val name: String,
    val active: Boolean = true,
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v11. A voucher; dates are yyyy-MM-dd. It holds no code or PIN. */
@Serializable
data class BackupVoucher(
    val id: Long,
    val uid: String,
    val name: String,
    val merchant: String = "",
    val valueMinor: Long? = null,
    val validFrom: String? = null,
    val expiresOn: String? = null,
    /** ACTIVE or USED. */
    val state: String,
    val usedOn: String? = null,
    val archived: Boolean = false,
    val note: String = "",
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v11. A reward points program; dates are yyyy-MM-dd. */
@Serializable
data class BackupRewardProgram(
    val id: Long,
    val uid: String,
    val name: String,
    val points: Long? = null,
    val pointsAsOf: String? = null,
    val expiresOn: String? = null,
    val active: Boolean = true,
    val note: String = "",
    val isPrivate: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** v11. A reminder that was delivered, snoozed, cancelled or skipped; dates are yyyy-MM-dd. */
@Serializable
data class BackupReminderOccurrence(
    val id: Long,
    val uid: String,
    val ruleId: Long,
    val cycle: Int,
    val kind: String,
    val state: String,
    val fireOn: String,
    val deliveredOn: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Result of decoding + validating a backup file. Nothing touches the database until this is Valid. */
sealed interface BackupDecodeResult {
    data class Valid(val file: BackupFile) : BackupDecodeResult
    data class Invalid(val reason: String) : BackupDecodeResult
}

/**
 * Where backup bytes are read from / written to. The local implementation uses the Storage Access
 * Framework; a future cloud provider (e.g. Google Drive) implements the same interface without any
 * change to serialization, validation or the database import logic.
 */
interface BackupStorage {
    suspend fun write(target: String, bytes: ByteArray)
    suspend fun read(source: String): ByteArray

    /**
     * Deletes [target] (0.5.0 rows 229, 249): a half-written export after a write error, or an export file that was
     * created by the picker but never written. A target that no longer exists is not an error.
     */
    suspend fun delete(target: String)
}

/** An encoded backup: the file [bytes] and the size of the JSON inside it. */
data class EncodedBackup(val bytes: ByteArray, val unpackedBytes: Long)

/** The backup is over a size limit; [sizeBytes] is what had been counted against that limit when encoding stopped. */
class BackupTooLargeException(val sizeBytes: Long) : Exception()

/**
 * The backup file: a ZIP whose only entry is [ENTRY_NAME] (format 11). Plain JSON files of formats 1 to 10 are still
 * read. The file is compressed, not encrypted. Writing obeys the same limits as reading.
 */
@OptIn(ExperimentalSerializationApi::class)
object BackupCodec {
    /** Hard cap on the file as stored, to avoid loading arbitrarily large files into memory. */
    const val MAX_BYTES = 50 * 1024 * 1024

    /** Hard cap on the JSON inside the file. */
    const val MAX_UNPACKED_BYTES = 200L * 1024 * 1024

    const val ENTRY_NAME = "backup.json"

    /** The first format written as a ZIP file; older ones are plain JSON. */
    private const val FIRST_ZIP_VERSION = 11

    private const val NOT_VALID = "This is not a valid backup file"
    private const val TOO_LARGE = "The file is too large to be a backup"

    /** End record of a ZIP file without a comment. */
    private const val ZIP_END_SIZE = 22
    private const val ZIP_MAX_COMMENT = 0xFFFF

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** Streams [file] as JSON into a ZIP. Throws [BackupTooLargeException] when a limit is passed. */
    fun encode(
        file: BackupFile,
        maxBytes: Long = MAX_BYTES.toLong(),
        maxUnpackedBytes: Long = MAX_UNPACKED_BYTES,
    ): EncodedBackup {
        val buffer = ByteArrayOutputStream()
        var unpackedBytes = 0L
        ZipOutputStream(LimitedOutput(buffer, maxBytes)).use { zip ->
            val entry = ZipEntry(ENTRY_NAME)
            // A fixed local date, so the entry time says nothing about the phone.
            entry.time = GregorianCalendar(2000, 0, 1).timeInMillis
            zip.putNextEntry(entry)
            val unpacked = LimitedOutput(zip, maxUnpackedBytes)
            json.encodeToStream(BackupFile.serializer(), file, unpacked)
            unpackedBytes = unpacked.count
            zip.closeEntry()
        }
        return EncodedBackup(buffer.toByteArray(), unpackedBytes)
    }

    /** Reads a ZIP or a plain JSON backup, told apart by the first bytes. Nothing is written to disk. */
    fun decode(
        bytes: ByteArray,
        validator: (BackupFile) -> String?,
        maxBytes: Long = MAX_BYTES.toLong(),
        maxUnpackedBytes: Long = MAX_UNPACKED_BYTES,
    ): BackupDecodeResult {
        if (bytes.isEmpty()) return BackupDecodeResult.Invalid("The file is empty")
        if (bytes.size > maxBytes) return BackupDecodeResult.Invalid(TOO_LARGE)
        val zipped = bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        var moreEntries = false
        val file = try {
            if (zipped) {
                if (!hasZipEnd(bytes)) return BackupDecodeResult.Invalid(NOT_VALID)
                ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    if (zip.nextEntry?.name != ENTRY_NAME) return BackupDecodeResult.Invalid(NOT_VALID)
                    val input = LimitedInput(zip, maxUnpackedBytes)
                    val decoded = json.decodeFromStream(BackupFile.serializer(), input)
                    // To the end of the entry, where its checksum is verified.
                    val rest = ByteArray(8 * 1024)
                    while (input.read(rest) >= 0) Unit
                    moreEntries = zip.nextEntry != null
                    decoded
                }
            } else {
                json.decodeFromStream(BackupFile.serializer(), ByteArrayInputStream(bytes))
            }
        } catch (e: UnpackedLimitException) {
            return BackupDecodeResult.Invalid(TOO_LARGE)
        } catch (e: SerializationException) {
            return BackupDecodeResult.Invalid(NOT_VALID)
        } catch (e: IllegalArgumentException) {
            return BackupDecodeResult.Invalid(NOT_VALID)
        } catch (e: IOException) {
            return BackupDecodeResult.Invalid(NOT_VALID)
        }
        if (file.format != BackupFile.FORMAT_ID) return BackupDecodeResult.Invalid("This is not a backup created by this app")
        if (file.formatVersion > BackupFile.CURRENT_FORMAT_VERSION) {
            return BackupDecodeResult.Invalid("This backup was created by a newer version of the app. Please update the app first.")
        }
        if (file.formatVersion < 1) return BackupDecodeResult.Invalid("Unsupported backup version")
        // The container and the format go together, and a ZIP of this format holds nothing else.
        if (zipped != (file.formatVersion >= FIRST_ZIP_VERSION) || moreEntries) return BackupDecodeResult.Invalid(NOT_VALID)
        validator(file)?.let { return BackupDecodeResult.Invalid(it) }
        return BackupDecodeResult.Valid(file)
    }

    /** True when the file ends with the ZIP end record, so a file cut off at the end is refused too. */
    private fun hasZipEnd(bytes: ByteArray): Boolean {
        fun byteAt(i: Int) = bytes[i].toInt() and 0xFF
        val last = bytes.size - ZIP_END_SIZE
        for (i in last downTo maxOf(0, last - ZIP_MAX_COMMENT)) {
            if (byteAt(i) == 0x50 && byteAt(i + 1) == 0x4B && byteAt(i + 2) == 0x05 && byteAt(i + 3) == 0x06 &&
                byteAt(i + 20) + byteAt(i + 21) * 256 == last - i
            ) {
                return true
            }
        }
        return false
    }

    /** Counts the bytes really written and stops at [limit]. Closing closes [out]. */
    private class LimitedOutput(private val out: OutputStream, private val limit: Long) : OutputStream() {
        var count = 0L
            private set

        private fun add(n: Int) {
            count += n
            if (count > limit) throw BackupTooLargeException(count)
        }

        override fun write(b: Int) {
            add(1)
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            add(len)
            out.write(b, off, len)
        }

        override fun flush() = out.flush()

        override fun close() = out.close()
    }

    private class UnpackedLimitException : IOException()

    /** Counts the bytes really read; sizes written in the file are not trusted. */
    private class LimitedInput(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var count = 0L

        private fun add(n: Int) {
            count += n
            if (count > limit) throw UnpackedLimitException()
        }

        override fun read(): Int = super.read().also { if (it >= 0) add(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) add(it) }
    }
}
