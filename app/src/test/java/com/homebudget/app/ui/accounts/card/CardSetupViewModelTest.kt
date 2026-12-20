package com.homebudget.app.ui.accounts.card

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.TestTodayProvider
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillingCycle
import com.homebudget.app.domain.model.CardDetails
import com.homebudget.app.ui.accounts.AccountEditorHandoff
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.readDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The card setup screen's rules (row 226, acceptance 2-4). Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class CardSetupViewModelTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 11, 20)
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private val yen = object : CurrencyProvider {
        override val currencyCode: Flow<String> = flowOf("JPY")
    }

    private fun handle(id: Long = 0, handoff: String = "") = SavedStateHandle(mapOf("id" to id, "handoff" to handoff))

    private fun vm(
        handle: SavedStateHandle = handle(),
        space: SpaceProvider = SharedSpaceProvider,
        currency: CurrencyProvider = DefaultCurrencyProvider,
    ) = viewModels.track(CardSetupViewModel(repos.accounts(space), UserMessages(), handle, TestTodayProvider(today), currency, space))

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun CardSetupViewModel.opened(): CardSetupForm {
        waitFor { form.value != null }
        return form.value!!
    }

    /**
     * Waits until a saved card has opened AND its form is in the restore draft. The account is read in the
     * background; with Dispatchers.Main unconfined in tests the draft is written on that thread, so an edit typed
     * before it lands could be overwritten by the older form.
     */
    private fun CardSetupViewModel.openedWithDraft(h: SavedStateHandle): CardSetupForm {
        val f = opened()
        waitFor { h.readDraft(CardSetupViewModel.DRAFT_KEY, CardSetupDraft.serializer())?.id == f.id }
        return f
    }

    private fun accounts(): List<Account> = runBlocking { repos.accounts().observeAccounts().first() }

    private fun CardSetupViewModel.saveAndWait() {
        save()
        waitFor { finished.value || form.value?.saving == false }
    }

    private fun filledNew(v: CardSetupViewModel) {
        v.opened()
        v.setName("Sample Card")
    }

    // ---- new card ----

    @Test
    fun aNewCardOpensWithTheDefaults() {
        val f = vm().opened()
        assertTrue(f.isNew)
        assertEquals("", f.name)
        assertEquals(today, f.balanceDate)
        assertTrue(f.balanceDateRequired)
        assertTrue(f.includeInTotal)
        assertFalse(f.archived)
        assertNull(f.statementDay)
        assertNull(f.dueAfterDays)
        assertNull(f.defaultPaymentAccountId)
        assertFalse(f.paymentExpanded)
        assertEquals("", f.limitText)
        assertEquals("", f.openingText)
    }

    @Test
    fun aMissingNameIsRefusedAndNothingIsSaved() {
        val v = vm()
        v.opened()
        v.saveAndWait()
        assertEquals("Enter a name", v.form.value?.nameError)
        assertFalse(v.form.value!!.saving)
        assertTrue(accounts().isEmpty())
    }

    @Test
    fun aLimitOfZeroIsRefusedAndAnEmptyLimitIsFine() {
        val v = vm()
        filledNew(v)
        v.setLimit("0")
        v.saveAndWait()
        assertEquals("Credit limit must be more than 0.", v.form.value?.limitError)
        assertTrue(accounts().isEmpty())

        v.setLimit("")
        v.saveAndWait()
        assertTrue(v.finished.value)
        assertNull(accounts().single().card?.creditLimit)
    }

    @Test
    fun anUnfinishedSumInTheLimitIsRefused() {
        val v = vm()
        filledNew(v)
        v.setLimit("1000+")
        v.saveAndWait()
        assertNotNull(v.form.value?.limitError)
        assertTrue(accounts().isEmpty())
    }

    @Test
    fun aHalfFilledCycleIsRefusedOnTheEmptyHalf() {
        val v = vm()
        filledNew(v)
        v.setStatementDay(15)
        v.saveAndWait()
        assertNull(v.form.value?.statementDayError)
        assertEquals(CARD_CYCLE_ERROR, v.form.value?.dueAfterError)
        assertTrue(accounts().isEmpty())

        v.setStatementDay(null)
        v.setDueAfterDays(20)
        v.saveAndWait()
        assertEquals(CARD_CYCLE_ERROR, v.form.value?.statementDayError)
        assertNull(v.form.value?.dueAfterError)
        assertTrue(accounts().isEmpty())
    }

    @Test
    fun theBalanceDateIsRequiredOnANewCardAndNeverAfterToday() {
        val v = vm()
        filledNew(v)
        v.setBalanceDate(null)
        v.saveAndWait()
        assertEquals("Choose the balance date.", v.form.value?.balanceDateError)

        v.setBalanceDate(today.plusDays(1))
        v.saveAndWait()
        assertEquals("The balance date cannot be after today.", v.form.value?.balanceDateError)
        assertTrue(accounts().isEmpty())

        v.setBalanceDate(today)
        v.saveAndWait()
        assertTrue(v.finished.value)
        assertEquals(today, accounts().single().card?.balanceDate)
    }

    @Test
    fun aCurrencyWithoutDecimalsRefusesAFractionInBothAmounts() {
        val v = vm(currency = yen)
        filledNew(v)
        v.setLimit("250000.50")
        v.setOpening("1000.50")
        v.saveAndWait()
        assertEquals("This currency has no decimals", v.form.value?.limitError)
        assertEquals("This currency has no decimals", v.form.value?.openingError)
        assertTrue(accounts().isEmpty())
    }

    @Test
    fun aDefaultPaymentAccountThatDoesNotQualifyIsRefused() {
        val archivedId = runBlocking { repos.accounts().save(Account(0, "Old savings", AccountType.SAVINGS, 0, true, true)) }
        val v = vm()
        filledNew(v)
        v.setDefaultPaymentAccount(archivedId)
        v.saveAndWait()
        assertNotNull(v.form.value?.paymentError)
        assertTrue(v.form.value!!.paymentExpanded)
        assertEquals(1, accounts().size)
    }

    @Test
    fun aFilledCardIsSavedWithOwedAsANegativeOpeningBalance() {
        val savingsId = runBlocking { repos.accounts().save(Account(0, "Sample Savings", AccountType.SAVINGS, 0)) }
        val v = vm()
        filledNew(v)
        v.setLimit("100000")
        v.setOpening("8000+450")
        v.setBalanceDate(today.minusDays(2))
        v.setStatementDay(15)
        v.setDueAfterDays(20)
        v.setDefaultPaymentAccount(savingsId)
        v.setIncludeInTotal(false)
        v.saveAndWait()

        assertTrue(v.finished.value)
        val card = accounts().first { it.type == AccountType.CREDIT_CARD }
        assertEquals("Sample Card", card.name)
        assertEquals(-845_000L, card.openingBalance)
        assertFalse(card.includeInTotal)
        assertEquals(
            CardDetails(10_000_000L, today.minusDays(2), BillingCycle(15, 20), savingsId),
            card.card,
        )
    }

    @Test
    fun aSecondTapOnSaveDoesNotSaveTwice() {
        val v = vm()
        filledNew(v)
        v.save()
        v.save()
        waitFor { v.finished.value }
        assertEquals(1, accounts().size)
    }

    @Test
    fun theSavedCardDraftIsGoneAfterSaving() {
        val h = handle()
        val v = vm(h)
        filledNew(v)
        v.saveAndWait()
        assertNull(h.get<String>(CardSetupViewModel.DRAFT_KEY))
    }

    // ---- existing card ----

    @Test
    fun anExistingCardWithEmptyFieldsOpensAndSavesUnchanged() {
        val id = runBlocking { repos.accounts().save(Account(0, "Old Card", AccountType.CREDIT_CARD, -50_000, true, false, card = CardDetails())) }
        val before = accounts().single { it.id == id }
        val v = vm(handle(id))
        val f = v.opened()
        assertFalse(f.isNew)
        assertNull(f.balanceDate)
        assertFalse(f.balanceDateRequired)
        assertEquals("500", f.openingText)

        v.saveAndWait()
        assertTrue(v.finished.value)
        assertEquals(before, accounts().single { it.id == id })
    }

    @Test
    fun anExistingCardWithADateCannotLoseIt() {
        val id = runBlocking {
            repos.accounts().save(Account(0, "Dated Card", AccountType.CREDIT_CARD, -1_000, card = CardDetails(balanceDate = today.minusDays(5))))
        }
        val v = vm(handle(id))
        assertTrue(v.opened().balanceDateRequired)
        v.setBalanceDate(null)
        v.saveAndWait()
        assertNotNull(v.form.value?.balanceDateError)
        assertEquals(today.minusDays(5), accounts().single { it.id == id }.card?.balanceDate)
    }

    @Test
    fun statementDay31IsSavedAsIs() {
        val v = vm()
        filledNew(v)
        v.setStatementDay(31)
        v.setDueAfterDays(0)
        v.saveAndWait()
        assertEquals(BillingCycle(31, 0), accounts().single().card?.cycle)
    }

    @Test
    fun aCardThatNoLongerExistsClosesQuietly() {
        val v = vm(handle(9_999))
        waitFor { v.finished.value }
        assertNull(v.form.value)
    }

    @Test
    fun deletingAnUnusedCardClosesTheScreen() {
        val id = runBlocking { repos.accounts().save(Account(0, "Spare Card", AccountType.CREDIT_CARD, 0, card = CardDetails())) }
        val v = vm(handle(id))
        v.opened()
        v.deleteEditing()
        waitFor { v.finished.value }
        assertTrue(accounts().isEmpty())
    }

    // ---- rotation and process death (acceptance 4) ----

    @Test
    fun theTypedValuesComeBackAfterRotationIncludingAnUnfinishedSum() {
        val h = handle()
        val first = vm(h)
        first.opened()
        first.setName("Half done")
        first.setLimit("1000-250+")
        first.setOpening("300")
        first.setBalanceDate(today.minusDays(1))
        first.setStatementDay(31)
        first.setIncludeInTotal(false)
        first.setPaymentExpanded(true)

        val f = vm(h).opened()
        assertEquals("Half done", f.name)
        assertEquals("1000-250+", f.limitText)
        assertEquals("300", f.openingText)
        assertEquals(today.minusDays(1), f.balanceDate)
        assertEquals(31, f.statementDay)
        assertNull(f.dueAfterDays)
        assertFalse(f.includeInTotal)
        assertTrue(f.paymentExpanded)
    }

    @Test
    fun anEditedCardComesBackWithItsIdAndTypedChange() {
        val id = runBlocking { repos.accounts().save(Account(0, "Card", AccountType.CREDIT_CARD, 0, card = CardDetails())) }
        val h = handle(id)
        val first = vm(h)
        first.openedWithDraft(h)
        first.setName("Card renamed")

        val f = vm(h).opened()
        assertEquals(id, f.id)
        assertEquals("Card renamed", f.name)
    }

    // ---- space stamp ----

    @Test
    fun aDraftFromThePrivateSpaceIsNotRestoredIntoTheSharedSpace() {
        val h = handle()
        val privateVm = vm(h, FakeSpaceProvider(Space.PRIVATE))
        privateVm.opened()
        privateVm.setName("Private card")
        assertNotNull(h.get<String>(CardSetupViewModel.DRAFT_KEY))

        val shared = vm(h, FakeSpaceProvider(Space.SHARED))
        assertEquals("", shared.opened().name)
    }

    @Test
    fun aDraftFromThePrivateSpaceIsRestoredInThePrivateSpace() {
        val h = handle()
        val privateVm = vm(h, FakeSpaceProvider(Space.PRIVATE))
        privateVm.opened()
        privateVm.setName("Private card")
        assertEquals("Private card", vm(h, FakeSpaceProvider(Space.PRIVATE)).opened().name)
    }

    @Test
    fun whenTheSpaceChangesWhileOpenNothingIsSavedAndTheDraftIsCleared() {
        listOf(Space.PRIVATE to Space.SHARED, Space.SHARED to Space.PRIVATE).forEach { (from, to) ->
            val h = handle()
            val space = FakeSpaceProvider(from)
            val v = vm(h, space)
            v.opened()
            v.setName("Test card")
            space.switchTo(to)
            v.setName("Test card two")
            v.save()

            assertTrue(v.finished.value)
            assertNull(v.form.value)
            assertNull(h.get<String>(CardSetupViewModel.DRAFT_KEY))
            assertTrue(runBlocking { db.accountDao().observeInSpace(false).first() }.isEmpty())
            assertTrue(runBlocking { db.accountDao().observeInSpace(true).first() }.isEmpty())
        }
    }

    // ---- Type field (D2.10) ----

    @Test
    fun pickingAnotherTypeHandsOverTheValuesWithTheAmountReSigned() {
        val id = runBlocking { repos.accounts().save(Account(0, "Card", AccountType.CREDIT_CARD, -50_000, card = CardDetails())) }
        val h = handle(id)
        val v = vm(h)
        v.opened()
        v.setName("Card two")
        v.setOpening("500")
        v.setIncludeInTotal(false)

        val json = v.changeType(AccountType.SAVINGS)
        val handoff = AccountEditorHandoff.decode(json)
        assertEquals(AccountEditorHandoff(id, "Card two", AccountType.SAVINGS.name, "-500", includeInTotal = false), handoff)
        assertNull(h.get<String>(CardSetupViewModel.DRAFT_KEY))
        // nothing was saved by the type change
        assertEquals("Card", accounts().single { it.id == id }.name)
    }

    @Test
    fun anUnfinishedAmountKeepsThePersonOnTheCardScreenWithTheFieldError() {
        val v = vm()
        filledNew(v)
        v.setOpening("500+")
        assertNull(v.changeType(AccountType.CASH))
        assertNotNull(v.form.value?.openingError)
        assertFalse(v.finished.value)
    }

    @Test
    fun pickingCreditCardAgainChangesNothing() {
        val v = vm()
        filledNew(v)
        assertNull(v.changeType(AccountType.CREDIT_CARD))
    }

    @Test
    fun aHandoffFromTheAccountDialogOpensANewCardWithItsValues() {
        val json = AccountEditorHandoff(0, "From dialog", AccountType.CREDIT_CARD.name, "750", includeInTotal = false).encode()
        val f = vm(handle(0, json)).opened()
        assertTrue(f.isNew)
        assertEquals("From dialog", f.name)
        assertEquals("750", f.openingText)
        assertFalse(f.includeInTotal)
        assertEquals(today, f.balanceDate)
    }

    @Test
    fun aHandoffForAnExistingAccountKeepsItsIdAndLeavesTheDateEmpty() {
        val id = runBlocking { repos.accounts().save(Account(0, "Was savings", AccountType.SAVINGS, 40_000)) }
        val json = AccountEditorHandoff(id, "Was savings", AccountType.CREDIT_CARD.name, "-400").encode()
        val v = vm(handle(id, json))
        val f = v.opened()
        assertEquals(id, f.id)
        assertNull(f.balanceDate)
        assertFalse(f.balanceDateRequired)
        assertEquals("-400", f.openingText)
        v.saveAndWait()
        val saved = accounts().single { it.id == id }
        assertEquals(AccountType.CREDIT_CARD, saved.type)
        assertEquals(40_000L, saved.openingBalance)
    }
}
