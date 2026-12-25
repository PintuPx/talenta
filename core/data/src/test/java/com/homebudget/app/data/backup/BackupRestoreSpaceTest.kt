package com.homebudget.app.data.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.db.BillItemEntity
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.repository.V8Fixture
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupStorage
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The space of the History versions a Family Admin's restore records. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class BackupRestoreSpaceTest {

    private lateinit var f: V8Fixture

    private class MemoryStorage : BackupStorage {
        val files = HashMap<String, ByteArray>()
        override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
        override suspend fun read(source: String): ByteArray = files[source] ?: throw java.io.IOException("missing")
        override suspend fun delete(target: String) { files.remove(target) }
    }

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    private suspend fun billWithLine(description: String, isPrivate: Boolean): String {
        val cash = f.db.accountDao().getAll().first().id
        val bill = f.draftBillRow(cash, isPrivate = isPrivate)
        val line = BillItemEntity(
            billId = bill, position = 0, description = description, amount = 100,
            categoryId = f.categoryId("Vegetables"), included = true,
        )
        f.db.billDao().insertItem(line)
        return line.uid
    }

    @Test
    fun restoredBillLinesAreRecordedInTheSpaceOfTheirBill() = runTest {
        f.db.memberDao().insert(
            MemberEntity("admin-1", "admin@example.invalid", "Fake Admin", "ADMIN", true, 1, "0.1", 1),
        )
        val privateLine = billWithLine("Fake private line", isPrivate = true)
        val sharedLine = billWithLine("Fake shared line", isPrivate = false)
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setAppMode(AppMode.SHARED)
        settings.setCurrentMemberId("admin-1")
        val backup = BackupRepository(f.db, MemoryStorage(), settings, f.clock, f.images, f.writer)
        backup.exportTo("backup").let { assertTrue(it.toString(), it is ExportResult.Saved) }
        val decoded = backup.inspect("backup")
        assertTrue(decoded.toString(), decoded is BackupDecodeResult.Valid)

        backup.restore((decoded as BackupDecodeResult.Valid).file)

        assertEquals(listOf("RESTORE" to true), f.versions("bill_item", privateLine).map { it.kind to it.isPrivate })
        assertEquals(listOf("RESTORE" to false), f.versions("bill_item", sharedLine).map { it.kind to it.isPrivate })
    }
}
