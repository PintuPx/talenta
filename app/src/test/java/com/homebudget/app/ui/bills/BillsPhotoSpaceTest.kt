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
import com.homebudget.app.data.repository.SnapshotJsonCodec
import com.homebudget.app.data.repository.VersionedWriter
import com.homebudget.app.data.repository.WriteIdentity
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.domain.bill.OcrLine
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Collections

/** A bill from the camera or photo picker is created in the space the picker was opened from. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BillsPhotoSpaceTest {
    private val viewModels = TestViewModels()
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val recognizer = object : BillTextRecognizer {
        override suspend fun recognize(image: File): List<OcrLine> = emptyList()
    }
    private val space = FakeSpaceProvider(Space.PRIVATE)
    private val messages = UserMessages()
    private val shown = Collections.synchronizedList(mutableListOf<String>())
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var collector: Job
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var images: BillImageStore
    private lateinit var bills: BillRepository
    private lateinit var settings: SettingsRepository
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repos = TestRepositories(db, clock)
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        images = BillImageStore(context)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(context.cacheDir, "p${System.nanoTime()}.preferences_pb") })
        space.mirrorTo(settings)
        bills = BillRepository(db, clock, images, recognizer, writer, RoomExpenseFamilyRepository(db, clock, writer), space)
        collector = scope.launch { messages.messages.collect { shown += it.text } }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        collector.cancel()
        scope.cancel()
        dsScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(handle: SavedStateHandle = SavedStateHandle()) =
        viewModels.track(BillsViewModel(handle, bills, repos.accounts(space), images, messages, settings))

    private fun photo(): Uri {
        val f = File(context.cacheDir, "pick-${System.nanoTime()}.jpg")
        f.outputStream().use { Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Uri.fromFile(f)
    }

    private fun billCount(private: Boolean): Int =
        db.query("SELECT COUNT(*) FROM bills WHERE is_private = ${if (private) 1 else 0}", null).use { it.moveToFirst(); it.getInt(0) }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    @Test
    fun aPhotoPickedInPrivateModeCreatesAPrivateBill() {
        val vm = vm()
        vm.startPhotoPick()
        vm.createFromPhoto(photo())

        runBlocking { withTimeout(10_000) { vm.openBill.first() } }
        assertEquals(1, billCount(private = true))
        assertEquals(0, billCount(private = false))
    }

    @Test
    fun noBillIsCreatedWhenPrivateModeChangedWhileThePickerWasOpen() {
        val vm = vm()
        vm.startPhotoPick()
        space.switchTo(Space.SHARED)
        vm.createFromPhoto(photo())

        waitFor { PHOTO_SPACE_CHANGED in shown }
        assertEquals(0, billCount(private = true))
        assertEquals(0, billCount(private = false))
    }

    @Test
    fun afterTheAppIsRecreatedThePhotoGoesToTheSpaceItWasTakenIn() {
        val handle = SavedStateHandle()
        vm(handle).startPhotoPick()

        val recreated = vm(handle)
        recreated.createFromPhoto(photo())

        runBlocking { withTimeout(10_000) { recreated.openBill.first() } }
        assertEquals(1, billCount(private = true))
    }

    @Test
    fun afterTheAppIsRecreatedWithPrivateModeOffNoBillIsCreated() {
        val handle = SavedStateHandle()
        vm(handle).startPhotoPick()
        // A new process always starts with Private mode off.
        space.switchTo(Space.SHARED)

        vm(handle).createFromPhoto(photo())

        waitFor { PHOTO_SPACE_CHANGED in shown }
        assertEquals(0, billCount(private = false))
    }

    @Test
    fun aClosedPickerLeavesNoSavedSpaceBehind() {
        val handle = SavedStateHandle()
        val vm = vm(handle)
        vm.startPhotoPick()
        vm.cancelPhotoPick()
        assertTrue(handle.keys().isEmpty())

        // A later result without a new start is not added to any space.
        vm.createFromPhoto(photo())
        waitFor { PHOTO_SPACE_CHANGED in shown }
        assertEquals(0, billCount(private = true))
        assertEquals(0, billCount(private = false))
    }

    private fun storedPhotos(): Int = File(context.filesDir, "bills").listFiles()?.size ?: 0

    @Test
    fun whenPrivateModeChangesWhileThePhotoIsImportedTheFileIsDeletedAndNoBillIsAdded() {
        val source = Uri.parse("content://talenta.test/photo/1")
        val bytes = java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        var opened = 0
        Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(source) {
            // The first read happens while the photo is being copied: Private mode is switched off right then.
            if (opened++ == 0) space.switchTo(Space.SHARED)
            java.io.ByteArrayInputStream(bytes)
        }
        val vm = vm()
        vm.startPhotoPick()
        vm.createFromPhoto(source)

        waitFor { PHOTO_SPACE_CHANGED in shown }
        waitFor { !vm.busy.value }
        assertEquals(0, storedPhotos())
        assertEquals(0, billCount(private = true))
        assertEquals(0, billCount(private = false))
    }

    @Test
    fun aRefusedPhotoAlsoRemovesTheCameraCaptureFile() {
        val capture = File(context.cacheDir, "capture").apply { mkdirs() }.let { File(it, "capture-1.jpg") }
        capture.writeText("x")
        val vm = vm()
        vm.startPhotoPick()
        space.switchTo(Space.SHARED)
        vm.createFromPhoto(photo())

        waitFor { PHOTO_SPACE_CHANGED in shown }
        assertTrue(!capture.exists())
    }

    @Test
    fun createDraftRefusesADifferentSpaceThanTheOneSelectedWhenItWrites() {
        // Private mode is on; a draft for the shared space is refused and nothing is saved.
        val failure = runCatching { runBlocking { bills.createDraft(null, null, Space.SHARED) } }.exceptionOrNull()
        assertTrue(failure is IntegrityException)
        assertEquals(0, billCount(private = true))
        assertEquals(0, billCount(private = false))
    }

    @Test
    fun createDraftForTheSelectedSpaceIsSavedInThatSpace() {
        runBlocking { bills.createDraft(null, null, Space.PRIVATE) }
        assertEquals(1, billCount(private = true))
    }
}
