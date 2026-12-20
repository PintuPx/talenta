package com.homebudget.app.ui.accounts

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RoomInvestmentRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.FakeSpaceProvider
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The account editor comes back from the saved state after rotation or process death. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AccountsEditorRestoreTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(handle: SavedStateHandle, space: SpaceProvider = SharedSpaceProvider) = viewModels.track(AccountsViewModel(
        repos.accounts(space),
        RoomInvestmentRepository(db, clock, repos.writer, space),
        UserMessages(),
        handle,
        space,
    ))

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test
    fun aNewEditorComesBackWithTheTypedValuesIncludingAnUnfinishedSum() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startCreate()
        first.updateEditor { it.copy(name = "Test card", type = AccountType.CREDIT_CARD, openingText = "1000-250+", includeInTotal = false) }

        val e = vm(handle).editor.value
        assertEquals("Test card", e?.name)
        assertEquals(AccountType.CREDIT_CARD, e?.type)
        assertEquals("1000-250+", e?.openingText)
        assertEquals(false, e?.includeInTotal)
        assertEquals(0L, e?.id)
    }

    @Test
    fun aClosedEditorStaysClosed() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startCreate()
        first.dismissEditor()
        assertNull(vm(handle).editor.value)
    }

    @Test
    fun anEditedAccountComesBackWithItsIdAndTypedChange() {
        val id = runBlocking { repos.accounts().save(Account(0, "Wallet", AccountType.SAVINGS, 5_000, true, false)) }
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startEdit(Account(id, "Wallet", AccountType.SAVINGS, 5_000, true, false))
        first.updateEditor { it.copy(name = "Wallet two", archived = true) }

        val second = vm(handle)
        waitFor { second.editor.value != null }
        assertEquals(id, second.editor.value?.id)
        assertEquals("Wallet two", second.editor.value?.name)
        assertEquals(true, second.editor.value?.archived)
    }

    @Test
    fun anAccountThatNoLongerExistsClosesTheEditorQuietly() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.startEdit(Account(4_321, "Gone", AccountType.SAVINGS, 0, true, false))

        val second = vm(handle)
        waitFor { handle.get<String>("accounts_editor") == null }
        assertNull(second.editor.value)
    }

    @Test
    fun aDraftFromThePrivateSpaceIsNotRestoredIntoTheSharedSpace() {
        val handle = SavedStateHandle()
        val privateVm = vm(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.startCreate()
        privateVm.updateEditor { it.copy(name = "Private thing") }

        assertNull(vm(handle, FakeSpaceProvider(Space.SHARED)).editor.value)
        assertNull(handle.get<String>("accounts_editor"))
    }

    @Test
    fun aDraftFromThePrivateSpaceIsRestoredInThePrivateSpace() {
        val handle = SavedStateHandle()
        val privateVm = vm(handle, FakeSpaceProvider(Space.PRIVATE))
        privateVm.startCreate()
        privateVm.updateEditor { it.copy(name = "Private thing") }

        assertEquals("Private thing", vm(handle, FakeSpaceProvider(Space.PRIVATE)).editor.value?.name)
    }

    @Test
    fun whenTheSpaceChangesWhileOpenNothingIsSavedAndTheEditorAndDraftAreCleared() {
        listOf(Space.PRIVATE to Space.SHARED, Space.SHARED to Space.PRIVATE).forEach { (from, to) ->
            val handle = SavedStateHandle()
            val space = FakeSpaceProvider(from)
            val open = vm(handle, space)
            open.startCreate()
            open.updateEditor { it.copy(name = "Test account", openingText = "100") }

            space.switchTo(to)
            open.updateEditor { it.copy(name = "Test account two") }
            open.saveEditor()

            assertNull(open.editor.value)
            assertNull(handle.get<String>("accounts_editor"))
            assertTrue(runBlocking { db.accountDao().observeInSpace(false).first() }.isEmpty())
            assertTrue(runBlocking { db.accountDao().observeInSpace(true).first() }.isEmpty())
        }
    }
}
