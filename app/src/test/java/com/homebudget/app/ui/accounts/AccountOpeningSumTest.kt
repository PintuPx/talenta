package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RoomInvestmentRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Typing a sum in the opening balance field of the account editor. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AccountOpeningSumTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var vm: AccountsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        vm = viewModels.track(AccountsViewModel(
            repos.accounts(),
            RoomInvestmentRepository(db, clock, repos.writer, SharedSpaceProvider),
            UserMessages(),
        ))
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun stored(): List<Long> = runBlocking { repos.accounts().observeAccounts().first().map { it.openingBalance } }

    private fun save(type: AccountType, text: String) {
        vm.startCreate()
        vm.updateEditor { it.copy(name = "Test", type = type, openingText = text) }
        vm.saveEditor()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && vm.editor.value != null && vm.editor.value?.openingError == null) {
            Thread.sleep(10)
        }
    }

    @Test
    fun aSumIsStoredAsItsResult() {
        save(AccountType.SAVINGS, "1000-250")
        assertEquals(listOf(75_000L), stored())
    }

    @Test
    fun aNegativeSumIsAllowedForANormalAccount() {
        save(AccountType.CURRENT, "-500+100")
        assertEquals(listOf(-40_000L), stored())
    }

    @Test
    fun anEmptyOpeningBalanceStillMeansZero() {
        save(AccountType.SAVINGS, "")
        assertEquals(listOf(0L), stored())
    }

    @Test
    fun anInvestmentSumBelowZeroShowsTheInvestmentMessage() {
        save(AccountType.INVESTMENT, "100-200")
        assertEquals("Investment contributions cannot start below zero.", vm.editor.value?.openingError)
        assertEquals(emptyList<Long>(), stored())
    }

    @Test
    fun anUnfinishedSumShowsTheWarningAndStoresNothing() {
        save(AccountType.SAVINGS, "100+")
        assertEquals("Finish the sum, for example 150+50", vm.editor.value?.openingError)
        assertEquals(emptyList<Long>(), stored())
    }

    @Test
    fun commitReplacesASumByItsResult() {
        vm.startCreate()
        vm.updateEditor { it.copy(openingText = "1000-250") }
        vm.commitOpening()
        assertEquals("750", vm.editor.value?.openingText)
        vm.updateEditor { it.copy(openingText = "-500+100") }
        vm.commitOpening()
        assertEquals("-400", vm.editor.value?.openingText)
        vm.updateEditor { it.copy(openingText = "100+") }
        vm.commitOpening()
        assertEquals("100+", vm.editor.value?.openingText)
        assertNotNull(vm.editor.value)
        assertNull(vm.openingTypingWarning("100+"))
    }
}
