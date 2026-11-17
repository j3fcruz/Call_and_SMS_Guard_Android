package com.patronhubdevs.callsmsguard.platform

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import com.patronhubdevs.callsmsguard.telephony.SmsSendStatusReceiver

sealed interface SendResult {
    data object Queued : SendResult
    data class Failed(val reason: String) : SendResult
}

/** Sends text SMS through the platform. Requires the SMS role; fails with a clear reason otherwise. */
class SmsSender(private val context: Context, private val provider: SmsProviderGateway, private val roles: RoleController) {

    fun send(address: String, body: String): SendResult {
        val to = address.trim()
        if (to.isEmpty()) return SendResult.Failed("Enter a recipient.")
        if (body.isBlank()) return SendResult.Failed("Enter a message.")
        if (roles.state(com.patronhubdevs.callsmsguard.core.role.Capability.SMS) != com.patronhubdevs.callsmsguard.core.role.RoleState.HELD) {
            return SendResult.Failed("Set this app as your default SMS app to send messages.")
        }
        val manager = smsManager() ?: return SendResult.Failed("This device cannot send SMS.")
        val uri = provider.insertOutgoing(to, body, System.currentTimeMillis())
        return try {
            val parts = manager.divideMessage(body)
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            parts.indices.forEach { i ->
                val intent = Intent(context, SmsSendStatusReceiver::class.java).setAction(SmsSendStatusReceiver.ACTION_SENT)
                if (uri != null) intent.data = uri
                sentIntents.add(PendingIntent.getBroadcast(context, (uri?.hashCode() ?: 0) + i, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            if (parts.size > 1) {
                manager.sendMultipartTextMessage(to, null, parts, sentIntents, null)
            } else {
                manager.sendTextMessage(to, null, body, sentIntents[0], null)
            }
            SendResult.Queued
        } catch (e: IllegalArgumentException) {
            uri?.let { provider.setMessageType(it, Telephony.Sms.MESSAGE_TYPE_FAILED) }
            SendResult.Failed("That recipient is not a valid number.")
        } catch (e: SecurityException) {
            uri?.let { provider.setMessageType(it, Telephony.Sms.MESSAGE_TYPE_FAILED) }
            SendResult.Failed("Android refused to send. Make sure this app is the default SMS app.")
        } catch (e: Exception) {
            uri?.let { provider.setMessageType(it, Telephony.Sms.MESSAGE_TYPE_FAILED) }
            SendResult.Failed("Sending failed.")
        }
    }

    private fun smsManager(): SmsManager? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
    } catch (e: Exception) {
        null
    }
}
