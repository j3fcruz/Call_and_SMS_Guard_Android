package com.patronhubdevs.callsmsguard.core.rules

import com.patronhubdevs.callsmsguard.core.number.NormalizedNumber
import com.patronhubdevs.callsmsguard.core.number.NumberKind
import com.patronhubdevs.callsmsguard.core.number.PhoneNumberNormalizer
import java.util.Locale

enum class RuleAction { ALLOW, BLOCK }

enum class MatchKind { EXACT, PREFIX }

/**
 * A user rule over a caller number or SMS sender. [pattern] is always stored in canonical form
 * (see [AddressNormalizer.canonicalPattern]).
 */
data class NumberRule(
    val id: Long,
    val action: RuleAction,
    val kind: MatchKind,
    val pattern: String,
    val label: String? = null,
)

enum class AddressType { NUMERIC, ALPHANUMERIC, UNKNOWN }

/** A caller or sender reduced to a stable comparison key. */
data class CanonicalAddress(
    val raw: String,
    val type: AddressType,
    /** "+..."/digits for numeric, "a:<lowercase>" for alphanumeric senders, "" for unknown. */
    val key: String,
    val number: NormalizedNumber?,
) {
    val callingCode: String? get() = number?.callingCode
}

object AddressNormalizer {
    private const val ALNUM_PREFIX = "a:"

    fun canonicalize(raw: String?, defaultCallingCode: String?): CanonicalAddress {
        val input = raw?.trim().orEmpty()
        if (input.isEmpty()) return CanonicalAddress(input, AddressType.UNKNOWN, "", null)
        if (input.any { it.isLetter() }) {
            val key = ALNUM_PREFIX + input.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
            return CanonicalAddress(input, AddressType.ALPHANUMERIC, key, null)
        }
        val n = PhoneNumberNormalizer.normalize(input, defaultCallingCode)
        if (n.kind == NumberKind.UNPARSEABLE) return CanonicalAddress(input, AddressType.UNKNOWN, "", n)
        return CanonicalAddress(input, AddressType.NUMERIC, n.canonical, n)
    }

    /** Returns the canonical pattern for a rule, or null if [raw] cannot be used for [kind]. */
    fun canonicalPattern(raw: String, kind: MatchKind, defaultCallingCode: String?): String? {
        val input = raw.trim()
        if (input.isEmpty()) return null
        if (input.any { it.isLetter() }) {
            val key = input.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
            return ALNUM_PREFIX + key
        }
        return when (kind) {
            MatchKind.EXACT -> PhoneNumberNormalizer.normalize(input, defaultCallingCode).canonical.takeIf { it.isNotEmpty() }
            MatchKind.PREFIX -> PhoneNumberNormalizer.normalizePrefix(input, defaultCallingCode)
        }
    }
}

enum class MatchLevel { EXACT_ALLOW, EXACT_BLOCK, PREFIX_ALLOW, PREFIX_BLOCK }

data class RuleMatch(val rule: NumberRule, val level: MatchLevel)

/**
 * Precedence, from strongest to weakest:
 *  1. exact allow  2. exact block  3. the longest matching prefix rule (allow wins a length tie)
 * More specific rules beat broader ones: an exact number beats any prefix, and a longer prefix
 * beats a shorter one ("block +81120" overrides "allow +81"). At equal specificity allow wins.
 */
object RuleMatcher {
    fun findMatch(rules: List<NumberRule>, address: CanonicalAddress): RuleMatch? {
        if (address.type == AddressType.UNKNOWN || address.key.isEmpty()) return null
        fun exact(action: RuleAction) =
            rules.firstOrNull { it.action == action && it.kind == MatchKind.EXACT && it.pattern == address.key }

        exact(RuleAction.ALLOW)?.let { return RuleMatch(it, MatchLevel.EXACT_ALLOW) }
        exact(RuleAction.BLOCK)?.let { return RuleMatch(it, MatchLevel.EXACT_BLOCK) }

        val best = rules
            .filter { it.kind == MatchKind.PREFIX && address.key.startsWith(it.pattern) }
            .maxWithOrNull(compareBy<NumberRule> { it.pattern.length }.thenBy { if (it.action == RuleAction.ALLOW) 1 else 0 })
            ?: return null
        val level = if (best.action == RuleAction.ALLOW) MatchLevel.PREFIX_ALLOW else MatchLevel.PREFIX_BLOCK
        return RuleMatch(best, level)
    }
}
