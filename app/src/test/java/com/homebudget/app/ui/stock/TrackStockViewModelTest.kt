package com.homebudget.app.ui.stock

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.inventory.TrackedCategory
import com.homebudget.app.ui.household.HouseholdViewModelTestBase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** Track stock settings (B16 Acceptance 31, 32, 34, 37). */
@RunWith(AndroidJUnit4::class)
class TrackStockViewModelTest : HouseholdViewModelTestBase() {
    @get:Rule
    val tmp = TemporaryFolder()
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var settings: SettingsRepository

    @Before
    fun setUpSettings() {
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "t.preferences_pb") })
        stock.tracking.value = listOf(
            TrackedCategory(1, "Fake groceries", "groceries", 0xFF112233, track = true, effective = true, groups = emptyList()),
        )
    }

    @After
    fun tearDownSettings() = dsScope.cancel()

    private fun vm(): TrackStockViewModel {
        val vm = track(TrackStockViewModel(stock, settings, messages))
        collect(vm.state)
        waitFor { !vm.state.value.loading }
        return vm
    }

    @Test
    fun itIsOffAtFirstAndSwitchingKeepsTheCategories() {
        val vm = vm()
        eventually { assertFalse(vm.state.value.enabled) }
        var saved = 0
        vm.setEnabled(true) { saved++ }
        waitFor { vm.state.value.enabled && saved == 1 }
        vm.setEnabled(false) { saved++ }
        waitFor { !vm.state.value.enabled && saved == 2 }
        eventually { assertEquals(true, vm.state.value.categories.single().track) }
        assertTrue(stock.calls.isEmpty())
    }

    @Test
    fun aCategoryCanBeOnOffOrTheSameAsItsMain() {
        val vm = vm()
        vm.setTracking(1, false)
        vm.setTracking(2, true)
        vm.setTracking(2, null)
        assertEquals(listOf("setTracking 1 false", "setTracking 2 true", "setTracking 2 null"), stock.calls)
    }

    @Test
    fun aRefusedChangeIsShownAndTheSwitchStays() {
        stock.refusal = "Fake refusal."
        val vm = vm()
        vm.setTracking(1, false)
        assertEquals("Fake refusal.", shown.single().text)
        eventually { assertTrue(vm.state.value.categories.single().effective) }
    }
}
