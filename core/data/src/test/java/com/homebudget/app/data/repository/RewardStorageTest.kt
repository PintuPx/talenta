package com.homebudget.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.RewardProgramEntity
import com.homebudget.app.data.db.VoucherEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.money.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Vouchers, reward programs and the expiry date of gift and reloadable cards. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class RewardStorageTest {

    private lateinit var f: V8Fixture
    private lateinit var vouchers: VoucherRepository
    private lateinit var programs: RewardProgramRepository

    /** The fixture's clock. */
    private val today = LocalDate.of(2026, 11, 20)
    private val expiry = LocalDate.of(2027, 1, 31)

    @Before
    fun setUp() {
        f = V8Fixture()
        vouchers = VoucherRepository(f.db, f.clock, f.writer, f.space)
        programs = RewardProgramRepository(f.db, f.clock, f.writer, f.space)
    }

    @After
    fun tearDown() = f.close()

    private suspend fun expectRefusal(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected a refusal")
        } catch (expected: IntegrityException) {
            // Nothing else to check: each caller checks that nothing changed.
        }
    }

    private suspend fun storedVoucher() = f.db.voucherDao().getAll().single()
    private suspend fun storedProgram() = f.db.rewardProgramDao().getAll().single()

    @Test
    fun voucherRulesAreRefusedAndWriteNothing() = runTest {
        val good = Voucher(name = "Fake Voucher")
        listOf(
            good.copy(name = " "),
            good.copy(name = "n".repeat(101)),
            good.copy(merchant = "m".repeat(101)),
            good.copy(note = "o".repeat(501)),
            good.copy(valueMinor = 0),
            good.copy(valueMinor = Money.MAX_AMOUNT + 1),
            good.copy(validFrom = expiry.plusDays(1), expiresOn = expiry),
            good.copy(state = VoucherState.USED),
            good.copy(state = VoucherState.USED, usedOn = today.plusDays(1)),
        ).forEach { expectRefusal { vouchers.save(it) } }
        assertTrue(f.db.voucherDao().getAll().isEmpty())
        assertTrue(f.versions("voucher").isEmpty())

        vouchers.save(
            good.copy(
                name = "n".repeat(100), merchant = "m".repeat(100), note = "o".repeat(500),
                valueMinor = Money.MAX_AMOUNT, state = VoucherState.USED, usedOn = today,
            ),
        )
        assertEquals(VoucherState.USED, storedVoucher().state)
    }

    @Test
    fun aUsedVoucherStaysUsedInTheArchiveAndGoingBackClearsTheDate() = runTest {
        val id = vouchers.save(Voucher(name = "Fake Voucher", state = VoucherState.USED, usedOn = today))

        vouchers.setArchived(id, true)
        vouchers.setArchived(id, false)
        assertEquals(VoucherState.USED, vouchers.get(id)!!.state)
        assertEquals(today, vouchers.get(id)!!.usedOn)

        vouchers.save(vouchers.get(id)!!.copy(state = VoucherState.ACTIVE))
        assertNull(vouchers.get(id)!!.usedOn)
    }

    @Test
    fun pointsLimitsAndClearingThePointsClearsTheirDate() = runTest {
        expectRefusal { programs.save(RewardProgram(name = "Fake Points", points = 1_000_000_001)) }
        expectRefusal { programs.save(RewardProgram(name = "Fake Points", points = -1)) }
        assertTrue(f.db.rewardProgramDao().getAll().isEmpty())

        val id = programs.save(RewardProgram(name = "Fake Points", points = 1_000_000_000, pointsAsOf = today))
        programs.save(programs.get(id)!!.copy(points = null))

        assertNull(programs.get(id)!!.points)
        assertNull(programs.get(id)!!.pointsAsOf)
        programs.setActive(id, false)
        assertEquals(false, storedProgram().active)
    }

    @Test
    fun onlyGiftAndReloadableCardsKeepAnExpiryDate() = runTest {
        val id = f.account("Fake Gift", AccountType.GIFT_CARD)
        f.accounts.save(f.domainAccount(id).copy(expiresOn = expiry))
        assertEquals(expiry, f.domainAccount(id).expiresOn)

        f.accounts.save(f.domainAccount(id).copy(type = AccountType.RELOADABLE_CARD))
        assertEquals(expiry, f.domainAccount(id).expiresOn)

        f.accounts.save(f.domainAccount(id).copy(type = AccountType.CASH))
        assertNull(f.domainAccount(id).expiresOn)
    }

    @Test
    fun anApprovedRequestIsAppliedAndARefusedOneWritesNothing() = runTest {
        f.asMember()
        assertEquals(0L, vouchers.save(Voucher(name = "Fake Voucher")))
        assertEquals(0L, programs.save(RewardProgram(name = "Fake Points", points = 5, pointsAsOf = today)))
        assertTrue(f.db.voucherDao().getAll().isEmpty())
        f.asAdmin()
        val requests = f.review.observePending().first()
        f.review.reject(requests.single { it.entityType == "reward_program" }.entryId, null)
        f.review.approve(requests.single { it.entityType == "voucher" }.entryId, emptyMap())
        assertEquals("Fake Voucher", storedVoucher().name)
        assertTrue(f.db.rewardProgramDao().getAll().isEmpty())

        f.asMember()
        vouchers.save(vouchers.get(storedVoucher().id)!!.copy(state = VoucherState.USED, usedOn = today))
        assertEquals(VoucherState.ACTIVE, storedVoucher().state)
        f.asAdmin()
        f.review.approve("voucher:${storedVoucher().uid}", emptyMap())
        assertEquals(VoucherState.USED, storedVoucher().state)
    }

    @Test
    fun anApprovedTypeChangeClearsTheExpiryDate() = runTest {
        val id = f.account("Fake Gift", AccountType.GIFT_CARD)
        f.accounts.save(f.domainAccount(id).copy(expiresOn = expiry))
        f.asMember()
        f.accounts.save(f.domainAccount(id).copy(type = AccountType.CASH))
        f.asAdmin()

        f.review.approve("account:${f.storedAccount(id).uid}", emptyMap())

        assertEquals(AccountType.CASH, f.storedAccount(id).type)
        assertNull(f.storedAccount(id).expiresOn)
    }

    @Test
    fun aRequestFromBeforeTheExpiryDateKeepsTheStoredDate() = runTest {
        val id = f.account("Fake Gift", AccountType.GIFT_CARD)
        f.db.accountDao().update(f.storedAccount(id).copy(expiresOn = 1_800_000_000))
        val uid = f.storedAccount(id).uid
        f.plantVersion("account", uid, f.snapshotWithout("account", uid, "expiresOn"), status = "PENDING")

        f.review.approve("account:$uid", emptyMap())

        assertEquals(1_800_000_000L, f.storedAccount(id).expiresOn)
    }

    @Test
    fun historyNamesTheNewFields() = runTest {
        val history = RoomHistoryRepository(f.db, f.space)
        suspend fun fields(type: String, uid: String) =
            history.observeEntity(type, uid).first()!!.versions.flatMap { it.changes }.map { it.field }.toSet()

        val voucher = vouchers.save(Voucher(name = "Fake Voucher", valueMinor = 500, expiresOn = expiry))
        vouchers.save(vouchers.get(voucher)!!.copy(state = VoucherState.USED, usedOn = today, merchant = "Fake Shop"))
        assertTrue(fields("voucher", storedVoucher().uid).containsAll(listOf("Status", "Used on", "Expiry date", "Value", "Shop")))

        programs.save(RewardProgram(name = "Fake Points", points = 5, pointsAsOf = today))
        assertTrue(fields("reward_program", storedProgram().uid).containsAll(listOf("Points", "Points as of")))

        val account = f.account("Fake Gift", AccountType.GIFT_CARD)
        f.accounts.save(f.domainAccount(account).copy(expiresOn = expiry))
        assertTrue("Expiry date" in fields("account", f.storedAccount(account).uid))
    }

    @Test
    fun makingSharedDataPrivateMovesRecordsWithoutMergingThem() = runTest {
        vouchers.save(Voucher(name = "Fake Voucher"))
        programs.save(RewardProgram(name = "Fake Points"))
        f.asAdmin(Space.PRIVATE)
        vouchers.save(Voucher(name = "Fake Voucher"))
        programs.save(RewardProgram(name = "Fake Points"))

        SpaceTransitionRepository(f.db, f.writer).makeExistingSharedRowsPrivate()

        assertEquals(listOf(true, true), f.db.voucherDao().getAll().map { it.isPrivate })
        assertEquals(listOf(true, true), f.db.rewardProgramDao().getAll().map { it.isPrivate })
    }

    // ---- approval keeps what a later change set ----

    /** A member's record, added through approval, so the first stored version is the one approval wrote. */
    private suspend fun approvedVoucher(): Long {
        f.asMember()
        vouchers.save(Voucher(name = "Fake Voucher"))
        f.asAdmin()
        f.review.approve(f.review.observePending().first().single().entryId, emptyMap())
        return storedVoucher().id
    }

    @Test
    fun approvingAnOlderRenameKeepsALaterArchiveAndNote() = runTest {
        val id = approvedVoucher()
        f.asMember()
        vouchers.save(vouchers.get(id)!!.copy(name = "Fake Renamed"))
        f.asAdmin()
        vouchers.save(vouchers.get(id)!!.copy(merchant = "Fake Shop", note = "Fake note"))
        vouchers.setArchived(id, true)

        f.review.approve("voucher:${storedVoucher().uid}", emptyMap())

        val stored = storedVoucher()
        assertEquals("Fake Renamed", stored.name)
        assertEquals("Fake Shop", stored.merchant)
        assertEquals("Fake note", stored.note)
        assertTrue(stored.archived)
    }

    @Test
    fun approvingAnOlderRenameKeepsAProgramInactive() = runTest {
        f.asMember()
        programs.save(RewardProgram(name = "Fake Points"))
        f.asAdmin()
        f.review.approve(f.review.observePending().first().single().entryId, emptyMap())
        val id = storedProgram().id
        f.asMember()
        programs.save(programs.get(id)!!.copy(name = "Fake Renamed"))
        f.asAdmin()
        programs.save(programs.get(id)!!.copy(note = "Fake note"))
        programs.setActive(id, false)

        f.review.approve("reward_program:${storedProgram().uid}", emptyMap())

        val stored = storedProgram()
        assertEquals("Fake Renamed", stored.name)
        assertEquals("Fake note", stored.note)
        assertEquals(false, stored.active)
    }

    @Test
    fun twoRequestsForDifferentFieldsOfAnApprovedVoucherDoNotConflict() = runTest {
        val id = approvedVoucher()
        f.asMember()
        vouchers.save(vouchers.get(id)!!.copy(name = "Fake Renamed"))
        vouchers.save(vouchers.get(id)!!.copy(merchant = "Fake Shop"))
        f.asAdmin()
        val fields = f.review.observePending().first().flatMap { it.changes }.map { it.field }
        assertTrue(fields.toString(), "Shop" in fields)

        f.review.approve("voucher:${storedVoucher().uid}", emptyMap())

        assertEquals("Fake Renamed", storedVoucher().name)
        assertEquals("Fake Shop", storedVoucher().merchant)
    }

    // ---- what approval refuses ----

    /** A member's waiting request: the stored record with [values] replaced. */
    private suspend fun request(type: String, uid: String, vararg values: Pair<String, JsonElement>) {
        val stored = Json.parseToJsonElement(f.codec.current(type, uid)!!).jsonObject
        f.plantVersion(type, uid, JsonObject(stored + values).toString(), status = "PENDING")
    }

    private suspend fun insertedVoucher(usedOn: LocalDate? = null): VoucherEntity {
        val entity = VoucherEntity(
            name = "Fake Voucher", state = if (usedOn == null) VoucherState.ACTIVE else VoucherState.USED,
            usedOn = usedOn?.toStoredDay(), createdAt = 1, updatedAt = 1,
        )
        return entity.copy(id = f.db.voucherDao().insert(entity))
    }

    private suspend fun insertedProgram(points: Long? = null, pointsAsOf: LocalDate? = null): RewardProgramEntity {
        val entity = RewardProgramEntity(
            name = "Fake Points", points = points, pointsAsOf = pointsAsOf?.toStoredDay(), createdAt = 1, updatedAt = 1,
        )
        return entity.copy(id = f.db.rewardProgramDao().insert(entity))
    }

    @Test
    fun approvalRefusesBadValuesAndChangesNothing() = runTest {
        val zeroValue = insertedVoucher()
        val usedLater = insertedVoucher()
        val negativePoints = insertedProgram()
        val undatedPoints = insertedProgram()
        val datedLater = insertedProgram()
        val vouchersBefore = f.db.voucherDao().getAll()
        val programsBefore = f.db.rewardProgramDao().getAll()
        val later = JsonPrimitive(today.plusDays(1).toStoredDay())
        request("voucher", zeroValue.uid, "valueMinor" to JsonPrimitive(0))
        request("voucher", usedLater.uid, "state" to JsonPrimitive("USED"), "usedOn" to later)
        request(
            "reward_program", negativePoints.uid,
            "points" to JsonPrimitive(-1), "pointsAsOf" to JsonPrimitive(today.toStoredDay()),
        )
        request("reward_program", undatedPoints.uid, "points" to JsonPrimitive(5))
        request("reward_program", datedLater.uid, "points" to JsonPrimitive(5), "pointsAsOf" to later)

        listOf(zeroValue, usedLater).forEach {
            expectRefusal { f.review.approve("voucher:${it.uid}", emptyMap()) }
        }
        listOf(negativePoints, undatedPoints, datedLater).forEach {
            expectRefusal { f.review.approve("reward_program:${it.uid}", emptyMap()) }
        }

        assertEquals(vouchersBefore, f.db.voucherDao().getAll())
        assertEquals(programsBefore, f.db.rewardProgramDao().getAll())
    }

    @Test
    fun anExpiryNumberThatIsNoDateIsRefusedAtApproval() = runTest {
        val id = f.account("Fake Gift", AccountType.GIFT_CARD)
        val uid = f.storedAccount(id).uid
        request("account", uid, "expiresOn" to JsonPrimitive(Long.MAX_VALUE))

        expectRefusal { f.review.approve("account:$uid", emptyMap()) }

        assertNull(f.storedAccount(id).expiresOn)
    }

    @Test
    fun anUnchangedLaterDateDoesNotStopAnotherChange() = runTest {
        // As restored from a file: a restore doesn't compare with the clock.
        val voucher = insertedVoucher(usedOn = today.plusDays(10))
        val program = insertedProgram(points = 5, pointsAsOf = today.plusDays(10))
        f.asMember()
        vouchers.setArchived(voucher.id, true)
        programs.setActive(program.id, false)
        f.asAdmin()

        f.review.approve("voucher:${voucher.uid}", emptyMap())
        f.review.approve("reward_program:${program.uid}", emptyMap())

        assertTrue(storedVoucher().archived)
        assertEquals(false, storedProgram().active)
    }

    @Test
    fun anOldTypeChangeWithoutTheExpiryKeyClearsTheDateAndStillRestores() = runTest {
        val id = f.account("Fake Gift", AccountType.GIFT_CARD)
        f.db.accountDao().update(f.storedAccount(id).copy(expiresOn = expiry.toStoredDay()))
        val uid = f.storedAccount(id).uid
        val old = Json.parseToJsonElement(f.snapshotWithout("account", uid, "expiresOn")).jsonObject
        f.plantVersion(
            "account", uid, JsonObject(old + ("type" to JsonPrimitive("CASH"))).toString(), status = "PENDING",
        )

        f.review.approve("account:$uid", emptyMap())

        assertNull(f.storedAccount(id).expiresOn)
        f.exportAndRestore()
        assertNull(f.db.accountDao().getAll().single { it.uid == uid }.expiresOn)
    }

    // ---- repository rules ----

    @Test
    fun aVoucherValueFollowsTheCurrencyDecimals() = runTest {
        val yen = object : CurrencyProvider {
            override val currencyCode: Flow<String> = flowOf("JPY")
        }
        val inYen = VoucherRepository(f.db, f.clock, f.writer, f.space, yen)

        expectRefusal { inYen.save(Voucher(name = "Fake Voucher", valueMinor = 100_050)) }
        assertTrue(f.db.voucherDao().getAll().isEmpty())

        inYen.save(Voucher(name = "Fake Voucher", valueMinor = 100_000))
        assertEquals(100_000L, storedVoucher().valueMinor)
    }

    @Test
    fun pointsNeedADateThatIsNotLaterThanToday() = runTest {
        expectRefusal { programs.save(RewardProgram(name = "Fake Points", points = 5)) }
        expectRefusal { programs.save(RewardProgram(name = "Fake Points", points = 5, pointsAsOf = today.plusDays(1))) }
        assertTrue(f.db.rewardProgramDao().getAll().isEmpty())

        programs.save(RewardProgram(name = "Fake Points", points = 5, pointsAsOf = today))
        assertEquals(today.toStoredDay(), storedProgram().pointsAsOf)
    }

    // ---- spaces and roles ----

    @Test
    fun makingPrivateLeavesASharedTombstoneAndAPrivateVersion() = runTest {
        vouchers.save(Voucher(name = "Fake Voucher"))
        programs.save(RewardProgram(name = "Fake Points"))

        SpaceTransitionRepository(f.db, f.writer).makeExistingSharedRowsPrivate()

        for (type in listOf("voucher", "reward_program")) {
            val moved = f.versions(type).filter { it.kind == "MAKE_PRIVATE" }
            assertTrue(type, moved.any { !it.isPrivate && it.deleted })
            assertTrue(type, moved.any { it.isPrivate && !it.deleted })
        }
    }

    @Test
    fun privateRecordsAreNotSeenOrChangedFromTheSharedSpace() = runTest {
        f.asAdmin(Space.PRIVATE)
        val voucherId = vouchers.save(Voucher(name = "Fake Voucher"))
        val programId = programs.save(RewardProgram(name = "Fake Points"))
        val voucher = vouchers.get(voucherId)!!
        val program = programs.get(programId)!!
        val voucherUid = storedVoucher().uid
        val programUid = storedProgram().uid
        f.asAdmin()

        assertTrue(vouchers.observeVouchers().first().isEmpty())
        assertTrue(programs.observePrograms().first().isEmpty())
        assertNull(vouchers.get(voucherId))
        assertNull(programs.get(programId))
        expectRefusal { vouchers.save(voucher.copy(name = "Fake Renamed")) }
        expectRefusal { vouchers.setArchived(voucherId, true) }
        expectRefusal { programs.save(program.copy(name = "Fake Renamed")) }
        expectRefusal { programs.setActive(programId, false) }
        val history = RoomHistoryRepository(f.db, f.space)
        assertNull(history.observeEntity("voucher", voucherUid).first())
        assertNull(history.observeEntity("reward_program", programUid).first())
        assertEquals("Fake Voucher", storedVoucher().name)
        assertEquals("Fake Points", storedProgram().name)
    }

    @Test
    fun aReadOnlyMemberIsRefused() = runTest {
        val voucher = insertedVoucher()
        val program = insertedProgram()
        val readOnly = VersionedWriter(
            f.db, f.clock,
            object : IdentityProvider {
                override suspend fun current() =
                    WriteIdentity("reader-1", "reader-1", FamilyRole.READ_ONLY, AppMode.SHARED)
            },
            f.space, f.codec,
        )
        val voucherReader = VoucherRepository(f.db, f.clock, readOnly, f.space)
        val programReader = RewardProgramRepository(f.db, f.clock, readOnly, f.space)

        expectRefusal { voucherReader.save(Voucher(name = "Fake Other")) }
        expectRefusal { voucherReader.setArchived(voucher.id, true) }
        expectRefusal { programReader.save(RewardProgram(name = "Fake Other")) }
        expectRefusal { programReader.setActive(program.id, false) }

        assertEquals(listOf(voucher), f.db.voucherDao().getAll())
        assertEquals(listOf(program), f.db.rewardProgramDao().getAll())
    }
}
