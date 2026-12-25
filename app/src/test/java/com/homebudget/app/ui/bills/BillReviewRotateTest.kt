package com.homebudget.app.ui.bills

import android.content.Context
import org.robolectric.annotation.GraphicsMode
import org.junit.Assert.assertFalse
import android.net.Uri
import android.graphics.Bitmap
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.bill.BillImageStore
import com.homebudget.app.data.bill.BillRepository
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.ItemRuleEntity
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
import com.homebudget.app.domain.model.BillItem
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.common.UserMessage
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Bill review: the Rotate button. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
class BillReviewRotateTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val nov18 = LocalDateTime.of(2026, 11, 18, 19, 5)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val listenerScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private var ocrLines: List<OcrLine> = emptyList()
    /** When set, a turned copy is gone once it was read, so it can't replace the saved photo. */
    private var breakTurnedCopy = false
    /** When set, reading a turned copy runs out of memory. */
    private var noMemoryForTurnedCopy = false
    private val noOcr = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> {
            if (breakTurnedCopy && image.name.startsWith(".turn-")) assertTrue(image.delete())
            if (noMemoryForTurnedCopy && image.name.startsWith(".turn-")) throw OutOfMemoryError()
            return ocrLines
        }
    }

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var writer: VersionedWriter
    private lateinit var bills: BillRepository
    private var identity = WriteIdentity("admin-1", "Admin", FamilyRole.ADMIN, AppMode.SHARED)
    private val messages = UserMessages()
    private val shown = mutableListOf<UserMessage>()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback()).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        val provider = object : IdentityProvider {
            override suspend fun current() = identity
        }
        writer = VersionedWriter(db, clock, provider, SharedSpaceProvider, SnapshotJsonCodec(db))
        bills = BillRepository(db, clock, BillImageStore(context), noOcr, writer, RoomExpenseFamilyRepository(db, clock, writer))
        listenerScope.launch { messages.messages.collect { shown += it } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        listenerScope.cancel()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
    }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun groups() = runBlocking {
        db.categoryDao().getAll().filter { it.kind == CategoryKind.EXPENSE && it.parentId != null }.map { it.id }
    }

    private fun draft(): Long = runBlocking { bills.createDraft(null, db.accountDao().getAll().first().id) }

    private fun posted(group: Long): Long {
        val id = draft()
        runBlocking {
            bills.approve(
                bills.get(id)!!.copy(merchant = "Fresh Mart", billDate = nov18),
                listOf(BillItem(position = 0, description = "Milk", amount = 1_000, categoryId = group)),
            )
        }
        return id
    }

    private fun open(billId: Long): BillReviewViewModel {
        val vm = viewModels.track(BillReviewViewModel(
            SavedStateHandle(mapOf("id" to billId)), bills, repos.accounts(), repos.categories(), settings,
            BillImageStore(ApplicationProvider.getApplicationContext()), messages,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        assertTrue(waitFor { vm.state.value.let { !it.loading && it.allAccounts.isNotEmpty() && it.allCategories.isNotEmpty() } })
        return vm
    }

    /** A draft with a photo that was already read once, so opening it does not read it again. */
    private fun photoDraft(): Long = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "rotate-src.jpg")
        source.outputStream().use { Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val name = BillImageStore(context).import(Uri.fromFile(source))
        val id = bills.createDraft(name, db.accountDao().getAll().first().id)
        bills.read(id)
        id
    }

    private fun rotate(vm: BillReviewViewModel) {
        vm.rotatePhoto()
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.photoVersion == 1 })
    }

    @Test
    fun rotatingKeepsTypedLinesWhenNoItemsAreRead() {
        val vm = open(photoDraft())
        assertFalse(vm.state.value.userEdited)
        vm.addLine("Rice", 1_000)
        assertTrue(vm.state.value.userEdited)

        rotate(vm)

        assertEquals(listOf("Rice"), vm.state.value.lines.map { it.description })
    }

    @Test
    fun aFailedRotateShowsAFriendlyMessageAndKeepsPhotoAndLines() {
        val id = photoDraft()
        val vm = open(id)
        vm.addLine("Rice", 1_000)
        val images = BillImageStore(ApplicationProvider.getApplicationContext())
        val name = runBlocking { bills.get(id)!!.imageFile!! }
        val before = images.file(name)!!.readBytes()
        breakTurnedCopy = true

        vm.rotatePhoto()
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.readMessage != null })

        assertEquals("The photo couldn't be turned. Try again.", vm.state.value.readMessage)
        assertEquals(0, vm.state.value.photoVersion)
        assertEquals(listOf("Rice"), vm.state.value.lines.map { it.description })
        assertArrayEquals(before, images.file(name)!!.readBytes())
    }

    @Test
    fun runningOutOfMemoryWhileRotatingShowsAFriendlyMessageAndKeepsPhotoAndLines() {
        val id = photoDraft()
        val vm = open(id)
        vm.addLine("Rice", 1_000)
        val images = BillImageStore(ApplicationProvider.getApplicationContext())
        val name = runBlocking { bills.get(id)!!.imageFile!! }
        val before = images.file(name)!!.readBytes()
        val text = runBlocking { bills.get(id)!!.ocrText }
        noMemoryForTurnedCopy = true

        vm.rotatePhoto()
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.readMessage != null })

        assertEquals("The photo couldn't be turned. Try again.", vm.state.value.readMessage)
        assertEquals(0, vm.state.value.photoVersion)
        assertEquals(listOf("Rice"), vm.state.value.lines.map { it.description })
        assertArrayEquals(before, images.file(name)!!.readBytes())
        assertEquals(text, runBlocking { bills.get(id)!!.ocrText })
    }

    @Test
    fun rotatingAnUntouchedReadingReplacesWhatWasRead() {
        ocrLines = listOf(OcrLine("WRONG WAY SHOP NAME HERE"))
        val vm = open(photoDraft())
        vm.readText()
        assertTrue(waitFor { !vm.state.value.reading && vm.state.value.merchant.isNotEmpty() })
        assertFalse(vm.state.value.userEdited)
        ocrLines = listOf(OcrLine("GREEN BASKET"), OcrLine("Veggie 40.00"), OcrLine("Grand Total 40.00"))

        rotate(vm)

        assertEquals("GREEN BASKET", vm.state.value.merchant)
        assertEquals(listOf("Veggie"), vm.state.value.lines.map { it.description })
    }
}
