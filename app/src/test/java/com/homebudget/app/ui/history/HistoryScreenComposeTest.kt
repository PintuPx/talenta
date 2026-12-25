package com.homebudget.app.ui.history

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.EntryHistory
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.history.HistoryFilter
import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.domain.history.HistoryList
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.history.HistoryMember
import com.homebudget.app.domain.history.HistoryRepository
import com.homebudget.app.domain.history.HistoryVersion
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.theme.AppTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The History list, its filter sheet and its empty states (made-up data). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h3000dp")
class HistoryScreenComposeTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 23)
    private var opened: Pair<String, String>? = null
    private var cleared = 0
    private var applied: Triple<String?, LocalDate?, LocalDate?>? = null
    private var closed = 0

    private val viewModels = TestViewModels()

    @After
    fun tearDown() = viewModels.clear()

    /** Each entry's flow stays silent until the test emits to it. */
    private class SilentHistory : HistoryRepository {
        private val entries = mutableMapOf<String, MutableSharedFlow<EntryHistory?>>()

        fun entry(uid: String) = entries.getOrPut(uid) { MutableSharedFlow(extraBufferCapacity = 1) }

        override fun observeEntity(entityType: String, entityUid: String): Flow<EntryHistory?> = entry(entityUid)

        override fun observeList(filter: HistoryFilter, pages: Flow<Int>): Flow<HistoryList> = flowOf(HistoryList())

        override fun observeMembers(): Flow<List<HistoryMember>> = flowOf(emptyList())
    }

    private fun entryHistory(uid: String = "uid-1") = EntryHistory(
        entityType = "account",
        entityUid = uid,
        label = "Fake entry",
        versions = listOf(
            HistoryVersion(
                id = 1, version = 2, member = "You", whenLabel = "Today",
                changes = listOf(HistoryChange("Name", "Old", "New")), marker = HistoryMarker.NORMAL, status = "APPROVED",
            ),
        ),
    )

    private fun showEntry(entry: EntryHistory?) {
        compose.setContent { AppTheme { EntryHistoryContent(entry, onBack = {}) } }
    }

    private fun assertEntryLoading() {
        compose.onNodeWithTag("history_loading").assertIsDisplayed()
        compose.onNodeWithText("History · Entry").assertIsDisplayed()
        compose.onNodeWithText("No history is available.").assertDoesNotExist()
    }

    private fun millis(day: LocalDate) = day.atTime(10, 42).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun time(day: LocalDate) =
        Instant.ofEpochMilli(millis(day)).atZone(ZoneId.systemDefault()).toLocalTime().format(DateFormats.time)

    private fun row(
        id: Long,
        kind: HistoryKind = HistoryKind.EXPENSE,
        day: LocalDate = today,
        changes: List<HistoryChange> = listOf(HistoryChange("Name", "Old", "New")),
        amount: String? = null,
        marker: HistoryMarker = HistoryMarker.NORMAL,
    ) = AdminHistoryRow(
        id = id, entityType = "account", entityUid = "uid-$id", entryLabel = "Fake entry $id", member = "You",
        whenLabel = "", dateKey = day.toString(), version = 3, changes = changes, marker = marker, status = "APPROVED",
        kind = kind, createdAt = millis(day), amount = amount,
    )

    private fun state(vararg rows: AdminHistoryRow, filter: HistoryFilter = HistoryFilter()) =
        HistoryState(HistoryList(rows.toList(), loading = false), filter)

    private fun show(state: HistoryState, fontScale: Float? = null) {
        compose.setContent {
            AppTheme {
                val content = @androidx.compose.runtime.Composable {
                    HistoryContent(
                        state = state,
                        onBack = {},
                        onOpenEntry = { type, uid -> opened = type to uid },
                        onKind = {},
                        onApplyFilter = { _, _, _ -> },
                        onClearFilters = { cleared++ },
                        onLoadMore = {},
                        today = today,
                    )
                }
                if (fontScale == null) {
                    content()
                } else {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { content() }
                }
            }
        }
    }

    private fun showSheet(members: List<HistoryMember>, memberId: String? = null) {
        compose.setContent {
            AppTheme {
                HistoryFilterSheetContent(
                    members = members,
                    memberId = memberId,
                    from = null,
                    to = null,
                    today = today,
                    onApply = { member, from, to -> applied = Triple(member, from, to) },
                    onClose = { closed++ },
                )
            }
        }
    }

    private val two = listOf(HistoryMember("me", "You"), HistoryMember("a", "Alice"))

    @Test
    fun everyKindHasItsOwnLabelReadInTheRowsOrder() {
        val rows = HistoryKind.entries.mapIndexed { index, kind -> row(index + 1L, kind) }
        show(state(*rows.toTypedArray()))

        rows.forEach {
            val spoken = "${historyKindLabel(it.kind)}, ${it.entryLabel}, Name changed, You, ${time(today)}"
            compose.onNodeWithTag("history_row_${it.id}").assert(hasContentDescription(spoken))
        }
        assertEquals(HistoryKind.entries.size, HistoryKind.entries.map(::historyKindLabel).toSet().size)
    }

    @Test
    fun aDeletedVoucherRewardProgramStockOrShoppingItemSaysOnlyDeleted() {
        val names = mapOf(
            HistoryKind.VOUCHER to "Voucher", HistoryKind.REWARD_PROGRAM to "Reward program",
            HistoryKind.STOCK_ITEM to "Stock item", HistoryKind.SHOPPING_ITEM to "Shopping item",
        )
        val rows = names.keys.mapIndexed { index, kind ->
            row(index + 1L, kind, changes = emptyList(), marker = HistoryMarker.DELETED)
        }
        show(state(*rows.toTypedArray()))

        rows.forEach {
            compose.onNodeWithTag("history_row_${it.id}")
                .assert(hasContentDescription("${names[it.kind]}, Deleted, ${it.entryLabel}, You, ${time(today)}"))
        }
    }

    @Test
    fun aRowShowsStateAmountAndTwoChangesButNoVersion() {
        val changes = listOf("Amount", "Category", "Note", "Payee").map { HistoryChange(it, "1", "2") }
        show(state(row(1, changes = changes, amount = "₹1,250.00", marker = HistoryMarker.DELETED)))

        compose.onNodeWithTag("history_row_1").assert(
            hasContentDescription(
                "Expense, Deleted, Fake entry 1, ₹1,250.00, Amount changed · Category changed · +2 more changes, " +
                    "You, ${time(today)}",
            ),
        )
        compose.onAllNodesWithText("version", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("version", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun rowsAreGroupedUnderTodayYesterdayAndTheDate() {
        val older = today.minusDays(5)
        show(state(row(1), row(2, day = today.minusDays(1)), row(3, day = older)))

        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithText("Yesterday").assertIsDisplayed()
        compose.onNodeWithText(older.format(DateFormats.dayHeader)).assertIsDisplayed()
    }

    @Test
    fun tappingARowOpensThatEntry() {
        show(state(row(7)))

        compose.onNodeWithTag("history_row_7").performClick()

        assertEquals("account" to "uid-7", opened)
    }

    @Test
    fun theFilterButtonSaysHowManyFiltersAreActiveAndOpensTheSheet() {
        show(state(row(1), filter = HistoryFilter(memberId = "a", from = today)))

        compose.onNodeWithContentDescription("Filter history, 2 filters active").performClick()

        compose.onNodeWithTag("history_filter_sheet").assertExists()
    }

    @Test
    fun nothingAppliesUntilApplyFiltersIsTapped() {
        showSheet(two)

        compose.onNodeWithText("Alice").performClick()
        compose.onNodeWithText("Last 7 days").performClick()
        assertNull(applied)
        compose.onNodeWithText("Apply filters").performClick()

        assertEquals(Triple("a", today.minusDays(6), null), applied)
    }

    @Test
    fun clearResetsTheSheetAndAlsoWaitsForApply() {
        showSheet(two, memberId = "a")

        compose.onNodeWithTag("history_filter_clear").performClick()
        assertNull(applied)
        compose.onNodeWithText("Apply filters").performClick()

        assertEquals(Triple(null, null, null), applied)
    }

    @Test
    fun closingTheSheetAppliesNothing() {
        showSheet(two)

        compose.onNodeWithText("Alice").performClick()
        compose.onNodeWithContentDescription("Close").performClick()

        assertEquals(1, closed)
        assertNull(applied)
    }

    @Test
    fun aChangeOfSpaceClosesTheSheetAndDropsItsChoices() {
        val state = mutableStateOf(HistoryState(HistoryList(listOf(row(1)), loading = false), members = two))
        compose.setContent {
            AppTheme {
                HistoryContent(
                    state = state.value,
                    onBack = {},
                    onOpenEntry = { _, _ -> },
                    onKind = {},
                    onApplyFilter = { member, from, to -> applied = Triple(member, from, to) },
                    onClearFilters = {},
                    onLoadMore = {},
                    today = today,
                )
            }
        }
        compose.onNodeWithTag("history_filter_button").performClick()
        compose.onNodeWithText("Alice").performClick()
        compose.onNodeWithText("Last 7 days").performClick()

        state.value = state.value.copy(list = state.value.list.copy(privateSpace = true))

        compose.onNodeWithTag("history_filter_sheet").assertDoesNotExist()
        compose.onNodeWithTag("history_filter_button").performClick()
        compose.onNodeWithText("Apply filters").performClick()
        assertEquals(Triple(null, null, null), applied)
    }

    @Test
    fun withOnePersonThereIsNoMemberFilter() {
        showSheet(listOf(HistoryMember("me", "You")))

        compose.onNodeWithText("Member").assertDoesNotExist()
        compose.onNodeWithText("All members").assertDoesNotExist()
        compose.onNodeWithText("Date range").assertExists()
    }

    @Test
    fun withNothingRecordedItSaysThereIsNoHistoryYet() {
        show(state())

        compose.onNodeWithText("No history yet").assertIsDisplayed()
        compose.onNodeWithText("Changes to your accounts and transactions will appear here.").assertIsDisplayed()
    }

    @Test
    fun withOnlyAKindChosenItSuggestsAnotherType() {
        show(state(filter = HistoryFilter(kind = HistoryKind.BILL)))

        compose.onNodeWithText("No matching history").assertIsDisplayed()
        compose.onNodeWithText("Try another type.").assertIsDisplayed()
        compose.onNodeWithText("Clear filters").assertDoesNotExist()
    }

    @Test
    fun withAMemberOrDateFilterItOffersToClearThem() {
        show(state(filter = HistoryFilter(kind = HistoryKind.BILL, memberId = "a")))

        compose.onNodeWithText("Try changing the member or date range.").assertIsDisplayed()
        compose.onNodeWithText("Clear filters").performClick()

        assertEquals(1, cleared)
    }

    @Test
    fun theFirstLoadShowsPlaceholders() {
        show(HistoryState())

        compose.onNodeWithTag("history_loading").assertIsDisplayed()
    }

    @Test
    fun largeTextStillShowsTheChipsAndTheRow() {
        show(state(row(1)), fontScale = 2f)

        compose.onNodeWithTag("history_kind_ALL").assertIsDisplayed()
        compose.onNodeWithTag("history_row_1").assertIsDisplayed()
    }

    @Test
    fun aLoadingEntryShowsPlaceholdersAndDoesNotSayThereIsNoHistory() {
        showEntry(EntryHistory("account", "uid-1", label = "", versions = emptyList(), loading = true))

        assertEntryLoading()
    }

    @Test
    fun aLoadedEntryWithNoHistorySaysSo() {
        showEntry(null)

        compose.onNodeWithText("No history is available.").assertIsDisplayed()
        compose.onNodeWithTag("history_loading").assertDoesNotExist()
    }

    @Test
    fun aLoadedEntryShowsItsVersions() {
        showEntry(entryHistory())

        compose.onNodeWithText("History · Fake entry").assertIsDisplayed()
        compose.onNodeWithText("Version 2 · You · Today").assertIsDisplayed()
        compose.onNodeWithText("Old → New").assertIsDisplayed()
        compose.onNodeWithText("No history is available.").assertDoesNotExist()
        compose.onNodeWithTag("history_loading").assertDoesNotExist()
    }

    @Test
    fun theEntryScreenIsLoadingUntilItsHistoryArrives() {
        val history = SilentHistory()
        val viewModel = viewModels.track(HistoryViewModel(history))
        compose.setContent {
            AppTheme { EntryHistoryScreen("account", "uid-1", onBack = {}, viewModel = viewModel) }
        }

        assertEntryLoading()
        compose.runOnIdle { history.entry("uid-1").tryEmit(null) }

        compose.onNodeWithText("No history is available.").assertIsDisplayed()
    }

    @Test
    fun anotherEntryDoesNotKeepShowingTheEarlierOne() {
        val history = SilentHistory()
        val viewModel = viewModels.track(HistoryViewModel(history))
        val uid = mutableStateOf("uid-1")
        compose.setContent {
            AppTheme { EntryHistoryScreen("account", uid.value, onBack = {}, viewModel = viewModel) }
        }
        compose.runOnIdle { history.entry("uid-1").tryEmit(entryHistory()) }
        compose.onNodeWithText("History · Fake entry").assertIsDisplayed()

        uid.value = "uid-2"

        assertEntryLoading()
        compose.onNodeWithText("Version 2 · You · Today").assertDoesNotExist()
    }
}
