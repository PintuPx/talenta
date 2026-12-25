package com.homebudget.app.ui.settings

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.backup.ExportResult
import com.homebudget.app.data.bugreport.BugReportStore
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.IntegrityException
import com.homebudget.app.ui.bugreport.CrashReportProvider
import com.homebudget.app.data.settings.AppSettings
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.ThemeMode
import com.homebudget.app.domain.backup.BackupDecodeResult
import com.homebudget.app.domain.backup.BackupFile
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpSelection
import com.homebudget.app.di.ApplicationScope
import com.homebudget.app.ui.common.UserMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** A validated backup waiting for the user to confirm the restore. */
data class PendingRestore(val file: BackupFile)

/**
 * The one "a backup job is running" flag for the whole app. Settings and Backup and data each have their own
 * [SettingsViewModel], so the flag lives here and both see the same value.
 */
@Singleton
class BackupJobState @Inject constructor() {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** True when this caller got the slot; false when a job already holds it. */
    fun tryStart(): Boolean = _busy.compareAndSet(expect = false, update = true)

    fun finish() {
        _busy.value = false
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val backupRepository: BackupRepository,
    private val maintenance: DataMaintenanceRepository,
    private val messages: UserMessages,
    private val bugReportStore: BugReportStore,
    private val crashReports: CrashReportProvider,
    private val jobState: BackupJobState,
    /** Export, Restore and Clear all data run here, so leaving the page does not cancel them half way. */
    @ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {

    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val busy: StateFlow<Boolean> = jobState.busy

    private val _pendingRestore = MutableStateFlow<PendingRestore?>(null)
    val pendingRestore: StateFlow<PendingRestore?> = _pendingRestore.asStateFlow()

    private val _exportEstimate = MutableStateFlow<Long?>(null)

    /** Bytes the next backup is expected to take, or null while unknown or when it cannot be worked out (D4.4). */
    val exportEstimate: StateFlow<Long?> = _exportEstimate.asStateFlow()
    private var estimateJob: Job? = null

    /** Works the size out in the background; it never blocks or changes an export. */
    fun estimateExportSize() {
        estimateJob?.cancel()
        _exportEstimate.value = null
        estimateJob = viewModelScope.launch { _exportEstimate.value = backupRepository.estimateExportSize()?.toLong() }
    }

    fun clearExportEstimate() {
        estimateJob?.cancel()
        _exportEstimate.value = null
    }

    fun setCurrency(code: String) = viewModelScope.launch { settingsRepository.setCurrency(code) }
    fun setTheme(mode: ThemeMode) = viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    fun setPrivateMode(enabled: Boolean) = viewModelScope.launch { settingsRepository.setPrivateMode(enabled) }
    fun setHelpCategory(category: HelpCategory, enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setHelpCategory(category, enabled) }

    /** Master checkbox: clears all five when all are on, otherwise turns all five on. */
    fun toggleAllHelpCategories() = viewModelScope.launch {
        val current = settingsRepository.settings.first().enabledHelpCategories
        settingsRepository.setAllHelpCategories(HelpSelection.toggleAll(current).isNotEmpty())
    }

    /**
     * Set by the screen after the phone's lock check passed (or the phone has no lock to check with).
     * Used once by the next protected action: turning "Ask for device lock" off, exporting a backup, restoring from
     * a backup or clearing all data. It counts for [CONFIRMATION_LIFETIME_MS] from when it was given.
     * Holds the [SystemClock.elapsedRealtime] of that moment, or null when there is none.
     */
    private var confirmedAt: Long? = null

    fun onDeviceConfirmed() {
        confirmedAt = SystemClock.elapsedRealtime()
    }

    fun clearDeviceConfirmation() {
        confirmedAt = null
    }

    fun hasDeviceConfirmation(): Boolean =
        confirmedAt?.let { SystemClock.elapsedRealtime() - it < CONFIRMATION_LIFETIME_MS } == true

    fun showMessage(text: String) = messages.show(text)

    private fun consumeDeviceConfirmation(): Boolean = hasDeviceConfirmation().also { clearDeviceConfirmation() }

    /** Turning the lock off needs device confirmation first; turning it on never does. */
    fun setAskForDeviceLock(enabled: Boolean) = viewModelScope.launch {
        if (!enabled && settingsRepository.settings.first().askForDeviceLock && !consumeDeviceConfirmation()) {
            messages.show("Confirm with your fingerprint or phone PIN to turn this off")
            return@launch
        }
        settingsRepository.setAskForDeviceLock(enabled)
    }

    /**
     * A backup contains private entries, so with "Ask for device lock" on it needs device confirmation first.
     * [uri] is the file the system picker already created: whenever no backup is written into it, it is deleted again.
     */
    fun export(uri: String) {
        if (jobState.busy.value) {
            clearDeviceConfirmation()
            messages.show(BackupMessages.BUSY)
            discardUnusedFile(uri)
            return
        }
        exportNow(uri)
    }

    private fun discardUnusedFile(uri: String) {
        appScope.launch { backupRepository.discardUnusedFile(uri) }
    }

    private fun exportNow(uri: String) = runBusy {
        if (settingsRepository.settings.first().askForDeviceLock && !consumeDeviceConfirmation()) {
            messages.show("Backup not saved: confirm with your fingerprint or phone PIN first")
            backupRepository.discardUnusedFile(uri)
            return@runBusy
        }
        try {
            when (val result = backupRepository.exportTo(uri)) {
                is ExportResult.Saved -> messages.show(BackupMessages.saved(result))
                is ExportResult.TooLarge -> {
                    backupRepository.discardUnusedFile(uri)
                    messages.show(BackupMessages.tooLarge())
                }
                is ExportResult.Failed -> messages.show("Backup failed: ${result.reason}")
            }
        } catch (e: IOException) {
            backupRepository.discardUnusedFile(uri)
            messages.show("Backup failed: ${e.message ?: "could not write the file"}")
        } catch (e: SecurityException) {
            backupRepository.discardUnusedFile(uri)
            messages.show("Backup failed: permission denied")
        }
    }

    /** Step 1: read and validate. Nothing is changed until [confirmRestore]. */
    fun inspectBackup(uri: String) = runBusy {
        when (val r = backupRepository.inspect(uri)) {
            is BackupDecodeResult.Valid -> _pendingRestore.value = PendingRestore(r.file)
            is BackupDecodeResult.Invalid -> {
                clearDeviceConfirmation()
                messages.show("Cannot restore: ${r.reason}")
            }
        }
    }

    fun cancelRestore() {
        clearDeviceConfirmation()
        _pendingRestore.value = null
    }

    fun confirmRestore() {
        val pending = _pendingRestore.value ?: return
        if (jobState.busy.value) {
            // The confirmation stays open: the user can confirm again when the running job has finished.
            messages.show(BackupMessages.BUSY)
            return
        }
        // Taken now, so a later tap or leaving the page cannot change what this job was started with.
        val confirmed = consumeDeviceConfirmation()
        runBusy {
            if (settingsRepository.settings.first().askForDeviceLock && !confirmed) {
                messages.show("Nothing restored: confirm with your fingerprint or phone PIN first")
                return@runBusy
            }
            // False when the dialog was cancelled in the meantime: then nothing is restored.
            if (!_pendingRestore.compareAndSet(expect = pending, update = null)) return@runBusy
            try {
                messages.show(BackupMessages.restored(backupRepository.restore(pending.file)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.show("Restore failed: ${e.message ?: "your existing data was not changed"}")
            }
        }
    }

    fun clearAllData() {
        val confirmed = consumeDeviceConfirmation()
        runBusy {
            if (settingsRepository.settings.first().askForDeviceLock && !confirmed) {
                messages.show("Nothing deleted: confirm with your fingerprint or phone PIN first")
                return@runBusy
            }
            try {
                maintenance.clearAllData()
            } catch (e: IntegrityException) {
                messages.show(e.message ?: "Could not delete the data")
                return@runBusy
            }
            settingsRepository.clearDefaultAccounts()
            bugReportStore.deleteAll()
            crashReports.clear()
            messages.show("All data deleted")
        }
    }

    /**
     * One job at a time, no queue (D4.2): a second Export, Restore or Clear all data says so instead of silently
     * doing nothing. The job runs in the application scope and the flag is taken before it starts.
     */
    private fun runBusy(block: suspend () -> Unit) {
        if (!jobState.tryStart()) {
            clearDeviceConfirmation()
            messages.show(BackupMessages.BUSY)
            return
        }
        appScope.launch {
            try { block() } finally { jobState.finish() }
        }
    }

    private companion object {
        const val CONFIRMATION_LIFETIME_MS = 2 * 60 * 1000L
    }
}
