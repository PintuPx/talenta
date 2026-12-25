package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.reminder.NoReminders
import com.homebudget.app.reminder.ReminderChanges
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.StockFormTools
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shared set-up of the A12 entry-screen tests (made-up data only): an in-memory database, the repositories as the
 * app wires them, a fixed clock (20 Nov 2026) and a fixed "today". Call [close] in `@After`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class EditVmKit(root: File, startToday: LocalDate = LocalDate.of(2026, 11, 20)) {
    val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries().build()
    val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(root, "s.preferences_pb") })
    /** With the stock and shopping list steps, as the app wires the save. */
    val repos = TestRepositories(db, clock, settings)
    val recurring: RecurringRepository = repos.recurring()
    val messages = UserMessages()
    val today = TestTodayProvider(startToday)
    private val viewModels = TestViewModels()
    private val discarded = DiscardedEntryStore()

    /** Texts shown as snackbar messages, in order. */
    val shown = CopyOnWriteArrayList<String>()

    init {
        Dispatchers.setMain(Dispatchers.Unconfined)
        CoroutineScope(Dispatchers.Unconfined).launch { messages.messages.collect { shown += it.text } }
    }

    fun close() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    fun account(name: String, type: AccountType = AccountType.CURRENT, opening: Long = 0, card: com.homebudget.app.domain.model.CardDetails? = null): Long =
        runBlocking { repos.accounts().save(Account(name = name, type = type, openingBalance = opening, card = card)) }

    fun category(name: String, kind: CategoryKind = CategoryKind.EXPENSE): Long =
        runBlocking { repos.categories().save(Category(name = name, kind = kind, iconKey = "home", colorArgb = 0xFF336699)) }

    fun handle(
        id: Long = 0, type: String = "EXPENSE", recurringId: Long = 0, repeat: Boolean = false,
        cardPaymentFor: Long = 0, raiseRuleId: Long = 0, raiseCycle: Int = 0, listUids: List<String> = emptyList(),
    ) = SavedStateHandle(
        mapOf(
            "id" to id, "type" to type, "duplicateOf" to 0L, "recurringId" to recurringId, "repeat" to repeat,
            "restoreToken" to 0L, "cardPaymentFor" to cardPaymentFor, "raiseRuleId" to raiseRuleId, "raiseCycle" to raiseCycle,
            "listUids" to listUids.toTypedArray(),
        ),
    )

    fun open(
        h: SavedStateHandle = handle(),
        todayProvider: TodayProvider = today,
        space: SpaceProvider = SharedSpaceProvider,
        reminders: ReminderChanges = NoReminders,
        /** False for a form that closes itself while loading. */
        awaitLoad: Boolean = true,
    ): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            h, repos.transactions(), recurring, repos.accounts(), repos.categories(), settings, messages,
            repos.monthLocks, repos.expenseFamily, repos.bills(), discarded, space, todayProvider, reminders,
            methodRepository = repos.paymentMethods(space), purposeRepository = repos.purposes(space),
            stockTools = StockFormTools(repos.stock(space), repos.shopping(space), settings, repos.monthLocks),
        ))
        if (awaitLoad) waitUntil { vm.state.value.let { !it.loading && (it.notFound || (it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty())) } }
        return vm
    }

    fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    fun saveAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.save()
        withTimeout(10_000) { vm.done.first() }
    }

    fun allTransactions() = runBlocking { repos.transactions().observeAll().first() }
}
