package com.homebudget.app.ui.common

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/** What the phone's lock screen check returned. */
sealed interface DeviceAuthResult {
    data object Success : DeviceAuthResult
    /** The phone has no PIN, pattern, password or biometric set up, so there is nothing to confirm with. */
    data object NoScreenLock : DeviceAuthResult
    data object Cancelled : DeviceAuthResult
    data class Failed(val message: String) : DeviceAuthResult
}

/** Asks for the phone's fingerprint or PIN before a protected action. */
fun interface DeviceAuthenticator {
    fun authenticate(title: String, onResult: (DeviceAuthResult) -> Unit)
}

/** Default for previews and tests: never succeeds. */
val LocalDeviceAuthenticator = staticCompositionLocalOf<DeviceAuthenticator> {
    DeviceAuthenticator { _, onResult -> onResult(DeviceAuthResult.Failed("Device confirmation is unavailable.")) }
}

/**
 * `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` is not supported before Android 11 (androidx.biometric
 * `setAllowedAuthenticators`), so Android 9-10 use `BIOMETRIC_WEAK or DEVICE_CREDENTIAL`. The phone PIN,
 * pattern or password always works.
 */
fun deviceLockAuthenticators(sdkInt: Int): Int =
    if (sdkInt >= Build.VERSION_CODES.R) {
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    } else {
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    }

class BiometricDeviceAuthenticator(private val activity: FragmentActivity) : DeviceAuthenticator {
    override fun authenticate(title: String, onResult: (DeviceAuthResult) -> Unit) {
        val authenticators = deviceLockAuthenticators(Build.VERSION.SDK_INT)
        when (BiometricManager.from(activity).canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> {
                val prompt = BiometricPrompt(
                    activity,
                    ContextCompat.getMainExecutor(activity),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            onResult(DeviceAuthResult.Success)
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            onResult(
                                when (errorCode) {
                                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                                    BiometricPrompt.ERROR_NO_BIOMETRICS -> DeviceAuthResult.NoScreenLock
                                    BiometricPrompt.ERROR_USER_CANCELED,
                                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                                    BiometricPrompt.ERROR_CANCELED -> DeviceAuthResult.Cancelled
                                    else -> DeviceAuthResult.Failed("Device confirmation failed.")
                                },
                            )
                        }
                    },
                )
                prompt.authenticate(
                    BiometricPrompt.PromptInfo.Builder()
                        .setTitle(title)
                        .setSubtitle("Confirm with fingerprint or your phone PIN")
                        .setAllowedAuthenticators(authenticators)
                        .build(),
                )
            }
            // With DEVICE_CREDENTIAL allowed, "no screen lock and no enrolled biometric" is reported as NONE_ENROLLED.
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> onResult(DeviceAuthResult.NoScreenLock)
            else -> onResult(DeviceAuthResult.Failed("Device confirmation is unavailable."))
        }
    }
}
