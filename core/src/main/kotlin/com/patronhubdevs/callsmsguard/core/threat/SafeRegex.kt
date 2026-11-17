package com.patronhubdevs.callsmsguard.core.threat

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

class RegexTimeoutException : RuntimeException("Regex evaluation timed out")

/**
 * Wraps input so that every character access checks a deadline. java.util.regex has no timeout of
 * its own, so this bounds the damage a pathological user-supplied pattern can do.
 */
internal class DeadlineCharSequence(
    private val inner: CharSequence,
    private val deadlineNanos: Long,
) : CharSequence {
    private var counter = 0

    override val length: Int get() = inner.length

    override fun get(index: Int): Char {
        if ((++counter and 0x3F) == 0 && System.nanoTime() > deadlineNanos) throw RegexTimeoutException()
        return inner[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        DeadlineCharSequence(inner.subSequence(startIndex, endIndex), deadlineNanos)

    override fun toString(): String = inner.toString()
}

object ThreatRuleValidator {
    const val MAX_PATTERN_LENGTH = 500
    const val MAX_WEIGHT = 60

    /** A quantified group that itself contains a quantifier, e.g. (a+)+ or (.*)*. */
    private val NESTED_QUANTIFIER = Regex("""\((?:[^()\\]|\\.)*[+*](?:[^()\\]|\\.)*\)\s*(?:[+*]|\{\d)""")

    /** Returns a user-facing error message, or null if the rule is acceptable. */
    fun validate(pattern: String, isRegex: Boolean, weight: Int): String? {
        if (pattern.isBlank()) return "Pattern must not be empty."
        if (pattern.length > MAX_PATTERN_LENGTH) return "Pattern is longer than $MAX_PATTERN_LENGTH characters."
        if (weight !in 1..MAX_WEIGHT) return "Weight must be between 1 and $MAX_WEIGHT."
        if (isRegex) {
            try {
                Pattern.compile(pattern)
            } catch (e: PatternSyntaxException) {
                return "Invalid regular expression: ${e.description}."
            }
            if (NESTED_QUANTIFIER.containsMatchIn(pattern)) {
                return "Pattern has a repeated group containing another repeat, which can cause catastrophic backtracking."
            }
        }
        return null
    }
}
