package com.homebudget.app.ui

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.bills.BillReviewScreen
import com.homebudget.app.ui.bills.BillReviewViewModel
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * What the bill screen reports to the expense that opened it: a changed bill reloads that form, so only
 * a saved, approved or deleted bill may report one. Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class EditTransactionBillReturnTest : BillBatchBBase() {
    private var changed = 0
    private var closed = 0

    private fun show(keepUntil: LocalDateTime? = null): BillReviewViewModel {
        seed()
        val vm = reviewVm(postedBill(scanned = true, keepUntil = keepUntil))
        compose.setContent {
            AppTheme { BillReviewScreen(onDone = { changed++ }, onManageCategories = {}, vm = vm, onClose = { closed++ }) }
        }
        waitForText("Receipt no. (optional)")
        return vm
    }

    private fun back() = compose.onNodeWithContentDescription("Back").performClick()

    private fun assertReported(changedTimes: Int, closedTimes: Int) = compose.runOnIdle {
        assertEquals("bill changed", changedTimes, changed)
        assertEquals("closed unchanged", closedTimes, closed)
    }

    @Test
    fun backFromAnUntouchedBillReportsNoChange() {
        show()
        back()
        assertReported(changedTimes = 0, closedTimes = 1)
    }

    @Test
    fun discardingBillEditsReportsNoChange() {
        show()
        compose.onNodeWithTag("billReceiptNumber").performTextInput("A-1")
        back()
        compose.onNodeWithText("Discard").performClick()
        assertReported(changedTimes = 0, closedTimes = 1)
    }

    @Test
    fun deletingTheBillReportsAChange() {
        show()
        compose.onNodeWithContentDescription("Delete bill").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { changed == 1 }
        assertReported(changedTimes = 1, closedTimes = 0)
    }

    @Test
    fun backAfterStopKeepingReportsAChange() {
        val vm = show(keepUntil = LocalDateTime.of(2031, 3, 12, 0, 0))
        compose.onNodeWithTag("billKeepSwitch").performClick()
        compose.onNodeWithText("Stop keeping").performClick()
        compose.waitUntil(5_000) { !vm.state.value.storedKept }
        back()
        assertReported(changedTimes = 1, closedTimes = 0)
    }
}
