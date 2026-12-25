package com.homebudget.app.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.payment.PaymentMethodRules
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Account field of an expense or bill, whose list also offers payment methods (made-up data). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class AccountMethodListComposeTest {
    @get:Rule val compose = createComposeRule()

    private val savings = Account(1, "Test savings", AccountType.SAVINGS)
    private val current = Account(2, "Test current", AccountType.CURRENT)
    private val cash = Account(3, "Test cash", AccountType.CASH)
    private val card = Account(4, "Test credit card", AccountType.CREDIT_CARD)
    private val fund = Account(5, "Test fund", AccountType.INVESTMENT)
    private val old = Account(6, "Test old", AccountType.SAVINGS, archived = true)
    private val accounts = listOf(savings, current, cash, card, fund, old)

    private val upi = PaymentMethod(
        id = 10, name = "UPI app X", type = PaymentMethodType.UPI,
        accountIds = setOf(1L, 2L), defaultAccountIds = setOf(1L),
    )
    private val debit = PaymentMethod(id = 11, name = "Card Y", type = PaymentMethodType.CARD, accountIds = setOf(1L))
    private val wallet = PaymentMethod(
        id = 12, name = "Wallet Z", type = PaymentMethodType.WALLET_APP, active = false, accountIds = setOf(1L),
    )
    private val cardApp = PaymentMethod(id = 13, name = "Pay app W", type = PaymentMethodType.OTHER, accountIds = setOf(4L))

    // The default is deliberately not first in the input.
    private val methods = listOf(debit, upi, wallet, cardApp)

    private val picks = mutableListOf<Pair<Long, Long?>>()

    private fun show(
        selectedAccount: Account? = null,
        selectedMethod: PaymentMethod? = null,
        selectedMark: String? = null,
        stored: StoredChoice? = null,
        isRefund: Boolean = false,
        enabled: Boolean = true,
        error: String? = null,
        list: List<Account> = accounts,
    ) {
        compose.setContent {
            AppTheme {
                AccountMethodField(
                    label = "Account",
                    groups = PaymentMethodRules.choices(list, methods),
                    selectedAccount = selectedAccount,
                    selectedMethod = selectedMethod,
                    selectedMark = selectedMark,
                    storedChoice = stored,
                    isRefund = isRefund,
                    error = error,
                    readOnlyReason = if (enabled) null else "Read-only",
                    onPick = { account, method -> picks += account to method },
                    modifier = Modifier.testTag("account"),
                )
            }
        }
    }

    private fun open() = compose.onNodeWithTag("account").performClick()

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun top(tag: String) = node(tag).fetchSemanticsNode().boundsInRoot.top

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    // ---- the field ----

    @Test
    fun theFieldShowsTheMethodWithItsAccountBelowAndKeepsTheLabelAccount() {
        show(selectedAccount = savings, selectedMethod = upi)
        compose.onNodeWithText("Account", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("From Test savings", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Account, UPI app X, from Test savings").assertExists()
    }

    @Test
    fun withoutAMethodTheFieldShowsTheAccountName() {
        show(selectedAccount = cash)
        compose.onNodeWithText("Test cash", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("From Test cash", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aStoredInactiveMethodSaysSoInTheLowerLine() {
        show(selectedAccount = savings, selectedMethod = wallet, selectedMark = "Inactive")
        compose.onNodeWithText("From Test savings · Inactive", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Account, Wallet Z, from Test savings, Inactive").assertExists()
    }

    @Test
    fun aReadOnlyFieldDoesNotOpenTheList() {
        show(selectedAccount = savings, enabled = false)
        open()
        node("accountChoice_3").assertDoesNotExist()
        assertTrue(picks.isEmpty())
    }

    @Test
    fun aProblemIsShownOnTheField() {
        show(error = "Choose a payment method.")
        compose.onNodeWithText("Choose a payment method.", useUnmergedTree = true).assertExists()
    }

    // ---- the list ----

    @Test
    fun aBankAccountWithActiveMethodsIsAHeadingThatCannotBeTapped() {
        show()
        open()
        node("accountChoice_1").assert(isHeading).assertHasNoClickAction()
        node("accountChoice_2").assert(isHeading).assertHasNoClickAction()
        node("accountChoice_3").assertHasClickAction()
        node("accountChoice_4").assertHasClickAction()
        node("accountChoice_5").assertDoesNotExist()
        node("accountChoice_6").assertDoesNotExist()
        node("accountChoice_1_12").assertDoesNotExist()
    }

    @Test
    fun theDefaultMethodIsFirstAndLabelled() {
        show()
        open()
        assertTrue(top("accountChoice_1_10") < top("accountChoice_1_11"))
        node("accountChoice_1_10").assertTextContains("UPI · Default")
        node("accountChoice_2_10").assertTextContains("UPI")
        node("accountChoice_1_11").assertTextContains("Card")
    }

    @Test
    fun aSharedMethodIsListedUnderBothAccountsAndOneTapGivesOnePick() {
        show()
        open()
        node("accountChoice_1_10").assertIsDisplayed()
        node("accountChoice_2_10").performClick()
        assertEquals(listOf<Pair<Long, Long?>>(2L to 10L), picks)
        node("accountChoice_1_10").assertDoesNotExist() // the list closed
    }

    @Test
    fun aCreditCardAndAnAccountWithoutMethodsAreChoicesThemselves() {
        show()
        open()
        node("accountChoice_3").performClick()
        open()
        node("accountChoice_4").performClick()
        open()
        node("accountChoice_4_13").performClick()
        assertEquals(listOf(3L to null, 4L to null, 4L to 13L), picks)
    }

    @Test
    fun onARefundEveryAccountIsAChoiceAndMethodsStayOptional() {
        show(isRefund = true)
        open()
        node("accountChoice_2").assertHasClickAction()
        node("accountChoice_2_10").assertHasClickAction()
        node("accountChoice_1").assertHasClickAction().performClick()
        assertEquals(listOf<Pair<Long, Long?>>(1L to null), picks)
    }

    @Test
    fun aStoredInactiveMethodIsAnExtraFirstRow() {
        show(selectedAccount = savings, selectedMethod = wallet, selectedMark = "Inactive",
            stored = StoredChoice(savings, wallet, "Inactive"))
        open()
        assertTrue(top("accountChoice_1_12") < top("accountChoice_1"))
        node("accountChoice_1_12")
            .assertContentDescriptionEquals("Wallet Z, Wallet app, from Test savings, Inactive")
            .assertIsSelected()
            .assertTextContains("Wallet app · From Test savings · Inactive")
            .performClick()
        assertEquals(listOf<Pair<Long, Long?>>(1L to 12L), picks)
    }

    @Test
    fun aStoredMethodThatIsNoLongerLinkedIsMarkedNotLinked() {
        show(stored = StoredChoice(current, debit, "Not linked"))
        open()
        assertTrue(top("accountChoice_2_11") < top("accountChoice_1"))
        node("accountChoice_2_11").assertContentDescriptionEquals("Card Y, Card, from Test current, Not linked")
    }

    // ---- TalkBack and font size ----

    @Test
    fun talkBackReadsAMethodRowAsOneWithItsAccountDefaultAndSelection() {
        show(selectedAccount = savings, selectedMethod = upi)
        open()
        node("accountChoice_1_10")
            .assertContentDescriptionEquals("UPI app X, UPI, from Test savings, default")
            .assertIsSelected()
        node("accountChoice_2_10")
            .assertContentDescriptionEquals("UPI app X, UPI, from Test current")
            .assertIsNotSelected()
        node("accountChoice_1_11").assertContentDescriptionEquals("Card Y, Card, from Test savings")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes, so a large font really is large
    @Config(qualifiers = "w320dp-h2000dp")
    fun atTheLargestFontTheLowerLineIsNotCut() {
        RuntimeEnvironment.setFontScale(2f)
        val longAccount = Account(1, "Test savings account of the whole household", AccountType.SAVINGS)
        show(selectedAccount = longAccount, selectedMethod = wallet, selectedMark = "Not linked", list = listOf(longAccount))
        val line = "From ${longAccount.name} · Not linked"
        val results = mutableListOf<TextLayoutResult>()
        val text = compose.onNodeWithText(line, useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnUiThread { text.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results) }
        val result = results.single()
        assertFalse(result.isLineEllipsized(result.lineCount - 1))
        assertEquals(line.length, result.getLineEnd(result.lineCount - 1, visibleEnd = false))

        open()
        node("accountChoice_1_10").performScrollTo().assertIsDisplayed()
        node("accountChoice_1_11").performScrollTo().assertIsDisplayed()
    }
}
