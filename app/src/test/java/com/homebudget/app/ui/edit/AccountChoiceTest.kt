package com.homebudget.app.ui.edit

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.payment.StoredPair
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.common.StoredChoice
import com.homebudget.app.ui.common.methodMark
import com.homebudget.app.ui.common.purposeProblem
import com.homebudget.app.ui.common.storedChoiceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of the Account and Purpose fields that need no database. Made-up data only. */
class AccountChoiceTest {
    private val bank = Account(1, "Fake bank", AccountType.SAVINGS)
    private val cash = Account(2, "Fake cash", AccountType.CASH)
    private val fund = Account(3, "Fake fund", AccountType.INVESTMENT)
    private val old = Account(4, "Fake old", AccountType.SAVINGS, archived = true)
    private val upi = PaymentMethod(id = 10, name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(1L))
    private val card = PaymentMethod(id = 11, name = "Card Y", type = PaymentMethodType.CARD, accountIds = setOf(1L))
    private val gone = PaymentMethod(id = 12, name = "Wallet Z", type = PaymentMethodType.WALLET_APP, active = false, accountIds = setOf(1L))
    private val form = EditFormState(loading = false, allAccounts = listOf(bank, cash, fund, old), paymentMethods = listOf(upi, card, gone))

    @Test
    fun theMarkSaysWhyAMethodIsNotOffered() {
        assertNull(methodMark(null, 1))
        assertNull(methodMark(upi, 1))
        assertEquals("Not linked", methodMark(upi, 2))
        assertEquals("Inactive", methodMark(gone, 2))
    }

    @Test
    fun onlyAStoredMethodThatIsNoLongerOfferedGetsItsOwnRow() {
        val methods = listOf(upi, gone)
        assertNull(storedChoiceOf(null, form.allAccounts, methods))
        assertNull(storedChoiceOf(StoredPair(null, 1), form.allAccounts, methods))
        assertNull(storedChoiceOf(StoredPair(10, 1), form.allAccounts, methods))
        assertEquals(StoredChoice(bank, gone, "Inactive"), storedChoiceOf(StoredPair(12, 1), form.allAccounts, methods))
        assertEquals(StoredChoice(cash, upi, "Not linked"), storedChoiceOf(StoredPair(10, 2), form.allAccounts, methods))
    }

    @Test
    fun aPurposeIsRefusedOnlyWhenInactiveAndNew() {
        val purposes = listOf(Purpose(id = 1, name = "Fake Trip"), Purpose(id = 2, name = "Fake Repair", active = false))
        assertNull(purposeProblem(purposes, null, null))
        assertNull(purposeProblem(purposes, 1, null))
        assertNull(purposeProblem(purposes, 2, 2))
        assertEquals("This purpose is inactive. Choose another one or clear it.", purposeProblem(purposes, 2, 1))
    }

    @Test
    fun anOpeningFormLosesTheAccountAndAKeptOneAsksForAMethod() {
        val opened = form.copy(accountId = 1).withStartChoice(bank, form.paymentMethods, keepAccount = false)
        assertEquals(null to false, opened.accountId to opened.methodRequired)

        val kept = form.copy(accountId = 1).withStartChoice(bank, form.paymentMethods, keepAccount = true)
        assertEquals(1L to true, kept.accountId to kept.methodRequired)
        assertTrue(kept.needsMethod)
        assertEquals(mapOf(TxField.ACCOUNT to CHOOSE_METHOD), kept.choiceErrors())
    }

    @Test
    fun aMethodIsNotAskedForOnARefundOrOnceItIsPicked() {
        val asked = form.copy(accountId = 1, methodRequired = true)
        assertFalse(asked.copy(isRefund = true).needsMethod)
        assertFalse(asked.copy(paymentMethodId = 10).needsMethod)
        assertFalse(asked.copy(type = TransactionType.INCOME).needsMethod)
        // The methods became inactive meanwhile: the account is a choice itself.
        assertFalse(asked.copy(paymentMethods = listOf(gone)).needsMethod)
    }

    @Test
    fun theDefaultAccountFillsOnlyAnEmptyFieldAndOnlyWhenItCanBeUsed() {
        assertEquals(1L, form.withDefaultAccount(1).accountId)
        assertNull(form.withDefaultAccount(null).accountId)
        assertNull("of the other space", form.withDefaultAccount(99).accountId)
        assertNull("investment", form.withDefaultAccount(3).accountId)
        assertNull("archived", form.withDefaultAccount(4).accountId)
        assertEquals(2L, form.copy(accountId = 2).withDefaultAccount(1).accountId)
        assertNull("the type is locked", form.copy(raiseRuleId = 5).withDefaultAccount(1).accountId)
    }

    @Test
    fun theDefaultAccountClearsOnlyTheAccountError() {
        val errors = mapOf(TxField.ACCOUNT to "Choose an account", TxField.AMOUNT to "Enter an amount")
        assertEquals(setOf(TxField.AMOUNT), form.copy(errors = errors).withDefaultAccount(1).errors.keys)
    }

    @Test
    fun theSameTypeChangesNothing() {
        val picked = form.copy(accountId = 1, paymentMethodId = 11, purposeId = 1, accountPicked = true)
        assertSame(picked, picked.afterTypeChange(TransactionType.EXPENSE, defaultId = 2))
    }

    @Test
    fun aRefundKeepsOnlyAPickedMethod() {
        val refund = form.copy(accountId = 1, paymentMethodId = 10, isRefund = true, methodRequired = true)
        assertEquals(null to false, refund.afterRefundChange().let { it.paymentMethodId to it.methodRequired })
        assertEquals(10L, refund.copy(accountPicked = true).afterRefundChange().paymentMethodId)
    }

    @Test
    fun incomeHasNoChoiceErrors() {
        val s = form.copy(type = TransactionType.INCOME, accountId = 1, methodRequired = true, paymentMethodId = 12)
        assertEquals(emptyMap<TxField, String>(), s.choiceErrors())
    }
}
