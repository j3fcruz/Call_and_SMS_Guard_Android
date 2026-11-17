package com.patronhubdevs.callsmsguard

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.patronhubdevs.callsmsguard.platform.KeystoreCipher
import com.patronhubdevs.callsmsguard.platform.SecureStorageException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** REAL Android Keystore test (device/emulator only). */
@RunWith(AndroidJUnit4::class)
class KeystoreCipherTest {
    private val cipher = KeystoreCipher("callsmsguard.test.alias")
    private val aad = "test".toByteArray()

    @Test fun roundTripAndRandomisedIv() {
        val plain = "hello keystore".toByteArray()
        val a = cipher.encrypt(plain, aad)
        val b = cipher.encrypt(plain, aad)
        assertFalse(a.contentEquals(b))
        assertArrayEquals(plain, cipher.decrypt(a, aad))
    }

    @Test fun tamperingAndWrongContextAreRejected() {
        val blob = cipher.encrypt("x".toByteArray(), aad)
        val bad = blob.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() }
        try { cipher.decrypt(bad, aad); fail() } catch (e: SecureStorageException) { }
        try { cipher.decrypt(blob, "other".toByteArray()); fail() } catch (e: SecureStorageException) { }
    }
}
