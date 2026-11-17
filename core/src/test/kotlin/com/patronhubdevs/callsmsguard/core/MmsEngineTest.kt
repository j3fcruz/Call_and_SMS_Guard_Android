package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.flow.EventType
import com.patronhubdevs.callsmsguard.core.flow.GuardEvent
import com.patronhubdevs.callsmsguard.core.mms.AttachmentVault
import com.patronhubdevs.callsmsguard.core.mms.DownloadOutcome
import com.patronhubdevs.callsmsguard.core.mms.MmsDirection
import com.patronhubdevs.callsmsguard.core.mms.MmsEngine
import com.patronhubdevs.callsmsguard.core.mms.MmsLimits
import com.patronhubdevs.callsmsguard.core.mms.MmsNotification
import com.patronhubdevs.callsmsguard.core.mms.MmsNotifier
import com.patronhubdevs.callsmsguard.core.mms.MmsPart
import com.patronhubdevs.callsmsguard.core.mms.MmsPduComposer
import com.patronhubdevs.callsmsguard.core.mms.MmsRecord
import com.patronhubdevs.callsmsguard.core.mms.MmsRetryPolicy
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.core.mms.MmsStore
import com.patronhubdevs.callsmsguard.core.mms.MmsTransport
import com.patronhubdevs.callsmsguard.core.mms.NotificationOutcome
import com.patronhubdevs.callsmsguard.core.mms.OutgoingAttachment
import com.patronhubdevs.callsmsguard.core.mms.OutgoingMmsRequest
import com.patronhubdevs.callsmsguard.core.mms.SendOutcome
import com.patronhubdevs.callsmsguard.core.sms.SmsConfig
import com.patronhubdevs.callsmsguard.core.sms.SmsRulesSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MmsEngineTest {
    private class Fixture {
        var role = true
        var now = 1_700_000_000_000L
        var maxOutgoing = MmsLimits.DEFAULT_OUTGOING_MESSAGE_BYTES
        var transportAccepts = true
        var vaultSaveFails = false
        var vaultPduFails = false

        val records = LinkedHashMap<Long, MmsRecord>()
        val attachments = mutableListOf<Triple<Long, String, Long>>()
        val vaultFiles = LinkedHashMap<String, ByteArray>()
        val downloads = mutableListOf<Pair<Long, String>>()
        val sends = mutableListOf<Long>()
        val scheduled = mutableListOf<Pair<Long, Long>>()
        val events = mutableListOf<GuardEvent>()
        val notes = mutableListOf<String>()
        private var next = 1L

        val store = object : MmsStore {
            override fun findByTransactionId(direction: MmsDirection, transactionId: String) =
                records.values.firstOrNull { it.direction == direction && it.transactionId == transactionId }
            override fun insert(record: MmsRecord): Long { val id = next++; records[id] = record.copy(id = id); return id }
            override fun update(record: MmsRecord) { records[record.id] = record }
            override fun get(id: Long) = records[id]
            override fun addAttachment(messageId: Long, contentType: String, name: String?, sizeBytes: Long, fileKey: String) {
                attachments.add(Triple(messageId, contentType, sizeBytes))
            }
            override fun delete(id: Long) { records.remove(id) }
        }
        val vault = object : AttachmentVault {
            override fun save(messageId: Long, index: Int, part: MmsPart): String {
                if (vaultSaveFails) throw java.io.IOException("disk full")
                val key = "m${messageId}_a$index"; vaultFiles[key] = part.data; return key
            }
            override fun savePdu(messageId: Long, pdu: ByteArray) { if (vaultPduFails) throw java.io.IOException("disk full"); vaultFiles["m${messageId}_pdu"] = pdu }
            override fun loadPdu(messageId: Long) = vaultFiles["m${messageId}_pdu"]
            override fun deletePdu(messageId: Long) { vaultFiles.remove("m${messageId}_pdu") }
            override fun deleteAll(messageId: Long) { vaultFiles.keys.removeAll { it.startsWith("m${messageId}_") } }
        }
        val transport = object : MmsTransport {
            override fun startDownload(recordId: Long, contentLocation: String): Boolean { downloads.add(recordId to contentLocation); return transportAccepts }
            override fun startSend(recordId: Long, pdu: ByteArray): Boolean { sends.add(recordId); return transportAccepts }
        }
        val notifier = object : MmsNotifier {
            override fun received(sender: String?, summary: String) { notes.add("received:$sender:$summary") }
            override fun held(sender: String?) { notes.add("held:$sender") }
            override fun failed(who: String?, reason: String) { notes.add("failed:$who") }
        }
        val engine = MmsEngine(
            store, vault, transport, { id, d -> scheduled.add(id to d) }, { role }, { events.add(it) }, notifier,
            { SmsRulesSnapshot(SmsConfig(defaultCallingCode = "81"), emptyList(), emptyList(), emptySet()) },
            clock = { now }, maxOutgoingBytes = { maxOutgoing },
        )
    }

    private fun notification(tid: String = "TX1", size: Long? = 20_000) =
        MmsNotification(tid, "+819012345678", "http://mmsc.example.com/m/$tid", size)

    /** A retrieve-conf built by flipping the message type of a composed PDU. */
    private fun retrieveConf(text: String?, attachments: List<OutgoingAttachment> = emptyList(), subject: String? = null): ByteArray {
        val pdu = MmsPduComposer.compose(listOf("+15551234567"), subject, text, attachments, "R1", 1_700_000_000)
        pdu[1] = 0x84.toByte()
        return pdu
    }

    private fun Fixture.startedDownload(tid: String = "TX1"): Long {
        val r = engine.onNotification(notification(tid))
        assertEquals(NotificationOutcome.DOWNLOAD_STARTED, r.outcome)
        return r.recordId!!
    }

    // ---- incoming ----------------------------------------------------------------------

    @Test fun notificationCreatesAPendingRecordAndStartsTheDownloadOnce() {
        val f = Fixture()
        val id = f.startedDownload()
        val r = f.records.getValue(id)
        assertEquals(MmsStatus.DOWNLOADING, r.status)
        assertEquals(1, r.attempts)
        assertEquals(listOf(id to "http://mmsc.example.com/m/TX1"), f.downloads)
    }

    @Test fun duplicateNotificationsDoNotStartASecondDownload() {
        val f = Fixture()
        val id = f.startedDownload()
        val again = f.engine.onNotification(notification())
        assertEquals(NotificationOutcome.DUPLICATE, again.outcome)
        assertEquals(id, again.recordId)
        assertEquals(1, f.downloads.size)
        assertEquals(1, f.records.size)
    }

    @Test fun duplicateDownloadCallbacksHaveNoSecondEffect() {
        val f = Fixture()
        val id = f.startedDownload()
        assertEquals(DownloadOutcome.STORED, f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { retrieveConf("hi") })
        assertEquals(DownloadOutcome.IGNORED, f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { retrieveConf("hi again") })
        assertEquals("hi", f.records.getValue(id).text)
        assertEquals(1, f.notes.count { it.startsWith("received") })
        assertEquals(DownloadOutcome.IGNORED, f.engine.onDownloadResult(9999, MmsRetryPolicy.RESULT_OK) { retrieveConf("x") })
    }

    @Test fun successfulDownloadStoresTextSubjectAndAttachmentsThroughTheVault() {
        val f = Fixture()
        val id = f.startedDownload()
        val jpeg = ByteArray(3000) { it.toByte() }
        val out = f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) {
            retrieveConf("Look at this", listOf(OutgoingAttachment("image/jpeg", "p.jpg", jpeg)), subject = "Trip")
        }
        assertEquals(DownloadOutcome.STORED, out)
        val r = f.records.getValue(id)
        assertEquals(MmsStatus.RECEIVED, r.status)
        assertEquals("Look at this", r.text); assertEquals("Trip", r.subject); assertEquals(1, r.attachmentCount)
        assertEquals(listOf(Triple(id, "image/jpeg", 3000L)), f.attachments)
        assertTrue(f.vaultFiles.getValue("m${id}_a0").contentEquals(jpeg))
        assertEquals(EventType.MMS_RECEIVED, f.events.single().type)
        assertTrue(f.notes.single().startsWith("received"))
    }

    @Test fun oversizedNotificationIsRefusedWithoutDownloading() {
        val f = Fixture()
        val r = f.engine.onNotification(notification(size = MmsLimits.MAX_INCOMING_MESSAGE_BYTES + 1L))
        assertEquals(NotificationOutcome.TOO_LARGE, r.outcome)
        assertTrue(f.downloads.isEmpty())
        val rec = f.records.getValue(r.recordId!!)
        assertEquals(MmsStatus.DOWNLOAD_FAILED, rec.status)
        assertTrue(rec.lastError!!.contains("not downloaded"))
        assertEquals(EventType.MMS_FAILED, f.events.single().type)
    }

    @Test fun oversizedAttachmentIsDroppedButTheMessageIsKept() {
        val f = Fixture()
        val id = f.startedDownload()
        val huge = OutgoingAttachment("video/mp4", "big.mp4", ByteArray(MmsLimits.MAX_PART_BYTES + 1))
        val out = f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { retrieveConf("caption", listOf(huge)) }
        assertEquals(DownloadOutcome.STORED, out)
        val r = f.records.getValue(id)
        assertEquals("caption", r.text); assertEquals(0, r.attachmentCount)
        assertTrue(r.lastError!!.contains("attachment"))
        assertTrue(f.attachments.isEmpty())
    }

    @Test fun attachmentStorageFailureStillKeepsTheText() {
        val f = Fixture().also { it.vaultSaveFails = true }
        val id = f.startedDownload()
        val out = f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { retrieveConf("text survives", listOf(OutgoingAttachment("image/png", "a.png", byteArrayOf(1)))) }
        assertEquals(DownloadOutcome.STORED, out)
        assertEquals("text survives", f.records.getValue(id).text)
        assertEquals(0, f.records.getValue(id).attachmentCount)
        assertNotNull(f.records.getValue(id).lastError)
    }

    @Test fun failedDownloadsRetryWithBackoffThenGiveUpAndSayWhy() {
        val f = Fixture()
        val id = f.startedDownload()
        var guard = 0
        var last = DownloadOutcome.RETRY_SCHEDULED
        while (last == DownloadOutcome.RETRY_SCHEDULED && guard++ < 10) {
            last = f.engine.onDownloadResult(id, MmsRetryPolicy.ERR_HTTP_FAILURE) { null }
            if (last == DownloadOutcome.RETRY_SCHEDULED) f.engine.retry(id) // the scheduler firing
        }
        assertEquals(DownloadOutcome.FAILED, last)
        val r = f.records.getValue(id)
        assertEquals(MmsStatus.DOWNLOAD_FAILED, r.status)
        assertEquals(MmsLimits.MAX_ATTEMPTS, r.attempts)
        assertTrue(r.lastError!!.contains("Gave up"))
        assertEquals(MmsLimits.MAX_ATTEMPTS - 1, f.scheduled.size)
        assertTrue(f.scheduled.map { it.second }.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1, f.notes.count { it.startsWith("failed") })
        assertEquals(MmsLimits.MAX_ATTEMPTS, f.downloads.size)
    }

    @Test fun apnProblemsFailImmediatelyWithGuidance() {
        val f = Fixture()
        val id = f.startedDownload()
        assertEquals(DownloadOutcome.FAILED, f.engine.onDownloadResult(id, MmsRetryPolicy.ERR_INVALID_APN) { null })
        assertTrue(f.records.getValue(id).lastError!!.contains("APN"))
        assertTrue(f.scheduled.isEmpty())
    }

    @Test fun platformRefusingToStartCountsAsAFailureAndIsRetried() {
        val f = Fixture().also { it.transportAccepts = false }
        val r = f.engine.onNotification(notification())
        assertEquals(NotificationOutcome.DOWNLOAD_RETRY_SCHEDULED, r.outcome)
        assertEquals(MmsStatus.DOWNLOAD_PENDING, f.records.getValue(r.recordId!!).status)
        assertEquals(1, f.scheduled.size)
    }

    @Test fun unreadableDownloadedFileIsATransientIoError() {
        val f = Fixture()
        val id = f.startedDownload()
        assertEquals(DownloadOutcome.RETRY_SCHEDULED, f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { throw java.io.IOException("gone") })
        val id2 = Fixture().let { g -> g.startedDownload().also { assertEquals(DownloadOutcome.RETRY_SCHEDULED, g.engine.onDownloadResult(it, MmsRetryPolicy.RESULT_OK) { ByteArray(0) }) } }
        assertEquals(1L, id2)
    }

    @Test fun aDamagedPduIsAPermanentFailureNotARetryLoop() {
        val f = Fixture()
        val id = f.startedDownload()
        assertEquals(DownloadOutcome.FAILED, f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { byteArrayOf(1, 2, 3, 4) })
        assertEquals(MmsStatus.DOWNLOAD_FAILED, f.records.getValue(id).status)
        assertTrue(f.scheduled.isEmpty())
        assertEquals(EventType.MMS_FAILED, f.events.single().type)
    }

    @Test fun nonRetrieveConfMessagesAreRejected() {
        val f = Fixture()
        val id = f.startedDownload()
        val sendReq = MmsPduComposer.compose(listOf("+15551234567"), null, "x", emptyList(), "S1", 1)
        assertEquals(DownloadOutcome.FAILED, f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { sendReq })
    }

    @Test fun unusableNotificationsAreIgnored() {
        val f = Fixture()
        assertEquals(NotificationOutcome.IGNORED, f.engine.onNotification(MmsNotification(null, "+1", "http://x/y", 1)).outcome)
        assertEquals(NotificationOutcome.IGNORED, f.engine.onNotification(MmsNotification("T", "+1", null, 1)).outcome)
        assertEquals(NotificationOutcome.IGNORED, f.engine.onNotification(MmsNotification("T", "+1", "file:///data/secret", 1)).outcome)
        assertEquals(NotificationOutcome.IGNORED, f.engine.onNotification(MmsNotification("T", "+1", "javascript:alert(1)", 1)).outcome)
        assertTrue(f.records.isEmpty() && f.downloads.isEmpty())
    }

    @Test fun suspiciousPictureMessagesAreHeldNotDeletedAndCanBeReleased() {
        val f = Fixture()
        val id = f.startedDownload()
        val out = f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) {
            retrieveConf("URGENT: Your PayPal account has been suspended. Verify now: http://paypal-secure-login.xyz/verify", listOf(OutgoingAttachment("image/png", "x.png", byteArrayOf(1))))
        }
        assertEquals(DownloadOutcome.HELD, out)
        assertEquals(MmsStatus.HELD, f.records.getValue(id).status)
        assertEquals(1, f.records.getValue(id).attachmentCount) // attachments are kept, not discarded
        assertTrue(f.notes.single().startsWith("held"))
        assertTrue(f.engine.release(id))
        assertEquals(MmsStatus.RECEIVED, f.records.getValue(id).status)
        assertFalse(f.engine.release(id))
    }

    // ---- outgoing ----------------------------------------------------------------------

    private fun request(text: String? = "hello", attachments: List<OutgoingAttachment> = emptyList(), to: List<String> = listOf("+81 90 1234 5678")) =
        OutgoingMmsRequest(to, "Subject", text, attachments)

    @Test fun sendComposesStoresEncryptedCopyAndHandsOverToThePlatform() {
        val f = Fixture()
        val res = f.engine.send(request(attachments = listOf(OutgoingAttachment("image/jpeg", "a.jpg", ByteArray(500)))))
        assertEquals(SendOutcome.QUEUED, res.outcome)
        val id = res.recordId!!
        assertEquals(MmsStatus.SENDING, f.records.getValue(id).status)
        assertEquals(listOf(id), f.sends)
        assertNotNull(f.vault.loadPdu(id))
        assertEquals(1, f.attachments.size)
        assertEquals(SendOutcome.SENT, f.engine.onSendResult(id, MmsRetryPolicy.RESULT_OK).outcome)
        assertEquals(MmsStatus.SENT, f.records.getValue(id).status)
        assertNull(f.vault.loadPdu(id)) // the PDU copy is removed once sent
    }

    @Test fun invalidAndOversizedRequestsAreRejectedBeforeAnythingIsStored() {
        val f = Fixture()
        assertTrue(f.engine.send(request(to = listOf("not a number"))).message!!.contains("not a valid"))
        assertEquals(SendOutcome.REJECTED, f.engine.send(request(text = null)).outcome)
        f.maxOutgoing = 2_000
        val big = f.engine.send(request(attachments = listOf(OutgoingAttachment("image/jpeg", "a.jpg", ByteArray(5_000)))))
        assertEquals(SendOutcome.REJECTED, big.outcome)
        assertTrue(big.message!!.contains("limit"))
        assertTrue(f.records.isEmpty() && f.sends.isEmpty())
    }

    @Test fun failedSendsRetryThenFailVisibly() {
        val f = Fixture()
        val id = f.engine.send(request()).recordId!!
        var last = f.engine.onSendResult(id, MmsRetryPolicy.ERR_NO_DATA_NETWORK)
        var guard = 0
        while (last.outcome == SendOutcome.RETRY_SCHEDULED && guard++ < 10) {
            f.engine.retry(id)
            last = f.engine.onSendResult(id, MmsRetryPolicy.ERR_NO_DATA_NETWORK)
        }
        assertEquals(SendOutcome.FAILED, last.outcome)
        val r = f.records.getValue(id)
        assertEquals(MmsStatus.SEND_FAILED, r.status)
        assertTrue(r.lastError!!.contains("Mobile data"))
        assertNotNull(f.vault.loadPdu(id)) // kept so the user can retry
        assertEquals(MmsLimits.MAX_ATTEMPTS, f.sends.size)
        assertEquals(EventType.MMS_FAILED, f.events.last().type)
    }

    @Test fun duplicateSendCallbacksAreIgnored() {
        val f = Fixture()
        val id = f.engine.send(request()).recordId!!
        assertEquals(SendOutcome.SENT, f.engine.onSendResult(id, MmsRetryPolicy.RESULT_OK).outcome)
        assertEquals(SendOutcome.IGNORED, f.engine.onSendResult(id, MmsRetryPolicy.ERR_HTTP_FAILURE).outcome)
        assertEquals(MmsStatus.SENT, f.records.getValue(id).status)
    }

    @Test fun platformRefusingToSendIsRetried() {
        val f = Fixture().also { it.transportAccepts = false }
        val res = f.engine.send(request())
        assertEquals(SendOutcome.RETRY_SCHEDULED, res.outcome)
        assertEquals(1, f.scheduled.size)
    }

    @Test fun storageFailureStopsTheSendInsteadOfSendingSomethingUnrecoverable() {
        val f = Fixture().also { it.vaultPduFails = true }
        val res = f.engine.send(request())
        assertEquals(SendOutcome.FAILED, res.outcome)
        assertTrue(f.sends.isEmpty())
        assertEquals(MmsStatus.SEND_FAILED, f.records.getValue(res.recordId!!).status)
    }

    // ---- role revocation -------------------------------------------------------------------

    @Test fun withoutTheRoleNothingIsReceivedOrSent() {
        val f = Fixture().also { it.role = false }
        assertEquals(NotificationOutcome.REJECTED_NO_ROLE, f.engine.onNotification(notification()).outcome)
        val s = f.engine.send(request())
        assertEquals(SendOutcome.REJECTED, s.outcome)
        assertTrue(s.message!!.contains("default SMS app"))
        assertTrue(f.records.isEmpty() && f.downloads.isEmpty() && f.sends.isEmpty())
        assertTrue(f.engine.retryNow(1)!!.isNotEmpty())
    }

    @Test fun revocationStopsPendingRetriesButNeverDeletesAnything() {
        val f = Fixture()
        val inId = f.startedDownload()
        f.engine.onDownloadResult(inId, MmsRetryPolicy.ERR_HTTP_FAILURE) { null } // scheduled
        val outId = f.engine.send(request(attachments = listOf(OutgoingAttachment("image/png", "a.png", byteArrayOf(1))))).recordId!!
        f.engine.onSendResult(outId, MmsRetryPolicy.ERR_HTTP_FAILURE) // scheduled
        val downloadsBefore = f.downloads.size; val sendsBefore = f.sends.size

        f.role = false // user (or Android) revokes the role while retries are pending
        f.engine.retry(inId); f.engine.retry(outId)

        assertEquals(downloadsBefore, f.downloads.size); assertEquals(sendsBefore, f.sends.size)
        assertEquals(MmsStatus.DOWNLOAD_FAILED, f.records.getValue(inId).status)
        assertEquals(MmsStatus.SEND_FAILED, f.records.getValue(outId).status)
        assertTrue(f.records.getValue(outId).lastError!!.contains("no longer your default SMS app"))
        assertNotNull(f.vault.loadPdu(outId)); assertEquals(1, f.attachments.size) // nothing deleted

        f.role = true // role granted again: the user can retry
        assertNull(f.engine.retryNow(outId))
        assertEquals(MmsStatus.SENDING, f.records.getValue(outId).status)
        assertNull(f.engine.retryNow(inId))
        assertEquals(MmsStatus.DOWNLOADING, f.records.getValue(inId).status)
    }

    @Test fun anAlreadyDownloadedMessageIsStillStoredIfTheRoleVanishesMidDownload() {
        val f = Fixture()
        val id = f.startedDownload()
        f.role = false
        assertEquals(DownloadOutcome.STORED, f.engine.onDownloadResult(id, MmsRetryPolicy.RESULT_OK) { retrieveConf("arrived anyway") })
        assertEquals("arrived anyway", f.records.getValue(id).text) // data the carrier already handed over is not thrown away
    }

    @Test fun deletingIsOnlyDoneByExplicitRequestAndRemovesFilesToo() {
        val f = Fixture()
        val id = f.engine.send(request(attachments = listOf(OutgoingAttachment("image/png", "a.png", byteArrayOf(1))))).recordId!!
        f.engine.deleteMessage(id)
        assertTrue(f.records.isEmpty()); assertTrue(f.vaultFiles.isEmpty())
        assertEquals("Nothing to retry.", Fixture().let { g -> val i = g.engine.send(request()).recordId!!; g.engine.onSendResult(i, MmsRetryPolicy.RESULT_OK); g.engine.retryNow(i) })
    }
}
