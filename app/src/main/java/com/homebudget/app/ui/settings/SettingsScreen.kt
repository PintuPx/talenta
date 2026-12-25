package com.homebudget.app.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.BuildConfig
import com.homebudget.app.FeatureFlags
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.ThemeMode
import com.homebudget.app.domain.AppVersionLabel
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.ChoiceDialog
import com.homebudget.app.ui.common.ConfirmDialog
import com.homebudget.app.ui.common.DeviceAuthResult
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.LocalDeviceAuthenticator
import com.homebudget.app.ui.common.LocalOwnPickerMarker
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import com.homebudget.app.ui.common.help.HelpListSheet
import java.util.Currency

private enum class SettingsDialog { CURRENCY, THEME, PRIVATE_MODE }

internal const val PICKER_UNAVAILABLE = "No app was found to choose the file. Please try again."

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Returns a function that runs an action after the phone's lock check, when "Ask for device lock" is on
 * (`withDeviceLock(askForDeviceLock, title) { action }`). A confirmation not used before the screen is left or
 * stopped is dropped. It is kept when the screen is only recreated (rotation), and when it stops for the app's own
 * picker, so a pending export still goes through (A9.1).
 */
@Composable
internal fun rememberWithDeviceLock(vm: SettingsViewModel): (Boolean, String, () -> Unit) -> Unit {
    val authenticator = LocalDeviceAuthenticator.current
    val context = LocalContext.current
    val ownPickerMarker = LocalOwnPickerMarker.current
    DisposableEffect(vm) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) vm.clearDeviceConfirmation() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (context.findActivity()?.isChangingConfigurations != true && !ownPickerMarker.isActive()) {
            vm.clearDeviceConfirmation()
        }
    }
    return remember(authenticator, vm) {
        { askForDeviceLock, title, action ->
            if (!askForDeviceLock) {
                action()
            } else {
                authenticator.authenticate(title) { result ->
                    when (result) {
                        // No PIN or biometric on the phone: there is nothing to confirm with.
                        DeviceAuthResult.Success, DeviceAuthResult.NoScreenLock -> {
                            vm.onDeviceConfirmed()
                            action()
                        }
                        DeviceAuthResult.Cancelled -> Unit
                        is DeviceAuthResult.Failed -> vm.showMessage(result.message)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onManageCategories: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenAccounts: () -> Unit = {},
    onOpenBugReports: () -> Unit = {},
    onOpenBudgets: () -> Unit = {},
    onOpenRecurring: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenAdminReview: () -> Unit = {},
    onManageFamily: () -> Unit = {},
    onManageExpenseMembers: () -> Unit = {},
    onOpenMonthClose: () -> Unit = {},
    onOpenMode: () -> Unit = {},
    onOpenBackupAndData: () -> Unit = {},
    onOpenTrackStock: () -> Unit = {},
    onRequestPrivateMode: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    var showHelpList by rememberSaveable { mutableStateOf(false) }
    val withDeviceLock = rememberWithDeviceLock(vm)

    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }) }) { padding ->
        val s = settings
        if (s == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            Section("Household and money")

            SubSection("Financial setup")
            SettingRow(Icons.Filled.AccountBalanceWallet, "Accounts", "Balances, cards and payments", onClick = onOpenAccounts)
            SettingRow(Icons.Filled.Paid, "Currency", currencyLabel(s.currencyCode)) { dialog = SettingsDialog.CURRENCY }
            SettingRow(Icons.Filled.Category, "Categories", "Add, edit or deactivate categories", onClick = onManageCategories)
            if (FeatureFlags.FAMILY_EXPENSES) {
                SettingRow(Icons.Filled.Info, "Expense members and tags", "Assign income and expenses to people", onClick = onManageExpenseMembers)
            }
            SettingRow(Icons.Filled.Inventory2, "Household stock", "Track stock settings", onClick = onOpenTrackStock)

            // Hidden while it has no rows.
            if (FeatureFlags.FAMILY_SHARING) {
                SubSection("Household management")
                if (s.appMode == AppMode.SHARED) {
                    SettingRow(Icons.Filled.Info, "Family members", "Manage members and roles on this phone", onClick = onManageFamily)
                }
                SettingRow(Icons.Filled.Info, "Mode", s.appMode.label, onClick = onOpenMode)
                SettingRow(Icons.Filled.Info, "Review changes", "Approve or reject pending household changes", onClick = onOpenAdminReview)
            }

            SubSection("Financial operations and data")
            SettingRow(Icons.Filled.Savings, "Budgets", "Monthly limits for all spending or per category", onClick = onOpenBudgets)
            SettingRow(Icons.Filled.Repeat, "Repeating transactions", "Rent, salary, subscriptions and EMIs", onClick = onOpenRecurring)
            SettingRow(Icons.Filled.CalendarToday, "Month close", "Close or reopen the previous month", onClick = onOpenMonthClose)
            SettingRow(Icons.Filled.Info, "History", "Review changes to saved entries", onClick = onOpenHistory)
            SettingRow(Icons.Filled.Storage, "Backup and data", "Export, restore or clear data", chevron = true, onClick = onOpenBackupAndData)

            Section("App")

            SubSection("Preferences and security")
            SettingRow(Icons.Filled.DarkMode, "Theme", s.themeMode.label) { dialog = SettingsDialog.THEME }
            ListItem(
                leadingContent = { Icon(Icons.Filled.Lock, contentDescription = null) },
                supportingContent = {
                    Text(if (s.privateMode) "Only private-space data is shown" else "New entries use the shared space")
                },
                trailingContent = {
                    Switch(
                        checked = s.privateMode,
                        onCheckedChange = { enabled ->
                            if (enabled) dialog = SettingsDialog.PRIVATE_MODE else vm.setPrivateMode(false)
                        },
                    )
                },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Private mode")
                    HelpIcon(HelpIds.SETTINGS_PRIVATE_MODE)
                }
            }
            ListItem(
                leadingContent = { Icon(Icons.Filled.Lock, contentDescription = null) },
                supportingContent = {
                    Text(if (s.askForDeviceLock) "Confirm with fingerprint or your phone PIN" else "Private mode starts without device confirmation")
                },
                trailingContent = {
                    Switch(
                        checked = s.askForDeviceLock,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                vm.setAskForDeviceLock(true)
                            } else {
                                withDeviceLock(true, "Turn off device lock") { vm.setAskForDeviceLock(false) }
                            }
                        },
                    )
                },
            ) { Text("Ask for device lock") }

            SubSection("Help and information")
            HelpPreferencesRow(
                enabled = s.enabledHelpCategories,
                onToggleCategory = { vm.setHelpCategory(it, it !in s.enabledHelpCategories) },
                onToggleAll = vm::toggleAllHelpCategories,
            )
            SettingRow(Icons.AutoMirrored.Filled.HelpOutline, "Help", "Understand features and settings") { showHelpList = true }
            SettingRow(Icons.Filled.BugReport, "Report a bug", "Write, save and share a bug report", onClick = onOpenBugReports)
            SettingRow(Icons.Filled.PrivacyTip, "Privacy", "How your data is handled", onClick = onOpenPrivacy)
            VersionRow(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
        }
    }

    if (showHelpList) HelpListSheet(onDismiss = { showHelpList = false })

    when (dialog) {
        SettingsDialog.CURRENCY -> ChoiceDialog(
            title = "Currency",
            options = MoneyFormatter.SUPPORTED,
            selected = settings?.currencyCode,
            label = ::currencyLabel,
            onSelect = { vm.setCurrency(it); dialog = null },
            onDismiss = { dialog = null },
        )
        SettingsDialog.THEME -> ChoiceDialog(
            title = "Theme",
            options = ThemeMode.entries,
            selected = settings?.themeMode,
            label = { it.label },
            onSelect = { vm.setTheme(it); dialog = null },
            onDismiss = { dialog = null },
        )
        SettingsDialog.PRIVATE_MODE -> ConfirmDialog(
            title = "Turn on Private mode?",
            message = "Private mode shows only this phone's private data, excludes it from shared totals and blocks screenshots. It turns off when you leave Talenta.",
            confirmLabel = "Turn on",
            destructive = false,
            onConfirm = { dialog = null; onRequestPrivateMode() },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

private fun currencyLabel(code: String): String =
    runCatching { "$code · ${Currency.getInstance(code).displayName}" }.getOrDefault(code)

/** A main group heading (bold, with a thin divider above): "Household and money", "App". */
@Composable
internal fun Section(title: String) {
    Column {
        HorizontalDivider(Modifier.padding(top = 8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
        )
    }
}

/** A sub-group heading (small grey capitals, M050-27). */
@Composable
private fun SubSection(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp).semantics { heading() },
    )
}

@Composable
internal fun VersionRow(versionName: String, versionCode: Long) {
    val spoken = AppVersionLabel.spoken(versionName, versionCode)
    ListItem(
        leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
        supportingContent = {
            Text(AppVersionLabel.short(versionName, versionCode), Modifier.semantics { contentDescription = spoken })
        },
        // The spoken label above already starts with "Version".
    ) { Text("Version", Modifier.clearAndSetSemantics {}) }
}

/** A tappable row. [chevron]: it opens another screen; [danger]: drawn in the warning colour (Clear all data). */
@Composable
internal fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    chevron: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, contentDescription = null, tint = if (danger) tint else LocalContentColor.current) },
        supportingContent = { Text(subtitle, color = tint) },
        trailingContent = if (chevron) {
            { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
        } else null,
    ) { Text(title, color = tint) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            listOf(
                "Your data stays on this device" to
                    "All your records are stored only in this app's private storage on your device: transactions, accounts, categories, " +
                    "budgets, repeating transactions, bills and bill photos, payment methods, purposes, stock, the shopping list, " +
                    "vouchers, reward points, expense members and tags, History, saved bug reports, the last crash report and settings. " +
                    "Copies leave the app only when you export or share them yourself, such as a backup, a CSV export or a bug report. " +
                    "No account or registration is needed.",
                "Bill photos and text reading" to
                    "Bill photos are taken with your camera app or chosen with the system photo picker, so the app needs no camera " +
                    "or storage permission. Each photo is copied into the app's private storage (re-saved without its original " +
                    "metadata, such as location). The text on the bill is read on your device by Google ML Kit's built-in text " +
                    "recognition model; the photo is never uploaded. ML Kit's usage-statistics component has been removed from the app.",
                "No internet access" to
                    "The app does not request the Internet permission, so it cannot send your data anywhere. " +
                    "There is no advertising, analytics or crash-reporting software in the app.",
                "Reminders" to
                    "Reminders for repeating entries are made on your device. They use two Android permissions: showing notifications, " +
                    "asked for when you first turn on Remind me, and starting after a phone restart, to set the reminders again. " +
                    "A notification never shows an amount. For a private entry it shows only \"A repeating entry is coming up\".",
                "No Android cloud backup" to
                    "Automatic Android cloud backup is turned off for this app. Your data is only copied off the device when you " +
                    "export or share it yourself.",
                "Backup and export files" to
                    "Backups (compressed .zip files) and transaction exports (CSV) are created only when you ask, in a place you choose. " +
                    "They are not encrypted: anyone who can open the file can read your financial records. " +
                    "Keep them private. Bill photos are not included in backups.",
                "Deleting your data" to
                    "Delete a bill to remove it, its photo and the expenses created from it. Use Settings → Backup and data → Clear all data " +
                    "to delete all your records from this device; your settings, such as currency and theme, stay. " +
                    "Uninstalling the app deletes everything.",
                "Storage encryption" to
                    "The app's database is protected by Android's app sandbox and the device's own storage encryption. " +
                    "The app does not add its own database encryption in this version.",
            ).forEach { (h, b) ->
                Text(h, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp).semantics { heading() })
                Text(b, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}
