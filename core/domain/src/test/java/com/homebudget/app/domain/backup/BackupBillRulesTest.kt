package com.homebudget.app.domain.backup

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupBillRulesTest {

    private fun fileWith(bill: BackupBill) = BackupFile(
        exportedAtEpochMillis = 1L,
        currencyCode = "INR",
        accounts = listOf(BackupAccount(1, "Cash", "CASH", 0, true, false, 0, 1, 1, uid = "acc-1")),
        categories = emptyList(),
        transactions = emptyList(),
        budgets = emptyList(),
        bills = listOf(bill),
    )

    private fun bill(receipt: String? = null, keepUntil: String? = null) = BackupBill(
        id = 1, merchant = "Fresh Mart", billDate = "2026-11-18T19:05:00", accountId = 1,
        status = "DRAFT", createdAt = 1, updatedAt = 1, uid = "bill-1",
        receiptNumber = receipt, keepUntil = keepUntil,
    )

    @Test
    fun `a bill with a receipt number and a later keep until date is valid`() {
        assertNull(BackupValidator.validate(fileWith(bill(receipt = "R-1042", keepUntil = "2031-11-18T19:05:00"))))
    }

    @Test
    fun `keep until on the bill date is valid`() {
        assertNull(BackupValidator.validate(fileWith(bill(keepUntil = "2026-11-18T00:00:00"))))
    }

    @Test
    fun `keep until before the bill date is rejected`() {
        val reason = BackupValidator.validate(fileWith(bill(keepUntil = "2026-11-17T23:59:00")))
        assertTrue(reason.toString(), reason != null && reason.contains("before the bill date"))
    }

    @Test
    fun `a receipt number of 30 characters is valid and 31 is rejected`() {
        assertNull(BackupValidator.validate(fileWith(bill(receipt = "N".repeat(30)))))
        val reason = BackupValidator.validate(fileWith(bill(receipt = "N".repeat(31))))
        assertTrue(reason.toString(), reason != null && reason.contains("receipt number"))
    }
}
