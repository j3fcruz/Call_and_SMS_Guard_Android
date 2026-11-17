package com.patronhubdevs.callsmsguard.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.patronhubdevs.callsmsguard.platform.GuardGraphHolder
import com.patronhubdevs.callsmsguard.platform.MmsTransportAndroid

/** Result of SmsManager.downloadMultimediaMessage. Not exported; reached only through our own PendingIntent. */
class MmsDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getLongExtra(MmsTransportAndroid.EXTRA_ID, -1L)
        if (id < 0) return
        val code = resultCode
        val pending = goAsync()
        Thread({
            try {
                val graph = (context.applicationContext as GuardGraphHolder).graph
                graph.mmsEngine.onDownloadResult(id, code) { graph.mmsTransport.readDownloaded(id) }
                graph.mmsTransport.cleanup(id)
            } catch (t: Throwable) {
                // Without local storage nothing more can be done; the platform keeps no copy we rely on.
            } finally {
                pending.finish()
            }
        }, "mms-download").start()
    }

    companion object { const val ACTION = "com.patronhubdevs.callsmsguard.action.MMS_DOWNLOADED" }
}

/** Result of SmsManager.sendMultimediaMessage. */
class MmsSendReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getLongExtra(MmsTransportAndroid.EXTRA_ID, -1L)
        if (id < 0) return
        val code = resultCode
        val pending = goAsync()
        Thread({
            try {
                val graph = (context.applicationContext as GuardGraphHolder).graph
                graph.mmsEngine.onSendResult(id, code)
                graph.mmsTransport.cleanup(id)
            } catch (t: Throwable) {
                // nothing more can be done
            } finally {
                pending.finish()
            }
        }, "mms-send").start()
    }

    companion object { const val ACTION = "com.patronhubdevs.callsmsguard.action.MMS_SENT" }
}
