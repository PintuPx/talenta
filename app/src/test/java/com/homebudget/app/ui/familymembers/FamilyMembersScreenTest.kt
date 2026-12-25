package com.homebudget.app.ui.familymembers

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RuleDraft
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The Expense members and tags screen: Members first, re-activation offer, every member on a tag. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class FamilyMembersScreenTest {
    @get:Rule val compose = createComposeRule()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val viewModels = TestViewModels()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun show() {
        val vm = viewModels.track(ExpenseFamilyMembersViewModel(repos.expenseFamily, UserMessages(), repos.recurring(), SavedStateHandle()))
        compose.setContent { AppTheme { ExpenseFamilyMembersScreen(onBack = {}, viewModel = vm) } }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextCount("Members") > 0
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size

    private fun waitForText(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithTextCount(text) > 0 }

    @Test
    fun addedMemberShowsInTheMembersSectionAndTheFieldClears() {
        show()
        compose.onNodeWithText("Expense members and tags").assertIsDisplayed()

        compose.onNodeWithText("Member name").performTextInput("Fake Person A")
        compose.onNodeWithText("Add").performClick()
        waitForText("Fake Person A")

        compose.onNodeWithText("Members").assertIsDisplayed()
        compose.onNodeWithText("Fake Person A").assertIsDisplayed()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Fake Person A")).fetchSemanticsNodes().size == 1 }
    }

    @Test
    fun addingARemovedMembersNameOffersToMakeItActiveAgain() {
        runBlocking {
            val uid = repos.expenseFamily.addPerson("Fake Person A")
            repos.expenseFamily.deactivatePerson(uid)
        }
        show()

        compose.onNodeWithText("Member name").performTextInput("fake person a")
        compose.onNodeWithText("Add").performClick()
        waitForText("Make Fake Person A active again")

        compose.onNodeWithText("Make Fake Person A active again").performClick()
        waitForText("Make inactive")
        compose.onNodeWithText("Make inactive").assertIsDisplayed()
        compose.onNodeWithText("Members").assertIsDisplayed()
    }

    @Test
    fun aTagCardShowsEveryMember() {
        val names = (1..8).map { "Fake Member $it" }
        runBlocking {
            val tag = repos.expenseFamily.addTag("Fake Tag")
            names.forEach { repos.expenseFamily.setTagMember(tag, repos.expenseFamily.addPerson(it), true) }
        }
        show()
        waitForText("Fake Tag (8)")

        // Each name shows twice: the Members row and the chip on the tag card.
        names.forEach { name ->
            compose.waitUntil(5_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText(name)).fetchSemanticsNodes().size == 2
            }
        }
    }

    @Test
    fun makeInactiveAsksFirstCancelChangesNothingAndConfirmMovesTheMemberToInactive() {
        runBlocking { repos.expenseFamily.addPerson("Fake Person A") }
        show()
        waitForText("Make inactive")

        compose.onNodeWithText("Make inactive").performClick()
        compose.onNodeWithText("Make Fake Person A inactive?").assertIsDisplayed()
        compose.onNodeWithText("Fake Person A stays on past entries and in reports, but isn't offered for new entries.")
            .assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Make Fake Person A inactive?") == 0 }
        assertEquals(1, runBlocking { repos.expenseFamily.observeActivePeople().first() }.size)
        assertEquals(0, compose.onAllNodesWithTextCount("Inactive"))

        compose.onNodeWithText("Make inactive").performClick()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Make inactive") and androidx.compose.ui.test.hasClickAction())
            .onLast().performClick()
        waitForText("Inactive")
        waitForText("Member: Fake Person A (inactive)")
        assertTrue(runBlocking { repos.expenseFamily.observeActivePeople().first() }.isEmpty())

        compose.onNodeWithText("Make active").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Make active") == 0 }
        assertEquals(0, compose.onAllNodesWithTextCount("Member: Fake Person A (inactive)"))
        assertEquals(1, runBlocking { repos.expenseFamily.observeActivePeople().first() }.size)
    }

    private fun addRuleWithPerson(personUid: String) = runBlocking {
        val account = repos.accounts().save(Account(name = "Fake Bank", type = AccountType.CURRENT, openingBalance = 100_000))
        val category = repos.categories().observeCategories().first().first { it.name == "Groceries" }.id
        repos.recurring().saveRule(
            RuleDraft(
                type = TransactionType.EXPENSE, amount = 50_000, accountId = account, categoryId = category,
                frequency = Frequency.MONTHLY, firstDue = LocalDateTime.of(2026, 11, 25, 9, 0),
                memberUids = setOf(personUid),
            ),
        )
    }

    @Test
    fun makeInactiveAddsTheRepeatingSentenceOnlyWhenRulesUseThePerson() {
        val uid = runBlocking { repos.expenseFamily.addPerson("Fake Person A") }
        addRuleWithPerson(uid)
        addRuleWithPerson(uid)
        show()
        waitForText("Make inactive")

        compose.onNodeWithText("Make inactive").performClick()
        compose.onNodeWithText("Make Fake Person A inactive?").assertIsDisplayed()
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("Fake Person A is also on 2 repeating transactions", substring = true))
                .fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("will be removed from them. Entries already added keep Fake Person A.", substring = true)
            .assertIsDisplayed()
        compose.onNodeWithText("Fake Person A stays on past entries and in reports, but isn't offered for new entries.", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun makeInactiveShowsNoRepeatingSentenceWhenNoRuleUsesThePerson() {
        runBlocking { repos.expenseFamily.addPerson("Fake Person A") }
        show()
        waitForText("Make inactive")

        compose.onNodeWithText("Make inactive").performClick()
        compose.onNodeWithText("Make Fake Person A inactive?").assertIsDisplayed()
        compose.onNodeWithText("Fake Person A stays on past entries and in reports, but isn't offered for new entries.")
            .assertIsDisplayed()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithTextCount("repeating transaction"))
    }

    @Test
    fun aTagCanBeMadeInactiveAndActiveAgain() {
        runBlocking { repos.expenseFamily.addTag("Fake Tag") }
        show()
        waitForText("Make inactive")

        compose.onNodeWithText("Make inactive").performClick()
        compose.onNodeWithText("Make Fake Tag inactive?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Make Fake Tag inactive?") == 0 }
        assertEquals(1, runBlocking { repos.expenseFamily.observeActiveTags().first() }.size)

        compose.onNodeWithText("Make inactive").performClick()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Make inactive") and androidx.compose.ui.test.hasClickAction())
            .onLast().performClick()
        waitForText("Tag: Fake Tag")
        assertTrue(runBlocking { repos.expenseFamily.observeActiveTags().first() }.isEmpty())

        compose.onNodeWithText("Make active").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Tag: Fake Tag") == 0 }
        assertEquals(1, runBlocking { repos.expenseFamily.observeActiveTags().first() }.size)
    }
}
