package com.patronhubdevs.callsmsguard.core.mms

/** Fields of an MMS notification (m-notification-ind) delivered via WAP push. */
data class MmsNotification(
    val transactionId: String?,
    val from: String?,
    val contentLocation: String?,
    val messageSizeBytes: Long?,
)

/**
 * Minimal WAP push / MMS notification parser. It extracts only what the app needs to tell the user
 * that a multimedia message arrived and who sent it. It does NOT download or decode MMS content.
 */
object WapPushParser {
    private const val MMS_CONTENT_TYPE = "application/vnd.wap.mms-message"
    private const val WELL_KNOWN_MMS: Int = 0x3E

    /**
     * Parses the `data` extra of an Android WAP_PUSH_DELIVER intent. For MMS the platform has
     * already stripped the WSP headers, so this is the bare MMS PDU. Null if not a notification.
     */
    fun parseMmsPdu(mmsPdu: ByteArray): MmsNotification? = try {
        parseMmsBody(mmsPdu, 0)
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    /** Parses a complete WSP push PDU (transaction id, type, headers, MMS body). Null if not MMS. */
    fun parse(pdu: ByteArray): MmsNotification? {
        try {
            if (pdu.size < 4) return null
            var pos = 1 // byte 0 is the WSP transaction id
            val type = pdu[pos++].toInt() and 0xFF
            if (type != 0x06 && type != 0x07) return null // Push / ConfirmedPush
            val (headersLength, afterLength) = readUintvar(pdu, pos) ?: return null
            pos = afterLength
            val headersEnd = pos + headersLength
            if (headersEnd > pdu.size) return null
            if (!isMmsContentType(pdu, pos, headersEnd)) return null
            return parseMmsBody(pdu, headersEnd)
        } catch (e: IndexOutOfBoundsException) {
            return null
        }
    }

    private fun isMmsContentType(b: ByteArray, start: Int, end: Int): Boolean {
        if (start >= end) return false
        var p = start
        var first = b[p].toInt() and 0xFF
        if (first <= 30) { // value-length followed by the media type
            p += 1
            if (p >= end) return false
            first = b[p].toInt() and 0xFF
        } else if (first == 31) {
            val (_, next) = readUintvar(b, p + 1) ?: return false
            p = next
            if (p >= end) return false
            first = b[p].toInt() and 0xFF
        }
        return when {
            first >= 0x80 -> (first and 0x7F) == WELL_KNOWN_MMS
            else -> readText(b, p).first.equals(MMS_CONTENT_TYPE, ignoreCase = true)
        }
    }

    private fun parseMmsBody(b: ByteArray, startPos: Int): MmsNotification? {
        var pos = startPos
        var messageType = -1
        var transactionId: String? = null
        var from: String? = null
        var location: String? = null
        var size: Long? = null

        while (pos < b.size) {
            val field = b[pos].toInt() and 0xFF
            if (field < 0x80) break
            pos++
            when (field and 0x7F) {
                0x0C -> { messageType = b[pos].toInt() and 0xFF; pos++ }
                0x18 -> { val (t, n) = readText(b, pos); transactionId = t; pos = n }
                0x03 -> { val (t, n) = readText(b, pos); location = t; pos = n }
                0x09 -> {
                    val (len, afterLen) = readValueLength(b, pos) ?: return null
                    val end = afterLen + len
                    if (len > 0 && (b[afterLen].toInt() and 0xFF) == 0x80) {
                        from = readEncodedString(b, afterLen + 1)?.substringBefore("/TYPE=")
                    }
                    pos = end
                }
                0x0E -> {
                    val (len, afterLen) = readValueLength(b, pos) ?: return null
                    var v = 0L
                    for (i in 0 until len) v = (v shl 8) or (b[afterLen + i].toLong() and 0xFF)
                    size = v
                    pos = afterLen + len
                }
                else -> pos = skipValue(b, pos) ?: return null
            }
        }
        if (messageType != 0x82) return null // 0x82 = m-notification-ind
        return MmsNotification(transactionId, from, location, size)
    }

    private fun readUintvar(b: ByteArray, start: Int): Pair<Int, Int>? {
        var pos = start
        var value = 0
        for (i in 0 until 5) {
            if (pos >= b.size) return null
            val v = b[pos++].toInt() and 0xFF
            value = (value shl 7) or (v and 0x7F)
            if (v and 0x80 == 0) return value to pos
        }
        return null
    }

    /** Value-length: one byte < 31, or 31 followed by a uintvar. Returns (length, offset of value). */
    private fun readValueLength(b: ByteArray, pos: Int): Pair<Int, Int>? {
        val first = b[pos].toInt() and 0xFF
        return when {
            first < 31 -> first to (pos + 1)
            first == 31 -> readUintvar(b, pos + 1)
            else -> null
        }
    }

    private fun readText(b: ByteArray, start: Int): Pair<String, Int> {
        var pos = start
        if (pos < b.size && (b[pos].toInt() and 0xFF) == 127) pos++ // quote
        val textStart = pos
        while (pos < b.size && b[pos].toInt() != 0) pos++
        val text = String(b, textStart, pos - textStart, Charsets.ISO_8859_1)
        return text to minOf(pos + 1, b.size)
    }

    private fun readEncodedString(b: ByteArray, pos: Int): String? {
        val first = b[pos].toInt() and 0xFF
        return if (first <= 31) {
            val (len, valueStart) = readValueLength(b, pos) ?: return null
            if (len < 2) return null
            readText(b, valueStart + 1).first // skip one charset byte
        } else {
            readText(b, pos).first
        }
    }

    /** Skips one WSP header value of unknown type. */
    private fun skipValue(b: ByteArray, pos: Int): Int? {
        val first = b[pos].toInt() and 0xFF
        return when {
            first < 31 -> pos + 1 + first
            first == 31 -> readUintvar(b, pos + 1)?.let { (len, next) -> next + len }
            first < 128 -> readText(b, pos).second
            else -> pos + 1
        }
    }
}
