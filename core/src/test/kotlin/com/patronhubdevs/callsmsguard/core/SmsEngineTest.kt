package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.sms.SmsAction
import com.patronhubdevs.callsmsguard.core.sms.SmsConfig
import com.patronhubdevs.callsmsguard.core.sms.SmsInput
import com.patronhubdevs.callsmsguard.core.sms.SmsProtectionEngine
import com.patronhubdevs.callsmsguard.core.sms.SmsReason
import com.patronhubdevs.callsmsguard.core.sms.SmsRulesSnapshot
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsEngineTest {
    private val engine = SmsProtectionEngine()
    private val phishing = "URGENT: Your PayPal account has been suspended. Verify now: http://paypal-secure-login.xyz/verify"
    private val benign = "Hi, are we still on for lunch tomorrow?"

    private fun snap(
        config: SmsConfig = SmsConfig(defaultCallingCode = "81"),
        rules: List<NumberRule> = emptyList(),
        threat: List<ThreatRule> = emptyList(),
        trusted: Set<String> = emptySet(),
    ) = SmsRulesSnapshot(config, rules, threat, trusted)

    @Test fun phishingFromUnknownSenderIsQuarantinedWithExplanation() {
        val d = engine.evaluate(SmsInput("+819012345678", phishing), snap())
        assertEquals(SmsAction.QUARANTINE, d.action)
        assertEquals(SmsReason.THREAT_CONTENT, d.reason)
        assertEquals(Verdict.HIGH_RISK, d.verdict)
        assertTrue(d.findings.isNotEmpty())
        assertFalse(d.explanation.isBlank())
    }

    @Test fun legitimateMessagesAreDelivered() {
        val d = engine.evaluate(SmsInput("+819012345678", benign), snap())
        assertEquals(SmsAction.INBOX, d.action)
        assertEquals(SmsReason.NO_THREAT_FOUND, d.reason)
        assertEquals(Verdict.CLEAN, d.verdict)
        assertNull(d.warning)
    }

    @Test fun blockedSenderIsQuarantinedNotDroppedEvenWhenContentIsHarmless() {
        val rules = listOf(blockExact("a:scam co"))
        for (sender in listOf("Scam Co", "SCAM CO", " scam co ")) {
            val d = engine.evaluate(SmsInput(sender, benign), snap(rules = rules))
            assertEquals(sender, SmsAction.QUARANTINE, d.action)
            assertEquals(SmsReason.BLOCK_RULE_EXACT, d.reason)
            assertTrue(d.explanation.contains("not deleted"))
        }
    }

    @Test fun numericSenderRulesNormaliseFormats() {
        val rules = listOf(blockExact("+819012345678"), blockPrefix("+1900"), blockPrefix("a:bank-"))
        assertEquals(SmsReason.BLOCK_RULE_EXACT, engine.evaluate(SmsInput("090-1234-5678", benign), snap(rules = rules)).reason)
        assertEquals(SmsReason.BLOCK_RULE_PREFIX, engine.evaluate(SmsInput("+1 900 555 0100", benign), snap(rules = rules)).reason)
        assertEquals(SmsReason.BLOCK_RULE_PREFIX, engine.evaluate(SmsInput("BANK-ALERT", benign), snap(rules = rules)).reason)
        assertEquals(SmsAction.INBOX, engine.evaluate(SmsInput("+819099998888", benign), snap(rules = rules)).action)
    }

    @Test fun shortCodeSendersWork() {
        val rules = listOf(blockExact("12345"))
        assertEquals(SmsAction.QUARANTINE, engine.evaluate(SmsInput("12345", benign), snap(rules = rules)).action)
        assertEquals(SmsAction.INBOX, engine.evaluate(SmsInput("54321", benign), snap(rules = rules)).action)
    }

    @Test fun whitelistBeatsBlacklistAndStillWarnsOnSuspiciousContent() {
        val rules = listOf(allowExact("+819012345678"), blockPrefix("+8190"))
        val clean = engine.evaluate(SmsInput("+819012345678", benign), snap(rules = rules))
        assertEquals(SmsAction.INBOX, clean.action)
        assertEquals(SmsReason.ALLOW_RULE_EXACT, clean.reason)
        assertNull(clean.warning)

        val spoofed = engine.evaluate(SmsInput("+819012345678", phishing), snap(rules = rules))
        assertEquals(SmsAction.INBOX, spoofed.action) // never quarantined: the user trusts this sender
        assertNotNull(spoofed.warning)
        assertEquals(Verdict.HIGH_RISK, spoofed.verdict)
    }

    @Test fun trustedContactsAlwaysReceiveMessages() {
        val rules = listOf(blockExact("+819012345678"), blockPrefix("+81"))
        val d = engine.evaluate(SmsInput("090-1234-5678", phishing), snap(rules = rules, trusted = setOf("+819012345678")))
        assertEquals(SmsAction.INBOX, d.action)
        assertEquals(SmsReason.TRUSTED_CONTACT, d.reason)
        assertNotNull(d.warning)
    }

    @Test fun addressBookTrustIsOptIn() {
        val rules = listOf(blockExact("+819012345678"))
        val off = engine.evaluate(SmsInput("+819012345678", benign, inAddressBook = true), snap(rules = rules))
        assertEquals(SmsAction.QUARANTINE, off.action)
        val on = engine.evaluate(SmsInput("+819012345678", benign, inAddressBook = true), snap(SmsConfig(defaultCallingCode = "81", trustAddressBook = true), rules))
        assertEquals(SmsReason.ADDRESS_BOOK_CONTACT, on.reason)
    }

    @Test fun longerAllowPrefixOverridesBroaderBlockPrefix() {
        val rules = listOf(blockPrefix("+81"), allowPrefix("+81120"))
        assertEquals(SmsAction.INBOX, engine.evaluate(SmsInput("+81 120 555 111", benign), snap(rules = rules)).action)
        assertEquals(SmsAction.QUARANTINE, engine.evaluate(SmsInput("+81 90 555 111", benign), snap(rules = rules)).action)
    }

    @Test fun thresholdControlsWhatIsQuarantined() {
        val medium = "Your package could not be delivered. Pay a redelivery fee at https://bit.ly/3xYz"
        val onlyHigh = SmsConfig(defaultCallingCode = "81", quarantineThreshold = Verdict.HIGH_RISK)
        val d1 = engine.evaluate(SmsInput("+819012345678", medium), snap(onlyHigh))
        assertEquals(Verdict.SUSPICIOUS, d1.verdict)
        assertEquals(SmsAction.INBOX, d1.action)
        assertEquals(SmsAction.QUARANTINE, engine.evaluate(SmsInput("+819012345678", medium), snap()).action)
        assertEquals(SmsAction.QUARANTINE, engine.evaluate(SmsInput("+819012345678", phishing), snap(onlyHigh)).action)
    }

    @Test fun disabledProtectionDeliversEverything() {
        val d = engine.evaluate(SmsInput("+819012345678", phishing), snap(SmsConfig(enabled = false), listOf(blockExact("+819012345678"))))
        assertEquals(SmsAction.INBOX, d.action)
        assertEquals(SmsReason.PROTECTION_DISABLED, d.reason)
    }

    @Test fun customRulesAffectClassification() {
        val rules = listOf(ThreatRule(1, "casino spam", "online casino", false, false, 45))
        val d = engine.evaluate(SmsInput("+819012345678", "Best Online Casino bonus!"), snap(threat = rules))
        assertEquals(SmsAction.QUARANTINE, d.action)
        assertTrue(d.findings.any { it.id == "user.1" })
    }

    @Test fun senderHistoryCanTipABorderlineMessage() {
        val text = "We noticed unusual activity on your profile."
        assertEquals(SmsAction.INBOX, engine.evaluate(SmsInput("+819012345678", text), snap()).action)
        val d = engine.evaluate(SmsInput("+819012345678", text), snap(), SenderStats(total = 4, quarantined = 3))
        assertEquals(SmsAction.QUARANTINE, d.action)
        assertTrue(d.findings.any { it.id == "reputation" })
    }

    @Test fun missingSenderStillScansContent() {
        assertEquals(SmsAction.QUARANTINE, engine.evaluate(SmsInput(null, phishing), snap()).action)
        assertEquals(SmsAction.INBOX, engine.evaluate(SmsInput(null, benign), snap()).action)
    }
}
