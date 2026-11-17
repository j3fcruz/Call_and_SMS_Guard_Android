package com.patronhubdevs.callsmsguard

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.patronhubdevs.callsmsguard.data.DatabaseKeyProvider
import com.patronhubdevs.callsmsguard.data.GuardDatabase
import com.patronhubdevs.callsmsguard.data.TrustedContactEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * REAL integration test (device/emulator only): exercises the real SQLCipher native library, Room
 * and the Android Keystore. It deliberately uses a separate key file name space via the default
 * providers, so it resets app data before and after.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val keyFile get() = File(ctx.noBackupFilesDir, "db.key")

    @Before @After fun clean() {
        GuardDatabase.deleteFiles(ctx)
        keyFile.delete()
    }

    private fun rawBytes(): ByteArray {
        val main = ctx.getDatabasePath(GuardDatabase.FILE_NAME)
        val wal = File(main.path + "-wal")
        return main.readBytes() + if (wal.exists()) wal.readBytes() else ByteArray(0)
    }

    @Test fun databaseFileIsNotReadablePlainSqlite() {
        val db = GuardDatabase.open(ctx, DatabaseKeyProvider(ctx))
        db.trustedContacts().insert(TrustedContactEntity(0, "Zebra Plaintext Marker", "+819011112222"))
        db.close()
        val bytes = rawBytes()
        assertTrue(bytes.isNotEmpty())
        assertFalse("header must not be the plain SQLite magic", String(bytes.copyOf(15), Charsets.US_ASCII) == "SQLite format 3")
        assertFalse("content must not appear in clear text", String(bytes, Charsets.ISO_8859_1).contains("Zebra Plaintext Marker"))
    }

    @Test fun dataSurvivesReopenWithTheSameKey() {
        val keys = DatabaseKeyProvider(ctx)
        GuardDatabase.open(ctx, keys).also { it.trustedContacts().insert(TrustedContactEntity(0, "A", "+819011112222")); it.close() }
        val again = GuardDatabase.open(ctx, keys)
        assertEquals(listOf("+819011112222"), again.trustedContacts().list().map { it.canonical })
        again.close()
    }

    @Test fun aDifferentKeyCannotOpenTheDatabase() {
        val keys = DatabaseKeyProvider(ctx)
        GuardDatabase.open(ctx, keys).also { it.trustedContacts().insert(TrustedContactEntity(0, "A", "+819011112222")); it.close() }
        keys.reset() // a fresh random key will be generated
        val wrong = GuardDatabase.open(ctx, keys)
        try {
            wrong.trustedContacts().list()
            fail("opening with the wrong key must fail")
        } catch (expected: Exception) {
            // SQLCipher reports "file is not a database"
        } finally {
            runCatching { wrong.close() }
        }
    }

    @Test fun keyIsStoredOnlyAsKeystoreCiphertext() {
        val keys = DatabaseKeyProvider(ctx)
        val key = keys.getOrCreate()
        assertEquals(32, key.size)
        val onDisk = keyFile.readBytes()
        assertTrue("file holds IV + ciphertext + tag, longer than the key", onDisk.size > key.size)
        assertFalse("raw key must not be on disk", String(onDisk, Charsets.ISO_8859_1).contains(String(key, Charsets.ISO_8859_1)))
        assertTrue("the same key is returned on later calls", key.contentEquals(keys.getOrCreate()))
    }
}
