package com.homebudget.app.ui.bills

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.ItemRuleEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Bill review: the Missed item line, Undo across a closed month and Stop keeping by a Reviewer. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewFixesTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var writer: VersionedWriter
    private lateinit var bills: BillRepository
    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        writer = VersionedWriter(db, clock, provider, SharedSpaceProvider, SnapshotJsonCodec(db))
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, writer, RoomExpenseFamilyRepository(db, clock, writer))
        listenerScope.launch { messages.messages.collect { shown += it } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        listenerScope.cancel()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun groups() = runBlocking {
        db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE && it.parentId != null }.map { it.id }
    }

    private fun draft(): Long = runBlocking { bills.createDraft(null, db.accountDao().getAll().first().id) }

    private fun posted(group: Long): Long {
        val id = draft()
        runBlocking {
            bills.approve(
                bills.get(id)!!.copy(merchant = "Fresh Mart", billDate = nov18),
                listOf(BillItem(position = 0, description = "Milk", amount = 1_000, categoryId = group)),
            )
        }
        return id
    }

    private fun open(billId: Long): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)), bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        return vm
    }

    @Test
    fun aStoredMissedItemRuleHasNoEffectOnTheMissedItemLine() {
        val (a, b) = groups()
        runBlocking { db.itemRuleDao().upsert(ItemRuleEntity(key = "missed item", categoryId = a, useCount = 1, updatedAt = 1)) }
        val vm = open(draft())
        vm.addLine("Rice")
        vm.setCategory(vm.state.value.lines.last().key, a)
        vm.setAmount(vm.state.value.lines.last().key, "10")
        vm.setTotal("12")
        vm.approve()
        vm.addMissedItem()
        val missed = vm.state.value.lines.last()

        vm.setCategory(missed.key, b)

        assertNull(vm.state.value.pendingCategoryChange)
        assertEquals(b, vm.state.value.lines.last().categoryId)
    }

    @Test
    fun undoAfterTheMonthWasClosedSaysNothingWasUndone() {
        val (a, b) = groups()
        posted(a)
        val vm = open(draft())
        vm.addLine("Milk")
        val key = vm.state.value.lines.last().key
        vm.setCategory(key, a)
        vm.setAmount(key, "5")
        vm.setCategory(key, b)
        vm.resolveCategoryChange(always = true)
        assertTrue(waitFor { vm.state.value.pendingPastCategoryChange != null })
        shown.clear()
        vm.resolvePastCategoryChange()
        assertTrue(waitFor { shown.any { it.onAction != null } })
        val undo = shown.last { it.onAction != null }.onAction!!
        runBlocking { RoomMonthLockRepository(db, clock, writer).close(YearMonth.of(2026, 11)) }
        shown.clear()

        runBlocking { undo() }

        assertTrue(waitFor { shown.isNotEmpty() })
        assertEquals(BillRepository.UNDO_REFUSED_MONTH_CLOSED, shown.last().text)
    }

    @Test
    fun undoAfterALaterChangeShowsWhyNothingWasUndone() {
        val (a, b) = groups()
        val past = posted(a)
        val vm = open(draft())
        vm.addLine("Milk")
        val key = vm.state.value.lines.last().key
        vm.setCategory(key, a)
        vm.setAmount(key, "5")
        vm.setCategory(key, b)
        vm.resolveCategoryChange(always = true)
        assertTrue(waitFor { vm.state.value.pendingPastCategoryChange != null })
        shown.clear()
        vm.resolvePastCategoryChange()
        assertTrue(waitFor { shown.any { it.onAction != null } })
        val undo = shown.last { it.onAction != null }.onAction!!
        runBlocking { bills.approve(bills.get(past)!!.copy(merchant = "Later Mart"), bills.items(past)) }
        shown.clear()

        runBlocking { undo() }

        assertTrue(waitFor { shown.isNotEmpty() })
        assertEquals(BillRepository.UNDO_REFUSED_CHANGED, shown.last().text)
        assertEquals(b, runBlocking { bills.items(past).single().categoryId })
    }

    @Test
    fun stopKeepingByAReviewerSendsARequestAndKeepsTheSwitchOn() {
        val (a) = groups()
        val id = posted(a)
        runBlocking { bills.setKeepUntil(id, nov18.plusYears(2)) }
        identity = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED)
        val vm = open(id)
        shown.clear()

        vm.stopKeeping()

        assertTrue(waitFor { shown.isNotEmpty() })
        assertEquals(KEEP_REQUEST_SENT, shown.last().text)
        assertTrue(vm.state.value.keepEnabled)
        assertTrue(vm.state.value.storedKept)
        assertEquals(nov18.plusYears(2).toLocalDate(), vm.state.value.keepUntil)
        assertNotNull(runBlocking { bills.get(id)!!.keepUntil })
    }

    @Test
    fun aDeleteByAReviewerSaysItWaitsForApproval() {
        val (a) = groups()
        val id = posted(a)
        identity = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED)
        val vm = open(id)
        shown.clear()

        vm.delete()

        assertTrue(waitFor { shown.isNotEmpty() })
        assertEquals(DELETE_REQUEST_SENT, shown.last().text)
        assertNotNull(runBlocking { bills.get(id) })
    }
}
