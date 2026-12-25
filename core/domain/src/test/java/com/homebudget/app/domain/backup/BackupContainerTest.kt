package com.homebudget.app.domain.backup

import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.GregorianCalendar
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Format 11 container: a ZIP holding one JSON entry; formats 1 to 10 are plain JSON. Made-up data only. */
class BackupContainerTest {

    private val json = Json { encodeDefaults = true }
    private val validator: (BackupFile) -> String? = BackupValidator::validate

    private val notValid = BackupDecodeResult.Invalid("This is not a valid backup file")
    private val tooLarge = BackupDecodeResult.Invalid("The file is too large to be a backup")
    private val newer =
        BackupDecodeResult.Invalid("This backup was created by a newer version of the app. Please update the app first.")

    private fun fileOf(version: Int = BackupFile.CURRENT_FORMAT_VERSION) = BackupFile(
        formatVersion = version,
        exportedAtEpochMillis = 1L,
        currencyCode = "INR",
        accounts = listOf(BackupAccount(1, "Cash", "CASH", 1_500, true, false, 0, 1, 1, uid = "acc-1")),
        categories = listOf(BackupCategory(10, "Food", "EXPENSE", "dining", 0xFF000000, 0, true, 1, 1, uid = "cat-10")),
        transactions = listOf(
            BackupTransaction(1, "EXPENSE", 1_000, 1, categoryId = 10, occurredAtIso = "2026-11-01T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-1"),
        ),
    )

    private fun plain(f: BackupFile): ByteArray = json.encodeToString(BackupFile.serializer(), f).toByteArray()

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun decode(bytes: ByteArray) = BackupCodec.decode(bytes, validator)

    // ---- writing ----

    @Test
    fun `encode writes one entry with a fixed time and reports the size of the JSON inside`() {
        val f = fileOf()
        val encoded = BackupCodec.encode(f)

        ZipInputStream(ByteArrayInputStream(encoded.bytes)).use { zip ->
            val entry = zip.nextEntry
            assertNotNull(entry)
            assertEquals("backup.json", entry!!.name)
            assertEquals(GregorianCalendar(2000, 0, 1).timeInMillis, entry.time)
            val content = zip.readBytes()
            assertEquals(content.size.toLong(), encoded.unpackedBytes)
            assertArrayEquals(plain(f), content)
            assertNull(zip.nextEntry)
        }
        assertEquals(BackupDecodeResult.Valid(f), decode(encoded.bytes))
        assertArrayEquals(encoded.bytes, BackupCodec.encode(f).bytes)
    }

    @Test
    fun `encode accepts a file of exactly the stored limit and stops one byte below it`() {
        val f = fileOf()
        val size = BackupCodec.encode(f).bytes.size.toLong()

        assertEquals(size, BackupCodec.encode(f, maxBytes = size).bytes.size.toLong())
        try {
            BackupCodec.encode(f, maxBytes = size - 1)
            fail("expected BackupTooLargeException")
        } catch (e: BackupTooLargeException) {
            assertTrue(e.sizeBytes > size - 1)
        }
    }

    @Test
    fun `encode accepts JSON of exactly the unpacked limit and stops one byte below it`() {
        val f = fileOf()
        val unpacked = plain(f).size.toLong()

        assertEquals(unpacked, BackupCodec.encode(f, maxUnpackedBytes = unpacked).unpackedBytes)
        try {
            BackupCodec.encode(f, maxUnpackedBytes = unpacked - 1)
            fail("expected BackupTooLargeException")
        } catch (e: BackupTooLargeException) {
            assertTrue(e.sizeBytes > unpacked - 1)
        }
    }

    // ---- plain JSON ----

    @Test
    fun `plain JSON of formats 1 to 10 is read`() {
        for (version in 1..10) {
            val f = fileOf(version)
            assertEquals("format $version", BackupDecodeResult.Valid(f), decode(plain(f)))
        }
    }

    @Test
    fun `plain JSON of format 11 is refused and of a later format is called newer`() {
        assertEquals(notValid, decode(plain(fileOf(11))))
        assertEquals(newer, decode(plain(fileOf(12))))
    }

    // ---- ZIP ----

    @Test
    fun `a ZIP with the one expected entry of format 11 is read`() {
        val f = fileOf()
        assertEquals(BackupDecodeResult.Valid(f), decode(zipOf("backup.json" to plain(f))))
    }

    @Test
    fun `a ZIP holding an older format is refused`() {
        for (version in listOf(1, 10)) {
            assertEquals("format $version", notValid, decode(zipOf("backup.json" to plain(fileOf(version)))))
        }
    }

    @Test
    fun `an empty ZIP and a ZIP with another or an extra entry are refused`() {
        val content = plain(fileOf())
        val extra = "made-up".toByteArray()

        assertEquals(notValid, decode(zipOf()))
        assertEquals(notValid, decode(zipOf("other.json" to content)))
        assertEquals(notValid, decode(zipOf("data/backup.json" to content)))
        assertEquals(notValid, decode(zipOf("notes.txt" to extra, "backup.json" to content)))
        assertEquals(notValid, decode(zipOf("backup.json" to content, "notes.txt" to extra)))
    }

    @Test
    fun `a later format with extra entries is called newer`() {
        val bytes = zipOf("backup.json" to plain(fileOf(12)), "photos/a.jpg" to byteArrayOf(1, 2, 3))

        assertEquals(newer, decode(bytes))
    }

    @Test
    fun `a ZIP cut off at any of several places is refused`() {
        val bytes = BackupCodec.encode(fileOf()).bytes

        for (length in listOf(2, 10, bytes.size / 2, bytes.size - 22, bytes.size - 1)) {
            assertEquals("length $length", notValid, decode(bytes.copyOf(length)))
        }
    }

    @Test
    fun `a ZIP with one changed byte in its data or checksum is refused`() {
        val bytes = BackupCodec.encode(fileOf()).bytes
        val dataStart = 30 + le16(bytes, 26) + le16(bytes, 28)
        // The data descriptor follows the data: signature, checksum, packed size, unpacked size.
        val descriptor = indexOfSignature(bytes, 7, 8)

        for (position in listOf(dataStart + 10, descriptor + 4)) {
            val changed = bytes.copyOf()
            changed[position] = (changed[position].toInt() xor 0xFF).toByte()
            assertEquals("position $position", notValid, decode(changed))
        }
    }

    @Test
    fun `a ZIP entry marked as encrypted is refused`() {
        val bytes = BackupCodec.encode(fileOf()).bytes
        bytes[6] = (bytes[6].toInt() or 1).toByte()

        assertEquals(notValid, decode(bytes))
    }

    @Test
    fun `an empty file is refused`() {
        assertEquals(BackupDecodeResult.Invalid("The file is empty"), decode(ByteArray(0)))
    }

    // ---- limits when reading ----

    @Test
    fun `the stored limit is accepted when met and refused one byte over`() {
        val f = fileOf()
        val bytes = BackupCodec.encode(f).bytes
        val size = bytes.size.toLong()

        assertEquals(BackupDecodeResult.Valid(f), BackupCodec.decode(bytes, validator, maxBytes = size))
        assertEquals(tooLarge, BackupCodec.decode(bytes, validator, maxBytes = size - 1))
    }

    @Test
    fun `the unpacked limit is accepted when met and refused one byte over`() {
        val f = fileOf()
        val encoded = BackupCodec.encode(f)
        val unpacked = encoded.unpackedBytes

        assertEquals(BackupDecodeResult.Valid(f), BackupCodec.decode(encoded.bytes, validator, maxUnpackedBytes = unpacked))
        assertEquals(tooLarge, BackupCodec.decode(encoded.bytes, validator, maxUnpackedBytes = unpacked - 1))
    }

    @Test
    fun `the unpacked limit counts the bytes read, not the size written in the file`() {
        val encoded = BackupCodec.encode(fileOf())
        val bytes = encoded.bytes.copyOf()
        // Unpacked size in the data descriptor and in the central directory record.
        writeLe32(bytes, indexOfSignature(bytes, 7, 8) + 12, 1)
        writeLe32(bytes, indexOfSignature(bytes, 1, 2) + 24, 1)

        assertEquals(tooLarge, BackupCodec.decode(bytes, validator, maxUnpackedBytes = encoded.unpackedBytes - 1))
    }

    private fun le16(bytes: ByteArray, at: Int) = (bytes[at].toInt() and 0xFF) + (bytes[at + 1].toInt() and 0xFF) * 256

    private fun writeLe32(bytes: ByteArray, at: Int, value: Int) {
        for (k in 0..3) bytes[at + k] = (value shr (8 * k)).toByte()
    }

    /** Position of the last ZIP record that starts "PK", [third], [fourth]. */
    private fun indexOfSignature(bytes: ByteArray, third: Int, fourth: Int): Int {
        val found = (bytes.size - 4 downTo 0).firstOrNull {
            bytes[it] == 'P'.code.toByte() && bytes[it + 1] == 'K'.code.toByte() &&
                bytes[it + 2] == third.toByte() && bytes[it + 3] == fourth.toByte()
        }
        assertNotNull("ZIP record $third $fourth", found)
        return found!!
    }
}
