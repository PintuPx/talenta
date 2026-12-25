package com.homebudget.app.ui.reports

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.MethodPurposeKit
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The screen with the expenses of one payment method (made-up data, amounts stored in paise). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h2000dp")
class MethodExpensesScreenComposeTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var kit: MethodPurposeKit
    private val opened = mutableListOf<Long>()
    private var backs = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        kit = MethodPurposeKit()
    }

    @After
    fun tearDown() {
        kit.close()
        Dispatchers.resetMain()
    }

    private fun show(methodId: Long) {
        val handle = SavedStateHandle(
            mapOf("methodId" to methodId, "accountId" to 0L, "period" to "MONTH", "month" to "2026-11", "family" to "none"),
        )
        val vm = kit.viewModels.track(
            MethodExpensesViewModel(
                handle, kit.transactions, kit.accounts, kit.categories, kit.methods, kit.repos.expenseFamily, kit.space,
            ),
        )
        compose.setContent {
            AppTheme { MethodExpensesScreen(onBack = { backs++ }, onOpenExpense = { opened += it }, viewModel = vm) }
        }
        compose.waitUntil(10_000) { !vm.state.value.loading }
        compose.waitForIdle()
    }

    private fun row(amount: String) = compose.onNode(hasText(amount) and hasClickAction())

    private fun day(dayOfNovember: Int) = LocalDate.of(2026, 11, dayOfNovember).format(DateFormats.date)

    @Test
    fun aRowShowsCategoryAccountAndAmountAndATapOpensThatExpense() {
        val data = runBlocking { kit.reportData() }
        show(data.upi)

        row("₹650.00")
            .assertIsDisplayed()
            .assert(hasText("Test Food"))
            .assert(hasText("${day(3)} · Test Bank"))
        compose.onNode(hasText("₹650.00") and hasText("Refund") and hasClickAction()).assertDoesNotExist()

        row("₹650.00").performClick()
        row("₹350.00").performClick()

        assertEquals(listOf(data.upiFirst, data.upiSecond), opened)
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun aRefundSaysSoInWords() {
        val data = runBlocking { kit.reportData() }
        show(data.upi)

        row("₹100.00")
            .assert(hasText("Refund"))
            .assert(hasText("Test Food", substring = true))
            .assert(hasText("${day(7)} · Test Bank"))
            .performClick()

        assertEquals(listOf(data.upiRefund), opened)
    }

    @Test
    fun aPeriodWithoutExpensesSaysSo() {
        val data = runBlocking { kit.reportData() }
        // "Card Y" was used in December only.
        show(data.card)

        compose.onNodeWithText("No expenses").assertIsDisplayed()
        compose.onNodeWithText("No expenses in this period.").assertIsDisplayed()
        compose.onNodeWithText("Not found").assertDoesNotExist()
    }
}
