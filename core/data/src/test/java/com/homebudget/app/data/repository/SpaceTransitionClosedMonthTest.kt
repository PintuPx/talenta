package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.BudgetEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.PurposeEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.YearMonth

/** Making the shared space private and closed months. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class SpaceTransitionClosedMonthTest {

    private lateinit var f: V8Fixture
    private lateinit var transitions: SpaceTransitionRepository
    private val october = YearMonth.of(2026, 10)
    private val inOctober = FloatingTime.toStored(LocalDateTime.of(2026, 10, 5, 9, 0))
    private val refusal = "Nothing was moved because October 2026 is closed. Reopen the month and try again."

    @Before
    fun setUp() {
        f = V8Fixture()
        transitions = SpaceTransitionRepository(f.db, f.writer)
    }

    @After
    fun tearDown() = f.close()

    private suspend fun cash() = f.db.accountDao().getAll().first().id

    private suspend fun purpose(name: String, isPrivate: Boolean) =
        f.db.purposeDao().insert(PurposeEntity(name = name, isPrivate = isPrivate, createdAt = 1, updatedAt = 1))

    private suspend fun entry(isPrivate: Boolean, inClosedMonth: Boolean, purposeId: Long? = null): Long {
        val dao = f.db.transactionDao()
        val id = f.expenseRow(cash(), isPrivate = isPrivate)
        val row = dao.getById(id)!!
        dao.update(row.copy(occurredAt = if (inClosedMonth) inOctober else row.occurredAt, purposeId = purposeId))
        return id
    }

    private suspend fun everything(): List<Any> = listOf(
        f.db.accountDao().getAll(),
        f.db.transactionDao().getAll(),
        f.db.expenseLineDao().getAll(),
        f.db.billDao().getAll(),
        f.db.billDao().getAllItems(),
        f.db.budgetDao().getAll(),
        f.db.purposeDao().getAll(),
        f.db.paymentMethodDao().getAll(),
        f.db.stockDao().getAllItems(),
        f.db.entityVersionDao().getAll(),
    )

    private suspend fun expectRefused(message: String) {
        val before = everything()
        try {
            transitions.makeExistingSharedRowsPrivate()
            fail("expected an IntegrityException")
        } catch (e: IntegrityException) {
            assertEquals(message, e.message)
        }
        assertEquals(before, everything())
    }

    @Test
    fun aSharedEntryInAClosedMonthRefusesTheWholeMove() = runTest {
        purpose("Fake Trip", isPrivate = true)
        val shared = purpose("fake trip", isPrivate = false)
        entry(isPrivate = false, inClosedMonth = true, purposeId = shared)
        entry(isPrivate = false, inClosedMonth = false)
        f.method("Fake Method", cash() to false)
        f.monthLocks.close(october)

        expectRefused(refusal)
    }

    @Test
    fun aSharedBillOrBudgetInAClosedMonthRefusesTheWholeMove() = runTest {
        val bill = f.draftBillRow(cash())
        f.db.billDao().update(f.db.billDao().getAll().single { it.id == bill }.copy(billDate = inOctober))
        f.db.budgetDao().insert(BudgetEntity(month = 202609, categoryId = null, limitAmount = 5_000))
        f.monthLocks.close(october)
        f.monthLocks.close(YearMonth.of(2026, 9))

        expectRefused(
            "Nothing was moved because September 2026, October 2026 are closed. Reopen the months and try again.",
        )
    }

    @Test
    fun aPrivateEntryTheMergeWouldChangeInAClosedMonthRefusesTheWholeMove() = runTest {
        purpose("Fake Trip", isPrivate = true)
        val shared = purpose("fake trip", isPrivate = false)
        entry(isPrivate = true, inClosedMonth = true, purposeId = shared)
        f.monthLocks.close(october)

        expectRefused(refusal)
    }

    @Test
    fun aClosedMonthWhoseDataIsNotTouchedDoesNotBlock() = runTest {
        val untouched = entry(isPrivate = true, inClosedMonth = true)
        val moving = entry(isPrivate = false, inClosedMonth = false)
        f.monthLocks.close(october)
        val before = f.db.transactionDao().getById(untouched)

        transitions.makeExistingSharedRowsPrivate()

        assertTrue(f.db.transactionDao().getById(moving)!!.isPrivate)
        assertEquals(before, f.db.transactionDao().getById(untouched))
    }

    @Test
    fun privateEntriesAndBillsTheMergeChangesGetAPrivateVersion() = runTest {
        val own = purpose("Fake Trip", isPrivate = true)
        val shared = purpose("fake trip", isPrivate = false)
        val id = entry(isPrivate = true, inClosedMonth = false, purposeId = shared)
        val bill = f.draftBillRow(cash(), isPrivate = true)
        f.db.billDao().insertItem(
            BillItemEntity(
                billId = bill, position = 0, description = "Fake pen", amount = 100,
                categoryId = f.categoryId("Vegetables"), included = true,
            ),
        )
        f.db.billDao().update(f.db.billDao().getAll().single().copy(purposeId = shared))

        transitions.makeExistingSharedRowsPrivate()

        val row = f.db.transactionDao().getById(id)!!
        assertEquals(own, row.purposeId)
        assertEquals(listOf("EDIT" to true), f.versions("transaction", row.uid).map { it.kind to it.isPrivate })
        val billRow = f.db.billDao().getAll().single()
        assertEquals(own, billRow.purposeId)
        assertEquals(listOf("EDIT" to true), f.versions("bill", billRow.uid).map { it.kind to it.isPrivate })
    }
}
