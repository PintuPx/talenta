package com.homebudget.app.ui.transactions

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.ui.theme.AppTheme
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Typing into the Transactions search box keeps every letter while results load. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TransactionListSearchComposeTest {
    private val viewModels = TestViewModels()
    @get:Rule val compose = createComposeRule()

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
        Dispatchers.resetMain()
    }

    @Test
    fun typingOneLetterAtATimeKeepsEveryLetter() {
        val repos = TestRepositories(db, Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC))
        val vm = viewModels.track(TransactionListViewModel(
            SavedStateHandle(mapOf("accountId" to 0L)), repos.accounts(), repos.categories(), repos.transactions(),
        ))
        compose.setContent {
            AppTheme { TransactionListScreen(onAddTransaction = {}, onOpenTransaction = {}, onBack = null, vm = vm) }
        }
        val box = compose.onNode(hasSetTextAction())
        "Petrol".forEach { box.performTextInput(it.toString()) }
        compose.waitForIdle()

        assertEquals("Petrol", vm.searchText)
        compose.onNode(hasSetTextAction()).assertTextEquals("Petrol")
    }
}
