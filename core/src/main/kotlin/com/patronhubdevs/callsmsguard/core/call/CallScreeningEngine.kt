package com.patronhubdevs.callsmsguard.core.call

import com.patronhubdevs.callsmsguard.core.number.EmergencyNumbers
import com.patronhubdevs.callsmsguard.core.number.NumberKind
import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer
import com.patronhubdevs.callsmsguard.core.rules.AddressType
import com.patronhubdevs.callsmsguard.core.rules.MatchLevel
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleMatcher

/**
 * Pure, deterministic call decision logic. No I/O, no clock, no network.
 *
 * Order of evaluation (first match wins):
 *  1. protection disabled -> allow
 *  2. emergency number -> allow (never blockable)
 *  3. trusted contact / address book (if enabled) -> allow (never blocked automatically)
 *  4. hidden number -> block only if the user enabled it
 *  5. user rules: exact allow, exact block, then the longest matching prefix (allow wins a tie)
 *  6. country filter
 *  7. repeated-call detection
 *  8. default: allow
 */
class CallScreeningEngine {

    fun decide(input: CallInput, snapshot: CallRulesSnapshot): CallDecision {
        val config = snapshot.config
        val address = AddressNormalizer.canonicalize(input.rawNumber, config.defaultCallingCode)
        val canonical = if (address.type == AddressType.NUMERIC) address.key else ""
        fun result(action: CallAction, reason: CallReason, category: CallerCategory, text: String) =
            CallDecision(action, reason, category, text, canonical)

        if (!config.enabled) {
            return result(CallAction.ALLOW, CallReason.PROTECTION_DISABLED, CallerCategory.UNKNOWN, "Call protection is turned off.")
        }

        val number = address.number
        if (input.platformEmergency || (number != null && EmergencyNumbers.isEmergency(number))) {
            return result(CallAction.ALLOW, CallReason.EMERGENCY_NUMBER, CallerCategory.EMERGENCY, "Emergency numbers are never blocked.")
        }

        if (canonical.isNotEmpty() && canonical in snapshot.trusted) {
            return result(CallAction.ALLOW, CallReason.TRUSTED_CONTACT, CallerCategory.TRUSTED, "Caller is one of your trusted contacts.")
        }
        if (config.trustAddressBook && input.inAddressBook) {
            return result(CallAction.ALLOW, CallReason.ADDRESS_BOOK_CONTACT, CallerCategory.TRUSTED, "Caller is in your address book, which you chose to trust.")
        }

        val blockAction = config.blockMode.toAction()

        if (input.numberHidden || address.type == AddressType.UNKNOWN) {
            return if (config.blockHiddenNumbers) {
                result(blockAction, CallReason.HIDDEN_NUMBER_BLOCKED, CallerCategory.HIDDEN, "The caller's number is withheld and you chose to block withheld numbers.")
            } else {
                result(CallAction.ALLOW, CallReason.HIDDEN_NUMBER_ALLOWED, CallerCategory.HIDDEN, "The caller's number is withheld; withheld numbers are allowed by your settings.")
            }
        }

        RuleMatcher.findMatch(snapshot.rules, address)?.let { match ->
            val shown = describe(match.rule)
            return when (match.level) {
                MatchLevel.EXACT_ALLOW -> result(CallAction.ALLOW, CallReason.ALLOW_RULE_EXACT, CallerCategory.USER_ALLOWED, "Number is on your allow list ($shown).")
                MatchLevel.PREFIX_ALLOW -> result(CallAction.ALLOW, CallReason.ALLOW_RULE_PREFIX, CallerCategory.USER_ALLOWED, "Number matches your allowed prefix $shown.")
                MatchLevel.EXACT_BLOCK -> result(blockAction, CallReason.BLOCK_RULE_EXACT, CallerCategory.USER_BLOCKED, "Number is on your block list ($shown).")
                MatchLevel.PREFIX_BLOCK -> result(blockAction, CallReason.BLOCK_RULE_PREFIX, CallerCategory.USER_BLOCKED, "Number matches your blocked prefix $shown.")
            }
        }

        val filter = config.countryFilter
        val code = number?.callingCode
        if (filter.mode != CountryFilterMode.OFF && number != null && number.kind == NumberKind.E164) {
            when (filter.mode) {
                CountryFilterMode.BLOCK_LISTED -> if (code != null && code in filter.callingCodes) {
                    return result(blockAction, CallReason.COUNTRY_BLOCKED, CallerCategory.COUNTRY_POLICY, "Calls from country code +$code are blocked by your country filter.")
                }
                CountryFilterMode.ALLOW_ONLY_LISTED -> if (code == null || code !in filter.callingCodes) {
                    val label = code?.let { "+$it" } ?: "an unrecognized country code"
                    return result(blockAction, CallReason.COUNTRY_NOT_ALLOWED, CallerCategory.COUNTRY_POLICY, "Calls from $label are outside the countries you allow.")
                }
                CountryFilterMode.OFF -> Unit
            }
        }

        val repeated = config.repeated
        if (repeated.enabled && canonical.isNotEmpty()) {
            val windowMillis = repeated.windowMinutes.coerceAtLeast(1) * 60_000L
            val earlier = RepeatedCallDetector.countInWindow(input.recentCallTimesMillis, input.nowMillis, windowMillis)
            val total = earlier + 1
            if (total >= repeated.threshold.coerceAtLeast(2)) {
                return result(blockAction, CallReason.REPEATED_CALLER, CallerCategory.REPEATED, "This number has called $total times within ${repeated.windowMinutes} minutes (limit ${repeated.threshold}).")
            }
        }

        return result(CallAction.ALLOW, CallReason.NO_RULE_MATCHED, CallerCategory.UNKNOWN, "No rule matched; the call is allowed.")
    }

    private fun describe(rule: NumberRule): String = rule.label?.takeIf { it.isNotBlank() }?.let { "${rule.pattern}, $it" } ?: rule.pattern
}

object RepeatedCallDetector {
    /** Counts timestamps in (now - window, now]. Future timestamps are ignored. */
    fun countInWindow(times: List<Long>, nowMillis: Long, windowMillis: Long): Int =
        times.count { it <= nowMillis && it > nowMillis - windowMillis }
}
