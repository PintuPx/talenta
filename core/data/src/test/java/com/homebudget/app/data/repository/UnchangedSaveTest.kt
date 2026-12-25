package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.DefaultData
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.toDomain
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * After the upgrade the last History version of a record has none of the new fields. An unchanged save then writes
 * no version and a real change exactly one (B7.md 3.9); applying such an older version keeps what it doesn't say.
 * Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
class UnchangedSaveTest {

    private lateinit var f: V8Fixture
    private val v8TransactionKeys =
        arrayOf("paymentMethodUid", "purposeUid", "stockItemUid", "stockPicked", "packMilli", "packUnit")

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    /** Makes the only version of a record one written before [removedKeys] existed. */
    private suspend fun makeOld(entityType: String, uid: String, vararg removedKeys: String) {
        val snapshot = f.snapshotWithout(entityType, uid, *removedKeys)
        val existing = f.versions(entityType, uid)
        if (existing.isEmpty()) {
            f.plantVersion(entityType, uid, snapshot)
        } else {
            f.db.entityVersionDao().update(existing.single().copy(snapshot = snapshot))
        }
    }

    // ---- transaction with lines ----

    private suspend fun expenseWithLines(): Long {
        val cash = f.db.accountDao().getAll().first().id
        val vegetables = f.categoryId("Vegetables")
        return f.transactions.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 20_000, accountId = cash, payee = "Fake Shop",
                occurredAt = LocalDateTime.of(2026, 11, 10, 9, 30),
                lines = listOf(
                    ExpenseLine(item = "Fake apples", categoryId = vegetables, amount = 12_000),
                    ExpenseLine(item = "Fake beans", categoryId = vegetables, amount = 8_000),
                ),
            ),
        )
    }

    private suspend fun uidOfTransaction(id: Long) = f.db.transactionDao().getById(id)!!.uid

    @Test
    fun anExpenseWithLinesSavedUnchangedWritesNoVersionAndAChangedLineAmountOne() = runTest {
        val id = expenseWithLines()
        val uid = uidOfTransaction(id)
        makeOld("transaction", uid, *v8TransactionKeys)

        f.transactions.save(f.transactions.get(id)!!)
        assertEquals(1, f.versions("transaction", uid).size)

        val saved = f.transactions.get(id)!!
        val changed = saved.lines.map { it.copy(amount = if (it.item == "Fake apples") 11_000 else 9_000) }
        f.transactions.save(saved.copy(lines = changed))
        assertEquals(2, f.versions("transaction", uid).size)
    }

    @Test
    fun aLineWrittenBeforeTheSaveIsStillRecorded() = runTest {
        val id = expenseWithLines()
        val uid = uidOfTransaction(id)
        makeOld("transaction", uid, *v8TransactionKeys)
        val line = f.db.expenseLineDao().getForTransaction(id).first()
        f.db.expenseLineDao().updateAll(listOf(line.copy(item = "Fake pears")))
        val row = f.db.transactionDao().getById(id)!!

        f.writer.apply(
            f.writer.change("transaction", uid, false, "EDIT", row) { f.db.transactionDao().update(row) },
        ).requireAccepted()

        assertEquals(2, f.versions("transaction", uid).size)
    }

    @Test
    fun aMembersUnchangedSaveOfAnOldExpenseAsksNothing() = runTest {
        val id = expenseWithLines()
        val uid = uidOfTransaction(id)
        makeOld("transaction", uid, *v8TransactionKeys)
        val saved = f.transactions.get(id)!!

        f.asMember()
        f.transactions.save(saved)

        assertEquals(listOf("APPROVED"), f.versions("transaction", uid).map { it.status })
    }

    // ---- categories ----

    private suspend fun category(name: String) = f.db.categoryDao().getAll().single { it.name == name }

    @Test
    fun aCategorySavedUnchangedWritesNoVersionAndARealChangeOne() = runTest {
        val stored = category("Vegetables")
        makeOld("category", stored.uid, "trackStock")

        f.categories.save(stored.toDomain())
        assertEquals(1, f.versions("category", stored.uid).size)

        f.categories.save(stored.toDomain().copy(colorArgb = 0xFF112233))
        assertEquals(2, f.versions("category", stored.uid).size)
    }

    @Test
    fun groceriesSavedUnchangedWritesNoVersionAndTurningTrackStockOffOne() = runTest {
        val stored = category(DefaultData.GROCERIES)
        assertEquals(true, stored.trackStock)
        makeOld("category", stored.uid, "trackStock")

        f.categories.save(stored.toDomain())
        assertEquals(1, f.versions("category", stored.uid).size)

        f.categories.save(stored.toDomain().copy(trackStock = false))
        assertEquals(2, f.versions("category", stored.uid).size)
        assertEquals(false, category(DefaultData.GROCERIES).trackStock)
    }

    // ---- repeating rule ----

    @Test
    fun aRuleVersionSavedUnchangedWritesNoVersionAndARealChangeOne() = runTest {
        val ruleId = f.recurring.saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 1_000, accountId = f.db.accountDao().getAll().first().id,
                categoryId = f.categoryId("Vegetables"), frequency = Frequency.MONTHLY,
                firstDue = LocalDateTime.of(2026, 12, 5, 10, 0),
            ),
        )
        val stored = f.db.recurringDao().getVersions(ruleId).single()
        makeOld(RepeatingHistoryTypes.VERSION, stored.uid, "cardPaymentType", "reminderDays")

        f.writer.apply(
            f.writer.change(RepeatingHistoryTypes.VERSION, stored.uid, false, "EDIT", stored) {
                f.db.recurringDao().updateVersion(stored)
            },
        ).requireAccepted()
        assertEquals(1, f.versions(RepeatingHistoryTypes.VERSION).size)

        f.recurring.editRule(ruleId, RuleEdit(reminderDays = Change(3)), LocalDate.of(2026, 11, 20))
        assertEquals(2, f.versions(RepeatingHistoryTypes.VERSION).size)
    }

    // ---- family member ----

    private suspend fun thirdMember(): FamilyPersonEntity {
        val person = FamilyPersonEntity(
            name = "Fake Person D", active = true, createdAt = 1, updatedAt = 1, sortOrder = 3,
        )
        f.db.familyAllocationDao().insertPerson(person)
        return f.db.familyAllocationDao().getPerson(person.uid)!!
    }

    private suspend fun savePerson(person: FamilyPersonEntity) {
        f.writer.apply(
            f.writer.change("family_person", person.uid, false, "EDIT", person) {
                f.db.familyAllocationDao().updatePerson(person)
            },
        ).requireAccepted()
    }

    @Test
    fun aMemberSavedUnchangedWritesNoVersionAndDeactivatingOne() = runTest {
        val person = thirdMember()
        makeOld("family_person", person.uid, "sortOrder")

        savePerson(person)
        assertEquals(1, f.versions("family_person", person.uid).size)

        f.family.deactivatePerson(person.uid)
        assertEquals(2, f.versions("family_person", person.uid).size)
    }

    @Test
    fun movingAMemberWritesOneVersion() = runTest {
        val person = thirdMember()
        makeOld("family_person", person.uid, "sortOrder")

        savePerson(person.copy(sortOrder = 1))

        assertEquals(2, f.versions("family_person", person.uid).size)
    }

    // ---- applying an older version ----

    private suspend fun approveGroceries(change: (String) -> String): Boolean? {
        val stored = category(DefaultData.GROCERIES)
        val request = change(f.codec.current("category", stored.uid)!!)
        f.plantVersion("category", stored.uid, request, status = "PENDING")

        f.review.approve("category:${stored.uid}", emptyMap())

        val after = category(DefaultData.GROCERIES)
        assertEquals("Fake Food", after.iconKey)
        return after.trackStock
    }

    /** The request changes the icon, so the approval has something to apply; [trackStock] null removes the key. */
    private fun oldRequest(snapshot: String, trackStock: String?): String {
        val withIcon = snapshot.replace(Regex("\"iconKey\":\"[^\"]*\""), "\"iconKey\":\"Fake Food\"")
        return if (trackStock == null) {
            withIcon.replace(",\"trackStock\":true", "")
        } else {
            withIcon.replace("\"trackStock\":true", "\"trackStock\":$trackStock")
        }
    }

    @Test
    fun applyingAGroceriesVersionWithoutTrackStockKeepsItOn() = runTest {
        assertEquals(true, approveGroceries { oldRequest(it, null) })
    }

    @Test
    fun applyingAGroceriesVersionWithANullTrackStockClearsIt() = runTest {
        assertEquals(null, approveGroceries { oldRequest(it, "null") })
    }

    @Test
    fun applyingAGroceriesVersionWithTrackStockOffTurnsItOff() = runTest {
        assertEquals(false, approveGroceries { oldRequest(it, "false") })
    }

    @Test
    fun applyingAMemberVersionWithoutAnOrderNumberKeepsThePlace() = runTest {
        val person = thirdMember()
        val request = f.snapshotWithout("family_person", person.uid, "sortOrder")
            .replace("Fake Person D", "Fake Person E")
        f.plantVersion("family_person", person.uid, request, status = "PENDING")

        f.review.approve("family_person:${person.uid}", emptyMap())

        val after = f.db.familyAllocationDao().getPerson(person.uid)!!
        assertEquals("Fake Person E", after.name)
        assertEquals(3, after.sortOrder)
    }
}
