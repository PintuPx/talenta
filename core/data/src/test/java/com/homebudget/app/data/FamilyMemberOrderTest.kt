package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.HistoryFieldFormatter
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyReportFilter
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.finance.DateRange
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.MoneyFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * Member order: equal shares, Rearrange and tag totals. Made-up members Asha, Kabir and Riya, added (so numbered)
 * in that order; amounts are minor units.
 */
@RunWith(AndroidJUnit4::class)
class FamilyMemberOrderTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private var role = FamilyRole.ADMIN
    private var mode = AppMode.PERSONAL
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private lateinit var db: AppDatabase
    private lateinit var writer: VersionedWriter
    private lateinit var family: RoomExpenseFamilyRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var accounts: AccountRepository
    private var cash = 0L
    private var group = 0L
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)
    private val november = DateRange.month(YearMonth.of(2026, 11))

    private lateinit var asha: String
    private lateinit var kabir: String
    private lateinit var riya: String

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
        writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        family = RoomExpenseFamilyRepository(db, clock, writer)
        transactions = TransactionRepository(db, clock, writer, family, space)
        accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
        cash = db.accountDao().getAll().first().id
        group = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        asha = family.addPerson("Asha")
        kabir = family.addPerson("Kabir")
        riya = family.addPerson("Riya")
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun expense(amount: Long, accountId: Long = cash) = Transaction(
        type = TransactionType.EXPENSE, amount = amount, accountId = accountId, categoryId = group, occurredAt = nov18,
    )

    private suspend fun add(amount: Long, vararg people: String): Long =
        transactions.save(expense(amount), memberUids = people.toSet())

    private suspend fun saved(id: Long): Transaction = transactions.observeAll().first().first { it.id == id }

    private suspend fun shares(id: Long): Map<String, Long> =
        transactions.memberShares(id).associate { it.personUid to it.amount }

    private suspend fun order(): List<String> = family.observeAllPeople().first().map { it.uid }

    private suspend fun memberVersions() = db.entityVersionDao().getAll().count { it.entityType == "family_person" }

    private suspend fun shareVersions() = db.entityVersionDao().getAll().count { it.entityType == "transaction_member" }

    private suspend fun refusal(block: suspend () -> Unit): String {
        try {
            block()
        } catch (e: IntegrityException) {
            return e.message.orEmpty()
        }
        fail("expected IntegrityException")
        return ""
    }

    // ---- Shares ----

    @Test
    fun aReorderChangesNewEntriesAndLeavesSavedSharesAsTheyAre() = runTest {
        val first = add(10_000, asha, kabir, riya)
        assertEquals(mapOf(asha to 3_334L, kabir to 3_333L, riya to 3_333L), shares(first))
        val rowsBefore = db.familyAllocationDao().getAllTransactionMembersForBackup().sortedBy { it.uid }
        val versionsBefore = shareVersions()

        family.reorderPeople(listOf(riya, asha, kabir))

        assertEquals(rowsBefore, db.familyAllocationDao().getAllTransactionMembersForBackup().sortedBy { it.uid })
        assertEquals(versionsBefore, shareVersions())
        val second = add(10_000, asha, kabir, riya)
        assertEquals(mapOf(riya to 3_334L, asha to 3_333L, kabir to 3_333L), shares(second))
        val third = add(10_001, asha, kabir, riya)
        assertEquals(mapOf(riya to 3_334L, asha to 3_334L, kabir to 3_333L), shares(third))
    }

    @Test
    fun theExtraPaisaGoesToTheFirstOfTheSelectedMembers() = runTest {
        val before = add(10_001, kabir, riya)
        assertEquals(mapOf(kabir to 5_001L, riya to 5_000L), shares(before))

        family.reorderPeople(listOf(riya, asha, kabir))

        val after = add(10_001, kabir, riya)
        assertEquals(mapOf(riya to 5_001L, kabir to 5_000L), shares(after))
    }

    @Test
    fun anInactiveMemberOnAnEntryCountsAtTheirOwnPlace() = runTest {
        family.reorderPeople(listOf(riya, asha, kabir))
        val id = add(10_000, asha, kabir, riya)
        family.deactivatePerson(riya)

        transactions.save(saved(id).copy(amount = 20_000), memberUids = setOf(asha, kabir, riya))

        assertEquals(mapOf(riya to 6_667L, asha to 6_667L, kabir to 6_666L), shares(id))
    }

    @Test
    fun savingOnlyANewNoteWorksTheSharesOutInTheNewOrder() = runTest {
        val id = add(10_000, asha, kabir, riya)
        family.reorderPeople(listOf(riya, asha, kabir))

        transactions.save(saved(id).copy(note = "Fake note"), memberUids = setOf(asha, kabir, riya))

        assertEquals(mapOf(riya to 3_334L, asha to 3_333L, kabir to 3_333L), shares(id))
    }

    @Test
    fun anAmountThatDividesEvenlyIsTheSameInAnyOrder() = runTest {
        val expected = mapOf(asha to 3_000L, kabir to 3_000L, riya to 3_000L)
        val before = add(9_000, asha, kabir, riya)
        family.reorderPeople(listOf(riya, kabir, asha))
        val after = add(9_000, asha, kabir, riya)

        assertEquals(expected, shares(before))
        assertEquals(expected, shares(after))
    }

    @Test
    fun namesOutsideAToZFollowTheSameOrderInTheListAndTheShares() = runTest {
        val lower = family.addPerson("\u00E9lan")
        val upper = family.addPerson("\u00C9toile")
        assertEquals(listOf(asha, kabir, riya, lower, upper), order())

        val first = add(101, lower, upper)
        assertEquals(mapOf(lower to 51L, upper to 50L), shares(first))

        family.reorderPeople(listOf(upper, lower, asha, kabir, riya))

        assertEquals(listOf(upper, lower, asha, kabir, riya), order())
        val second = add(101, lower, upper)
        assertEquals(mapOf(upper to 51L, lower to 50L), shares(second))
    }

    // ---- Rearrange ----

    @Test
    fun aReorderWritesOneVersionForEachMemberWhoseNumberChanged() = runTest {
        var versions = memberVersions()

        family.reorderPeople(listOf(riya, asha, kabir)) // all three move
        assertEquals(versions + 3, memberVersions())
        assertEquals(listOf(riya, asha, kabir), order())
        assertEquals(listOf(0, 1, 2), db.familyAllocationDao().getPeople().map { it.sortOrder })

        versions = memberVersions()
        family.reorderPeople(listOf(riya, kabir, asha)) // two swap
        assertEquals(versions + 2, memberVersions())

        versions = memberVersions()
        family.reorderPeople(listOf(riya, kabir, asha)) // unchanged
        assertEquals(versions, memberVersions())
        assertEquals(0, shareVersions())
    }

    @Test
    fun aReorderShowsAsPositionInHistory() = runTest {
        family.reorderPeople(listOf(riya, asha, kabir))

        val versions = db.entityVersionDao().getAll()
            .filter { it.entityType == "family_person" && it.entityUid == riya }
            .sortedBy { it.version }
        val changes = HistoryFieldFormatter(MoneyFormatter("INR"), ZoneOffset.UTC).diff(
            "family_person",
            Json.parseToJsonElement(versions[1].snapshot).jsonObject,
            Json.parseToJsonElement(versions[0].snapshot).jsonObject,
        )

        assertEquals(listOf(HistoryChange("Position", "3", "1")), changes)
    }

    @Test
    fun aListThatDoesNotMatchTheMembersIsRefusedAndNothingIsWritten() = runTest {
        val versions = memberVersions()
        listOf(
            listOf(riya, asha), // missing
            listOf(riya, asha, kabir, "made-up-uid"), // extra
            listOf(riya, asha, asha), // repeated instead of Kabir
            listOf(riya, asha, "made-up-uid"), // unknown instead of Kabir
            listOf(riya, asha, kabir, kabir),
        ).forEach { list ->
            assertEquals(
                "The member list changed. Open Rearrange again.",
                refusal { family.reorderPeople(list) },
            )
        }
        assertEquals(listOf(asha, kabir, riya), order())
        assertEquals(versions, memberVersions())
    }

    @Test
    fun aMemberAddedAfterTheDraftWasMadeRefusesIt() = runTest {
        val draft = listOf(riya, asha, kabir)
        val added = family.addPerson("Meera")
        val versions = memberVersions()

        assertEquals("The member list changed. Open Rearrange again.", refusal { family.reorderPeople(draft) })

        assertEquals(listOf(asha, kabir, riya, added), order())
        assertEquals(versions, memberVersions())
    }

    @Test
    fun aMemberMadeInactiveMeanwhileDoesNotRefuseTheDraft() = runTest {
        family.deactivatePerson(kabir)

        family.reorderPeople(listOf(riya, asha, kabir))

        assertEquals(listOf(riya, asha, kabir), order())
    }

    @Test
    fun aMemberMadeInactiveAndActiveAgainKeepsTheirPlace() = runTest {
        family.reorderPeople(listOf(riya, asha, kabir))

        family.deactivatePerson(asha)
        assertEquals(listOf(riya, asha, kabir), order())
        assertEquals(listOf(riya, kabir), family.observeActivePeople().first().map { it.uid })
        family.activatePerson(asha)

        assertEquals(listOf(riya, asha, kabir), family.observeActivePeople().first().map { it.uid })
    }

    @Test
    fun aReorderInPrivateModeIsRecordedInTheSharedHistory() = runTest {
        spaceState.value = Space.PRIVATE

        family.reorderPeople(listOf(riya, asha, kabir))

        assertEquals(listOf(riya, asha, kabir), order())
        listOf(asha, kabir, riya).forEach { uid ->
            assertEquals(2, db.entityVersionDao().latestApprovedForSpace("family_person", uid, false)?.version)
        }
    }

    @Test
    fun aClosedMonthAllowsAReorderAndItsEntriesKeepTheirShares() = runTest {
        val id = add(10_000, asha, kabir, riya)
        RoomMonthLockRepository(db, clock, writer).close(YearMonth.of(2026, 11))
        val before = shares(id)

        family.reorderPeople(listOf(riya, asha, kabir))

        assertEquals(before, shares(id))
        refusal { transactions.save(saved(id).copy(note = "Fake note"), memberUids = setOf(asha, kabir, riya)) }
        assertEquals(before, shares(id))
    }

    // ---- Roles ----

    @Test
    fun inSharedModeTheAdminCanSaveAnOrder() = runTest {
        mode = AppMode.SHARED

        family.reorderPeople(listOf(riya, asha, kabir))

        assertEquals(listOf(riya, asha, kabir), order())
    }

    @Test
    fun inSharedModeOtherRolesAreRefusedAndNothingIsWritten() = runTest {
        mode = AppMode.SHARED
        val versions = db.entityVersionDao().getAll().size
        listOf(FamilyRole.REVIEWER, FamilyRole.READ_ONLY).forEach {
            role = it
            refusal { family.reorderPeople(listOf(riya, asha, kabir)) }
        }
        assertEquals(listOf(asha, kabir, riya), order())
        assertEquals(versions, db.entityVersionDao().getAll().size)
    }

    @Test
    fun inPersonalModeTheRoleDoesNotMatter() = runTest {
        role = FamilyRole.READ_ONLY

        family.reorderPeople(listOf(riya, asha, kabir))

        assertEquals(listOf(riya, asha, kabir), order())
    }

    // ---- Tag totals ----

    private suspend fun tagOf(name: String, vararg people: String): String {
        val tag = family.addTag(name)
        people.forEach { family.setTagMember(tag, it, true) }
        return tag
    }

    private suspend fun tagTotal(tag: String, privateSpace: Boolean = false): Long =
        family.observeReportAllocations(FamilyReportFilter.Tag(tag), privateSpace, november).first().sumOf { it.amount }

    @Test
    fun aTagTotalStaysTheSameWhenAMemberIsMadeInactive() = runTest {
        val fam = tagOf("Fam", asha, riya)
        val first = add(10_000, asha, kabir, riya) // 3334 + 3333 for Fam
        val second = add(5_001, kabir, riya) // Kabir 2501, Riya 2500
        assertEquals(mapOf(kabir to 2_501L, riya to 2_500L), shares(second))
        assertEquals(9_167L, tagTotal(fam))

        family.deactivatePerson(riya)
        assertEquals(9_167L, tagTotal(fam))

        family.activatePerson(riya)
        tagOf("Trip", riya) // another tag with the same person does not add to Fam
        family.deactivatePerson(riya)
        assertEquals(9_167L, tagTotal(fam))

        transactions.delete(first)
        assertEquals(2_500L, tagTotal(fam))
    }

    @Test
    fun aPrivateEntryCountsOnlyInThePrivateTagTotal() = runTest {
        val fam = tagOf("Fam", asha, riya)
        add(10_000, asha, kabir, riya)
        spaceState.value = Space.PRIVATE
        val wallet = accounts.save(Account(name = "Fake Wallet", type = AccountType.CASH))
        transactions.save(expense(901, wallet), memberUids = setOf(riya))

        assertEquals(901L, tagTotal(fam, privateSpace = true))
        assertEquals(6_667L, tagTotal(fam))
    }

    // ---- Inactive members on tags ----

    @Test
    fun anInactiveMemberCannotBeSwitchedOnOrOffATag() = runTest {
        val fam = family.addTag("Fam")
        val kids = family.addTag("Kids")
        family.setTagMember(fam, riya, true)
        family.deactivatePerson(riya)
        val link = db.familyAllocationDao().getTagMember(fam, riya)
        assertNotNull(link)

        assertEquals("Family member not found.", refusal { family.setTagMember(fam, riya, false) })
        assertEquals("Family member not found.", refusal { family.setTagMember(fam, riya, true) })
        assertEquals("Family member not found.", refusal { family.setTagMember(kids, riya, true) })

        assertEquals(link, db.familyAllocationDao().getTagMember(fam, riya))
        assertNull(db.familyAllocationDao().getTagMember(kids, riya))
    }
}
