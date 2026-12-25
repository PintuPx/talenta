package com.homebudget.app.data.db

import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotMapperTest {
    @Test
    fun transactionSnapshotRoundTripResolvesReferencesByUid() {
        val entity = TransactionEntity(
            id = 4,
            type = TransactionType.EXPENSE,
            amount = 1250,
            accountId = 7,
            toAccountId = null,
            categoryId = 9,
            isRefund = false,
            occurredAt = 1_763_000_000,
            note = "Lunch",
            payee = "Cafe",
            createdAt = 10,
            updatedAt = 20,
            billId = null,
            recurringId = null,
            uid = "transaction-uid",
            isPrivate = true,
        )

        val snapshot = entity.toSnapshot(
            SnapshotReferences(
                accountUidsById = mapOf(7L to "account-uid"),
                categoryUidsById = mapOf(9L to "category-uid"),
            ),
        )
        val restored = snapshot.toEntity(
            LocalEntityReferences(
                accountIdsByUid = mapOf("account-uid" to 70L),
                categoryIdsByUid = mapOf("category-uid" to 90L),
            ),
            id = 40,
        )

        assertEquals("account-uid", snapshot.accountUid)
        assertEquals("category-uid", snapshot.categoryUid)
        assertEquals(40L, restored.id)
        assertEquals(70L, restored.accountId)
        assertEquals(90L, restored.categoryId)
        assertEquals(entity.uid, restored.uid)
        assertEquals(entity.amount, restored.amount)
        assertTrue(restored.isPrivate)
    }

    @Test
    fun accountSnapshotKeepsCardFieldsAndOlderSnapshotsHaveNone() {
        val card = AccountEntity(
            id = 2, name = "Card", type = AccountType.CREDIT_CARD, openingBalance = -300, includeInTotal = true,
            archived = false, sortOrder = 1, createdAt = 1, updatedAt = 2, uid = "card-uid",
            creditLimit = 500_000, balanceDate = 1_763_000_000, statementDay = 31, paymentDueDays = 20,
            defaultPaymentAccountUid = "cash-uid",
        )
        val restored = card.toSnapshot().toEntity()
        assertEquals(card, restored)
        val domain = card.toDomain(defaultPaymentAccountId = 7)
        assertEquals(500_000L, domain.card!!.creditLimit)
        assertEquals(31, domain.card!!.cycle!!.statementDay)
        assertEquals(7L, domain.card!!.defaultPaymentAccountId)
        // A card from before v7 has empty settings; a non-card has none.
        val oldCard = card.copy(creditLimit = null, balanceDate = null, statementDay = null, paymentDueDays = null, defaultPaymentAccountUid = null)
        assertEquals(null, oldCard.toDomain().card!!.cycle)
        assertEquals(null, card.copy(type = AccountType.CASH).toDomain().card)
        // Statement day without due days is not a cycle (the cycle is optional as a whole).
        assertEquals(null, card.copy(paymentDueDays = null).toDomain().card!!.cycle)
    }

    @Test
    fun repeatingRuleSnapshotsRoundTripByUid() {
        val rule = RecurringRuleEntity(
            id = 3, uid = "rule-uid", isPrivate = true, createdAt = 1, updatedAt = 2, executionMode = ExecutionMode.AUTO,
            trackedFromCycle = 4, deletedAt = 9, endCycle = 12,
        )
        assertEquals(rule, rule.toSnapshot().toEntity())

        val version = RecurringRuleVersionEntity(
            id = 5, uid = "version-uid", ruleId = 3, effectiveFromCycle = 2, anchorCycle = 1, type = TransactionType.EXPENSE,
            amountMode = AmountMode.VARIABLE, amount = null, accountId = 7, toAccountId = null, categoryId = 9,
            isRefund = false, note = "n", payee = "p", frequency = Frequency.MONTHLY, interval = 1, startAt = 1_763_000_000,
            billOffsetDays = 5, createdAt = 3,
        )
        val refs = SnapshotReferences(
            accountUidsById = mapOf(7L to "account-uid"), categoryUidsById = mapOf(9L to "category-uid"),
            recurringRuleUidsById = mapOf(3L to "rule-uid"),
        )
        val local = LocalEntityReferences(
            accountIdsByUid = mapOf("account-uid" to 7L), categoryIdsByUid = mapOf("category-uid" to 9L),
            recurringRuleIdsByUid = mapOf("rule-uid" to 3L),
        )
        assertEquals(version, version.toSnapshot(refs).toEntity(local))

        val cycle = RecurringCycleEntity(id = 6, uid = "cycle-uid", ruleId = 3, cycle = 4, state = CycleState.KEPT, createdAt = 1, updatedAt = 2)
        assertEquals(cycle, cycle.toSnapshot(refs).toEntity(local))

        val pause = RecurringPauseEntity(id = 8, uid = "pause-uid", ruleId = 3, fromCycle = 2, toCycle = null, pausedAt = 5, resumedAt = null)
        assertEquals(pause, pause.toSnapshot(refs).toEntity(local))

        val member = RecurringRuleMemberEntity(id = 0, uid = "member-uid", ruleUid = "rule-uid", personUid = "person-uid", isPrivate = true)
        assertEquals(member, member.toSnapshot().toEntity())
    }

    @Test
    fun transactionSnapshotKeepsTheRepeatingCycle() {
        val entity = TransactionEntity(
            id = 4, type = TransactionType.EXPENSE, amount = 100, accountId = 7, toAccountId = null, categoryId = 9,
            isRefund = false, occurredAt = 1_763_000_000, note = "", payee = "", createdAt = 1, updatedAt = 2,
            recurringId = 3, uid = "transaction-uid", recurringCycle = 6,
        )
        val snapshot = entity.toSnapshot(
            SnapshotReferences(
                accountUidsById = mapOf(7L to "account-uid"), categoryUidsById = mapOf(9L to "category-uid"),
                recurringRuleUidsById = mapOf(3L to "rule-uid"),
            ),
        )
        assertEquals(6, snapshot.recurringCycle)
        val restored = snapshot.toEntity(
            LocalEntityReferences(
                accountIdsByUid = mapOf("account-uid" to 7L), categoryIdsByUid = mapOf("category-uid" to 9L),
                recurringRuleIdsByUid = mapOf("rule-uid" to 3L),
            ),
        )
        assertEquals(entity, restored)
    }

    // ---------------------------------------------------------------- v8

    private val v8Refs = SnapshotReferences(
        accountUidsById = mapOf(7L to "account-b", 8L to "account-a"),
        categoryUidsById = mapOf(9L to "category-uid"),
        billUidsById = mapOf(2L to "bill-uid"),
        recurringRuleUidsById = mapOf(3L to "rule-uid"),
        stockItemUidsById = mapOf(5L to "item-uid", 6L to "target-uid"),
        paymentMethodUidsById = mapOf(11L to "method-uid"),
        purposeUidsById = mapOf(12L to "purpose-uid"),
    )
    private val v8Local = LocalEntityReferences(
        accountIdsByUid = mapOf("account-b" to 7L, "account-a" to 8L),
        categoryIdsByUid = mapOf("category-uid" to 9L),
        billIdsByUid = mapOf("bill-uid" to 2L),
        recurringRuleIdsByUid = mapOf("rule-uid" to 3L),
        stockItemIdsByUid = mapOf("item-uid" to 5L, "target-uid" to 6L),
        paymentMethodIdsByUid = mapOf("method-uid" to 11L),
        purposeIdsByUid = mapOf("purpose-uid" to 12L),
    )

    @Test
    fun stockItemSnapshotRoundTripsByUid() {
        val item = InventoryItemEntity(
            id = 5, uid = "item-uid", name = "Rice", nameKey = "rice", unit = StockUnit.KG, packMilli = 500_000,
            packUnit = StockUnit.G, categoryId = 9, lowStockMilli = 2_000, keepDays = 30, note = "Dry shelf",
            verified = true, active = false, mergedInto = 6, isPrivate = true, createdAt = 1, updatedAt = 2,
        )
        val snapshot = item.toSnapshot(v8Refs)
        assertEquals("category-uid", snapshot.categoryUid)
        assertEquals("target-uid", snapshot.mergedIntoUid)
        assertEquals(item, snapshot.toEntity(v8Local))

        // A category or merge target that no longer exists becomes no link.
        val alone = snapshot.toEntity(LocalEntityReferences())
        assertEquals(null, alone.categoryId)
        assertEquals(null, alone.mergedInto)
    }

    @Test
    fun shoppingItemSnapshotRoundTripsByUid() {
        val entry = ShoppingItemEntity(
            id = 4, uid = "entry-uid", name = "Rice", quantityMilli = 5_000, unit = StockUnit.KG,
            priority = ShoppingPriority.MUST_BUY, categoryId = 9, buyBy = 1_766_275_200, stockItemId = 5,
            isPrivate = true, createdAt = 1, updatedAt = 2,
        )
        val snapshot = entry.toSnapshot(v8Refs)
        assertEquals("item-uid", snapshot.stockItemUid)
        assertEquals(entry, snapshot.toEntity(v8Local))

        val alone = snapshot.toEntity(LocalEntityReferences())
        assertEquals(null, alone.categoryId)
        assertEquals(null, alone.stockItemId)
    }

    @Test
    fun paymentMethodSnapshotKeepsSortedLinksAndDefaults() {
        val method = PaymentMethodEntity(
            id = 11, uid = "method-uid", name = "Phone app", type = PaymentMethodType.UPI, active = false,
            sortOrder = 3, isPrivate = true, createdAt = 1, updatedAt = 2,
        )
        val links = listOf(
            PaymentMethodAccountEntity(id = 21, methodId = 11, accountId = 7, isDefault = true),
            PaymentMethodAccountEntity(id = 22, methodId = 11, accountId = 8, isDefault = false),
        )
        val snapshot = method.toSnapshot(v8Refs, links)

        assertEquals(listOf("account-a", "account-b"), snapshot.accountUids)
        assertEquals(listOf("account-b"), snapshot.defaultAccountUids)
        assertEquals(method, snapshot.toEntity())
        assertEquals(
            links.sortedBy { it.accountId },
            snapshot.linkEntities(v8Local, methodId = 11, keepIdsByAccountId = mapOf(7L to 21L, 8L to 22L))
                .sortedBy { it.accountId },
        )
        // An account that no longer exists has no link.
        assertEquals(
            listOf(PaymentMethodAccountEntity(id = 0, methodId = 11, accountId = 7, isDefault = true)),
            snapshot.linkEntities(LocalEntityReferences(accountIdsByUid = mapOf("account-b" to 7L)), methodId = 11),
        )
    }

    @Test
    fun purposeSnapshotRoundTrips() {
        val purpose = PurposeEntity(id = 12, uid = "purpose-uid", name = "Trip", active = false, isPrivate = true, createdAt = 1, updatedAt = 2)
        assertEquals(purpose, purpose.toSnapshot().toEntity())
    }

    @Test
    fun transactionAndBillSnapshotsKeepMethodAndPurposeByUid() {
        val transaction = TransactionEntity(
            id = 4, type = TransactionType.EXPENSE, amount = 20_000, accountId = 7, toAccountId = null, categoryId = null,
            isRefund = false, occurredAt = 1_763_000_000, note = "", payee = "", createdAt = 1, updatedAt = 2,
            uid = "transaction-uid", paymentMethodId = 11, purposeId = 12,
        )
        val line = ExpenseLineEntity(
            id = 31, transactionId = 4, position = 0, item = "Rice", categoryId = 9, amount = 20_000, uid = "line-uid",
            stockItemId = 5, stockPicked = true, packMilli = 500_000, packUnit = StockUnit.G,
        )
        val snapshot = transaction.toSnapshot(v8Refs, listOf(line))
        assertEquals("method-uid", snapshot.paymentMethodUid)
        assertEquals("purpose-uid", snapshot.purposeUid)
        assertEquals("item-uid", snapshot.lines.single().stockItemUid)
        assertEquals(transaction, snapshot.toEntity(v8Local))
        assertEquals(listOf(line), snapshot.lineEntities(v8Local, transactionId = 4, keepIdsByUid = mapOf("line-uid" to 31L)))

        val bill = BillEntity(
            id = 2, merchant = "Shop", billDate = 1_763_000_000, total = 5_000, accountId = 7, imageFile = null,
            ocrText = null, status = BillStatus.DRAFT, createdAt = 1, updatedAt = 2, uid = "bill-uid",
            paymentMethodId = 11, purposeId = 12,
        )
        val billSnapshot = bill.toSnapshot(v8Refs)
        assertEquals("method-uid", billSnapshot.paymentMethodUid)
        assertEquals("purpose-uid", billSnapshot.purposeUid)
        assertEquals(bill, billSnapshot.toEntity(v8Local))
    }

    @Test
    fun aStockLinkToAMissingItemIsDroppedAndNotReadAsPicked() {
        val line = ExpenseLineEntity(
            id = 31, transactionId = 4, position = 0, item = "Rice", categoryId = 9, amount = 12_000, uid = "line-uid",
            stockItemId = 5, stockPicked = true,
        )
        val transaction = TransactionEntity(
            id = 4, type = TransactionType.EXPENSE, amount = 12_000, accountId = 7, toAccountId = null, categoryId = null,
            isRefund = false, occurredAt = 1_763_000_000, note = "", payee = "", createdAt = 1, updatedAt = 2,
            uid = "transaction-uid",
        )
        val billItem = BillItemEntity(
            id = 41, billId = 2, position = 0, description = "Rice", amount = 12_000, categoryId = 9, included = true,
            uid = "bill-item-uid", stockItemId = 5, stockPicked = true,
        )
        val withoutItems = v8Local.copy(stockItemIdsByUid = emptyMap())

        val restoredLine = transaction.toSnapshot(v8Refs, listOf(line)).lineEntities(withoutItems, transactionId = 4).single()
        assertEquals(null, restoredLine.stockItemId)
        assertEquals(false, restoredLine.stockPicked)

        val restoredItem = billItem.toSnapshot(v8Refs).toEntity(withoutItems)
        assertEquals(null, restoredItem.stockItemId)
        assertEquals(false, restoredItem.stockPicked)

        // "Not a stock item" (picked without an item) stays as it was.
        val notStock = billItem.copy(stockItemId = null)
        assertEquals(notStock, notStock.toSnapshot(v8Refs).toEntity(withoutItems))
    }

    @Test
    fun ruleVersionSnapshotKeepsPaymentTypeAndReminderDays() {
        val version = RecurringRuleVersionEntity(
            id = 5, uid = "version-uid", ruleId = 3, effectiveFromCycle = 0, anchorCycle = 0, type = TransactionType.TRANSFER,
            amountMode = AmountMode.VARIABLE, amount = null, accountId = 7, toAccountId = 8, categoryId = null,
            isRefund = false, note = "", payee = "", frequency = Frequency.MONTHLY, interval = 1, startAt = 1_763_000_000,
            billOffsetDays = null, createdAt = 3, cardPaymentType = CardPaymentType.FULL_OUTSTANDING, reminderDays = 3,
        )
        val snapshot = version.toSnapshot(v8Refs)
        assertEquals("FULL_OUTSTANDING", snapshot.cardPaymentType)
        assertEquals(3, snapshot.reminderDays)
        assertEquals(version, snapshot.toEntity(v8Local))
    }

    @Test
    fun categorySnapshotKeepsTrackStock() {
        listOf(true, false, null).forEach { track ->
            val category = CategoryEntity(
                id = 9, name = "Groceries", kind = CategoryKind.EXPENSE, iconKey = "groceries", colorArgb = 1,
                sortOrder = 0, active = true, createdAt = 1, updatedAt = 2, uid = "category-uid", trackStock = track,
            )
            assertEquals(category, category.toSnapshot(v8Refs).toEntity(v8Local))
        }
    }

    @Test
    fun aPersonVersionWithoutSortOrderKeepsTheCurrentPlace() {
        val person = FamilyPersonEntity(id = 1, name = "Anu", active = true, createdAt = 1, updatedAt = 2, uid = "person-uid", sortOrder = 2)
        assertEquals(person, person.toSnapshot().toEntity(id = 1, currentSortOrder = 7))

        val older = Json.decodeFromString<FamilyPersonSnapshot>(
            """{"uid":"person-uid","name":"Anu","active":true,"createdAt":1,"updatedAt":2}""",
        )
        assertEquals(null, older.sortOrder)
        assertEquals(3, older.toEntity(id = 1, currentSortOrder = 3).sortOrder)
    }
}
