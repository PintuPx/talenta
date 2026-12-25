package com.homebudget.app.ui.categories

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.movedItem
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Rearrange mode of the category screen: draft moves, Done saves only changed lists, Cancel discards. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class CategoriesRearrangeViewModelTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val expense = CategoryKind.EXPENSE

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        // Normalise the seed so every sibling list is numbered 0..n-1.
        runBlocking {
            val main = db.categoryDao().getSiblings("EXPENSE", null).map { it.id }
            repos.categories().reorder(expense, null, main)
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(handle: SavedStateHandle = SavedStateHandle()) =
        viewModels.track(CategoriesViewModel(handle, repos.categories(), UserMessages())).also {
            runBlocking { withTimeout(10_000) { it.categories.first { list -> list != null } } }
        }

    private fun mains() = runBlocking { db.categoryDao().getSiblings("EXPENSE", null).map { it.id } }

    private fun categoryVersions() = runBlocking { db.entityVersionDao().getAll().count { it.entityType == "category" } }

    private fun waitUntilClosed(v: CategoriesViewModel) {
        runBlocking { withTimeout(10_000) { v.rearrange.first { it == null } } }
    }

    @Test
    fun moveUpAndDownChangeOnlyTheDraft() {
        val before = mains()
        val v = vm()
        v.startRearrange()
        v.moveDown(expense, null, before[0])
        v.moveUp(expense, null, before[2])
        assertEquals(listOf(before[1], before[2], before[0]) + before.drop(3), v.rearrange.value!!.drafts[rearrangeKey(expense, null)])
        assertEquals(before, mains())
    }

    @Test
    fun movingTheFirstUpOrTheLastDownDoesNothing() {
        val before = mains()
        val v = vm()
        v.startRearrange()
        v.moveUp(expense, null, before.first())
        v.moveDown(expense, null, before.last())
        assertEquals(before, v.rearrange.value!!.drafts[rearrangeKey(expense, null)] ?: before)
    }

    @Test
    fun doneSavesOnlyTheChangedLists() {
        val before = mains()
        val v = vm()
        val main = before.first()
        val g = runBlocking {
            repos.categories().save(Category(0, "Fake A", expense, "misc", 0xFF336699, parentId = main))
            repos.categories().save(Category(0, "Fake B", expense, "misc", 0xFF336699, parentId = main))
        }
        val groups = runBlocking { db.categoryDao().getSiblings("EXPENSE", main).map { it.id } }
        // Wait until the screen's list holds the new groups, so the drafts start from the current order.
        runBlocking {
            withTimeout(10_000) { v.categories.first { list -> list.orEmpty().count { it.parentId == main } == groups.size } }
        }
        v.startRearrange()
        v.moveDown(expense, null, before[0])
        // Open the groups list and move a row away and back: that list ends up unchanged.
        v.openGroups(main)
        v.moveDown(expense, main, groups[0])
        v.moveUp(expense, main, groups[0])
        assertNotNull(g)
        val versions = categoryVersions()

        v.doneRearrange()
        waitUntilClosed(v)

        assertEquals(listOf(before[1], before[0]) + before.drop(2), mains())
        assertEquals(groups, runBlocking { db.categoryDao().getSiblings("EXPENSE", main).map { it.id } })
        assertEquals(versions + 2, categoryVersions())
    }

    @Test
    fun cancelDiscardsTheDraft() {
        val before = mains()
        val v = vm()
        v.startRearrange()
        v.moveDown(expense, null, before[0])
        v.cancelRearrange()
        assertNull(v.rearrange.value)
        assertEquals(before, mains())
    }

    @Test
    fun theDraftSurvivesANewViewModelWithTheSameSavedState() {
        val before = mains()
        val handle = SavedStateHandle()
        val v = vm(handle)
        v.startRearrange()
        v.moveDown(expense, null, before[0])
        v.openGroups(before[0])

        val again = vm(handle).rearrange.value
        assertEquals(before[0], again!!.openParent)
        assertEquals(listOf(before[1], before[0]) + before.drop(2), again.drafts[rearrangeKey(expense, null)])
    }

    @Test
    fun movedItemKeepsTheListWhenThePositionIsOutOfRange() {
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).movedItem(0, 3))
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).movedItem(-1, 1))
        assertEquals(listOf(2, 3, 1), listOf(1, 2, 3).movedItem(0, 2))
    }
}
