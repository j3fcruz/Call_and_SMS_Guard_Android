package com.patronhubdevs.callsmsguard.platform

import com.patronhubdevs.callsmsguard.core.call.CallDataSource
import com.patronhubdevs.callsmsguard.core.flow.CallFlow
import com.patronhubdevs.callsmsguard.core.flow.EventSink
import com.patronhubdevs.callsmsguard.core.flow.IncomingSmsHandler
import com.patronhubdevs.callsmsguard.core.mms.MmsEngine
import java.util.concurrent.ExecutorService

/**
 * What the telephony components (call screening service, SMS receivers) need. Kept as an interface
 * so those components depend only on core logic and framework classes, never on Room or Compose.
 */
interface GuardGraph {
    val callFlow: CallFlow
    val callDataSource: CallDataSource
    val incomingSms: IncomingSmsHandler
    val events: EventSink
    val notifier: GuardNotifier
    val smsSender: SmsSender
    val smsProvider: SmsProviderGateway
    val settings: SettingsStore
    val mmsEngine: MmsEngine
    val mmsTransport: MmsTransportAndroid

    /** Background threads for work that must not run on the main thread. */
    val serviceExecutor: ExecutorService
}

/** Implemented by the Application. The getter may throw if local storage cannot be opened. */
interface GuardGraphHolder {
    val graph: GuardGraph
}
