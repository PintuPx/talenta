package com.homebudget.app.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import org.robolectric.shadows.ShadowDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose test of the category panel (grid and typing modes), run on the JVM via Robolectric. */
@RunWith(AndroidJUnit4::class)
class CategoryPanelComposeTest {

    @get:Rule val compose = createComposeRule()

    private val food = Category(1, "Food", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 0)
    private val groceries = Category(2, "Groceries", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 0, parentId = 1)
    private val travel = Category(3, "Travel", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 1)
    private val all = listOf(food, groceries, travel)
    private val snacks = Category(4, "Snacks", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 0, parentId = 1)
    private var dismissed = false

    private var selected: Category? = null
    private var created: String? = null

    private fun show(
        usage: Map<Long, CategoryUsage>,
        canCreate: Boolean = true,
        selectedId: Long? = null,
        categories: List<Category> = all,
    ) {
        selected = null
        created = null
        dismissed = false
        compose.setContent {
            var query by remember { mutableStateOf("") }
            AppTheme {
                CategoryPanel(
                    categories = categories,
                    kind = CategoryKind.EXPENSE,
                    usage = usage,
                    selectedId = selectedId,
                    query = query,
                    onQueryChange = { query = it },
                    onSelect = { selected = it },
                    onCreate = if (canCreate) ({ created = it }) else null,
                    onManage = null,
                    onDismiss = { dismissed = true },
                )
            }
        }
    }

    private val used = mapOf(2L to CategoryUsage(100, 1))

    @Test
    fun opensOnRecentWhenSomethingWasUsed() {
        show(used)
        compose.onNodeWithContentDescription("Groceries, in Food").assertExists()
        compose.onNodeWithText("Travel").assertDoesNotExist()
    }

    @Test
    fun opensOnDefaultWhenNothingWasUsed() {
        show(emptyMap())
        compose.onNodeWithText("Travel").assertExists()
        compose.onNodeWithText("Food ›").assertExists()
        compose.onNodeWithText("Groceries").assertDoesNotExist()
    }

    @Test
    fun defaultOpensAMainGroupWithAllFirstThenItsGroups() {
        show(emptyMap())
        compose.onNodeWithText("Food ›").performClick()
        compose.onNodeWithText("All Food").assertExists()
        compose.onNodeWithText("Groceries").assertExists()
        compose.onNodeWithText("Travel").assertDoesNotExist()
        compose.onNodeWithText("Food").assertExists()
        compose.onNodeWithContentDescription("Back to main groups").assertExists()
        compose.onNodeWithText("Choose category").assertDoesNotExist()
    }

    @Test
    fun selectingAGroupInDefaultCallsOnSelect() {
        show(emptyMap())
        compose.onNodeWithText("Food ›").performClick()
        compose.onNodeWithText("Groceries").performClick()
        compose.runOnIdle { assertEquals(groceries, selected) }
    }

    @Test
    fun allMainSelectsTheMainGroup() {
        show(emptyMap())
        compose.onNodeWithText("Food ›").performClick()
        compose.onNodeWithText("All Food").performClick()
        compose.runOnIdle { assertEquals(food, selected) }
    }

    @Test
    fun aMainWithoutGroupsIsSelectedAtOnce() {
        show(emptyMap())
        compose.onNodeWithText("Travel").performClick()
        compose.runOnIdle { assertEquals(travel, selected) }
    }

    @Test
    fun headerArrowGoesBackToMainGroups() {
        show(emptyMap())
        compose.onNodeWithText("Food ›").performClick()
        compose.onNodeWithContentDescription("Back to main groups").performClick()
        compose.onNodeWithText("Food ›").assertExists()
        compose.onNodeWithText("Travel").assertExists()
        compose.onNodeWithText("Choose category").assertExists()
    }

    /** The phone's Back goes to the panel's dialog window, which owns the back dispatcher. */
    @Suppress("DEPRECATION")
    private fun phoneBack() {
        compose.waitForIdle()
        compose.runOnUiThread { ShadowDialog.getLatestDialog().onBackPressed() }
    }

    @Test
    fun systemBackGoesUpThenClosesThePanel() {
        show(emptyMap())
        compose.onNodeWithText("Food ›").performClick()
        phoneBack()
        compose.waitForIdle()
        compose.runOnIdle { assertFalse("dismissed early", dismissed) }
        compose.onNodeWithText("Travel").assertExists()
        compose.runOnIdle { assertFalse(dismissed) }
        phoneBack()
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test
    fun editingAGroupOpensDefaultOnItsMainWithTheGroupTicked() {
        show(emptyMap(), selectedId = 2, categories = all + snacks)
        compose.onNodeWithText("All Food").assertExists()
        compose.onNodeWithText("✓ Groceries").assertExists()
        compose.onNodeWithText("Snacks").assertExists()
    }

    @Test
    fun mainGroupViewTicksTheParentOfTheSelectedGroup() {
        show(emptyMap(), selectedId = 2)
        compose.onNodeWithContentDescription("Back to main groups").performClick()
        compose.onNodeWithText("✓ Food ›").assertExists()
    }

    @Test
    fun openMainGroupSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            AppTheme {
                CategoryPanel(
                    categories = all,
                    kind = CategoryKind.EXPENSE,
                    usage = emptyMap(),
                    selectedId = null,
                    query = "",
                    onQueryChange = {},
                    onSelect = {},
                    onCreate = null,
                    onManage = null,
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Food ›").performClick()
        compose.onNodeWithText("All Food").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("All Food").assertExists()
        compose.onNodeWithContentDescription("Back to main groups").assertExists()
    }

    @Test
    fun recentTabSaysSoWhenEmpty() {
        show(emptyMap())
        compose.onNodeWithText("Recent").performClick()
        compose.onNodeWithText("Nothing used yet in this space").assertExists()
    }

    @Test
    fun tabsSwitchBetweenRecentAndDefault() {
        show(used)
        compose.onNodeWithText("Default").performClick()
        compose.onNodeWithText("Travel").assertExists()
        compose.onNodeWithText("Recent").performClick()
        compose.onNodeWithText("Travel").assertDoesNotExist()
    }

    @Test
    fun tappingAGridCellSelectsIt() {
        show(used)
        compose.onNodeWithText("Groceries").performClick()
        compose.runOnIdle { assertEquals(groceries, selected) }
    }

    @Test
    fun keyboardButtonShowsTheSearchField() {
        show(used)
        compose.onNodeWithContentDescription("Type to search").performClick()
        compose.onNodeWithText("Search categories").assertExists()
        compose.onNodeWithContentDescription("Show category grid").assertExists()
    }

    @Test
    fun typingFiltersAndSelecting() {
        show(used)
        compose.onNodeWithContentDescription("Type to search").performClick()
        compose.onNodeWithText("Search categories").performTextInput("trav")
        compose.onNodeWithText("Travel").assertExists()
        compose.onNodeWithText("Food › Groceries").assertDoesNotExist()

        compose.onNodeWithText("Travel").performClick()
        compose.runOnIdle { assertEquals(travel, selected) }
    }

    @Test
    fun createRowAppearsOnlyWithoutAnExactMatchAndUsesTrimmedText() {
        show(used)
        compose.onNodeWithContentDescription("Type to search").performClick()
        compose.onNodeWithText("Search categories").performTextInput("Travel")
        compose.onNodeWithText("Create \"Travel\"").assertDoesNotExist()

        compose.onNodeWithText("Search categories").performTextInput("s  ")
        compose.onNodeWithText("Create \"Travels\"").assertExists()
        compose.onNodeWithText("Similar: Travel").assertExists()
        compose.onNodeWithText("Create \"Travels\"").performClick()
        compose.runOnIdle { assertEquals("Travels", created); assertNull(selected) }
    }

    @Test
    fun noCreateRowWhenCreatingIsNotOffered() {
        show(used, canCreate = false)
        compose.onNodeWithContentDescription("Type to search").performClick()
        compose.onNodeWithText("Search categories").performTextInput("zzz")
        compose.onNodeWithText("Create \"zzz\"").assertDoesNotExist()
        compose.onNodeWithText("No matching category").assertExists()
    }

    @Test
    fun gridButtonReturnsToTheGrid() {
        show(used)
        compose.onNodeWithContentDescription("Type to search").performClick()
        compose.onNodeWithContentDescription("Show category grid").performClick()
        compose.onNodeWithText("Recent").assertExists()
        compose.onNodeWithContentDescription("Type to search").assertExists()
    }
}
