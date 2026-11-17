package com.patronhubdevs.callsmsguard.core.number

/**
 * Baseline emergency / critical short numbers that must never be blocked by this app.
 * The Android layer additionally asks the platform (PhoneNumberUtils.isEmergencyNumber), which
 * knows the SIM/network specific list.
 */
object EmergencyNumbers {
    private val shortNumbers: Set<String> = setOf(
        "112", "911", "999", "000", "110", "119", "118", "117", "144", "15", "17", "18",
        "100", "101", "102", "108", "122", "123", "190", "192", "193", "194", "197",
    )

    fun isEmergency(number: NormalizedNumber): Boolean = when (number.kind) {
        NumberKind.SHORT_CODE, NumberKind.LOCAL_DIGITS -> number.canonical in shortNumbers
        else -> false
    }
}
