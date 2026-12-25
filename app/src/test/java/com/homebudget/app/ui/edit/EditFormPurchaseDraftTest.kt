package com.homebudget.app.ui.edit

import com.homebudget.app.domain.model.StockLink
import com.homebudget.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The new entry's uid and the stock fields of a line, in the saved form and the Duplicate rule. Made-up data only. */
class EditFormPurchaseDraftTest {
    private val line = EditLineState(uid = "line-1", item = "Rice", amountText = "120", categoryId = 2)

    private fun form(vararg lines: EditLineState) = EditFormState(
        loading = false, type = TransactionType.EXPENSE, amountText = "120", accountId = 1, lines = lines.toList(),
    )

    @Test
    fun stockFieldsSurviveTheSavedForm() {
        val state = form(
            line.copy(link = StockLink("item-1", true), packMilli = 500, packUnit = "KG", listUid = "list-1"),
        ).copy(newUid = "new-1")

        val back = EditFormState().withDraft(decodeEditFormDraft(state.toDraft().encode())!!)

        assertEquals("new-1", back.newUid)
        assertEquals(state.lines, back.lines)
    }

    @Test
    fun aDraftSavedWithoutTheFieldsLoadsWithDefaults() {
        val old = decodeEditFormDraft(
            """{"type":"EXPENSE","amountText":"120","lines":[{"uid":"line-1","item":"Rice","amountText":"120"}]}""",
        )!!

        assertEquals("", old.newUid)
        val loaded = EditFormState().withDraft(old).lines.single()
        assertEquals(StockLink(null, false), loaded.link)
        assertNull(loaded.packMilli)
        assertNull(loaded.packUnit)
        assertNull(loaded.listUid)
    }

    @Test
    fun aNewUidNeverCountsAsAChangeButTheLineFieldsDo() {
        val draft = form(line).toDraft()

        assertTrue(draft.sameFormAs(draft.copy(newUid = "new-1")))
        assertFalse(draft.sameFormAs(form(line.copy(link = StockLink(null, true))).toDraft()))
        assertFalse(draft.sameFormAs(form(line.copy(packMilli = 500, packUnit = "KG")).toDraft()))
        assertFalse(draft.sameFormAs(form(line.copy(listUid = "list-1")).toDraft()))
    }

    @Test
    fun duplicateComparesThePackAndOnlyAPickedLink() {
        val original = form(line)

        assertTrue(original.sameAsCopiedOriginal(form(line.copy(link = StockLink("item-1", false)))))
        assertTrue(original.sameAsCopiedOriginal(form(line.copy(listUid = "list-1"))))
        assertFalse(original.sameAsCopiedOriginal(form(line.copy(link = StockLink("item-1", true)))))
        assertFalse(original.sameAsCopiedOriginal(form(line.copy(link = StockLink(null, true)))))
        assertFalse(original.sameAsCopiedOriginal(form(line.copy(packMilli = 500, packUnit = "KG"))))
    }
}
