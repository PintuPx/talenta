package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Account and category names: 100 characters (after trimming) is the repository limit. */
@RunWith(AndroidJUnit4::class)
class RepositoryNameLengthTest {
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun expectIntegrity(block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) { /* expected */ }
    }

    private fun category(name: String) = Category(name = name, kind = CategoryKind.EXPENSE, iconKey = "dining", colorArgb = 0xFF000000)

    @Test
    fun `account name of 100 characters is accepted and 101 is rejected`() = runTest {
        val accounts = repos.accounts()
        val ok = "a".repeat(100)
        accounts.save(Account(name = ok, type = AccountType.CASH))
        assertTrue(accounts.observeAccounts().first().any { it.name == ok })

        val before = accounts.observeAccounts().first().size
        expectIntegrity { accounts.save(Account(name = "a".repeat(101), type = AccountType.CASH)) }
        assertEquals(before, accounts.observeAccounts().first().size)
    }

    @Test
    fun `account name length is measured after trimming`() = runTest {
        val accounts = repos.accounts()
        val trimmed = "b".repeat(100)
        accounts.save(Account(name = "  $trimmed  ", type = AccountType.CASH))
        assertTrue(accounts.observeAccounts().first().any { it.name == trimmed })
    }

    @Test
    fun `category name of 100 characters is accepted and 101 is rejected`() = runTest {
        val categories = repos.categories()
        val ok = "c".repeat(100)
        categories.save(category(ok))
        assertTrue(categories.observeCategories().first().any { it.name == ok })

        val before = categories.observeCategories().first().size
        expectIntegrity { categories.save(category("c".repeat(101))) }
        assertEquals(before, categories.observeCategories().first().size)
    }

    @Test
    fun `category name length is measured after trimming`() = runTest {
        val categories = repos.categories()
        val trimmed = "d".repeat(100)
        categories.save(category("  $trimmed  "))
        assertTrue(categories.observeCategories().first().any { it.name == trimmed })
    }
}
