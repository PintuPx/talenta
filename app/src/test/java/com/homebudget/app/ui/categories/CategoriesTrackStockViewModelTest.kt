package com.homebudget.app.ui.categories

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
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

/** Saving from the category editor keeps the Track stock setting, which the editor does not show. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class CategoriesTrackStockViewModelTest {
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

    private fun vm(handle: SavedStateHandle) = viewModels.track(CategoriesViewModel(handle, repos.categories(), UserMessages()))

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun add(name: String, trackStock: Boolean?): Long = runBlocking {
        repos.categories().save(Category(0, name, CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = trackStock))
    }

    private fun stored(id: Long): Category = runBlocking { repos.categories().observeCategories().first().first { it.id == id } }

    /** Opens the stored category in the editor, applies [change], saves and waits until the editor closes. */
    private fun editAndSave(id: Long, change: (CategoryEditor) -> CategoryEditor) {
        val v = vm(SavedStateHandle())
        v.edit(stored(id))
        v.editor.value = change(v.editor.value!!)
        v.save()
        waitFor { v.editor.value == null }
    }

    @Test
    fun editingAnExpenseCategoryKeepsTrackStock() {
        listOf(true, false, null).forEachIndexed { i, value ->
            val id = add("Fake $i", value)
            editAndSave(id) { it.copy(colorArgb = 0xFF445566) }
            assertEquals(0xFF445566, stored(id).colorArgb)
            assertEquals(value, stored(id).trackStock)
        }
    }

    @Test
    fun anEditorRestoredAfterProcessDeathKeepsTrackStock() {
        val id = add("Fake restored", true)
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.edit(stored(id))
        first.editor.value = first.editor.value!!.copy(name = "Fake renamed")

        val second = vm(handle)
        waitFor { second.editor.value != null }
        second.save()
        waitFor { second.editor.value == null }
        assertEquals("Fake renamed", stored(id).name)
        assertEquals(true, stored(id).trackStock)
    }

    @Test
    fun aCategoryThatBecomesIncomeDropsTrackStock() {
        val id = add("Fake moved", true)
        editAndSave(id) { it.copy(kind = CategoryKind.INCOME) }
        assertEquals(CategoryKind.INCOME, stored(id).kind)
        assertNull(stored(id).trackStock)
    }

    @Test
    fun aNewCategoryKeepsTheDefault() {
        val v = vm(SavedStateHandle())
        v.create(CategoryKind.EXPENSE)
        v.editor.value = v.editor.value!!.copy(name = "Fake new")
        v.save()
        waitFor { v.editor.value == null }
        val saved = runBlocking { repos.categories().observeCategories().first().first { it.name == "Fake new" } }
        assertNull(saved.trackStock)
    }
}
