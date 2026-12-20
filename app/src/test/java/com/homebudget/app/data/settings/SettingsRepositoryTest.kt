package com.homebudget.app.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import org.junit.Assert.assertNull
import com.homebudget.app.domain.help.HelpCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Runs under Robolectric (API from robolectric.properties, >= minSdk 26) so DataStore takes the same
 * Files.move path as on devices. On a plain JVM Build.VERSION.SDK_INT is 0 and DataStore falls back to
 * File.renameTo, which on Windows cannot replace an existing file, so every second write failed.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After
    fun tearDown() = runBlocking {
        // Stop the DataStore (and release its file) before TemporaryFolder deletes the directory.
        dataStoreScope.coroutineContext[Job]!!.cancelAndJoin()
    }

    private fun repository(fileName: String) = SettingsRepository(
        PreferenceDataStoreFactory.create(scope = dataStoreScope) {
            File(temporaryFolder.root, fileName)
        },
    )

    @Test
    fun freshInstallUnsetModeInitializesToIndividual() = runTest {
        val settings = repository("fresh.preferences_pb")
        assertEquals(AppMode.UNSET, settings.settings.first().appMode)

        settings.initializeIndividualModeIfUnset()

        assertEquals(AppMode.PERSONAL, settings.settings.first().appMode)
        assertFalse(settings.settings.first().privateMode)
    }

    @Test
    fun upgradedUnsetModeInitializesToIndividualAndPreservesPrivateMode() = runTest {
        val settings = repository("upgrade.preferences_pb")
        settings.setPrivateMode(true)

        settings.initializeIndividualModeIfUnset()

        assertEquals(AppMode.PERSONAL, settings.settings.first().appMode)
        assertEquals(true, settings.settings.first().privateMode)
    }

    @Test
    fun newInstanceOverSameFileStartsWithPrivateModeOff() = runBlocking {
        val file = File(temporaryFolder.root, "restart.preferences_pb")
        val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val first = SettingsRepository(PreferenceDataStoreFactory.create(scope = firstScope) { file })
        first.setPrivateMode(true)
        first.setCurrency("USD")
        assertEquals(true, first.settings.first().privateMode)
        firstScope.coroutineContext[Job]!!.cancelAndJoin()

        val second = SettingsRepository(PreferenceDataStoreFactory.create(scope = dataStoreScope) { file })
        val loaded = second.settings.first()
        assertFalse(loaded.privateMode)
        assertEquals("USD", loaded.currencyCode)
    }

    @Test
    fun oldStoredPrivateModeValueIsIgnoredAndRemovedOnNextChange() = runBlocking {
        val oldKey = booleanPreferencesKey("private_mode")
        val store = PreferenceDataStoreFactory.create(scope = dataStoreScope) {
            File(temporaryFolder.root, "legacy.preferences_pb")
        }
        store.edit { it[oldKey] = true }
        assertEquals(true, store.data.first()[oldKey])

        val settings = SettingsRepository(store)
        assertFalse(settings.settings.first().privateMode)

        settings.setPrivateMode(false)

        assertFalse(settings.settings.first().privateMode)
        assertNull(store.data.first()[oldKey])
    }

    @Test
    fun alreadySelectedModeIsNotOverwritten() = runTest {
        val settings = repository("selected.preferences_pb")
        settings.setAppMode(AppMode.SHARED)
        settings.setPrivateMode(true)

        settings.initializeIndividualModeIfUnset()

        assertEquals(AppMode.SHARED, settings.settings.first().appMode)
        assertEquals(true, settings.settings.first().privateMode)
    }

    @Test
    fun helpCategoriesDefaultToAllFive() = runTest {
        val settings = repository("help-default.preferences_pb")
        assertEquals(HelpCategory.entries.toSet(), settings.settings.first().enabledHelpCategories)
    }

    @Test
    fun eachHelpCategoryPersistsOnItsOwn() = runTest {
        val settings = repository("help-each.preferences_pb")
        HelpCategory.entries.forEach { category ->
            settings.setAllHelpCategories(true)
            settings.setHelpCategory(category, false)
            assertEquals(HelpCategory.entries.toSet() - category, settings.settings.first().enabledHelpCategories)
        }
        settings.setAllHelpCategories(false)
        settings.setHelpCategory(HelpCategory.PRIVACY, true)
        assertEquals(setOf(HelpCategory.PRIVACY), settings.settings.first().enabledHelpCategories)
    }

    @Test
    fun setAllHelpCategoriesWritesAllFive() = runTest {
        val settings = repository("help-all.preferences_pb")
        settings.setAllHelpCategories(false)
        assertEquals(emptySet<HelpCategory>(), settings.settings.first().enabledHelpCategories)
        settings.setAllHelpCategories(true)
        assertEquals(HelpCategory.entries.toSet(), settings.settings.first().enabledHelpCategories)
    }

    @Test
    fun helpCategoriesAreRestoredByANewRepositoryOnTheSameStore() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = dataStoreScope) {
            File(temporaryFolder.root, "help-restore.preferences_pb")
        }
        SettingsRepository(store).apply {
            setHelpCategory(HelpCategory.STATUSES, false)
            setHelpCategory(HelpCategory.PROCESSES, false)
        }
        assertEquals(
            setOf(HelpCategory.FINANCIAL_CONCEPTS, HelpCategory.FIELDS, HelpCategory.PRIVACY),
            SettingsRepository(store).settings.first().enabledHelpCategories,
        )
    }
}
