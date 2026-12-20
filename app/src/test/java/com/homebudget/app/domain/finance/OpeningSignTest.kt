package com.homebudget.app.domain.finance

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class OpeningSignTest {

    @Test
    fun `card shows the stored net position negated, every other type as stored`() {
        // Card owed 500 is stored as -50,000.
        assertEquals(50_000L, OpeningSign.shown(-50_000, AccountType.CREDIT_CARD))
        AccountType.values().filter { it != AccountType.CREDIT_CARD }.forEach {
            assertEquals("type $it", -50_000L, OpeningSign.shown(-50_000, it))
        }
    }

    @Test
    fun `typed value is stored with the type's sign and round-trips`() {
        assertEquals(-50_000L, OpeningSign.stored(50_000, AccountType.CREDIT_CARD))
        assertEquals(50_000L, OpeningSign.stored(50_000, AccountType.SAVINGS))
        AccountType.values().forEach {
            assertEquals("type $it", 12_345L, OpeningSign.stored(OpeningSign.shown(12_345, it), it))
        }
    }

    @Test
    fun `every type change keeps the net position and the total`() {
        val types = AccountType.values()
        val txns = listOf(
            Transaction(1, TransactionType.EXPENSE, 12_000, 1, categoryId = 10, occurredAt = LocalDateTime.of(2026, 12, 1, 9, 0)),
            Transaction(2, TransactionType.INCOME, 7_000, 1, categoryId = 11, occurredAt = LocalDateTime.of(2026, 12, 2, 9, 0)),
        )
        for (from in types) for (to in types) {
            // The person typed 500.00 owed/held in the old type's sign.
            val typed = 50_000L
            val stored = OpeningSign.stored(typed, from)
            val netPosition = if (from == AccountType.CREDIT_CARD) -typed else typed // hand rule
            assertEquals("$from -> $to stored", netPosition, stored)
            // Changing the type keeps the stored value; the editor re-shows it in the new sign.
            val reshown = OpeningSign.shown(stored, to)
            assertEquals("$from -> $to shown", if (to == AccountType.CREDIT_CARD) -netPosition else netPosition, reshown)
            // Saving the re-shown value stores the same net position again.
            assertEquals("$from -> $to restored", netPosition, OpeningSign.stored(reshown, to))
            // Balances and total do not depend on the type.
            val before = Account(1, "A", from, openingBalance = stored)
            val after = before.copy(type = to)
            val balBefore = FinanceRules.accountBalances(listOf(before), txns)
            val balAfter = FinanceRules.accountBalances(listOf(after), txns)
            assertEquals(netPosition - 12_000 + 7_000, balBefore[1])
            assertEquals(balBefore, balAfter)
            assertEquals(FinanceRules.totalBalance(listOf(before), balBefore), FinanceRules.totalBalance(listOf(after), balAfter))
        }
    }
}
