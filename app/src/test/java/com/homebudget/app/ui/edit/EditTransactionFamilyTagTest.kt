package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Tags in the For section. Made-up people: Parents = Alex, Sam; Family = Alex, Sam, Kim and Robin, who
 * is inactive; Former = Robin only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionFamilyTagTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var categoryId = 0L
    private lateinit var alex: String
    private lateinit var sam: String
    private lateinit var kim: String
    private lateinit var robin: String
    private lateinit var parents: String
    private lateinit var family: String
    private lateinit var former: String

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            categoryId = repos.categories().save(Category(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
            val f = repos.expenseFamily
            alex = f.addPerson("Alex")
            sam = f.addPerson("Sam")
            kim = f.addPerson("Kim")
            robin = f.addPerson("Robin")
            parents = f.addTag("Parents")
            family = f.addTag("Family")
            former = f.addTag("Former")
            listOf(alex, sam).forEach { f.setTagMember(parents, it, true) }
            listOf(alex, sam, kim, robin).forEach { f.setTagMember(family, it, true) }
            f.setTagMember(former, robin, true)
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun deactivateRobin() = runBlocking { repos.expenseFamily.deactivatePerson(robin) }

    private fun handle(id: Long = 0, duplicateOf: Long = 0) = SavedStateHandle(
        mapOf("id" to id, "type" to "EXPENSE", "duplicateOf" to duplicateOf, "recurringId" to 0L, "repeat" to false),
    )

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    /** Robin is inactive in every test that opens the form. */
    private fun open(h: SavedStateHandle = handle()): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            h, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        waitUntil {
            val s = vm.state.value
            !s.loading && s.familyPeople.size == 3 && s.inactiveFamilyPeople.size == 1 && s.familyTagLinks.size == 7
        }
        return vm
    }

    private fun EditTransactionViewModel.picked() = state.value.selectedFamilyMemberUids
    private fun EditTransactionViewModel.isPicked(tag: String) = state.value.isTagPicked(tag)
    private fun EditTransactionViewModel.leftOut() = state.value.leftOutNames

    @Test
    fun tappingATagWithAllOnPicksExactlyItsPeople() {
        deactivateRobin()
        val vm = open()
        vm.toggleFamilyTag(ALL_FAMILY_TAG_UID)
        assertEquals(setOf(alex, sam, kim), vm.picked())
        assertTrue(vm.isPicked(ALL_FAMILY_TAG_UID))
        assertTrue(vm.isPicked(family))
        assertFalse(vm.isPicked(parents))

        vm.toggleFamilyTag(parents)
        assertEquals(setOf(alex, sam), vm.picked())
        assertTrue(vm.isPicked(parents))
        assertFalse(vm.isPicked(ALL_FAMILY_TAG_UID))
        assertFalse(vm.isPicked(family))
    }

    @Test
    fun tappingAPickedTagClearsItsPeople() {
        deactivateRobin()
        val vm = open()
        vm.toggleFamilyTag(parents)
        vm.toggleFamilyTag(parents)
        assertEquals(emptySet<String>(), vm.picked())
        assertFalse(vm.isPicked(parents))

        vm.toggleFamilyTag(ALL_FAMILY_TAG_UID)
        vm.toggleFamilyTag(ALL_FAMILY_TAG_UID)
        assertEquals(emptySet<String>(), vm.picked())
    }

    @Test
    fun takingAPersonOffShowsTheTagThatMatchesTheRest() {
        deactivateRobin()
        val vm = open()
        vm.toggleFamilyTag(ALL_FAMILY_TAG_UID)
        vm.toggleFamilyMember(kim)
        assertTrue(vm.isPicked(parents))
        assertFalse(vm.isPicked(ALL_FAMILY_TAG_UID))
        assertFalse(vm.isPicked(family))

        vm.toggleFamilyMember(sam)
        assertFalse(vm.isPicked(parents))
        assertEquals(setOf(alex), vm.picked())
    }

    @Test
    fun aTagLeavesInactivePeopleOutAndNamesThem() {
        deactivateRobin()
        val vm = open()
        vm.toggleFamilyTag(family)
        assertEquals(setOf(alex, sam, kim), vm.picked())
        assertEquals(listOf("Robin"), vm.leftOut())

        // Another tag that leaves nobody out, and a cleared tag, drop the note.
        vm.toggleFamilyTag(parents)
        assertEquals(emptyList<String>(), vm.leftOut())
        vm.toggleFamilyTag(family)
        vm.toggleFamilyTag(family)
        assertEquals(emptyList<String>(), vm.leftOut())

        // All is not a list of people.
        vm.toggleFamilyTag(ALL_FAMILY_TAG_UID)
        assertEquals(emptyList<String>(), vm.leftOut())

        // Emptying the selection by hand drops the note too.
        vm.toggleFamilyTag(parents)
        vm.toggleFamilyTag(family)
        listOf(alex, sam, kim).forEach { vm.toggleFamilyMember(it) }
        assertEquals(emptyList<String>(), vm.leftOut())
    }

    @Test
    fun theChipsFollowTheMemberOrder() {
        deactivateRobin()
        runBlocking { repos.expenseFamily.reorderPeople(listOf(kim, robin, sam, alex)) }

        val vm = open()

        assertEquals(listOf(kim, sam, alex), vm.state.value.familyPeople.map { it.uid })
        assertEquals(listOf(robin), vm.state.value.inactiveFamilyPeople.map { it.uid })

        // A reorder while the form is open moves the chips and keeps what was picked.
        vm.toggleFamilyMember(sam)
        runBlocking { repos.expenseFamily.reorderPeople(listOf(alex, sam, kim, robin)) }
        waitUntil { vm.state.value.familyPeople.map { it.uid } == listOf(alex, sam, kim) }
        assertEquals(setOf(sam), vm.picked())
    }

    @Test
    fun aTransferDropsThePeopleAndTheNote() {
        deactivateRobin()
        val vm = open()
        vm.toggleFamilyTag(family)
        vm.setType(TransactionType.TRANSFER)
        assertEquals(emptySet<String>(), vm.picked())
        assertEquals(emptyList<String>(), vm.leftOut())
    }

    @Test
    fun aTagWithNoActiveMembersPicksNobody() {
        deactivateRobin()
        val vm = open()
        vm.toggleFamilyTag(parents)
        vm.toggleFamilyTag(former)
        assertEquals(setOf(alex, sam), vm.picked())
        assertTrue(vm.state.value.activeTagMembers(former).isEmpty())
        assertFalse(vm.isPicked(former))
    }

    @Test
    fun theNoteSurvivesRecreationAndIsNotAChange() {
        deactivateRobin()
        val h = handle()
        val vm = open(h)
        vm.toggleFamilyTag(family)
        val again = open(h)
        assertEquals(listOf("Robin"), again.leftOut())
        assertTrue(EditFormDraft(leftOutMemberUids = listOf(robin)).sameFormAs(EditFormDraft()))
    }

    private val store = DiscardedEntryStore()

    /** Opens the form while Robin is still active. */
    private fun openAllActive(h: SavedStateHandle = handle()): EditTransactionViewModel {
        val vm = create(h)
        waitUntil {
            val s = vm.state.value
            !s.loading && s.familyPeople.size == 4 && s.familyTagLinks.size == 7 && s.allAccounts.isNotEmpty() && s.allCategories.isNotEmpty()
        }
        return vm
    }

    private fun create(h: SavedStateHandle) = viewModels.track(EditTransactionViewModel(
        h, repos.transactions(), recurring, repos.accounts(), repos.categories(),
        settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(), store,
        methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
    ))

    private fun sharesOf(id: Long) = runBlocking { repos.transactions().memberShares(id).map { it.personUid }.toSet() }

    @Test
    fun aPickedPersonWhoBecomesInactiveWhileTheFormIsOpenIsDroppedAndNamed() {
        val vm = openAllActive()
        vm.setAmount("10")
        vm.setCategory(categoryId)
        vm.toggleFamilyMember(alex)
        vm.toggleFamilyMember(robin)
        deactivateRobin()

        waitUntil { vm.picked() == setOf(alex) && vm.leftOut() == listOf("Robin") }
        vm.save()
        waitUntil { runBlocking { repos.transactions().observeRecent(10).first() }.size == 1 }
    }

    @Test
    fun aSavedShareStaysWhenItsPersonBecomesInactiveAndOnlyNewPicksAreDropped() {
        val id = savedEntry()
        val vm = openAllActive(handle(id = id))
        vm.toggleFamilyMember(kim)
        deactivateRobin()
        runBlocking { repos.expenseFamily.deactivatePerson(kim) }

        waitUntil { vm.picked() == setOf(alex, robin) && vm.leftOut() == listOf("Kim") }
        assertEquals(listOf("Kim", "Robin"), vm.state.value.inactiveFamilyPeople.map { it.name })
        vm.setNote("Changed")
        vm.save()
        waitUntil { runBlocking { repos.transactions().get(id) }?.note == "Changed" }
        assertEquals(setOf(alex, robin), sharesOf(id))
    }

    @Test
    fun aDraftOfASavedEntryRestoredAfterAPersonBecameInactiveKeepsOnlyTheSavedShare() {
        val id = savedEntry()
        val h = handle(id = id)
        openAllActive(h).toggleFamilyMember(sam)
        deactivateRobin()
        runBlocking { repos.expenseFamily.deactivatePerson(sam) }

        val restored = create(h)
        waitUntil { restored.picked() == setOf(alex, robin) && restored.leftOut() == listOf("Sam") }
    }

    @Test
    fun aRestoredDiscardedEntryLeavesOutAPersonWhoBecameInactive() {
        val token = store.keep(
            EditFormDraft(amountText = "10", accountId = accountId, selectedFamilyMemberUids = listOf(alex, robin), privateSpace = false),
        )
        deactivateRobin()
        val h = handle().apply { set("restoreToken", token) }
        val vm = create(h)

        waitUntil { vm.picked() == setOf(alex) && vm.leftOut() == listOf("Robin") }
        assertEquals("10", vm.state.value.amountText)
    }

    @Test
    fun aDropInADuplicateIsNotCountedAsTheUsersChange() {
        val id = savedEntry()
        val vm = openAllActive(handle(duplicateOf = id))
        assertEquals(setOf(alex, robin), vm.picked())
        deactivateRobin()
        waitUntil { vm.picked() == setOf(alex) && vm.leftOut() == listOf("Robin") }

        assertEquals(BackDecision.LEAVE, vm.onBack())
        vm.save()
        waitUntil { vm.state.value.pendingDialog == SaveDialog.DUPLICATE }
    }

    private fun savedEntry(): Long = runBlocking {
        repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 300_00, accountId = accountId, categoryId = categoryId,
                occurredAt = LocalDateTime.of(2026, 11, 19, 9, 0),
            ),
            memberUids = setOf(alex, robin),
        )
    }

    @Test
    fun aShareKeptForAnInactiveMemberSurvivesTagTaps() {
        val id = savedEntry()
        deactivateRobin()
        val vm = open(handle(id = id))
        waitUntil { vm.picked() == setOf(alex, robin) }

        vm.toggleFamilyTag(parents)
        assertEquals(setOf(alex, sam, robin), vm.picked())
        assertTrue(vm.isPicked(parents))
        vm.toggleFamilyTag(family)
        assertEquals(setOf(alex, sam, kim, robin), vm.picked())
        // Robin's share is on the entry already, so nobody was left out.
        assertEquals(emptyList<String>(), vm.leftOut())
        vm.toggleFamilyTag(family)
        assertEquals(setOf(robin), vm.picked())
    }

    @Test
    fun duplicateLeavesInactivePeopleOutAndCanBeSaved() {
        val id = savedEntry()
        deactivateRobin()
        val vm = open(handle(duplicateOf = id))
        assertEquals(setOf(alex), vm.picked())
        assertEquals(listOf("Robin"), vm.leftOut())

        vm.save()
        waitUntil { vm.state.value.pendingDialog == SaveDialog.DUPLICATE }
        vm.confirmDuplicate()
        waitUntil { runBlocking { repos.transactions().observeRecent(10).first() }.size == 2 }
    }
}
