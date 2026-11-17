package com.patronhubdevs.callsmsguard.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.patronhubdevs.callsmsguard.core.flow.EventType
import com.patronhubdevs.callsmsguard.core.flow.GuardEvent
import com.patronhubdevs.callsmsguard.core.mms.WapPushParser
import com.patronhubdevs.callsmsguard.platform.GuardGraphHolder

/**
 * WAP_PUSH_DELIVER: required of every default SMS app. With "Experimental MMS" OFF (the default) the
 * notification is only recorded and the user is told honestly that the content was not retrieved. With it
 * ON the notification goes to [com.patronhubdevs.callsmsguard.core.mms.MmsEngine], which downloads the
 * message through SmsManager. That path has not been verified on a real carrier (see docs/MMS.md).
 */
class WapPushReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        // The platform has already stripped the WSP headers: "data" is the bare MMS PDU.
        val data = intent.getByteArrayExtra("data") ?: return
        val notification = WapPushParser.parseMmsPdu(data) ?: return // not an MMS notification (e.g. other WAP push)

        val pending = goAsync()
        Thread({
            try {
                val graph = (context.applicationContext as GuardGraphHolder).graph
                if (graph.settings.get().mmsEnabled) {
                    // Experimental MMS: dedupe, download through the platform, scan, store encrypted.
                    graph.mmsEngine.onNotification(notification)
                    return@Thread
                }
                graph.events.record(
                    GuardEvent(
                        EventType.MMS_NOTICE,
                        "Multimedia message not retrieved",
                        "From ${notification.from ?: "unknown sender"}. This app does not support MMS, so the content was not downloaded.",
                    ),
                )
                graph.notifier.mmsNotice(notification.from)
            } catch (t: Throwable) {
                // Nothing more can be done without local storage.
            } finally {
                pending.finish()
            }
        }, "wap-push").start()
    }
}
