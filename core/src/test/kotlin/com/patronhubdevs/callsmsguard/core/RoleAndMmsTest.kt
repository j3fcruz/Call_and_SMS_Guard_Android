package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.mms.WapPushParser
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatus
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.role.RoleGateway
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.role.RoleTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class RoleAndMmsTest {
    private fun status(cap: Capability, enabled: Boolean, role: RoleState) = ProtectionStatusEvaluator.evaluate(cap, enabled, role)

    @Test fun protectionIsOnlyActiveWhenTheRoleIsHeldAndEnabled() {
        for (cap in Capability.entries) {
            assertEquals(ProtectionStatus.ACTIVE, status(cap, true, RoleState.HELD).status)
            assertEquals(ProtectionStatus.DISABLED_BY_USER, status(cap, false, RoleState.HELD).status)
            assertEquals(ProtectionStatus.ROLE_REQUIRED, status(cap, true, RoleState.NOT_HELD).status)
            assertEquals(ProtectionStatus.ROLE_REQUIRED, status(cap, false, RoleState.NOT_HELD).status)
            assertEquals(ProtectionStatus.UNSUPPORTED, status(cap, true, RoleState.UNAVAILABLE).status)
            assertEquals(ProtectionStatus.UNSUPPORTED, status(cap, false, RoleState.UNAVAILABLE).status)
        }
    }

    @Test fun inactiveStatesNeverClaimToBeProtecting() {
        for (cap in Capability.entries) for (role in listOf(RoleState.NOT_HELD, RoleState.UNAVAILABLE)) {
            val s = status(cap, true, role)
            assertFalse(s.isActive)
            assertFalse(s.headline.contains("is active"))
        }
        assertTrue(status(Capability.SMS, true, RoleState.NOT_HELD).detail.contains("no messages are intercepted"))
        assertTrue(status(Capability.CALL_SCREENING, true, RoleState.UNAVAILABLE).detail.contains("Android 10"))
    }

    @Test fun capabilitiesAreIndependent() {
        val gateway = object : RoleGateway {
            override fun state(capability: Capability) = if (capability == Capability.SMS) RoleState.HELD else RoleState.NOT_HELD
        }
        assertTrue(status(Capability.SMS, true, gateway.state(Capability.SMS)).isActive)
        assertFalse(status(Capability.CALL_SCREENING, true, gateway.state(Capability.CALL_SCREENING)).isActive)
    }

    @Test fun roleTransitionsAreDetected() {
        val t = ProtectionStatusEvaluator::transition
        assertEquals(RoleTransition.REVOKED, t(RoleState.HELD, RoleState.NOT_HELD))
        assertEquals(RoleTransition.REVOKED, t(RoleState.HELD, RoleState.UNAVAILABLE))
        assertEquals(RoleTransition.GRANTED, t(RoleState.NOT_HELD, RoleState.HELD))
        assertEquals(RoleTransition.GRANTED, t(RoleState.UNAVAILABLE, RoleState.HELD))
        assertEquals(RoleTransition.NONE, t(RoleState.HELD, RoleState.HELD))
        assertEquals(RoleTransition.NONE, t(RoleState.NOT_HELD, RoleState.NOT_HELD))
        assertEquals(RoleTransition.NONE, t(RoleState.NOT_HELD, RoleState.UNAVAILABLE))
        assertEquals(RoleTransition.NONE, t(null, RoleState.HELD))
    }

    @Test fun revocationFlipsStatusFromActiveToRoleRequired() {
        assertTrue(status(Capability.CALL_SCREENING, true, RoleState.HELD).isActive)
        assertEquals(ProtectionStatus.ROLE_REQUIRED, status(Capability.CALL_SCREENING, true, RoleState.NOT_HELD).status)
    }

    // --- WAP push / MMS notification ----------------------------------------------------

    private fun notificationPdu(messageType: Int = 0x82, contentType: Int = 0xBE): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0x8C); body.write(messageType)
        body.write(0x98); body.write("T123".toByteArray()); body.write(0)
        body.write(0x8D); body.write(0x90)
        val from = "+15551234567/TYPE=PLMN".toByteArray()
        body.write(0x89); body.write(from.size + 2); body.write(0x80); body.write(from); body.write(0)
        body.write(0x8A); body.write(0x80)
        body.write(0x8E); body.write(0x02); body.write(0x07); body.write(0xD0)
        body.write(0x88); body.write(0x03); body.write(0x81); body.write(0x01); body.write(0x3C)
        body.write(0x83); body.write("http://mms.example.com/m/abc".toByteArray()); body.write(0)
        val wsp = ByteArrayOutputStream()
        wsp.write(0x01); wsp.write(0x06); wsp.write(3); wsp.write(contentType); wsp.write(0xAF); wsp.write(0x84)
        wsp.write(body.toByteArray())
        return wsp.toByteArray()
    }

    @Test fun parsesMmsNotification() {
        val n = WapPushParser.parse(notificationPdu())
        assertNotNull(n)
        assertEquals("T123", n!!.transactionId)
        assertEquals("+15551234567", n.from)
        assertEquals("http://mms.example.com/m/abc", n.contentLocation)
        assertEquals(2000L, n.messageSizeBytes)
    }

    @Test fun parsesBareMmsPduAsDeliveredInTheWapPushIntent() {
        val full = notificationPdu()
        val bodyOnly = full.copyOfRange(2 + 1 + 3, full.size) // drop tid, type, headersLength, 3 header bytes
        val n = WapPushParser.parseMmsPdu(bodyOnly)
        assertNotNull(n)
        assertEquals("+15551234567", n!!.from)
        assertEquals("T123", n.transactionId)
        assertNull(WapPushParser.parseMmsPdu(ByteArray(0)))
        assertNull(WapPushParser.parseMmsPdu(byteArrayOf(0x01, 0x02, 0x03)))
    }

    @Test fun rejectsOtherWapPushAndMmsMessageTypes() {
        assertNull(WapPushParser.parse(notificationPdu(contentType = 0xAE))) // not MMS content type
        assertNull(WapPushParser.parse(notificationPdu(messageType = 0x84))) // m-retrieve-conf, not a notification
    }

    @Test fun malformedPushDataNeverThrows() {
        val good = notificationPdu()
        for (len in 0 until good.size) { WapPushParser.parse(good.copyOf(len)); WapPushParser.parseMmsPdu(good.copyOf(len)) } // every truncation
        val rnd = java.util.Random(42)
        repeat(2_000) {
            val junk = ByteArray(rnd.nextInt(80)).also(rnd::nextBytes)
            WapPushParser.parse(junk)
            WapPushParser.parseMmsPdu(junk)
        }
        for (i in good.indices) { // every single-byte corruption
            val bad = good.copyOf().also { it[i] = rnd.nextInt().toByte() }
            WapPushParser.parse(bad)
        }
    }
}
