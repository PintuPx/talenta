package com.homebudget.app.domain.shopping

/** What a purchase save needs besides the entry. */
data class PurchaseContext(
    /** Made when the form is opened, kept in the saved draft. */
    val newUid: String,
    /** Line uid to list item uid; only lines still present. */
    val listUidByLine: Map<String, String>,
)

sealed interface PurchaseSaveResult {
    data class Saved(
        /** 0 = waiting for approval. */
        val id: Long,
        val list: ListUpdate?,
        /** Lines not from the list that match list items. */
        val offer: ListOffer?,
    ) : PurchaseSaveResult

    /** Same values, or found in the other space. */
    data object AlreadySaved : PurchaseSaveResult

    data class SavedDifferently(val id: Long) : PurchaseSaveResult
}

sealed interface SavedCheck {
    data object NotSaved : SavedCheck

    /** Same values, or found in the other space. */
    data object SameValues : SavedCheck

    /** This space only. */
    data class Different(val id: Long) : SavedCheck
}

/** Result of approving a bill: the number of expenses, and the list items the bill's lines match, if any. */
data class BillApproval(val count: Int, val offer: ListOffer?)
