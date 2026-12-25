package com.homebudget.app.ui.reports

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.PurchaseRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The Item prices card says where its prices come from. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class ReportsTextsComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun theItemPricesCardMentionsExpenseItemLines() {
        val repos = TestRepositories(db, Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC))
        val settings = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "r.preferences_pb") },
        )
        val noStorage = object : BackupStorage {
            override suspend fun write(target: String, bytes: ByteArray) {}
            override suspend fun read(source: String): ByteArray = ByteArray(0)
            override suspend fun delete(target: String) {}
        }
        val vm = viewModels.track(ReportsViewModel(
            repos.transactions(), repos.accounts(), repos.categories(), PurchaseRepository(db), repos.paymentMethods(), settings,
            noStorage, UserMessages(), repos.expenseFamily, SharedSpaceProvider, SavedStateHandle(),
        ))
        compose.setContent { AppTheme { ReportsScreen(onOpenBudgets = {}, vm = vm) } }

        val text = "Price history of items from approved bills and expense item lines. Search for an item such as sugar."
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }
}
