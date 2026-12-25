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

/** 0.4.0 F3-7: the closed-month message of Change past entries names who can reopen the months. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewReviewerWordingTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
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

    /** An old posted bill in a closed month, then [author] regroups the same item on a new bill: that entry is skipped. */
    private fun skippedMessageFor(author: WriteIdentity): String {
        val (a, b) = runBlocking {
            db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE && it.parentId != null }.map { it.id }.take(2)
        }
        val currentId = runBlocking {
            val account = db.accountDao().getAll().first().id
            val oldId = bills.createDraft(null, account)
            bills.approve(
                bills.get(oldId)!!.copy(merchant = "Fresh Mart", billDate = LocalDateTime.of(2026, 11, 18, 19, 5)),
                listOf(BillItem(position = 0, description = "Milk", amount = 1_000, categoryId = a)),
            )
            val current = bills.createDraft(null, account)
            RoomMonthLockRepository(db, clock, writer).close(YearMonth.of(2026, 11))
            current
        }
        identity = author
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to currentId)), bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        vm.addLine("Milk")
        val key = vm.state.value.lines.last().key
        vm.setCategory(key, a)
        vm.setAmount(key, "5")
        vm.setCategory(key, b)
        vm.resolveCategoryChange(always = true)
        assertTrue(waitFor { vm.state.value.pendingPastCategoryChange != null })
        shown.clear()
        vm.resolvePastCategoryChange()
        assertTrue(waitFor { shown.isNotEmpty() })
        return shown.last().text
    }

    @Test
    fun aReviewerIsToldOnlyTheAdminCanChangeEntriesInClosedMonths() {
        val text = skippedMessageFor(WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED))
        assertEquals("0 changed, 1 skipped because their months are closed. Only the Admin can change those.", text)
    }

    @Test
    fun theAdminIsToldToReopenTheMonths() {
        val text = skippedMessageFor(WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED))
        assertEquals("0 changed, 1 skipped because their months are closed. Reopen the months and try again.", text)
    }
}
