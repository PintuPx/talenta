package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.*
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
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The codec reads only the rows a snapshot needs. Its text is compared with a reference that loads every row
 * and every reference, for each versioned type, in both spaces. All data is made up.
 */
@RunWith(AndroidJUnit4::class)
class SnapshotJsonCodecTest {

    private lateinit var db: AppDatabase
    private lateinit var codec: SnapshotJsonCodec
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        codec = SnapshotJsonCodec(db)
        fill()
    }

    @After
    fun tearDown() = db.close()

    private fun account(id: Long, uid: String, isPrivate: Boolean = false) = AccountEntity(
        id = id, name = "Account $id", type = AccountType.CASH, openingBalance = 0, includeInTotal = true,
        archived = false, sortOrder = 0, createdAt = 1, updatedAt = 2, uid = uid, isPrivate = isPrivate,
    )

    private fun category(id: Long, uid: String, parentId: Long? = null) = CategoryEntity(
        id = id, name = "Group $id", kind = CategoryKind.EXPENSE, iconKey = "icon", colorArgb = 0,
        sortOrder = 0, active = true, createdAt = 1, updatedAt = 2, parentId = parentId, uid = uid,
    )

    private fun bill(id: Long, uid: String, isPrivate: Boolean = false, accountId: Long? = 1) = BillEntity(
        id = id, merchant = "Test Mart", billDate = 100, total = 500, accountId = accountId, imageFile = null,
        ocrText = null, status = BillStatus.POSTED, createdAt = 1, updatedAt = 2, uid = uid,
        isPrivate = isPrivate, paymentMethodId = 1, purposeId = 1,
    )

    private fun billLine(id: Long, uid: String, billId: Long, stockItemId: Long?) = BillItemEntity(
        id = id, billId = billId, position = 0, description = "Test item", amount = 500, categoryId = 2,
        included = true, uid = uid, stockItemId = stockItemId,
    )

    private fun transaction(id: Long, uid: String, billId: Long?, isPrivate: Boolean = false) = TransactionEntity(
        id = id, type = TransactionType.EXPENSE, amount = 500, accountId = 1, toAccountId = 2, categoryId = 2,
        isRefund = false, occurredAt = 100, note = "note", payee = "Test Mart", createdAt = 1, updatedAt = 2,
        billId = billId, uid = uid, isPrivate = isPrivate, recurringId = 1, recurringCycle = id.toInt(),
        paymentMethodId = 1, purposeId = 1,
    )

    private fun expenseLine(id: Long, transactionId: Long, position: Int, stockItemId: Long?) = ExpenseLineEntity(
        id = id, transactionId = transactionId, position = position, item = "Line $id", categoryId = 2,
        amount = 250, uid = "line-$id", stockItemId = stockItemId,
    )

    private fun stockItem(id: Long, uid: String, mergedInto: Long? = null, isPrivate: Boolean = false) =
        InventoryItemEntity(
            id = id, uid = uid, name = "Item $id", nameKey = "item $id", unit = StockUnit.KG, categoryId = 2,
            mergedInto = mergedInto, isPrivate = isPrivate, createdAt = 1, updatedAt = 2,
        )

    private fun shopping(id: Long, uid: String, stockItemId: Long?, isPrivate: Boolean = false) = ShoppingItemEntity(
        id = id, uid = uid, name = "Entry $id", priority = ShoppingPriority.NEEDED, categoryId = 2,
        stockItemId = stockItemId, isPrivate = isPrivate, createdAt = 1, updatedAt = 2,
    )

    private suspend fun fill() {
        db.accountDao().insert(account(1, "account-1"))
        db.accountDao().insert(account(2, "account-2", isPrivate = true))
        db.categoryDao().insert(category(1, "category-1"))
        db.categoryDao().insert(category(2, "category-2", parentId = 1))
        db.paymentMethodDao().insert(
            PaymentMethodEntity(
                id = 1, uid = "method-1", name = "Method", type = PaymentMethodType.entries.first(),
                createdAt = 1, updatedAt = 2,
            ),
        )
        db.paymentMethodDao().insertLinks(listOf(PaymentMethodAccountEntity(methodId = 1, accountId = 1)))
        db.purposeDao().insert(PurposeEntity(id = 1, uid = "purpose-1", name = "Purpose", createdAt = 1, updatedAt = 2))
        db.stockDao().insertItem(stockItem(1, "stock-1", isPrivate = true))
        db.stockDao().insertItem(stockItem(2, "stock-2", mergedInto = 1))
        db.stockDao().insertItem(stockItem(3, "stock-3"))
        // Bill 1 is shared, bill 2 private; the rows that point at them are in the other space.
        db.billDao().insert(bill(1, "bill-1"))
        db.billDao().insert(bill(2, "bill-2", isPrivate = true))
        db.billDao().insertItem(billLine(1, "bill-line-1", billId = 1, stockItemId = 1))
        db.billDao().insertItem(billLine(2, "bill-line-2", billId = 2, stockItemId = null))
        db.recurringDao().insert(RecurringRuleEntity(id = 1, uid = "rule-1", createdAt = 1, updatedAt = 2))
        db.transactionDao().insert(transaction(1, "tx-1", billId = 2))
        db.transactionDao().insert(transaction(2, "tx-2", billId = 1, isPrivate = true))
        db.expenseLineDao().insertAll(
            listOf(expenseLine(1, 1, 1, stockItemId = 1), expenseLine(2, 1, 0, stockItemId = 3), expenseLine(3, 2, 0, null)),
        )
        db.budgetDao().insert(BudgetEntity(id = 1, month = 202611, categoryId = 2, limitAmount = 100, uid = "budget-1"))
        db.recurringDao().insertVersion(
            RecurringRuleVersionEntity(
                id = 1, uid = "version-1", ruleId = 1, effectiveFromCycle = 0, anchorCycle = 0,
                type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 100, accountId = 1,
                toAccountId = null, categoryId = 2, isRefund = false, note = "", payee = "",
                frequency = Frequency.entries.first(), interval = 1, startAt = 100, billOffsetDays = null, createdAt = 1,
            ),
        )
        db.recurringDao().insertCycle(
            RecurringCycleEntity(
                id = 1, uid = "cycle-1", ruleId = 1, cycle = 0, state = CycleState.SKIPPED, createdAt = 1, updatedAt = 2,
            ),
        )
        db.recurringDao().insertPause(
            RecurringPauseEntity(id = 1, uid = "pause-1", ruleId = 1, fromCycle = 1, toCycle = null, pausedAt = 1, resumedAt = null),
        )
        db.familyAllocationDao().insertPerson(
            FamilyPersonEntity(id = 1, name = "Fake Person", active = true, createdAt = 1, updatedAt = 2, uid = "person-1"),
        )
        db.familyAllocationDao().insertTag(
            FamilyTagEntity(id = 1, name = "Fake Tag", active = true, createdAt = 1, updatedAt = 2, uid = "tag-1"),
        )
        db.familyAllocationDao().insertTagMember(
            FamilyTagMemberEntity(id = 1, tagUid = "tag-1", personUid = "person-1", createdAt = 1, uid = "tag-member-1"),
        )
        db.recurringDao().insertMember(
            RecurringRuleMemberEntity(id = 1, uid = "rule-member-1", ruleUid = "rule-1", personUid = "person-1"),
        )
        db.familyAllocationDao().insertTransactionMember(
            TransactionMemberEntity(id = 1, transactionUid = "tx-1", personUid = "person-1", shareAmount = 500, uid = "share-1"),
        )
        // Its expense is not stored.
        db.familyAllocationDao().insertTransactionMember(
            TransactionMemberEntity(id = 2, transactionUid = "tx-none", personUid = "person-1", shareAmount = 1, uid = "share-2"),
        )
        db.itemRuleDao().upsert(ItemRuleEntity(key = "test item", categoryId = 2, useCount = 1, updatedAt = 2, uid = "item-rule-1"))
        db.monthLockDao().insert(MonthLockEntity(202610, 1, "Admin"))
        db.memberDao().insert(
            MemberEntity(
                memberId = "member-1", email = "member@example.com", name = "Fake Member", role = "ADMIN",
                active = true, appVersionCode = 1, appVersionName = "1", syncFormat = 1,
            ),
        )
        db.investmentValueDao().insert(
            InvestmentValueEntity(id = 1, accountId = 2, valueMinor = 100, recordedAt = 1, isPrivate = true, uid = "value-1"),
        )
        db.shoppingDao().insert(shopping(1, "shopping-1", stockItemId = 1))
        db.shoppingDao().insert(shopping(2, "shopping-2", stockItemId = null, isPrivate = true))
    }

    /** Every reference loaded, as the codec did before. */
    private suspend fun everyReference() = SnapshotReferences(
        accountUidsById = db.accountDao().getAll().associate { it.id to it.uid },
        categoryUidsById = db.categoryDao().getAll().associate { it.id to it.uid },
        billUidsById = db.billDao().getAll().associate { it.id to it.uid },
        recurringRuleUidsById = db.recurringDao().getAll().associate { it.id to it.uid },
        stockItemUidsById = db.stockDao().getAllItems().associate { it.id to it.uid },
        paymentMethodUidsById = db.paymentMethodDao().getAll().associate { it.id to it.uid },
        purposeUidsById = db.purposeDao().getAll().associate { it.id to it.uid },
    )

    private suspend fun check(type: String, uid: String, entity: Any, expected: String) {
        assertEquals("current $type $uid", expected, codec.current(type, uid))
        assertEquals("encode $type $uid", expected, codec.encode(entity))
    }

    @Test
    fun everyVersionedTypeEncodesAsBefore() = runTest {
        val r = everyReference()
        db.accountDao().getAll().forEach { check("account", it.uid, it, json.encodeToString(it.toSnapshot())) }
        db.categoryDao().getAll().forEach { check("category", it.uid, it, json.encodeToString(it.toSnapshot(r))) }
        db.transactionDao().getAll().forEach {
            val lines = db.expenseLineDao().getForTransaction(it.id)
            val expected = json.encodeToString(it.toSnapshot(r, lines))
            check("transaction", it.uid, it, expected)
            assertEquals(expected, codec.encode(TransactionWithLines(it, lines)))
        }
        db.billDao().getAll().forEach { check("bill", it.uid, it, json.encodeToString(it.toSnapshot(r))) }
        db.billDao().getAllItems().forEach { check("bill_item", it.uid, it, json.encodeToString(it.toSnapshot(r))) }
        db.budgetDao().getAll().forEach { check("budget", it.uid, it, json.encodeToString(it.toSnapshot(r))) }
        db.recurringDao().getByUid("rule-1")!!.let {
            check(RepeatingHistoryTypes.RULE, it.uid, it, json.encodeToString(it.toSnapshot()))
        }
        db.recurringDao().getVersionByUid("version-1")!!.let {
            check(RepeatingHistoryTypes.VERSION, it.uid, it, json.encodeToString(it.toSnapshot(r)))
        }
        db.recurringDao().getCycleByUid("cycle-1")!!.let {
            check(RepeatingHistoryTypes.CYCLE, it.uid, it, json.encodeToString(it.toSnapshot(r)))
        }
        db.recurringDao().getPauseByUid("pause-1")!!.let {
            check(RepeatingHistoryTypes.PAUSE, it.uid, it, json.encodeToString(it.toSnapshot(r)))
        }
        db.recurringDao().getMemberByUid("rule-member-1")!!.let {
            check(RepeatingHistoryTypes.MEMBER, it.uid, it, json.encodeToString(it.toSnapshot()))
        }
        db.itemRuleDao().getAll().forEach { check("item_rule", it.uid, it, json.encodeToString(it.toSnapshot(r))) }
        db.monthLockDao().getByMonth(202610)!!.let {
            check("month_lock", "202610", it, json.encodeToString(it.toSnapshot()))
        }
        db.memberDao().getById("member-1")!!.let {
            check("member", it.memberId, it, json.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getPerson("person-1")!!.let {
            check("family_person", it.uid, it, json.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getTag("tag-1")!!.let {
            check("family_tag", it.uid, it, json.encodeToString(it.toSnapshot()))
        }
        db.familyAllocationDao().getTagMember("tag-member-1")!!.let {
            check("family_tag_member", it.uid, it, json.encodeToString(it.toSnapshot()))
        }
        listOf("share-1", "share-2").forEach { uid ->
            val share = db.familyAllocationDao().getTransactionMember(uid)!!
            check("transaction_member", uid, share, json.encodeToString(share.toSnapshot()))
        }
        db.investmentValueDao().getAll().forEach {
            check("investment_value", it.uid, it, json.encodeToString(it.toSnapshot(r)))
        }
        db.stockDao().getAllItems().forEach { check("stock_item", it.uid, it, json.encodeToString(it.toSnapshot(r))) }
        listOf("shopping-1", "shopping-2").forEach { uid ->
            val entry = db.shoppingDao().getByUid(uid)!!
            check("shopping_item", uid, entry, json.encodeToString(entry.toSnapshot(r)))
        }
        db.paymentMethodDao().getByUid("method-1")!!.let {
            val links = db.paymentMethodDao().getLinksForMethod(it.id)
            val expected = json.encodeToString(it.toSnapshot(r, links))
            check("payment_method", it.uid, it, expected)
            assertEquals(expected, codec.encode(PaymentMethodWithAccounts(it, links)))
        }
        db.purposeDao().getByUid("purpose-1")!!.let {
            check("purpose", it.uid, it, json.encodeToString(it.toSnapshot()))
        }
    }

    private suspend fun failure(block: suspend () -> String): String? =
        runCatching { block() }.exceptionOrNull()?.let { "${it.javaClass.name}: ${it.message}" }

    @Test
    fun aMissingReferenceFailsAsBefore() = runTest {
        val r = everyReference()
        val noBill = transaction(9, "tx-9", billId = 99)
        assertEquals(failure { json.encodeToString(noBill.toSnapshot(r)) }, failure { codec.encode(noBill) })
        val noStock = TransactionWithLines(transaction(9, "tx-9", billId = null), listOf(expenseLine(9, 9, 0, 99)))
        assertEquals(
            failure { json.encodeToString(noStock.transaction.toSnapshot(r, noStock.lines)) },
            failure { codec.encode(noStock) },
        )
        listOf(billLine(9, "bill-line-9", billId = 99, stockItemId = 1), billLine(9, "bill-line-9", 1, 99)).forEach {
            assertEquals(failure { json.encodeToString(it.toSnapshot(r)) }, failure { codec.encode(it) })
        }
        val merged = stockItem(9, "stock-9", mergedInto = 99)
        assertEquals(failure { json.encodeToString(merged.toSnapshot(r)) }, failure { codec.encode(merged) })
        val entry = shopping(9, "shopping-9", stockItemId = 99)
        assertEquals(failure { json.encodeToString(entry.toSnapshot(r)) }, failure { codec.encode(entry) })
    }

    @Test
    fun aRowThatIsNotStoredGivesNull() = runTest {
        listOf(
            "account", "category", "transaction", "bill", "bill_item", "budget", "item_rule", "month_lock",
            "investment_value", "stock_item", "shopping_item", "payment_method", "purpose",
        ).forEach { assertNull(it, codec.current(it, "no-such-uid")) }
    }
}
