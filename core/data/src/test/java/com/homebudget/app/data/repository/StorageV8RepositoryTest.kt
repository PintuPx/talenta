package com.homebudget.app.data.repository

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.BudgetEntity
import com.homebudget.app.data.db.DefaultData
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.FamilyTagEntity
import com.homebudget.app.data.db.FamilyTagMemberEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.InventoryItemEntity
import com.homebudget.app.data.db.InvestmentValueEntity
import com.homebudget.app.data.db.ItemAliasEntity
import com.homebudget.app.data.db.ItemRuleEntity
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.db.MonthLockEntity
import com.homebudget.app.data.db.NotStockNameEntity
import com.homebudget.app.data.db.PurposeEntity
import com.homebudget.app.data.db.RecurringCycleEntity
import com.homebudget.app.data.db.RecurringPauseEntity
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.ReminderOccurrenceEntity
import com.homebudget.app.data.db.RewardProgramEntity
import com.homebudget.app.data.db.ShoppingItemEntity
import com.homebudget.app.data.db.StockEventEntity
import com.homebudget.app.data.db.StockUseEntity
import com.homebudget.app.data.db.SyncStateEntity
import com.homebudget.app.data.db.TransactionMemberEntity
import com.homebudget.app.data.db.VoucherEntity
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.inventory.StockEventKind
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.CycleState
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.shopping.ShoppingPriority
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime

/** Repository behaviour that storage v8 adds (B7.md 6, "Repositories"). Made-up data only; amounts are minor units. */
@RunWith(AndroidJUnit4::class)
class StorageV8RepositoryTest {

    private lateinit var f: V8Fixture
    private val today = LocalDate.of(2026, 11, 20)
    private val firstDue = LocalDateTime.of(2026, 12, 5, 10, 0)
    private val notAllowed = "The payment type is only for a card payment that changes each time."

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    private suspend fun expectRefusal(message: String, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected refusal: $message")
        } catch (expected: IntegrityException) {
            assertEquals(message, expected.message)
        }
    }

    // ---- delete all rows ----

    private fun tables(): List<String> = f.db.openHelper.readableDatabase.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
            "AND name NOT IN ('android_metadata', 'room_master_table')",
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private fun count(table: String): Int =
        f.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `$table`").use {
            it.moveToFirst()
            it.getInt(0)
        }

    private suspend fun fillEveryTable() {
        val db = f.db
        val at = FloatingTime.toStored(LocalDateTime.of(2026, 11, 10, 9, 30))
        val vegetables = f.categoryId("Vegetables")
        val account = f.account("Account A")
        val investment = f.account("Fake Fund", AccountType.INVESTMENT)
        db.investmentValueDao().insert(InvestmentValueEntity(accountId = investment, valueMinor = 5_000, recordedAt = 1))
        val method = f.method("Fake Pay", account to true)
        val purpose = db.purposeDao().insert(PurposeEntity(name = "Fake Trip", createdAt = 1, updatedAt = 1))

        val item = db.stockDao().insertItem(
            InventoryItemEntity(
                name = "Rice", nameKey = "rice", unit = StockUnit.KG, categoryId = vegetables,
                createdAt = 1, updatedAt = 1,
            ),
        )
        db.stockDao().insertItem(
            InventoryItemEntity(
                name = "Old rice", nameKey = "old rice", unit = StockUnit.KG, mergedInto = item,
                createdAt = 1, updatedAt = 1,
            ),
        )
        db.stockDao().insertUse(
            listOf(StockUseEntity(itemId = item, fromDate = at, quantityMilli = 500_000, unit = StockUnit.G, days = 1)),
        )
        db.stockDao().insertAliases(listOf(ItemAliasEntity(key = "fake rice", itemId = item)))
        db.stockDao().insertNotStockNames(listOf(NotStockNameEntity(key = "fake carry bag")))
        db.stockDao().insertEvents(
            listOf(
                StockEventEntity(
                    itemId = item, kind = StockEventKind.COUNT, quantityMilli = 10_000, unit = StockUnit.KG, at = at,
                ),
            ),
        )
        db.shoppingDao().insert(
            ShoppingItemEntity(
                name = "Rice", priority = ShoppingPriority.NEEDED, categoryId = vegetables, stockItemId = item,
                createdAt = 1, updatedAt = 1,
            ),
        )

        val expense = f.expenseRow(account, method.id)
        val row = db.transactionDao().getById(expense)!!.copy(purposeId = purpose, categoryId = null)
        db.transactionDao().update(row)
        db.expenseLineDao().insertAll(
            listOf(
                ExpenseLineEntity(
                    transactionId = expense, position = 0, item = "Fake item", categoryId = vegetables,
                    amount = 1_000, stockItemId = item,
                ),
            ),
        )
        val bill = f.draftBillRow(account, method.id)
        db.billDao().update(db.billDao().getAll().single().copy(purposeId = purpose))
        db.billDao().insertItem(
            BillItemEntity(
                billId = bill, position = 0, description = "Fake line", amount = 1_000, categoryId = vegetables,
                included = true, stockItemId = item,
            ),
        )
        db.itemRuleDao().upsert(ItemRuleEntity("fake item", vegetables, 1, 1))
        db.voucherDao().insert(VoucherEntity(name = "Fake Voucher", createdAt = 1, updatedAt = 1))
        db.rewardProgramDao().insert(RewardProgramEntity(name = "Fake Program", createdAt = 1, updatedAt = 1))
        db.budgetDao().insert(BudgetEntity(month = 202611, categoryId = null, limitAmount = 10_000))

        val person = FamilyPersonEntity(name = "Fake Person A", active = true, createdAt = 1, updatedAt = 1)
        db.familyAllocationDao().insertPerson(person)
        val tag = FamilyTagEntity(name = "Fake Tag", active = true, createdAt = 1, updatedAt = 1)
        db.familyAllocationDao().insertTag(tag)
        db.familyAllocationDao().insertTagMember(
            FamilyTagMemberEntity(tagUid = tag.uid, personUid = person.uid, createdAt = 1),
        )
        db.familyAllocationDao().insertTransactionMember(
            TransactionMemberEntity(transactionUid = row.uid, personUid = person.uid, shareAmount = 1_000),
        )

        val stored = db.insertRuleRows(listOf(account), vegetables)
        db.recurringDao().insertCycle(
            RecurringCycleEntity(
                ruleId = stored.rule.id, cycle = 0, state = CycleState.SKIPPED, createdAt = 1, updatedAt = 1,
            ),
        )
        db.recurringDao().insertPause(
            RecurringPauseEntity(ruleId = stored.rule.id, fromCycle = 1, toCycle = null, pausedAt = 1, resumedAt = null),
        )
        db.recurringDao().insertMember(RecurringRuleMemberEntity(ruleUid = stored.rule.uid, personUid = person.uid))
        db.reminderDao().insertAll(
            listOf(
                ReminderOccurrenceEntity(
                    ruleId = stored.rule.id, cycle = 0, kind = "DUE_DATE", state = "DELIVERED", fireOn = at,
                    deliveredOn = at, createdAt = 1, updatedAt = 1,
                ),
            ),
        )

        f.plantVersion("account", "fake-uid", "{}")
        db.monthLockDao().insert(MonthLockEntity(202609, 1, "admin-1"))
        db.memberDao().insert(
            MemberEntity("member-1", "member@example.com", "Fake Member", "REVIEWER", true, 1, "1", 1),
        )
        db.syncStateDao().upsert(SyncStateEntity("fake_key", "fake value"))
    }

    @Test
    fun deletingAllRowsEmptiesEveryTableAndTheDefaultsTrackStockOnGroceriesOnly() = runTest {
        fillEveryTable()
        val all = tables()
        assertEquals(emptyList<String>(), all.filter { count(it) == 0 })

        f.db.withTransaction { DataMaintenanceRepository.deleteAllRows(f.db) }

        assertEquals(emptyList<String>(), all.filter { count(it) != 0 })

        f.db.withTransaction { DataMaintenanceRepository.insertDefaults(f.db, f.clock.millis()) }

        val categories = f.db.categoryDao().getAll()
        val groceries = categories.single { it.name == DefaultData.GROCERIES && it.parentId == null }
        assertEquals(true, groceries.trackStock)
        assertEquals(emptyList<String>(), categories.filter { it.id != groceries.id && it.trackStock != null }.map { it.name })
    }

    // ---- Track stock ----

    @Test
    fun editingGroceriesColourKeepsTrackStock() = runTest {
        val groceries = f.db.categoryDao().getAll().single { it.name == DefaultData.GROCERIES }

        f.categories.save(groceries.toDomain().copy(colorArgb = 0xFF112233))

        val stored = f.db.categoryDao().getById(groceries.id)!!
        assertEquals(0xFF112233, stored.colorArgb)
        assertEquals(true, stored.trackStock)
    }

    // ---- card payment type ----

    private suspend fun variableCardRule(bank: Long, card: Long, type: CardPaymentType) = f.recurring.saveRule(
        RuleDraft(
            type = TransactionType.TRANSFER, amountMode = AmountMode.VARIABLE, amount = null, accountId = bank,
            toAccountId = card, frequency = Frequency.MONTHLY, firstDue = firstDue, cardPaymentType = type,
        ),
    )

    private suspend fun latestVersion(ruleId: Long) = f.db.recurringDao().getVersions(ruleId).last()

    @Test
    fun aCardPaymentThatChangesEachTimeStoresEitherPaymentType() = runTest {
        val bank = f.account("Bank")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)

        val statement = variableCardRule(bank, card, CardPaymentType.STATEMENT_DUE)
        val full = variableCardRule(bank, card, CardPaymentType.FULL_OUTSTANDING)

        assertEquals(CardPaymentType.STATEMENT_DUE, latestVersion(statement).cardPaymentType)
        assertEquals(CardPaymentType.FULL_OUTSTANDING, latestVersion(full).cardPaymentType)
    }

    @Test
    fun editingARuleFromVariableToFixedClearsThePaymentType() = runTest {
        val bank = f.account("Bank")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)
        val id = variableCardRule(bank, card, CardPaymentType.FULL_OUTSTANDING)

        f.recurring.editRule(id, RuleEdit(amountMode = AmountMode.FIXED, amount = Change(2_000L)), today)

        val latest = latestVersion(id)
        assertEquals(AmountMode.FIXED, latest.amountMode)
        assertEquals(2_000L, latest.amount)
        assertNull(latest.cardPaymentType)
        f.exportAndRestore()
    }

    @Test
    fun aPaymentTypeIsRefusedWhereItIsNotAllowed() = runTest {
        val bank = f.account("Bank")
        val savings = f.account("Savings")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)
        val type = CardPaymentType.FULL_OUTSTANDING
        val transfer = RuleDraft(
            type = TransactionType.TRANSFER, amountMode = AmountMode.VARIABLE, amount = null, accountId = bank,
            toAccountId = card, frequency = Frequency.MONTHLY, firstDue = firstDue, cardPaymentType = type,
        )
        val refused = listOf(
            transfer.copy(amountMode = AmountMode.FIXED, amount = 1_000),
            transfer.copy(toAccountId = savings),
            RuleDraft(
                type = TransactionType.EXPENSE, amountMode = AmountMode.VARIABLE, amount = null, accountId = bank,
                categoryId = f.categoryId("Vegetables"), frequency = Frequency.MONTHLY, firstDue = firstDue,
                cardPaymentType = type,
            ),
        )

        refused.forEach { draft -> expectRefusal(notAllowed) { f.recurring.saveRule(draft) } }

        assertTrue(f.db.recurringDao().getAll().isEmpty())
    }

    @Test
    fun settingAPaymentTypeWhileMakingARuleFixedIsRefused() = runTest {
        val bank = f.account("Bank")
        val card = f.account("Fake Card", AccountType.CREDIT_CARD)
        val id = variableCardRule(bank, card, CardPaymentType.STATEMENT_DUE)

        expectRefusal(notAllowed) {
            f.recurring.editRule(
                id,
                RuleEdit(
                    amountMode = AmountMode.FIXED, amount = Change(2_000L),
                    cardPaymentType = Change(CardPaymentType.FULL_OUTSTANDING),
                ),
                today,
            )
        }

        assertEquals(CardPaymentType.STATEMENT_DUE, latestVersion(id).cardPaymentType)
    }

    // ---- reminder days ----

    private suspend fun expenseRule(days: Int?) = RuleDraft(
        type = TransactionType.EXPENSE, amount = 1_000, accountId = f.account("Bank $days"),
        categoryId = f.categoryId("Vegetables"), frequency = Frequency.MONTHLY, firstDue = firstDue,
        reminderDays = days,
    )

    @Test
    fun reminderDaysOffZeroOneThreeAndSevenAreStored() = runTest {
        for (days in listOf(null, 0, 1, 3, 7)) {
            val id = f.recurring.saveRule(expenseRule(days))
            assertEquals(days, latestVersion(id).reminderDays)
        }
        f.exportAndRestore()
    }

    @Test
    fun otherReminderDaysAreRefused() = runTest {
        for (days in listOf(-1, 2, 4, 8, 30)) {
            val draft = expenseRule(days)
            expectRefusal("Choose when to be reminded.") { f.recurring.saveRule(draft) }
        }
        assertTrue(f.db.recurringDao().getAll().isEmpty())
    }

    @Test
    fun anEditChangesAndClearsTheReminderAndRefusesOtherValues() = runTest {
        val id = f.recurring.saveRule(expenseRule(null))

        f.recurring.editRule(id, RuleEdit(reminderDays = Change(3)), today)
        assertEquals(3, latestVersion(id).reminderDays)

        expectRefusal("Choose when to be reminded.") {
            f.recurring.editRule(id, RuleEdit(reminderDays = Change(2)), today)
        }
        assertEquals(3, latestVersion(id).reminderDays)

        f.recurring.editRule(id, RuleEdit(reminderDays = Change(null)), today)
        assertNull(latestVersion(id).reminderDays)
    }

    // ---- member order ----

    private suspend fun person(uid: String) = f.db.familyAllocationDao().getPerson(uid)!!

    @Test
    fun aNewMemberGoesLastWhateverTheName() = runTest {
        val first = f.family.addPerson("Fake Zed")
        val second = f.family.addPerson("Fake Amy")
        f.family.deactivatePerson(second)

        val third = f.family.addPerson("Fake Bea")

        assertEquals(listOf(0, 1, 2), listOf(first, second, third).map { person(it).sortOrder })
    }

    @Test
    fun aMemberAddedByApprovalGoesLastAtTheTimeOfApproval() = runTest {
        val first = f.family.addPerson("Fake Zed")
        f.asMember()
        val requested = f.family.addPerson("Fake Amy")
        f.asAdmin()
        val second = f.family.addPerson("Fake Bea")

        f.review.approve("family_person:$requested", emptyMap())

        assertEquals(listOf(0, 1, 2), listOf(first, second, requested).map { person(it).sortOrder })
    }

    // ---- a category used only by stock items ----

    @Test
    fun aCategoryUsedOnlyByAStockItemOfEitherSpaceKeepsItsType() = runTest {
        val ids = listOf(false, true).map { private ->
            val id = f.categories.save(Category(0, "Fake Grain $private", CategoryKind.EXPENSE, "misc", 0xFF112233))
            f.db.stockDao().insertItem(
                InventoryItemEntity(
                    name = "Rice", nameKey = "rice", unit = StockUnit.KG, categoryId = id, isPrivate = private,
                    createdAt = 1, updatedAt = 1,
                ),
            )
            id
        }

        ids.forEach { id ->
            val category = f.categories.observeCategories().first().first { it.id == id }
            expectRefusal("This category is in use and can't change type.") {
                f.categories.save(category.copy(kind = CategoryKind.INCOME))
            }
        }
        f.exportAndRestore()
    }
}
