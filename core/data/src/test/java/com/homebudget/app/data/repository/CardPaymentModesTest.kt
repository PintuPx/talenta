package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.InMemoryDefaultAccountStore
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.Change
import com.homebudget.app.domain.recurring.ExecutionMode
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.domain.recurring.RuleEdit
import com.homebudget.app.domain.review.ApproveOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Repeating credit card payments ask first, whichever way the rule is written (0.6.0). Made-up data. */
@RunWith(AndroidJUnit4::class)
class CardPaymentModesTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 10)
    private lateinit var db: AppDatabase
    private lateinit var accounts: AccountRepository
    private lateinit var rules: RecurringRepository
    private lateinit var review: RoomAdminReviewRepository
    private val admin = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private var identity = admin
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        val writer = VersionedWriter(db, clock, provider, space, SnapshotJsonCodec(db))
        val family = RoomExpenseFamilyRepository(db, clock, writer)
        val bills = BillRepository(
            db, clock, BillImageStore(context),
            object : BillTextRecognizer {
                override suspend fun recognize(image: File): List<OcrLine> = emptyList()
            },
            writer, family, space,
        )
        accounts = AccountRepository(db, clock, writer, space, InMemoryDefaultAccountStore())
        rules = RecurringRepository(
            db, TransactionRepository(db, clock, writer, family, space), clock, writer, space, RoomMonthLockRepository(db, clock, writer),
        )
        review = RoomAdminReviewRepository(db, clock, writer, bills)
    }

    @After
    fun tearDown() = db.close()

    private fun asMember() { identity = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED) }
    private fun asAdmin() { identity = admin }

    private suspend fun account(name: String, type: AccountType = AccountType.CURRENT) =
        accounts.save(Account(name = name, type = type))
    private suspend fun makeCard(id: Long, name: String) = accounts.save(Account(id = id, name = name, type = AccountType.CREDIT_CARD))

    /** A card rule that asks first; its 5 Dec is skipped, then it is pointed at a bank and made automatic. */
    private suspend fun ruleThatLeftTheCard(): Long {
        val id = rule(account("Fake bank"), account("Fake card", AccountType.CREDIT_CARD))
        rules.skip(id, 0)
        rules.editRule(id, RuleEdit(toAccountId = Change(account("Fake bank B"))), today, mode = ExecutionMode.AUTO)
        assertEquals(ExecutionMode.AUTO, mode(id))
        return id
    }

    /** Monthly on the 5th, so 5 Dec is due and open on 10 Dec. */
    private suspend fun rule(from: Long, to: Long, mode: ExecutionMode = ExecutionMode.ASK) = rules.saveRule(
        RuleDraft(
            type = TransactionType.TRANSFER, amount = 500_000, accountId = from, toAccountId = to,
            frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 12, 5, 9, 0), mode = mode,
        ),
    )

    /** A rule already automatic into [card], as an earlier version could save it. */
    private suspend fun oldAutomaticRule(card: Long): Long {
        val id = rule(account("Fake bank"), card)
        makeAutomatic(id)
        return id
    }

    private suspend fun makeAutomatic(id: Long) = db.recurringDao().update(stored(id).copy(executionMode = ExecutionMode.AUTO))
    private suspend fun stored(id: Long) = db.recurringDao().getById(id)!!
    private suspend fun mode(id: Long) = stored(id).executionMode
    private suspend fun entries() = db.transactionDao().getAll().size

    private suspend fun assertAsksFirst(message: String = CARD_ASKS_FIRST, block: suspend () -> Unit) {
        val refused = try {
            block()
            null
        } catch (e: IntegrityException) {
            e
        }
        if (refused == null) fail("Expected a refusal")
        assertEquals(message, refused!!.message)
    }

    private suspend fun pendingUid(type: String) =
        db.entityVersionDao().getAll().single { it.status == "PENDING" && it.entityType == type }.entityUid
    private suspend fun approve(type: String, uid: String) = review.approve("$type:$uid", emptyMap())

    @Test
    fun anOpenCardPaymentKeepsTheRuleAskingFirst() = runTest {
        val bank = account("Fake bank")
        val id = rule(bank, account("Fake card", AccountType.CREDIT_CARD))
        val toBank = RuleEdit(toAccountId = Change(account("Fake bank B")))
        assertAsksFirst(OPEN_CARD_DATE) { rules.editRule(id, toBank, today, mode = ExecutionMode.AUTO) }
        assertEquals("nothing of the edit is saved", 1, db.recurringDao().getVersions(id).size)

        rules.editRule(id, toBank, today)
        assertEquals(2, db.recurringDao().getVersions(id).size)
        assertAsksFirst(OPEN_CARD_DATE) { rules.setMode(id, ExecutionMode.AUTO) }
        assertEquals(ExecutionMode.ASK, mode(id))
        assertEquals(0, rules.postDue(today).posted)
        assertEquals(0, entries())

        // The card payment of 5 Dec is settled: only bank transfers are left.
        rules.skip(id, 0)
        rules.setMode(id, ExecutionMode.AUTO)
        assertEquals(ExecutionMode.AUTO, mode(id))
        assertEquals(0, rules.postDue(today).posted)
        assertEquals(1, rules.postDue(LocalDate.of(2027, 1, 5)).posted)
    }

    @Test
    fun anEditAndItsModeAreSavedTogether() = runTest {
        val bank = account("Fake bank")
        val id = rule(bank, account("Fake bank B"))
        rules.editRule(id, RuleEdit(amount = Change(600_000L)), today, mode = ExecutionMode.AUTO)
        assertEquals(ExecutionMode.AUTO, mode(id))
        assertEquals(600_000L, db.recurringDao().getVersions(id).maxBy { it.effectiveFromCycle }.amount)
        rules.editRule(id, RuleEdit(), today, mode = ExecutionMode.ASK)
        assertEquals("a change of When due alone", ExecutionMode.ASK, mode(id))
    }

    @Test
    fun aPrivateCardPaymentAsksFirstToo() = runTest {
        spaceState.value = Space.PRIVATE
        val bank = account("Fake private bank")
        val card = account("Fake private card", AccountType.CREDIT_CARD)
        assertAsksFirst { rule(bank, card, ExecutionMode.AUTO) }
        val asks = rule(bank, card)
        assertAsksFirst { rules.setMode(asks, ExecutionMode.AUTO) }
        val moved = rule(bank, account("Fake private bank B"), ExecutionMode.AUTO)
        rules.editRule(moved, RuleEdit(toAccountId = Change(card)), today)
        assertEquals(ExecutionMode.ASK, mode(moved))
        assertTrue(stored(moved).isPrivate)
    }

    @Test
    fun anApprovedChangeToACardAsksFirstEvenWhenItsModeRequestIsRejected() = runTest {
        val bank = account("Fake bank")
        val card = account("Fake card", AccountType.CREDIT_CARD)
        val id = rule(bank, account("Fake bank B"), ExecutionMode.AUTO)
        asMember()
        rules.editRule(id, RuleEdit(toAccountId = Change(card)), today)
        assertEquals("nothing changes before the approval", ExecutionMode.AUTO, mode(id))
        asAdmin()
        review.reject("${RepeatingHistoryTypes.RULE}:${pendingUid(RepeatingHistoryTypes.RULE)}", null)
        val version = pendingUid(RepeatingHistoryTypes.VERSION)
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.VERSION, version))
        assertEquals(card, db.recurringDao().getVersions(id).maxBy { it.effectiveFromCycle }.toAccountId)
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun theModeRequestCanStillBeApprovedAfterTheChangeToACard() = runTest {
        val bank = account("Fake bank")
        val card = account("Fake card", AccountType.CREDIT_CARD)
        val id = rule(bank, account("Fake bank B"), ExecutionMode.AUTO)
        asMember()
        rules.editRule(id, RuleEdit(toAccountId = Change(card)), today)
        asAdmin()
        val request = pendingUid(RepeatingHistoryTypes.RULE)
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.VERSION, pendingUid(RepeatingHistoryTypes.VERSION)))
        assertEquals(ExecutionMode.ASK, mode(id))
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.RULE, request))
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun anAccountThatBecomesACardStopsAutomaticTransfersIntoItOnly() = runTest {
        val from = account("Fake bank")
        val changed = account("Fake account")
        val other = account("Fake bank B")
        val oldCard = account("Fake old card", AccountType.CREDIT_CARD)
        val into = rule(from, changed, ExecutionMode.AUTO)
        // Its later dates go to another bank, but 5 Dec is open and still goes into the account.
        val leaving = rule(from, changed, ExecutionMode.AUTO)
        rules.editRule(leaving, RuleEdit(toAccountId = Change(other)), today)
        val groceries = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
        val unrelated = listOf(
            rule(from, other, ExecutionMode.AUTO),
            rule(changed, other, ExecutionMode.AUTO),
            rule(from, changed, ExecutionMode.ASK),
            rules.saveRule(
                RuleDraft(
                    type = TransactionType.EXPENSE, amount = 20_000, accountId = changed, categoryId = groceries,
                    frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 12, 20, 9, 0), mode = ExecutionMode.AUTO,
                ),
            ),
            // Automatic from an earlier version, into a card that doesn't change now.
            rule(from, oldCard).also { db.recurringDao().update(stored(it).copy(executionMode = ExecutionMode.AUTO)) },
        )
        val rulesBefore = unrelated.map { stored(it) }
        val versionsBefore = db.recurringDao().getAllVersions()

        makeCard(changed, "Fake account")

        assertEquals(ExecutionMode.ASK, mode(into))
        assertEquals(ExecutionMode.ASK, mode(leaving))
        assertEquals("other rules are untouched", rulesBefore, unrelated.map { stored(it) })
        assertEquals("no amount, date or account changes", versionsBefore, db.recurringDao().getAllVersions())
        assertEquals(
            "the change is in History", 1,
            db.entityVersionDao().getAll().count { it.entityUid == stored(into).uid && it.kind == "EDIT" && it.status == "APPROVED" },
        )
        rules.postDue(today)
        assertEquals("nothing is added to the new card", 0, db.transactionDao().getAll().count { it.toAccountId == changed })
    }

    @Test
    fun anOrdinaryEditOfACardKeepsItsAutomaticRule() = runTest {
        val card = account("Fake card", AccountType.CREDIT_CARD)
        val id = rule(account("Fake bank"), card)
        db.recurringDao().update(stored(id).copy(executionMode = ExecutionMode.AUTO))
        makeCard(card, "Fake card renamed")
        assertEquals(ExecutionMode.AUTO, mode(id))
    }

    @Test
    fun anApprovedChangeOfTheAccountTypeAsksFirstToo() = runTest {
        val changed = account("Fake account")
        val id = rule(account("Fake bank"), changed, ExecutionMode.AUTO)
        asMember()
        makeCard(changed, "Fake account")
        assertEquals("nothing changes before the approval", ExecutionMode.AUTO, mode(id))
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, approve("account", pendingUid("account")))
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun aPrivateAccountThatBecomesACardAsksFirstToo() = runTest {
        spaceState.value = Space.PRIVATE
        val changed = account("Fake private account")
        val id = rule(account("Fake private bank"), changed, ExecutionMode.AUTO)
        makeCard(changed, "Fake private account")
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun undoingTheSkipOfACardPaymentAsksFirstAgain() = runTest {
        for (space in Space.entries) {
            spaceState.value = space
            val id = ruleThatLeftTheCard()
            rules.undoSkip(id, 0)
            assertEquals("$space", ExecutionMode.ASK, mode(id))
            assertEquals(0, rules.postDue(today).posted)
        }
        assertEquals(0, entries())
    }

    @Test
    fun anApprovedUndoOfTheSkipAsksFirstAgain() = runTest {
        val id = ruleThatLeftTheCard()
        asMember()
        rules.undoSkip(id, 0)
        assertEquals(ExecutionMode.AUTO, mode(id))
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.CYCLE, pendingUid(RepeatingHistoryTypes.CYCLE)))
        assertEquals(ExecutionMode.ASK, mode(id))
        assertEquals(0, rules.postDue(today).posted)
    }

    @Test
    fun undoingASkipOfAnOldAutomaticCardRuleKeepsItAutomatic() = runTest {
        val id = rule(account("Fake bank"), account("Fake card", AccountType.CREDIT_CARD))
        db.recurringDao().update(stored(id).copy(executionMode = ExecutionMode.AUTO))
        rules.skip(id, 0)
        rules.undoSkip(id, 0)
        assertEquals(ExecutionMode.AUTO, mode(id))
    }

    @Test
    fun anAutomaticCardRuleMovedToAnotherCardAsksFirst() = runTest {
        val cardB = account("Fake card B", AccountType.CREDIT_CARD)
        val id = oldAutomaticRule(account("Fake card A", AccountType.CREDIT_CARD))
        rules.editRule(id, RuleEdit(toAccountId = Change(cardB)), today, mode = ExecutionMode.AUTO)
        assertEquals(ExecutionMode.ASK, mode(id))
        rules.postDue(LocalDate.of(2027, 1, 5))
        assertEquals("nothing is added to the other card", 0, db.transactionDao().getAll().count { it.toAccountId == cardB })
    }

    @Test
    fun anApprovedMoveToAnotherCardAsksFirst() = runTest {
        val cardB = account("Fake card B", AccountType.CREDIT_CARD)
        val id = oldAutomaticRule(account("Fake card A", AccountType.CREDIT_CARD))
        asMember()
        rules.editRule(id, RuleEdit(toAccountId = Change(cardB)), today)
        assertEquals("nothing changes before the approval", ExecutionMode.AUTO, mode(id))
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.VERSION, pendingUid(RepeatingHistoryTypes.VERSION)))
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun aMemberCanAskToLeaveTheCardAndAddAutomaticallyInOneSave() = runTest {
        val id = rule(account("Fake bank"), account("Fake card", AccountType.CREDIT_CARD))
        val bankB = account("Fake bank B")
        rules.skip(id, 0)
        asMember()
        rules.editRule(id, RuleEdit(toAccountId = Change(bankB)), today, mode = ExecutionMode.AUTO)
        asAdmin()
        val request = pendingUid(RepeatingHistoryTypes.RULE)
        val version = pendingUid(RepeatingHistoryTypes.VERSION)
        assertAsksFirst { approve(RepeatingHistoryTypes.RULE, request) }
        assertEquals("not before the card is left", ExecutionMode.ASK, mode(id))
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.VERSION, version))
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.RULE, request))
        assertEquals(ExecutionMode.AUTO, mode(id))
    }

    @Test
    fun undoingASkipThatPaysAnotherCardAsksFirst() = runTest {
        val changed = account("Fake account")
        val id = rule(account("Fake bank"), changed)
        rules.skip(id, 0)
        rules.editRule(id, RuleEdit(toAccountId = Change(account("Fake old card", AccountType.CREDIT_CARD))), today)
        makeAutomatic(id)
        makeCard(changed, "Fake account")
        assertEquals("only its skipped date paid into the account", ExecutionMode.AUTO, mode(id))
        rules.undoSkip(id, 0)
        assertEquals(ExecutionMode.ASK, mode(id))
        assertEquals(0, rules.postDue(today).posted)
    }

    @Test
    fun anAccountThatIsACardAgainStopsTheAutomaticRuleAgain() = runTest {
        val changing = account("Fake account", AccountType.CREDIT_CARD)
        val id = rule(account("Fake bank"), changing)
        accounts.save(Account(id = changing, name = "Fake account", type = AccountType.CURRENT))
        rules.setMode(id, ExecutionMode.AUTO)
        assertEquals(ExecutionMode.AUTO, mode(id))
        makeCard(changing, "Fake account")
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun aDeletedRuleIsLeftAloneWhenItsAccountBecomesACard() = runTest {
        val changed = account("Fake account")
        val id = rule(account("Fake bank"), changed, ExecutionMode.AUTO)
        rules.delete(id, false, today)
        val before = stored(id)
        makeCard(changed, "Fake account")
        assertEquals(before, stored(id))
    }

    @Test
    fun anOldRequestForAutomaticIsRefusedOnceTheRulePaysACard() = runTest {
        val bank = account("Fake bank")
        val card = account("Fake card", AccountType.CREDIT_CARD)
        val id = rule(bank, account("Fake bank B"))
        asMember()
        rules.setMode(id, ExecutionMode.AUTO)
        asAdmin()
        rules.editRule(id, RuleEdit(toAccountId = Change(card)), today)
        assertAsksFirst { approve(RepeatingHistoryTypes.RULE, stored(id).uid) }
        assertEquals(ExecutionMode.ASK, mode(id))
    }

    @Test
    fun anApprovedEditOfAnAutomaticCardRuleKeepsItAutomatic() = runTest {
        val bank = account("Fake bank")
        val id = rule(bank, account("Fake card", AccountType.CREDIT_CARD))
        // As an earlier version could save it.
        db.recurringDao().update(stored(id).copy(executionMode = ExecutionMode.AUTO))
        asMember()
        rules.editRule(id, RuleEdit(amount = Change(600_000L)), today)
        asAdmin()
        assertEquals(ApproveOutcome.APPROVED, approve(RepeatingHistoryTypes.VERSION, pendingUid(RepeatingHistoryTypes.VERSION)))
        assertEquals(ExecutionMode.AUTO, mode(id))
    }
}
