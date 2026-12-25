package com.homebudget.app.ui.adminreview

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.review.AdminReviewRepository
import com.homebudget.app.domain.review.AdminReviewRequest
import com.homebudget.app.domain.review.ApproveOutcome
import com.homebudget.app.domain.review.ProposedChange
import com.homebudget.app.domain.review.SkippedBulkChangeNotice
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Two requests that differ: a value or a date is picked, other fields can also be typed (made-up data only). */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AdminReviewPickedValuesComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

    @After
    fun clearViewModels() = viewModels.clear()

    private fun request(id: Long, value: String) = AdminReviewRequest(
        id = id, entryId = "voucher:uid-1", entityType = "voucher", entityUid = "uid-1",
        entryLabel = "Fake Voucher", memberLabel = "Fake Member $id", baseVersion = 1, latestVersion = 1,
        changes = listOf(
            ProposedChange("Value", "1.00", value, fieldKey = "valueMinor"),
            ProposedChange("Expiry date", "—", "Fake date $id", fieldKey = "expiresOn"),
            ProposedChange("Name", "Fake Voucher", "Fake Name $id", fieldKey = "name"),
        ),
        currentDeleted = false, deletionRequested = false,
    )

    private inner class FakeReview : AdminReviewRepository {
        override fun observePending(): Flow<List<AdminReviewRequest>> =
            MutableStateFlow(listOf(request(1, "500.00"), request(2, "700.00")))
        override fun observeSkippedBulkChanges(): Flow<List<SkippedBulkChangeNotice>> = MutableStateFlow(emptyList())
        override suspend fun approve(entryId: String, resolutions: Map<String, String>, confirmDeleteKeptBill: Boolean) =
            ApproveOutcome.APPROVED
        override suspend fun reject(entryId: String, reason: String?) {}
        override suspend fun applySkippedBulkChange(noticeId: String) {}
        override suspend fun ignoreSkippedBulkChange(noticeId: String) {}
    }

    @Test
    fun aValueOrDateHasNoBoxToTypeIn() {
        val viewModel = viewModels.track(AdminReviewViewModel(FakeReview()))
        compose.setContent { AdminReviewScreen(viewModel = viewModel) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Or enter Name").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Value has different proposed values.").assertExists()
        compose.onNodeWithText("Expiry date has different proposed values.").assertExists()
        compose.onNodeWithText("Or enter Value").assertDoesNotExist()
        compose.onNodeWithText("Or enter Expiry date").assertDoesNotExist()
    }
}
