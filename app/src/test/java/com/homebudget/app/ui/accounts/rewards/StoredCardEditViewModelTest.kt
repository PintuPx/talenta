package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.SENT_FOR_APPROVAL
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Adding and editing a gift or reloadable card (made-up data only). */
@RunWith(AndroidJUnit4::class)
class StoredCardEditViewModelTest {
    private lateinit var kit: RewardsKit

    @Before
    fun setUp() {
        kit = RewardsKit()
    }

    @After
    fun tearDown() = kit.close()

    private fun open(id: Long = 0, space: SpaceProvider = SharedSpaceProvider): StoredCardEditViewModel {
        val handle = SavedStateHandle(mapOf("id" to id, "type" to AccountType.GIFT_CARD.name))
        val vm = kit.viewModels.track(
            StoredCardEditViewModel(kit.accounts, kit.messages, handle, kit.today, spaceProvider = space),
        )
        assertTrue(kit.waitUntil { vm.state.value.form != null })
        return vm
    }

    private fun gift(expires: Boolean = true) = kit.account(
        "Fake gift card", AccountType.GIFT_CARD, opening = 80_000,
        expiresOn = if (expires) kit.date.plusDays(30) else null,
    )

    private fun saveAndWait(vm: StoredCardEditViewModel) {
        vm.save()
        assertTrue(kit.waitUntil { vm.finished.value })
    }

    @Test
    fun aNewCardIsSavedWithItsValueAndExpiry() {
        val vm = open()
        vm.setName("Fake gift card")
        vm.setValue("800")
        vm.setExpiresOn(kit.date.plusDays(30))
        saveAndWait(vm)

        val card = kit.allAccounts().single()
        assertEquals("Fake gift card", card.name)
        assertEquals(AccountType.GIFT_CARD, card.type)
        assertEquals(80_000L, card.openingBalance)
        assertEquals(kit.date.plusDays(30), card.expiresOn)
    }

    @Test
    fun changingOnlyTheNameKeepsTheExpiry() {
        val id = gift()
        val vm = open(id)
        vm.setName("Fake renamed card")
        saveAndWait(vm)

        val card = kit.stored(id)
        assertEquals("Fake renamed card", card.name)
        assertEquals(kit.date.plusDays(30), card.expiresOn)
        assertEquals(80_000L, card.openingBalance)
    }

    @Test
    fun theStartingValueIsTheOpeningBalanceAndTheRemainingValueIsSeparate() {
        val id = gift()
        val other = kit.account("Fake bank")
        runBlocking {
            kit.transactions.save(
                Transaction(
                    type = TransactionType.TRANSFER, amount = 30_000, accountId = id, toAccountId = other,
                    occurredAt = kit.date.atTime(9, 0),
                ),
            )
        }

        val vm = open(id)

        assertTrue(kit.waitUntil { vm.state.value.remaining == 50_000L })
        assertEquals("800", vm.state.value.form?.valueText)
    }

    @Test
    fun aBlankNameShowsItsMessageUnderTheName() {
        val vm = open()
        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.form?.nameError != null })
        assertEquals("Enter a name for the gift card.", vm.state.value.form?.nameError)
        assertNull(vm.state.value.form?.valueError)
        assertTrue(kit.allAccounts().isEmpty())
    }

    @Test
    fun aValueWithTooManyDecimalsShowsAMessageUnderTheValue() {
        val vm = open()
        vm.setName("Fake gift card")
        vm.setValue("10.123")
        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.form?.valueError != null })
        assertNull(vm.state.value.form?.nameError)
        assertTrue(kit.allAccounts().isEmpty())
    }

    @Test
    fun aChangeOfSpaceClosesTheForm() {
        val space = FakeSpaceProvider(Space.SHARED)
        val vm = open(space = space)
        vm.setName("Fake gift card")

        space.switchTo(Space.PRIVATE)

        assertTrue(kit.waitUntil { vm.finished.value })
        assertNull(vm.state.value.form)
        assertTrue(kit.allAccounts().isEmpty())
    }

    @Test
    fun aNewCardAwaitingApprovalSaysSo() {
        kit.asMember()
        val vm = open()
        vm.setName("Fake gift card")
        saveAndWait(vm)

        assertTrue(kit.waitUntil { kit.shown.isNotEmpty() })
        assertEquals(SENT_FOR_APPROVAL, kit.shown.single())
        assertTrue(kit.allAccounts().isEmpty())
    }

    @Test
    fun anEditAwaitingApprovalSaysSoAndLeavesTheCard() {
        val id = gift(expires = false)
        kit.asMember()
        val vm = open(id)
        vm.setName("Fake renamed card")
        saveAndWait(vm)

        assertTrue(kit.waitUntil { kit.shown.isNotEmpty() })
        assertEquals(SENT_FOR_APPROVAL, kit.shown.single())
        assertNotNull(kit.allAccounts().singleOrNull { it.name == "Fake gift card" })
    }
}
