package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.domain.history.HISTORY_PAGE_SIZE
import com.homebudget.app.domain.history.HistoryFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** History rows from the 0.1.x upgrade may hold epoch seconds; they must read as real dates, not 1970. */
@RunWith(AndroidJUnit4::class)
class HistoryTimestampTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: RoomHistoryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repository = RoomHistoryRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun secondsValueIsScaledToMillis() {
        assertEquals(SECONDS * 1000L, normalizeEpochMillis(SECONDS))
        assertEquals(1_000L, normalizeEpochMillis(1L))
        assertEquals((EPOCH_SECONDS_LIMIT - 1) * 1000L, normalizeEpochMillis(EPOCH_SECONDS_LIMIT - 1))
    }

    @Test
    fun millisValueIsUnchanged() {
        assertEquals(MILLIS, normalizeEpochMillis(MILLIS))
        assertEquals(EPOCH_SECONDS_LIMIT, normalizeEpochMillis(EPOCH_SECONDS_LIMIT))
        assertEquals(Long.MAX_VALUE, normalizeEpochMillis(Long.MAX_VALUE))
    }

    @Test
    fun zeroAndNegativeValuesAreUnchanged() {
        assertEquals(0L, normalizeEpochMillis(0L))
        assertEquals(-5L, normalizeEpochMillis(-5L))
    }

    @Test
    fun dateKeyOfSecondsValueIsTheRealDate() {
        assertEquals("2025-11-24", historyDateKey(SECONDS, ZoneOffset.UTC))
        assertEquals("2025-11-24 16:00", historyDateTime(SECONDS, ZoneOffset.UTC))
    }

    @Test
    fun dateKeyOfSecondsAndMillisForTheSameInstantMatch() {
        val zone = ZoneId.of("Asia/Kolkata")
        assertEquals(historyDateKey(SECONDS * 1000L, zone), historyDateKey(SECONDS, zone))
        assertEquals(historyDateTime(SECONDS * 1000L, zone), historyDateTime(SECONDS, zone))
    }

    @Test
    fun observeAllShowsSecondsRowWithRealDateAndSortsItByRealTime() = runTest {
        // Upgrade-era row in seconds (2025-11-24) and a later edit in millis (2026-11-18).
        insert("bud-old", SECONDS, type = "budget")
        insert("tx-new", MILLIS, type = "transaction")

        val rows = repository.observeAll().first()

        assertEquals(listOf("tx-new", "bud-old"), rows.map { it.entityUid })
        val old = rows.single { it.entityUid == "bud-old" }
        assertEquals(historyDateKey(SECONDS * 1000L), old.dateKey)
        assertEquals(historyDateTime(SECONDS * 1000L), old.whenLabel)
        assertFalse(old.dateKey.startsWith("1970"))
    }

    @Test
    fun observeAllSortsSecondsRowAfterNewerMillisRowEvenWhenRawValueIsSmaller() = runTest {
        // Raw SQL order (created_at DESC) would put the seconds row last; here it is the newest by real time.
        val newerSeconds = MILLIS / 1000L + 3_600L
        insert("tx-millis", MILLIS)
        insert("bud-seconds", newerSeconds, type = "budget")

        val rows = repository.observeAll().first()

        assertEquals(listOf("bud-seconds", "tx-millis"), rows.map { it.entityUid })
    }

    @Test
    fun theDateFilterUsesTheNormalisedTime() = runTest {
        insert("bud-old", SECONDS, type = "budget")
        insert("tx-new", MILLIS)
        val day = Instant.ofEpochMilli(SECONDS * 1000L).atZone(ZoneId.systemDefault()).toLocalDate()

        assertEquals(listOf("bud-old"), uids(HistoryFilter(from = day, to = day)))
        assertEquals(listOf("tx-new"), uids(HistoryFilter(from = day.plusDays(1))))
    }

    @Test
    fun aSecondsRowAtTheEndOfAPageNeitherRepeatsNorHidesTheNextOne() = runTest {
        repeat(HISTORY_PAGE_SIZE - 1) { insert("new-$it", MILLIS + it) }
        insert("bud-old", SECONDS, type = "budget")
        repeat(3) { insert("older-$it", SECONDS * 1000L - (it + 1) * 1000L) }

        val pages = MutableStateFlow(1)
        val first = repository.observeList(HistoryFilter(), pages).first { !it.loading }
        assertEquals("bud-old", first.rows.last().entityUid)
        pages.value = 2
        val both = repository.observeList(HistoryFilter(), pages).first { !it.loading }

        assertEquals(listOf("older-0", "older-1", "older-2"), both.rows.drop(HISTORY_PAGE_SIZE).map { it.entityUid })
        assertEquals(HISTORY_PAGE_SIZE + 3, both.rows.map { it.id }.toSet().size)
    }

    private suspend fun uids(filter: HistoryFilter): List<String> =
        repository.observeList(filter, MutableStateFlow(1)).first { !it.loading }.rows.map { it.entityUid }

    private suspend fun insert(uid: String, createdAt: Long, type: String = "transaction") {
        db.entityVersionDao().insert(
            EntityVersionEntity(
                entityType = type,
                entityUid = uid,
                version = 1,
                status = "APPROVED",
                baseVersion = 0,
                kind = "ADD",
                deleted = false,
                snapshot = """{"uid":"$uid"}""",
                snapshotFormat = 1,
                authorId = "member-Alice",
                authorName = "Alice",
                createdAt = createdAt,
                eventUid = "evt-$type-$uid-$createdAt",
            ),
        )
    }

    private companion object {
        /** 2025-11-24 16:00:00 UTC in epoch seconds. */
        const val SECONDS = 1_764_000_000L

        /** 2026-11-18 11:06:40 UTC in epoch millis. */
        const val MILLIS = 1_795_000_000_000L
    }
}
