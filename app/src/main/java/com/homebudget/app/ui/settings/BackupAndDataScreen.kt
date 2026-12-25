package com.homebudget.app.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.rememberOwnPickerLauncher
import java.time.LocalDate

private enum class BackupDialog { EXPORT_WARNING, CLEAR }

/**
 * The "Backup and data" page (M050-27 frame 4): Export backup, Restore from backup and Clear all data with their
 * dialogs, device-lock checks and busy messages (A9.1, A9.4). Same actions and wording as before the regroup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupAndDataScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val pending by vm.pendingRestore.collectAsStateWithLifecycle()
    val estimate by vm.exportEstimate.collectAsStateWithLifecycle()
    // Kept across rotation: the dialog the user was in, and (in the view model) the device confirmation.
    var dialog by rememberSaveable { mutableStateOf<BackupDialog?>(null) }
    val withDeviceLock = rememberWithDeviceLock(vm)

    val exportLauncher = rememberOwnPickerLauncher(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) vm.clearDeviceConfirmation() else vm.export(uri.toString())
    }
    val importLauncher = rememberOwnPickerLauncher(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) vm.clearDeviceConfirmation() else vm.inspectBackup(uri.toString())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup and data") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            SettingRow(Icons.Filled.FileUpload, "Export backup", "Save all data to a file you choose", chevron = true) {
                val ask = settings?.askForDeviceLock ?: true
                withDeviceLock(ask, "Export backup") {
                    vm.estimateExportSize()
                    dialog = BackupDialog.EXPORT_WARNING
                }
            }
            SettingRow(Icons.Filled.FileDownload, "Restore from backup", "Replace current data with a backup file", chevron = true) {
                val ask = settings?.askForDeviceLock ?: true
                withDeviceLock(ask, "Restore from backup") {
                    try {
                        // Zip for today's backups; the other types keep older plain JSON backups pickable.
                        importLauncher.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "text/plain"))
                    } catch (e: ActivityNotFoundException) {
                        vm.clearDeviceConfirmation()
                        vm.showMessage(PICKER_UNAVAILABLE)
                    } catch (e: SecurityException) {
                        vm.clearDeviceConfirmation()
                        vm.showMessage(PICKER_UNAVAILABLE)
                    }
                }
            }
            SettingRow(
                Icons.Filled.DeleteForever,
                "Clear all data",
                "Delete all your records on this phone",
                danger = true,
            ) {
                val ask = settings?.askForDeviceLock ?: true
                withDeviceLock(ask, "Clear all data") { dialog = BackupDialog.CLEAR }
            }
        }
    }

    when (dialog) {
        BackupDialog.EXPORT_WARNING -> ConfirmDialog(
            title = "Export backup",
            message = "The backup is a compressed .zip file with all your financial records, including bill items. " +
                "It is not encrypted: anyone who opens it can read them. " +
                "Store it somewhere private and only share it with people you trust.\n\n" +
                "Bill photos are not included in the backup; they stay on this device." +
                // Only when the size could be worked out; it never blocks the export.
                (estimate?.let { "\n\n" + BackupMessages.estimate(it) } ?: ""),
            confirmLabel = "Choose location",
            destructive = false,
            onConfirm = {
                dialog = null
                vm.clearExportEstimate()
                try {
                    exportLauncher.launch("talenta-backup-${LocalDate.now()}.zip")
                } catch (e: ActivityNotFoundException) {
                    vm.clearDeviceConfirmation()
                    vm.showMessage(PICKER_UNAVAILABLE)
                } catch (e: SecurityException) {
                    vm.clearDeviceConfirmation()
                    vm.showMessage(PICKER_UNAVAILABLE)
                }
            },
            onDismiss = { dialog = null; vm.clearExportEstimate(); vm.clearDeviceConfirmation() },
        )
        BackupDialog.CLEAR -> {
            var understood by rememberSaveable { mutableStateOf(false) }
            ConfirmDialog(
                title = "Clear all data?",
                message = "This permanently deletes all your records on this device: transactions, accounts, categories, budgets, repeating transactions, " +
                    "bills and bill photos, payment methods, purposes, stock, the shopping list, vouchers, reward points, " +
                    "expense members and tags, History and saved bug reports. " +
                    "Default categories and a Cash account will be recreated. This cannot be undone. " +
                    "Export a backup first if you may need this data.",
                confirmLabel = "Delete everything",
                confirmEnabled = understood,
                onConfirm = {
                    val ask = settings?.askForDeviceLock ?: true
                    // Ask again when no confirmation is held; cancelling the prompt leaves this dialog open.
                    // While a job is running there is no prompt: the view model says it is busy.
                    withDeviceLock(ask && !vm.busy.value && !vm.hasDeviceConfirmation(), "Clear all data") {
                        dialog = null
                        understood = false
                        vm.clearAllData()
                    }
                },
                onDismiss = { dialog = null; understood = false; vm.clearDeviceConfirmation() },
                extraContent = {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { understood = !understood },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = understood, onCheckedChange = null)
                        Text("I understand this cannot be undone", modifier = Modifier.padding(start = 8.dp))
                    }
                },
            )
        }
        null -> Unit
    }

    pending?.let { p ->
        ConfirmDialog(
            title = "Restore this backup?",
            message = "The backup is valid and contains ${p.file.transactions.size} transactions, " +
                "${p.file.accounts.size} accounts and ${p.file.categories.size} categories (currency ${p.file.currencyCode}).\n\n" +
                "Restoring REPLACES all current data on this device. Restoring the same file again will not create duplicates.",
            confirmLabel = "Replace and restore",
            onConfirm = {
                val ask = settings?.askForDeviceLock ?: true
                // Ask again when no confirmation is held; cancelling the prompt leaves this dialog open.
                // While a job is running there is no prompt: the view model says it is busy.
                withDeviceLock(ask && !vm.busy.value && !vm.hasDeviceConfirmation(), "Restore from backup") {
                    vm.confirmRestore()
                }
            },
            onDismiss = vm::cancelRestore,
        )
    }
}
