package com.homebudget.app.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.time.Clock
import java.time.ZoneOffset

/** The app-owned picker marker with the Android parts: launching, the result callback and the screen going off. */
@RunWith(AndroidJUnit4::class)
class OwnPickerMarkerAndroidTest {
    @get:Rule val compose = createComposeRule()

    private val marker = OwnPickerMarker(Clock.systemUTC())

    private val contract = object : ActivityResultContract<String, String>() {
        override fun createIntent(context: Context, input: String) = Intent("test.action")
        override fun parseResult(resultCode: Int, intent: Intent?) = "parsed"
    }

    private class Launcher(private val onLaunch: () -> Unit) : ActivityResultLauncher<String>() {
        override fun launch(input: String, options: ActivityOptionsCompat?) = onLaunch()
        override fun unregister() = Unit
        override val contract: ActivityResultContract<String, *> get() = throw UnsupportedOperationException()
    }

    @Test
    fun aLaunchThatThrowsClearsTheMarkerAndRethrows() {
        val launcher = OwnPickerLauncher(Launcher { throw ActivityNotFoundException("none") }, marker)

        val failure = runCatching { launcher.launch("x") }.exceptionOrNull()

        assertTrue(failure is ActivityNotFoundException)
        assertFalse(marker.isActive())
    }

    @Test
    fun aLaunchThatWorksLeavesTheMarkerOpen() {
        OwnPickerLauncher(Launcher { }, marker).launch("x")
        assertTrue(marker.isActive())
    }

    @Test
    fun theResultCallbackClearsTheMarkerAndPassesTheResultOn() {
        val results = mutableListOf<String>()
        var launcher: OwnPickerLauncher<String>? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                @Suppress("UNCHECKED_CAST")
                dispatchResult(requestCode, "picked" as O)
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, LocalOwnPickerMarker provides marker) {
                launcher = rememberOwnPickerLauncher(contract) { results += it }
            }
        }

        compose.runOnIdle { launcher!!.launch("x") }
        compose.waitForIdle()

        assertEquals(listOf("picked"), results)
        assertFalse(marker.isActive())
    }

    @Test
    fun theScreenGoingOffClearsTheMarker() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        marker.watchScreenOff(context)
        marker.open()
        assertTrue(marker.isActive())

        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        ShadowLooper.idleMainLooper()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertFalse(marker.isActive())
    }
}
