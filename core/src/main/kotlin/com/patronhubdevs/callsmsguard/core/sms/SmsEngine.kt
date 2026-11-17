package com.patronhubdevs.callsmsguard.core.sms

import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer
import com.patronhubdevs.callsmsguard.core.rules.AddressType
import com.patronhubdevs.callsmsguard.core.rules.MatchLevel
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleMatcher
import com.patronhubdevs.callsmsguard.core.threat.Finding
import com.patronhubdevs.callsmsguard.core.threat.ScanResult
import com.patronhubdevs.callsmsguard.core.threat.SenderReputationCalculator
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.core.threat.ThreatScanner
import com.patronhubdevs.callsmsguard.core.threat.Verdict

/** What this app does with an incoming message. Messages are never deleted automatically. */
enum class SmsAction {
    /** Store in the normal inbox. */
    INBOX,

    /** Hold in the app's own encrypted quarantine until the user reviews it. */
    QUARANTINE,
}

enum class SmsReason {
    PROTECTION_DISABLED,
    TRUSTED_CONTACT,
    ADDRESS_BOOK_CONTACT,
    ALLOW_RULE_EXACT,
    ALLOW_RULE_PREFIX,
    BLOCK_RULE_EXACT,
    BLOCK_RULE_PREFIX,
    THREAT_CONTENT,
    NO_THREAT_FOUND,
    ENGINE_ERROR,
}

data class SmsConfig(
    val enabled: Boolean = true,
    /** Messages with at least this verdict are quarantined. */
    val quarantineThreshold: Verdict = Verdict.SUSPICIOUS,
    val defaultCallingCode: String? = null,
    val trustAddressBook: Boolean = false,
)

data class SmsInput(
    val sender: String?,
    val body: String,
    val inAddressBook: Boolean = false,
)

data class SmsRulesSnapshot(
    val config: SmsConfig,
    val senderRules: List<NumberRule>,
    val threatRules: List<ThreatRule>,
    val trusted: Set<String>,
)

data class SmsDecision(
    val action: SmsAction,
    val reason: SmsReason,
    val verdict: Verdict,
    val score: Int,
    val explanation: String,
    val findings: List<Finding>,
    /** Set when a trusted/allowed sender sent content that still looks suspicious. */
    val warning: String?,
    val senderKey: String,
)

/** Seam that lets the delivery flow be tested with a failing evaluator. */
fun interface SmsEvaluator {
    fun evaluate(input: SmsInput, snapshot: SmsRulesSnapshot, history: SenderStats): SmsDecision
}

/**
 * Pure SMS decision logic. Order (first match wins):
 *  1. disabled -> inbox
 *  2. trusted contact / address book / allow rule (exact, then prefix) -> inbox, content still scanned
 *     so a spoofed trusted sender produces a visible warning (but is never quarantined)
 *     (rule precedence: exact allow, exact block, then the longest matching prefix; see [RuleMatcher])
 *  3. block rule -> quarantine
 *  4. content scan -> quarantine when the verdict reaches the configured threshold
 *  5. otherwise inbox
 */
class SmsProtectionEngine(private val scanner: ThreatScanner = ThreatScanner()) : SmsEvaluator {

    fun evaluate(input: SmsInput, snapshot: SmsRulesSnapshot): SmsDecision = evaluate(input, snapshot, SenderStats())

    override fun evaluate(input: SmsInput, snapshot: SmsRulesSnapshot, history: SenderStats): SmsDecision {
        val config = snapshot.config
        val address = AddressNormalizer.canonicalize(input.sender, config.defaultCallingCode)
        val key = address.key

        if (!config.enabled) {
            return SmsDecision(SmsAction.INBOX, SmsReason.PROTECTION_DISABLED, Verdict.CLEAN, 0, "SMS protection is turned off.", emptyList(), null, key)
        }

        val reputation = if (key.isNotEmpty()) SenderReputationCalculator.compute(history) else null
        val scan: ScanResult = scanner.scan(input.body, snapshot.threatRules, reputation)

        fun deliver(reason: SmsReason, text: String): SmsDecision {
            val warning = if (scan.verdict != Verdict.CLEAN) {
                "This sender is allowed, but the message content looks ${scan.verdict.label.lowercase()}: ${scan.summary}"
            } else {
                null
            }
            return SmsDecision(SmsAction.INBOX, reason, scan.verdict, scan.score, text, scan.findings, warning, key)
        }

        if (address.type == AddressType.NUMERIC && key in snapshot.trusted) {
            return deliver(SmsReason.TRUSTED_CONTACT, "Sender is one of your trusted contacts.")
        }
        if (config.trustAddressBook && input.inAddressBook) {
            return deliver(SmsReason.ADDRESS_BOOK_CONTACT, "Sender is in your address book, which you chose to trust.")
        }

        RuleMatcher.findMatch(snapshot.senderRules, address)?.let { match ->
            val shown = match.rule.pattern.removePrefix("a:")
            when (match.level) {
                MatchLevel.EXACT_ALLOW -> return deliver(SmsReason.ALLOW_RULE_EXACT, "Sender is on your allow list ($shown).")
                MatchLevel.PREFIX_ALLOW -> return deliver(SmsReason.ALLOW_RULE_PREFIX, "Sender matches your allowed prefix $shown.")
                MatchLevel.EXACT_BLOCK -> return SmsDecision(
                    SmsAction.QUARANTINE, SmsReason.BLOCK_RULE_EXACT, scan.verdict, scan.score,
                    "Sender is on your block list ($shown); the message was quarantined, not deleted.", scan.findings, null, key,
                )
                MatchLevel.PREFIX_BLOCK -> return SmsDecision(
                    SmsAction.QUARANTINE, SmsReason.BLOCK_RULE_PREFIX, scan.verdict, scan.score,
                    "Sender matches your blocked prefix $shown; the message was quarantined, not deleted.", scan.findings, null, key,
                )
            }
        }

        return if (scan.verdict.ordinal >= config.quarantineThreshold.ordinal && scan.verdict != Verdict.CLEAN) {
            SmsDecision(SmsAction.QUARANTINE, SmsReason.THREAT_CONTENT, scan.verdict, scan.score, scan.summary, scan.findings, null, key)
        } else {
            SmsDecision(SmsAction.INBOX, SmsReason.NO_THREAT_FOUND, scan.verdict, scan.score, scan.summary, scan.findings, null, key)
        }
    }
}
