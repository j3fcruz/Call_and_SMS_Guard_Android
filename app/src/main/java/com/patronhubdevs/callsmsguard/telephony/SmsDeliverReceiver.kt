package com.patronhubdevs.callsmsguard.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.patronhubdevs.callsmsguard.platform.GuardGraph
import com.patronhubdevs.callsmsguard.platform.GuardGraphHolder
import com.patronhubdevs.callsmsguard.platform.SmsProviderGateway
import java.util.concurrent.RejectedExecutionException

/**
 * SMS_DELIVER: Android sends this only to the default SMS app, which becomes responsible for
 * storing the message. The invariant here is that a received message is never dropped: if anything
 * fails, the message is written to the inbox unscreened.
 */
class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return

        val first = parts[0]
        val sender = first.displayOriginatingAddress ?: first.originatingAddress
        val body = parts.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val sentAt = first.timestampMillis
        val now = System.currentTimeMillis()

        val pending = goAsync()
        val graph: GuardGraph? = try {
            (context.applicationContext as GuardGraphHolder).graph
        } catch (t: Throwable) {
            null
        }

        val work = Runnable {
            try {
                if (graph != null) {
                    graph.incomingSms.handle(sender, body, now, sentAt)
                } else {
                    SmsProviderGateway(context.applicationContext).insert(sender, body, now, sentAt)
                }
            } catch (t: Throwable) {
                runCatching { SmsProviderGateway(context.applicationContext).insert(sender, body, now, sentAt) }
            } finally {
                pending.finish()
            }
        }
        val executor = graph?.serviceExecutor
        if (executor == null) {
            Thread(work, "sms-deliver").start()
        } else {
            try {
                executor.execute(work)
            } catch (e: RejectedExecutionException) {
                Thread(work, "sms-deliver").start()
            }
        }
    }
}
