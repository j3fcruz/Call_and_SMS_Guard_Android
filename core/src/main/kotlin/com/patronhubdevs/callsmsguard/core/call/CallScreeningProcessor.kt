package com.patronhubdevs.callsmsguard.core.call

import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Supplies the data a screening decision needs. Implementations must never touch the network. */
interface CallDataSource {
    /** Rules, config and trusted contacts. */
    fun loadRules(): CallRulesSnapshot

    /** Per-call lookups. [canonical] is empty for withheld numbers. */
    fun lookup(canonical: String, rawNumber: String?): CallLookup
}

data class CallLookup(
    val inAddressBook: Boolean,
    val platformEmergency: Boolean,
    val recentCallTimesMillis: List<Long>,
)

/**
 * Runs the screening decision on [executor] and guarantees an answer within [deadlineMillis].
 * If loading or evaluating fails or is too slow, the call is **allowed** (fail-open): a screening
 * app must never cost the user a legitimate call. The Android five-second limit is respected by
 * keeping [deadlineMillis] well below it.
 */
class CallScreeningProcessor(
    private val engine: CallScreeningEngine = CallScreeningEngine(),
    private val executor: ExecutorService,
    private val deadlineMillis: Long = DEFAULT_DEADLINE_MILLIS,
) {
    fun decide(
        rawNumber: String?,
        numberHidden: Boolean,
        nowMillis: Long,
        source: CallDataSource,
    ): CallDecision {
        val future = executor.submit<CallDecision> {
            val snapshot = source.loadRules()
            val address = AddressNormalizer.canonicalize(rawNumber, snapshot.config.defaultCallingCode)
            val canonical = if (address.key.isNotEmpty() && address.number != null) address.key else ""
            val lookup = source.lookup(canonical, rawNumber)
            engine.decide(
                CallInput(
                    rawNumber = rawNumber,
                    numberHidden = numberHidden,
                    inAddressBook = lookup.inAddressBook,
                    platformEmergency = lookup.platformEmergency,
                    recentCallTimesMillis = lookup.recentCallTimesMillis,
                    nowMillis = nowMillis,
                ),
                snapshot,
            )
        }
        return try {
            future.get(deadlineMillis, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            failOpen("Screening exceeded ${deadlineMillis} ms; the call was allowed.")
        } catch (e: Exception) {
            failOpen("Screening failed (${e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName}); the call was allowed.")
        }
    }

    private fun failOpen(text: String) =
        CallDecision(CallAction.ALLOW, CallReason.FAIL_OPEN, CallerCategory.UNKNOWN, text, "")

    companion object {
        /** Android gives screening services about five seconds; stay far below that. */
        const val DEFAULT_DEADLINE_MILLIS = 3_000L
    }
}
