package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.mms.MmsFormatException
import com.patronhubdevs.callsmsguard.core.mms.MmsLimits
import com.patronhubdevs.callsmsguard.core.mms.MmsMessageType
import com.patronhubdevs.callsmsguard.core.mms.MmsPduComposer
import com.patronhubdevs.callsmsguard.core.mms.MmsPduParser
import com.patronhubdevs.callsmsguard.core.mms.MmsRetryPolicy
import com.patronhubdevs.callsmsguard.core.mms.OutgoingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MmsPduTest {
    private fun z(s: String) = s.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun uv(n: Int): ByteArray { // independent uintvar writer for building vectors
        val groups = ArrayList<Int>()
        var v = n
        do { groups.add(v and 0x7F); v = v shr 7 } while (v > 0)
        return ByteArray(groups.size) { i -> val g = groups[groups.size - 1 - i]; (if (i < groups.size - 1) g or 0x80 else g).toByte() }
    }

    /** A carrier-style m-retrieve-conf, written byte by byte (NOT produced by MmsPduComposer). */
    private fun retrieveConf(textBody: String = "Hello \u00E9", image: ByteArray = bytes(0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3)): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(bytes(0x8C, 0x84)); o.write(0x98); o.write(z("TX42"))
        o.write(bytes(0x8D, 0x90))
        val from = z("+15551234567/TYPE=PLMN")
        o.write(0x89); o.write(from.size + 1); o.write(0x80); o.write(from)
        o.write(0x97); o.write(z("+15559876543/TYPE=PLMN"))
        val subj = bytes(0xEA) + z("Caf\u00E9 photo")
        o.write(0x96); o.write(subj.size); o.write(subj)
        o.write(0x85); o.write(bytes(4, 0x5F, 0x00, 0x00, 0x00))
        o.write(bytes(0x8A, 0x80))
        // Content-Type: multipart.related; type="application/smil"; start="<smil>"
        val params = bytes(0x89) + z("application/smil") + bytes(0x8A) + z("<smil>")
        val ct = bytes(0xB3) + params
        o.write(0x84); o.write(ct.size); o.write(ct)
        o.write(uv(3))
        // part 1: SMIL (text content type, content-id, location)
        val h1 = z("application/smil") + bytes(0xC0, 0x22) + z("<smil>") + bytes(0x8E) + z("smil.xml")
        val d1 = "<smil/>".toByteArray()
        o.write(uv(h1.size)); o.write(uv(d1.size)); o.write(h1); o.write(d1)
        // part 2: text/plain; charset=utf-8
        val h2 = bytes(0x03, 0x83, 0x81, 0xEA) + bytes(0x8E) + z("text_0.txt")
        val d2 = textBody.toByteArray(Charsets.UTF_8)
        o.write(uv(h2.size)); o.write(uv(d2.size)); o.write(h2); o.write(d2)
        // part 3: image/jpeg (well-known short integer 0x9E)
        val h3 = bytes(0x9E) + bytes(0x8E) + z("pic.jpg")
        o.write(uv(h3.size)); o.write(uv(image.size)); o.write(h3); o.write(image)
        return o.toByteArray()
    }

    @Test fun parsesACarrierStyleRetrieveConf() {
        val m = MmsPduParser.parse(retrieveConf())
        assertEquals(MmsMessageType.RETRIEVE_CONF, m.type)
        assertEquals("TX42", m.transactionId)
        assertEquals("+15551234567", m.from)
        assertEquals(listOf("+15559876543"), m.to)
        assertEquals("Caf\u00E9 photo", m.subject)
        assertEquals(0x5F000000L, m.dateSeconds)
        assertEquals(3, m.parts.size)
        assertTrue(m.parts[0].isSmil)
        assertEquals("Hello \u00E9", m.text)
        val img = m.attachments.single()
        assertEquals("image/jpeg", img.contentType)
        assertEquals("pic.jpg", img.name)
        assertEquals(7, img.data.size)
        assertEquals(0, m.skippedParts)
    }

    @Test fun composedMessageParsesBackToTheSameContent() {
        val jpeg = ByteArray(2000) { (it % 251).toByte() }
        val pdu = MmsPduComposer.compose(
            to = listOf("+81 90 1234 5678", "friend@example.com"), subject = "Lunch \u2615", text = "See you at 7 \u2764",
            attachments = listOf(OutgoingAttachment("image/jpeg", "dir/lunch.jpg", jpeg), OutgoingAttachment("application/pdf", "menu.pdf", byteArrayOf(1, 2, 3))),
            transactionId = "T12345", dateSeconds = 1_700_000_000L,
        )
        assertEquals(0x8C, pdu[0].toInt() and 0xFF); assertEquals(0x80, pdu[1].toInt() and 0xFF)
        val m = MmsPduParser.parse(pdu)
        assertEquals(MmsMessageType.SEND_REQ, m.type)
        assertEquals("T12345", m.transactionId)
        assertEquals(listOf("+819012345678", "friend@example.com"), m.to)
        assertEquals("Lunch \u2615", m.subject)
        assertEquals(1_700_000_000L, m.dateSeconds)
        assertEquals("See you at 7 \u2764", m.text)
        assertEquals(listOf("image/jpeg", "application/pdf"), m.attachments.map { it.contentType })
        assertEquals("lunch.jpg", m.attachments[0].name) // path stripped
        assertTrue(m.attachments[0].data.contentEquals(jpeg))
    }

    @Test fun attachmentOnlyAndTextOnlyMessagesWork() {
        val onlyImage = MmsPduParser.parse(MmsPduComposer.compose(listOf("+15551234567"), null, null, listOf(OutgoingAttachment("image/png", "a.png", byteArrayOf(9))), "A1", 1))
        assertEquals("", onlyImage.text); assertEquals(1, onlyImage.attachments.size); assertNull(onlyImage.subject)
        val onlyText = MmsPduParser.parse(MmsPduComposer.compose(listOf("+15551234567"), null, "hi", emptyList(), "A2", 1))
        assertEquals("hi", onlyText.text); assertTrue(onlyText.attachments.isEmpty())
    }

    @Test fun composerRejectsInvalidRequestsWithReadableMessages() {
        fun fails(block: () -> Unit): String = expectThrows<IllegalArgumentException>(block).message!!
        assertTrue(fails { MmsPduComposer.compose(emptyList(), null, "x", emptyList(), "T1", 1) }.contains("recipient"))
        assertTrue(fails { MmsPduComposer.compose(listOf("abc"), null, "x", emptyList(), "T1", 1) }.contains("not a valid"))
        assertTrue(fails { MmsPduComposer.compose(listOf("+15551234567"), null, " ", emptyList(), "T1", 1) }.contains("message or an attachment"))
        assertTrue(fails { MmsPduComposer.compose(listOf("+15551234567"), "s".repeat(201), "x", emptyList(), "T1", 1) }.contains("Subject"))
        assertTrue(fails { MmsPduComposer.compose(List(21) { "+1555123456$it".take(12) }, null, "x", emptyList(), "T1", 1) }.contains("Too many recipients"))
        assertTrue(fails { MmsPduComposer.compose(listOf("+15551234567"), null, "x", listOf(OutgoingAttachment("IMAGE/../x", "a", byteArrayOf())), "T1", 1) }.contains("Unsupported attachment"))
        assertTrue(fails { MmsPduComposer.compose(listOf("+15551234567"), null, "x", emptyList(), "bad id!", 1) }.contains("transaction"))
        val many = List(MmsLimits.MAX_PARTS + 1) { OutgoingAttachment("image/png", "a$it.png", byteArrayOf(1)) }
        assertTrue(fails { MmsPduComposer.compose(listOf("+15551234567"), null, null, many, "T1", 1) }.contains("Too many attachments"))
    }

    @Test fun everyTruncationOfAValidPduIsRejectedCleanly() {
        val good = retrieveConf()
        for (len in 0 until good.size) {
            try {
                MmsPduParser.parse(good.copyOf(len))
            } catch (e: MmsFormatException) {
                // expected for nearly every prefix; the only requirement is that no other exception type escapes
            }
        }
    }

    @Test fun randomCorruptionAndGarbageNeverThrowAnythingButFormatErrors() {
        val rnd = java.util.Random(7)
        val good = retrieveConf()
        repeat(5_000) {
            val bad = good.copyOf()
            repeat(1 + rnd.nextInt(4)) { bad[rnd.nextInt(bad.size)] = rnd.nextInt().toByte() }
            MmsPduParser.tryParse(bad)
        }
        repeat(5_000) { MmsPduParser.tryParse(ByteArray(rnd.nextInt(200)).also(rnd::nextBytes)) }
    }

    @Test fun malformedStructuresAreRejected() {
        assertNull(MmsPduParser.tryParse(ByteArray(0)))
        assertNull(MmsPduParser.tryParse(bytes(0x00, 0x01, 0x02)))                 // header byte < 0x80
        assertNull(MmsPduParser.tryParse(bytes(0x8C, 0x82)))                       // notification-ind is not a message body
        assertNull(MmsPduParser.tryParse(bytes(0x98) + z("T1")))                   // no message type
        // lies about part length
        val o = ByteArrayOutputStream()
        o.write(bytes(0x8C, 0x84, 0x84, 0xA3)); o.write(uv(1)); o.write(uv(2)); o.write(uv(5000)); o.write(bytes(0x83, 0x81)); o.write(1)
        assertNull(MmsPduParser.tryParse(o.toByteArray()))
    }

    @Test fun tooManyPartsAreRejected() {
        val o = ByteArrayOutputStream()
        o.write(bytes(0x8C, 0x84, 0x84, 0xA3)); o.write(uv(MmsLimits.MAX_PARTS + 1))
        val e = expectThrows<MmsFormatException> { MmsPduParser.parse(o.toByteArray()) }
        assertTrue(e.message!!.contains("Too many parts"))
    }

    @Test fun oversizedMessageIsRejectedBeforeParsing() {
        val e = expectThrows<MmsFormatException> { MmsPduParser.parse(ByteArray(MmsLimits.MAX_INCOMING_MESSAGE_BYTES + 1) { 0x8C.toByte() }) }
        assertTrue(e.message!!.contains("limit"))
    }

    @Test fun oversizedPartIsDroppedAndCountedNotLoaded() {
        val big = ByteArray(MmsLimits.MAX_PART_BYTES + 1)
        val m = MmsPduParser.parse(retrieveConf(image = big))
        assertEquals(1, m.skippedParts)
        assertTrue(m.attachments.isEmpty())
        assertEquals("Hello \u00E9", m.text) // the text survives
    }

    @Test fun hugeDeclaredLengthsDoNotAllocate() {
        val o = ByteArrayOutputStream()
        o.write(bytes(0x8C, 0x84, 0x84, 0xA3)); o.write(uv(1)); o.write(bytes(0x00, 0xFF, 0xFF, 0xFF, 0x7F)) // dataLen ~ Int.MAX
        assertNull(MmsPduParser.tryParse(o.toByteArray()))
    }

    // ---- retry policy ----------------------------------------------------------------------

    @Test fun transientFailuresRetryWithGrowingDelaysThenStop() {
        val d1 = MmsRetryPolicy.decide(MmsRetryPolicy.ERR_HTTP_FAILURE, 1, 0, null)
        val d2 = MmsRetryPolicy.decide(MmsRetryPolicy.ERR_IO_ERROR, 2, 0, null)
        val d3 = MmsRetryPolicy.decide(MmsRetryPolicy.ERR_NO_DATA_NETWORK, 3, 0, null)
        assertTrue(d1.retry && d2.retry && d3.retry)
        assertTrue(d1.delayMillis < d2.delayMillis && d2.delayMillis < d3.delayMillis)
        val last = MmsRetryPolicy.decide(MmsRetryPolicy.ERR_HTTP_FAILURE, MmsLimits.MAX_ATTEMPTS, 0, null)
        assertFalse(last.retry); assertTrue(last.userMessage.contains("Gave up"))
    }

    @Test fun configurationFailuresAreNeverRetriedAndExplainTheApn() {
        for (code in listOf(MmsRetryPolicy.ERR_INVALID_APN, MmsRetryPolicy.ERR_CONFIGURATION_ERROR)) {
            val d = MmsRetryPolicy.decide(code, 1, 0, null)
            assertFalse(d.retry); assertTrue(d.userMessage.contains("APN"))
        }
        assertTrue(MmsRetryPolicy.decide(MmsRetryPolicy.ERR_NO_DATA_NETWORK, 1, 0, null).userMessage.contains("Mobile data"))
    }

    @Test fun retriesStopOnceTheCarrierWindowHasExpired() {
        val d = MmsRetryPolicy.decide(MmsRetryPolicy.ERR_HTTP_FAILURE, 1, nowMillis = 1_000, expiresAtMillis = 1_000 + 30_000)
        assertFalse(d.retry); assertTrue(d.userMessage.contains("expired"))
        assertNotNull(MmsRetryPolicy.decide(999, 1, 0, null).userMessage) // unknown codes are treated as transient
        assertTrue(MmsRetryPolicy.decide(999, 1, 0, null).retry)
    }
}
