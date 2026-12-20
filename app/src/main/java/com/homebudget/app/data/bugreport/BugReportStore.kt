package com.homebudget.app.data.bugreport

import android.content.Context
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.data.sync.writeAtomically
import com.homebudget.app.domain.bugreport.BugReportDraft
import com.homebudget.app.domain.bugreport.BugReportFormatter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Saved bug reports: one JSON file each in a private folder (excluded from Android cloud backup and
 * device transfer). Report text is never logged. Damaged files are skipped and left alone.
 */
@Singleton
class BugReportStore(private val dir: File, private val clock: Clock) {
    @Inject constructor(@ApplicationContext context: Context, clock: Clock) : this(File(context.filesDir, DIR_NAME), clock)

    private val lock = Mutex()
    private val all = MutableStateFlow<List<BugReportDraft>>(emptyList())
    private val json = Json { ignoreUnknownKeys = true }

    /** Newest first. */
    fun observeAll(): Flow<List<BugReportDraft>> = flow {
        refresh()
        emitAll(all)
    }

    suspend fun count(): Int = lock.withLock { withContext(Dispatchers.IO) { readAll().size } }

    suspend fun get(id: String): BugReportDraft? = lock.withLock {
        withContext(Dispatchers.IO) { if (validId(id)) read(fileFor(id)) else null }
    }

    /**
     * Saves a report. A blank id makes a new report. At [BugReportFormatter.MAX_SAVED] reports a NEW report is
     * refused ([IntegrityException]) unless [removeOldestIfFull] is true. A report with no typed text is always refused.
     */
    suspend fun save(draft: BugReportDraft, removeOldestIfFull: Boolean = false): BugReportDraft = lock.withLock {
        withContext(Dispatchers.IO) {
            if (BugReportFormatter.isEmpty(draft)) throw IntegrityException("A bug report is empty")
            if (draft.whatHappened.length > BugReportFormatter.MAX_FIELD ||
                draft.steps.length > BugReportFormatter.MAX_FIELD ||
                draft.expected.length > BugReportFormatter.MAX_FIELD
            ) throw IntegrityException("A bug report field is too long")
            if (draft.id.isNotEmpty() && !validId(draft.id)) throw IntegrityException("Invalid bug report id")
            val now = clock.millis()
            val existing = if (draft.id.isEmpty()) null else read(fileFor(draft.id))
            if (existing == null) {
                val files = reportFiles()
                if (files.size >= BugReportFormatter.MAX_SAVED) {
                    if (!removeOldestIfFull) throw IntegrityException("Too many saved bug reports")
                    // Unreadable files count as the oldest; readable ones go by stored time.
                    files.sortedBy { f -> read(f)?.updatedAt ?: Long.MIN_VALUE }
                        .take(files.size - BugReportFormatter.MAX_SAVED + 1)
                        .forEach { it.delete() }
                }
            }
            val id = draft.id.ifEmpty { UUID.randomUUID().toString() }
            val saved = draft.copy(id = id, createdAt = existing?.createdAt ?: now, updatedAt = now)
            writeAtomically(fileFor(id), json.encodeToString(BugReportDraft.serializer(), saved).toByteArray())
            all.value = readAll()
            saved
        }
    }

    suspend fun delete(id: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            if (validId(id)) fileFor(id).delete()
            all.value = readAll()
        }
    }

    suspend fun deleteAll() = lock.withLock {
        withContext(Dispatchers.IO) {
            dir.listFiles { f -> f.isFile && f.name.endsWith(EXT) }?.forEach { it.delete() }
            all.value = emptyList()
        }
    }

    private suspend fun refresh() = lock.withLock { withContext(Dispatchers.IO) { all.value = readAll() } }

    private fun reportFiles(): List<File> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(EXT) } ?: emptyArray()).toList()

    private fun readAll(): List<BugReportDraft> =
        reportFiles()
            .mapNotNull { read(it) }
            .sortedByDescending { it.updatedAt }

    private fun read(file: File): BugReportDraft? {
        if (!file.isFile) return null
        val draft = try {
            json.decodeFromString(BugReportDraft.serializer(), file.readText())
        } catch (e: Exception) {
            return null
        }
        return draft.takeIf { it.id == file.name.removeSuffix(EXT) }
    }

    private fun fileFor(id: String) = File(dir, id + EXT)

    private fun validId(id: String) = id.isNotEmpty() && id.length <= 64 && id.all { it.isLetterOrDigit() || it == '-' }

    private companion object {
        const val DIR_NAME = "bug_reports"
        const val EXT = ".json"
    }
}
