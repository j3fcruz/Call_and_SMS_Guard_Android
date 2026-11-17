package com.patronhubdevs.callsmsguard.core.mms

/**
 * Maps the platform's MMS result codes (SmsManager.MMS_ERROR_*) to a retry decision and a message the
 * user can act on. Transient problems are retried with growing delays; configuration problems are not.
 */
object MmsRetryPolicy {
    const val RESULT_OK = -1 // android.app.Activity.RESULT_OK

    const val ERR_UNSPECIFIED = 1
    const val ERR_INVALID_APN = 2
    const val ERR_UNABLE_CONNECT_MMS = 3
    const val ERR_HTTP_FAILURE = 4
    const val ERR_IO_ERROR = 5
    const val ERR_RETRY = 6
    const val ERR_CONFIGURATION_ERROR = 7
    const val ERR_NO_DATA_NETWORK = 8

    private val delaysMillis = longArrayOf(60_000, 5 * 60_000, 30 * 60_000)

    data class Decision(val retry: Boolean, val delayMillis: Long, val userMessage: String)

    fun describe(code: Int): String = when (code) {
        ERR_INVALID_APN, ERR_CONFIGURATION_ERROR ->
            "The carrier's MMS settings (APN) are missing or wrong. Check Settings > Mobile network > Access point names."
        ERR_NO_DATA_NETWORK -> "Mobile data is off or unavailable. MMS needs mobile data."
        ERR_UNABLE_CONNECT_MMS -> "Could not connect to the carrier's MMS service."
        ERR_HTTP_FAILURE -> "The carrier's MMS server refused the request or could not be reached."
        ERR_IO_ERROR -> "A network error interrupted the transfer."
        else -> "The picture message could not be completed (error $code)."
    }

    /** @param attempt number of attempts already made (1 after the first failure). */
    fun decide(errorCode: Int, attempt: Int, nowMillis: Long, expiresAtMillis: Long?): Decision {
        val message = describe(errorCode)
        val permanent = errorCode == ERR_INVALID_APN || errorCode == ERR_CONFIGURATION_ERROR
        if (permanent) return Decision(false, 0, message)
        if (attempt >= MmsLimits.MAX_ATTEMPTS) return Decision(false, 0, "$message Gave up after $attempt attempts.")
        val delay = delaysMillis[(attempt - 1).coerceIn(0, delaysMillis.size - 1)]
        if (expiresAtMillis != null && nowMillis + delay >= expiresAtMillis) {
            return Decision(false, 0, "$message The carrier's retrieval window has expired.")
        }
        return Decision(true, delay, "$message Will retry automatically.")
    }
}
