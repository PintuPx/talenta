package com.homebudget.app.ui.edit

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.validation.TxField
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** "Repeat this reload" and the account filled in around gift and reloadable cards (made-up data only). */
@RunWith(AndroidJUnit4::class)
class EditTransactionRewardsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var kit: EditVmKit
    private var food = 0L
    private var pay = 0L

    @Before
    fun setUp() {
        kit = EditVmKit(tmp.root)
        food = kit.category("Fake food")
        pay = kit.category("Fake pay", CategoryKind.INCOME)
    }

    @After
    fun tearDown() = kit.close()

    private fun bank(): Long = kit.account("Fake bank", AccountType.SAVINGS)

    private fun setDefault(id: Long) = runBlocking { kit.repos.accounts().setDefaultAccount(id) }

    private fun cards(): Pair<Long, Long> =
        kit.account("Fake gift card", AccountType.GIFT_CARD) to kit.account("Fake travel card", AccountType.RELOADABLE_CARD)

    private fun reload(type: TransactionType, card: Long, from: Long = 0, category: Long = 0) =
        kit.open(
            kit.handle(type = type.name).apply {
                set("reloadInto", card)
                set("reloadFrom", from)
                set("reloadCategory", category)
                set("reloadAmount", 100_000L)
            },
        )

    // ---- Repeat this reload ----

    @Test
    fun aReloadFromAnAccountOpensAMonthlyTransferIntoTheCard() {
        val bank = bank()
        val (_, card) = cards()

        val state = reload(TransactionType.TRANSFER, card, from = bank).state.value

        assertEquals(TransactionType.TRANSFER, state.type)
        assertEquals(bank, state.accountId)
        assertEquals(card, state.toAccountId)
        assertNull(state.categoryId)
        assertEquals("1000", state.amountText)
        assertEquals(RepeatOption.MONTHLY, state.repeat)
    }

    @Test
    fun aReloadFromOutsideOpensMonthlyIncomeOnTheCard() {
        val (_, card) = cards()

        val state = reload(TransactionType.INCOME, card, category = pay).state.value

        assertEquals(TransactionType.INCOME, state.type)
        assertEquals(card, state.accountId)
        assertNull(state.toAccountId)
        assertEquals(pay, state.categoryId)
        assertEquals("1000", state.amountText)
        assertEquals(RepeatOption.MONTHLY, state.repeat)
    }

    @Test
    fun aGoneCardIsNotFound() {
        bank()

        assertTrue(reload(TransactionType.TRANSFER, 4_321).state.value.notFound)
    }

    @Test
    fun anArchivedCardIsNotFound() {
        bank()
        val (_, card) = cards()
        runBlocking { kit.repos.accounts().setArchived(card, true) }

        assertTrue(reload(TransactionType.TRANSFER, card).state.value.notFound)
    }

    // ---- an expense without an account ----

    /** Two methods and no default one leave a new expense without an account. */
    private fun openWithoutAccount(bank: Long): EditTransactionViewModel {
        val methods = kit.repos.paymentMethods()
        runBlocking {
            for (name in listOf("Fake method A", "Fake method B")) {
                methods.save(PaymentMethod(name = name, type = PaymentMethodType.UPI, accountIds = setOf(bank)))
            }
        }
        val vm = kit.open()
        assertTrue(kit.waitUntil { vm.state.value.paymentMethods.size == 2 })
        assertNull(vm.state.value.accountId)
        return vm
    }

    private fun withValidDefault(change: EditTransactionViewModel.() -> Unit) {
        cards()
        val bank = bank()
        setDefault(bank)
        val vm = openWithoutAccount(bank)

        vm.change()

        assertEquals(bank, vm.state.value.accountId)
    }

    @Test
    fun changingToIncomeFillsAValidDefault() = withValidDefault { setType(TransactionType.INCOME) }

    @Test
    fun changingToTransferFillsAValidDefault() = withValidDefault { setType(TransactionType.TRANSFER) }

    @Test
    fun turningRepeatOnFillsAValidDefault() = withValidDefault { setRepeat(RepeatOption.MONTHLY) }

    private fun assertStaysEmptyAndSaveAsks(category: Long, change: EditTransactionViewModel.() -> Unit) {
        val vm = kit.open()
        assertNull(vm.state.value.accountId)

        vm.change()
        assertNull(vm.state.value.accountId)
        vm.setAmount("10")
        vm.setCategory(category)
        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.errors[TxField.ACCOUNT] != null })
        assertEquals("Choose an account", vm.state.value.errors[TxField.ACCOUNT])
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun incomeWithOnlyCardsStaysWithoutAnAccount() {
        cards()
        assertStaysEmptyAndSaveAsks(pay) { setType(TransactionType.INCOME) }
    }

    @Test
    fun aTransferWithOnlyCardsStaysWithoutAnAccount() {
        cards()
        val vm = kit.open()

        vm.setType(TransactionType.TRANSFER)
        vm.setAmount("10")
        vm.save()

        assertTrue(kit.waitUntil { vm.state.value.errors[TxField.ACCOUNT] != null })
        assertNull(vm.state.value.accountId)
        assertTrue(kit.allTransactions().isEmpty())
    }

    @Test
    fun aRepeatingExpenseWithOnlyCardsStaysWithoutAnAccount() {
        cards()
        assertStaysEmptyAndSaveAsks(food) { setRepeat(RepeatOption.MONTHLY) }
    }

    @Test
    fun aCardNamedAsTheStoredDefaultIsNotFilledIn() {
        val (gift, _) = cards()
        runBlocking {
            val uid = kit.db.accountDao().getById(gift)!!.uid
            kit.repos.defaultAccounts.setUid(Space.SHARED, uid)
            assertNull(kit.repos.accounts().defaultAccountId().first())
        }
        assertStaysEmptyAndSaveAsks(pay) { setType(TransactionType.INCOME) }
    }

    // ---- leaving Transfer with an investment account ----

    private fun leaveTransfer(investment: Long, to: TransactionType): Long? {
        val vm = kit.open(kit.handle(type = TransactionType.TRANSFER.name))
        vm.setAccount(investment)
        assertEquals(investment, vm.state.value.accountId)
        vm.setType(to)
        return vm.state.value.accountId
    }

    @Test
    fun leavingTransferWithAnInvestmentAccountPicksTheDefault() {
        cards()
        val investment = kit.account("Fake fund", AccountType.INVESTMENT)
        val bank = bank()
        setDefault(bank)

        assertEquals(bank, leaveTransfer(investment, TransactionType.INCOME))
        assertEquals(bank, leaveTransfer(investment, TransactionType.EXPENSE))
    }

    @Test
    fun leavingTransferWithoutADefaultPicksNoneNotACard() {
        cards()
        val investment = kit.account("Fake fund", AccountType.INVESTMENT)

        assertNull(leaveTransfer(investment, TransactionType.INCOME))
        assertNull(leaveTransfer(investment, TransactionType.EXPENSE))
    }
}
