package com.homebudget.app.ui.familymembers

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.insertRuleRows
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.RecurringRuleMemberEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.reports.ReportsScreen
import com.homebudget.app.ui.reports.ReportsViewModel
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Counts, inactive members on tag cards, messages and Rearrange on the members and tags screen. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class FamilyMembersRearrangeTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val viewModels = TestViewModels()
    private val userMessages = UserMessages()
    private val shown = mutableListOf<String>()
    private val collector = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var vm: ExpenseFamilyMembersViewModel
    private var back: OnBackPressedDispatcher? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        collector.launch { userMessages.messages.collect { shown += it.text } }
    }

    @After
    fun tearDown() {
        collector.cancel()
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun add(name: String) = runBlocking { repos.expenseFamily.addPerson(name) }

    private fun addTag(name: String, vararg members: String) = runBlocking {
        val tag = repos.expenseFamily.addTag(name)
        members.forEach { repos.expenseFamily.setTagMember(tag, it, true) }
        tag
    }

    private fun deactivate(uid: String) = runBlocking { repos.expenseFamily.deactivatePerson(uid) }

    private fun storedOrder() = runBlocking { repos.expenseFamily.observeAllPeople().first() }.map { it.uid }

    private fun show(handle: SavedStateHandle = SavedStateHandle()) {
        vm = viewModels.track(ExpenseFamilyMembersViewModel(repos.expenseFamily, userMessages, repos.recurring(), handle))
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            AppTheme { ExpenseFamilyMembersScreen(onBack = {}, viewModel = vm) }
        }
        compose.waitUntil(5_000) { !vm.state.value.loading }
        compose.waitForIdle()
    }

    private fun waitForText(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun chip(tag: String, person: String) = compose.onNodeWithTag("tagMember-$tag-$person")

    private fun top(uid: String) = compose.onNodeWithTag("rearrangeRow-$uid").fetchSemanticsNode().boundsInRoot.top

    private fun moveUp(uid: String) {
        val node = compose.onNodeWithTag("rearrangeRow-$uid", useUnmergedTree = true).fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].first { it.label == "Move up" }
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
    }

    private fun startRearrange() {
        compose.onNodeWithTag("membersRearrange").performClick()
        compose.waitUntil(5_000) { vm.state.value.rearrange != null }
        compose.waitForIdle()
    }

    @Test
    fun anInactiveMemberStaysOnTheCardAndCannotBeSwitched() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        val riya = add("Riya")
        val fam = addTag("Fam", asha, kabir, riya)
        val kids = addTag("Kids", asha)
        show()
        waitForText("Fam (3)")

        compose.onNode(hasText("Make inactive") and hasAnyAncestor(hasTestTag("memberRow-$riya"))).performClick()
        compose.onNode(hasText("Make inactive") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        waitForText("Fam (2)")

        chip(fam, riya).assert(hasText("Riya (inactive)")).assertIsNotEnabled().assertIsSelected()
        chip(fam, riya).performClick()
        compose.waitForIdle()
        chip(fam, riya).assertIsSelected()
        assertNotNull(runBlocking { db.familyAllocationDao().getTagMember(fam, riya) })
        // Not on the other tag, so there is nothing to switch it in with.
        chip(kids, riya).assertDoesNotExist()
    }

    @Test
    fun aTagWithoutActiveMembersSaysWhy() {
        val riya = add("Riya")
        addTag("Elders", riya)
        addTag("Guests")
        deactivate(riya)
        show()

        waitForText("Elders (0)")
        compose.onNodeWithText("No active members").assertIsDisplayed()
        compose.onNodeWithText("Guests (0)").assertIsDisplayed()
        compose.onNodeWithText("No members yet").assertIsDisplayed()
    }

    @Test
    fun successGoesToTheMessageBarOnly() {
        val asha = add("Asha")
        val fam = addTag("Fam")
        show()

        chip(fam, asha).performClick()
        compose.waitUntil(5_000) { "Change saved" in shown }

        assertNull(vm.state.value.message)
    }

    @Test
    fun aDuplicateNameErrorKeepsTheTypedName() {
        add("Asha")
        show()

        compose.onNodeWithText("Member name").performTextInput("asha")
        compose.onNodeWithText("Add").performClick()
        waitForText("A member with that name already exists.")

        compose.onNode(hasSetTextAction() and hasText("asha")).assertExists()
        assertEquals("A member with that name already exists.", vm.state.value.message)
        assertEquals(emptyList<String>(), shown)
    }

    @Test
    fun onlyDoneSavesTheNewOrder() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        val riya = add("Riya")
        show()
        startRearrange()

        moveUp(riya)
        assertEquals(listOf(asha, riya, kabir), vm.state.value.rearrange)
        assertEquals(listOf(asha, kabir, riya), storedOrder())

        compose.onNodeWithText("Done").performClick()
        compose.waitUntil(5_000) { "Order saved" in shown && vm.state.value.rearrange == null }

        assertEquals(listOf(asha, riya, kabir), storedOrder())
        assertNull(vm.state.value.message)
    }

    @Test
    fun cancelAndBackKeepTheOriginalOrder() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        show()

        startRearrange()
        moveUp(kabir)
        compose.onNodeWithContentDescription("Cancel rearranging").performClick()
        compose.waitUntil(5_000) { vm.state.value.rearrange == null }
        assertEquals(listOf(asha, kabir), storedOrder())

        startRearrange()
        assertEquals(listOf(asha, kabir), vm.state.value.rearrange)
        moveUp(kabir)
        compose.runOnIdle { back!!.onBackPressed() }
        compose.waitUntil(5_000) { vm.state.value.rearrange == null }

        assertEquals(listOf(asha, kabir), storedOrder())
        assertEquals(emptyList<String>(), shown)
    }

    @Test
    fun aRefusedOrderChangesNothingAndClosesRearrange() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        show()
        startRearrange()
        moveUp(kabir)
        val riya = add("Riya")
        compose.waitUntil(5_000) { vm.state.value.allPeople.size == 3 }

        compose.onNodeWithText("Done").performClick()
        compose.waitUntil(5_000) { vm.state.value.rearrange == null }

        assertEquals(listOf("The member list changed. Open Rearrange again."), shown)
        assertEquals(listOf(asha, kabir, riya), storedOrder())
    }

    @Test
    fun aSavedDraftIsRestored() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        val riya = add("Riya")
        deactivate(riya)
        show(SavedStateHandle(mapOf("membersRearrange" to arrayOf(riya, asha, kabir))))

        compose.onNodeWithText("Done").assertIsDisplayed()
        compose.onNodeWithText("Riya (inactive)").assertIsDisplayed()
        assertEquals(listOf(riya, asha, kabir), listOf(asha, kabir, riya).sortedBy { top(it) })
        assertEquals(listOf(asha, kabir, riya), storedOrder())
    }

    @Test
    fun makingAMemberActiveAgainKeepsThePastLinks() {
        val riya = add("Riya")
        val fam = addTag("Fam", riya)
        val entry = runBlocking {
            val id = repos.transactions().save(
                Transaction(
                    type = TransactionType.EXPENSE,
                    amount = 10_000,
                    accountId = repos.accounts().observeAccounts().first().first().id,
                    categoryId = repos.categories().observeCategories().first().first { it.kind == CategoryKind.EXPENSE }.id,
                    occurredAt = LocalDateTime.of(2026, 11, 10, 9, 0),
                ),
                memberUids = setOf(riya),
            )
            db.transactionDao().getById(id)!!.uid
        }
        deactivate(riya)
        show()

        compose.onNodeWithText("Member name").performTextInput("riya")
        compose.onNodeWithText("Add").performClick()
        waitForText("An inactive member is already called Riya.")
        compose.onNodeWithText("Make Riya active again").performClick()
        compose.waitUntil(5_000) { "Riya is active again" in shown }

        assertEquals(listOf(riya), storedOrder())
        assertNotNull(runBlocking { db.familyAllocationDao().getTagMember(fam, riya) })
        val shares = runBlocking { repos.expenseFamily.transactionShares(entry, false) }
        assertEquals(listOf(riya to 10_000L), shares.map { it.personUid to it.amount })
    }

    @Test
    fun anInactiveTagsNameOffersToMakeItActiveAgain() {
        val fam = addTag("Fam")
        runBlocking { repos.expenseFamily.deactivateTag(fam) }
        show()

        compose.onNodeWithText("Tag name").performTextInput("fam")
        compose.onNodeWithText("Add tag").performClick()

        waitForText("An inactive tag is already called Fam.")
    }

    @Test
    fun reportsCallsAnInactiveMemberInactive() {
        deactivate(add("Riya"))
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = collector) { File(tmp.root, "reports.preferences_pb") },
        )
        val noStorage = object : BackupStorage {
            override suspend fun write(target: String, bytes: ByteArray) {}
            override suspend fun read(source: String): ByteArray = ByteArray(0)
            override suspend fun delete(target: String) {}
        }
        val reports = viewModels.track(
            ReportsViewModel(
                repos.transactions(), repos.accounts(), repos.categories(), PurchaseRepository(db), repos.paymentMethods(), settings,
                noStorage, userMessages, repos.expenseFamily, SharedSpaceProvider, SavedStateHandle(),
            ),
        )
        compose.setContent { AppTheme { ReportsScreen(onOpenBudgets = {}, vm = reports) } }

        waitForText("Riya (inactive)")
    }

    /** A view model without a screen, with its state collected. */
    private fun model(
        handle: SavedStateHandle = SavedStateHandle(),
        family: ExpenseFamilyRepository = repos.expenseFamily,
    ): ExpenseFamilyMembersViewModel {
        val model = viewModels.track(ExpenseFamilyMembersViewModel(family, userMessages, repos.recurring(), handle))
        collector.launch { model.state.collect { } }
        compose.waitUntil(5_000) { !model.state.value.loading }
        return model
    }

    @Test
    fun doneTappedTwiceSavesAndReportsOnce() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        val gate = CompletableDeferred<Unit>()
        var saves = 0
        val held = object : ExpenseFamilyRepository by repos.expenseFamily {
            override suspend fun reorderPeople(orderedUids: List<String>) {
                saves++
                gate.await()
                repos.expenseFamily.reorderPeople(orderedUids)
            }
        }
        val handle = SavedStateHandle()
        val model = model(handle, held)
        model.startRearrange()
        model.moveMember(0, 1)

        model.doneRearrange()
        model.doneRearrange()
        model.cancelRearrange()
        model.moveMember(0, 1)
        model.moveMemberUp(asha)

        assertEquals(1, saves)
        assertEquals(listOf(kabir, asha), handle.get<Array<String>>("membersRearrange")?.toList())

        gate.complete(Unit)
        compose.waitUntil(5_000) { "Order saved" in shown && model.state.value.rearrange == null }
        compose.waitForIdle()
        assertEquals(1, saves)
        assertEquals(listOf("Order saved"), shown)
        assertEquals(listOf(kabir, asha), storedOrder())
    }

    @Test
    fun aMovedDraftSurvivesRecreation() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        val riya = add("Riya")
        val handle = SavedStateHandle()
        val first = model(handle)
        first.startRearrange()
        first.moveMemberUp(riya)

        val parcel = Parcel.obtain()
        parcel.writeBundle(Bundle().apply { putStringArray("membersRearrange", handle.get("membersRearrange")) })
        parcel.setDataPosition(0)
        val restored = parcel.readBundle(javaClass.classLoader)!!.getStringArray("membersRearrange")
        parcel.recycle()
        val again = model(SavedStateHandle(mapOf("membersRearrange" to restored)))

        compose.waitUntil(5_000) { again.state.value.rearrange != null }
        assertEquals(listOf(asha, riya, kabir), again.state.value.rearrange)
        assertEquals(listOf(asha, kabir, riya), storedOrder())
    }

    @Test
    fun movesGoDownOrFurtherAndOutOfRangeMovesDoNothing() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        val riya = add("Riya")
        val model = model()
        model.startRearrange()
        fun draftBecomes(vararg order: String) =
            compose.waitUntil(5_000) { model.state.value.rearrange == order.toList() }

        model.moveMember(0, 2)
        draftBecomes(kabir, riya, asha)
        model.moveMemberDown(kabir)
        draftBecomes(riya, kabir, asha)

        model.moveMember(-1, 0)
        model.moveMember(0, 3)
        model.moveMemberUp(riya)
        model.moveMemberDown(asha)
        model.moveMemberDown("made-up-uid")
        compose.waitForIdle()

        assertEquals(listOf(riya, kabir, asha), model.state.value.rearrange)
        assertEquals(listOf(asha, kabir, riya), storedOrder())
    }

    @Test
    fun makingAMemberInactiveReadsTheSameWithOrWithoutARepeatingEntryInTheOtherSpace() {
        val asha = add("Asha")
        val kabir = add("Kabir")
        runBlocking {
            val account = db.accountDao().getAll().first().id
            val group = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE && it.parentId == null }.id
            val rule = db.insertRuleRows(listOf(account), group, isPrivate = true).rule
            db.recurringDao().insertMembers(
                listOf(RecurringRuleMemberEntity(ruleUid = rule.uid, personUid = kabir, isPrivate = true)),
            )
        }
        val model = model()

        val questions = listOf(asha, kabir).map { uid ->
            makeInactiveMessage("Fake Name", runBlocking { model.rulesForMember(uid) })
        }
        assertEquals(questions[0], questions[1])

        model.deactivatePerson(asha)
        compose.waitUntil(5_000) { shown.size == 1 }
        model.deactivatePerson(kabir)
        compose.waitUntil(5_000) { shown.size == 2 }

        assertEquals(listOf("Change saved", "Change saved"), shown)
        assertNull(model.state.value.message)
    }
}
