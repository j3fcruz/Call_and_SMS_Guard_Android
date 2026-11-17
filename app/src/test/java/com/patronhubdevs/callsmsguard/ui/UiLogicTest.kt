package com.patronhubdevs.callsmsguard.ui

import com.patronhubdevs.callsmsguard.core.call.BlockMode
import com.patronhubdevs.callsmsguard.core.call.CountryFilterMode
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatus
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import com.patronhubdevs.callsmsguard.ui.logic.BadgeKind
import com.patronhubdevs.callsmsguard.ui.logic.HomeCodeResult
import com.patronhubdevs.callsmsguard.ui.logic.clampStep
import com.patronhubdevs.callsmsguard.ui.logic.configSummary
import com.patronhubdevs.callsmsguard.ui.logic.describeRule
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.ui.logic.formatBytes
import com.patronhubdevs.callsmsguard.ui.logic.mmsNeedsRetryButton
import com.patronhubdevs.callsmsguard.ui.logic.mmsStatusLabel
import com.patronhubdevs.callsmsguard.ui.logic.overallStatus
import com.patronhubdevs.callsmsguard.ui.logic.overallStatusCallsOnly
import com.patronhubdevs.callsmsguard.ui.logic.roleDisclosure
import com.patronhubdevs.callsmsguard.ui.logic.parseCallingCodes
import com.patronhubdevs.callsmsguard.ui.logic.parseComposeUri
import com.patronhubdevs.callsmsguard.ui.logic.relativeTime
import com.patronhubdevs.callsmsguard.ui.logic.statusBadge
import com.patronhubdevs.callsmsguard.ui.logic.validateHomeCode
import com.patronhubdevs.callsmsguard.ui.logic.verdictBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests of the pure presentation logic behind the screens (no Android, no Compose). */
class UiLogicTest {
    private fun cap(c: Capability, enabled: Boolean, role: RoleState) = ProtectionStatusEvaluator.evaluate(c, enabled, role)

    @Test fun callingCodeInputIsParsedAndValidated() {
        val r = parseCallingCodes("+7, 234  81;999 abc")
        assertEquals(setOf("7", "234", "81"), r.codes)
        assertEquals(listOf("999", "abc"), r.invalid)
        assertTrue(parseCallingCodes("").codes.isEmpty())
    }

    @Test fun homeCodeValidation() {
        assertEquals(HomeCodeResult.Valid("81", "Japan"), validateHomeCode(" +81 "))
        assertEquals(HomeCodeResult.Valid(null, null), validateHomeCode("  "))
        assertTrue(validateHomeCode("999") is HomeCodeResult.Invalid)
        assertTrue(validateHomeCode("8x") is HomeCodeResult.Invalid)
    }

    @Test fun ruleDescriptions() {
        assertEquals("Exactly +819012345678", describeRule(NumberRule(1, RuleAction.BLOCK, MatchKind.EXACT, "+819012345678")))
        assertEquals("Starts with bank-", describeRule(NumberRule(2, RuleAction.BLOCK, MatchKind.PREFIX, "a:bank-")))
    }

    @Test fun relativeTimes() {
        val now = 10_000_000_000L
        assertEquals("just now", relativeTime(now - 5_000, now))
        assertEquals("5 min ago", relativeTime(now - 5 * 60_000, now))
        assertEquals("3 h ago", relativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2 d ago", relativeTime(now - 2 * 86_400_000L, now))
        assertEquals("2 wk ago", relativeTime(now - 15 * 86_400_000L, now))
        assertEquals("just now", relativeTime(now + 1_000, now))
    }

    @Test fun badgesNeverRelyOnColourAlone() {
        assertEquals(BadgeKind.OK, verdictBadge(Verdict.CLEAN))
        assertEquals(BadgeKind.WARN, verdictBadge(Verdict.SUSPICIOUS))
        assertEquals(BadgeKind.DANGER, verdictBadge(Verdict.HIGH_RISK))
        assertEquals(BadgeKind.OK, statusBadge(ProtectionStatus.ACTIVE))
        assertEquals(BadgeKind.WARN, statusBadge(ProtectionStatus.ROLE_REQUIRED))
    }

    @Test fun overallStatusIsHonest() {
        val on = cap(Capability.CALL_SCREENING, true, RoleState.HELD)
        val smsOn = cap(Capability.SMS, true, RoleState.HELD)
        val smsOff = cap(Capability.SMS, true, RoleState.NOT_HELD)
        val callOff = cap(Capability.CALL_SCREENING, true, RoleState.NOT_HELD)
        assertEquals(BadgeKind.OK, overallStatus(on, smsOn).kind)
        val partial = overallStatus(on, smsOff)
        assertEquals(BadgeKind.WARN, partial.kind)
        assertTrue(partial.detail.contains("SMS protection is not active"))
        assertEquals(BadgeKind.DANGER, overallStatus(callOff, smsOff).kind)
        assertEquals("Not protected yet", overallStatus(callOff, smsOff).headline)
    }

    @Test fun roleRevocationChangesTheDashboardHeadline() {
        val before = overallStatus(cap(Capability.CALL_SCREENING, true, RoleState.HELD), cap(Capability.SMS, true, RoleState.HELD))
        val after = overallStatus(cap(Capability.CALL_SCREENING, true, RoleState.NOT_HELD), cap(Capability.SMS, true, RoleState.HELD))
        assertEquals("Calls and messages are protected", before.headline)
        assertEquals("Partly protected", after.headline)
    }

    @Test fun configSummaryDescribesSettings() {
        val s = AppSettings(
            homeCallingCode = "81", blockMode = BlockMode.REJECT, blockHiddenNumbers = true,
            countryFilterMode = CountryFilterMode.ALLOW_ONLY_LISTED, countryCodes = setOf("81", "1"),
            repeatedEnabled = true, repeatedThreshold = 4, repeatedWindowMinutes = 15, quarantineThreshold = Verdict.HIGH_RISK,
        )
        val lines = configSummary(s)
        assertTrue(lines.any { it.contains("rejected") })
        assertTrue(lines.contains("Withheld numbers are blocked"))
        assertTrue(lines.contains("Only allowing calls from +81, +1"))
        assertTrue(lines.contains("Repeated callers: 4 calls in 15 min"))
        assertTrue(lines.contains("Quarantine high-risk messages only"))
        assertTrue(lines.contains("Home country code +81"))
        assertTrue(configSummary(AppSettings()).contains("Home country code not set"))
    }

    @Test fun composeUrisAreParsed() {
        assertEquals("+819012345678", parseComposeUri("smsto:+819012345678")!!.number)
        val t = parseComposeUri("sms:+819012345678?body=Hi%20there%21")!!
        assertEquals("Hi there!", t.body)
        assertEquals("12345", parseComposeUri("sms://12345")!!.number)
        assertEquals("+1555", parseComposeUri("sms:+1555,+1666")!!.number)
        assertNull(parseComposeUri("https://example.com"))
        assertNull(parseComposeUri("sms:"))
        assertNull(parseComposeUri(null))
    }

    @Test fun steppersStayInRange() {
        assertEquals(2, clampStep(2, -1, 2, 50))
        assertEquals(50, clampStep(50, 1, 2, 50))
        assertEquals(6, clampStep(5, 1, 2, 50))
    }

    @Test fun callsOnlyEditionNeverMentionsSmsProtectionAsMissing() {
        val on = overallStatusCallsOnly(cap(Capability.CALL_SCREENING, true, RoleState.HELD))
        assertEquals(BadgeKind.OK, on.kind)
        assertEquals("Calls are protected", on.headline)
        val off = overallStatusCallsOnly(cap(Capability.CALL_SCREENING, true, RoleState.NOT_HELD))
        assertEquals(BadgeKind.DANGER, off.kind)
        assertEquals(BadgeKind.NEUTRAL, overallStatusCallsOnly(cap(Capability.CALL_SCREENING, true, RoleState.UNAVAILABLE)).kind)
    }

    @Test fun roleDisclosuresStateWhatHappensToData() {
        val sms = roleDisclosure(Capability.SMS)
        assertTrue(sms.contains("default SMS app") && sms.contains("no internet permission") && sms.contains("MMS") && sms.contains("Nothing is deleted automatically"))
        val call = roleDisclosure(Capability.CALL_SCREENING)
        assertTrue(call.contains("does not read your call log") && call.contains("never sends numbers anywhere"))
    }

    @Test fun composeUrisCarryRecipientsSubjectAndBody() {
        val t = parseComposeUri("mmsto:+1555,+1666?subject=Hello%20all&body=Hi%21")!!
        assertEquals("+1555", t.number)
        assertEquals(listOf("+1555", "+1666"), t.numbers)
        assertEquals("Hello all", t.subject)
        assertEquals("Hi!", t.body)
        assertEquals(listOf("12345"), parseComposeUri("sms:12345")!!.numbers)
        assertNull(parseComposeUri("sms:,;"))
        assertNull(parseComposeUri("mms:"))
    }

    @Test fun pictureMessageStatusLabelsAreHonest() {
        assertEquals("Sent", mmsStatusLabel(MmsStatus.SENT, null))
        assertNull(mmsStatusLabel(MmsStatus.RECEIVED, null))
        assertEquals("1 attachment(s) were too large", mmsStatusLabel(MmsStatus.RECEIVED, "1 attachment(s) were too large"))
        assertTrue(mmsStatusLabel(MmsStatus.SEND_FAILED, "Mobile data is off")!!.startsWith("Not sent: Mobile data"))
        assertTrue(mmsStatusLabel(MmsStatus.DOWNLOAD_FAILED, null)!!.startsWith("Could not download"))
        assertEquals("Held for review", mmsStatusLabel(MmsStatus.HELD, null))
        assertTrue(mmsNeedsRetryButton(MmsStatus.SEND_FAILED) && mmsNeedsRetryButton(MmsStatus.DOWNLOAD_FAILED))
        assertTrue(!mmsNeedsRetryButton(MmsStatus.SENDING) && !mmsNeedsRetryButton(MmsStatus.SENT))
    }

    @Test fun byteSizesAreReadable() {
        assertEquals("512 B", formatBytes(512))
        assertEquals("48 KB", formatBytes(48 * 1024))
        assertEquals("1.5 MB", formatBytes(1536 * 1024))
    }

    @Test fun smsRoleDisclosureDoesNotOverclaimPictureMessages() {
        val d = roleDisclosure(Capability.SMS)
        assertTrue(d.contains("experimental") && d.contains("OFF by default") && d.contains("not been verified"))
        assertTrue(!d.contains("fully supports"))
    }
}
