package com.homebudget.app.ui.edit

import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.ui.common.BackDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Plain JVM tests of the Back rule, the saved form and the in-memory Restore store. */
class EditFormDraftTest {

    @Test
    fun backRuleTable() {
        // editingSaved, changed, valid -> decision
        assertEquals(BackDecision.LEAVE, backDecision(editingSaved = true, changed = false, requiredFieldsValid = true))
        assertEquals(BackDecision.ASK_DISCARD, backDecision(editingSaved = true, changed = true, requiredFieldsValid = true))
        assertEquals(BackDecision.ASK_DISCARD, backDecision(editingSaved = true, changed = true, requiredFieldsValid = false))
        assertEquals(BackDecision.ASK_DISCARD, backDecision(editingSaved = false, changed = true, requiredFieldsValid = true))
        assertEquals(BackDecision.LEAVE_AND_KEEP, backDecision(editingSaved = false, changed = true, requiredFieldsValid = false))
        assertEquals(BackDecision.LEAVE, backDecision(editingSaved = false, changed = false, requiredFieldsValid = false))
        // A duplicate nobody touched has nothing to lose, even though it is valid.
        assertEquals(BackDecision.LEAVE, backDecision(editingSaved = false, changed = false, requiredFieldsValid = true))
    }

    @Test
    fun draftSurvivesJsonRoundTrip() {
        val state = EditFormState(
            loading = false, editingId = 4, type = com.homebudget.app.domain.model.TransactionType.EXPENSE,
            amountText = "10+2", accountId = 1, categoryId = 2, isRefund = true,
            date = LocalDate.of(2026, 11, 20), time = LocalTime.of(9, 5), note = "Made-up note", payee = "Shop A",
            selectedFamilyMemberUids = setOf("b", "a"), billId = 7, sourceRecurringId = 3,
            repeat = RepeatOption.MONTHLY, customSchedule = RepeatSchedule(Frequency.WEEKLY, 3),
            amountMode = AmountMode.VARIABLE, executionMode = ExecutionMode.AUTO, billOffsetDays = 3,
            optionalExpanded = true,
        )
        val draft = state.toDraft()
        val back = decodeEditFormDraft(draft.encode())!!
        assertEquals(draft, back)
        assertEquals(listOf("a", "b"), back.selectedFamilyMemberUids)
        val restored = EditFormState().withDraft(back)
        assertEquals(state, restored.copy(loading = false))
    }

    @Test
    fun unreadableDraftIsNull() {
        assertNull(decodeEditFormDraft(null))
        assertNull(decodeEditFormDraft(""))
        assertNull(decodeEditFormDraft("{oops"))
    }

    @Test
    fun sameFormIgnoresOnlyTheOptionalSectionState() {
        val a = EditFormDraft(amountText = "5", optionalExpanded = false)
        assertTrue(a.sameFormAs(a.copy(optionalExpanded = true)))
        assertEquals(false, a.sameFormAs(a.copy(note = "x")))
    }

    @Test
    fun storeTokensGrowAndOnlyTheNewestEntryCanBeTaken() {
        val store = DiscardedEntryStore()
        val first = store.keep(EditFormDraft(amountText = "1"))
        val second = store.keep(EditFormDraft(amountText = "2"))
        assertTrue(second > first)
        assertNull(store.take(first))
        assertEquals("2", store.take(second)?.amountText)
        assertNull(store.take(second)) // handed out once
        assertNull(store.take(0))
    }
}
