package com.homebudget.app.data.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.InMemoryPreferences
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.db.RewardProgramEntity
import com.homebudget.app.data.db.VoucherEntity
import com.homebudget.app.data.db.toStoredDay
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.V8Fixture
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.backup.BackupCodec
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupFile
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.domain.backup.BackupValidator
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.VoucherState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Vouchers, reward programs and expiry dates in backups. All data is made up. */
@RunWith(AndroidJUnit4::class)
class BackupRewardsTest {

    private lateinit var f: V8Fixture
    private val expiry = LocalDate.of(2027, 1, 31).toStoredDay()

    @Before
    fun setUp() {
        f = V8Fixture()
    }

    @After
    fun tearDown() = f.close()

    private suspend fun fill() {
        for (private in listOf(false, true)) {
            for (type in listOf(AccountType.GIFT_CARD, AccountType.RELOADABLE_CARD)) {
                val id = f.account("Fake $type $private", type, private)
                f.db.accountDao().update(f.storedAccount(id).copy(expiresOn = expiry))
            }
            f.db.voucherDao().insert(
                VoucherEntity(
                    name = "Fake Voucher", state = VoucherState.USED, usedOn = LocalDate.of(2026, 11, 1).toStoredDay(),
                    archived = private, isPrivate = private, createdAt = 1, updatedAt = 1,
                ),
            )
            f.db.rewardProgramDao().insert(
                RewardProgramEntity(name = "Fake Points", points = 10, pointsAsOf = LocalDate.of(2026, 11, 1).toStoredDay(), isPrivate = private, createdAt = 1, updatedAt = 1),
            )
        }
    }

    private suspend fun exported(): BackupFile {
        assertTrue(f.backup.exportTo("backup") is ExportResult.Saved)
        val decoded = f.backup.inspect("backup")
        assertTrue(decoded.toString(), decoded is BackupDecodeResult.Valid)
        return (decoded as BackupDecodeResult.Valid).file
    }

    @Test
    fun bothTablesBothTypesAndTheDateSurviveARestoreInBothSpaces() = runTest {
        fill()
        val accounts = f.db.accountDao().getAll().sortedBy { it.id }
        val vouchers = f.db.voucherDao().getAll()
        val programs = f.db.rewardProgramDao().getAll()
        val file = exported()
        DataMaintenanceRepository.deleteAllRows(f.db)

        f.backup.restore(file)

        assertEquals(accounts, f.db.accountDao().getAll().sortedBy { it.id })
        assertEquals(vouchers, f.db.voucherDao().getAll())
        assertEquals(programs, f.db.rewardProgramDao().getAll())
    }

    @Test
    fun aFamilyAdminRestoreGivesEachRecordAFirstVersionInItsOwnSpace() = runTest {
        fill()
        val files = HashMap<String, ByteArray>()
        val storage = object : BackupStorage {
            override suspend fun write(target: String, bytes: ByteArray) { files[target] = bytes }
            override suspend fun read(source: String): ByteArray = files.getValue(source)
            override suspend fun delete(target: String) { files.remove(target) }
        }
        val settings = SettingsRepository(InMemoryPreferences())
        f.db.memberDao().insert(MemberEntity("admin-1", "admin@example.invalid", "Fake Admin", "ADMIN", true, 1, "1", 1))
        settings.setAppMode(AppMode.SHARED)
        settings.setCurrentMemberId("admin-1")
        val backup = BackupRepository(f.db, storage, settings, f.clock, f.images, f.writer)
        assertTrue(backup.exportTo("family") is ExportResult.Saved)

        backup.restore((backup.inspect("family") as BackupDecodeResult.Valid).file)

        val spaces = f.db.voucherDao().getAll().associate { it.uid to it.isPrivate } +
            f.db.rewardProgramDao().getAll().associate { it.uid to it.isPrivate }
        val first = f.db.entityVersionDao().getAll()
            .filter { it.kind == "RESTORE" && it.entityType in setOf("voucher", "reward_program") }
        assertEquals(spaces, first.associate { it.entityUid to it.isPrivate })
        assertEquals(4, first.size)
    }

    @Test
    fun aRefusedFileLeavesTheDataAsItWas() = runTest {
        fill()
        val file = exported()
        val broken = file.copy(vouchers = file.vouchers.map { it.copy(usedOn = null) })
        val before = f.db.voucherDao().getAll()

        assertTrue(runCatching { f.backup.restore(broken) }.isFailure)

        assertEquals(before, f.db.voucherDao().getAll())
    }

    @Test
    fun aFormat10FileRestoresWithoutThem() = runTest {
        fill()
        val file = exported()

        f.backup.restore(file.copy(formatVersion = 10))

        assertTrue(f.db.voucherDao().getAll().isEmpty())
        assertTrue(f.db.rewardProgramDao().getAll().isEmpty())
        assertTrue(f.db.accountDao().getAll().all { it.expiresOn == null })
    }

    @Test
    fun aFormat11FileWithoutTheNewFieldsStillRestores() = runTest {
        fill()
        val json = Json { encodeDefaults = true }
        fun strip(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(
                element.filterKeys { it !in setOf("vouchers", "rewardPrograms", "expiresOn") }.mapValues { strip(it.value) },
            )
            is JsonArray -> JsonArray(element.map(::strip))
            else -> element
        }
        val text = strip(json.parseToJsonElement(json.encodeToString(exported()))).toString()
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use {
                it.putNextEntry(ZipEntry(BackupCodec.ENTRY_NAME))
                it.write(text.toByteArray())
                it.closeEntry()
            }
        }.toByteArray()
        val decoded = BackupCodec.decode(bytes, BackupValidator::validate)
        assertTrue(decoded.toString(), decoded is BackupDecodeResult.Valid)

        f.backup.restore((decoded as BackupDecodeResult.Valid).file)

        assertTrue(f.db.voucherDao().getAll().isEmpty())
        assertTrue(f.db.rewardProgramDao().getAll().isEmpty())
        f.db.accountDao().getAll().forEach { assertNull(it.expiresOn) }
    }
}
