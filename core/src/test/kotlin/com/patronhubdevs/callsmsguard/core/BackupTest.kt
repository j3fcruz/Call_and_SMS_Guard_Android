package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.backup.BackupCodec
import com.patronhubdevs.callsmsguard.core.backup.BackupCrypto
import com.patronhubdevs.callsmsguard.core.backup.BackupException
import com.patronhubdevs.callsmsguard.core.backup.BackupFormatException
import com.patronhubdevs.callsmsguard.core.backup.BackupService
import com.patronhubdevs.callsmsguard.core.backup.BackupSnapshot
import com.patronhubdevs.callsmsguard.core.backup.QuarantinedMessage
import com.patronhubdevs.callsmsguard.core.backup.TrustedContact
import com.patronhubdevs.callsmsguard.core.call.BlockMode
import com.patronhubdevs.callsmsguard.core.call.CountryFilterMode
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.core.settings.AppSettingsCodec
import com.patronhubdevs.callsmsguard.core.sms.SmsReason
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

class BackupTest {
    private val pass = "correct horse battery".toCharArray()
    private val iterations = 100_000 // minimum accepted; keeps the test fast

    private fun settings() = AppSettings(
        homeCallingCode = "81", callProtectionEnabled = false, blockMode = BlockMode.REJECT, blockHiddenNumbers = true,
        countryFilterMode = CountryFilterMode.BLOCK_LISTED, countryCodes = setOf("7", "234"), repeatedEnabled = true,
        repeatedThreshold = 4, repeatedWindowMinutes = 15, trustAddressBook = true, smsProtectionEnabled = true,
        quarantineThreshold = Verdict.HIGH_RISK, retentionDays = 30, hideNotificationContent = false,
        lastCallRoleState = 2, lastSmsRoleState = 1, secureWindow = false, mmsEnabled = true,
    )

    private fun snapshot() = BackupSnapshot(
        createdAtMillis = 1_700_000_000_123,
        settings = settings(),
        callRules = listOf(blockExact("+819012345678"), allowPrefix("+81120").copy(label = "Support \u2728")),
        smsRules = listOf(blockExact("a:scam co"), blockPrefix("+1900")),
        threatRules = listOf(ThreatRule(3, "casino", "online casino", false, true, 45, true), ThreatRule(4, "card", "\\d{16}", true, false, 30, false)),
        trustedContacts = listOf(TrustedContact(1, "Mum \u2764", "+819011112222")),
        quarantined = listOf(
            QuarantinedMessage(9, "PayPal", "a:paypal", "Verify now http://x.top \u65E5\u672C\u8A9E", 1_700_000_000_000, Verdict.HIGH_RISK, 88, SmsReason.THREAT_CONTENT, "High risk", "+40  Mentions PayPal"),
        ),
    )

    @Test fun cryptoRoundTrip() {
        val plain = "secret payload \u00E9\u65E5".toByteArray()
        val blob = BackupCrypto.encrypt(plain, pass, iterations)
        assertArrayEquals(plain, BackupCrypto.decrypt(blob, pass))
    }

    @Test fun ciphertextIsRandomisedAndHidesPlaintext() {
        val plain = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA-needle".toByteArray()
        val a = BackupCrypto.encrypt(plain, pass, iterations)
        val b = BackupCrypto.encrypt(plain, pass, iterations)
        assertFalse(a.contentEquals(b)) // fresh salt + IV every time
        assertFalse(String(a, Charsets.ISO_8859_1).contains("needle"))
    }

    @Test fun wrongPassphraseIsRejected() {
        val blob = BackupCrypto.encrypt("x".toByteArray(), pass, iterations)
        val e = expectThrows<BackupException> { BackupCrypto.decrypt(blob, "wrong passphrase!".toCharArray()) }
        assertTrue(e.message!!.contains("Wrong passphrase"))
    }

    @Test fun anyTamperingIsDetected() {
        val blob = BackupCrypto.encrypt("hello world".toByteArray(), pass, iterations)
        for (index in listOf(0, 4, 6, 12, 20, 33, blob.size / 2, blob.size - 1)) {
            val bad = blob.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() }
            expectThrows<BackupException> { BackupCrypto.decrypt(bad, pass) }
        }
        expectThrows<BackupException> { BackupCrypto.decrypt(blob.copyOf(blob.size - 1), pass) }
        expectThrows<BackupException> { BackupCrypto.decrypt(blob.copyOf(10), pass) }
        expectThrows<BackupException> { BackupCrypto.decrypt(ByteArray(0), pass) }
    }

    @Test fun hostileIterationCountIsRefusedBeforeAnyWork() {
        val blob = BackupCrypto.encrypt("x".toByteArray(), pass, iterations)
        ByteBuffer.wrap(blob).putInt(5, Int.MAX_VALUE)
        val started = System.nanoTime()
        expectThrows<BackupException> { BackupCrypto.decrypt(blob, pass) }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 500)
    }

    @Test fun weakPassphrasesAreRefused() {
        assertNotNull(BackupCrypto.passphraseProblem("short".toCharArray()))
        expectThrows<BackupException> { BackupCrypto.encrypt("x".toByteArray(), "short".toCharArray(), iterations) }
    }

    @Test fun snapshotRoundTripsExactly() {
        val s = snapshot()
        assertEquals(s, BackupCodec.decode(BackupCodec.encode(s)))
    }

    @Test fun fullBackupAndRestore() {
        val s = snapshot()
        val file = BackupCrypto.encrypt(BackupCodec.encode(s), pass, iterations)
        val restored = BackupService.readBackup(file, pass)
        assertEquals(s, restored)
        // The convenience API (default 600k iterations) produces a file the same API can read.
        assertEquals(s, BackupService.readBackup(BackupService.createBackup(s, pass), pass))
    }

    @Test fun restoringWithWrongPassphraseFailsCleanly() {
        val file = BackupService.createBackup(snapshot(), pass)
        expectThrows<BackupException> { BackupService.readBackup(file, "not the passphrase".toCharArray()) }
    }

    @Test fun corruptPayloadsAreRejectedNotCrashed() {
        expectThrows<BackupFormatException> { BackupCodec.decode(ByteArray(0)) }
        expectThrows<BackupFormatException> { BackupCodec.decode(ByteArray(64) { 7 }) }
        val good = BackupCodec.encode(snapshot())
        expectThrows<BackupFormatException> { BackupCodec.decode(good.copyOf(good.size / 2)) }
        // Valid encryption around a garbage payload surfaces as a BackupException, not a crash.
        val wrapped = BackupCrypto.encrypt(ByteArray(40) { 1 }, pass, iterations)
        expectThrows<BackupException> { BackupService.readBackup(wrapped, pass) }
    }

    @Test fun hugeListSizesCannotAllocateMemory() {
        val good = BackupCodec.encode(snapshot()).copyOf()
        // Overwrite every int-aligned position in the first 200 bytes with a huge count; none may OOM.
        for (offset in 0 until 200) {
            val bad = good.copyOf()
            if (offset + 4 <= bad.size) ByteBuffer.wrap(bad).putInt(offset, 0x7FFFFFF0)
            try { BackupCodec.decode(bad) } catch (_: BackupFormatException) { }
        }
    }

    @Test fun settingsCodecRoundTripAndDefaults() {
        assertEquals(settings(), AppSettingsCodec.decode(AppSettingsCodec.encode(settings())))
        assertEquals(AppSettings(), AppSettingsCodec.decode(AppSettingsCodec.encode(AppSettings())))
    }

    @Test fun settingsDeriveEngineConfigs() {
        val s = settings()
        assertEquals("81", s.callConfig().defaultCallingCode)
        assertEquals(setOf("7", "234"), s.callConfig().countryFilter.callingCodes)
        assertEquals(Verdict.HIGH_RISK, s.smsConfig().quarantineThreshold)
        assertFalse(s.callConfig().enabled)
    }

    @Test fun restoredSettingsAreClampedToSaneBounds() {
        val wild = AppSettings(repeatedThreshold = 1_000_000, repeatedWindowMinutes = -5, retentionDays = 0)
        val back = AppSettingsCodec.decode(AppSettingsCodec.encode(wild))
        assertEquals(50, back.repeatedThreshold)
        assertEquals(1, back.repeatedWindowMinutes)
        assertEquals(7, back.retentionDays)
    }

    @Test fun settingsSavedByTheFirstVersionStillLoadAndDefaultToSecureWindow() {
        // Hand-built version-1 layout (no secureWindow field), exactly as the first release wrote it.
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            fun str(v: String) { val b = v.toByteArray(); o.writeInt(b.size); o.write(b) }
            o.writeInt(1); str("81"); o.writeBoolean(true); o.writeInt(0); o.writeBoolean(false); o.writeInt(0); o.writeInt(0)
            o.writeBoolean(false); o.writeInt(3); o.writeInt(10); o.writeBoolean(false); o.writeBoolean(true); o.writeInt(1)
            o.writeInt(90); o.writeBoolean(true); o.writeInt(-1); o.writeInt(-1)
        }
        val s = AppSettingsCodec.decode(bytes.toByteArray())
        assertEquals("81", s.homeCallingCode)
        assertTrue(s.secureWindow)
        assertEquals(90, s.retentionDays)
    }

    @Test fun secureWindowChoiceSurvivesEncodeDecode() {
        assertFalse(AppSettingsCodec.decode(AppSettingsCodec.encode(AppSettings(secureWindow = false))).secureWindow)
        assertTrue(AppSettingsCodec.decode(AppSettingsCodec.encode(AppSettings())).secureWindow)
    }

    @Test fun settingsFromVersionTwoLoadWithMmsOffByDefault() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            fun str(v: String) { val b = v.toByteArray(); o.writeInt(b.size); o.write(b) }
            o.writeInt(2); str("81"); o.writeBoolean(true); o.writeInt(0); o.writeBoolean(false); o.writeInt(0); o.writeInt(0)
            o.writeBoolean(false); o.writeInt(3); o.writeInt(10); o.writeBoolean(false); o.writeBoolean(true); o.writeInt(1)
            o.writeInt(90); o.writeBoolean(true); o.writeInt(-1); o.writeInt(-1); o.writeBoolean(false) // secureWindow = false
        }
        val s = AppSettingsCodec.decode(bytes.toByteArray())
        assertFalse(s.secureWindow)
        assertFalse(s.mmsEnabled) // experimental feature must never switch itself on after an upgrade
    }
}
