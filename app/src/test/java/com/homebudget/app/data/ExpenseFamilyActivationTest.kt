package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.InactiveFamilyEntryException
import com.homebudget.app.data.repository.IntegrityException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.AmountMode

/** Adding, removing and re-activating family members and tags (made-up names only). */
@RunWith(AndroidJUnit4::class)
class ExpenseFamilyActivationTest {
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val family get() = repos.expenseFamily

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun addedMemberIsListed() = runTest {
        val uid = family.addPerson("Fake Person A")
        assertEquals(listOf(uid), family.observeActivePeople().first().map { it.uid })
    }

    @Test
    fun addingARemovedMembersNameSignalsTheInactiveMemberNotADuplicate() = runTest {
        val uid = family.addPerson("Fake Person A")
        family.deactivatePerson(uid)
        try {
            family.addPerson(" fake person a ")
            fail("expected the inactive-member signal")
        } catch (e: InactiveFamilyEntryException) {
            assertEquals(uid, e.uid)
        }
        assertTrue(family.observeActivePeople().first().isEmpty())
    }

    @Test
    fun activatingAMemberListsItAgainWithItsOldTagLinks() = runTest {
        val person = family.addPerson("Fake Person A")
        val tag = family.addTag("Fake Tag")
        family.setTagMember(tag, person, assigned = true)
        family.deactivatePerson(person)
        assertTrue(family.observeActivePeople().first().isEmpty())

        family.activatePerson(person)

        assertEquals(listOf(person), family.observeActivePeople().first().map { it.uid })
        assertTrue(family.observeTagLinks().first().any { it.tagUid == tag && it.personUid == person })
    }

    @Test
    fun trueDuplicateAmongActiveMembersIsRefused() = runTest {
        family.addPerson("Fake Person A")
        try {
            family.addPerson("FAKE person a")
            fail("expected a duplicate refusal")
        } catch (e: IntegrityException) {
            assertFalse(e is InactiveFamilyEntryException)
        }
        assertEquals(1, family.observeActivePeople().first().size)
    }

    @Test
    fun activatingAnActiveMemberIsANoOpAndAMissingOneIsRefused() = runTest {
        val uid = family.addPerson("Fake Person A")
        family.activatePerson(uid)
        assertEquals(1, db.entityVersionDao().latestApprovedForSpace("family_person", uid, false)?.version)
        try {
            family.activatePerson("missing")
            fail("expected not found")
        } catch (_: IntegrityException) {
        }
    }

    @Test
    fun activatingAMemberWritesAVersion() = runTest {
        val uid = family.addPerson("Fake Person A")
        family.deactivatePerson(uid)
        family.activatePerson(uid)
        val latest = db.entityVersionDao().latestApprovedForSpace("family_person", uid, false)
        assertNotNull(latest)
        assertEquals(3, latest?.version)
        assertTrue(family.observeAllPeople().first().single().active)
    }

    @Test
    fun tagsFollowTheSameRules() = runTest {
        val uid = family.addTag("Fake Tag")
        try {
            family.addTag("fake tag")
            fail("expected a duplicate refusal")
        } catch (e: IntegrityException) {
            assertFalse(e is InactiveFamilyEntryException)
        }
        family.deactivateTag(uid)
        try {
            family.addTag("Fake Tag")
            fail("expected the inactive-tag signal")
        } catch (e: InactiveFamilyEntryException) {
            assertEquals(uid, e.uid)
        }
        try {
            family.addTag("All")
            fail("All stays refused")
        } catch (e: IntegrityException) {
            assertFalse(e is InactiveFamilyEntryException)
        }

        family.activateTag(uid)
        family.activateTag(uid)

        assertEquals(listOf(uid), family.observeActiveTags().first().map { it.uid })
        assertEquals(3, db.entityVersionDao().latestApprovedForSpace("family_tag", uid, false)?.version)
    }

    @Test
    fun inactiveListsHoldAMemberAndATagOnlyWhileInactiveAndVersionsAreWritten() = runTest {
        val person = family.addPerson("Fake Person A")
        val tag = family.addTag("Fake Tag")
        assertTrue(family.observeInactivePeople().first().isEmpty())
        assertTrue(family.observeInactiveTags().first().isEmpty())

        family.deactivatePerson(person)
        family.deactivateTag(tag)

        assertEquals(listOf(person), family.observeInactivePeople().first().map { it.uid })
        assertEquals(listOf(tag), family.observeInactiveTags().first().map { it.uid })
        assertTrue(family.observeActivePeople().first().isEmpty())
        assertTrue(family.observeActiveTags().first().isEmpty())
        assertEquals(2, db.entityVersionDao().latestApprovedForSpace("family_person", person, false)?.version)
        assertEquals(2, db.entityVersionDao().latestApprovedForSpace("family_tag", tag, false)?.version)

        family.activatePerson(person)
        family.activateTag(tag)

        assertTrue(family.observeInactivePeople().first().isEmpty())
        assertTrue(family.observeInactiveTags().first().isEmpty())
        assertEquals(listOf(person), family.observeActivePeople().first().map { it.uid })
        assertEquals(listOf(tag), family.observeActiveTags().first().map { it.uid })
        assertEquals(3, db.entityVersionDao().latestApprovedForSpace("family_person", person, false)?.version)
        assertEquals(3, db.entityVersionDao().latestApprovedForSpace("family_tag", tag, false)?.version)
    }

    @Test
    fun makingAMemberInactiveKeepsPastSharesUnchanged() = runTest {
        val a = family.addPerson("Fake Person A")
        val b = family.addPerson("Fake Person B")
        family.saveTransactionShares(
            transactionUid = "past-transaction-uid",
            totalMinor = 10,
            personUids = setOf(a, b),
            privateSpace = false,
            month = 202611,
        )
        val before = family.transactionShares("past-transaction-uid", privateSpace = false)

        family.deactivatePerson(a)

        assertEquals(before, family.transactionShares("past-transaction-uid", privateSpace = false))
        assertEquals(listOf(b), family.observeActivePeople().first().map { it.uid })
    }

    /** A live repeating expense (made-up values) on the seeded account and group, with [people] on it. */
    private suspend fun ruleWithPeople(vararg people: String): Pair<RecurringRuleEntity, List<RecurringRuleMemberEntity>> {
        val account = db.accountDao().getAll().first()
        val category = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }
        val rule = RecurringRuleEntity(createdAt = 1, updatedAt = 1).let { it.copy(id = db.recurringDao().insert(it)) }
        db.recurringDao().insertVersion(
            RecurringRuleVersionEntity(
                ruleId = rule.id, effectiveFromCycle = 0, anchorCycle = 0, type = TransactionType.EXPENSE,
                amountMode = AmountMode.FIXED, amount = 5000, accountId = account.id, toAccountId = null,
                categoryId = category.id, isRefund = false, note = "", payee = "", frequency = Frequency.MONTHLY,
                interval = 1, startAt = 0, billOffsetDays = null, createdAt = 1,
            ),
        )
        val members = people.map { RecurringRuleMemberEntity(ruleUid = rule.uid, personUid = it) }
        db.recurringDao().insertMembers(members)
        return rule to members
    }

    @Test
    fun makingAMemberInactiveRemovesThemFromRulesWithHistoryAndReactivatingDoesNotAddBack() = runTest {
        val a = family.addPerson("Fake Person A")
        val b = family.addPerson("Fake Person B")
        val (rule, members) = ruleWithPeople(a, b)
        val (otherRule, _) = ruleWithPeople(a)
        family.saveTransactionShares("past-transaction-uid", 10, setOf(a, b), privateSpace = false, month = 202611)
        val pastShares = family.transactionShares("past-transaction-uid", privateSpace = false)

        family.deactivatePerson(a)

        assertEquals(listOf(b), db.recurringDao().getMembers(rule.uid).map { it.personUid })
        assertTrue(db.recurringDao().getMembers(otherRule.uid).isEmpty())
        assertTrue(db.recurringDao().getMembersForPerson(a).isEmpty())
        val removedUid = members.first { it.personUid == a }.uid
        val history = db.entityVersionDao().latestApprovedForSpace("recurring_rule_member", removedUid, false)
        assertNotNull(history)
        assertTrue(history!!.deleted)
        assertEquals(pastShares, family.transactionShares("past-transaction-uid", privateSpace = false))

        family.activatePerson(a)

        assertTrue(db.recurringDao().getMembersForPerson(a).isEmpty())
        assertEquals(listOf(b), db.recurringDao().getMembers(rule.uid).map { it.personUid })
    }

    @Test
    fun makingAMemberInactiveWhoIsOnNoRuleWritesNoRuleHistory() = runTest {
        val a = family.addPerson("Fake Person A")
        family.deactivatePerson(a)
        assertTrue(db.entityVersionDao().getAll().none { it.entityType == "recurring_rule_member" })
    }
}
