package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.history.HistoryFilter
import com.homebudget.app.domain.history.HistoryList
import java.util.Collections
import java.util.concurrent.Executor
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * History over a large made-up dataset with many versions per entry: what is loaded, in which order, and how much
 * work the loading does. No case measures time.
 */
@RunWith(AndroidJUnit4::class)
class HistoryScaleTest {
    private class Entry(val uid: String, val type: String, val isPrivate: Boolean, val versions: Int, val number: Int)

    private class TestSpace : SpaceProvider {
        val value = MutableStateFlow(Space.SHARED)
        override val current: StateFlow<Space> get() = value
    }

    private lateinit var db: AppDatabase
    private val space = TestSpace()
    private lateinit var repository: RoomHistoryRepository
    private lateinit var rows: List<EntityVersionEntity>
    private val parsed: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val statements: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val others = mutableListOf<AppDatabase>()

    @Before
    fun setUp() {
        db = database()
        repository = repositoryFor(db)
        rows = dataset(
            listOf(Entry("tx-big", "transaction", false, 2_000, 0)) +
                (1..120).map { Entry("tx-$it", "transaction", false, 50, it) } +
                (1..40).map { Entry("acc-$it", "account", false, 50, it) } +
                (1..10).map { Entry("private-$it", "transaction", true, 50, 500 + it) },
        )
    }

    @After
    fun tearDown() {
        db.close()
        others.forEach { it.close() }
    }

    @Test
    fun everyPageTogetherHoldsEachSharedVersionOnceNewestFirst() = runTest(timeout = 5.minutes) {
        db.entityVersionDao().insertAll(rows)

        val list = loadAll()

        assertEquals(expectedIds(isPrivate = false), list.rows.map { it.id })
        assertEquals(10_000, list.rows.size)
        assertFalse(list.hasMore)
    }

    @Test
    fun privateModeHoldsExactlyThePrivateVersions() = runTest(timeout = 5.minutes) {
        db.entityVersionDao().insertAll(rows)
        space.value.value = Space.PRIVATE

        val list = loadAll()

        assertEquals(expectedIds(isPrivate = true), list.rows.map { it.id })
        assertEquals(500, list.rows.size)
    }

    @Test
    fun oldAndNewVersionsOfABusyEntryStayReachableWithTheirChanges() = runTest(timeout = 5.minutes) {
        db.entityVersionDao().insertAll(rows)

        val big = loadAll().rows.filter { it.entityUid == "tx-big" }.associateBy { it.version }
        assertEquals(listOf(HistoryChange("Amount", "₹119.99", "₹120.00")), big.getValue(2_000).changes)
        assertEquals(listOf(HistoryChange("Amount", "₹100.01", "₹100.02")), big.getValue(2).changes)

        parsed.clear()
        val versions = repository.observeEntity("transaction", "tx-big").first()!!.versions
        assertEquals((2_000 downTo 1).toList(), versions.map { it.version })
        assertEquals(2_000, parsed.size)
    }

    @Test
    fun loadingParsesOnlyWhatThePagesNeed() = runTest(timeout = 5.minutes) {
        db.entityVersionDao().insertAll(rows)
        val pages = MutableStateFlow(1)
        val lists = lists(pages)

        assertEquals(50, lists.receive().rows.size)
        val first = parsed.size
        assertTrue("first page parsed $first", first <= 100)
        assertEquals(first, parsed.toSet().size)

        pages.value = 2
        assertEquals(100, lists.receive().rows.size)
        assertTrue("second page parsed ${parsed.size - first}", parsed.size - first <= 100)

        pages.value = Int.MAX_VALUE
        assertEquals(10_000, lists.receive().rows.size)
        assertTrue("all pages parsed ${parsed.size}", parsed.size <= 20_000)
        lists.cancel()
    }

    @Test
    fun aNewVersionAppearsOnTopAndKeepsTheLoadedPages() = runTest(timeout = 5.minutes) {
        db.entityVersionDao().insertAll(rows)
        val lists = lists(MutableStateFlow(2))
        assertEquals(100, lists.receive().rows.size)
        parsed.clear()

        val added = rows.size + 1L
        db.entityVersionDao().insert(
            version(Entry("tx-big", "transaction", false, 2_001, 0), 2_001, added, rows.last().createdAt + STEP),
        )
        val list = lists.receive()

        assertEquals(added, list.rows.first().id)
        assertEquals(100, list.rows.size)
        assertEquals(100, list.rows.map { it.id }.toSet().size)
        assertTrue("reload parsed ${parsed.size}", parsed.size <= 200)
        lists.cancel()
    }

    @Test
    fun theFirstPageRunsTheSameNumberOfStatementsWhateverTheSize() = runTest(timeout = 5.minutes) {
        db.entityVersionDao().insertAll(rows)
        val large = statementsForFirstPage(repository)

        val small = database().also { others += it }
        small.entityVersionDao().insertAll(dataset((1..6).map { Entry("tx-$it", "transaction", false, 10, it) }))
        val smallCount = statementsForFirstPage(repositoryFor(small))

        assertTrue(large > 0)
        assertEquals(smallCount, large)
    }

    private suspend fun statementsForFirstPage(of: RoomHistoryRepository): Int {
        statements.clear()
        of.observeList(HistoryFilter(), MutableStateFlow(1)).first { !it.loading }
        return synchronized(statements) {
            // Room's own bookkeeping and the "something was written" signal are not work per row.
            statements.count {
                it.startsWith("SELECT") && "room_table_modification_log" !in it && "COUNT(*)" !in it
            }
        }
    }

    private fun CoroutineScope.lists(pages: StateFlow<Int>) =
        repository.observeList(HistoryFilter(), pages).filter { !it.loading }.produceIn(this)

    private suspend fun loadAll(): HistoryList =
        repository.observeList(HistoryFilter(), MutableStateFlow(Int.MAX_VALUE)).first { !it.loading }

    private fun expectedIds(isPrivate: Boolean): List<Long> = rows.filter { it.isPrivate == isPrivate }
        .sortedWith(compareByDescending<EntityVersionEntity> { it.createdAt }.thenByDescending { it.id })
        .map { it.id }

    private fun database(): AppDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .setQueryCallback(
                object : RoomDatabase.QueryCallback {
                    override fun onQuery(sqlQuery: String, bindArgs: List<Any?>) {
                        statements += sqlQuery.trimStart()
                    }
                },
                Executor { it.run() },
            )
            .build()
    }

    private fun repositoryFor(database: AppDatabase) = RoomHistoryRepository(database, space).also { created ->
        created.parseSnapshot = { text ->
            parsed += text
            Json.parseToJsonElement(text)
        }
    }

    /** Versions of [entries] in a seeded order; every tenth row has the same time as the one before it. */
    private fun dataset(entries: List<Entry>): List<EntityVersionEntity> {
        val order = entries.flatMap { entry -> List(entry.versions) { entry } }.shuffled(Random(SEED))
        val written = HashMap<String, Int>()
        var time = START
        return order.mapIndexed { index, entry ->
            if (index > 0 && index % 10 != 9) time += STEP
            val number = (written[entry.uid] ?: 0) + 1
            written[entry.uid] = number
            version(entry, number, index + 1L, time)
        }
    }

    private fun version(entry: Entry, number: Int, id: Long, createdAt: Long): EntityVersionEntity {
        val amount = 10_000 + number
        val snapshot = if (entry.type == "account") {
            """{"uid":"${entry.uid}","name":"Fake Account ${entry.number}","openingBalance":$amount}"""
        } else {
            """{"uid":"${entry.uid}","type":"EXPENSE","payee":"Fake Shop ${entry.number}","amount":$amount}"""
        }
        return EntityVersionEntity(
            id = id,
            entityType = entry.type,
            entityUid = entry.uid,
            version = number,
            status = "APPROVED",
            baseVersion = number - 1,
            kind = if (number == 1) "ADD" else "EDIT",
            deleted = false,
            snapshot = snapshot,
            snapshotFormat = 1,
            authorId = "me",
            authorName = "You",
            createdAt = createdAt,
            isPrivate = entry.isPrivate,
            eventUid = "evt-$id",
        )
    }

    private companion object {
        const val SEED = 20_261_222
        const val START = 1_795_000_000_000L
        const val STEP = 60_000L
    }
}
