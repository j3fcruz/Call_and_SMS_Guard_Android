package com.patronhubdevs.callsmsguard.core.mms

import com.patronhubdevs.callsmsguard.core.flow.EventSink
import com.patronhubdevs.callsmsguard.core.flow.EventType
import com.patronhubdevs.callsmsguard.core.flow.GuardEvent
import com.patronhubdevs.callsmsguard.core.flow.SmsRulesProvider
import com.patronhubdevs.callsmsguard.core.sms.SmsAction
import com.patronhubdevs.callsmsguard.core.sms.SmsEvaluator
import com.patronhubdevs.callsmsguard.core.sms.SmsInput
import com.patronhubdevs.callsmsguard.core.sms.SmsProtectionEngine
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import java.util.concurrent.atomic.AtomicLong

enum class MmsDirection { INCOMING, OUTGOING }

enum class MmsStatus { DOWNLOAD_PENDING, DOWNLOADING, DOWNLOAD_FAILED, RECEIVED, HELD, SENDING, SENT, SEND_FAILED }

data class MmsRecord(
    val id: Long,
    val direction: MmsDirection,
    val status: MmsStatus,
    /** Sender (incoming) or recipients joined by ", " (outgoing). */
    val address: String,
    val subject: String?,
    val text: String,
    val dateMillis: Long,
    val transactionId: String?,
    val contentLocation: String?,
    val expiresAtMillis: Long?,
    val sizeBytes: Long,
    val attempts: Int,
    val lastError: String?,
    val attachmentCount: Int,
)

// ---- Ports implemented by the Android layer (Room, encrypted files, SmsManager, WorkManager) ----

interface MmsStore {
    fun findByTransactionId(direction: MmsDirection, transactionId: String): MmsRecord?
    fun insert(record: MmsRecord): Long
    fun update(record: MmsRecord)
    fun get(id: Long): MmsRecord?
    fun addAttachment(messageId: Long, contentType: String, name: String?, sizeBytes: Long, fileKey: String)
    fun delete(id: Long)
}

/** Encrypted on-device storage for attachment bytes and the outgoing PDU. Methods throw on failure. */
interface AttachmentVault {
    fun save(messageId: Long, index: Int, part: MmsPart): String
    fun savePdu(messageId: Long, pdu: ByteArray)
    fun loadPdu(messageId: Long): ByteArray?
    fun deletePdu(messageId: Long)
    fun deleteAll(messageId: Long)
}

interface MmsTransport {
    /** Asks the platform to download; false when it refuses immediately. The result arrives via onDownloadResult. */
    fun startDownload(recordId: Long, contentLocation: String): Boolean

    /** Asks the platform to send; false when it refuses immediately. The result arrives via onSendResult. */
    fun startSend(recordId: Long, pdu: ByteArray): Boolean
}

fun interface RetryScheduler { fun schedule(recordId: Long, delayMillis: Long) }

fun interface RoleGate { fun isDefaultSmsApp(): Boolean }

interface MmsNotifier {
    fun received(sender: String?, summary: String)
    fun held(sender: String?)
    fun failed(who: String?, reason: String)
}

enum class NotificationOutcome { DUPLICATE, REJECTED_NO_ROLE, IGNORED, TOO_LARGE, DOWNLOAD_STARTED, DOWNLOAD_RETRY_SCHEDULED, DOWNLOAD_FAILED }

data class NotificationResult(val outcome: NotificationOutcome, val recordId: Long?)

enum class DownloadOutcome { IGNORED, STORED, HELD, RETRY_SCHEDULED, FAILED }

enum class SendOutcome { QUEUED, REJECTED, RETRY_SCHEDULED, FAILED, SENT, IGNORED }

data class SendResult(val outcome: SendOutcome, val recordId: Long?, val message: String?)

class OutgoingMmsRequest(
    val recipients: List<String>,
    val subject: String?,
    val text: String?,
    val attachments: List<OutgoingAttachment>,
)

/**
 * Orchestrates MMS receive and send. Principles:
 *  - nothing happens without the default-SMS role (a revoked role stops sending and downloading);
 *  - nothing is ever deleted automatically, including after failures or revocation;
 *  - the same notification or callback delivered twice has no second effect;
 *  - every failure ends in a state the user can see, with an explanation and (where useful) a retry.
 */
class MmsEngine(
    private val store: MmsStore,
    private val vault: AttachmentVault,
    private val transport: MmsTransport,
    private val scheduler: RetryScheduler,
    private val role: RoleGate,
    private val events: EventSink,
    private val notifier: MmsNotifier,
    private val rules: SmsRulesProvider,
    private val evaluator: SmsEvaluator = SmsProtectionEngine(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxOutgoingBytes: () -> Int = { MmsLimits.DEFAULT_OUTGOING_MESSAGE_BYTES },
) {
    private val counter = AtomicLong()

    // ---------------------------------------------------------------- incoming

    fun onNotification(n: MmsNotification): NotificationResult {
        if (!role.isDefaultSmsApp()) return NotificationResult(NotificationOutcome.REJECTED_NO_ROLE, null)
        val tid = n.transactionId
        val location = n.contentLocation
        if (tid.isNullOrBlank() || location.isNullOrBlank() || !(location.startsWith("http://") || location.startsWith("https://"))) {
            record(EventType.ERROR, "Ignored an unusable MMS notification", "It had no transaction id or no http(s) download address.")
            return NotificationResult(NotificationOutcome.IGNORED, null)
        }
        store.findByTransactionId(MmsDirection.INCOMING, tid)?.let { return NotificationResult(NotificationOutcome.DUPLICATE, it.id) }

        val now = clock()
        val size = n.messageSizeBytes ?: 0L
        val base = MmsRecord(
            0, MmsDirection.INCOMING, MmsStatus.DOWNLOAD_PENDING, n.from.orEmpty(), null, "", now, tid, location,
            now + THREE_DAYS_MILLIS, size, 0, null, 0,
        )
        if (size > MmsLimits.MAX_INCOMING_MESSAGE_BYTES) {
            val reason = "The picture message is ${size / 1024} KB, larger than the ${MmsLimits.MAX_INCOMING_MESSAGE_BYTES / 1024} KB this app accepts, so it was not downloaded."
            val id = store.insert(base.copy(status = MmsStatus.DOWNLOAD_FAILED, lastError = reason))
            record(EventType.MMS_FAILED, "Picture message too large", reason)
            runCatching { notifier.failed(n.from, reason) }
            return NotificationResult(NotificationOutcome.TOO_LARGE, id)
        }
        val id = store.insert(base)
        return startDownload(base.copy(id = id))
    }

    private fun startDownload(r: MmsRecord): NotificationResult {
        val updated = r.copy(status = MmsStatus.DOWNLOADING, attempts = r.attempts + 1, lastError = null)
        store.update(updated)
        val started = runCatching { transport.startDownload(r.id, r.contentLocation.orEmpty()) }.getOrDefault(false)
        if (started) return NotificationResult(NotificationOutcome.DOWNLOAD_STARTED, r.id)
        return if (failIncoming(r.id, MmsRetryPolicy.ERR_UNSPECIFIED)) {
            NotificationResult(NotificationOutcome.DOWNLOAD_RETRY_SCHEDULED, r.id)
        } else {
            NotificationResult(NotificationOutcome.DOWNLOAD_FAILED, r.id)
        }
    }

    /** @param readPdu reads the downloaded PDU (the platform wrote it to a file); may throw. */
    fun onDownloadResult(recordId: Long, resultCode: Int, readPdu: () -> ByteArray?): DownloadOutcome {
        val r = store.get(recordId) ?: return DownloadOutcome.IGNORED
        if (r.direction != MmsDirection.INCOMING || r.status != MmsStatus.DOWNLOADING) return DownloadOutcome.IGNORED // late or duplicate callback
        if (resultCode != MmsRetryPolicy.RESULT_OK) return if (failIncoming(recordId, resultCode)) DownloadOutcome.RETRY_SCHEDULED else DownloadOutcome.FAILED

        val bytes = try { readPdu() } catch (e: Exception) { null }
        if (bytes == null || bytes.isEmpty()) {
            return if (failIncoming(recordId, MmsRetryPolicy.ERR_IO_ERROR)) DownloadOutcome.RETRY_SCHEDULED else DownloadOutcome.FAILED
        }
        val message = try {
            MmsPduParser.parse(bytes).also {
                if (it.type != MmsMessageType.RETRIEVE_CONF) throw MmsFormatException("Unexpected message type ${it.type.name}")
            }
        } catch (e: MmsFormatException) {
            // A damaged message will not become valid by retrying.
            val reason = "The picture message was damaged or unsupported (${e.message})."
            store.update(r.copy(status = MmsStatus.DOWNLOAD_FAILED, lastError = reason))
            record(EventType.MMS_FAILED, "Picture message could not be opened", reason)
            runCatching { notifier.failed(r.address, reason) }
            return DownloadOutcome.FAILED
        }

        val sender = message.from ?: r.address
        val scanText = listOfNotNull(message.subject, message.text).joinToString("\n")
        val decision = try {
            evaluator.evaluate(SmsInput(sender, scanText), rules.snapshot(), SenderStats())
        } catch (e: Exception) {
            null // fail safe: deliver rather than hide
        }
        val held = decision?.action == SmsAction.QUARANTINE

        var saved = 0
        var lost = message.skippedParts
        message.attachments.forEachIndexed { i, part ->
            try {
                val key = vault.save(recordId, i, part)
                store.addAttachment(recordId, part.contentType, part.name, part.data.size.toLong(), key)
                saved++
            } catch (e: Exception) {
                lost++
            }
        }
        val note = if (lost > 0) "$lost attachment(s) were too large or could not be saved." else null
        store.update(
            r.copy(
                status = if (held) MmsStatus.HELD else MmsStatus.RECEIVED, address = sender, subject = message.subject,
                text = message.text, dateMillis = clock(), sizeBytes = bytes.size.toLong(), attachmentCount = saved, lastError = note,
            ),
        )
        return if (held) {
            record(EventType.SMS_QUARANTINED, "Picture message quarantined", "$sender: ${decision?.explanation.orEmpty()}")
            runCatching { notifier.held(sender) }
            DownloadOutcome.HELD
        } else {
            record(EventType.MMS_RECEIVED, "Picture message received", "From ${sender.ifEmpty { "unknown sender" }}, $saved attachment(s).")
            runCatching { notifier.received(sender, summary(message.subject, message.text, saved)) }
            DownloadOutcome.STORED
        }
    }

    private fun failIncoming(id: Long, code: Int): Boolean {
        val r = store.get(id) ?: return false
        val d = MmsRetryPolicy.decide(code, r.attempts, clock(), r.expiresAtMillis)
        if (d.retry) {
            store.update(r.copy(status = MmsStatus.DOWNLOAD_PENDING, lastError = d.userMessage))
            scheduler.schedule(id, d.delayMillis)
            return true
        }
        store.update(r.copy(status = MmsStatus.DOWNLOAD_FAILED, lastError = d.userMessage))
        record(EventType.MMS_FAILED, "Picture message could not be downloaded", d.userMessage)
        runCatching { notifier.failed(r.address, d.userMessage) }
        return false
    }

    // ---------------------------------------------------------------- outgoing

    fun send(request: OutgoingMmsRequest): SendResult {
        if (!role.isDefaultSmsApp()) return SendResult(SendOutcome.REJECTED, null, "Set this app as your default SMS app to send picture messages.")
        val now = clock()
        val tid = "T${now}${counter.incrementAndGet()}"
        val pdu = try {
            MmsPduComposer.compose(request.recipients, request.subject, request.text, request.attachments, tid, now / 1000)
        } catch (e: IllegalArgumentException) {
            return SendResult(SendOutcome.REJECTED, null, e.message)
        }
        val limit = maxOutgoingBytes()
        if (pdu.size > limit) {
            return SendResult(SendOutcome.REJECTED, null, "This message is ${pdu.size / 1024} KB but the limit is about ${limit / 1024} KB. Remove or shrink attachments.")
        }
        val record = MmsRecord(
            0, MmsDirection.OUTGOING, MmsStatus.SENDING, request.recipients.joinToString(", "), request.subject?.takeIf { it.isNotEmpty() },
            request.text.orEmpty(), now, tid, null, null, pdu.size.toLong(), 0, null, request.attachments.size,
        )
        val id = store.insert(record)
        try {
            request.attachments.forEachIndexed { i, a ->
                val key = vault.save(id, i, MmsPart(a.contentType, a.name, null, null, a.data))
                store.addAttachment(id, a.contentType, a.name, a.data.size.toLong(), key)
            }
            vault.savePdu(id, pdu)
        } catch (e: Exception) {
            val why = "Could not store the message safely on this device, so it was not sent."
            store.update(store.get(id)?.copy(status = MmsStatus.SEND_FAILED, lastError = why) ?: record.copy(id = id, status = MmsStatus.SEND_FAILED, lastError = why))
            return SendResult(SendOutcome.FAILED, id, why)
        }
        return startSend(id)
    }

    private fun startSend(id: Long): SendResult {
        val r = store.get(id) ?: return SendResult(SendOutcome.IGNORED, id, null)
        store.update(r.copy(status = MmsStatus.SENDING, attempts = r.attempts + 1, lastError = null))
        val pdu = try { vault.loadPdu(id) } catch (e: Exception) { null }
        if (pdu == null) {
            val why = "The stored message could not be read, so it was not sent."
            store.update(r.copy(status = MmsStatus.SEND_FAILED, attempts = r.attempts + 1, lastError = why))
            return SendResult(SendOutcome.FAILED, id, why)
        }
        val started = runCatching { transport.startSend(id, pdu) }.getOrDefault(false)
        if (started) return SendResult(SendOutcome.QUEUED, id, null)
        return failOutgoing(id, MmsRetryPolicy.ERR_UNSPECIFIED)
    }

    fun onSendResult(recordId: Long, resultCode: Int): SendResult {
        val r = store.get(recordId) ?: return SendResult(SendOutcome.IGNORED, recordId, null)
        if (r.direction != MmsDirection.OUTGOING || r.status != MmsStatus.SENDING) return SendResult(SendOutcome.IGNORED, recordId, null) // duplicate callback
        if (resultCode == MmsRetryPolicy.RESULT_OK) {
            store.update(r.copy(status = MmsStatus.SENT, lastError = null))
            runCatching { vault.deletePdu(recordId) }
            return SendResult(SendOutcome.SENT, recordId, null)
        }
        return failOutgoing(recordId, resultCode)
    }

    private fun failOutgoing(id: Long, code: Int): SendResult {
        val r = store.get(id) ?: return SendResult(SendOutcome.IGNORED, id, null)
        val d = MmsRetryPolicy.decide(code, r.attempts, clock(), null)
        if (d.retry) {
            store.update(r.copy(status = MmsStatus.SENDING, lastError = d.userMessage))
            scheduler.schedule(id, d.delayMillis)
            return SendResult(SendOutcome.RETRY_SCHEDULED, id, d.userMessage)
        }
        store.update(r.copy(status = MmsStatus.SEND_FAILED, lastError = d.userMessage))
        record(EventType.MMS_FAILED, "Picture message was not sent", d.userMessage)
        runCatching { notifier.failed(r.address, d.userMessage) }
        return SendResult(SendOutcome.FAILED, id, d.userMessage)
    }

    // ---------------------------------------------------------------- retry, release, delete

    /** Called by the scheduler after a delay. Without the role, nothing is attempted and nothing is deleted. */
    fun retry(recordId: Long) {
        val r = store.get(recordId) ?: return
        val waiting = (r.direction == MmsDirection.INCOMING && r.status == MmsStatus.DOWNLOAD_PENDING) ||
            (r.direction == MmsDirection.OUTGOING && r.status == MmsStatus.SENDING)
        if (!waiting) return
        if (!role.isDefaultSmsApp()) {
            val why = "Stopped because this app is no longer your default SMS app. Make it the default again and tap Retry."
            store.update(r.copy(status = if (r.direction == MmsDirection.INCOMING) MmsStatus.DOWNLOAD_FAILED else MmsStatus.SEND_FAILED, lastError = why))
            return
        }
        if (r.direction == MmsDirection.INCOMING) startDownload(r) else startSend(recordId)
    }

    /** User pressed Retry on a failed message. Resets the attempt counter. */
    fun retryNow(recordId: Long): String? {
        val r = store.get(recordId) ?: return "That message no longer exists."
        if (!role.isDefaultSmsApp()) return "Set this app as your default SMS app first."
        when {
            r.direction == MmsDirection.INCOMING && r.status == MmsStatus.DOWNLOAD_FAILED -> startDownload(r.copy(attempts = 0))
            r.direction == MmsDirection.OUTGOING && r.status == MmsStatus.SEND_FAILED -> {
                store.update(r.copy(attempts = 0))
                startSend(recordId)
            }
            else -> return "Nothing to retry."
        }
        return null
    }

    fun release(recordId: Long): Boolean {
        val r = store.get(recordId) ?: return false
        if (r.status != MmsStatus.HELD) return false
        store.update(r.copy(status = MmsStatus.RECEIVED))
        return true
    }

    /** Only ever called for an explicit user action. */
    fun deleteMessage(recordId: Long) {
        runCatching { vault.deleteAll(recordId) }
        store.delete(recordId)
    }

    private fun record(type: EventType, title: String, details: String?) {
        runCatching { events.record(GuardEvent(type, title, details)) }
    }

    private fun summary(subject: String?, text: String, attachments: Int): String {
        val body = text.ifBlank { subject.orEmpty() }.take(80)
        return if (attachments > 0) "$body [$attachments attachment(s)]".trim() else body
    }

    private companion object {
        const val THREE_DAYS_MILLIS = 3L * 24 * 3600 * 1000
    }
}
