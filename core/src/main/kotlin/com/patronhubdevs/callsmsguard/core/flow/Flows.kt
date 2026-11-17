package com.patronhubdevs.callsmsguard.core.flow

import com.patronhubdevs.callsmsguard.core.backup.FindingsFormatter
import com.patronhubdevs.callsmsguard.core.backup.QuarantinedMessage
import com.patronhubdevs.callsmsguard.core.call.CallAction
import com.patronhubdevs.callsmsguard.core.call.CallDataSource
import com.patronhubdevs.callsmsguard.core.call.CallDecision
import com.patronhubdevs.callsmsguard.core.call.CallReason
import com.patronhubdevs.callsmsguard.core.call.CallScreeningProcessor
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.role.RoleGateway
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.role.RoleTransition
import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer
import com.patronhubdevs.callsmsguard.core.sms.SmsAction
import com.patronhubdevs.callsmsguard.core.sms.SmsDecision
import com.patronhubdevs.callsmsguard.core.sms.SmsEvaluator
import com.patronhubdevs.callsmsguard.core.sms.SmsInput
import com.patronhubdevs.callsmsguard.core.sms.SmsProtectionEngine
import com.patronhubdevs.callsmsguard.core.sms.SmsReason
import com.patronhubdevs.callsmsguard.core.sms.SmsRulesSnapshot
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import com.patronhubdevs.callsmsguard.core.threat.Verdict

enum class EventType {
    CALL_BLOCKED,
    CALL_SILENCED,
    CALL_FAIL_OPEN,
    SMS_QUARANTINED,
    SMS_FLAGGED,
    SMS_RELEASED,
    MMS_NOTICE,
    MMS_RECEIVED,
    MMS_FAILED,
    ROLE_GRANTED,
    ROLE_REVOKED,
    BACKUP_CREATED,
    BACKUP_RESTORED,
    ERROR,
}

data class GuardEvent(val type: EventType, val title: String, val details: String? = null)

/** Ports implemented by the Android layer (Room, ContentResolver, NotificationManager...). */
fun interface EventSink { fun record(event: GuardEvent) }

fun interface CallLogWriter { fun record(record: CallRecord) }

fun interface SmsRulesProvider { fun snapshot(): SmsRulesSnapshot }

interface SenderStatsStore {
    fun stats(senderKey: String): SenderStats
    fun record(senderKey: String, quarantined: Boolean)
}

fun interface QuarantineSink { fun save(message: QuarantinedMessage): Long }

/** Writes a delivered message into the system inbox. Returns false when the write failed. */
fun interface SmsInboxWriter { fun insert(sender: String?, body: String, receivedAtMillis: Long, sentAtMillis: Long): Boolean }

interface SmsNotifier {
    fun newMessage(sender: String?, body: String)
    fun quarantined(sender: String?)
}

fun interface ContactLookup { fun isInAddressBook(rawNumber: String?): Boolean }

data class CallRecord(
    val canonicalNumber: String,
    val timeMillis: Long,
    val action: CallAction,
    val reason: CallReason,
    val explanation: String,
)

/** Decides first (so the caller can answer Android immediately), records afterwards. */
class CallFlow(
    private val processor: CallScreeningProcessor,
    private val log: CallLogWriter,
    private val events: EventSink,
) {
    fun decide(rawNumber: String?, hidden: Boolean, nowMillis: Long, source: CallDataSource): CallDecision =
        processor.decide(rawNumber, hidden, nowMillis, source)

    /** Best-effort bookkeeping; never throws. */
    fun record(decision: CallDecision, nowMillis: Long) {
        runCatching { log.record(CallRecord(decision.canonicalNumber, nowMillis, decision.action, decision.reason, decision.explanation)) }
        val who = decision.canonicalNumber.ifEmpty { "withheld number" }
        val event = when {
            decision.reason == CallReason.FAIL_OPEN -> GuardEvent(EventType.CALL_FAIL_OPEN, "Call allowed without screening", decision.explanation)
            decision.action == CallAction.REJECT -> GuardEvent(EventType.CALL_BLOCKED, "Call rejected", "$who: ${decision.explanation}")
            decision.action == CallAction.SILENCE -> GuardEvent(EventType.CALL_SILENCED, "Call silenced", "$who: ${decision.explanation}")
            else -> null
        }
        if (event != null) runCatching { events.record(event) }
    }
}

data class HandledSms(
    val action: SmsAction,
    val storedInInbox: Boolean,
    val quarantineId: Long?,
    val decision: SmsDecision?,
)

/**
 * Orchestrates one incoming SMS. Guiding rule: **a message is never lost and never deleted**.
 *  - evaluation failure            -> deliver to inbox
 *  - quarantine store failure      -> deliver to inbox
 *  - inbox write failure           -> keep it in quarantine so it is still recoverable
 * Notifications and statistics are best-effort and cannot affect delivery.
 */
class IncomingSmsHandler(
    private val rules: SmsRulesProvider,
    private val stats: SenderStatsStore,
    private val quarantine: QuarantineSink,
    private val inbox: SmsInboxWriter,
    private val events: EventSink,
    private val notifier: SmsNotifier,
    private val contacts: ContactLookup,
    private val evaluator: SmsEvaluator = SmsProtectionEngine(),
) {
    fun handle(sender: String?, body: String, receivedAtMillis: Long, sentAtMillis: Long = receivedAtMillis): HandledSms {
        val snapshot = try {
            rules.snapshot()
        } catch (e: Exception) {
            return failSafe(sender, body, receivedAtMillis, sentAtMillis, "rules unavailable: ${e.javaClass.simpleName}")
        }
        val key = AddressNormalizer.canonicalize(sender, snapshot.config.defaultCallingCode).key
        val inBook = snapshot.config.trustAddressBook && runCatching { contacts.isInAddressBook(sender) }.getOrDefault(false)
        val history = if (key.isEmpty()) SenderStats() else runCatching { stats.stats(key) }.getOrDefault(SenderStats())

        val decision = try {
            evaluator.evaluate(SmsInput(sender, body, inBook), snapshot, history)
        } catch (e: Exception) {
            return failSafe(sender, body, receivedAtMillis, sentAtMillis, "evaluation failed: ${e.javaClass.simpleName}")
        }

        return when (decision.action) {
            SmsAction.QUARANTINE -> quarantineMessage(sender, body, receivedAtMillis, decision)
                ?: deliver(sender, body, receivedAtMillis, sentAtMillis, decision, key)
            SmsAction.INBOX -> deliver(sender, body, receivedAtMillis, sentAtMillis, decision, key)
        }
    }

    private fun quarantineMessage(sender: String?, body: String, at: Long, decision: SmsDecision): HandledSms? {
        val id = try {
            quarantine.save(toRecord(sender, body, at, decision))
        } catch (e: Exception) {
            runCatching { events.record(GuardEvent(EventType.ERROR, "Quarantine unavailable; message delivered normally", e.javaClass.simpleName)) }
            return null
        }
        runCatching { if (decision.senderKey.isNotEmpty()) stats.record(decision.senderKey, quarantined = true) }
        runCatching {
            events.record(GuardEvent(EventType.SMS_QUARANTINED, "Message quarantined", "${sender ?: "Unknown sender"}: ${decision.explanation}"))
        }
        runCatching { notifier.quarantined(sender) }
        return HandledSms(SmsAction.QUARANTINE, storedInInbox = false, quarantineId = id, decision = decision)
    }

    private fun deliver(sender: String?, body: String, at: Long, sentAt: Long, decision: SmsDecision, key: String): HandledSms {
        val stored = runCatching { inbox.insert(sender, body, at, sentAt) }.getOrDefault(false)
        if (!stored) {
            // Last resort: keep the message recoverable instead of losing it.
            val held = runCatching { quarantine.save(toRecord(sender, body, at, decision.copy(reason = SmsReason.ENGINE_ERROR))) }.getOrNull()
            runCatching { events.record(GuardEvent(EventType.ERROR, "Inbox write failed", if (held != null) "The message was held in quarantine so it is not lost." else "The message could not be stored.")) }
            return HandledSms(SmsAction.INBOX, storedInInbox = false, quarantineId = held, decision = decision)
        }
        runCatching { if (key.isNotEmpty()) stats.record(key, quarantined = false) }
        if (decision.warning != null) {
            runCatching { events.record(GuardEvent(EventType.SMS_FLAGGED, "Allowed sender sent suspicious content", "${sender ?: "Unknown sender"}: ${decision.warning}")) }
        }
        runCatching { notifier.newMessage(sender, body) }
        return HandledSms(SmsAction.INBOX, storedInInbox = true, quarantineId = null, decision = decision)
    }

    private fun failSafe(sender: String?, body: String, at: Long, sentAt: Long, why: String): HandledSms {
        runCatching { events.record(GuardEvent(EventType.ERROR, "Message delivered without screening", why)) }
        val synthetic = SmsDecision(SmsAction.INBOX, SmsReason.ENGINE_ERROR, Verdict.CLEAN, 0, "Screening failed ($why); delivered normally.", emptyList(), null, "")
        return deliver(sender, body, at, sentAt, synthetic, "")
    }

    private fun toRecord(sender: String?, body: String, at: Long, d: SmsDecision) = QuarantinedMessage(
        id = 0,
        sender = sender.orEmpty(),
        senderKey = d.senderKey,
        body = body,
        receivedAtMillis = at,
        verdict = d.verdict,
        score = d.score,
        reason = d.reason,
        explanation = d.explanation,
        findingsText = FindingsFormatter.format(d.findings),
    )
}

data class RoleWatchResult(val callState: RoleState, val smsState: RoleState, val events: List<GuardEvent>)

/** Detects role grants/revocations by comparing the last recorded state with the current one. */
object RoleWatch {
    fun observe(gateway: RoleGateway, lastCall: Int, lastSms: Int): RoleWatchResult {
        val call = gateway.state(Capability.CALL_SCREENING)
        val sms = gateway.state(Capability.SMS)
        val events = mutableListOf<GuardEvent>()
        fun check(last: Int, now: RoleState, name: String) {
            val previous = RoleState.entries.getOrNull(last)
            when (ProtectionStatusEvaluator.transition(previous, now)) {
                RoleTransition.REVOKED -> events.add(
                    GuardEvent(EventType.ROLE_REVOKED, "$name protection stopped", "Android no longer lists this app for the $name role, so $name protection is inactive until it is set again."),
                )
                RoleTransition.GRANTED -> events.add(GuardEvent(EventType.ROLE_GRANTED, "$name protection enabled", "This app now holds the $name role."))
                RoleTransition.NONE -> Unit
            }
        }
        check(lastCall, call, "Call")
        check(lastSms, sms, "SMS")
        return RoleWatchResult(call, sms, events)
    }
}
