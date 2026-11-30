package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.db.TransactionEntity
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.category.CategoryUsage
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class CategoryUsageTest {
    private lateinit var db: AppDatabase
    private val space = TestSpaceProvider()
    private lateinit var categories: CategoryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        categories = TestRepositories(db, Clock.systemUTC()).categories(space)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun add(categoryId: Long?, day: Int, isPrivate: Boolean, type: TransactionType = TransactionType.EXPENSE) {
        val accountId = db.accountDao().getAll().first().id
        db.transactionDao().insert(
            TransactionEntity(
                type = type, amount = 100, accountId = accountId, toAccountId = null,
                categoryId = categoryId, isRefund = false,
                occurredAt = FloatingTime.toStored(LocalDateTime.of(2026, 11, day, 12, 0)),
                note = "", payee = "", createdAt = 0, updatedAt = 0, isPrivate = isPrivate,
            ),
        )
    }

    @Test
    fun countsUsesAndLastUsedPerCategory() = runTest {
        val all = db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE }
        val a = all[0].id
        val b = all[1].id
        add(a, 3, false)
        add(a, 9, false)
        add(a, 5, false)
        add(b, 2, false)
        val usage = categories.observeUsage().first()
        assertEquals(CategoryUsage(FloatingTime.toStored(LocalDateTime.of(2026, 11, 9, 12, 0)), 3), usage[a])
        assertEquals(CategoryUsage(FloatingTime.toStored(LocalDateTime.of(2026, 11, 2, 12, 0)), 1), usage[b])
        assertEquals(2, usage.size)
    }

    @Test
    fun spacesAreSeparate() = runTest {
        val a = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE }.id
        add(a, 3, false)
        add(a, 4, true)
        add(a, 5, true)
        assertEquals(1, categories.observeUsage().first().getValue(a).uses)
        space.value.value = Space.PRIVATE
        assertEquals(2, categories.observeUsage().first().getValue(a).uses)
    }

    @Test
    fun emptyWhenUnused() = runTest {
        assertTrue(categories.observeUsage().first().isEmpty())
    }

    private class TestSpaceProvider : SpaceProvider {
        val value = MutableStateFlow(Space.SHARED)
        override val current: StateFlow<Space> get() = value
    }
}
