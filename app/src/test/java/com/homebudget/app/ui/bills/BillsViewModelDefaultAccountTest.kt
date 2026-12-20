package com.homebudget.app.ui.bills

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.ui.TestViewModels
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillsViewModelDefaultAccountTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val recognizer = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private lateinit var vm: BillsViewModel
    private var bank = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        val images = BillImageStore(context)
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO)) { File(context.cacheDir, "s${System.nanoTime()}.preferences_pb") })
        bills = BillRepository(db, clock, images, recognizer, repos.writer, repos.expenseFamily)
        vm = viewModels.track(BillsViewModel(androidx.lifecycle.SavedStateHandle(), bills, repos.accounts(), images, UserMessages(), settings))
        runBlocking {
            db.accountDao().deleteAll()
            repos.accounts().save(Account(name = "Fund", type = AccountType.INVESTMENT))
            bank = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT))
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun createdAccountId(): Long? = runBlocking {
        vm.createManual()
        val id = withTimeout(10_000) { vm.openBill.first() }
        bills.get(id)!!.accountId
    }

    @Test
    fun draftUsesTheChosenDefaultAccount() {
        val other = runBlocking { repos.accounts().save(Account(name = "Cash", type = AccountType.CASH)) }
        runBlocking { repos.accounts().setDefaultAccount(other) }
        assertEquals(other, createdAccountId())
    }

    @Test
    fun draftSkipsInvestmentAccountsWhenNoDefaultIsSet() {
        assertEquals(bank, createdAccountId())
    }
}
