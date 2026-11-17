package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.threat.ReputationLevel
import com.patronhubdevs.callsmsguard.core.threat.SenderReputationCalculator
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import com.patronhubdevs.callsmsguard.core.threat.ThreatCategory
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.core.threat.ThreatRuleValidator
import com.patronhubdevs.callsmsguard.core.threat.ThreatScanner
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreatScannerTest {
    private val scanner = ThreatScanner()

    private fun cats(text: String, rules: List<ThreatRule> = emptyList()) = scanner.scan(text, rules).findings.map { it.category }.toSet()

    @Test fun obviousPhishingIsHighRiskAndFullyExplained() {
        val r = scanner.scan("URGENT: Your PayPal account has been suspended. Verify now: http://paypal-secure-login.xyz/verify")
        assertEquals(Verdict.HIGH_RISK, r.verdict)
        assertTrue(r.score >= 60)
        val c = r.findings.map { it.category }.toSet()
        assertTrue(c.toString(), ThreatCategory.IMPERSONATION in c)
        assertTrue(ThreatCategory.SUSPICIOUS_URL in c)
        assertTrue(ThreatCategory.ACCOUNT_THREAT in c)
        assertTrue(ThreatCategory.URGENCY in c)
        assertEquals(1, r.urls.size)
        assertTrue(r.summary.startsWith("High risk"))
        for (f in r.findings) {
            assertTrue(f.title.isNotBlank() && f.explanation.isNotBlank())
        }
    }

    @Test fun ordinaryConversationIsClean() {
        for (t in listOf("Hi, are we still on for lunch tomorrow?", "Running 10 min late, see you soon", "Mum, I'll call you tonight")) {
            val r = scanner.scan(t)
            assertEquals(t, Verdict.CLEAN, r.verdict)
            assertEquals(0, r.score)
            assertTrue(r.findings.isEmpty())
        }
    }

    @Test fun legitimateOneTimeCodeMessagesAreClean() {
        assertEquals(Verdict.CLEAN, scanner.scan("Your verification code is 482913. Do not share this code with anyone.").verdict)
        assertEquals(Verdict.CLEAN, scanner.scan("Never share your password or PIN with anyone. Your OTP is 5521.").verdict)
        assertFalse(ThreatCategory.CREDENTIAL_REQUEST in cats("Do not share your OTP"))
    }

    @Test fun requestsForSecretsAreFlagged() {
        val r = scanner.scan("Please reply with your password to verify.")
        assertTrue(r.findings.any { it.category == ThreatCategory.CREDENTIAL_REQUEST })
        assertEquals(Verdict.SUSPICIOUS, r.verdict)
    }

    @Test fun smishingDeliveryNoticeWithShortenerIsSuspicious() {
        val r = scanner.scan("Your package could not be delivered. Pay a redelivery fee at https://bit.ly/3xYz")
        assertEquals(Verdict.SUSPICIOUS, r.verdict)
        val c = r.findings.map { it.category }.toSet()
        assertTrue(ThreatCategory.DELIVERY_FEE in c && ThreatCategory.SUSPICIOUS_URL in c && ThreatCategory.PRESSURE_WITH_LINK in c)
    }

    @Test fun genuineBrandLinkIsNotImpersonation() {
        val r = scanner.scan("Your DHL parcel has been delivered. Details: https://www.dhl.com/tracking?id=1234")
        assertEquals(Verdict.CLEAN, r.verdict)
        assertFalse(ThreatCategory.IMPERSONATION in r.findings.map { it.category })
    }

    @Test fun brandMentionWithForeignLinkIsImpersonation() {
        val r = scanner.scan("Amazon: confirm your order at https://order-check.example.net/a")
        assertTrue(r.findings.any { it.category == ThreatCategory.IMPERSONATION })
    }

    @Test fun invisibleCharactersCannotHideKeywords() {
        val r = scanner.scan("ur\u200Bgent: your acc\u200Bount has been susp\u200Bended")
        val c = r.findings.map { it.category }.toSet()
        assertTrue(c.toString(), ThreatCategory.URGENCY in c && ThreatCategory.ACCOUNT_THREAT in c)
        assertEquals(Verdict.SUSPICIOUS, r.verdict)
    }

    @Test fun fullWidthTextIsNormalised() {
        assertTrue(ThreatCategory.URGENCY in cats("\uFF35\uFF52\uFF47\uFF45\uFF4E\uFF54 action"))
    }

    @Test fun japaneseTermsAreMatched() {
        val r = scanner.scan("\u304A\u5C4A\u3051\u306B\u3042\u304C\u308A\u307E\u3057\u305F\u304C\u4E0D\u5728\u306E\u305F\u3081\u6301\u3061\u5E30\u308A\u307E\u3057\u305F\u3002\u518D\u914D\u9054\u306F http://yamato-redeliver.top/a")
        assertTrue(r.findings.any { it.category == ThreatCategory.DELIVERY_FEE })
        assertTrue(r.findings.any { it.category == ThreatCategory.IMPERSONATION || it.category == ThreatCategory.SUSPICIOUS_URL })
        assertTrue(r.verdict != Verdict.CLEAN)
    }

    @Test fun authorityAndFamilyScamPatterns() {
        assertTrue(ThreatCategory.AUTHORITY in cats("The IRS has issued a warrant. Pay the penalty today."))
        assertTrue(ThreatCategory.RELATIONSHIP_SCAM in cats("Hi mum, I lost my phone, this is my new number."))
        assertTrue(ThreatCategory.PAYMENT_METHOD in cats("Buy gift cards and send the codes"))
    }

    @Test fun scoringIsDeterministicAndCapped() {
        val text = "URGENT final notice: you have won a prize! Verify your account at http://192.168.1.1/login or send your password, pay by gift card"
        val a = scanner.scan(text)
        assertEquals(a, scanner.scan(text))
        assertEquals(100, a.score)
        assertEquals(Verdict.HIGH_RISK, a.verdict)
    }

    // --- User rules / regex filtering --------------------------------------------------

    private fun kw(id: Long, p: String, w: Int = 40, cs: Boolean = false, enabled: Boolean = true) = ThreatRule(id, "kw$id", p, false, cs, w, enabled)
    private fun rx(id: Long, p: String, w: Int = 40, cs: Boolean = false, enabled: Boolean = true) = ThreatRule(id, "rx$id", p, true, cs, w, enabled)

    @Test fun keywordRulesMatchCaseInsensitivelyByDefault() {
        val r = scanner.scan("Join our CRYPTO Club today", listOf(kw(1, "crypto club")))
        assertTrue(r.findings.any { it.id == "user.1" })
        assertEquals(Verdict.SUSPICIOUS, r.verdict)
        assertEquals("\"CRYPTO Club\"", r.findings.single { it.id == "user.1" }.evidence)
    }

    @Test fun caseSensitiveRulesRespectCase() {
        assertTrue(scanner.scan("ACME", listOf(kw(1, "ACME", cs = true))).findings.isNotEmpty())
        assertTrue(scanner.scan("acme", listOf(kw(1, "ACME", cs = true))).findings.isEmpty())
    }

    @Test fun regexRulesMatch() {
        val rules = listOf(rx(7, "\\b\\d{4}-\\d{4}-\\d{4}-\\d{4}\\b", 45))
        val hit = scanner.scan("card 1234-5678-9012-3456 ok", rules)
        assertTrue(hit.findings.any { it.id == "user.7" })
        assertEquals(Verdict.SUSPICIOUS, hit.verdict)
        assertTrue(scanner.scan("card 1234-5678 ok", rules).findings.isEmpty())
    }

    @Test fun disabledRulesAreIgnored() {
        assertTrue(scanner.scan("crypto club", listOf(kw(1, "crypto club", enabled = false))).findings.isEmpty())
    }

    @Test fun invalidRulesAreSkippedWithANote() {
        val r = scanner.scan("anything", listOf(rx(1, "([unclosed")))
        assertTrue(r.findings.isEmpty())
        assertTrue(r.notes.single().contains("invalid"))
    }

    @Test fun catastrophicRegexIsStoppedByTheDeadline() {
        // A back-reference after an alternation loop backtracks exponentially on current JDKs and
        // is NOT caught by the static validator, so only the runtime deadline protects the app.
        val pattern = "^(a|aa)+\\1b"
        assertNull(ThreatRuleValidator.validate(pattern, true, 40))
        val started = System.nanoTime()
        val r = scanner.scan("a".repeat(40) + "!", listOf(rx(1, pattern)))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took ${ms}ms", ms < 3_000)
        assertTrue(r.notes.toString(), r.notes.any { it.contains("took too long") })
        assertEquals(Verdict.CLEAN, r.verdict)
    }

    @Test fun validatorRejectsUnsafeOrMalformedRules() {
        assertNotNull(ThreatRuleValidator.validate("", false, 10))
        assertNotNull(ThreatRuleValidator.validate("x", false, 0))
        assertNotNull(ThreatRuleValidator.validate("x", false, ThreatRuleValidator.MAX_WEIGHT + 1))
        assertNotNull(ThreatRuleValidator.validate("x".repeat(ThreatRuleValidator.MAX_PATTERN_LENGTH + 1), false, 10))
        assertNotNull(ThreatRuleValidator.validate("[abc", true, 10))
        assertNotNull(ThreatRuleValidator.validate("(a+)+", true, 10))
        assertNotNull(ThreatRuleValidator.validate("(.*)*x", true, 10))
        assertNull(ThreatRuleValidator.validate("\\bfree\\s+gift\\b", true, 10))
        assertNull(ThreatRuleValidator.validate("a+b", true, 10))
        assertNull(ThreatRuleValidator.validate("[unclosed", false, 10)) // plain keyword, not a regex
    }

    @Test fun veryLongMessagesAreBoundedAndStillScanned() {
        val r = scanner.scan("x".repeat(200_000) + " urgent")
        assertEquals(Verdict.CLEAN, r.verdict) // the tail beyond the scan cap is ignored, never crashes
    }

    // --- Sender reputation --------------------------------------------------------------

    @Test fun reputationIsLocalAndExplained() {
        assertEquals(ReputationLevel.UNKNOWN, SenderReputationCalculator.compute(SenderStats()).level)
        val familiar = SenderReputationCalculator.compute(SenderStats(total = 5, releasedByUser = 2))
        assertEquals(ReputationLevel.FAMILIAR, familiar.level)
        assertEquals(-15, familiar.adjustment)
        val poor = SenderReputationCalculator.compute(SenderStats(total = 4, quarantined = 3))
        assertEquals(15, poor.adjustment)
        val spam = SenderReputationCalculator.compute(SenderStats(total = 1, quarantined = 1, markedSpam = 1))
        assertEquals(20, spam.adjustment)
        assertEquals(ReputationLevel.NEUTRAL, SenderReputationCalculator.compute(SenderStats(total = 3)).level)
        assertTrue(listOf(familiar, poor, spam).all { it.explanation.isNotBlank() })
    }

    @Test fun reputationShiftsScoreAndAppearsAsFinding() {
        val text = "We noticed unusual activity on your profile."
        val base = scanner.scan(text)
        assertEquals(Verdict.CLEAN, base.verdict)
        val worse = scanner.scan(text, reputation = SenderReputationCalculator.compute(SenderStats(total = 4, quarantined = 3)))
        assertEquals(base.score + 15, worse.score)
        assertEquals(Verdict.SUSPICIOUS, worse.verdict)
        assertTrue(worse.findings.any { it.category == ThreatCategory.REPUTATION && it.weight == 15 })
    }
}
