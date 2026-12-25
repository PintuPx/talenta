package com.homebudget.app.ui.household

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Rule

/** The stock and shopping screens with their real view models on the fakes. */
abstract class HouseholdComposeTestBase : HouseholdViewModelTestBase() {
    @get:Rule
    val compose = createComposeRule()

    protected fun show(fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            AppTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale), content)
            }
        }
    }

    /** The one node that matches, once it is there. */
    protected fun find(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    protected fun text(text: String) = find(hasText(text))
    protected fun described(description: String) = find(hasContentDescription(description))
    protected fun tap(text: String) = text(text).performClick()
    protected fun tapIcon(description: String) = described(description).performClick()

    /**
     * Taps the button [matcher] and runs [check] before anything is drawn again. For a tap that opens an AlertDialog with
     * a text field, which Robolectric never idles with. [check] closes it again.
     */
    protected fun tapWithoutDrawing(matcher: SemanticsMatcher, check: () -> Unit) {
        val onClick = find(matcher).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread {
            onClick()
            check()
        }
    }

    protected fun until(condition: () -> Boolean) = compose.waitUntil(10_000, condition)
    protected fun assertGone(text: String) = compose.onNode(hasText(text)).assertDoesNotExist()

    /** The labels TalkBack offers as actions on the row with [name]. */
    protected fun talkBackActions(name: String): List<String> =
        find(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
}
