package com.patronhubdevs.callsmsguard.core.number

enum class NumberKind {
    /** International number in canonical "+<digits>" form. */
    E164,

    /** Short service number (<= [PhoneNumberNormalizer.SHORT_CODE_MAX_DIGITS] digits, no '+'). */
    SHORT_CODE,

    /** National-format digits that could not be anchored to a country (no default region known). */
    LOCAL_DIGITS,

    /** Empty, alphabetic, or otherwise not a phone number. */
    UNPARSEABLE,
}

data class NormalizedNumber(
    val raw: String,
    val kind: NumberKind,
    /** "+<digits>" for E164, plain digits for SHORT_CODE / LOCAL_DIGITS, "" for UNPARSEABLE. */
    val canonical: String,
    /** Country calling code without '+', when it could be determined. */
    val callingCode: String?,
) {
    val isUsable: Boolean get() = kind != NumberKind.UNPARSEABLE
}

/**
 * Deterministic, offline phone number normalization. This intentionally does not try to be a full
 * libphonenumber replacement: it does not validate national numbering plans, it only produces a
 * stable canonical key for matching and detects the country calling code.
 */
object PhoneNumberNormalizer {
    const val SHORT_CODE_MAX_DIGITS = 6
    private const val MIN_INTERNATIONAL_DIGITS = 5
    private const val MAX_INTERNATIONAL_DIGITS = 15

    /** Extra "international call prefixes" for regions that do not use 00. */
    private val internationalPrefixByRegion = mapOf("1" to "011", "81" to "010")

    fun normalize(raw: String?, defaultCallingCode: String?): NormalizedNumber {
        val input = raw?.trim().orEmpty()
        val unparseable = NormalizedNumber(raw.orEmpty(), NumberKind.UNPARSEABLE, "", null)
        if (input.isEmpty()) return unparseable
        if (input.any { it.isLetter() }) return unparseable

        val hasPlus = input.startsWith("+") || input.startsWith("\uFF0B")
        val digits = digitsOf(input)
        if (digits.isEmpty()) return unparseable

        val defaultCode = defaultCallingCode?.trim()?.removePrefix("+")?.takeIf { it.isNotEmpty() }

        // International form: +CC... / 00CC... / region-specific exit code.
        val exitPrefix = defaultCode?.let { internationalPrefixByRegion[it] }
        val international: String? = when {
            hasPlus -> digits
            digits.startsWith("00") -> digits.drop(2)
            exitPrefix != null && digits.startsWith(exitPrefix) -> digits.drop(exitPrefix.length)
            else -> null
        }
        if (international != null) {
            if (international.length !in MIN_INTERNATIONAL_DIGITS..MAX_INTERNATIONAL_DIGITS) return unparseable
            return NormalizedNumber(input, NumberKind.E164, "+$international", CallingCodes.match(international))
        }

        // National form.
        if (digits.length <= SHORT_CODE_MAX_DIGITS) {
            return NormalizedNumber(input, NumberKind.SHORT_CODE, digits, null)
        }
        if (defaultCode == null) {
            return NormalizedNumber(input, NumberKind.LOCAL_DIGITS, digits, null)
        }
        val national = stripTrunkPrefix(digits, defaultCode)
        val total = defaultCode.length + national.length
        if (national.isEmpty() || total > MAX_INTERNATIONAL_DIGITS) return unparseable
        return NormalizedNumber(input, NumberKind.E164, "+$defaultCode$national", defaultCode)
    }

    /**
     * Canonicalizes a user-entered prefix for prefix rules. Accepts "+81 90", "0081 90" or, with a
     * known default region, a national prefix such as "0120". Returns null when unusable.
     */
    fun normalizePrefix(raw: String?, defaultCallingCode: String?): String? {
        val input = raw?.trim().orEmpty()
        if (input.isEmpty() || input.any { it.isLetter() }) return null
        val digits = digitsOf(input)
        if (digits.isEmpty()) return null
        val defaultCode = defaultCallingCode?.trim()?.removePrefix("+")?.takeIf { it.isNotEmpty() }
        return when {
            input.startsWith("+") || input.startsWith("\uFF0B") -> "+$digits"
            digits.startsWith("00") && digits.length > 2 -> "+${digits.drop(2)}"
            defaultCode != null -> {
                val national = stripTrunkPrefix(digits, defaultCode)
                if (national.isEmpty()) null else "+$defaultCode$national"
            }
            else -> digits
        }
    }

    private fun stripTrunkPrefix(digits: String, defaultCode: String): String = when {
        defaultCode == "1" -> if (digits.length == 11 && digits.startsWith("1")) digits.drop(1) else digits
        defaultCode == "39" -> digits // Italian numbers keep their leading 0
        digits.startsWith("0") -> digits.drop(1)
        else -> digits
    }

    private fun digitsOf(input: String): String {
        val sb = StringBuilder()
        for (c in input) {
            val d = Character.digit(c, 10)
            if (d >= 0) sb.append('0' + d)
        }
        return sb.toString()
    }
}
