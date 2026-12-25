package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.CategoryKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Making a member inactive, with repeating entries in either space. Made-up names. */
@RunWith(AndroidJUnit4::class)
class FamilyMemberUpdateTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private var role = FamilyRole.ADMIN
    private var mode = AppMode.PERSONAL
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private lateinit var db: AppDatabase
    private lateinit var family: RoomExpenseFamilyRepository
    private lateinit var asha: String
    private lateinit var kabir: String

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", role, mode)
        }
        family = RoomExpenseFamilyRepository(db, clock, VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db)))
        asha = family.addPerson("Asha")
        kabir = family.addPerson("Kabir")
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** A repeating entry in the given space with [people]; returns its member rows. */
    private suspend fun repeating(isPrivate: Boolean, vararg people: String): List<RecurringRuleMemberEntity> {
        val account = db.accountDao().getAll().first().id
        val group = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        val rule = db.insertRuleRows(listOf(account), group, isPrivate = isPrivate).rule
        val rows = people.map { RecurringRuleMemberEntity(ruleUid = rule.uid, personUid = it, isPrivate = isPrivate) }
        db.recurringDao().insertMembers(rows)
        return rows
    }

    private suspend fun active(uid: String) = family.observeAllPeople().first().single { it.uid == uid }.active

    private suspend fun removal(uid: String, isPrivate: Boolean) =
        db.entityVersionDao().latestApprovedForSpace("recurring_rule_member", uid, isPrivate)

    private suspend fun makeInactiveFrom(selected: Space) {
        val shared = repeating(isPrivate = false, asha, kabir)
        val private = repeating(isPrivate = true, asha, kabir)
        spaceState.value = selected

        family.deactivatePerson(asha)

        assertEquals(false, active(asha))
        assertTrue(db.recurringDao().getMembersForPerson(asha).isEmpty())
        assertEquals(2, db.recurringDao().getMembersForPerson(kabir).size)
        // Each removal is recorded in the space of its repeating entry, and only there.
        val sharedRow = shared.first { it.personUid == asha }.uid
        val privateRow = private.first { it.personUid == asha }.uid
        assertEquals(true, removal(sharedRow, isPrivate = false)?.deleted)
        assertEquals(null, removal(sharedRow, isPrivate = true))
        assertEquals(true, removal(privateRow, isPrivate = true)?.deleted)
        assertEquals(null, removal(privateRow, isPrivate = false))
    }

    @Test
    fun makingAMemberInactiveFromTheSharedViewTakesThemOffEveryRepeatingEntry() = runTest {
        makeInactiveFrom(Space.SHARED)
    }

    @Test
    fun makingAMemberInactiveInPrivateModeTakesThemOffEveryRepeatingEntry() = runTest {
        makeInactiveFrom(Space.PRIVATE)
    }

    @Test
    fun aMemberOnOneRepeatingEntryCanBeMadeInactive() = runTest {
        repeating(isPrivate = true, asha)
        family.deactivatePerson(asha)

        repeating(isPrivate = false, kabir)
        spaceState.value = Space.PRIVATE
        family.deactivatePerson(kabir)

        assertEquals(false, active(asha))
        assertEquals(false, active(kabir))
        assertTrue(db.recurringDao().getAllMembers().isEmpty())
    }

    @Test
    fun rulesForMemberCountsTheRepeatingEntriesOfTheSelectedSpace() = runTest {
        repeating(isPrivate = false, asha)
        repeating(isPrivate = true, asha, kabir)
        repeating(isPrivate = true, asha)
        val recurring = TestRepositories(db, clock).recurring(space)

        assertEquals(1, recurring.rulesForMember(asha))
        assertEquals(0, recurring.rulesForMember(kabir))
        spaceState.value = Space.PRIVATE
        assertEquals(2, recurring.rulesForMember(asha))
        assertEquals(1, recurring.rulesForMember(kabir))
    }

    @Test
    fun aRequestThatIsStillWaitingRemovesNothing() = runTest {
        repeating(isPrivate = false, asha)
        repeating(isPrivate = true, asha)
        val membersBefore = db.recurringDao().getAllMembers()
        mode = AppMode.SHARED
        role = FamilyRole.REVIEWER

        family.deactivatePerson(asha)

        assertEquals(true, active(asha))
        assertEquals(membersBefore, db.recurringDao().getAllMembers())
        assertTrue(db.entityVersionDao().getAll().none { it.entityType == "recurring_rule_member" })
    }
}
