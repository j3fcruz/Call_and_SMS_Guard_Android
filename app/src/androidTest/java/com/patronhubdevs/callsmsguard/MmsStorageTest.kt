package com.patronhubdevs.callsmsguard

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.patronhubdevs.callsmsguard.core.mms.MmsDirection
import com.patronhubdevs.callsmsguard.core.mms.MmsEngine
import com.patronhubdevs.callsmsguard.core.mms.MmsNotification
import com.patronhubdevs.callsmsguard.core.mms.MmsNotifier
import com.patronhubdevs.callsmsguard.core.mms.MmsPduComposer
import com.patronhubdevs.callsmsguard.core.mms.MmsPart
import com.patronhubdevs.callsmsguard.core.mms.MmsRecord
import com.patronhubdevs.callsmsguard.core.mms.MmsRetryPolicy
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.core.mms.MmsTransport
import com.patronhubdevs.callsmsguard.core.mms.NotificationOutcome
import com.patronhubdevs.callsmsguard.core.mms.OutgoingAttachment
import com.patronhubdevs.callsmsguard.core.sms.SmsConfig
import com.patronhubdevs.callsmsguard.core.sms.SmsRulesSnapshot
import com.patronhubdevs.callsmsguard.data.DatabaseKeyProvider
import com.patronhubdevs.callsmsguard.data.MmsDatabase
import com.patronhubdevs.callsmsguard.data.RoomMmsStore
import com.patronhubdevs.callsmsguard.platform.MmsAttachmentVault
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException

/**
 * REAL storage tests (device/emulator): real Room + SQLCipher database file, real Keystore-encrypted
 * attachment files, real scratch ContentProvider. The CARRIER TRANSPORT IS A FAKE here: these tests say
 * nothing about whether a carrier accepts or delivers an MMS. That needs a SIM, see docs/MMS.md.
 */
@RunWith(AndroidJUnit4::class)
class MmsStorageTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val keyFile get() = File(ctx.noBackupFilesDir, "db.key")
    private lateinit var db: MmsDatabase
    private lateinit var vault: MmsAttachmentVault
    private lateinit var store: RoomMmsStore

    @Before fun setUp() {
        assumeTrue("MMS lives in the full edition", BuildConfig.SMS_ROLE)
        MmsDatabase.deleteFiles(ctx)
        db = MmsDatabase.open(ctx, DatabaseKeyProvider(ctx))
        vault = MmsAttachmentVault(ctx).also { it.deleteEverything() }
        store = RoomMmsStore(db.mms())
    }

    @After fun tearDown() {
        runCatching { db.close() }
        MmsDatabase.deleteFiles(ctx)
        if (::vault.isInitialized) vault.deleteEverything()
    }

    private fun record(tid: String?) = MmsRecord(0, MmsDirection.INCOMING, MmsStatus.DOWNLOAD_PENDING, "+15551234567", null, "", 1L, tid, "http://x/y", null, 10, 0, null, 0)

    @Test fun attachmentFilesAreEncryptedAndBoundToTheirName() {
        val secret = "TOP-SECRET-PICTURE-BYTES".toByteArray()
        val key = vault.save(7, 0, MmsPart("image/png", "a.png", null, null, secret))
        val onDisk = File(ctx.noBackupFilesDir, "mms/$key.bin").readBytes()
        assertFalse(String(onDisk, Charsets.ISO_8859_1).contains("TOP-SECRET"))
        assertTrue(vault.load(key)!!.contentEquals(secret))
        // swapping the ciphertext into another attachment's file must not decrypt
        File(ctx.noBackupFilesDir, "mms/$key.bin").copyTo(File(ctx.noBackupFilesDir, "mms/m8_a0.bin"), overwrite = true)
        try { vault.load("m8_a0"); org.junit.Assert.fail("a copied file must not decrypt under another name") } catch (expected: Exception) { }
    }

    @Test fun oversizedAttachmentsAreRefusedByTheVault() {
        try {
            vault.save(1, 0, MmsPart("video/mp4", "v.mp4", null, null, ByteArray(com.patronhubdevs.callsmsguard.core.mms.MmsLimits.MAX_PART_BYTES + 1)))
            org.junit.Assert.fail()
        } catch (expected: java.io.IOException) { }
    }

    @Test fun mmsDatabaseFileIsNotPlainSqlite() {
        store.insert(record("TX-SECRET-MARKER"))
        db.close()
        val bytes = ctx.getDatabasePath(MmsDatabase.FILE_NAME).readBytes()
        assertFalse(String(bytes.copyOf(15), Charsets.US_ASCII) == "SQLite format 3")
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("TX-SECRET-MARKER"))
        db = MmsDatabase.open(ctx, DatabaseKeyProvider(ctx)) // reopens with the same key
        assertNotNull(RoomMmsStore(db.mms()).findByTransactionId(MmsDirection.INCOMING, "TX-SECRET-MARKER"))
    }

    @Test fun duplicateTransactionIdsCannotCreateASecondRow() {
        val first = store.insert(record("DUP1"))
        val second = store.insert(record("DUP1"))
        assertEquals(first, second)
        assertEquals(1, db.mms().let { dao -> listOf("DUP1").count { dao.findByTransactionId("INCOMING", it) != null } })
    }

    @Test fun engineWithRealStorageAndAFakeCarrierStoresAndDecryptsAnIncomingPicture() {
        var transportCalls = 0
        val transport = object : MmsTransport {
            override fun startDownload(recordId: Long, contentLocation: String): Boolean { transportCalls++; return true }
            override fun startSend(recordId: Long, pdu: ByteArray) = true
        }
        val engine = MmsEngine(
            store, vault, transport, { _, _ -> }, { true }, { }, object : MmsNotifier {
                override fun received(sender: String?, summary: String) {}
                override fun held(sender: String?) {}
                override fun failed(who: String?, reason: String) {}
            },
            { SmsRulesSnapshot(SmsConfig(), emptyList(), emptyList(), emptySet()) },
        )
        val id = engine.onNotification(MmsNotification("DEV1", "+15551234567", "http://mmsc.example/m/1", 1000)).recordId!!
        assertEquals(NotificationOutcome.DUPLICATE, engine.onNotification(MmsNotification("DEV1", "+15551234567", "http://mmsc.example/m/1", 1000)).outcome)
        assertEquals(1, transportCalls)
        val png = ByteArray(1500) { (it * 7).toByte() }
        val pdu = MmsPduComposer.compose(listOf("+15559999999"), "S", "pic", listOf(OutgoingAttachment("image/png", "p.png", png)), "R1", 1).also { it[1] = 0x84.toByte() }
        engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { pdu }
        val rec = store.get(id)!!
        assertEquals(MmsStatus.RECEIVED, rec.status)
        val att = db.mms().attachments(id).single()
        assertTrue(vault.load(att.fileKey)!!.contentEquals(png))
        engine.deleteMessage(id)
        assertTrue(db.mms().attachments(id).isEmpty())
        assertFalse(File(ctx.noBackupFilesDir, "mms/${att.fileKey}.bin").exists())
    }

    @Test fun scratchProviderServesOnlyValidScratchNames() {
        val authority = "${ctx.packageName}.mmsscratch"
        fun uri(name: String) = Uri.Builder().scheme("content").authority(authority).appendPath(name).build()
        ctx.contentResolver.openFileDescriptor(uri("dl_1.pdu"), "w")!!.use { }
        ctx.contentResolver.openFileDescriptor(uri("dl_1.pdu"), "r")!!.use { }
        for (bad in listOf("..%2F..%2Fdatabases%2Fguard.db", "x.txt", "a b.pdu", "../x.pdu")) {
            try {
                ctx.contentResolver.openFileDescriptor(Uri.parse("content://$authority/").buildUpon().appendEncodedPath(bad).build(), "r")?.close()
                org.junit.Assert.fail("$bad must be refused")
            } catch (expected: FileNotFoundException) { } catch (expected: SecurityException) { } catch (expected: IllegalArgumentException) { }
        }
        File(ctx.cacheDir, "mms_scratch/dl_1.pdu").delete()
    }
}
