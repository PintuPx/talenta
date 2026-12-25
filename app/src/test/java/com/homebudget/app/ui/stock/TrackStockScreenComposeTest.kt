package com.homebudget.app.ui.stock

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.inventory.TrackedCategory
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Track stock settings (B16 Acceptance 31, 36, 37). Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class TrackStockScreenComposeTest : HouseholdComposeTestBase() {
    @get:Rule
    val tmp = TemporaryFolder()
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var settings: SettingsRepository
    private var turnedOff = 0

    @Before
    fun setUpSettings() {
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "t.preferences_pb") })
        val group = TrackedCategory(2, "Fake snacks", "groceries", 0xFF112233, track = false, effective = false, groups = emptyList())
        stock.tracking.value = listOf(
            TrackedCategory(1, "Fake groceries", "groceries", 0xFF112233, track = true, effective = true, groups = listOf(group)),
        )
    }

    @After
    fun tearDownSettings() = dsScope.cancel()

    private fun showTrack(): TrackStockViewModel {
        val vm = track(TrackStockViewModel(stock, settings, messages))
        show { TrackStockScreen(onBack = {}, onTurnedOff = { turnedOff++ }, vm = vm) }
        until { !vm.state.value.loading }
        return vm
    }

    @Test
    fun categoriesCanBeChangedOnlyWhileHouseholdStockIsOn() {
        val vm = showTrack()
        text("Household stock").assertIsOff()
        text("Fake groceries").assertIsNotEnabled().assertIsOn()
        text("Turn on Household stock to change category settings.").assertIsDisplayed()
        tap("Household stock")
        until { vm.state.value.enabled }
        assertGone("Turn on Household stock to change category settings.")
        text("Fake groceries").assertIsEnabled()
        assertEquals(0, turnedOff)
        tap("Fake groceries")
        until { stock.calls.isNotEmpty() }
        assertEquals(listOf("setTracking 1 false"), stock.calls)
    }

    @Test
    fun turningItOffTellsTheCallerOnce() {
        val vm = showTrack()
        tap("Household stock")
        until { vm.state.value.enabled }
        tap("Household stock")
        until { turnedOff == 1 }
        assertTrue(stock.calls.isEmpty())
    }

    @Test
    fun aGroupCanFollowItsCategoryAgain() {
        val vm = showTrack()
        tap("Household stock")
        until { vm.state.value.enabled }
        tap("1 group differs")
        text("Groups of Fake groceries").assertIsDisplayed()
        tap("Same as Fake groceries")
        until { stock.calls.isNotEmpty() }
        assertEquals(listOf("setTracking 2 null"), stock.calls)
    }
}
