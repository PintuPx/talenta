package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.repository.AccountRepository
import com.homebudget.app.data.repository.CategoryRepository
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.PurposeRepository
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
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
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

/** The entry screen of a private entry that keeps a shared payment method and purpose. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionKeptMethodTest {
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
    fun theKeptSharedMethodAndPurposeAreShownAndTheEntrySaves() {
        val bank = kit.account("Fake bank", AccountType.CURRENT)
        val groceries = kit.category("Groceries")
        val writer = VersionedWriter(kit.db, kit.clock, identity, space, SnapshotJsonCodec(kit.db))
        val family = RoomExpenseFamilyRepository(kit.db, kit.clock, writer)
        val transactions = TransactionRepository(kit.db, kit.clock, writer, family, space)
        val accounts = AccountRepository(kit.db, kit.clock, writer, space, kit.repos.defaultAccounts)
        val methods = PaymentMethodRepository(kit.db, kit.clock, writer, space)
        val purposes = PurposeRepository(kit.db, kit.clock, writer, space)
        val (id, upi, trip) = runBlocking {
            val upi = methods.save(PaymentMethod(name = "UPI app X", type = PaymentMethodType.UPI, accountIds = setOf(bank)))
            val trip = (purposes.create("Fake Trip") as PurposeCreate.Created).id
            val id = transactions.save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = 870, accountId = bank, categoryId = groceries,
                    occurredAt = LocalDateTime.of(2026, 11, 12, 18, 20), paymentMethodId = upi, purposeId = trip,
                ),
            )
            transactions.moveSpace(id, toPrivate = true)
            Triple(id, upi, trip)
        }
        spaceState.value = Space.PRIVATE
        val vm = viewModels.track(
            EditTransactionViewModel(
                kit.handle(id = id), transactions, kit.recurring, accounts,
                CategoryRepository(kit.db, kit.clock, writer, space), kit.settings, kit.messages, kit.repos.monthLocks,
                family, kit.repos.bills(), DiscardedEntryStore(), space, kit.today,
                methodRepository = methods, purposeRepository = purposes,
            ),
        )
        assertTrue(kit.waitUntil { vm.state.value.let { !it.loading && it.selectedMethod != null && it.purposes.isNotEmpty() } })
        assertEquals("UPI app X", vm.state.value.selectedMethod!!.name)
        assertEquals("Fake Trip", vm.state.value.purposes.single().name)

        vm.setNote("Fake note")
        runBlocking {
            vm.save()
            withTimeout(10_000) { vm.done.first() }
        }

        val row = runBlocking { kit.db.transactionDao().getById(id)!! }
        assertEquals(listOf("Fake note", upi, trip, true), listOf(row.note, row.paymentMethodId, row.purposeId, row.isPrivate))
    }
}
