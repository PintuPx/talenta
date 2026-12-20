package com.homebudget.app.ui.common

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Notes that a picker the app itself opened (camera, photo picker, file picker) is on screen, so that
 * stopping the activity for it is not treated as the app going to the background.
 *
 * The note lasts [LIMIT] from [open]; after that, or once the screen has gone off ([onScreenOff]), it no
 * longer counts and the normal background rules apply.
 */
@Singleton
class OwnPickerMarker @Inject constructor(private val clock: Clock) {
    private val openedAt = AtomicReference<Instant?>(null)

    /** Called just before an app-owned picker is launched. */
    fun open(now: Instant = clock.instant()) {
        openedAt.set(now)
    }

    /** Called when the picker result arrives, or when the activity starts again. */
    fun clear() {
        openedAt.set(null)
    }

    /** True only while a picker was opened less than [LIMIT] ago and the screen has not gone off since. */
    fun isActive(now: Instant = clock.instant()): Boolean {
        val opened = openedAt.get() ?: return false
        return Duration.between(opened, now) < LIMIT
    }

    /** The screen went off: a picker left open from before no longer counts. */
    fun onScreenOff() {
        clear()
    }

    /** Listens for the screen going off for the life of the process (no data is read from the broadcast). */
    fun watchScreenOff(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) onScreenOff()
            }
        }
        context.applicationContext.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    companion object {
        val LIMIT: Duration = Duration.ofMinutes(2)
    }
}

/** The marker for the screens' launchers. The default is a private one, so previews and tests need no setup. */
val LocalOwnPickerMarker = compositionLocalOf { OwnPickerMarker(Clock.systemDefaultZone()) }

/** A launcher that marks the app's own picker as open just before it starts. See [rememberOwnPickerLauncher]. */
class OwnPickerLauncher<I>(
    private val launcher: ActivityResultLauncher<I>,
    private val marker: OwnPickerMarker,
) {
    /** Throws what the system throws (for example when no app can handle the request); the mark is removed first. */
    fun launch(input: I) {
        marker.open()
        try {
            launcher.launch(input)
        } catch (e: Exception) {
            marker.clear()
            throw e
        }
    }
}

/** The one way screens open a camera, photo picker or file picker: marks it open, and clears the mark in the result. */
@Composable
fun <I, O> rememberOwnPickerLauncher(
    contract: ActivityResultContract<I, O>,
    onResult: (O) -> Unit,
): OwnPickerLauncher<I> {
    val marker = LocalOwnPickerMarker.current
    val current = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(contract) { result ->
        marker.clear()
        current.value(result)
    }
    return remember(launcher, marker) { OwnPickerLauncher(launcher, marker) }
}
