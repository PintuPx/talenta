package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.Purpose
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The optional Purpose row of an expense or bill and its list (made-up data). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes for the large font test
class PurposePickerComposeTest {
    @get:Rule val compose = createComposeRule()

    private val trip = Purpose(id = 1, name = "Munnar Trip")
    private val repairs = Purpose(id = 2, name = "Home repairs")
    private val old = Purpose(id = 3, name = "Old project", active = false)
    private val all = listOf(trip, repairs, old)

    private val selections = mutableListOf<Long?>()
    private val created = mutableListOf<String>()
    private val activated = mutableListOf<Long>()

    /** The row on the form. Its dialog is never opened here. */
    private fun showField(selectedId: Long? = null, enabled: Boolean = true, tag: String = "purpose") {
        compose.setContent {
            AppTheme {
                PurposeField(
                    purposes = all,
                    selectedId = selectedId,
                    readOnlyReason = if (enabled) null else "Read-only",
                    error = null,
                    onSelect = { selections += it },
                    onCreate = { created += it },
                    onMakeActive = { activated += it },
                    tag = tag,
                )
            }
        }
    }

    /** The open list without its AlertDialog window (Robolectric never idles with a text field in one). */
    private fun showList(selectedId: Long? = null, keptId: Long? = null, purposes: List<Purpose> = all) {
        compose.setContent {
            AppTheme {
                var open by remember { mutableStateOf(true) }
                var query by remember { mutableStateOf("") }
                var askId by remember { mutableStateOf<Long?>(null) }
                if (open) {
                    Column {
                        PurposeChooser(
                            purposes = purposes,
                            selectedId = selectedId,
                            keptId = keptId,
                            query = query,
                            onQueryChange = { query = it },
                            askId = askId,
                            onAskChange = { askId = it },
                            onClose = { open = false },
                            onSelect = { selections += it },
                            onCreate = { created += it },
                            onMakeActive = { activated += it },
                        ) { body, closeButton, clearButton ->
                            body()
                            clearButton?.invoke()
                            closeButton()
                        }
                    }
                }
            }
        }
    }

    private fun type(text: String) = compose.onNodeWithTag("purposeSearch").performTextInput(text)

    private fun row(name: String) = compose.onNode(hasText(name) and isSelectable())

    private fun nothingCalled() {
        assertTrue(selections.isEmpty())
        assertTrue(created.isEmpty())
        assertTrue(activated.isEmpty())
    }

    @Test
    fun theListOffersActivePurposesOnly() {
        showList()
        row("Munnar Trip").assertIsDisplayed()
        row("Home repairs").assertIsDisplayed()
        compose.onNodeWithText("Old project").assertDoesNotExist()
        compose.onNodeWithText("Clear").assertDoesNotExist()
    }

    @Test
    fun pickingAPurposeSelectsItAndClosesTheList() {
        showList()
        row("Home repairs").performClick()
        assertEquals(listOf<Long?>(2L), selections)
        compose.onNodeWithTag("purposeSearch").assertDoesNotExist()
    }

    @Test
    fun aNewNameCanBeCreatedTrimmedAndCollapsed() {
        showList()
        type("  Test   holiday ")
        compose.onNodeWithTag("purposeCreate").performClick()
        assertEquals(listOf("Test holiday"), created)
        assertTrue(selections.isEmpty())
        compose.onNodeWithTag("purposeSearch").assertDoesNotExist()
    }

    @Test
    fun anEqualNameIsPickedAndNotCreatedAgain() {
        showList()
        type(" munnar  TRIP")
        compose.onNodeWithTag("purposeCreate").assertDoesNotExist()
        row("Munnar Trip").performClick()
        assertEquals(listOf<Long?>(1L), selections)
        assertTrue(created.isEmpty())
    }

    @Test
    fun theKeyboardDoneKeyPicksTheEqualName() {
        showList()
        type("home REPAIRS")
        compose.onNodeWithTag("purposeSearch").performImeAction()
        assertEquals(listOf<Long?>(2L), selections)
        assertTrue(created.isEmpty())
    }

    @Test
    fun aNameOf60CharactersCanBeCreatedAndOneOf61Cannot() {
        showList()
        type("p".repeat(61))
        compose.onNodeWithTag("purposeCreate").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear search").performClick()
        type("p".repeat(60))
        compose.onNodeWithTag("purposeCreate").performClick()
        assertEquals(listOf("p".repeat(60)), created)
    }

    @Test
    fun anInactiveEqualNameAsksFirstAndCancelChangesNothing() {
        showList()
        type("old project")
        compose.onNodeWithTag("purposeCreate").assertDoesNotExist()
        row("Old project").performClick()
        compose.onNodeWithText("Make active?").assertIsDisplayed()
        nothingCalled()

        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Make active?").assertDoesNotExist()
        nothingCalled()
    }

    @Test
    fun anInactivePurposeIsActivatedOnlyAfterYes() {
        showList()
        type("Old project")
        row("Old project").performClick()
        compose.onNodeWithText("Make active").performClick()
        assertEquals(listOf(3L), activated)
        assertTrue(created.isEmpty())
        // The caller picks it once it is active; the picker never selects an inactive one itself.
        assertTrue(selections.isEmpty())
        compose.onNodeWithTag("purposeSearch").assertDoesNotExist()
    }

    @Test
    fun clearRemovesThePickedPurpose() {
        showList(selectedId = 1)
        row("Munnar Trip").assertIsSelected()
        compose.onNodeWithText("Clear").performClick()
        assertEquals(listOf<Long?>(null), selections)
        compose.onNodeWithTag("purposeSearch").assertDoesNotExist()
    }

    @Test
    fun closeChangesNothing() {
        showList(selectedId = 1)
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithTag("purposeSearch").assertDoesNotExist()
        nothingCalled()
    }

    @Test
    fun anInactivePurposeOnTheEntryIsSpokenAsInactive() {
        showField(selectedId = 3)
        compose.onNodeWithContentDescription("Purpose (optional), Old project, Inactive").assertExists()
    }

    @Test
    fun anInactivePurposeAlreadyOnTheEntryStaysMarkedAndListed() {
        showList(selectedId = 3)
        compose.onNodeWithText("Inactive").assertIsDisplayed()
        row("Old project").assertIsSelected().performClick()
        assertEquals(listOf<Long?>(3L), selections)
        compose.onNodeWithText("Make active?").assertDoesNotExist()
    }

    @Test
    fun theSavedInactivePurposeCanBePickedAgainAfterClearWithoutAQuestion() {
        showList(keptId = 3)

        row("Old project").assertIsDisplayed().performClick()

        assertEquals(listOf<Long?>(3L), selections)
        compose.onNodeWithText("Make active?").assertDoesNotExist()
        assertTrue(activated.isEmpty())
    }

    @Test
    fun anotherInactivePurposeStillAsksWhenOneIsKept() {
        showList(keptId = 3, purposes = all + Purpose(id = 4, name = "Old repairs plan", active = false))
        compose.onNodeWithText("Old repairs plan").assertDoesNotExist()

        type("old repairs plan")
        row("Old repairs plan").performClick()

        compose.onNodeWithText("Make active?").assertIsDisplayed()
        nothingCalled()
    }

    @Test
    fun searchingNarrowsTheList() {
        showList()
        type("repa")
        row("Home repairs").assertIsDisplayed()
        compose.onAllNodesWithText("Munnar Trip").assertCountEquals(0)
    }

    @Test
    fun aReadOnlyRowDoesNotOpen() {
        showField(selectedId = 1, enabled = false)
        compose.onNodeWithTag("purpose").performClick()
        compose.onNodeWithTag("purposeSearch").assertDoesNotExist()
        nothingCalled()
    }

    @Test
    fun aBillUsesItsOwnTag() {
        showField(tag = "billPurpose")
        compose.onNodeWithTag("billPurpose").assertIsDisplayed()
        compose.onNodeWithTag("purpose").assertDoesNotExist()
    }

    @Test
    fun atTheLargestFontTheRowsAndCloseStayReadable() {
        RuntimeEnvironment.setFontScale(2f)
        showList(selectedId = 1)
        row("Home repairs").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertIsDisplayed()
        compose.onNodeWithText("Close").assertIsDisplayed()
    }
}
