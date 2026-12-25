package com.homebudget.app.domain.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HistoryKindsTest {
    /** The stored types SnapshotJsonCodec handles today. */
    private val storedTypes = listOf(
        "account", "category", "transaction", "bill", "bill_item", "budget", "recurring_rule", "recurring_rule_version",
        "recurring_cycle", "recurring_pause", "recurring_rule_member", "item_rule", "month_lock", "member",
        "family_person", "family_tag", "family_tag_member", "transaction_member", "investment_value",
        "payment_method", "purpose", "voucher", "reward_program", "stock_item", "shopping_item",
    )

    @Test
    fun everyStoredTypeHasAKind() {
        storedTypes.forEach { type ->
            assertNotEquals(type, HistoryKind.OTHER, HistoryKinds.kindOf(type, "EXPENSE"))
        }
    }

    @Test
    fun paymentMethodsAndPurposesHaveTheirOwnKinds() {
        assertEquals(HistoryKind.PAYMENT_METHOD, HistoryKinds.kindOf("payment_method", null))
        assertEquals(HistoryKind.PURPOSE, HistoryKinds.kindOf("purpose", null))
    }

    @Test
    fun vouchersRewardProgramsStockAndShoppingItemsHaveTheirOwnKinds() {
        assertEquals(HistoryKind.VOUCHER, HistoryKinds.kindOf("voucher", null))
        assertEquals(HistoryKind.REWARD_PROGRAM, HistoryKinds.kindOf("reward_program", null))
        assertEquals(HistoryKind.STOCK_ITEM, HistoryKinds.kindOf("stock_item", null))
        assertEquals(HistoryKind.SHOPPING_ITEM, HistoryKinds.kindOf("shopping_item", null))
    }

    @Test
    fun typesWithoutAChipOfTheirOwnAreGroupedWithARelatedOne() {
        assertEquals(HistoryKind.ACCOUNT, HistoryKinds.kindOf("investment_value", null))
        assertEquals(HistoryKind.CATEGORY, HistoryKinds.kindOf("item_rule", null))
        assertEquals(HistoryKind.MEMBER, HistoryKinds.kindOf("family_tag", null))
        assertEquals(HistoryKind.MEMBER, HistoryKinds.kindOf("transaction_member", null))
    }

    @Test
    fun aTransactionTakesItsKindFromItsType() {
        assertEquals(HistoryKind.EXPENSE, HistoryKinds.kindOf("transaction", "EXPENSE"))
        assertEquals(HistoryKind.INCOME, HistoryKinds.kindOf("transaction", "INCOME"))
        assertEquals(HistoryKind.TRANSFER, HistoryKinds.kindOf("transaction", "TRANSFER"))
    }

    @Test
    fun unknownTypesAndAMissingTransactionTypeAreOther() {
        assertEquals(HistoryKind.OTHER, HistoryKinds.kindOf("something_new", null))
        assertEquals(HistoryKind.OTHER, HistoryKinds.kindOf("transaction", null))
        assertEquals(HistoryKind.OTHER, HistoryKinds.kindOf("transaction", "SOMETHING"))
    }
}
