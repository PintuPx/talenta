package com.homebudget.app.domain.history

import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

enum class HistoryMarker { NORMAL, DELETED, RESTORED, ADDED_BY_MOVE }

data class HistoryChange(val field: String, val before: String, val after: String)

data class HistoryVersion(
    val id: Long,
    val version: Int,
    val member: String,
    val whenLabel: String,
    val changes: List<HistoryChange>,
    val marker: HistoryMarker,
    val status: String,
)

data class EntryHistory(
    val entityType: String,
    val entityUid: String,
    val label: String,
    val versions: List<HistoryVersion>,
    val loading: Boolean = false,
)

data class AdminHistoryRow(
    val id: Long,
    val entityType: String,
    val entityUid: String,
    val entryLabel: String,
    val member: String,
    val whenLabel: String,
    val dateKey: String,
    val version: Int,
    val changes: List<HistoryChange>,
    val marker: HistoryMarker,
    val status: String,
    val kind: HistoryKind = HistoryKind.OTHER,
    /** Corrected epoch millis. */
    val createdAt: Long = 0,
    /** Display text of the amount, for money entries only. */
    val amount: String? = null,
)

/** What a History row is about. OTHER = a stored type this version has no kind for; shown under All only. */
enum class HistoryKind {
    EXPENSE, INCOME, TRANSFER, ACCOUNT, CATEGORY, BUDGET, BILL, REPEATING, MONTH_CLOSE, MEMBER,
    PAYMENT_METHOD, PURPOSE, VOUCHER, REWARD_PROGRAM, STOCK_ITEM, SHOPPING_ITEM, OTHER
}

/** The one place that maps stored entity types to kinds. */
object HistoryKinds {
    const val TRANSACTION = "transaction"

    val TYPES: Map<HistoryKind, Set<String>> = mapOf(
        HistoryKind.EXPENSE to setOf(TRANSACTION),
        HistoryKind.INCOME to setOf(TRANSACTION),
        HistoryKind.TRANSFER to setOf(TRANSACTION),
        HistoryKind.ACCOUNT to setOf("account", "investment_value"),
        HistoryKind.CATEGORY to setOf("category", "item_rule"),
        HistoryKind.BUDGET to setOf("budget"),
        HistoryKind.BILL to setOf("bill", "bill_item"),
        HistoryKind.REPEATING to setOf(
            "recurring_rule", "recurring_rule_version", "recurring_cycle", "recurring_pause", "recurring_rule_member",
        ),
        HistoryKind.MONTH_CLOSE to setOf("month_lock"),
        HistoryKind.MEMBER to setOf("member", "family_person", "family_tag", "family_tag_member", "transaction_member"),
        HistoryKind.PAYMENT_METHOD to setOf("payment_method"),
        HistoryKind.PURPOSE to setOf("purpose"),
        HistoryKind.VOUCHER to setOf("voucher"),
        HistoryKind.REWARD_PROGRAM to setOf("reward_program"),
        HistoryKind.STOCK_ITEM to setOf("stock_item"),
        HistoryKind.SHOPPING_ITEM to setOf("shopping_item"),
    )

    /** [transactionType] = "type" of the snapshot; used only for TRANSACTION. Unknown or null gives OTHER. */
    fun kindOf(entityType: String, transactionType: String?): HistoryKind =
        if (entityType == TRANSACTION) {
            when (transactionType) {
                "EXPENSE" -> HistoryKind.EXPENSE
                "INCOME" -> HistoryKind.INCOME
                "TRANSFER" -> HistoryKind.TRANSFER
                else -> HistoryKind.OTHER
            }
        } else {
            TYPES.entries.firstOrNull { entityType in it.value }?.key ?: HistoryKind.OTHER
        }
}

/** [from] and [to] are whole days, both included, in the phone's time zone. null = no limit. */
data class HistoryFilter(
    val kind: HistoryKind? = null,
    val memberId: String? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

data class HistoryMember(val id: String, val name: String)

data class HistoryList(
    val rows: List<AdminHistoryRow> = emptyList(),
    val hasMore: Boolean = false,
    val loading: Boolean = true,
    val privateSpace: Boolean = false,
)

const val HISTORY_PAGE_SIZE = 50

interface HistoryRepository {
    /**
     * null = the entry has no history in this space. [EntryHistory.loading] = true comes at once when the space changes,
     * without rows of the earlier space.
     */
    fun observeEntity(entityType: String, entityUid: String): Flow<EntryHistory?>

    /** Newest first, current space only. [pages] = number of pages wanted; growing it loads only the new pages. */
    fun observeList(filter: HistoryFilter, pages: Flow<Int>): Flow<HistoryList>

    /**
     * Who can be chosen in the member filter, the current user first (named "You"), then by name: active household
     * members and every author in the shared space, the authors in the private space.
     */
    fun observeMembers(): Flow<List<HistoryMember>>
}
