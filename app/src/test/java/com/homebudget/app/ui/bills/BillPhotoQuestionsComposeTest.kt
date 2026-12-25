package com.homebudget.app.ui.bills

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.ui.BillBatchBBase
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What Read text again and Rotate say before they start, for a draft and for an approved bill. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class BillPhotoQuestionsComposeTest : BillBatchBBase() {
    private val turned = "The photo is turned a quarter turn and read again."
    private val added = "New lines are added as left out. Your lines, the date and the total stay as they are."
    private val draftRead = "The current line items will be replaced by what is read from the photo."
    private val draftRotate = "$turned Your line items may be replaced by what is read."

    /** A draft with a shop and a line, whose photo was not read yet. */
    private fun draft(): Long = runBlocking {
        val id = bills.createDraft("fake.jpg", accountId)
        bills.saveDraft(
            bills.get(id)!!.copy(merchant = "Fake Mart"),
            listOf(BillItem(position = 0, description = "Rice", amount = 600, categoryId = groceries)),
        )
        id
    }

    private fun show(id: Long) {
        compose.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = reviewVm(id)) } }
        waitForText("Read text")
    }

    private fun assertAsks(read: String, rotate: String, never: List<String>) {
        compose.onNodeWithText("Read text").performClick()
        compose.onNodeWithText("Read the bill again?").assertIsDisplayed()
        compose.onNodeWithText(read).assertIsDisplayed()
        never.forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        compose.onNodeWithText("Cancel").performClick()

        compose.onNodeWithTag("rotatePhoto").performClick()
        compose.onNodeWithText("Rotate and read again?").assertIsDisplayed()
        compose.onNodeWithText(rotate).assertIsDisplayed()
        never.forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
    }

    @Test
    fun aDraftIsToldItsLinesAreReplaced() {
        seed()
        show(draft())
        assertAsks(draftRead, draftRotate, never = listOf(added, "$turned $added"))
    }

    @Test
    fun anApprovedBillIsToldItsLinesStay() {
        seed()
        show(postedBill(scanned = true))
        assertAsks(added, "$turned $added", never = listOf(draftRead, draftRotate))
    }
}
