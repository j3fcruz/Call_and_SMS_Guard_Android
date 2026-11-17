package com.patronhubdevs.callsmsguard.telephony

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.patronhubdevs.callsmsguard.platform.GuardGraphHolder

/** Handles "reply with message" from the incoming-call screen. Required for the SMS role. */
class RespondViaMessageService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val uri = intent?.data
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (uri == null || text.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val recipients = uri.schemeSpecificPart.orEmpty().substringBefore('?').split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        Thread({
            try {
                val graph = (applicationContext as GuardGraphHolder).graph
                recipients.forEach { graph.smsSender.send(it, text) }
            } catch (t: Throwable) {
                // Nothing more can be done.
            } finally {
                stopSelf(startId)
            }
        }, "respond-via-message").start()
        return START_NOT_STICKY
    }
}
