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

/** The category editor comes back from the saved state after rotation or process death. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class CategoriesEditorRestoreTest {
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

    @Test
    fun aNewEditorComesBackWithNameKindIconColourAndGroup() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.createGroup(Category(7, "Home", CategoryKind.INCOME, "misc", 0xFF112233, parentId = null))
        first.editor.value = first.editor.value!!.copy(name = "Rent", iconKey = "home", colorArgb = 0xFF445566)

        val e = vm(handle).editor.value
        assertEquals("Rent", e?.name)
        assertEquals(CategoryKind.INCOME, e?.kind)
        assertEquals("home", e?.iconKey)
        assertEquals(0xFF445566, e?.colorArgb)
        assertEquals(7L, e?.parentId)
        assertEquals(0L, e?.id)
    }

    @Test
    fun aDismissedEditorStaysClosed() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.create(CategoryKind.EXPENSE)
        first.dismiss()
        assertNull(vm(handle).editor.value)
    }

    @Test
    fun anEditedCategoryComesBackWithItsId() {
        val id = runBlocking { repos.categories().save(Category(0, "Pets", CategoryKind.EXPENSE, "misc", 0xFF112233)) }
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.editor.value = CategoryEditor(id, "Pets", CategoryKind.EXPENSE)
        first.editor.value = first.editor.value!!.copy(name = "Pets and vet")

        val second = vm(handle)
        waitFor { second.editor.value != null }
        assertEquals(id, second.editor.value?.id)
        assertEquals("Pets and vet", second.editor.value?.name)
    }

    @Test
    fun aCategoryThatNoLongerExistsClosesTheEditorQuietly() {
        val handle = SavedStateHandle()
        val first = vm(handle)
        first.editor.value = CategoryEditor(id = 9_999, name = "Gone", kind = CategoryKind.EXPENSE)

        val second = vm(handle)
        waitFor { handle.get<String>("categories_editor") == null }
        assertNull(second.editor.value)
    }
}
