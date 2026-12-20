package com.homebudget.app.ui.adminreview

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.review.AdminReviewRepository
import com.homebudget.app.domain.review.AdminReviewRequest
import com.homebudget.app.domain.review.ApproveOutcome
import com.homebudget.app.domain.review.SkippedBulkChangeNotice
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 0.4.0 F2-5: approving the deletion of a kept bill asks the Admin first. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AdminReviewKeptBillDialogComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

    @After
    fun clearViewModels() {
        viewModels.clear()
    }

    private class FakeReview : AdminReviewRepository {
        val requests = MutableStateFlow(
            listOf(
                AdminReviewRequest(
                    id = 1, entryId = "bill:uid-1", entityType = "bill", entityUid = "uid-1",
                    entryLabel = "Fake Mart", memberLabel = "Fake Member", baseVersion = 1, latestVersion = 1,
                    changes = emptyList(), currentDeleted = false, deletionRequested = true,
                ),
            ),
        )
        val approveCalls = mutableListOf<Boolean>()
        var rejected = false

        override fun observePending(): Flow<List<AdminReviewRequest>> = requests
        override fun observeSkippedBulkChanges(): Flow<List<SkippedBulkChangeNotice>> = MutableStateFlow(emptyList())
        override suspend fun approve(
            entryId: String,
            resolutions: Map<String, String>,
            confirmDeleteKeptBill: Boolean,
        ): ApproveOutcome {
            approveCalls += confirmDeleteKeptBill
            if (!confirmDeleteKeptBill) return ApproveOutcome.KEPT_BILL_NEEDS_CONFIRMATION
            requests.value = emptyList()
            return ApproveOutcome.APPROVED
        }
        override suspend fun reject(entryId: String, reason: String?) { rejected = true }
        override suspend fun applySkippedBulkChange(noticeId: String) {}
        override suspend fun ignoreSkippedBulkChange(noticeId: String) {}
    }

    private fun shown(fake: FakeReview) {
        val viewModel = viewModels.track(AdminReviewViewModel(fake))
        compose.setContent { AdminReviewScreen(viewModel = viewModel) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Approve deletion").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForDialog() = compose.waitUntil(5_000) {
        compose.onAllNodesWithText("This bill is kept for warranty").fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun cancelKeepsTheRequestPending() {
        val fake = FakeReview()
        shown(fake)

        compose.onNodeWithText("Approve deletion").performClick()
        waitForDialog()
        compose.onNodeWithText("Delete it anyway?").assertExists()
        compose.onNodeWithText("Cancel").performClick()

        compose.waitUntil(5_000) { compose.onAllNodesWithText("This bill is kept for warranty").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf(false), fake.approveCalls)
        assertEquals(1, fake.requests.value.size)
        compose.onNodeWithText("Fake Mart").assertExists()
    }

    @Test
    fun deleteApprovesAgainWithConfirmationAndTheRequestIsGone() {
        val fake = FakeReview()
        shown(fake)

        compose.onNodeWithText("Approve deletion").performClick()
        waitForDialog()
        compose.onNodeWithText("Delete").performClick()

        compose.waitUntil(5_000) { compose.onAllNodesWithText("No changes to review.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(false, true), fake.approveCalls)
        assertEquals(0, fake.requests.value.size)
    }
}
