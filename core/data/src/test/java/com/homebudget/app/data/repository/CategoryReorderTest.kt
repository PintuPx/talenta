package com.homebudget.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class CategoryReorderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var categories: CategoryRepository
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        categories = repos.categories()
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    private suspend fun order(kind: CategoryKind, parentId: Long?): List<Long> =
        db.categoryDao().getSiblings(kind.name, parentId).map { it.id }

    private suspend fun newGroup(name: String, parent: Long): Long =
        categories.save(Category(0, name, CategoryKind.EXPENSE, "misc", 0xFF336699, parentId = parent))

    /** A seeded main group without groups (the seed gives Groceries some). */
    private suspend fun plainMains() = mains().filter { db.categoryDao().countChildren(it) == 0 }

    private suspend fun mains() = order(CategoryKind.EXPENSE, null)

    private suspend fun versionCount() = db.entityVersionDao().getAll().count { it.entityType == "category" }

    @Test
    fun reordersMainGroups() = runTest {
        val before = mains()
        assertTrue(before.size >= 3)
        val reversed = before.reversed()
        categories.reorder(CategoryKind.EXPENSE, null, reversed)
        assertEquals(reversed, mains())
        assertEquals(reversed.indices.toList(), db.categoryDao().getSiblings("EXPENSE", null).map { it.sortOrder })
    }

    @Test
    fun reordersGroupsInsideOneMainGroupOnly() = runTest {
        val main = plainMains()[0]
        val other = plainMains()[1]
        val a = newGroup("Fake A", main)
        val b = newGroup("Fake B", main)
        val c = newGroup("Fake C", main)
        val otherGroup = newGroup("Fake D", other)
        val mainsBefore = mains()

        categories.reorder(CategoryKind.EXPENSE, main, listOf(c, a, b))

        assertEquals(listOf(c, a, b), order(CategoryKind.EXPENSE, main))
        assertEquals(listOf(otherGroup), order(CategoryKind.EXPENSE, other))
        assertEquals(mainsBefore, mains())
    }

    @Test
    fun archivedCategoriesAreSiblingsToo() = runTest {
        val before = mains()
        categories.setActive(before[1], false)
        categories.reorder(CategoryKind.EXPENSE, null, before.reversed())
        assertEquals(before.reversed(), mains())
    }

    @Test
    fun refusesAnIdListThatDoesNotMatchTheSiblings() = runTest {
        val main = plainMains()[0]
        val g1 = newGroup("Fake A", main)
        val g2 = newGroup("Fake B", main)
        val ids = mains()
        val incomeMain = order(CategoryKind.INCOME, null).first()
        val snapshot = ids + g1 + g2

        suspend fun refused(kind: CategoryKind, parent: Long?, list: List<Long>) {
            try {
                categories.reorder(kind, parent, list)
                fail("expected IntegrityException")
            } catch (e: IntegrityException) {
                assertEquals("The category list changed. Open Rearrange again.", e.message)
            }
        }
        refused(CategoryKind.EXPENSE, null, ids + incomeMain) // foreign id (other kind)
        refused(CategoryKind.EXPENSE, null, ids.drop(1)) // missing id
        refused(CategoryKind.EXPENSE, null, ids.dropLast(1) + ids.first()) // duplicate id
        refused(CategoryKind.EXPENSE, null, ids.reversed() + g1) // a group of a main group
        refused(CategoryKind.EXPENSE, main, listOf(g1, plainMains()[1])) // another main group's id
        refused(CategoryKind.EXPENSE, main, listOf(g1, g1)) // duplicate instead of g2
        assertEquals(snapshot, mains() + order(CategoryKind.EXPENSE, main))
    }

    @Test
    fun savingSeveralListsIsAllOrNothing() = runTest {
        val before = mains()
        try {
            categories.reorderAll(
                listOf(
                    Triple(CategoryKind.EXPENSE, null, before.reversed()),
                    Triple(CategoryKind.EXPENSE, before.first(), listOf(-1L)), // not the real groups
                ),
            )
            fail("A list that does not match its siblings must be refused")
        } catch (e: IntegrityException) {
            // expected
        }
        assertEquals(before, mains())
    }

    @Test
    fun writesOnlyTheRowsWhoseOrderChanged() = runTest {
        val before = mains()
        categories.reorder(CategoryKind.EXPENSE, null, before) // numbers 0..n-1 whatever the seed used
        val versionsBefore = versionCount()
        // Swap the first two; the rest keep their positions.
        categories.reorder(CategoryKind.EXPENSE, null, listOf(before[1], before[0]) + before.drop(2))
        assertEquals(versionsBefore + 2, versionCount())

        // The same order again changes nothing.
        categories.reorder(CategoryKind.EXPENSE, null, mains())
        assertEquals(versionsBefore + 2, versionCount())
    }

    @Test
    fun theOrderSurvivesABackupRoundTrip() = runTest {
        val main = plainMains()[0]
        val a = newGroup("Fake A", main)
        val b = newGroup("Fake B", main)
        categories.reorder(CategoryKind.EXPENSE, null, mains().reversed())
        categories.reorder(CategoryKind.EXPENSE, main, listOf(b, a))
        val expectedMains = mains()

        val storage = object : BackupStorage {
            val files = HashMap<String, ByteArray>()
            override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
            override suspend fun read(source: String): ByteArray = files.getValue(source)
            override suspend fun delete(target: String) { files.remove(target) }
        }
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        val backup = repos.backup(storage, settings, BillImageStore(ApplicationProvider.getApplicationContext()))
        backup.exportTo("full")
        val file = (backup.inspect("full") as BackupDecodeResult.Valid).file
        categories.reorder(CategoryKind.EXPENSE, null, mains().reversed())
        backup.restore(file)

        assertEquals(expectedMains, mains())
        assertEquals(listOf(b, a), order(CategoryKind.EXPENSE, main))
    }
}
