package com.patronhubdevs.callsmsguard.core.mms

import java.io.ByteArrayOutputStream

class OutgoingAttachment(val contentType: String, val name: String, val data: ByteArray)

/**
 * Builds an m-send-req PDU for SmsManager.sendMultimediaMessage. Layout: standard headers, a
 * multipart/mixed body with one text part and one part per attachment. No SMIL part is written, which
 * carriers generally accept but which has NOT been verified against any real carrier (see docs/MMS.md).
 */
object MmsPduComposer {
    private val TYPE = Regex("^[a-z0-9][a-z0-9.+-]{0,60}/[a-z0-9][a-z0-9.+-]{0,60}$")
    private val TID = Regex("^[A-Za-z0-9]{1,40}$")

    /** @throws IllegalArgumentException with a user-presentable message when the request is invalid. */
    fun compose(
        to: List<String>,
        subject: String?,
        text: String?,
        attachments: List<OutgoingAttachment>,
        transactionId: String,
        dateSeconds: Long,
    ): ByteArray {
        require(TID.matches(transactionId)) { "Invalid transaction id" }
        require(to.isNotEmpty()) { "Add at least one recipient." }
        require(to.size <= MmsLimits.MAX_RECIPIENTS) { "Too many recipients (limit ${MmsLimits.MAX_RECIPIENTS})." }
        val recipients = to.map { MmsAddresses.sanitizeRecipient(it) ?: throw IllegalArgumentException("\"$it\" is not a valid phone number or e-mail address.") }
        require((subject?.length ?: 0) <= MmsLimits.MAX_SUBJECT_CHARS) { "Subject is too long." }
        val body = text?.takeIf { it.isNotBlank() }
        require((body?.length ?: 0) <= MmsLimits.MAX_TEXT_CHARS) { "Message text is too long." }
        require(body != null || attachments.isNotEmpty()) { "Add a message or an attachment." }
        require(attachments.size + (if (body != null) 1 else 0) <= MmsLimits.MAX_PARTS) { "Too many attachments." }
        attachments.forEach { require(TYPE.matches(it.contentType)) { "Unsupported attachment type: ${it.contentType}" } }

        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x80)                                   // X-Mms-Message-Type: m-send-req
        out.write(0x98); writeText(out, transactionId)                     // Transaction-Id
        out.write(0x8D); out.write(0x92)                                   // MMS-Version 1.2
        out.write(0x85); writeLongInt(out, dateSeconds)                    // Date
        out.write(0x89); out.write(0x01); out.write(0x81)                  // From: insert-address (filled by the platform)
        recipients.forEach { out.write(0x97); writeText(out, if ('@' in it) it else "$it/TYPE=PLMN") }
        subject?.takeIf { it.isNotEmpty() }?.let {
            val enc = byteArrayOf(0xEA.toByte()) + it.toByteArray(Charsets.UTF_8) + byteArrayOf(0)  // charset UTF-8 + NUL
            out.write(0x96); writeValueLength(out, enc.size); out.write(enc)
        }
        out.write(0x8A); out.write(0x80)                                   // Message-Class: personal
        out.write(0x8F); out.write(0x81)                                   // Priority: normal
        out.write(0x86); out.write(0x81)                                   // Delivery-Report: no
        out.write(0x90); out.write(0x81)                                   // Read-Report: no
        out.write(0x84); out.write(0xA3)                                   // Content-Type: multipart/mixed

        val entries = ArrayList<ByteArray>()
        if (body != null) {
            val h = ByteArrayOutputStream()
            h.write(byteArrayOf(0x03, 0x83.toByte(), 0x81.toByte(), 0xEA.toByte()))          // text/plain; charset=utf-8
            h.write(0x8E); writeText(h, "text_0.txt")
            h.write(0xC0); h.write(0x22); writeText(h, "<text_0>")
            entries.add(entry(h.toByteArray(), body.toByteArray(Charsets.UTF_8)))
        }
        attachments.forEachIndexed { i, a ->
            val h = ByteArrayOutputStream()
            val code = MmsContentTypes.codeOf(a.contentType)
            if (code != null) h.write(0x80 or code) else writeText(h, a.contentType)
            h.write(0x8E); writeText(h, safeName(a.name, i))
            h.write(0xC0); h.write(0x22); writeText(h, "<a$i>")
            entries.add(entry(h.toByteArray(), a.data))
        }
        writeUintvar(out, entries.size)
        entries.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun entry(headers: ByteArray, data: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        writeUintvar(o, headers.size); writeUintvar(o, data.size)
        o.write(headers); o.write(data)
        return o.toByteArray()
    }

    private fun safeName(raw: String, index: Int): String {
        val n = raw.substringAfterLast('/').substringAfterLast('\\').filter { !it.isISOControl() && it != '"' }.take(60).trim()
        return n.ifEmpty { "attachment_$index" }
    }

    private fun writeText(o: ByteArrayOutputStream, s: String) { o.write(s.toByteArray(Charsets.UTF_8)); o.write(0) }

    private fun writeLongInt(o: ByteArrayOutputStream, v: Long) {
        var n = 1
        while (n < 8 && (v ushr (8 * n)) != 0L) n++
        o.write(n)
        for (i in n - 1 downTo 0) o.write(((v ushr (8 * i)) and 0xFF).toInt())
    }

    private fun writeValueLength(o: ByteArrayOutputStream, len: Int) {
        if (len < 31) o.write(len) else { o.write(31); writeUintvar(o, len) }
    }

    private fun writeUintvar(o: ByteArrayOutputStream, value: Int) {
        var v = value
        val tmp = ArrayList<Int>()
        tmp.add(v and 0x7F); v = v ushr 7
        while (v > 0) { tmp.add((v and 0x7F) or 0x80); v = v ushr 7 }
        for (i in tmp.indices.reversed()) o.write(tmp[i])
    }
}
