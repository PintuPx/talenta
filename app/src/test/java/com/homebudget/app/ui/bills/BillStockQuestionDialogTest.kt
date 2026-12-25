package com.homebudget.app.ui.bills

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.inventory.StockQuestionLine
import com.homebudget.app.domain.inventory.StockUnit
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The "Add items to stock?" dialog on its own. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h800dp")
class BillStockQuestionDialogTest {
    @get:Rule val compose = createComposeRule()

    private var ticked by mutableStateOf(emptySet<Int>())
    private var added = 0
    private var skipped = 0
    private var dismissed = 0

    private val sentence = "Both buttons save your bill changes."

    private fun lines(count: Int) = List(count) { StockQuestionLine(it, "Item $it", 1_000, StockUnit.KG) }

    private fun show(lines: List<StockQuestionLine>) {
        compose.setContent {
            AppTheme {
                BillStockQuestionDialog(
                    lines = lines,
                    ticked = ticked,
                    onToggle = { ticked = if (it in ticked) ticked - it else ticked + it },
                    onSelectNone = { ticked = emptySet() },
                    onSelectAll = { ticked = lines.mapTo(HashSet()) { it.index } },
                    onAdd = { added++ },
                    onSkip = { skipped++ },
                    onDismiss = { dismissed++ },
                )
            }
        }
    }

    private fun row(index: Int) = compose.onNodeWithTag("stockQuestionLine-$index")
    private fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
    private fun assertCount(text: String) = compose.onNodeWithTag("stockQuestionCount").assertTextEquals(text)

    @Test
    fun nothingIsTickedAtFirstAndSingleTicksAreCounted() {
        show(listOf(StockQuestionLine(1, "Sugar", 1_000, StockUnit.KG), StockQuestionLine(3, "Salt", null, null)))

        compose.onNodeWithText("Add items to stock?").assertIsDisplayed()
        compose.onNodeWithText(sentence).assertIsDisplayed()
        row(1).assertIsOff().assertTextContains("Sugar · 1 kg")
        row(3).assertIsOff().assertTextContains("Salt")
        assertCount("0 of 2 selected")
        compose.onNodeWithTag("stockQuestionAdd").assertIsNotEnabled().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Tick at least one item first"),
        )

        row(3).performScrollTo().performClick()
        row(3).assertIsOn()
        row(1).assertIsOff()
        assertCount("1 of 2 selected")
        compose.onNodeWithTag("stockQuestionAdd").assertIsEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))

        row(3).performClick()
        assertCount("0 of 2 selected")
        compose.onNodeWithTag("stockQuestionAdd").assertIsNotEnabled()
    }

    @Test
    fun selectAllAndSelectNone() {
        show(lines(10))
        listOf(0, 4, 7).forEach { row(it).performScrollTo().performClick() }
        assertCount("3 of 10 selected")

        click("stockQuestionSelectAll")
        assertCount("10 of 10 selected")
        row(9).assertIsOn()

        click("stockQuestionSelectNone")
        assertCount("0 of 10 selected")
        row(0).assertIsOff()
    }

    @Test
    fun theButtonsAndBackCallTheirOwnAction() {
        ticked = setOf(0)
        show(lines(1))

        compose.onNodeWithText(STOCK_QUESTION_ADD).performClick()
        assertEquals(listOf(1, 0, 0), listOf(added, skipped, dismissed))

        compose.onNodeWithText(STOCK_QUESTION_SKIP).performClick()
        assertEquals(listOf(1, 1, 0), listOf(added, skipped, dismissed))

        compose.runOnUiThread { ShadowDialog.getLatestDialog().onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf(1, 1, 1), listOf(added, skipped, dismissed))
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun tenItemsAtALargeFontStillReachTheButtons() {
        RuntimeEnvironment.setFontScale(2f)
        ticked = setOf(0)
        show(lines(10))

        row(9).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("stockQuestionSelectAll").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(sentence).assertIsDisplayed()
        compose.onNodeWithTag("stockQuestionAdd").assertIsDisplayed()
        compose.onNodeWithTag("stockQuestionSkip").assertIsDisplayed()
    }
}
