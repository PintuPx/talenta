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
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import java.time.ZoneOffset

/** A bill review draft remembers its space: it comes back in that space only. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillReviewDraftSpaceTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }

    private class MutableSpace(initial: Space) : SpaceProvider {
        val flow = MutableStateFlow(initial)
        override val current: StateFlow<Space> = flow
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private var billId = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, repos.writer, repos.expenseFamily)
        runBlocking {
            val accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            billId = bills.createDraft(null, accountId)
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private val settings by lazy { SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") }) }

    private fun open(handle: SavedStateHandle, space: SpaceProvider): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            handle, bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), UserMessages(), space,
            methodRepository = repos.paymentMethods(space), purposeRepository = repos.purposes(space),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.isNotEmpty()) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    private fun handle() = SavedStateHandle(mapOf("id" to billId))

    @Test
    fun theDraftComesBackInTheSameSpace() {
        val space = MutableSpace(Space.PRIVATE)
        val h = handle()
        open(h, space).setMerchant("Made-up Mart")
        assertEquals("Made-up Mart", open(h, space).state.value.merchant)
    }

    @Test
    fun theDraftIsDroppedWhenTheSpaceChanged() {
        val space = MutableSpace(Space.PRIVATE)
        val h = handle()
        open(h, space).setMerchant("Made-up Mart")
        space.flow.value = Space.SHARED
        assertEquals("", open(h, space).state.value.merchant)
    }

    @Test
    fun aDraftOpenedInPrivateKeepsItsSpaceAfterTheSpaceChanges() {
        val space = MutableSpace(Space.PRIVATE)
        val h = handle()
        val vm = open(h, space)
        space.flow.value = Space.SHARED // Private mode was turned off while the screen stayed open

        vm.setMerchant("Made-up Mart")

        assertTrue(h.get<String>("billReviewDraft")!!.contains("\"privateSpace\":true"))
        // So it is still dropped, not restored, in the shared space.
        assertEquals("", open(h, space).state.value.merchant)
    }

    @Test
    fun aDraftSavedWithoutASpaceIsDropped() {
        val h = handle()
        h["billReviewDraft"] = """{"merchant":"Old draft","dirty":true}"""
        assertEquals("", open(h, MutableSpace(Space.SHARED)).state.value.merchant)
    }
}
