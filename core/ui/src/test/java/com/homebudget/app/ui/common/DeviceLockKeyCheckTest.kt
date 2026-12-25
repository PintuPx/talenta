package com.homebudget.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

/** The lock-key check after the prompt succeeds (a software AES key stands in for the Keystore key). */
class DeviceLockKeyCheckTest {
    private fun readyCipher(): Cipher {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    @Test
    fun aCipherReadyToEncryptConfirms() {
        assertTrue(lockKeyConfirms(readyCipher()))
    }

    @Test
    fun noCipherDoesNotConfirm() {
        assertFalse(lockKeyConfirms(null))
    }

    @Test
    fun aCipherThatWasNeverInitialisedDoesNotConfirm() {
        assertFalse(lockKeyConfirms(Cipher.getInstance("AES/GCM/NoPadding")))
    }

    @Test
    fun aCipherCanConfirmOnlyOnce() {
        val cipher = readyCipher()
        assertTrue(lockKeyConfirms(cipher))
        assertFalse(lockKeyConfirms(cipher))
    }

    @Test
    fun successNeedsTheKeyWhenOneWasUsed() {
        assertEquals(DeviceAuthResult.Success, successOutcome(keyUsed = true, resultCipher = readyCipher()))
        assertEquals(DeviceAuthResult.Failed("Device confirmation failed."), successOutcome(keyUsed = true, resultCipher = null))
    }

    @Test
    fun withoutAKeySuccessIsTheLockCheckAlone() {
        assertEquals(DeviceAuthResult.Success, successOutcome(keyUsed = false, resultCipher = null))
    }
}
