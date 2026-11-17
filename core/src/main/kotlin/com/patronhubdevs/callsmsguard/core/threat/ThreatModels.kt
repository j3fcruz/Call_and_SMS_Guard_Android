package com.patronhubdevs.callsmsguard.core.threat

import java.text.Normalizer
import java.util.Locale

enum class Verdict(val label: String) {
    CLEAN("Clean"),
    SUSPICIOUS("Suspicious"),
    HIGH_RISK("High risk"),
}

enum class ThreatCategory {
    URGENCY,
    ACCOUNT_THREAT,
    FINANCIAL_LURE,
    CREDENTIAL_REQUEST,
    DELIVERY_FEE,
    PAYMENT_METHOD,
    AUTHORITY,
    RELATIONSHIP_SCAM,
    SUSPICIOUS_URL,
    IMPERSONATION,
    PRESSURE_WITH_LINK,
    USER_RULE,
    REPUTATION,
}

/**
 * One reason contributing to a classification. Every finding is explainable: [title] is a short
 * label, [explanation] says what was observed and why it matters, [evidence] quotes the relevant
 * part of the message (always local data, never uploaded). [weight] may be negative (reputation).
 */
data class Finding(
    val id: String,
    val category: ThreatCategory,
    val weight: Int,
    val title: String,
    val explanation: String,
    val evidence: String? = null,
)

data class ScanConfig(
    val suspiciousThreshold: Int = 30,
    val highRiskThreshold: Int = 60,
    val regexTimeoutMillis: Long = 50,
)

data class ScanResult(
    val score: Int,
    val verdict: Verdict,
    val findings: List<Finding>,
    val urls: List<String>,
    val summary: String,
    /** Diagnostics such as user rules that were skipped because they were invalid or too slow. */
    val notes: List<String> = emptyList(),
)

data class ThreatRule(
    val id: Long,
    val name: String,
    val pattern: String,
    val isRegex: Boolean,
    val caseSensitive: Boolean,
    val weight: Int,
    val enabled: Boolean = true,
)

object TextNormalizer {
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF\\u00AD]")
    private val SPACES = Regex("\\s+")
    const val MAX_SCANNED_CHARS = 5_000

    /** NFKC-normalizes, strips invisible/bidi characters and collapses whitespace. */
    fun clean(text: String): String =
        Normalizer.normalize(text.take(MAX_SCANNED_CHARS), Normalizer.Form.NFKC)
            .replace(INVISIBLE, "")
            .replace(SPACES, " ")
            .trim()

    fun lower(clean: String): String = clean.lowercase(Locale.ROOT).replace('\u2019', '\'')
}
