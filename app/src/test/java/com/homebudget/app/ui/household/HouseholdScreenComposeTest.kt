package com.homebudget.app.ui.household

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SettingsRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Household tab (B18 Acceptance 3, 4, 8). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class HouseholdScreenComposeTest : HouseholdComposeTestBase() {
    @get:Rule
    val tmp = TemporaryFolder()
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var settings: SettingsRepository
    private val opened = mutableListOf<String>()

    @Before
    fun setUpSettings() {
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "h.preferences_pb") })
    }

    @After
    fun tearDownSettings() = dsScope.cancel()

    private fun showContent(stockOn: Boolean?, fontScale: Float = 1f) = show(fontScale) {
        HouseholdContent(HouseholdUiState(stockOn), onOpenShopping = { opened += "shopping" }, onOpenStock = { opened += "stock" })
    }

    private fun showScreen() {
        val vm = track(HouseholdViewModel(settings))
        show { HouseholdScreen(onOpenShopping = { opened += "shopping" }, onOpenStock = { opened += "stock" }, vm = vm) }
    }

    private fun assertOneButton(row: SemanticsNodeInteraction) {
        row.assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
    }

    @Test
    fun withStockOnBothRowsOpenTheirScreens() {
        showContent(stockOn = true)
        text("Household").assertIsDisplayed()
        text("Shopping and stock management").assertIsDisplayed()
        assertGone(NOTE)
        tap("Shopping list")
        tap("Stock")
        assertEquals(listOf("shopping", "stock"), opened)
    }

    @Test
    fun withStockOffTheShoppingListStillOpensAndTheNoteSaysSo() {
        showContent(stockOn = false)
        assertGone("Stock")
        text(NOTE).assertIsDisplayed()
        tap("Shopping list")
        assertEquals(listOf("shopping"), opened)
    }

    @Test
    fun beforeTheSettingIsReadNeitherStockNorTheNoteShows() {
        showContent(stockOn = null)
        text("Shopping list").assertIsDisplayed()
        assertGone("Stock")
        assertGone(NOTE)
    }

    @Test
    fun eachRowIsReadAsOneButtonWithItsDescription() {
        showContent(stockOn = true)
        assertOneButton(text("Shopping list"))
        assertOneButton(text("Stock"))
        // The description is part of the same button, not a second stop.
        assertOneButton(text("Manage items, quantities and priorities."))
        assertOneButton(text("View stock levels and purchase suggestions."))
    }

    @Test
    @Config(qualifiers = "w320dp-h400dp")
    fun atTheLargestFontOnASmallScreenBothRowsCanBeReached() {
        showContent(stockOn = true, fontScale = 2f)
        text("Shopping list").performScrollTo().performClick()
        text("Stock").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("shopping", "stock"), opened)
    }

    @Test
    @Config(qualifiers = "w320dp-h400dp")
    fun atTheLargestFontOnASmallScreenTheNoteCanBeReached() {
        showContent(stockOn = false, fontScale = 2f)
        text(NOTE).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theStockRowFollowsTheSwitch() {
        showScreen()
        text(NOTE).assertIsDisplayed()
        assertGone("Stock")
        runBlocking { settings.setHouseholdStock(true) }
        text("Stock").assertIsDisplayed()
        assertGone(NOTE)
        runBlocking { settings.setHouseholdStock(false) }
        text(NOTE).assertIsDisplayed()
        assertGone("Stock")
    }

    @Test
    fun theStateIsUnknownUntilTheSettingIsRead() {
        val vm = track(HouseholdViewModel(settings))
        assertNull(vm.state.value.stockOn)
        collect(vm.state)
        eventually { assertEquals(false, vm.state.value.stockOn) }
    }

    private companion object {
        const val NOTE = "Shopping list remains available even when stock tracking is disabled."
    }
}
