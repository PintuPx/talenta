package com.homebudget.app.ui.categories

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The category screen's "create from the category panel" entry. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class CategoriesViewModelTest {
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

    /** Saving checks the database on another thread, so the editor changes a moment after save(). */
    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun vm(handle: SavedStateHandle) = viewModels.track(CategoriesViewModel(handle, repos.categories(), UserMessages()))

    @Test
    fun noPrefillWithoutACreateName() {
        assertNull(vm(SavedStateHandle()).editor.value)
    }

    @Test
    fun prefillsTheEditorWithTheTrimmedNameAndKind() {
        val e = vm(SavedStateHandle(mapOf("createName" to "  Pets  ", "createKind" to "INCOME"))).editor.value
        assertNotNull(e)
        assertEquals("Pets", e!!.name)
        assertEquals(CategoryKind.INCOME, e.kind)
        assertEquals(0L, e.id)
        assertNull(e.parentId)
    }

    @Test
    fun theNameIsCappedToTheEditorLength() {
        val e = vm(SavedStateHandle(mapOf("createName" to "n".repeat(70), "createKind" to "EXPENSE"))).editor.value
        assertEquals(40, e!!.name.length)
    }

    @Test
    fun opensOnlyOnceEvenWhenTheViewModelIsMadeAgain() {
        val handle = SavedStateHandle(mapOf("createName" to "Pets", "createKind" to "EXPENSE"))
        val first = vm(handle)
        first.dismiss()
        assertNull(vm(handle).editor.value)
    }

    @Test
    fun reopensTheEditorAfterProcessDeathWhileTheCreateIsStillOpen() {
        val handle = SavedStateHandle(mapOf("createName" to "Pets", "createKind" to "EXPENSE"))
        vm(handle) // the editor is open when the process dies; only the handle survives
        assertEquals("Pets", vm(handle).editor.value?.name)
    }

    @Test
    fun savingReportsTheNewCategoryId() {
        val v = vm(SavedStateHandle(mapOf("createName" to "Pets", "createKind" to "EXPENSE")))
        v.save()
        val id = runBlocking { withTimeout(10_000) { v.created.first() } }
        assertNotNull(id)
        assertTrue(runBlocking { repos.categories().observeCategories().first() }.any { it.id == id && it.name == "Pets" })
        assertNull(v.editor.value)
    }

    @Test
    fun cancellingReportsNothing() {
        val v = vm(SavedStateHandle(mapOf("createName" to "Pets", "createKind" to "EXPENSE")))
        v.dismiss()
        assertNull(runBlocking { withTimeout(10_000) { v.created.first() } })
    }

    @Test
    fun anOrdinaryEditorDoesNotReportAnId() {
        val v = vm(SavedStateHandle())
        v.create(CategoryKind.EXPENSE)
        v.editor.value = v.editor.value!!.copy(name = "Pets")
        v.save()
        runBlocking { repos.categories().observeCategories().first { list -> list.any { it.name == "Pets" } } }
        v.dismiss()
        // Nothing was queued for the screen, so waiting for an event times out.
        assertNull(runBlocking { kotlinx.coroutines.withTimeoutOrNull(100) { v.created.first() } })
    }

    @Test
    fun theEditorShowsTheUsageMessageAndKeepsTheKindWhenABudgetUsesTheCategory() = runBlocking {
        val id = repos.categories().save(com.homebudget.app.domain.model.Category(0, "Fake used", CategoryKind.EXPENSE, "misc", 0xFF112233))
        db.budgetDao().insert(com.homebudget.app.data.db.BudgetEntity(month = 202611, categoryId = id, limitAmount = 5_000, isPrivate = true))
        val v = vm(SavedStateHandle())
        v.editor.value = CategoryEditor(id = id, name = "Fake used", kind = CategoryKind.INCOME)
        v.save()
        waitUntil { v.editor.value?.error != null }
        assertEquals("This category is in use and can't change type.", v.editor.value?.error)
        assertEquals(CategoryKind.EXPENSE, repos.categories().observeCategories().first().first { it.id == id }.kind)
    }

    @Test
    fun theEditorSavesAnUnusedCategoryKindChange() = runBlocking {
        val id = repos.categories().save(com.homebudget.app.domain.model.Category(0, "Fake free", CategoryKind.EXPENSE, "misc", 0xFF112233))
        val v = vm(SavedStateHandle())
        v.editor.value = CategoryEditor(id = id, name = "Fake free", kind = CategoryKind.INCOME)
        v.save()
        waitUntil { v.editor.value == null }
        assertNull(v.editor.value)
        assertEquals(CategoryKind.INCOME, repos.categories().observeCategories().first().first { it.id == id }.kind)
    }
}
