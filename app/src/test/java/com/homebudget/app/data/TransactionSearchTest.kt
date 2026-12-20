package com.homebudget.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionFilter
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The Transactions search: wildcard characters, main group names and the space. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class TransactionSearchTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val at = LocalDateTime.of(2026, 11, 19, 9, 0)

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private var cash = 0L
    private var main = 0L
    private var group = 0L
    private var other = 0L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        runBlocking {
            cash = repos.accounts().save(Account(name = "Test cash", type = AccountType.CASH))
            main = repos.categories().save(category("Workshop"))
            group = repos.categories().save(category("Timber", parent = main))
            other = repos.categories().save(category("Sundries"))
        }
    }

    @After
    fun tearDown() = db.close()

    private fun category(name: String, parent: Long? = null) =
        Category(name = name, kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699, parentId = parent)

    private fun line(item: String, categoryId: Long) = ExpenseLine(item = item, categoryId = categoryId, amount = 100_00)

    private suspend fun add(note: String = "", payee: String = "", categoryId: Long = other, lines: List<ExpenseLine> = emptyList()) =
        repos.transactions().save(
            Transaction(
                type = TransactionType.EXPENSE, amount = 100_00, accountId = cash, categoryId = if (lines.isEmpty()) categoryId else null,
                occurredAt = at, note = note, payee = payee, lines = lines,
            ),
        )

    private suspend fun search(text: String) =
        repos.transactions().observeFiltered(TransactionFilter(query = text)).first().map { it.id }.toSet()

    @Test
    fun percentUnderscoreAndBackslashMatchOnlyThemselves() {
        runBlocking {
            val percent = add(note = "50% off")
            val plain = add(note = "500 off")
            val underscore = add(payee = "a_b stores")
            add(payee = "axb stores")
            val backslash = add(note = "box\\lid")
            val line = add(lines = listOf(line("100% juice", other)))
            add(lines = listOf(line("1000 nails", other)))

            assertEquals(setOf(percent, line), search("%"))
            assertEquals(setOf(percent), search("50%"))
            assertEquals(setOf(underscore), search("_"))
            assertEquals(setOf(underscore), search("a_b"))
            assertEquals(setOf(backslash), search("\\"))
            assertEquals(setOf(plain), search("500"))
        }
    }

    @Test
    fun aMainGroupNameFindsEntriesAndLinesInItsGroups() {
        runBlocking {
            val entry = add(categoryId = group)
            val direct = add(categoryId = main)
            val line = add(lines = listOf(line("Plank", group)))
            add(categoryId = other)

            assertEquals(setOf(entry, direct, line), search("worksh"))
            assertEquals(setOf(entry, line), search("Timber"))
        }
    }

    @Test
    fun aSearchInTheSharedSpaceNeverReturnsPrivateEntries() {
        val privateSpace = object : SpaceProvider {
            override val current: StateFlow<Space> = MutableStateFlow(Space.PRIVATE)
        }
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, privateSpace, SnapshotJsonCodec(db))
        val private = TransactionRepository(db, clock, writer, RoomExpenseFamilyRepository(db, clock, writer), privateSpace)
        runBlocking {
            val account = AccountRepository(db, clock, writer, privateSpace, repos.defaultAccounts)
                .save(Account(name = "Test private", type = AccountType.CASH))
            private.save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 100_00, accountId = account, categoryId = group, occurredAt = at,
                    note = "50%_ note", payee = "Hidden shop",
                ),
            )
            private.save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 100_00, accountId = account, categoryId = null, occurredAt = at,
                    lines = listOf(line("Hidden plank", group)),
                ),
            )

            for (text in listOf("", "%", "_", "note", "Hidden", "Timber", "Workshop")) {
                assertEquals("shared search for '$text'", emptySet<Long>(), search(text))
            }
            assertEquals(2, private.observeFiltered(TransactionFilter(query = "Workshop")).first().size)
        }
    }

    @Test
    fun anEmptyOrBlankQueryListsEverythingButAnEscapedOneDoesNot() {
        runBlocking {
            val plain = add(note = "plain")
            val slash = add(note = "a\\b")
            val all = setOf(plain, slash)

            assertEquals(all, search(""))
            assertEquals(all, search("   "))
            // A lone backslash and a lone percent sign are still text to find, not "no query".
            assertEquals(setOf(slash), search("\\"))
            assertEquals(emptySet<Long>(), search("%"))
        }
    }
}
