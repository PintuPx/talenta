package com.homebudget.app

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.LocalActivity
import android.os.Bundle
import android.view.WindowManager
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.crash.BugReport
import com.homebudget.app.crash.CrashReporter
import com.homebudget.app.FeatureFlags
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Row
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.backup.BackupRepository
import com.homebudget.app.data.time.TodayProvider
import com.homebudget.app.di.ApplicationScope
import com.homebudget.app.reminder.ReminderIntents
import com.homebudget.app.reminder.ReminderRunner
import com.homebudget.app.domain.AppVersionLabel
import com.homebudget.app.domain.recurring.PostResult
import com.homebudget.app.ui.common.UserMessage
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import java.time.LocalDate
import com.homebudget.app.ui.wallet.WalletSnapshot
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.data.settings.AppSettings
import com.homebudget.app.data.settings.AppMode
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.ThemeMode
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.BiometricDeviceAuthenticator
import com.homebudget.app.ui.common.DeviceAuthResult
import com.homebudget.app.ui.common.DeviceAuthenticator
import com.homebudget.app.ui.common.LocalDeviceAuthenticator
import com.homebudget.app.ui.common.help.LocalEnabledHelpCategories
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.common.LocalOwnPickerMarker
import com.homebudget.app.ui.common.OwnPickerMarker
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.family.AppModeScreen
import com.homebudget.app.ui.family.FamilyHandOverScreen
import com.homebudget.app.ui.family.FamilyRecoveryScreen
import com.homebudget.app.ui.family.FamilySetupScreen
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.edit.DiscardedEntryStore
import com.homebudget.app.ui.navigation.AppRoot
import com.homebudget.app.ui.navigation.NavigationRequests
import com.homebudget.app.ui.theme.AppTheme
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.homebudget.app.ui.wallet.LauncherIconSwitcher
import com.homebudget.app.ui.wallet.WalletSnapshotLoader
import com.homebudget.app.ui.wallet.WalletWidget
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var ownPickerMarker: OwnPickerMarker

    @Inject lateinit var navigationRequests: NavigationRequests

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated screen keeps its place; only a new start follows a tapped reminder.
        if (savedInstanceState == null) ReminderIntents.handle(intent, navigationRequests)
        enableEdgeToEdge()
        val authenticator = BiometricDeviceAuthenticator(this)
        setContent {
            CompositionLocalProvider(
                LocalDeviceAuthenticator provides authenticator,
                LocalOwnPickerMarker provides ownPickerMarker,
            ) {
                MainContent(authenticator = authenticator)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ReminderIntents.handle(intent, navigationRequests)
    }
}

private enum class FirstLaunchFamilyScreen { SETUP, RECOVERY, HAND_OVER }

@HiltViewModel
class MainViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    val userMessages: UserMessages,
    val discardedEntries: DiscardedEntryStore,
    val navigationRequests: NavigationRequests,
    private val recurring: RecurringRepository,
    private val backup: BackupRepository,
    private val todayProvider: TodayProvider,
    @ApplicationScope private val appScope: CoroutineScope,
    private val walletLoader: WalletSnapshotLoader,
    private val iconSwitcher: LauncherIconSwitcher,
    private val spaceProvider: SpaceProvider,
    private val ownPickerMarker: OwnPickerMarker,
    maintenance: DataMaintenanceRepository,
    @ApplicationContext private val appContext: Context,
    private val reminders: ReminderRunner,
) : ViewModel() {
    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Posting runs one at a time; a request during a run queues exactly one follow-up (row 248). */
    private val postingRun = QueuedRun(viewModelScope) { postDueOnce() }

    private val frontPosting = FrontPosting({ todayProvider.today.value }, postingRun::request)

    init {
        // The date can change while the app stays in front.
        viewModelScope.launch { todayProvider.today.collect { frontPosting.onDay(it) } }
        viewModelScope.launch { clearDiscardedEntryOnReplacement(maintenance.dataReplacements, discardedEntries) }
        // An interrupted restore (D4.1, row 240) is finished at start; the app scope lets it end even if this screen goes.
        appScope.launch {
            try {
                backup.resumePendingRestore()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nothing is logged; the marker stays and the next start tries again.
            }
        }
    }

    /**
     * When the app goes to the background: Private mode turns off, and the launcher icon and widget show this month's
     * wallet level. Both run in the application scope: the screen's own scope is cancelled when the activity finishes,
     * which used to drop the update (row 247).
     */
    fun onBackground() {
        frontPosting.leave()
        appScope.launch { applyBackgroundPrivateRule(ownPickerMarker) { settingsRepository.setPrivateMode(false) } }
        launchWalletUpdate(
            scope = appScope,
            load = { walletLoader.load() },
            applyIcon = { iconSwitcher.apply(it.level) },
            updateWidget = { WalletWidget.update(appContext, it) },
        )
    }

    /** Reads the clock again (app in the foreground, time or time-zone change; row 233). */
    fun tickToday() = todayProvider.tick()

    /** When the app comes to the foreground: Private mode stays on only if it returns from the app's own picker in time. */
    fun onForeground() {
        viewModelScope.launch { applyForegroundPrivateRule(ownPickerMarker) { settingsRepository.setPrivateMode(false) } }
    }

    fun turnOffPrivateMode() {
        viewModelScope.launch { settingsRepository.setPrivateMode(false) }
    }

    fun turnOnPrivateMode() {
        viewModelScope.launch {
            settingsRepository.setPrivateMode(true)
            // Private mode is always off when the app opens, so private repeating transactions catch up
            // here, once the private space is active (the foreground run only posts the current space).
            val active = withTimeoutOrNull(5_000) { spaceProvider.current.first { it == Space.PRIVATE } }
            if (active != null) frontPosting.postAgain()
        }
    }

    fun initializeIndividualModeIfUnset() {
        viewModelScope.launch { settingsRepository.initializeIndividualModeIfUnset() }
    }

    /** Adds repeating transactions that have become due. Called whenever the app comes to the foreground. */
    fun postDueRecurring() = frontPosting.enterAndPost()

    /** Reminders are checked after the run, so none is shown for an entry the run has just added. */
    private suspend fun postDueOnce() = postThenCheck(
        post = {
            val today = todayProvider.today.value
            // Read before posting: the message belongs to the space the run posts for.
            val space = spaceProvider.current.value
            val result = recurring.postDue(today)
            // The space changed meanwhile: the count may belong to either, so it is left to a later run.
            val told = if (spaceProvider.current.value == space) result else result.copy(due = 0)
            showPostResult(told, today, settingsRepository, userMessages, navigationRequests, space)
        },
        check = reminders::check,
    )
}

/** Runs [post] and then [check], also when [post] failed; its failure is passed on afterwards. */
internal suspend fun postThenCheck(post: suspend () -> Unit, check: suspend () -> Unit) {
    try {
        post()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        check()
        throw e
    }
    check()
}

/**
 * When to post while the app is in front: on arriving, and once more when the date changes there. [post] requests a
 * run; [today] is the current date. Call from one thread.
 */
internal class FrontPosting(private val today: () -> LocalDate, private val post: () -> Unit) {
    /** The date last posted for while in front; null in the background. */
    private var postedFor: LocalDate? = null

    fun enterAndPost() {
        postedFor = today()
        post()
    }

    /** A further run for another reason (Private mode turned on); it doesn't bring a left app back to the front. */
    fun postAgain() {
        if (postedFor != null) postedFor = today()
        post()
    }

    fun leave() {
        postedFor = null
    }

    fun onDay(day: LocalDate) {
        val last = postedFor ?: return
        if (day != last) enterAndPost()
    }
}

/**
 * Runs [body] one at a time. A [request] during a run does not start a second run at once and is not lost: the
 * running one loops once more when it ends (row 248: Private mode turned on during the shared run still gets its
 * own run). Call [request] from one thread (the main thread). A failing run is skipped; the next request runs again.
 */
internal class QueuedRun(private val scope: CoroutineScope, private val body: suspend () -> Unit) {
    private var running = false
    private var again = false

    fun request() {
        if (running) {
            again = true
            return
        }
        running = true
        scope.launch {
            try {
                do {
                    again = false
                    try {
                        body()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // E.g. the space changed mid-run (app sent to the background); that rule's database
                        // transaction rolled back and it is posted on the next run. Nothing is logged.
                    }
                } while (again)
            } finally {
                running = false
                again = false
            }
        }
    }
}

/** Exactly one is singular, every other count (including 0) is plural. */
internal fun repeatingAddedText(count: Int): String =
    if (count == 1) "1 repeating transaction added" else "$count repeating transactions added"

/** Exactly one is singular, every other count (including 0) is plural. */
internal fun repeatingDueText(count: Int): String =
    if (count == 1) "1 repeating entry is due" else "$count repeating entries are due"

/**
 * Tells the person what a posting run did: "1 repeating transaction added" / "N repeating transactions added" for Automatically add, and, once per
 * day and [space], "N repeating entries are due" with **Review** (opens the calendar on today; D3.7, Q4).
 */
internal suspend fun showPostResult(
    result: PostResult,
    today: LocalDate,
    settings: SettingsRepository,
    messages: UserMessages,
    navigation: NavigationRequests,
    space: Space,
) {
    if (result.posted > 0) {
        messages.show(repeatingAddedText(result.posted))
    }
    if (result.due > 0 && settings.repeatingDueShownOn(space) != today) {
        settings.setRepeatingDueShownOn(today, space)
        messages.show(UserMessage(repeatingDueText(result.due), actionLabel = "Review") { navigation.open(NavigationRequest.RepeatingCalendar) })
    }
}

/** Loads the wallet snapshot and applies it to the launcher icon and the widget, in [scope]; a failing step is skipped. */
internal fun launchWalletUpdate(
    scope: CoroutineScope,
    load: suspend () -> WalletSnapshot,
    applyIcon: (WalletSnapshot) -> Unit,
    updateWidget: (WalletSnapshot) -> Unit,
): kotlinx.coroutines.Job = scope.launch {
    val snapshot = try {
        load()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return@launch
    }
    runCatching { applyIcon(snapshot) }
    runCatching { updateWidget(snapshot) }
}

/** The activity stopped: Private mode turns off unless an app-owned picker is open (see [OwnPickerMarker]). */
internal suspend fun applyBackgroundPrivateRule(marker: OwnPickerMarker, turnOff: suspend () -> Unit) {
    if (!marker.isActive()) turnOff()
}

/**
 * The activity started: a picker mark that is still valid is kept for the result that follows; any other
 * start (limit passed, screen went off, normal launch) turns Private mode off. The mark is cleared either way.
 */
internal suspend fun applyForegroundPrivateRule(marker: OwnPickerMarker, turnOff: suspend () -> Unit) {
    val returnedInTime = marker.isActive()
    marker.clear()
    if (!returnedInTime) turnOff()
}

/** After a backup restore or Clear all data, the discarded entry's ids are stale, so it is dropped. */
internal suspend fun clearDiscardedEntryOnReplacement(replacements: StateFlow<Long>, store: DiscardedEntryStore) {
    replacements.drop(1).collect { store.clear() }
}

@Composable
private fun MainContent(
    authenticator: DeviceAuthenticator,
    vm: MainViewModel = hiltViewModel(),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var firstLaunchFamilyScreen by remember { mutableStateOf<FirstLaunchFamilyScreen?>(null) }
    var confirmWithoutScreenLock by remember { mutableStateOf(false) }
    var authenticationError by remember { mutableStateOf<String?>(null) }
    if (settings == null) {
        AppTheme(darkTheme = isSystemInDarkTheme()) { LoadingState() }
        return
    }
    val currentSettings = settings ?: return
    val activityWindow = LocalActivity.current?.window
    DisposableEffect(activityWindow, currentSettings.privateMode) {
        if (currentSettings.privateMode) {
            activityWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activityWindow?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose { activityWindow?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val context = LocalContext.current
    LifecycleStartEffect(vm) {
        // Time, time zone or date set while the app is started: today may have changed (row 233). The actions are
        // documented on android.content.Intent (developer.android.com/reference/android/content/Intent).
        val clockChanged = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = vm.tickToday()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, clockChanged, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        vm.onForeground()
        vm.tickToday()
        vm.postDueRecurring()
        onStopOrDispose {
            runCatching { context.unregisterReceiver(clockChanged) }
            vm.onBackground()
        }
    }
    val dark = when (currentSettings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val formatter = remember(currentSettings.currencyCode) { MoneyFormatter(currentSettings.currencyCode) }
    val requestPrivateMode = {
        if (!currentSettings.askForDeviceLock) {
            vm.turnOnPrivateMode()
        } else {
            // Private mode is turned on only after device authentication or explicit confirmation.
            authenticator.authenticate("Turn on Private mode") { result ->
                when (result) {
                    DeviceAuthResult.Success -> vm.turnOnPrivateMode()
                    DeviceAuthResult.NoScreenLock -> confirmWithoutScreenLock = true
                    DeviceAuthResult.Cancelled -> Unit
                    is DeviceAuthResult.Failed -> authenticationError = "${result.message} Private mode was not turned on."
                }
            }
        }
    }
    if (currentSettings.appMode == AppMode.UNSET) {
        if (!FeatureFlags.FAMILY_SHARING) {
            LaunchedEffect(currentSettings.appMode) {
                vm.initializeIndividualModeIfUnset()
            }
            AppTheme(darkTheme = dark) { LoadingState() }
            return
        }
        AppTheme(darkTheme = dark) {
            AppModeScreen(
                firstLaunch = true,
                onOpenFamilySetup = { firstLaunchFamilyScreen = FirstLaunchFamilyScreen.SETUP },
            )
        }
        return
    }
    AppTheme(darkTheme = dark) {
        CompositionLocalProvider(
            LocalMoneyFormatter provides formatter,
            LocalEnabledHelpCategories provides currentSettings.enabledHelpCategories,
        ) {
            when (firstLaunchFamilyScreen) {
                FirstLaunchFamilyScreen.SETUP -> FamilySetupScreen(
                    onBack = { firstLaunchFamilyScreen = null },
                    onOpenRecovery = { firstLaunchFamilyScreen = FirstLaunchFamilyScreen.RECOVERY },
                    onOpenHandOver = { firstLaunchFamilyScreen = FirstLaunchFamilyScreen.HAND_OVER },
                )
                FirstLaunchFamilyScreen.RECOVERY -> FamilyRecoveryScreen(
                    onBack = { firstLaunchFamilyScreen = FirstLaunchFamilyScreen.SETUP },
                )
                FirstLaunchFamilyScreen.HAND_OVER -> FamilyHandOverScreen(
                    onBack = { firstLaunchFamilyScreen = FirstLaunchFamilyScreen.SETUP },
                )
                null -> AppRoot(
                    userMessages = vm.userMessages,
                    discardedEntries = vm.discardedEntries,
                    navigationRequests = vm.navigationRequests,
                    privateMode = currentSettings.privateMode,
                    onTurnOffPrivateMode = vm::turnOffPrivateMode,
                    onRequestPrivateMode = requestPrivateMode,
                )
            }
            if (firstLaunchFamilyScreen == null) CrashReportPrompt()
        }
    }
    if (confirmWithoutScreenLock) {
        AlertDialog(
            onDismissRequest = { confirmWithoutScreenLock = false },
            title = { Text("Phone lock is not set up") },
            text = { Text("Set a PIN, password or fingerprint in your phone settings for better protection. Continue without device confirmation?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmWithoutScreenLock = false
                    vm.turnOnPrivateMode()
                }) { Text("Continue without lock") }
            },
            dismissButton = {
                TextButton(onClick = { confirmWithoutScreenLock = false }) { Text("Cancel") }
            },
        )
    }
    authenticationError?.let { message ->
        AlertDialog(
            onDismissRequest = { authenticationError = null },
            title = { Text("Could not confirm") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { authenticationError = null }) { Text("OK") } },
        )
    }
}

/** After a crash, offers to share the private crash report (see [CrashReporter]). Nothing is sent automatically. */
@Composable
private fun CrashReportPrompt() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashReporter.pending(context)) }
    val text = report ?: return
    AlertDialog(
        onDismissRequest = { },
        title = { Text("The app closed unexpectedly") },
        text = {
            Text(
                "A crash report was saved on this phone. It contains the error and code locations, the app and Android version " +
                    "and the phone model, but no amounts, notes or other data you entered. Please report it so it can be fixed."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Talenta crash report")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(Intent.createChooser(send, "Share crash report"))
                CrashReporter.clear(context)
                report = null
            }) { Text("Share") }
        },
        dismissButton = {
            Row {
                val issue = BugReport.issueUrl(BuildConfig.ISSUES_URL, "Crash in ${BuildConfig.VERSION_NAME}", BugReport.body(AppVersionLabel.short(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong()), text))
                if (issue != null) {
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, issue.toUri())) }
                        CrashReporter.clear(context)
                        report = null
                    }) { Text("Report on GitHub") }
                }
                TextButton(onClick = { CrashReporter.clear(context); report = null }) { Text("Delete") }
            }
        },
    )
}
