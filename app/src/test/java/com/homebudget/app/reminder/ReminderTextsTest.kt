package com.homebudget.app.reminder

import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ReminderKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ReminderTextsTest {
    private val before = LocalDate.of(2026, 12, 23)
    private val bill = LocalDate.of(2026, 12, 26)
    private val incomeDate = LocalDate.of(2027, 1, 1)

    private fun salary(overdue: Boolean = false, addsOnOpen: Boolean = false) = notice(
        type = TransactionType.INCOME, payee = "Salary", due = incomeDate, overdue = overdue, addsOnOpen = addsOnOpen,
    )

    @Test
    fun expenseTexts() {
        assertEquals("Rent is due Tue, 5 Jan", ReminderTexts.text(notice(), before))
        assertEquals("Rent is due today", ReminderTexts.text(notice(), DUE))
        assertEquals("Rent is overdue. It was due Tue, 5 Jan", ReminderTexts.text(notice(overdue = true), DUE.plusDays(1)))
        assertEquals(
            "Rent. Due today. Talenta adds it when you open the app.",
            ReminderTexts.text(notice(addsOnOpen = true), DUE),
        )
    }

    @Test
    fun billDateTextsUntilTheBillDateHasPassed() {
        val billed = notice(kind = ReminderKind.BILL_DATE, billDate = bill)
        assertEquals("Rent: bill expected Sat, 26 Dec", ReminderTexts.text(billed, before))
        assertEquals("Rent: bill expected Sat, 26 Dec", ReminderTexts.text(billed, bill))
        assertEquals("Rent is due Tue, 5 Jan", ReminderTexts.text(billed, bill.plusDays(1)))
        assertEquals("Rent is due today", ReminderTexts.text(billed, DUE))
        // A due-date reminder names the due date even when the entry has a bill date.
        assertEquals("Rent is due Tue, 5 Jan", ReminderTexts.text(notice(billDate = bill), before))
    }

    @Test
    fun incomeIsExpectedOrLateAndNeverDue() {
        assertEquals("Salary is expected Fri, 1 Jan", ReminderTexts.text(salary(), before))
        assertEquals("Salary is expected Fri, 1 Jan", ReminderTexts.text(salary(addsOnOpen = true), incomeDate))
        assertEquals("Salary is late. It was expected Fri, 1 Jan", ReminderTexts.text(salary(overdue = true), DUE))
    }

    @Test
    fun aPrivateEntryOnlyGetsTheGeneralWords() {
        for (value in listOf(notice(isPrivate = true), notice(isPrivate = true, overdue = true), notice(isPrivate = true, addsOnOpen = true))) {
            assertEquals("A repeating entry is coming up", ReminderTexts.text(value, DUE))
        }
    }

    @Test
    fun severalAtOnce() = assertEquals("3 repeating entries", ReminderTexts.several(3))
}
