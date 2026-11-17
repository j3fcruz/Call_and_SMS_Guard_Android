package com.patronhubdevs.callsmsguard.telephony

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.patronhubdevs.callsmsguard.platform.SmsProviderGateway

/** Marks an outgoing message as sent or failed once the radio reports the result. */
class SmsSendStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SENT) return
        val uri = intent.data ?: return
        val type = if (resultCode == Activity.RESULT_OK) Telephony.Sms.MESSAGE_TYPE_SENT else Telephony.Sms.MESSAGE_TYPE_FAILED
        SmsProviderGateway(context.applicationContext).setMessageType(uri, type)
    }

    companion object {
        const val ACTION_SENT = "com.patronhubdevs.callsmsguard.action.SMS_SENT"
    }
}
