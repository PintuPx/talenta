package com.homebudget.app.ui.purposes

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.ui.MethodPurposeKit
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Keeps every database task back until [release], so a screen stays in its loading state. */
internal class HeldExecutor : Executor {
    private val delegate = Executors.newCachedThreadPool()
    private val held = mutableListOf<Runnable>()
    private var holding = true

    @Synchronized
    override fun execute(command: Runnable) {
        if (holding) held += command else delegate.execute(command)
    }

    @Synchronized
    fun release() {
        holding = false
        held.forEach(delegate::execute)
        held.clear()
    }

    fun shutdown() {
        delegate.shutdown()
    }
}

/** The purposes list on screen (made-up data). The Add and Rename dialog is never opened here. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h2000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes for the large font test
class PurposesScreenComposeTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var kit: MethodPurposeKit
    private val opened = mutableListOf<Long>()
    private var backs = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        kit = MethodPurposeKit()
    }

    @After
    fun tearDown() {
        kit.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(): PurposesViewModel = kit.viewModels.track(
        PurposesViewModel(SavedStateHandle(), kit.purposes, kit.transactions, kit.messages, kit.space),
    )

    private fun setContent(fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                AppTheme { content() }
            }
        }
    }

    private fun show(fontScale: Float = 1f) {
        val vm = viewModel()
        setContent(fontScale) { PurposesScreen(onBack = { backs++ }, onOpenPurpose = { opened += it }, viewModel = vm) }
        compose.waitUntil(10_000) { !vm.state.value.loading }
        compose.waitForIdle()
    }

    private fun purpose(name: String, active: Boolean = true): Long = runBlocking {
        val id = kit.purpose(name)
        if (!active) kit.purposes.setActive(id, false)
        id
    }

    private fun stored() = runBlocking { kit.purposes.observePurposes().first() }

    private fun waitForRow(id: Long, present: Boolean = true) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("purposeRow_$id").fetchSemanticsNodes().isNotEmpty() == present
        }
    }

    private fun rowWith(id: Long, text: String) = compose.onNode(hasTestTag("purposeRow_$id") and hasText(text))

    private fun top(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().top

    private fun openMenu(name: String) = compose.onNodeWithContentDescription("More actions for $name").performClick()

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test
    fun whileLoadingOnlyTheProgressIsShown() {
        val executor = HeldExecutor()
        val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(executor)
            .setTransactionExecutor(executor)
            .build()
        val repos = TestRepositories(db, clock)
        val space = FakeSpaceProvider(Space.SHARED)
        val viewModels = TestViewModels()
        try {
            val vm = viewModels.track(
                PurposesViewModel(
                    SavedStateHandle(), PurposeRepository(db, clock, repos.writer, space), repos.transactions(space),
                    UserMessages(), space,
                ),
            )
            setContent { PurposesScreen(onBack = {}, onOpenPurpose = {}, viewModel = vm) }

            compose.onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate),
            ).assertExists()
            compose.onNodeWithText("No purposes yet").assertDoesNotExist()
            compose.onNodeWithText("Something went wrong").assertDoesNotExist()
        } finally {
            executor.release()
            viewModels.clear()
            db.close()
            executor.shutdown()
        }
    }

    @Test
    fun withoutPurposesItSaysSoAndOffersAdd() {
        show()

        compose.onNodeWithText("Purposes").assertIsDisplayed()
        compose.onNodeWithText("No purposes yet").assertIsDisplayed()
        compose.onNodeWithText("Group related expenses across categories, such as a trip, celebration, or project.")
            .assertIsDisplayed()
        compose.onNodeWithText("Add").assertHasClickAction()
        compose.onNodeWithText("Active purposes").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun aFailedLoadShowsTheError() {
        runBlocking {
            kit.expense(kit.account("Test Bank", AccountType.SAVINGS), 1_000, kit.category("Test Food"), kit.at(11, 3))
        }
        // A value the app cannot read makes the load fail.
        kit.db.openHelper.writableDatabase.execSQL("UPDATE transactions SET type = 'BROKEN'")

        show()

        compose.onNodeWithText("Something went wrong").assertIsDisplayed()
        compose.onNodeWithText("Could not load purposes").assertIsDisplayed()
        compose.onNodeWithText("No purposes yet").assertDoesNotExist()
    }

    @Test
    fun activeAndInactiveRowsShowNameDatesAndState() {
        val trip = purpose("Fake Trip")
        val party = purpose("Fake Party")
        val old = purpose("Fake Old Project", active = false)
        runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            kit.expense(bank, 1_000, food, kit.at(10, 12), purpose = trip)
            kit.expense(bank, 1_000, food, kit.at(11, 28), purpose = trip)
        }

        show()
        waitForRow(old)

        rowWith(trip, "Fake Trip").assertIsDisplayed()
        rowWith(trip, "12 Oct – 28 Nov 2026").assertIsDisplayed()
        rowWith(trip, "Inactive").assertDoesNotExist()
        rowWith(party, "No expenses yet").assertIsDisplayed()
        rowWith(party, "Inactive").assertDoesNotExist()
        rowWith(old, "Fake Old Project").assertIsDisplayed()
        rowWith(old, "No expenses yet").assertIsDisplayed()
        rowWith(old, "Inactive").assertIsDisplayed()

        val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        compose.onNodeWithText("Active purposes").assert(isHeading)
        compose.onNodeWithText("Inactive purposes").assert(isHeading)
        val inactiveHeading = top(compose.onNodeWithText("Inactive purposes"))
        assertTrue(top(compose.onNodeWithTag("purposeRow_$trip")) < inactiveHeading)
        assertTrue(top(compose.onNodeWithTag("purposeRow_$party")) < inactiveHeading)
        assertTrue(top(compose.onNodeWithTag("purposeRow_$old")) > inactiveHeading)
        compose.onNodeWithText("Purposes in use cannot be deleted. Make them inactive instead.").assertIsDisplayed()
    }

    @Test
    fun aTapOpensThePurposeAlsoAnInactiveOne() {
        val trip = purpose("Fake Trip")
        val old = purpose("Fake Old Project", active = false)
        show()
        waitForRow(old)

        compose.onNodeWithTag("purposeRow_$trip").assertHasClickAction().performClick()
        compose.onNodeWithTag("purposeRow_$old").performClick()

        assertEquals(listOf(trip, old), opened)
    }

    @Test
    fun theMenuMakesAPurposeInactiveAndActiveAgain() {
        val trip = purpose("Fake Trip")
        show()
        waitForRow(trip)

        openMenu("Fake Trip")
        compose.onNodeWithText("Rename").assertIsDisplayed()
        compose.onNodeWithText("Delete").assertIsDisplayed()
        compose.onNodeWithText("Make active").assertDoesNotExist()
        compose.onNodeWithText("Make inactive").performClick()
        compose.waitUntil(10_000) { stored().single().active.not() }
        val inactiveRow = hasTestTag("purposeRow_$trip") and hasText("Inactive")
        compose.waitUntil(10_000) { compose.onAllNodes(inactiveRow).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Active purposes").assertDoesNotExist()
        assertTrue(opened.isEmpty())

        openMenu("Fake Trip")
        compose.onNodeWithText("Make inactive").assertDoesNotExist()
        compose.onNodeWithText("Make active").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(inactiveRow).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Active purposes").assertIsDisplayed()
        assertTrue(stored().single().active)
    }

    @Test
    fun deleteAsksFirstAndCancelKeepsThePurpose() {
        val trip = purpose("Fake Trip")
        show()
        waitForRow(trip)

        openMenu("Fake Trip")
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete purpose?").assertIsDisplayed()
        compose.onNodeWithText("\"Fake Trip\" will be deleted. No expense is deleted.").assertIsDisplayed()
        assertEquals(1, stored().size)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Delete purpose?").assertDoesNotExist()
        assertEquals(1, stored().size)

        openMenu("Fake Trip")
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete").performClick()
        waitForRow(trip, present = false)
        compose.waitUntil(10_000) { "Purpose deleted" in kit.shown }
        compose.onNodeWithText("No purposes yet").assertIsDisplayed()
        assertTrue(stored().isEmpty())
    }

    @Test
    fun aUsedPurposeStaysAfterTheConfirmation() {
        val trip = purpose("Fake Trip")
        runBlocking {
            kit.expense(
                kit.account("Test Bank", AccountType.SAVINGS), 1_000, kit.category("Test Food"), kit.at(11, 3), purpose = trip,
            )
        }
        show()
        waitForRow(trip)

        openMenu("Fake Trip")
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete").performClick()

        compose.waitUntil(10_000) {
            "This is used by an expense or bill, now or in History. Make it inactive instead." in kit.shown
        }
        compose.onNodeWithTag("purposeRow_$trip").assertIsDisplayed()
        assertEquals(1, stored().size)
    }

    @Test
    fun eachMenuItemCallsItsOwnAction() {
        val calls = mutableListOf<String>()
        setContent {
            PurposeMenu(
                Purpose(id = 1, name = "Fake Trip"),
                onRename = { calls += "rename" },
                onSetActive = { calls += "active=$it" },
                onDelete = { calls += "delete" },
            )
        }

        listOf("Rename", "Make inactive", "Delete").forEach {
            openMenu("Fake Trip")
            compose.onNodeWithText(it).performClick()
            compose.onNodeWithText(it).assertDoesNotExist()
        }

        assertEquals(listOf("rename", "active=false", "delete"), calls)
    }

    @Test
    fun aLongNameAtTheLargestFontIsNotCut() {
        val name = "Repairs of the upstairs bathroom and the kitchen after rains" // 60 characters
        val id = purpose(name)
        show(fontScale = 2f)
        waitForRow(id)

        val layout = layoutOf(compose.onNode(hasText(name), useUnmergedTree = true))
        assertTrue(layout.lineCount > 1)
        assertFalse(layout.hasVisualOverflow)
        assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
        compose.onNodeWithContentDescription("More actions for $name").assertIsDisplayed()
        rowWith(id, "No expenses yet").assertIsDisplayed()
    }
}
