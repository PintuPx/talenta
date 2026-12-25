package com.homebudget.app.ui.reports

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.finance.MethodSpend
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The body of the "Spending by payment method" card (made-up data, amounts in paise). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h2000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes for the large font test
class MethodReportSectionComposeTest {
    @get:Rule val compose = createComposeRule()

    private val upi = PaymentMethod(id = 1, name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(5L))
    private val card = PaymentMethod(
        id = 2, name = "Card Y", type = PaymentMethodType.CARD, active = false, accountIds = setOf(5L),
    )
    private val creditCard = Account(id = 7, name = "Test Credit Card", type = AccountType.CREDIT_CARD)
    private val cash = Account(id = 8, name = "Test Cash", type = AccountType.CASH)

    private val opened = mutableListOf<MethodLine>()

    private fun lines(vararg spends: MethodSpend, methods: List<PaymentMethod> = listOf(upi, card)): List<MethodLine> =
        toMethodLines(spends.toList(), methods, listOf(creditCard, cash))

    private fun show(lines: List<MethodLine>, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                AppTheme {
                    MethodReportSection(lines, onOpen = { opened += it }, modifier = Modifier.width(360.dp))
                }
            }
        }
    }

    private fun line(tag: String) = compose.onNodeWithTag(tag)

    private fun texts(tag: String): List<String> =
        line(tag).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    private fun top(tag: String) = line(tag).getUnclippedBoundsInRoot().top

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test
    fun eachMethodHasOneLineWithNetSpentRefundsAndCount() {
        show(
            lines(
                MethodSpend(methodId = 1, accountId = null, gross = 100_000, refunds = 10_000, count = 3),
                MethodSpend(methodId = null, accountId = null, gross = 20_000, refunds = 0, count = 1),
            ),
        )

        line("methodReport").assertIsDisplayed()
        assertEquals(
            listOf("UPI app X", "₹900.00", "Spent ₹1,000.00 · Refunds ₹100.00 · 3 transactions"),
            texts("methodLine_1"),
        )
        assertEquals(
            listOf("Not set", "₹200.00", "Spent ₹200.00 · Refunds ₹0.00 · 1 transaction"),
            texts("methodLine_none"),
        )
        line("methodLine_2").assertDoesNotExist()
    }

    @Test
    fun anInactiveMethodSaysSoInWords() {
        show(lines(MethodSpend(methodId = 2, accountId = null, gross = 50_000, refunds = 0, count = 1)))

        assertEquals(
            listOf("Card Y · Inactive", "₹500.00", "Spent ₹500.00 · Refunds ₹0.00 · 1 transaction"),
            texts("methodLine_2"),
        )
    }

    @Test
    fun aMethodWithOnlyARefundIsListedBelowZero() {
        show(lines(MethodSpend(methodId = 1, accountId = null, gross = 0, refunds = 8_000, count = 1)))

        assertEquals(
            listOf("UPI app X", "−₹80.00", "Spent ₹0.00 · Refunds ₹80.00 · 1 transaction"),
            texts("methodLine_1"),
        )
    }

    @Test
    fun cardAndCashExpensesWithoutAMethodAreUnderTheAccountName() {
        show(
            lines(
                MethodSpend(methodId = null, accountId = 7, gross = 200_000, refunds = 0, count = 1),
                MethodSpend(methodId = null, accountId = 8, gross = 50_000, refunds = 0, count = 1),
            ),
        )

        assertEquals(
            listOf("Test Credit Card", "₹2,000.00", "Spent ₹2,000.00 · Refunds ₹0.00 · 1 transaction"),
            texts("methodLine_account_7"),
        )
        assertEquals(
            listOf("Test Cash", "₹500.00", "Spent ₹500.00 · Refunds ₹0.00 · 1 transaction"),
            texts("methodLine_account_8"),
        )
    }

    @Test
    fun notSetIsShownLast() {
        show(
            lines(
                MethodSpend(methodId = null, accountId = null, gross = 900_000, refunds = 0, count = 4),
                MethodSpend(methodId = 1, accountId = null, gross = 100_000, refunds = 0, count = 2),
                MethodSpend(methodId = null, accountId = 8, gross = 50_000, refunds = 0, count = 1),
            ),
        )

        assertTrue(top("methodLine_1") < top("methodLine_none"))
        assertTrue(top("methodLine_account_8") < top("methodLine_none"))
    }

    @Test
    fun notSetIsShownAlsoWhenItIsZero() {
        show(lines(MethodSpend(methodId = 1, accountId = null, gross = 100_000, refunds = 0, count = 2)))

        line("methodLine_none").assertIsDisplayed()
        assertEquals(listOf("Not set", "₹0.00", "Spent ₹0.00 · Refunds ₹0.00 · 0 transactions"), texts("methodLine_none"))
        assertTrue(top("methodLine_1") < top("methodLine_none"))
    }

    @Test
    fun aLineIsReadAsOneWithItsAction() {
        show(lines(MethodSpend(methodId = 1, accountId = null, gross = 100_000, refunds = 10_000, count = 3)))

        // One node carries the name, the amounts and the tap, so TalkBack reads them together.
        compose.onNode(
            hasText("UPI app X") and hasText("₹900.00") and
                hasText("Spent ₹1,000.00 · Refunds ₹100.00 · 3 transactions"),
        ).assertHasClickAction()
        assertEquals("Show expenses", line("methodLine_1").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }

    @Test
    fun aTapGivesTheMethodAndAccountOfTheLine() {
        show(
            lines(
                MethodSpend(methodId = 1, accountId = null, gross = 100_000, refunds = 0, count = 1),
                MethodSpend(methodId = null, accountId = 7, gross = 200_000, refunds = 0, count = 1),
            ),
        )

        line("methodLine_1").performClick()
        line("methodLine_account_7").performClick()
        line("methodLine_none").performClick()

        assertEquals(listOf<Pair<Long?, Long?>>(1L to null, null to 7L, null to null), opened.map { it.methodId to it.accountId })
    }

    @Test
    fun atTheLargestFontNothingIsCut() {
        val name = "Wallet app used for the household shopping of every weekends" // 60 characters
        val long = PaymentMethod(id = 3, name = name, type = PaymentMethodType.WALLET_APP, accountIds = setOf(5L))
        show(
            lines(
                MethodSpend(methodId = 3, accountId = null, gross = 1_234_567_890, refunds = 98_765_432, count = 128),
                methods = listOf(long),
            ),
            fontScale = 2f,
        )

        val shown = listOf(
            name,
            "₹1,13,58,024.58",
            "Spent ₹1,23,45,678.90 · Refunds ₹9,87,654.32 · 128 transactions",
        )
        shown.forEach {
            val node = compose.onNodeWithText(it, useUnmergedTree = true)
            node.assertIsDisplayed()
            // Not hasVisualOverflow: this result is laid out again in the whole row's width, so that is true for every
            // text shorter than the row.
            val layout = layoutOf(node)
            val drawn = node.fetchSemanticsNode().size
            assertEquals(it, layout.layoutInput.text.text)
            assertTrue("$it: height ${layout.size.height} in ${drawn.height}", layout.size.height <= drawn.height)
            repeat(layout.lineCount) { n ->
                val width = layout.getLineRight(n) - layout.getLineLeft(n)
                assertTrue("$it: line $n is $width wide in ${drawn.width}", width <= drawn.width)
                assertFalse("$it: line $n is shortened", layout.isLineEllipsized(n))
            }
        }
        assertTrue(layoutOf(compose.onNodeWithText(name, useUnmergedTree = true)).lineCount > 1)
        line("methodLine_3").assertIsDisplayed()
        line("methodLine_none").assertIsDisplayed()
    }
}
