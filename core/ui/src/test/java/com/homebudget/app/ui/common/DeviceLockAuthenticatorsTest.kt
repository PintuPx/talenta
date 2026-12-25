package com.homebudget.app.ui.common

import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceLockAuthenticatorsTest {
    private val strong = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
    private val weak = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    @Test
    fun android11AndNewerUseStrongBiometricOrDeviceCredential() {
        assertEquals(strong, deviceLockAuthenticators(30))
        assertEquals(strong, deviceLockAuthenticators(34))
    }

    @Test
    fun android8To10UseWeakBiometricOrDeviceCredential() {
        assertEquals(weak, deviceLockAuthenticators(26))
        assertEquals(weak, deviceLockAuthenticators(28))
        assertEquals(weak, deviceLockAuthenticators(29))
    }
}
