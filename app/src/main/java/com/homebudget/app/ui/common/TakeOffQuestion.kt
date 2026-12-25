package com.homebudget.app.ui.common

import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ListUpdate
import com.homebudget.app.domain.shopping.ShoppingRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Take N bought items off the list?", shared by the expense form and bill review. The form shows [TakeOffDialog]
 * while [offer] is set and calls [ask] after a save, before it leaves. The purchase is saved by then, so a failed yes
 * never keeps the form open. Kept in memory only: after process death nothing leaves the list.
 */
class TakeOffQuestion(private val shopping: ShoppingRepository, private val onError: (String) -> Unit) {
    private val open = MutableStateFlow<ListOffer?>(null)
    private var answer: CompletableDeferred<Boolean>? = null
    val offer: StateFlow<ListOffer?> = open.asStateFlow()

    /** Waits for the answer. The list's change after a yes; null after a no, a failure, or with nothing to ask. */
    suspend fun ask(offer: ListOffer?): ListUpdate? {
        if (offer == null || offer.entries.isEmpty()) return null
        val waiting = CompletableDeferred<Boolean>()
        answer = waiting
        open.value = offer
        val yes = try {
            waiting.await()
        } finally {
            open.value = null
            answer = null
        }
        if (!yes) return null
        var update: ListUpdate? = null
        attempt({ message -> onError(if (message == SAVE_FAILED) LIST_NOT_UPDATED else message) }) {
            update = shopping.takeOff(offer)
        }
        return update
    }

    /** The first answer counts; the dialog closes at once, so a second tap does nothing. */
    fun yes() = reply(true)
    fun no() = reply(false)

    private fun reply(yes: Boolean) {
        open.value = null
        answer?.complete(yes)
    }
}

internal const val LIST_NOT_UPDATED = "Couldn't update the shopping list."

/**
 * "Expense saved. 2 items bought, 1 still on the list." from the save itself and the answer to the question; null when
 * the list was not touched. An entry bought in part, or whose amount couldn't be worked out, is still on the list.
 */
fun expenseSavedText(vararg updates: ListUpdate?): String? {
    val done = updates.filterNotNull()
    val bought = done.sumOf { it.removed.size }
    val left = done.sumOf { it.reduced.size + it.unchanged.size }
    fun items(n: Int) = if (n == 1) "1 item" else "$n items"
    return when {
        bought == 0 && left == 0 -> null
        left == 0 -> "Expense saved. ${items(bought)} bought."
        bought == 0 -> "Expense saved. ${items(left)} still on the list."
        else -> "Expense saved. ${items(bought)} bought, $left still on the list."
    }
}
