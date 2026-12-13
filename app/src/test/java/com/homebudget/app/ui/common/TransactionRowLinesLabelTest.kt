package com.homebudget.app.ui.common

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class TransactionRowLinesLabelTest {
    private val accounts = mapOf(1L to Account(id = 1, name = "Cash", type = AccountType.CASH))
    private val categories = listOf("Groceries" to 1L, "Dining" to 2L, "Fuel" to 3L, "Vegetables" to 4L)
        .associate { (name, id) -> id to Category(id = id, name = name, kind = CategoryKind.EXPENSE, iconKey = "icon$id", colorArgb = id) }

    private fun tx(vararg groups: Long) = Transaction(
        id = 1, type = TransactionType.EXPENSE, amount = groups.size * 100L, accountId = 1, categoryId = null,
        occurredAt = LocalDateTime.of(2026, 11, 20, 10, 0),
        lines = groups.mapIndexed { i, g -> ExpenseLine(item = "Item $i", categoryId = g, amount = 100) },
    )

    private fun title(vararg groups: Long) = TransactionRowModel.from(tx(*groups), accounts, categories).title

    @Test
    fun oneLineSaysOneItem() = assertEquals("Vegetables · 1 item", title(4))

    @Test
    fun twoGroupsAreJoinedInFirstLineOrder() = assertEquals("Vegetables, Groceries · 5 items", title(4, 1, 4, 1, 4))

    @Test
    fun moreThanTwoGroupsShowPlusN() = assertEquals("Vegetables, Groceries +2 · 4 items", title(4, 1, 2, 3))

    @Test
    fun aSharedGroupIsShownOnce() = assertEquals("Groceries · 3 items", title(1, 1, 1))

    @Test
    fun iconAndColourComeFromTheFirstLine() {
        val m = TransactionRowModel.from(tx(4, 1), accounts, categories)
        assertEquals("icon4", m.iconKey)
        assertEquals(4L, m.colorArgb)
    }
}
