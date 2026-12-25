package com.homebudget.app.data.bugreport

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.bugreport.BugReportDraft
import com.homebudget.app.domain.bugreport.BugReportFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BugReportStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_000L
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = Instant.ofEpochMilli(now)
    }
    private lateinit var dir: File
    private lateinit var store: BugReportStore

    @Before
    fun setUp() {
        dir = File(tmp.root, "bug_reports")
        store = BugReportStore(dir, clock)
    }

    private fun draft(text: String, id: String = "") = BugReportDraft(id = id, whatHappened = text)

    private fun save(text: String, removeOldest: Boolean = false): BugReportDraft = runBlocking {
        now += 10
        store.save(draft(text), removeOldest)
    }

    /**
     * Writes [count] more reports straight to disk, far faster than saving each one. Each is a copy of [saved]
     * (a report the store wrote) under a new id and a later time, encoded and named as the store does it.
     */
    private fun addOldReports(saved: BugReportDraft, count: Int) {
        repeat(count) { i ->
            now += 10
            val report = saved.copy(id = UUID.randomUUID().toString(), createdAt = now, updatedAt = now, whatHappened = "$i")
            File(dir, "${report.id}.json").writeText(Json.encodeToString(BugReportDraft.serializer(), report))
        }
        assertEquals(count + 1, runBlocking { store.count() })
    }

    @Test
    fun saveNewGivesIdAndTimestamps() = runBlocking {
        val saved = store.save(draft("one"))
        assertTrue(saved.id.isNotEmpty())
        assertEquals(1_000L, saved.createdAt)
        assertEquals(saved, store.get(saved.id))
    }

    @Test
    fun editKeepsIdAndCreatedAtAndMovesUpdatedAt() = runBlocking {
        val first = store.save(draft("one"))
        now = 5_000
        val edited = store.save(first.copy(whatHappened = "two"))
        assertEquals(first.id, edited.id)
        assertEquals(1_000L, edited.createdAt)
        assertEquals(5_000L, edited.updatedAt)
        assertEquals("two", store.get(first.id)?.whatHappened)
        assertEquals(1, store.count())
    }

    @Test
    fun listIsNewestFirst() = runBlocking {
        val a = save("a")
        val b = save("b")
        val c = save("c")
        assertEquals(listOf(c.id, b.id, a.id), store.observeAll().first().map { it.id })
    }

    @Test
    fun deleteAndDeleteAll() = runBlocking {
        val a = save("a")
        save("b")
        store.delete(a.id)
        assertNull(store.get(a.id))
        assertEquals(1, store.count())
        store.deleteAll()
        assertEquals(0, store.count())
        assertTrue(store.observeAll().first().isEmpty())
    }

    @Test
    fun refusesNewReportAtLimitButAllowsEditing() {
        val first = save("0")
        addOldReports(first, BugReportFormatter.MAX_SAVED - 1)
        try {
            save("extra")
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            // expected
        }
        runBlocking {
            assertEquals(BugReportFormatter.MAX_SAVED, store.count())
            store.save(first.copy(whatHappened = "edited"))
            assertEquals(BugReportFormatter.MAX_SAVED, store.count())
        }
    }

    @Test
    fun removeOldestIfFullDropsTheOldest() {
        val oldest = save("oldest")
        addOldReports(oldest, BugReportFormatter.MAX_SAVED - 1)
        val newest = save("newest", removeOldest = true)
        runBlocking {
            assertEquals(BugReportFormatter.MAX_SAVED, store.count())
            assertNull(store.get(oldest.id))
            assertEquals(newest.id, store.observeAll().first().first().id)
        }
    }

    @Test
    fun damagedFilesCountTowardTheLimitAndGoFirst() {
        addOldReports(save("first"), BugReportFormatter.MAX_SAVED - 3)
        val bad1 = File(dir, "broken-1.json").apply { writeText("{ not json") }
        val bad2 = File(dir, "broken-2.json").apply { writeText("{ not json") }
        try {
            save("extra")
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            // expected
        }
        assertTrue(bad1.exists() && bad2.exists())

        val newest = save("newest", removeOldest = true)

        assertTrue(bad1.exists() != bad2.exists())
        assertEquals(BugReportFormatter.MAX_SAVED, dir.listFiles()!!.size)
        runBlocking { assertEquals(newest.id, store.observeAll().first().first().id) }
    }

    @Test
    fun damagedFileIsSkippedAndLeftAlone() = runBlocking {
        val good = save("good")
        val bad = File(dir, "broken.json").apply { writeText("{ not json") }
        assertEquals(listOf(good.id), store.observeAll().first().map { it.id })
        assertEquals(1, store.count())
        assertTrue(bad.exists())
        assertEquals("{ not json", bad.readText())
    }

    @Test
    fun refusesEmptyReportAlsoWhenEditing() = runBlocking {
        val saved = store.save(draft("kept"))
        val empty = listOf(
            draft("  "),
            BugReportDraft(includeCrashReport = true),
            saved.copy(whatHappened = "\n", includeCrashReport = true),
        )
        for (report in empty) {
            try {
                store.save(report)
                fail("expected IntegrityException")
            } catch (e: IntegrityException) {
                // expected
            }
        }
        assertEquals(1, store.count())
        assertEquals("kept", store.get(saved.id)?.whatHappened)
    }

    @Test
    fun rejectsUnsafeIdAndTooLongField() = runBlocking {
        for (bad in listOf(draft("x", id = "../evil"), draft("x".repeat(BugReportFormatter.MAX_FIELD + 1)))) {
            try {
                store.save(bad)
                fail("expected IntegrityException")
            } catch (e: IntegrityException) {
                // expected
            }
        }
        assertNull(store.get("../evil"))
        assertNotEquals(null, store.save(draft("ok")))
    }
}
