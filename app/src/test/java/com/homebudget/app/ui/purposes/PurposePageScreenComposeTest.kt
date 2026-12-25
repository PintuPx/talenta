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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.ui.MethodPurposeKit
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.DateFormats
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
import java.time.LocalDate
import java.time.ZoneOffset

/** The page of one purpose on screen (made-up data, amounts stored in paise). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h2000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes for the large font tests
class PurposePageScreenComposeTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var kit: MethodPurposeKit
    private lateinit var vm: PurposePageViewModel
    private val opened = mutableListOf<Long>()
    private var backs = 0

    private data class Trip(val id: Long, val travel: Long, val shoppingRefund: Long)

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

    /**
     * October: Transport 1,200.00 and Travel 4,000.00. November: 900.00 with lines Food 600.00 and Gifts 300.00,
     * a Gifts refund of 300.00 and a Shopping refund of 500.00.
     */
    private fun trip(): Trip = runBlocking {
        val bank = kit.account("Test Bank", AccountType.SAVINGS)
        val transport = kit.category("Test Transport")
        val travel = kit.category("Test Travel")
        val food = kit.category("Test Food")
        val gifts = kit.category("Test Gifts")
        val shopping = kit.category("Test Shopping")
        val id = kit.purpose("Munnar Trip")
        kit.expense(bank, 120_000, transport, kit.at(10, 12), purpose = id)
        val travelId = kit.expense(bank, 400_000, travel, kit.at(10, 13), purpose = id)
        kit.expense(
            bank, 90_000, null, kit.at(11, 26), purpose = id,
            lines = listOf(
                ExpenseLine(item = "Snacks", categoryId = food, amount = 60_000),
                ExpenseLine(item = "Souvenir", categoryId = gifts, amount = 30_000),
            ),
        )
        kit.expense(bank, 30_000, gifts, kit.at(11, 27), purpose = id, refund = true)
        val refundId = kit.expense(bank, 50_000, shopping, kit.at(11, 28), purpose = id, refund = true)
        Trip(id, travelId, refundId)
    }

    private fun emptyPurpose(name: String = "Fake Trip"): Long = runBlocking { kit.purpose(name) }

    private fun setContent(fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                AppTheme { content() }
            }
        }
    }

    private fun show(id: Long, fontScale: Float = 1f) {
        vm = kit.viewModels.track(
            PurposePageViewModel(
                SavedStateHandle(mapOf("id" to id)), kit.purposes, kit.transactions, kit.categories,
                kit.repos.expenseFamily, kit.messages, kit.space,
            ),
        )
        setContent(fontScale) { PurposePageScreen(onBack = { backs++ }, onOpenExpense = { opened += it }, viewModel = vm) }
        compose.waitUntil(10_000) { !vm.state.value.loading }
        compose.waitForIdle()
    }

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertNet(text: String) =
        compose.onNodeWithTag("purposeNet", useUnmergedTree = true).assertTextEquals(text)

    /** A "By category" line: it has no click action, unlike an expense row with the same name and amount. */
    private fun categoryLine(name: String, amount: String) =
        compose.onNode(hasText(name) and hasText(amount) and !hasClickAction())

    private fun expenseRow(title: String, amount: String) =
        compose.onNode(hasText(title) and hasText(amount) and hasClickAction())

    private fun dateMode(label: String) = compose.onNode(hasText(label) and isSelectable())

    private fun date(month: Int, day: Int): String = LocalDate.of(2026, month, day).format(DateFormats.date)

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
            val loading = viewModels.track(
                PurposePageViewModel(
                    SavedStateHandle(mapOf("id" to 1L)), PurposeRepository(db, clock, repos.writer, space),
                    repos.transactions(space), repos.categories(space), repos.expenseFamily, UserMessages(), space,
                ),
            )
            setContent(1f) { PurposePageScreen(onBack = {}, onOpenExpense = {}, viewModel = loading) }

            compose.onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate),
            ).assertExists()
            compose.onNodeWithText("Not found").assertDoesNotExist()
            compose.onNodeWithText("No expenses yet").assertDoesNotExist()
        } finally {
            executor.release()
            viewModels.clear()
            db.close()
            executor.shutdown()
        }
    }

    @Test
    fun aFailedLoadShowsTheError() {
        val trip = trip()
        // A value the app cannot read makes the load fail.
        kit.db.openHelper.writableDatabase.execSQL("UPDATE transactions SET type = 'BROKEN'")

        show(trip.id)

        compose.onNodeWithText("Something went wrong").assertIsDisplayed()
        compose.onNodeWithText("Could not load the purpose").assertIsDisplayed()
        compose.onNodeWithText("Date range").assertDoesNotExist()
    }

    @Test
    fun theNetCostIsShownWithSpentAndRefunds() {
        show(trip().id)

        compose.onNodeWithText("Munnar Trip").assertIsDisplayed()
        compose.onNodeWithText("Purpose details").assertIsDisplayed()
        compose.onNodeWithText("Net cost").assertIsDisplayed()
        assertNet("₹5,300.00")
        compose.onNodeWithText("Spent ₹6,100.00 · Refunds ₹800.00").assertIsDisplayed()
    }

    @Test
    fun byCategoryShowsEveryLineAlsoAtAndBelowZero() {
        show(trip().id)

        compose.onNodeWithText("By category").assertIsDisplayed()
        val lines = listOf(
            categoryLine("Test Travel", "₹4,000.00"),
            categoryLine("Test Transport", "₹1,200.00"),
            categoryLine("Test Food", "₹600.00"),
            categoryLine("Test Gifts", "₹0.00"),
            categoryLine("Test Shopping", "−₹500.00"),
        )
        lines.forEach { it.assertIsDisplayed() }
        val tops = lines.map { top(it) }
        assertTrue("positions $tops", tops.zipWithNext().all { (above, below) -> above.value < below.value })
    }

    @Test
    fun expenseRowsMarkARefundInWordsAndOpenTheExpense() {
        val trip = trip()
        show(trip.id)

        compose.onNodeWithText("Expenses").assertIsDisplayed()
        expenseRow("Test Shopping", "₹500.00").assert(hasText("Refund")).assert(hasText(date(11, 28)))
        expenseRow("Test Travel", "₹4,000.00").assert(hasText(date(10, 13)))
        compose.onNode(hasText("Test Travel") and hasText("Refund")).assertDoesNotExist()
        compose.onNode(hasText("₹900.00") and hasClickAction())
            .assert(hasText("Test Food", substring = true))
            .assert(hasText("Test Gifts", substring = true))

        expenseRow("Test Travel", "₹4,000.00").performClick()
        expenseRow("Test Shopping", "₹500.00").performClick()
        assertEquals(listOf(trip.travel, trip.shoppingRefund), opened)
    }

    @Test
    fun anExpenseRowSaysWhoItWasFor() {
        val id = runBlocking {
            val bank = kit.account("Test Bank", AccountType.SAVINGS)
            val food = kit.category("Test Food")
            val id = kit.purpose("Fake Trip")
            val person = kit.repos.expenseFamily.addPerson("Test Person One")
            kit.expense(bank, 9_000, food, kit.at(11, 3), purpose = id, members = setOf(person))
            id
        }
        show(id)

        waitForText("${date(11, 3)} · For: Test Person One")
    }

    @Test
    fun allDatesIsSelectedAndChooseDatesAddsFromAndTo() {
        show(trip().id)

        compose.onNodeWithText("Date range").assertIsDisplayed()
        dateMode("All dates").assertIsSelected()
        dateMode("Choose dates").assertIsNotSelected()
        compose.onNodeWithText("From").assertDoesNotExist()

        dateMode("Choose dates").performClick()

        waitForText("From")
        dateMode("Choose dates").assertIsSelected()
        compose.onNodeWithText("To").assertIsDisplayed()
        compose.onNodeWithText("Clear dates").assertDoesNotExist()
        assertNet("₹5,300.00")
    }

    @Test
    fun chosenDatesShowOnlyTheirExpensesAndClearShowsAllAgain() {
        show(trip().id)
        dateMode("Choose dates").performClick()

        vm.setFrom(LocalDate.of(2026, 11, 1))
        vm.setTo(LocalDate.of(2026, 11, 30))

        waitForText("Spent ₹900.00 · Refunds ₹800.00")
        assertNet("₹100.00")
        compose.onNodeWithText(date(11, 1)).assertIsDisplayed()
        compose.onNodeWithText(date(11, 30)).assertIsDisplayed()
        compose.onNodeWithText("Test Travel").assertDoesNotExist()
        categoryLine("Test Food", "₹600.00").assertIsDisplayed()

        compose.onNodeWithText("Clear dates").performClick()

        waitForText("Spent ₹6,100.00 · Refunds ₹800.00")
        assertNet("₹5,300.00")
    }

    @Test
    fun datesWithoutAnyExpenseSaySoAndKeepTheDateChoice() {
        show(trip().id)
        dateMode("Choose dates").performClick()

        vm.setFrom(LocalDate.of(2027, 1, 1))

        waitForText("No expenses in these dates.")
        compose.onNodeWithText("No expenses").assertIsDisplayed()
        compose.onNodeWithText("No expenses yet").assertDoesNotExist()
        compose.onNodeWithText("By category").assertDoesNotExist()
        compose.onNodeWithText("Expenses").assertDoesNotExist()
        assertNet("₹0.00")

        dateMode("All dates").performClick()
        waitForText("By category")
        assertNet("₹5,300.00")
    }

    @Test
    fun aPurposeWithoutExpensesShowsNoDatesOrTotals() {
        show(emptyPurpose())

        compose.onNodeWithText("No expenses yet").assertIsDisplayed()
        compose.onNodeWithText("Choose this purpose on an expense to see it here.").assertIsDisplayed()
        compose.onNodeWithText("Date range").assertDoesNotExist()
        compose.onNodeWithText("Net cost").assertDoesNotExist()
        compose.onNodeWithContentDescription("More actions for Fake Trip").assertIsDisplayed()
    }

    @Test
    fun anInactivePurposeIsMarkedInWordsAndStillShowsItsTotals() {
        val trip = trip()
        runBlocking { kit.purposes.setActive(trip.id, false) }

        show(trip.id)

        compose.onNodeWithText("Purpose details · Inactive").assertIsDisplayed()
        assertNet("₹5,300.00")
        openMenu("Munnar Trip")
        compose.onNodeWithText("Make active").assertIsDisplayed()
    }

    @Test
    fun anUnknownPurposeIsNotFound() {
        show(999)

        compose.onNodeWithText("Not found").assertIsDisplayed()
        compose.onNodeWithText("This purpose is no longer available.").assertIsDisplayed()
        compose.onNodeWithText("Date range").assertDoesNotExist()
        compose.onNodeWithContentDescription("More actions for", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun makingItInactiveFromTheMenuMarksThePage() {
        show(trip().id)

        openMenu("Munnar Trip")
        compose.onNodeWithText("Rename").assertIsDisplayed()
        compose.onNodeWithText("Make inactive").performClick()

        waitForText("Purpose details · Inactive")
    }

    @Test
    fun deletingFromTheMenuAsksFirstAndThenLeavesThePage() {
        val id = emptyPurpose()
        show(id)

        openMenu("Fake Trip")
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete purpose?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Delete purpose?").assertDoesNotExist()
        assertEquals(0, backs)

        openMenu("Fake Trip")
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete").performClick()

        compose.waitUntil(10_000) { backs == 1 }
        assertTrue(runBlocking { kit.purposes.observePurposes().first() }.isEmpty())
    }

    @Test
    fun aLongNameIsShownInFullBelowTheBar() {
        val name = "Repairs of the upstairs bathroom and the kitchen after rains" // 60 characters
        show(emptyPurpose(name))

        compose.onAllNodesWithText(name).assertCountEquals(2)
        // The order of the two in the tree is not the order on the screen.
        val tops = List(2) { compose.onAllNodesWithText(name)[it].fetchSemanticsNode().positionInRoot.y }
        assertTrue(tops[0] != tops[1])
        val below = compose.onAllNodesWithText(name)[if (tops[0] > tops[1]) 0 else 1]
        below.assertIsDisplayed()
        val layout = layoutOf(below)
        assertTrue(layout.lineCount > 1)
        assertFalse(layout.hasVisualOverflow)
    }

    @Test
    fun atTwiceTheFontSizeThePageStaysReadable() {
        val trip = trip()
        runBlocking { kit.purposes.setActive(trip.id, false) }

        show(trip.id, fontScale = 2f)

        // The bar has no room for the second line, so the page shows it.
        compose.onAllNodesWithText("Purpose details · Inactive").assertCountEquals(1)
        compose.onNodeWithText("Purpose details · Inactive").assertIsDisplayed()
        dateMode("All dates").assertIsDisplayed()
        dateMode("Choose dates").assertIsDisplayed()
        assertNet("₹5,300.00")
        compose.onNodeWithText("Spent ₹6,100.00 · Refunds ₹800.00").assertIsDisplayed()
        categoryLine("Test Shopping", "−₹500.00").assertIsDisplayed()
        expenseRow("Test Shopping", "₹500.00").assertIsDisplayed()
    }
}
