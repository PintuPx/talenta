package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.TransactionRepository
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** The entry screen of a private entry that keeps a shared account. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionKeptAccountTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private val viewModels = TestViewModels()

    private val spaceState = MutableStateFlow(Space.SHARED)
    private val space = object : SpaceProvider {
        override val current: StateFlow<Space> = spaceState
    }
    private val identity = object : IdentityProvider {
        override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
    }

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        kit.close()
    }

    @Test
    fun theKeptSharedAccountIsShownAndTheEntrySaves() {
        val bank = kit.account("Fake bank", AccountType.CURRENT, opening = 1_000_000)
        val groceries = kit.category("Groceries")
        val writer = VersionedWriter(kit.db, kit.clock, identity, space, SnapshotJsonCodec(kit.db))
        val family = RoomExpenseFamilyRepository(kit.db, kit.clock, writer)
        val transactions = TransactionRepository(kit.db, kit.clock, writer, family, space)
        val accounts = AccountRepository(kit.db, kit.clock, writer, space, kit.repos.defaultAccounts)
        val id = runBlocking {
            val id = transactions.save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 870, accountId = bank, categoryId = groceries,
                    occurredAt = LocalDateTime.of(2026, 11, 12, 18, 20),
                ),
            )
            transactions.moveSpace(id, toPrivate = true)
            id
        }
        spaceState.value = Space.PRIVATE
        val vm = viewModels.track(
            EditTransactionViewModel(
                kit.handle(id = id), transactions, kit.recurring, accounts,
                CategoryRepository(kit.db, kit.clock, writer, space), kit.settings, kit.messages, kit.repos.monthLocks,
                family, kit.repos.bills(), DiscardedEntryStore(), space, kit.today,
                methodRepository = kit.repos.paymentMethods(space), purposeRepository = kit.repos.purposes(space),
            ),
        )
        assertTrue(kit.waitUntil { !vm.state.value.loading && vm.state.value.account != null })
        assertEquals("Fake bank", vm.state.value.account!!.name)

        vm.setNote("Fake note")
        runBlocking {
            vm.save()
            withTimeout(10_000) { vm.done.first() }
        }

        val row = runBlocking { kit.db.transactionDao().getById(id)!! }
        assertEquals(Triple("Fake note", bank, true), Triple(row.note, row.accountId, row.isPrivate))
    }
}
