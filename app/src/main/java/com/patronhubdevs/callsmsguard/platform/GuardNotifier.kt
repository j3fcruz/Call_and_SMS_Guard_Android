package com.patronhubdevs.callsmsguard.platform

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.patronhubdevs.callsmsguard.MainActivity
import com.patronhubdevs.callsmsguard.R
import com.patronhubdevs.callsmsguard.core.flow.SmsNotifier
import com.patronhubdevs.callsmsguard.core.mms.MmsNotifier

/**
 * Notifications are the only way a default SMS app can tell the user a message arrived. Message
 * text is hidden by default and never shown on the lock screen (VISIBILITY_PRIVATE with a public
 * placeholder). Everything here is best-effort: a missing permission just means no notification.
 */
class GuardNotifier(private val context: Context, private val settings: SettingsStore) : SmsNotifier, MmsNotifier {
    private val manager: NotificationManager? = context.getSystemService(NotificationManager::class.java)

    init {
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, context.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH),
        )
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL_QUARANTINE, context.getString(R.string.channel_quarantine), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun newMessage(sender: String?, body: String) {
        val hide = settings.get().hideNotificationContent
        val text = if (hide) context.getString(R.string.notif_new_message) else body.take(200)
        post(CHANNEL_MESSAGES, sender?.hashCode() ?: 0, sender ?: "Unknown sender", text)
    }

    override fun quarantined(sender: String?) {
        post(CHANNEL_QUARANTINE, QUARANTINE_ID, "Message quarantined", "A message from ${sender ?: "an unknown sender"} was held for your review.")
    }

    override fun received(sender: String?, summary: String) {
        val hide = settings.get().hideNotificationContent
        post(CHANNEL_MESSAGES, sender?.hashCode() ?: 0, sender ?: "Unknown sender", if (hide) "New picture message" else summary)
    }

    override fun held(sender: String?) {
        post(CHANNEL_QUARANTINE, QUARANTINE_ID, "Picture message quarantined", "A picture message from ${sender ?: "an unknown sender"} was held for your review.")
    }

    override fun failed(who: String?, reason: String) {
        post(CHANNEL_QUARANTINE, MMS_FAIL_ID, "Picture message problem", reason)
    }

    fun mmsNotice(sender: String?) {
        post(CHANNEL_MESSAGES, MMS_ID, "Multimedia message not received",
            "${sender ?: "Someone"} sent a picture or multimedia message. This app cannot download MMS yet.")
    }

    private fun post(channel: String, id: Int, title: String, text: String) {
        val nm = manager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(context.getString(R.string.notif_new_message))
            .build()
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(id, notification)
        } catch (e: Exception) {
            // best effort
        }
    }

    companion object {
        const val CHANNEL_MESSAGES = "messages"
        const val CHANNEL_QUARANTINE = "quarantine"
        private const val QUARANTINE_ID = 0x51
        private const val MMS_ID = 0x4D
        private const val MMS_FAIL_ID = 0x4E
    }
}
