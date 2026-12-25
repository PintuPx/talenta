package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.time.ZoneOffset

/** Typing a sum in the amount field of [EditTransactionViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionAmountSumTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            repos.categories().save(
                Category(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699),
            )
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun open(): EditTransactionViewModel {
        val handle = SavedStateHandle(
            mapOf("id" to 0L, "type" to "EXPENSE", "duplicateOf" to 0L, "recurringId" to 0L, "repeat" to false),
        )
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, UserMessages(), repos.monthLocks, repos.expenseFamily, repos.bills(),
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.isNotEmpty()) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        vm.setCategory(vm.state.value.allCategories.first().id)
        return vm
    }

    private fun storedAmounts(): List<Long> = runBlocking {
        repos.transactions().observeAll().first().map { it.amount }
    }

    private fun saveAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.save()
        withTimeout(10_000) { vm.done.first() }
    }

    @Test
    fun savingASumStoresItsResult() {
        val vm = open()
        vm.setAmount("150+50*2")

        saveAndWait(vm)

        assertEquals(listOf(25_000L), storedAmounts())
    }

    @Test
    fun savingAnUnfinishedSumShowsTheWarningAndStoresNothing() {
        val vm = open()
        vm.setAmount("150+")

        vm.save()

        assertEquals("Finish the sum, for example 150+50", vm.state.value.errors[TxField.AMOUNT])
        assertEquals(emptyList<Long>(), storedAmounts())
        assertTrue(!vm.state.value.saving)
    }

    @Test
    fun unfinishedSumIsNotFlaggedWhileTyping() {
        val vm = open()
        vm.setAmount("150+")
        assertNull(vm.state.value.amountTypingWarning)

        vm.setAmount("10/0")
        assertEquals("Can't divide by zero", vm.state.value.amountTypingWarning)

        vm.setAmount("0") // on the way to "0.5": not flagged while typing
        assertNull(vm.state.value.amountTypingWarning)
        vm.save()
        assertEquals("Amount must be more than zero", vm.state.value.errors[TxField.AMOUNT])
    }

    @Test
    fun commitReplacesASumByItsResultAndLeavesOtherTextAlone() {
        val vm = open()
        vm.setAmount("100/3")
        vm.commitAmount()
        assertEquals("33.33", vm.state.value.amountText)

        vm.setAmount("250")
        vm.commitAmount()
        assertEquals("250", vm.state.value.amountText)

        vm.setAmount("150+")
        vm.commitAmount()
        assertEquals("150+", vm.state.value.amountText)
    }

    @Test
    fun savingAPlainNumberStillWorks() {
        val vm = open()
        vm.setAmount("250")

        saveAndWait(vm)

        assertEquals(listOf(25_000L), storedAmounts())
    }
}
