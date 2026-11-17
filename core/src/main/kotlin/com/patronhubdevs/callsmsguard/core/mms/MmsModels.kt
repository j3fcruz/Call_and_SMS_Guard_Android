package com.patronhubdevs.callsmsguard.core.mms

import java.nio.charset.Charset

class MmsFormatException(message: String) : Exception(message)

/** Hard limits that protect memory, storage and the UI from hostile or accidental huge messages. */
object MmsLimits {
    const val MAX_INCOMING_MESSAGE_BYTES = 8 * 1024 * 1024
    const val MAX_PART_BYTES = 5 * 1024 * 1024
    const val MAX_PARTS = 50
    const val MAX_RECIPIENTS = 20
    const val MAX_SUBJECT_CHARS = 200
    const val MAX_TEXT_CHARS = 20_000

    /** Conservative size used when the carrier's own limit is unknown (most carriers allow 300 KB to 1 MB). */
    const val DEFAULT_OUTGOING_MESSAGE_BYTES = 300 * 1024
    const val MAX_ATTEMPTS = 4
}

enum class MmsMessageType(val code: Int) {
    SEND_REQ(0x80),
    SEND_CONF(0x81),
    NOTIFICATION_IND(0x82),
    NOTIFYRESP_IND(0x83),
    RETRIEVE_CONF(0x84),
    ACKNOWLEDGE_IND(0x85),
    DELIVERY_IND(0x86),
    ;

    companion object {
        fun fromCode(code: Int): MmsMessageType? = entries.firstOrNull { it.code == code }
    }
}

class MmsPart(
    val contentType: String,
    val name: String?,
    val contentId: String?,
    val charset: String?,
    val data: ByteArray,
) {
    val isText: Boolean get() = contentType.startsWith("text/plain", ignoreCase = true)
    val isSmil: Boolean get() = contentType.equals("application/smil", ignoreCase = true)
    val isImage: Boolean get() = contentType.startsWith("image/", ignoreCase = true)

    fun text(): String = String(data, MmsCharsets.byName(charset))

    override fun equals(other: Any?): Boolean =
        other is MmsPart && contentType == other.contentType && name == other.name && contentId == other.contentId &&
            charset == other.charset && data.contentEquals(other.data)

    override fun hashCode(): Int = ((contentType.hashCode() * 31 + (name?.hashCode() ?: 0)) * 31) + data.contentHashCode()
}

data class MmsMessage(
    val type: MmsMessageType,
    val transactionId: String?,
    val messageId: String?,
    val from: String?,
    val to: List<String>,
    val cc: List<String>,
    val subject: String?,
    val dateSeconds: Long?,
    val parts: List<MmsPart>,
    /** Parts dropped because they exceeded [MmsLimits.MAX_PART_BYTES]. */
    val skippedParts: Int,
) {
    /** All text/plain parts joined, in order. SMIL layout parts are ignored. */
    val text: String get() = parts.filter { it.isText }.joinToString("\n") { it.text() }.take(MmsLimits.MAX_TEXT_CHARS)
    val attachments: List<MmsPart> get() = parts.filter { !it.isText && !it.isSmil }
}

object MmsCharsets {
    /** IANA MIBenum values used in WSP/MMS headers. Unknown values fall back to UTF-8. */
    fun byMib(mib: Int): Charset = when (mib) {
        3 -> Charsets.US_ASCII
        4 -> Charsets.ISO_8859_1
        106 -> Charsets.UTF_8
        1015 -> Charsets.UTF_16
        1013 -> Charsets.UTF_16BE
        1014 -> Charsets.UTF_16LE
        else -> Charsets.UTF_8
    }

    fun byName(name: String?): Charset = try {
        if (name.isNullOrBlank()) Charsets.UTF_8 else Charset.forName(name)
    } catch (e: IllegalArgumentException) {
        Charsets.UTF_8
    }
}

object MmsAddresses {
    private val PHONE = Regex("^\\+?[0-9]{3,20}$")
    private val EMAIL = Regex("^[^@\\s]{1,64}@[^@\\s]{1,255}$")

    /** "+15551234567/TYPE=PLMN" -> "+15551234567"; empty -> null. */
    fun clean(raw: String): String? =
        raw.substringBefore("/TYPE=").filter { !it.isISOControl() }.trim().takeIf { it.isNotEmpty() }

    /** Normalizes a user-typed recipient, or returns null when it is neither a phone number nor an e-mail address. */
    fun sanitizeRecipient(raw: String): String? {
        val t = raw.trim()
        if (EMAIL.matches(t)) return t
        val digits = t.filter { it.isDigit() || it == '+' }
        return digits.takeIf { PHONE.matches(it) && (it.indexOf('+') <= 0) }
    }
}

object MmsContentTypes {
    private val table = listOf(
        "*/*", "text/*", "text/html", "text/plain", "text/x-hdml", "text/x-ttml", "text/x-vCalendar", "text/x-vCard",
        "text/vnd.wap.wml", "text/vnd.wap.wmlscript", "text/vnd.wap.wta-event", "multipart/*", "multipart/mixed",
        "multipart/form-data", "multipart/byteranges", "multipart/alternative", "application/*", "application/java-vm",
        "application/x-www-form-urlencoded", "application/x-hdmlc", "application/vnd.wap.wmlc", "application/vnd.wap.wmlscriptc",
        "application/vnd.wap.wta-eventc", "application/vnd.wap.uaprof", "application/vnd.wap.wtls-ca-certificate",
        "application/vnd.wap.wtls-user-certificate", "application/x-x509-ca-cert", "application/x-x509-user-cert", "image/*",
        "image/gif", "image/jpeg", "image/tiff", "image/png", "image/vnd.wap.wbmp", "application/vnd.wap.multipart.*",
        "application/vnd.wap.multipart.mixed", "application/vnd.wap.multipart.form-data", "application/vnd.wap.multipart.byteranges",
        "application/vnd.wap.multipart.alternative", "application/xml", "text/xml", "application/vnd.wap.wbxml",
        "application/x-x968-cross-cert", "application/x-x968-ca-cert", "application/x-x968-user-cert", "text/vnd.wap.si",
        "application/vnd.wap.sic", "text/vnd.wap.sl", "application/vnd.wap.slc", "text/vnd.wap.co", "application/vnd.wap.coc",
        "application/vnd.wap.multipart.related", "application/vnd.wap.sia", "text/vnd.wap.connectivity-xml",
        "application/vnd.wap.connectivity-wbxml", "application/pkcs7-mime", "application/vnd.wap.hashed-certificate",
        "application/vnd.wap.signed-certificate", "application/vnd.wap.cert-response", "application/xhtml+xml",
        "application/wml+xml", "text/css", "application/vnd.wap.mms-message", "application/vnd.wap.rollover-certificate",
        "application/vnd.wap.locc+wbxml", "application/vnd.wap.loc+xml", "application/vnd.syncml.dm+wbxml",
        "application/vnd.syncml.dm+xml", "application/vnd.syncml.notification", "application/vnd.wap.xhtml+xml",
        "application/vnd.wv.csp.cir", "application/vnd.oma.dd+xml", "application/vnd.oma.drm.message",
        "application/vnd.oma.drm.content", "application/vnd.oma.drm.rights+xml", "application/vnd.oma.drm.rights+wbxml",
    )

    fun wellKnown(index: Int): String = table.getOrNull(index) ?: "application/octet-stream"

    /** Short-integer form of a content type, or null if it has no well-known code. */
    fun codeOf(type: String): Int? = table.indexOf(type).takeIf { it >= 0 }
}
