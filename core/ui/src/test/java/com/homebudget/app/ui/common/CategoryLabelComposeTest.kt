package com.homebudget.app.ui.common

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Long category names on the tiles, and the Manage button of the panel and the sheet. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class CategoryLabelComposeTest {

    @get:Rule val compose = createComposeRule()

    private val main = Category(1, "Household maintenance", CategoryKind.EXPENSE, "home", 0xFF336699)
    private val electrical = Category(2, "Electrical supplies", CategoryKind.EXPENSE, "home", 0xFF336699, parentId = 1)
    private val plumbing = Category(3, "Plumbing and bathroom fittings", CategoryKind.EXPENSE, "home", 0xFF336699, parentId = 1)
    private val all = listOf(main, electrical, plumbing)
    private val used = mapOf(2L to CategoryUsage(200, 1), 3L to CategoryUsage(100, 1))
    private var managed = 0

    private fun panel(categories: List<Category> = all, canManage: Boolean = true, selectedId: Long? = null) {
        compose.setContent {
            AppTheme {
                CategoryPanel(
                    categories = categories, kind = CategoryKind.EXPENSE, usage = used, selectedId = selectedId,
                    query = "", onQueryChange = {}, onSelect = {}, onCreate = null,
                    onManage = if (canManage) ({ managed++ }) else null, onDismiss = {},
                )
            }
        }
    }

    private fun sheet(categories: List<Category> = all, canManage: Boolean = true) {
        compose.setContent {
            AppTheme {
                CategorySheet(
                    categories = categories, selectedId = null, onSelect = {},
                    onManage = if (canManage) ({ managed++ }) else null, onDismiss = {},
                )
            }
        }
    }

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results) }
        return results.single()
    }

    /** Every character of [text] is drawn: nothing was cut off or replaced by "…". */
    private fun assertNotCut(text: String) {
        val result = layout(text)
        val last = result.lineCount - 1
        assertFalse("$text is ellipsized", result.isLineEllipsized(last))
        assertEquals("$text is cut", text.length, result.getLineEnd(last, visibleEnd = false))
    }

    @Test
    fun recentTilesOfOneMainGroupAreToldApartByTheGroupName() {
        panel()
        compose.onNodeWithText("Electrical supplies", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Plumbing and bathroom fittings", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Electrical supplies, in Household maintenance").assertExists()
        compose.onNodeWithContentDescription("Plumbing and bathroom fittings, in Household maintenance").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h1200dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes, so a large font really is large
    fun aRecentTileShowsTheGroupNameInFullAtALargeFont() {
        RuntimeEnvironment.setFontScale(2f)
        panel()
        assertNotCut("Electrical supplies")
    }

    @Test
    @Config(qualifiers = "w320dp-h1200dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theDefaultGridWrapsLongNamesInsteadOfCuttingThem() {
        RuntimeEnvironment.setFontScale(2f)
        panel(selectedId = 3)
        compose.onNodeWithText("Default").performClick()
        assertNotCut("All Household maintenance")
        assertNotCut("✓ Plumbing and bathroom fittings")
        assertTrue(layout("All Household maintenance").lineCount > 1)
        compose.onNodeWithContentDescription("Electrical supplies, in Household maintenance").assertExists()
    }

    @Test
    fun theManageButtonOfThePanelIsAnIconWithALabel() {
        panel()
        compose.onNodeWithText("Manage").assertDoesNotExist()
        compose.onNodeWithContentDescription("Manage categories")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, managed) }
    }

    @Test
    fun theManageButtonOfTheSheetIsAnIconWithALabel() {
        sheet()
        compose.onNodeWithText("Manage").assertDoesNotExist()
        compose.onNodeWithContentDescription("Manage categories")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, managed) }
    }

    @Test
    fun anEmptyPanelNamesTheManageButton() {
        panel(categories = emptyList())
        compose.onNodeWithText("Default").performClick()
        compose.onNodeWithText("No active categories of this type. Tap Manage categories to add one.").assertExists()
    }

    @Test
    fun anEmptyPanelWithoutManageDoesNotMentionIt() {
        panel(categories = emptyList(), canManage = false)
        compose.onNodeWithText("Default").performClick()
        compose.onNodeWithText("No active categories of this type.").assertExists()
        compose.onNodeWithContentDescription("Manage categories").assertDoesNotExist()
    }

    @Test
    fun anEmptySheetNamesTheManageButtonOnlyWhereThereIsOne() {
        sheet(categories = emptyList())
        compose.onNodeWithText("No active categories of this type. Tap Manage categories to add one.").assertExists()
    }

    @Test
    fun anEmptySheetWithoutManageDoesNotMentionIt() {
        sheet(categories = emptyList(), canManage = false)
        compose.onNodeWithText("No active categories of this type.").assertExists()
        compose.onNodeWithContentDescription("Manage categories").assertDoesNotExist()
    }
}
