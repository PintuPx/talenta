package com.homebudget.app.ui.common

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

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

private val LOCK_CHECK_BYTES = byteArrayOf(0x54, 0x61, 0x6C, 0x65, 0x6E, 0x74, 0x61)

/**
 * True only when [cipher], taken from the prompt result, can encrypt now. The Keystore allows that
 * only right after the phone's lock check, and a GCM cipher can't be used twice.
 */
internal fun lockKeyConfirms(cipher: Cipher?): Boolean =
    try {
        cipher != null && cipher.doFinal(LOCK_CHECK_BYTES).isNotEmpty()
    } catch (e: GeneralSecurityException) {
        false
    } catch (e: IllegalStateException) {
        false
    }

/** The outcome of a successful prompt: when a lock key was used, its cipher must confirm. */
internal fun successOutcome(keyUsed: Boolean, resultCipher: Cipher?): DeviceAuthResult =
    if (!keyUsed || lockKeyConfirms(resultCipher)) DeviceAuthResult.Success
    else DeviceAuthResult.Failed("Device confirmation failed.")

/**
 * A non-exportable Keystore key that works only for a moment after the fingerprint or phone PIN
 * (Android 11+). Android 9-10 can't combine a key with the phone PIN, so they get no key.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal object DeviceLockKey {
    private const val ALIAS = "talenta_device_lock_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** A cipher ready to encrypt after the lock check, or null when the Keystore can't give one. */
    fun encryptCipher(): Cipher? =
        try {
            initCipher()
        } catch (e: KeyPermanentlyInvalidatedException) {
            // A new fingerprint or a removed screen lock invalidates the key: make a new one.
            try {
                keyStore().deleteEntry(ALIAS)
                initCipher()
            } catch (e: GeneralSecurityException) {
                null
            } catch (e: IOException) {
                null
            }
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IOException) {
            null
        }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun initCipher(): Cipher {
        val key = (keyStore().getKey(ALIAS, null) as? SecretKey) ?: createKey()
        return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    private fun createKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }
}

class BiometricDeviceAuthenticator(private val activity: FragmentActivity) : DeviceAuthenticator {
    override fun authenticate(title: String, onResult: (DeviceAuthResult) -> Unit) {
        val authenticators = deviceLockAuthenticators(Build.VERSION.SDK_INT)
        when (BiometricManager.from(activity).canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> {
                // Android 11+: the prompt unlocks a Keystore key, and success counts only if that key then works.
                val cipher = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) DeviceLockKey.encryptCipher() else null
                val prompt = BiometricPrompt(
                    activity,
                    ContextCompat.getMainExecutor(activity),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            onResult(successOutcome(keyUsed = cipher != null, resultCipher = result.cryptoObject?.cipher))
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
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setSubtitle("Confirm with fingerprint or your phone PIN")
                    .setAllowedAuthenticators(authenticators)
                    .build()
                if (cipher != null) prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher)) else prompt.authenticate(info)
            }
            // With DEVICE_CREDENTIAL allowed, "no screen lock and no enrolled biometric" is reported as NONE_ENROLLED.
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> onResult(DeviceAuthResult.NoScreenLock)
            else -> onResult(DeviceAuthResult.Failed("Device confirmation is unavailable."))
        }
    }
}
