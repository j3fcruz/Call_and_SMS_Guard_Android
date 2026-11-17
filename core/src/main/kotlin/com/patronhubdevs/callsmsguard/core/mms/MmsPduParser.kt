package com.patronhubdevs.callsmsguard.core.mms

/**
 * Parser for MMS PDUs per OMA MMS Encapsulation (m-retrieve-conf and m-send-req) over WSP encodings.
 * Hostile-input safe: every length is checked against the buffer, sizes and part counts are limited,
 * and any problem surfaces as [MmsFormatException], never as another exception type.
 */
object MmsPduParser {

    fun parse(pdu: ByteArray): MmsMessage {
        if (pdu.isEmpty()) throw MmsFormatException("Empty message")
        if (pdu.size > MmsLimits.MAX_INCOMING_MESSAGE_BYTES) {
            throw MmsFormatException("Message is ${pdu.size} bytes; the limit is ${MmsLimits.MAX_INCOMING_MESSAGE_BYTES}")
        }
        try {
            return Reader(pdu).readMessage()
        } catch (e: IndexOutOfBoundsException) {
            throw MmsFormatException("Truncated or corrupt message")
        } catch (e: NegativeArraySizeException) {
            throw MmsFormatException("Corrupt length field")
        }
    }

    fun tryParse(pdu: ByteArray): MmsMessage? = try {
        parse(pdu)
    } catch (e: MmsFormatException) {
        null
    }

    private class ContentType(val type: String, val charset: String?, val name: String?)

    private class Reader(private val b: ByteArray) {
        var pos = 0

        private fun u8(): Int = b[pos++].toInt() and 0xFF
        private fun peek(): Int = b[pos].toInt() and 0xFF

        private fun uintvar(): Int {
            var v = 0L
            repeat(5) {
                val x = u8()
                v = (v shl 7) or (x and 0x7F).toLong()
                if (x and 0x80 == 0) {
                    if (v > Int.MAX_VALUE) throw MmsFormatException("Number too large")
                    return v.toInt()
                }
            }
            throw MmsFormatException("Bad variable-length number")
        }

        private fun text(): String {
            if (peek() == 0x7F || peek() == 0x22) pos++ // quote marker
            val start = pos
            while (b[pos].toInt() != 0) pos++
            val s = String(b, start, pos - start, Charsets.UTF_8)
            pos++
            return s
        }

        private fun valueLength(): Int {
            val f = u8()
            return when {
                f < 31 -> f
                f == 31 -> uintvar()
                else -> throw MmsFormatException("Expected a length field")
            }
        }

        private fun longInt(): Long {
            val len = u8()
            if (len !in 1..8) throw MmsFormatException("Bad integer length")
            var v = 0L
            repeat(len) { v = (v shl 8) or u8().toLong() }
            return v
        }

        private fun integerValue(): Int {
            if (peek() >= 0x80) return u8() and 0x7F
            return longInt().toInt()
        }

        private fun requireWithin(end: Long) {
            if (end > b.size) throw MmsFormatException("Field overruns the message")
        }

        /** Encoded-string-value: a plain string, or length + charset + string. */
        private fun encodedString(): String {
            val f = peek()
            if (f in 1..31) {
                val len = valueLength()
                val end = pos.toLong() + len
                requireWithin(end)
                val cs = MmsCharsets.byMib(integerValue())
                var textEnd = end.toInt()
                if (textEnd > pos && b[textEnd - 1].toInt() == 0) textEnd--
                val s = if (textEnd >= pos) String(b, pos, textEnd - pos, cs) else ""
                pos = end.toInt()
                return s
            }
            return text()
        }

        private fun skipValue() {
            val f = peek()
            when {
                f < 31 -> pos += 1 + f
                f == 31 -> { pos++; val l = uintvar(); pos += l }
                f < 128 -> text()
                else -> pos++
            }
            if (pos > b.size || pos < 0) throw MmsFormatException("Field overruns the message")
        }

        private fun contentType(): ContentType {
            val f = peek()
            if (f >= 0x80) { pos++; return ContentType(MmsContentTypes.wellKnown(f and 0x7F), null, null) }
            if (f in 32..127) {
                val raw = text()
                val type = raw.substringBefore(';').trim().lowercase()
                val charset = raw.substringAfter("charset=", "").substringBefore(';').trim().trim('"').ifEmpty { null }
                return ContentType(type, charset, null)
            }
            val len = valueLength()
            val end = pos.toLong() + len
            requireWithin(end)
            val type = when {
                peek() >= 0x80 -> MmsContentTypes.wellKnown(u8() and 0x7F)
                peek() in 32..127 -> text().lowercase()
                else -> MmsContentTypes.wellKnown(longInt().toInt())
            }
            var charset: String? = null
            var name: String? = null
            while (pos < end) {
                val t = peek()
                if (t >= 0x80) {
                    pos++
                    when (t and 0x7F) {
                        0x01 -> charset = MmsCharsets.byMib(integerValue()).name()
                        0x05, 0x06, 0x17, 0x18 -> name = text()
                        else -> skipValue()
                    }
                } else if (t in 32..127) {
                    val key = text()
                    if (key.equals("name", true) || key.equals("filename", true)) name = text() else skipValue()
                } else {
                    break
                }
            }
            pos = end.toInt()
            return ContentType(type, charset, name)
        }

        private fun address(): String? = MmsAddresses.clean(encodedString())

        fun readMessage(): MmsMessage {
            var type: MmsMessageType? = null
            var tid: String? = null
            var mid: String? = null
            var from: String? = null
            val to = ArrayList<String>()
            val cc = ArrayList<String>()
            var subject: String? = null
            var date: Long? = null
            var parts: List<MmsPart> = emptyList()
            var skipped = 0

            while (pos < b.size) {
                val field = u8()
                if (field < 0x80) throw MmsFormatException("Malformed header")
                when (field and 0x7F) {
                    0x0C -> type = MmsMessageType.fromCode(u8())
                    0x18 -> tid = text()
                    0x0B -> mid = text()
                    0x0D -> pos++ // MMS version
                    0x09 -> {
                        val len = valueLength()
                        val end = pos.toLong() + len
                        requireWithin(end)
                        if (len > 0 && u8() == 0x80) from = address()
                        pos = end.toInt()
                    }
                    0x17 -> address()?.let { to.add(it) }
                    0x02 -> address()?.let { cc.add(it) }
                    0x16 -> subject = encodedString().take(MmsLimits.MAX_SUBJECT_CHARS)
                    0x05 -> date = longInt()
                    0x04 -> {
                        val ct = contentType()
                        val body = readBody(ct)
                        parts = body.first
                        skipped = body.second
                        break
                    }
                    else -> skipValue()
                }
            }
            val t = type ?: throw MmsFormatException("Missing message type")
            if (t != MmsMessageType.RETRIEVE_CONF && t != MmsMessageType.SEND_REQ) {
                throw MmsFormatException("Unsupported message type ${t.name}")
            }
            return MmsMessage(t, tid, mid, from, to, cc, subject, date, parts, skipped)
        }

        private fun readBody(ct: ContentType): Pair<List<MmsPart>, Int> {
            val parts = ArrayList<MmsPart>()
            var skipped = 0
            val multipart = ct.type.startsWith("multipart/") || ct.type.startsWith("application/vnd.wap.multipart")
            if (!multipart) {
                val size = b.size - pos
                if (size > MmsLimits.MAX_PART_BYTES) return parts to 1
                parts.add(MmsPart(ct.type, ct.name, null, ct.charset, b.copyOfRange(pos, b.size)))
                return parts to 0
            }
            val count = uintvar()
            if (count > MmsLimits.MAX_PARTS) throw MmsFormatException("Too many parts ($count)")
            repeat(count) {
                val headersLen = uintvar()
                val dataLen = uintvar()
                val headersEnd = pos.toLong() + headersLen
                val dataEnd = headersEnd + dataLen
                if (dataEnd > b.size) throw MmsFormatException("A part overruns the message")
                var pt = ContentType("application/octet-stream", null, null)
                var location: String? = null
                var contentId: String? = null
                if (headersLen > 0) {
                    pt = contentType()
                    while (pos < headersEnd) {
                        val f = peek()
                        if (f >= 0x80) {
                            pos++
                            when (f and 0x7F) {
                                0x0E -> location = text()
                                0x40 -> contentId = text()
                                else -> skipValue()
                            }
                        } else if (f in 32..127) {
                            text(); skipValue()
                        } else {
                            throw MmsFormatException("Malformed part header")
                        }
                    }
                }
                pos = headersEnd.toInt()
                if (dataLen > MmsLimits.MAX_PART_BYTES) {
                    skipped++
                } else {
                    parts.add(MmsPart(pt.type, pt.name ?: location, contentId, pt.charset, b.copyOfRange(pos, dataEnd.toInt())))
                }
                pos = dataEnd.toInt()
            }
            return parts to skipped
        }
    }
}
