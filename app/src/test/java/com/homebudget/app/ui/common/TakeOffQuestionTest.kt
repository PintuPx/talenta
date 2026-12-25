package com.homebudget.app.ui.common

import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ListUpdate
import com.homebudget.app.ui.household.FakeShoppingRepository
import com.homebudget.app.ui.household.entry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The question after a purchase and the text after it (B17, save-path tests 10 and 12). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
class TakeOffQuestionTest {
    private val shopping = FakeShoppingRepository()
    private val errors = mutableListOf<String>()
    private val question = TakeOffQuestion(shopping, errors::add)
    private val offer = ListOffer(listOf(entry("milk"), entry("rice")), emptyList())
    private val taken = ListUpdate(offer.entries, emptyList(), emptyList())

    @Test
    fun aYesTakesTheItemsOffOnce() = runTest {
        shopping.taken = taken
        val asked = async { question.ask(offer) }
        runCurrent()
        assertEquals(offer, question.offer.value)
        question.yes()
        assertNull(question.offer.value)
        question.yes()
        assertEquals(taken, asked.await())
        assertEquals(listOf("takeOff milk,rice"), shopping.calls)
    }

    @Test
    fun aNoChangesNothingAndASecondAnswerIsIgnored() = runTest {
        val asked = async { question.ask(offer) }
        runCurrent()
        question.no()
        question.yes()
        assertNull(asked.await())
        assertTrue(shopping.calls.isEmpty())
        assertNull(question.offer.value)
    }

    @Test
    fun theSaveWaitsForTheAnswer() = runTest {
        val asked = async { question.ask(offer) }
        runCurrent()
        assertFalse(asked.isCompleted)
        question.no()
        asked.await()
    }

    @Test
    fun aFailedYesIsReportedAndDoesNotHoldTheForm() = runTest {
        shopping.refusal = "Made-up refusal"
        val asked = async { question.ask(offer) }
        runCurrent()
        question.yes()
        assertNull(asked.await())
        assertEquals(listOf("Made-up refusal"), errors)
    }

    @Test
    fun aStorageErrorSaysTheListWasNotUpdated() = runTest {
        shopping.taken = null
        val asked = async { question.ask(offer) }
        runCurrent()
        question.yes()
        assertNull(asked.await())
        assertEquals(listOf("Couldn't update the shopping list."), errors)
    }

    @Test
    fun withNothingToAskItGoesOnAtOnce() = runTest {
        assertNull(question.ask(null))
        assertNull(question.ask(ListOffer(emptyList(), emptyList())))
        assertNull(question.offer.value)
    }

    @Test
    fun aFormClosedDuringTheQuestionLeavesNoQuestion() = runTest {
        val asked = async { question.ask(offer) }
        runCurrent()
        asked.cancel()
        runCurrent()
        assertNull(question.offer.value)
        assertTrue(shopping.calls.isEmpty())
    }

    @Test
    fun theTextCountsWhatWasBoughtAndWhatIsLeft() {
        val a = entry("a")
        val b = entry("b")
        val c = entry("c")
        fun update(removed: Int = 0, reduced: Int = 0, unchanged: Int = 0) =
            listOf(a, b, c).let { ListUpdate(it.take(removed), it.take(reduced), it.take(unchanged)) }
        assertEquals("Expense saved. 2 items bought, 1 still on the list.", expenseSavedText(update(removed = 2, reduced = 1)))
        assertEquals("Expense saved. 2 items bought, 1 still on the list.", expenseSavedText(update(removed = 2, unchanged = 1)))
        assertEquals("Expense saved. 1 item bought.", expenseSavedText(update(removed = 1)))
        assertEquals("Expense saved. 1 item still on the list.", expenseSavedText(update(reduced = 1)))
        assertEquals("Expense saved. 3 items bought.", expenseSavedText(update(removed = 1), update(removed = 2)))
        assertNull(expenseSavedText(null, null))
        assertNull(expenseSavedText(update()))
    }
}
