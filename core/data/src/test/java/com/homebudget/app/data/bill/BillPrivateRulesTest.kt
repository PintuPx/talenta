package com.homebudget.app.data.bill

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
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
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Item rules are shared learning: only the shared space writes them. */
@RunWith(AndroidJUnit4::class)
class BillPrivateRulesTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val recognizer = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var writer: VersionedWriter

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        bills = BillRepository(db, clock, BillImageStore(context), recognizer, writer, RoomExpenseFamilyRepository(db, clock, writer), space)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun veg() = repos.categories().observeCategories().first().first { it.name == "Vegetables" }.id

    private suspend fun approveInSpace(target: Space) {
        spaceState.value = target
        val account = AccountRepository(db, clock, writer, space, repos.defaultAccounts).save(Account(name = "Wallet ${target.name}", type = AccountType.CASH))
        val id = bills.createDraft(null, account)
        val category = if (target == Space.PRIVATE) {
            CategoryRepository(db, clock, writer, space).save(Category(name = "Mine", kind = CategoryKind.EXPENSE, iconKey = "other", colorArgb = 0xFF336699))
        } else veg()
        val bill = bills.get(id)!!.copy(merchant = "Shop", billDate = LocalDateTime.of(2026, 11, 18, 19, 5), total = 4_000)
        bills.approve(bill, listOf(BillItem(position = 0, description = "Veggie", amount = 4_000, categoryId = category)))
    }

    @Test
    fun approvingAPrivateBillLearnsNoItemRules() = runTest {
        approveInSpace(Space.PRIVATE)
        assertTrue(db.itemRuleDao().getAll().isEmpty())
    }

    @Test
    fun approvingASharedBillLearnsItemRules() = runTest {
        approveInSpace(Space.SHARED)
        assertEquals(1, db.itemRuleDao().getAll().size)
    }

    @Test
    fun rememberCategoryInPrivateSpaceWritesNoRule() = runTest {
        spaceState.value = Space.PRIVATE
        bills.rememberCategory("Veggie", veg())
        assertTrue(db.itemRuleDao().getAll().isEmpty())
    }

    @Test
    fun rememberCategoryInSharedSpaceWritesRule() = runTest {
        bills.rememberCategory("Veggie", veg())
        assertEquals(1, db.itemRuleDao().getAll().size)
    }

    @Test
    fun existingRulesStayUnchangedWhenAPrivateBillIsApproved() = runTest {
        bills.rememberCategory("Veggie", veg())
        val before = db.itemRuleDao().getAll()
        approveInSpace(Space.PRIVATE)
        assertEquals(before, db.itemRuleDao().getAll())
    }
}
