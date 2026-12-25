package com.homebudget.app.ui.categories

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.common.movedItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The rearrange list: drag handles are labelled and the Move up / Move down actions reorder the draft. */
@RunWith(AndroidJUnit4::class)
class CategoriesRearrangeComposeTest {
    @get:Rule val compose = createComposeRule()

    private val food = Category(1, "Food", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 0)
    private val travel = Category(2, "Travel", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 1)
    private val old = Category(3, "Old", CategoryKind.EXPENSE, "home", 0xFF336699, sortOrder = 2, active = false)

    private var openedGroups: Long? = null

    private fun show(counts: Map<Long, Int> = emptyMap()) {
        openedGroups = null
        compose.setContent {
            var ids by remember { mutableStateOf(listOf(1L, 2L, 3L)) }
            val byId = listOf(food, travel, old).associateBy { it.id }
            AppTheme {
                RearrangeList(
                    items = ids.map { byId.getValue(it) },
                    groupCounts = counts,
                    onMove = { from, to -> ids = ids.movedItem(from, to) },
                    onMoveUp = { id -> val i = ids.indexOf(id); ids = ids.movedItem(i, i - 1) },
                    onMoveDown = { id -> val i = ids.indexOf(id); ids = ids.movedItem(i, i + 1) },
                    onOpenGroups = { openedGroups = it },
                )
            }
        }
    }

    private fun row(text: String): SemanticsNodeInteraction =
        compose.onNode(hasAnyDescendant(hasText(text)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions), useUnmergedTree = true)

    private fun actions(node: SemanticsNodeInteraction): List<CustomAccessibilityAction> =
        node.fetchSemanticsNode().config[SemanticsActions.CustomActions]

    private fun run(node: SemanticsNodeInteraction, label: String) {
        val action = actions(node).first { it.label == label }
        compose.runOnIdle { action.action() }
    }

    private fun rowTexts() = listOf("Food", "Travel", "Old (archived)").sortedBy { text ->
        compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
    }

    @Test
    fun handlesAreLabelledAndArchivedRowsAreMarked() {
        show()
        compose.onNodeWithContentDescription("Drag to move Food").assertExists()
        compose.onNodeWithText("Old (archived)").assertExists()
    }

    @Test
    fun moveUpOffersOnlyWhatIsPossible() {
        show()
        val food = row("Food")
        assertEquals(listOf("Move down"), actions(food).map { it.label })
        assertEquals(listOf("Move up"), actions(row("Old (archived)")).map { it.label })
        assertEquals(listOf("Move up", "Move down"), actions(row("Travel")).map { it.label })
    }

    @Test
    fun moveUpActionReordersTheList() {
        show()
        run(row("Travel"), "Move up")
        compose.waitForIdle()
        assertEquals(listOf("Travel", "Food", "Old (archived)"), rowTexts())
    }

    @Test
    fun moveDownActionReordersTheList() {
        show()
        run(row("Food"), "Move down")
        compose.waitForIdle()
        assertEquals(listOf("Travel", "Food", "Old (archived)"), rowTexts())
    }

    @Test
    fun theGroupsButtonOpensThatMainGroup() {
        show(mapOf(2L to 3))
        compose.onNodeWithText("Groups (3)").performClick()
        assertEquals(2L, openedGroups)
    }
}
