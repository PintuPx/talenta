package com.homebudget.app.domain.review

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Dates of cards, vouchers and reward programs, shown in the review as History shows them. */
val REVIEW_DATE_FIELDS = setOf("expiresOn", "validFrom", "usedOn", "pointsAsOf")

/**
 * Fields shown as money or as a date but stored as a plain number. Where requests differ the Admin picks one of the
 * proposed values; a typed value is not offered and is refused, because it would be read as the stored number.
 */
fun isPickedOnlyInReview(fieldKey: String): Boolean = fieldKey == "valueMinor" || fieldKey in REVIEW_DATE_FIELDS

data class ProposedChange(
    val field: String,
    val oldValue: String,
    val newValue: String,
    val fieldKey: String = field,
)

data class AdminReviewRequest(
    val id: Long,
    val entryId: String,
    val entityType: String,
    val entityUid: String,
    val entryLabel: String,
    val memberLabel: String,
    val baseVersion: Int,
    val latestVersion: Int,
    val changes: List<ProposedChange>,
    val currentDeleted: Boolean,
    val deletionRequested: Boolean,
)

@Serializable
data class SkippedBulkChangeNotice(
    val id: String,
    val memberName: String,
    val itemDescription: String,
    val previousCategoryId: Long,
    val previousCategoryName: String,
    val categoryId: Long,
    val categoryName: String,
    val skippedEntries: Int,
    val sourceBillId: Long? = null,
)

/** What approving a request did. */
enum class ApproveOutcome {
    APPROVED,

    /** The request deletes a bill that is kept for warranty; nothing was changed until the Admin confirms. */
    KEPT_BILL_NEEDS_CONFIRMATION,
}

interface AdminReviewRepository {
    fun observePending(): Flow<List<AdminReviewRequest>>
    fun observeSkippedBulkChanges(): Flow<List<SkippedBulkChangeNotice>>
    suspend fun approve(
        entryId: String,
        resolutions: Map<String, String>,
        confirmDeleteKeptBill: Boolean = false,
    ): ApproveOutcome
    suspend fun reject(entryId: String, reason: String?)
    suspend fun applySkippedBulkChange(noticeId: String)
    suspend fun ignoreSkippedBulkChange(noticeId: String)
}
