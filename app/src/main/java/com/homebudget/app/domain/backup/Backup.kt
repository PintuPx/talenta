package com.homebudget.app.domain.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Backup file format (JSON). [formatVersion] is independent of the Room schema version so the file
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
) {
    companion object {
        const val FORMAT_ID = "homebudget.backup"

        /** 1: Phase 1. 2: bill data. 3: recurring rules. 4: staged inventory/proposals. 5: v4 history. 6: family expense attribution. 7: investment values. 8: changing recurring amounts. 9: expense lines, bill line quantity/unit/system-added, bill scanned/receipt number/keep until. 10: card fields, repeating rules as header + versions + cycles + pauses + people, transaction cycle. */
        const val CURRENT_FORMAT_VERSION = 10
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
)

@Serializable
data class BackupCategory(
    val id: Long, val name: String, val kind: String, val iconKey: String, val colorArgb: Long,
    val sortOrder: Int, val active: Boolean, val createdAt: Long, val updatedAt: Long,
    /** v2: main group id for a group. */
    val parentId: Long? = null,
    /** v5. Empty in older formats; assigned during restore. */
    val uid: String = "",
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

object BackupCodec {
    /** Hard cap to avoid loading arbitrarily large files into memory. */
    const val MAX_BYTES = 50 * 1024 * 1024

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(file: BackupFile): ByteArray = json.encodeToString(BackupFile.serializer(), file).toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray, validator: (BackupFile) -> String?): BackupDecodeResult {
        if (bytes.isEmpty()) return BackupDecodeResult.Invalid("The file is empty")
        if (bytes.size > MAX_BYTES) return BackupDecodeResult.Invalid("The file is too large to be a backup")
        val file = try {
            json.decodeFromString(BackupFile.serializer(), bytes.toString(Charsets.UTF_8))
        } catch (e: SerializationException) {
            return BackupDecodeResult.Invalid("This is not a valid backup file")
        } catch (e: IllegalArgumentException) {
            return BackupDecodeResult.Invalid("This is not a valid backup file")
        }
        if (file.format != BackupFile.FORMAT_ID) return BackupDecodeResult.Invalid("This is not a backup created by this app")
        if (file.formatVersion > BackupFile.CURRENT_FORMAT_VERSION) {
            return BackupDecodeResult.Invalid("This backup was created by a newer version of the app. Please update the app first.")
        }
        if (file.formatVersion < 1) return BackupDecodeResult.Invalid("Unsupported backup version")
        validator(file)?.let { return BackupDecodeResult.Invalid(it) }
        return BackupDecodeResult.Valid(file)
    }
}
