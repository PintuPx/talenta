package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A page name in the top bar, and in full below it when the bar has no room (made-up data). */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measuring
class PageTitleComposeTest {
    @get:Rule val compose = createComposeRule()

    private val shortName = "Cash"
    private val longName = "Repairs of the upstairs bathroom and the kitchen after rains" // 60 characters
    private val second = "12 Jan 2030 to 18 Jan 2030"
    private var cut: Boolean? = null

    private fun show(name: String, fontScale: Float) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                AppTheme {
                    var nameCut by remember { mutableStateOf(false) }
                    Column(Modifier.width(360.dp)) {
                        TopAppBar(
                            title = {
                                BarTitle(name, second) {
                                    nameCut = it
                                    cut = it
                                }
                            },
                            modifier = Modifier.testTag("bar"),
                        )
                        PageTitleInFull(name, second, nameCut)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun barBottom() = compose.onNodeWithTag("bar").getUnclippedBoundsInRoot().bottom

    private fun assertInBar(node: SemanticsNodeInteraction) {
        node.assertIsDisplayed()
        assertTrue("expected in the bar", node.getUnclippedBoundsInRoot().bottom <= barBottom())
    }

    private fun assertBelowBar(node: SemanticsNodeInteraction) {
        node.assertIsDisplayed()
        assertTrue("expected below the bar", node.getUnclippedBoundsInRoot().top >= barBottom())
    }

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    /** The bar's copy comes first, the one below it second. */
    private fun assertNameCutAndInFullBelow() {
        assertEquals(true, cut)
        compose.onAllNodesWithText(longName).assertCountEquals(2)
        assertInBar(compose.onAllNodesWithText(longName)[0])
        val below = compose.onAllNodesWithText(longName)[1]
        assertBelowBar(below)
        val layout = layoutOf(below)
        assertTrue(layout.lineCount > 1)
        assertFalse(layout.hasVisualOverflow)
    }

    @Test
    fun aShortNameIsShownOnceWithItsSecondLineInTheBar() {
        show(shortName, fontScale = 1f)
        assertEquals(false, cut)
        compose.onAllNodesWithText(shortName).assertCountEquals(1)
        compose.onAllNodesWithText(second).assertCountEquals(1)
        assertInBar(compose.onNodeWithText(shortName))
        assertInBar(compose.onNodeWithText(second))
    }

    @Test
    fun aLongNameIsReportedAsCutAndShownInFullBelow() {
        show(longName, fontScale = 1f)
        assertNameCutAndInFullBelow()
        compose.onAllNodesWithText(second).assertCountEquals(1)
        assertInBar(compose.onNodeWithText(second))
    }

    @Test
    fun atTwiceTheFontSizeTheSecondLineOfAShortNameIsBelowTheBar() {
        show(shortName, fontScale = 2f)
        assertEquals(false, cut)
        compose.onAllNodesWithText(shortName).assertCountEquals(1)
        compose.onAllNodesWithText(second).assertCountEquals(1)
        assertInBar(compose.onNodeWithText(shortName))
        assertBelowBar(compose.onNodeWithText(second))
    }

    @Test
    fun atTwiceTheFontSizeTheSecondLineOfALongNameIsBelowTheBar() {
        show(longName, fontScale = 2f)
        assertNameCutAndInFullBelow()
        compose.onAllNodesWithText(second).assertCountEquals(1)
        assertBelowBar(compose.onNodeWithText(second))
    }
}
