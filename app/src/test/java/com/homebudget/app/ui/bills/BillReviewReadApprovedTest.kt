package com.homebudget.app.ui.bills

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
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
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.TestViewModels
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Read again and Rotate on an approved bill only add left-out lines. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
class BillReviewReadApprovedTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val billDate = LocalDateTime.of(2026, 11, 18, 19, 5)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }
    private var ocrLines: List<OcrLine> = emptyList()
    /** When set, a reading waits for it. */
    private var gate: CompletableDeferred<Unit>? = null
    /** When set, a reading fails with it. */
    private var failure: IOException? = null
    private val ocr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> {
            gate?.await()
            failure?.let { throw it }
            return ocrLines
        }
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var bills: BillRepository
    private val messages = UserMessages()
    private var accountId = 0L
    private var group = 0L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock, settings)
        bills = BillRepository(
            db, clock, BillImageStore(context), ocr, repos.writer, repos.expenseFamily, stockSteps = repos.stockSteps(),
        )
        runBlocking {
            settings.setHouseholdStock(true)
            accountId = repos.accounts().save(Account(name = "Cash", type = AccountType.CASH, openingBalance = 100_000))
            group = repos.categories().save(
                Category(0, "Made-up pantry", CategoryKind.EXPENSE, "misc", 0xFF112233, trackStock = true),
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

    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    /** One row of text under the other. */
    private fun page(vararg texts: String) =
        texts.mapIndexed { i, text -> OcrLine(text, left = 0, top = i * 40, right = 400, bottom = i * 40 + 20) }

    private fun photo(): String = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "approved-src.jpg")
        source.outputStream().use { Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        BillImageStore(context).import(Uri.fromFile(source))
    }

    private fun milk(name: String = "Milk", amount: Long = 1_000) = BillItem(
        position = 0, description = name, amount = amount, categoryId = group,
        quantityMilli = 2_000, unit = "PCS", packMilli = 500_000, packUnit = "ML",
    )

    /** An approved bill with a photo and one line, whose total is that line. */
    private fun approved(line: BillItem = milk(), date: LocalDateTime = billDate): Long {
        val name = photo()
        return runBlocking {
            val id = bills.createDraft(name, accountId)
            bills.approve(bills.get(id)!!.copy(merchant = "Made-up Mart", billDate = date, total = line.amount), listOf(line))
            id
        }
    }

    private fun open(billId: Long, bills: BillRepository = this.bills): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)), bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        return vm
    }

    private fun read(vm: BillReviewViewModel) {
        vm.readText()
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.readMessage != null })
    }

    /** The same bills, opened by a member whose changes wait for the Admin. */
    private fun memberBills(): BillRepository {
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("member-1", "Member", FamilyRole.REVIEWER, AppMode.SHARED)
        }
        val writer = VersionedWriter(db, clock, identity, SharedSpaceProvider, SnapshotJsonCodec(db))
        return BillRepository(
            db, clock, BillImageStore(ApplicationProvider.getApplicationContext()), ocr, writer,
            RoomExpenseFamilyRepository(db, clock, writer),
        )
    }

    private fun rotate(vm: BillReviewViewModel, version: Int = 1) {
        vm.rotatePhoto()
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.photoVersion == version })
    }

    private fun update(vm: BillReviewViewModel) = runBlocking {
        vm.approve()
        withTimeout(10_000) { vm.done.first() }
    }

    private fun BillReviewViewModel.names() = state.value.lines.map { it.description }
    private fun readItem(name: String, amount: Long) = BillItem(position = 0, description = name, amount = amount, categoryId = null)

    @Test
    fun eachExistingLineAccountsForOneReadLineOnly() {
        val two = listOf(readItem("Milk", 1_000), readItem(" milk ", 1_000))
        val one = listOf<Pair<String, Long?>>("MILK" to 1_000L)
        assertEquals(listOf(" milk "), unmatchedReadLines(one, two).map { it.description })
        assertEquals(emptyList<BillItem>(), unmatchedReadLines(one + one, two))
        assertEquals(emptyList<BillItem>(), unmatchedReadLines(one + one, two.take(1)))
    }

    @Test
    fun namesIgnoreSpacingAndCaseButNotWordsAndAmountsMustBeEqual() {
        val existing = listOf<Pair<String, Long?>>("Brown  Bread" to 2_500L, "Milk" to null)
        assertEquals(emptyList<BillItem>(), unmatchedReadLines(existing, listOf(readItem("brown bread", 2_500))))
        assertEquals(1, unmatchedReadLines(existing, listOf(readItem("Brown Bread 1kg", 2_500))).size)
        assertEquals(1, unmatchedReadLines(existing, listOf(readItem("Brown Bread", 2_600))).size)
        assertEquals(1, unmatchedReadLines(existing, listOf(readItem("Milk", 1_000))).size)
    }

    @Test
    fun newLinesAreAddedAsLeftOutAndEverythingElseStays() {
        val vm = open(approved())
        val before = vm.state.value
        ocrLines = page(
            "OTHER SHOP", "Date 01/10/2026 09:15", "Milk 10.00", "Zorblat 25.00", "Grand Total 99.00",
        )

        read(vm)

        val after = vm.state.value
        assertEquals("Your bill is unchanged. 1 new line was added as left out.", after.readMessage)
        assertEquals(before.lines.single(), after.lines.first())
        val added = after.lines.last()
        assertEquals("Zorblat", added.description)
        assertFalse(added.included)
        assertNull(added.categoryId)
        assertNull(added.link.itemUid)
        assertEquals(before.merchant, after.merchant)
        assertEquals(before.date, after.date)
        assertEquals(before.time, after.time)
        assertEquals(before.totalText, after.totalText)
        assertEquals(before.itemsTotal, after.itemsTotal)
        assertTrue(after.dirty)
        assertEquals(emptyList<String>(), after.problems)
    }

    @Test
    fun aCorrectedNameOrAmountLeavesTheReadLineToBeAddedAsLeftOut() {
        ocrLines = page("Milk 10.00")
        listOf(milk(name = "Whole Milk"), milk(amount = 1_200)).forEach { corrected ->
            val vm = open(approved(corrected))

            read(vm)

            assertEquals(listOf(corrected.description, "Milk"), vm.names())
            assertEquals(listOf(true, false), vm.state.value.lines.map { it.included })
            assertEquals(corrected.amount, vm.state.value.itemsTotal)
        }
    }

    @Test
    fun aSecondReadAddsNothingAlsoAfterSaveAndReopen() {
        val id = approved()
        val vm = open(id)
        ocrLines = page("Milk 10.00", "Zorblat 25.00", "Quibble 5.00")
        read(vm)
        assertEquals("Your bill is unchanged. 2 new lines were added as left out.", vm.state.value.readMessage)

        read(vm)
        assertEquals("Your bill is unchanged. No new lines were found.", vm.state.value.readMessage)
        assertEquals(listOf("Milk", "Zorblat", "Quibble"), vm.names())
        update(vm)

        val again = open(id)
        read(again)

        assertEquals("Your bill is unchanged. No new lines were found.", again.state.value.readMessage)
        assertEquals(listOf("Milk", "Zorblat", "Quibble"), again.names())
        assertFalse(again.state.value.dirty)
    }

    @Test
    fun savingAfterAReadLeavesExpensesStockAndLearnedGroupsAsTheyWere() {
        val id = approved()
        fun expenses() = runBlocking { db.transactionDao().getForBill(id) }
        fun firstLine() = runBlocking { bills.items(id).first() }
        fun stockItems() = runBlocking { db.stockDao().getAllItems() }
        val expensesBefore = expenses()
        val lineBefore = firstLine()
        val stockBefore = stockItems()
        assertNotNull(lineBefore.link.itemUid)
        val vm = open(id)
        ocrLines = page("Milk 10.00", "Zorblat 25.00")
        read(vm)

        // Done at once: no Missed item question and no stock question for the left-out line.
        update(vm)

        assertNull(vm.state.value.stockQuestion)
        assertFalse(vm.state.value.missedItemDialog)
        assertEquals(expensesBefore, expenses())
        assertEquals(lineBefore, firstLine())
        assertEquals(stockBefore, stockItems())
        assertFalse("zorblat" in runBlocking { bills.learnedRules() })
    }

    @Test
    fun rotatingAlsoOnlyAddsAndARotationThatFindsNothingChangesNoLine() {
        val vm = open(approved())
        val line = vm.state.value.lines.single()

        rotate(vm)

        assertEquals("No text was found. Try a sharper, well-lit photo, or add the items yourself.", vm.state.value.readMessage)
        assertEquals(listOf(line), vm.state.value.lines)
        assertEquals("Made-up Mart", vm.state.value.merchant)
        assertFalse(vm.state.value.dirty)

        ocrLines = page("OTHER SHOP", "Zorblat 25.00", "Grand Total 25.00")
        rotate(vm, version = 2)

        assertEquals("Your bill is unchanged. 1 new line was added as left out.", vm.state.value.readMessage)
        assertEquals(line, vm.state.value.lines.first())
        assertEquals(listOf("Milk", "Zorblat"), vm.names())
        assertEquals("Made-up Mart", vm.state.value.merchant)
    }

    @Test
    fun aDraftIsStillFilledFromTheReading() {
        ocrLines = page("Zorblat 25.00")
        val name = photo()
        val id = runBlocking { bills.createDraft(name, accountId).also { bills.read(it) } }
        val vm = open(id)
        ocrLines = page("GREEN BASKET", "Quibble 40.00", "Grand Total 40.00")

        read(vm)

        assertEquals(listOf("Quibble"), vm.names())
        assertTrue(vm.state.value.lines.single().included)
        assertEquals("40", vm.state.value.totalText.substringBefore('.'))
        assertTrue(vm.state.value.dirty)
    }

    @Test
    fun anEditMadeWhileThePhotoIsReadStays() {
        val vm = open(approved())
        ocrLines = page("Milk 10.00")
        val waiting = CompletableDeferred<Unit>()
        gate = waiting
        vm.readText()
        assertTrue(waitFor { vm.state.value.reading })
        val key = vm.state.value.lines.single().key

        vm.setDescription(key, "Whole Milk")
        vm.setMerchant("Corrected Mart")
        waiting.complete(Unit)
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.readMessage != null })

        assertEquals(listOf("Whole Milk", "Milk"), vm.names())
        assertEquals(listOf(true, false), vm.state.value.lines.map { it.included })
        assertEquals("Corrected Mart", vm.state.value.merchant)
    }

    @Test
    fun identicalReadLinesAreAddedEachOnceAlsoAfterSaveAndReopen() {
        val id = approved()
        val vm = open(id)
        ocrLines = page("Milk 10.00", "Zorblat 25.00", "Zorblat 25.00")
        read(vm)
        assertEquals(listOf("Milk", "Zorblat", "Zorblat"), vm.names())
        update(vm)

        val again = open(id)
        read(again)

        assertEquals("Your bill is unchanged. No new lines were found.", again.state.value.readMessage)
        assertEquals(listOf("Milk", "Zorblat", "Zorblat"), again.names())
        assertEquals(listOf(true, false, false), again.state.value.lines.map { it.included })
    }

    @Test
    fun aFailedReadAndOneInAClosedMonthLeaveTheBillAndSayWhy() {
        ocrLines = page("Milk 10.00", "Zorblat 25.00")
        val failing = open(approved())
        val lines = failing.state.value.lines
        failure = IOException("Made-up read error")
        read(failing)
        assertEquals("Made-up read error", failing.state.value.readMessage)
        assertEquals(lines, failing.state.value.lines)
        assertFalse(failing.state.value.dirty)
        failure = null

        val closed = open(approved(date = billDate.minusMonths(1)))
        val closedLines = closed.state.value.lines
        runBlocking { RoomMonthLockRepository(db, clock, repos.writer).close(YearMonth.of(2026, 10)) }
        read(closed)
        assertEquals("This month is closed. Reopen the month to make changes.", closed.state.value.readMessage)
        assertEquals(closedLines, closed.state.value.lines)
        assertFalse(closed.state.value.dirty)
    }

    @Test
    fun aMemberWhoRotatesIsToldThatOnlyTheAdminTurnsThePhotoAndWhatWasAdded() {
        val adminOnly = "The text was read from the turned photo, but the saved photo can only be turned by the Admin."
        val unchanged = "Your bill is unchanged."
        listOf(
            page("Milk 10.00") to adminOnly,
            page("Milk 10.00", "Zorblat 25.00") to "$adminOnly $unchanged 1 new line was added as left out.",
            page("Milk 10.00", "Zorblat 25.00", "Quibble 5.00") to
                "$adminOnly $unchanged 2 new lines were added as left out.",
        ).forEach { (text, message) ->
            val id = approved()
            val stored = runBlocking { bills.items(id) }
            assertNotNull(stored.single().link.itemUid)
            val vm = open(id, memberBills())
            val before = vm.state.value
            ocrLines = text

            vm.rotatePhoto()
            assertTrue(waitFor { !vm.state.value.reading && vm.state.value.readMessage != null })

            val after = vm.state.value
            assertEquals(message, after.readMessage)
            assertEquals(0, after.photoVersion)
            assertEquals(before.lines.single(), after.lines.first())
            assertEquals(text.size - 1, after.lines.count { !it.included })
            assertEquals(before.date, after.date)
            assertEquals(before.totalText, after.totalText)
            assertEquals(stored, runBlocking { bills.items(id) })
        }
    }

    @Test
    fun stoppingToKeepTheBillWhileThePhotoIsReadStaysStopped() {
        val id = approved()
        runBlocking { bills.setKeepUntil(id, billDate.plusYears(1)) }
        val vm = open(id)
        assertTrue(vm.state.value.storedKept)
        ocrLines = page("Milk 10.00")
        val waiting = CompletableDeferred<Unit>()
        gate = waiting
        vm.readText()
        assertTrue(waitFor { vm.state.value.reading })

        vm.stopKeeping()
        assertTrue(waitFor { !vm.state.value.storedKept })
        waiting.complete(Unit)
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.readMessage != null })

        val saved = runBlocking { bills.get(id)!! }
        assertNull(saved.keepUntil)
        assertTrue(saved.ocrText!!.contains("Milk"))
        assertFalse(vm.state.value.keepEnabled)
    }
}
