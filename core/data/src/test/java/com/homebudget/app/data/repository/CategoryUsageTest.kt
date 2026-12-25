package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.BillEntity
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.BudgetEntity
import com.homebudget.app.data.db.ExpenseLineEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.domain.model.BillStatus
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class CategoryUsageTest {
    private lateinit var db: AppDatabase
    private val space = TestSpaceProvider()
    private lateinit var categories: CategoryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        categories = TestRepositories(db, Clock.systemUTC()).categories(space)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun add(categoryId: Long?, day: Int, isPrivate: Boolean, type: TransactionType = TransactionType.EXPENSE) {
        val accountId = db.accountDao().getAll().first().id
        db.transactionDao().insert(
            TransactionEntity(
                type = type, amount = 100, accountId = accountId, toAccountId = null,
                categoryId = categoryId, isRefund = false,
                occurredAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, day, 12, 0)),
                note = "", payee = "", createdAt = 0, updatedAt = 0, isPrivate = isPrivate,
            ),
        )
    }

    @Test
    fun countsUsesAndLastUsedPerCategory() = runTest {
        val all = db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE }
        val a = all[0].id
        val b = all[1].id
        add(a, 3, false)
        add(a, 9, false)
        add(a, 5, false)
        add(b, 2, false)
        val usage = categories.observeUsage().first()
        assertEquals(CategoryUsage(FloatingTime.toStored(LocalDateTime.of(2026, 11, 9, 12, 0)), 3), usage[a])
        assertEquals(CategoryUsage(FloatingTime.toStored(LocalDateTime.of(2026, 11, 2, 12, 0)), 1), usage[b])
        assertEquals(2, usage.size)
    }

    @Test
    fun spacesAreSeparate() = runTest {
        val a = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE }.id
        add(a, 3, false)
        add(a, 4, true)
        add(a, 5, true)
        assertEquals(1, categories.observeUsage().first().getValue(a).uses)
        space.value.value = Space.PRIVATE
        assertEquals(2, categories.observeUsage().first().getValue(a).uses)
    }

    @Test
    fun emptyWhenUnused() = runTest {
        assertTrue(categories.observeUsage().first().isEmpty())
    }

    // ---- row 219: a kind change is refused while budgets, repeating entries or item lines use the category ----

    private suspend fun newCategory(name: String): Category {
        val id = categories.save(Category(0, name, CategoryKind.EXPENSE, "misc", 0xFF112233))
        return categories.observeCategories().first().first { it.id == id }
    }

    private suspend fun addBudget(categoryId: Long, month: Int, isPrivate: Boolean) {
        db.budgetDao().insert(BudgetEntity(month = month, categoryId = categoryId, limitAmount = 5_000, isPrivate = isPrivate))
    }

    /** One rule with one version for [categoryId]; [deleted] soft-deletes the rule so only its versions remain. */
    private suspend fun addRule(categoryId: Long, isPrivate: Boolean, deleted: Boolean = false) {
        val accountId = db.accountDao().getAll().first().id
        val ruleId = db.recurringDao().insert(
            RecurringRuleEntity(
                isPrivate = isPrivate, createdAt = 1_000, updatedAt = 1_000,
                deletedAt = if (deleted) 2_000L else null, endCycle = if (deleted) 3 else null,
            ),
        )
        db.recurringDao().insertVersions(
            listOf(
                RecurringRuleVersionEntity(
                    ruleId = ruleId, effectiveFromCycle = 0, anchorCycle = 0, type = TransactionType.EXPENSE,
                    amountMode = AmountMode.FIXED, amount = 1_000, accountId = accountId, toAccountId = null,
                    categoryId = categoryId, isRefund = false, note = "", payee = "Fake Payee",
                    frequency = Frequency.MONTHLY, interval = 1,
                    startAt = FloatingTime.toStored(LocalDateTime.of(2026, 9, 20, 9, 0)), billOffsetDays = null, createdAt = 1_000,
                ),
            ),
        )
    }

    private suspend fun addLine(categoryId: Long) {
        val accountId = db.accountDao().getAll().first().id
        val txId = db.transactionDao().insert(
            TransactionEntity(
                type = TransactionType.EXPENSE, amount = 100, accountId = accountId, toAccountId = null,
                categoryId = null, isRefund = false,
                occurredAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, 5, 12, 0)),
                note = "", payee = "", createdAt = 0, updatedAt = 0, isPrivate = false,
            ),
        )
        db.expenseLineDao().insertAll(
            listOf(ExpenseLineEntity(transactionId = txId, position = 0, item = "Fake item", categoryId = categoryId, amount = 100)),
        )
    }

    /** One draft bill with one line in [categoryId]; [included] false = the line is left out of the expense. */
    private suspend fun addBillLine(categoryId: Long, isPrivate: Boolean, included: Boolean = true) {
        val billId = db.billDao().insert(
            BillEntity(
                merchant = "Fake Shop", billDate = FloatingTime.toStored(LocalDateTime.of(2026, 11, 6, 12, 0)),
                total = 100, accountId = null, imageFile = null, ocrText = null, status = BillStatus.DRAFT,
                createdAt = 0, updatedAt = 0, isPrivate = isPrivate,
            ),
        )
        db.billDao().insertItems(
            listOf(
                BillItemEntity(
                    billId = billId, position = 0, description = "Fake item", amount = 100,
                    categoryId = categoryId, included = included,
                ),
            ),
        )
    }

    private suspend fun assertSwitchRefused(c: Category, message: String) {
        try {
            categories.save(c.copy(kind = CategoryKind.INCOME))
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
        assertEquals(CategoryKind.EXPENSE, categories.observeCategories().first().first { it.id == c.id }.kind)
        assertEquals(message, categories.kindChangeBlock(c.id, CategoryKind.INCOME))
    }

    @Test
    fun aBudgetBlocksTheKindChangeInBothSpaces() = runTest {
        val shared = newCategory("Fake shared use")
        val priv = newCategory("Fake private use")
        addBudget(shared.id, 202611, false)
        addBudget(priv.id, 202611, true)
        // Current space is shared: the private budget still counts.
        assertSwitchRefused(shared, "This category is in use and can't change type.")
        assertSwitchRefused(priv, "This category is in use and can't change type.")
        space.value.value = Space.PRIVATE
        assertSwitchRefused(shared, "This category is in use and can't change type.")
    }

    @Test
    fun aRepeatingRuleBlocksTheKindChangeInBothSpaces() = runTest {
        val shared = newCategory("Fake shared rule")
        val priv = newCategory("Fake private rule")
        addRule(shared.id, isPrivate = false)
        addRule(priv.id, isPrivate = true)
        assertSwitchRefused(shared, "This category is in use and can't change type.")
        assertSwitchRefused(priv, "This category is in use and can't change type.")
        space.value.value = Space.PRIVATE
        assertSwitchRefused(shared, "This category is in use and can't change type.")
    }

    @Test
    fun aDeletedRulesVersionStillBlocksTheKindChange() = runTest {
        val c = newCategory("Fake deleted rule")
        addRule(c.id, isPrivate = false, deleted = true)
        assertSwitchRefused(c, "This category is in use and can't change type.")
    }

    @Test
    fun anItemLineBlocksTheKindChange() = runTest {
        val c = newCategory("Fake line use")
        addLine(c.id)
        assertSwitchRefused(c, "This category is in use and can't change type.")
    }

    @Test
    fun aTransactionBlocksTheKindChangeInBothSpaces() = runTest {
        val shared = newCategory("Fake shared entry")
        val priv = newCategory("Fake private entry")
        add(shared.id, day = 1, isPrivate = false)
        add(priv.id, day = 2, isPrivate = true)
        assertSwitchRefused(shared, "This category is in use and can't change type.")
        assertSwitchRefused(priv, "This category is in use and can't change type.")
    }

    @Test
    fun aDraftBillLineBlocksTheKindChangeInBothSpaces() = runTest {
        val shared = newCategory("Fake shared bill line")
        val priv = newCategory("Fake private bill line")
        addBillLine(shared.id, isPrivate = false)
        addBillLine(priv.id, isPrivate = true)
        assertSwitchRefused(shared, "This category is in use and can't change type.")
        assertSwitchRefused(priv, "This category is in use and can't change type.")
    }

    @Test
    fun aLeftOutBillLineBlocksTheKindChange() = runTest {
        val c = newCategory("Fake left-out line")
        addBillLine(c.id, isPrivate = false, included = false)
        assertSwitchRefused(c, "This category is in use and can't change type.")
    }

    @Test
    fun theMessageIsTheSameForAnyMixOfUses() = runTest {
        val c = newCategory("Fake counts")
        addBudget(c.id, 202610, false)
        addBudget(c.id, 202611, true)
        addRule(c.id, isPrivate = false)
        assertSwitchRefused(c, "This category is in use and can't change type.")
        addRule(c.id, isPrivate = true)
        addLine(c.id)
        assertSwitchRefused(c, "This category is in use and can't change type.")
    }

    @Test
    fun aKindChangeIsAllowedWhenNothingUsesTheCategory() = runTest {
        val c = newCategory("Fake unused")
        assertNull(categories.kindChangeBlock(c.id, CategoryKind.INCOME))
        categories.save(c.copy(kind = CategoryKind.INCOME))
        assertEquals(CategoryKind.INCOME, categories.observeCategories().first().first { it.id == c.id }.kind)
    }

    @Test
    fun savingAUsedCategoryWithTheSameKindIsAllowed() = runTest {
        val c = newCategory("Fake same kind")
        addBudget(c.id, 202611, false)
        addRule(c.id, isPrivate = true)
        assertNull(categories.kindChangeBlock(c.id, CategoryKind.EXPENSE))
        categories.save(c.copy(name = "Fake renamed"))
        assertEquals("Fake renamed", categories.observeCategories().first().first { it.id == c.id }.name)
    }

    private class TestSpaceProvider : SpaceProvider {
        val value = MutableStateFlow(Space.SHARED)
        override val current: StateFlow<Space> get() = value
    }
}
