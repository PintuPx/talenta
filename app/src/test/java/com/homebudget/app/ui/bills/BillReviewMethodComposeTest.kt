package com.homebudget.app.ui.bills

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.ui.BillBatchBBase
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Paid from and Purpose fields on the bill review screen (B11.md § 3.6). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class BillReviewMethodComposeTest : BillBatchBBase() {

    private var upi = 0L
    private var card = 0L
    private var cash = 0L

    /** A draft on "Bank", which has a default method and a second one; "Fake cash" has none. */
    private fun openDraft(): BillReviewViewModel {
        seed()
        val id = runBlocking {
            cash = repos.accounts().save(Account(name = "Fake cash", type = AccountType.CASH))
            upi = repos.paymentMethods().save(
                PaymentMethod(
                    name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(accountId),
                    defaultAccountIds = setOf(accountId),
                ),
            )
            card = repos.paymentMethods().save(
                PaymentMethod(name = "Card Y", type = PaymentMethodType.CARD, accountIds = setOf(accountId)),
            )
            bills.createDraft(null, accountId)
        }
        val vm = reviewVm(id)
        compose.setContent { AppTheme { BillReviewScreen(onDone = {}, onManageCategories = {}, vm = vm) } }
        compose.waitUntil(5_000) {
            vm.state.value.let { !it.loading && it.selectedMethod != null && it.account != null && it.allAccounts.size == 2 }
        }
        compose.waitForIdle()
        return vm
    }

    private fun openPaidFrom() = compose.onNode(
        SemanticsMatcher("opens Paid from") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Choose Paid from" },
    ).performClick()

    @Test
    fun paidFromShowsTheMethodWithItsAccountAndThePurposeRowIsThere() {
        openDraft()

        compose.onNodeWithText("Paid from").assertExists()
        compose.onNodeWithText("UPI app X").assertIsDisplayed()
        compose.onNodeWithText("From Bank", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("billPurpose").assertIsDisplayed()
    }

    @Test
    fun theListHeadsTheBankAccountAndAPickReachesTheViewModel() {
        val vm = openDraft()

        openPaidFrom()

        compose.onNodeWithTag("accountChoice_$accountId").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        compose.onNodeWithTag("accountChoice_${accountId}_$upi").assertIsSelected()
        compose.onNodeWithTag("accountChoice_$cash").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        compose.onNodeWithTag("accountChoice_${accountId}_$card").performClick()

        val s = vm.state.value
        assertEquals(accountId to card, s.accountId to s.paymentMethodId)
        assertTrue(s.accountPicked)
        compose.onNodeWithTag("accountChoice_${accountId}_$card").assertDoesNotExist()
        compose.onNodeWithText("Card Y").assertIsDisplayed()
    }

    @Test
    fun anAccountWithoutAMethodCanBePickedFromTheList() {
        val vm = openDraft()

        openPaidFrom()
        compose.onNodeWithTag("accountChoice_$cash").performClick()

        assertEquals(cash to null, vm.state.value.let { it.accountId to it.paymentMethodId })
        compose.onNodeWithText("Fake cash").assertIsDisplayed()
        compose.onNodeWithText("From Bank", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun thePurposeRowShowsThePickedPurpose() {
        val vm = openDraft()
        val trip = runBlocking { (repos.purposes().create("Fake Trip") as PurposeCreate.Created).id }
        compose.waitUntil(5_000) { vm.state.value.purposes.any { it.id == trip } }

        vm.setPurpose(trip)
        compose.waitForIdle()

        compose.onNode(hasText("Fake Trip") and hasAnyAncestor(hasTestTag("billPurpose")), useUnmergedTree = true)
            .assertIsDisplayed()
    }
}
