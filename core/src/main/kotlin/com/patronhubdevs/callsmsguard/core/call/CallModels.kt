package com.patronhubdevs.callsmsguard.core.call

import com.patronhubdevs.callsmsguard.core.rules.NumberRule

enum class CallAction { ALLOW, SILENCE, REJECT }

/** What the user wants to happen to a call that matches a block rule. */
enum class BlockMode {
    /** Let the call ring silently; it stays visible in the call log. */
    SILENCE,

    /** Reject the call; it is still recorded in the call log. */
    REJECT,
    ;

    fun toAction(): CallAction = if (this == SILENCE) CallAction.SILENCE else CallAction.REJECT
}

enum class CountryFilterMode { OFF, BLOCK_LISTED, ALLOW_ONLY_LISTED }

/** [callingCodes] are country calling codes without '+', for example "81" or "44". */
data class CountryFilter(
    val mode: CountryFilterMode = CountryFilterMode.OFF,
    val callingCodes: Set<String> = emptySet(),
)

data class RepeatedCallConfig(
    val enabled: Boolean = false,
    /** Number of calls (including the current one) within [windowMinutes] that counts as repeated. */
    val threshold: Int = 3,
    val windowMinutes: Int = 10,
)

data class CallConfig(
    val enabled: Boolean = true,
    val blockMode: BlockMode = BlockMode.SILENCE,
    val blockHiddenNumbers: Boolean = false,
    val countryFilter: CountryFilter = CountryFilter(),
    val repeated: RepeatedCallConfig = RepeatedCallConfig(),
    /** Region used to interpret national-format numbers. Null if unknown. */
    val defaultCallingCode: String? = null,
    /** If true, numbers found in the device address book are trusted (needs READ_CONTACTS). */
    val trustAddressBook: Boolean = false,
)

enum class CallReason {
    PROTECTION_DISABLED,
    EMERGENCY_NUMBER,
    TRUSTED_CONTACT,
    ADDRESS_BOOK_CONTACT,
    HIDDEN_NUMBER_ALLOWED,
    HIDDEN_NUMBER_BLOCKED,
    ALLOW_RULE_EXACT,
    ALLOW_RULE_PREFIX,
    BLOCK_RULE_EXACT,
    BLOCK_RULE_PREFIX,
    COUNTRY_BLOCKED,
    COUNTRY_NOT_ALLOWED,
    REPEATED_CALLER,
    NO_RULE_MATCHED,
    FAIL_OPEN,
}

/** Local, rule-derived caller classification. It never claims anything about the caller's intent. */
enum class CallerCategory {
    EMERGENCY,
    TRUSTED,
    USER_ALLOWED,
    USER_BLOCKED,
    COUNTRY_POLICY,
    REPEATED,
    HIDDEN,
    UNKNOWN,
}

data class CallInput(
    val rawNumber: String?,
    /** True when the platform reports the number as withheld/unavailable. */
    val numberHidden: Boolean,
    val inAddressBook: Boolean,
    val platformEmergency: Boolean,
    /** Timestamps (epoch millis) of earlier calls from the same number, from the local call log. */
    val recentCallTimesMillis: List<Long>,
    val nowMillis: Long,
)

data class CallDecision(
    val action: CallAction,
    val reason: CallReason,
    val category: CallerCategory,
    /** Human-readable, deterministic explanation of why this action was chosen. */
    val explanation: String,
    val canonicalNumber: String,
) {
    val isBlocked: Boolean get() = action != CallAction.ALLOW
}

data class CallRulesSnapshot(
    val config: CallConfig,
    val rules: List<NumberRule>,
    /** Canonical keys of the user's trusted contacts. */
    val trusted: Set<String>,
)
