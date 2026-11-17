package com.patronhubdevs.callsmsguard.telephony

import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import com.patronhubdevs.callsmsguard.core.call.CallAction
import com.patronhubdevs.callsmsguard.core.call.CallDecision
import com.patronhubdevs.callsmsguard.platform.GuardGraph
import com.patronhubdevs.callsmsguard.platform.GuardGraphHolder
import java.util.concurrent.RejectedExecutionException

/**
 * Screens incoming calls. Android gives a screening service about five seconds to answer, so:
 *  - the decision runs off the main thread and is bounded by CallScreeningProcessor's deadline
 *    (3 s), after which the call is allowed (fail-open);
 *  - nothing here touches the network, and the app does not even hold the INTERNET permission;
 *  - logging happens after the response has been delivered;
 *  - whatever goes wrong, a response is always sent.
 */
class GuardCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val graph: GuardGraph? = try {
            (applicationContext as GuardGraphHolder).graph
        } catch (t: Throwable) {
            null
        }
        if (graph == null || callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondSafely(callDetails, allow())
            return
        }

        val handle = callDetails.handle
        val number = handle?.schemeSpecificPart
        val hidden = handle == null || callDetails.handlePresentation != TelecomManager.PRESENTATION_ALLOWED
        val now = System.currentTimeMillis()

        val work = Runnable {
            var decision: CallDecision? = null
            var response = allow()
            try {
                decision = graph.callFlow.decide(number, hidden, now, graph.callDataSource)
                response = responseFor(decision.action)
            } catch (t: Throwable) {
                // Any failure means: let the call through.
            }
            respondSafely(callDetails, response)
            decision?.let { graph.callFlow.record(it, now) }
        }
        try {
            graph.serviceExecutor.execute(work)
        } catch (e: RejectedExecutionException) {
            respondSafely(callDetails, allow())
        }
    }

    private fun respondSafely(details: Call.Details, response: CallResponse) {
        try {
            respondToCall(details, response)
        } catch (t: Throwable) {
            // The call may already have ended; nothing else to do.
        }
    }

    private fun allow(): CallResponse = CallResponse.Builder().setDisallowCall(false).build()

    private fun responseFor(action: CallAction): CallResponse = when (action) {
        CallAction.ALLOW -> allow()
        // Rings silently; the call stays visible in the system call log.
        CallAction.SILENCE -> CallResponse.Builder().setDisallowCall(false).setSilenceCall(true).build()
        // Rejected, but still recorded in the call log and missed-call notification so nothing is hidden.
        CallAction.REJECT -> CallResponse.Builder()
            .setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(false).build()
    }
}
