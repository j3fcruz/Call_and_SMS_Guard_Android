package com.patronhubdevs.callsmsguard

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.patronhubdevs.callsmsguard.core.call.CallAction
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import com.patronhubdevs.callsmsguard.core.sms.SmsAction
import com.patronhubdevs.callsmsguard.data.RuleScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * REAL end-to-end tests against the real encrypted Room database, the real repository and the real
 * SMS provider (device/emulator only). The test app is NOT the default SMS app, so system-inbox
 * writes are expected to be refused; that is exactly the failure path being verified.
 * Role-dependent happy paths (actual inbox delivery, actual call screening callbacks) need a human
 * to grant the roles and a real/emulated call or SMS; they are listed in docs/TEST_REPORT.md.
 */
@RunWith(AndroidJUnit4::class)
class TelephonyWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GuardApplication
    private val c get() = app.container
    private val phishing = "URGENT: Your PayPal account has been suspended. Verify now: http://paypal-secure-login.xyz/verify"

    @Before @After fun reset() {
        c.repository.clearEverything()
        c.settings.update { it.copy(homeCallingCode = "81", callProtectionEnabled = true, smsProtectionEnabled = true) }
    }

    @Test fun phishingSmsIsQuarantinedIntactInTheEncryptedDatabase() {
        assumeTrue("SMS edition only", BuildConfig.SMS_ROLE)
        val result = c.incomingSms.handle("+819012345678", phishing, System.currentTimeMillis())
        assertEquals(SmsAction.QUARANTINE, result.action)
        val rows = c.database.quarantine().list()
        assertEquals(1, rows.size)
        assertEquals(phishing, rows[0].body)
        assertTrue(rows[0].findingsText.isNotBlank())
    }

    @Test fun harmlessSmsWithoutTheRoleIsKeptRecoverableNotLost() {
        assumeTrue("SMS edition only", BuildConfig.SMS_ROLE)
        assumeTrue("needs a device where this app is NOT the default SMS app", c.roles.state(Capability.SMS) != RoleState.HELD)
        val result = c.incomingSms.handle("+819012345678", "See you at 7?", System.currentTimeMillis())
        assertFalse(result.storedInInbox) // provider refused the write
        assertEquals("See you at 7?", c.database.quarantine().list().single().body) // but it is not lost
    }

    @Test fun blockedCallIsSilencedWithinTheDeadlineAndRecorded() {
        assertNull(c.repository.addNumberRule(RuleScope.CALL, RuleAction.BLOCK, MatchKind.EXACT, "090-1234-5678", null))
        val started = System.nanoTime()
        val now = System.currentTimeMillis()
        val decision = c.callFlow.decide("+819012345678", false, now, c.callDataSource)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(CallAction.SILENCE, decision.action)
        assertTrue("took ${ms}ms, must be well under Android's 5 s limit", ms < 3_000)
        c.callFlow.record(decision, now)
        assertEquals(1, c.database.callRecords().recentTimes("+819012345678", 0).size)
    }

    @Test fun trustedContactIsNeverBlockedEvenIfOnTheBlockList() {
        c.repository.addNumberRule(RuleScope.CALL, RuleAction.BLOCK, MatchKind.PREFIX, "+81", null)
        c.repository.addTrusted("Mum", "+819011112222")
        val d = c.callFlow.decide("+819011112222", false, System.currentTimeMillis(), c.callDataSource)
        assertEquals(CallAction.ALLOW, d.action)
    }

    @Test fun backupRoundTripThroughTheRealDatabase() {
        c.repository.addTrusted("Mum", "+819011112222")
        c.repository.addNumberRule(RuleScope.SMS, RuleAction.BLOCK, MatchKind.EXACT, "ScamCo", null)
        val snapshot = c.repository.snapshot()
        val file = com.patronhubdevs.callsmsguard.core.backup.BackupService.createBackup(snapshot, "a long enough passphrase".toCharArray())
        c.repository.clearEverything()
        assertTrue(c.database.trustedContacts().list().isEmpty())
        c.repository.restore(com.patronhubdevs.callsmsguard.core.backup.BackupService.readBackup(file, "a long enough passphrase".toCharArray()))
        assertEquals(listOf("+819011112222"), c.database.trustedContacts().list().map { it.canonical })
        assertEquals(1, c.database.numberRules().list(RuleScope.SMS.name).size)
    }
}
