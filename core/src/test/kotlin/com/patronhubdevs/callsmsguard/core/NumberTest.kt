package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.number.CallingCodes
import com.patronhubdevs.callsmsguard.core.number.EmergencyNumbers
import com.patronhubdevs.callsmsguard.core.number.NumberKind
import com.patronhubdevs.callsmsguard.core.number.PhoneNumberNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberTest {
    private fun n(raw: String?, region: String? = null) = PhoneNumberNormalizer.normalize(raw, region)

    @Test fun internationalWithPlusIsStrippedOfFormatting() {
        val r = n("+81 90-1234-5678")
        assertEquals(NumberKind.E164, r.kind)
        assertEquals("+819012345678", r.canonical)
        assertEquals("81", r.callingCode)
    }

    @Test fun doubleZeroPrefixIsInternational() {
        assertEquals("+819012345678", n("0081 90 1234 5678").canonical)
    }

    @Test fun nationalNumberUsesDefaultRegionAndDropsTrunkZero() {
        val r = n("090-1234-5678", "81")
        assertEquals("+819012345678", r.canonical)
        assertEquals("81", r.callingCode)
    }

    @Test fun regionSpecificExitCodeIsRecognised() {
        val r = n("010-44-20-7946-0958", "81")
        assertEquals("+442079460958", r.canonical)
        assertEquals("44", r.callingCode)
    }

    @Test fun northAmericanFormats() {
        assertEquals("+14155552671", n("(415) 555-2671", "1").canonical)
        assertEquals("+14155552671", n("1-415-555-2671", "1").canonical)
        assertEquals("+14155552671", n("+1 415 555 2671").canonical)
        assertEquals("+14155552671", n("011 1 415 555 2671", "1").canonical)
    }

    @Test fun italianNumbersKeepLeadingZero() {
        assertEquals("+390612345678", n("06 1234 5678", "39").canonical)
    }

    @Test fun fullWidthDigitsAreNormalised() {
        assertEquals("+819012345678", n("\uFF10\uFF19\uFF10\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16\uFF17\uFF18", "81").canonical)
    }

    @Test fun shortCodesAreKeptAsDigits() {
        val r = n("12345", "81")
        assertEquals(NumberKind.SHORT_CODE, r.kind)
        assertEquals("12345", r.canonical)
    }

    @Test fun withoutRegionNationalNumbersStayLocal() {
        val r = n("09012345678")
        assertEquals(NumberKind.LOCAL_DIGITS, r.kind)
        assertEquals("09012345678", r.canonical)
        assertNull(r.callingCode)
    }

    @Test fun garbageIsUnparseable() {
        assertEquals(NumberKind.UNPARSEABLE, n("").kind)
        assertEquals(NumberKind.UNPARSEABLE, n(null).kind)
        assertEquals(NumberKind.UNPARSEABLE, n("ACME").kind)
        assertEquals(NumberKind.UNPARSEABLE, n("+1").kind)
        assertEquals(NumberKind.UNPARSEABLE, n("+1234567890123456789").kind)
    }

    @Test fun samePersonDifferentFormatsGetSameKey() {
        val a = n("+81 90 1234 5678").canonical
        val b = n("090-1234-5678", "81").canonical
        val c = n("0081-90-1234-5678").canonical
        assertEquals(a, b)
        assertEquals(a, c)
    }

    @Test fun prefixNormalisation() {
        assertEquals("+1900", PhoneNumberNormalizer.normalizePrefix("+1 900", null))
        assertEquals("+81120", PhoneNumberNormalizer.normalizePrefix("0120", "81"))
        assertEquals("+4420", PhoneNumberNormalizer.normalizePrefix("0044 20", null))
        assertEquals("0120", PhoneNumberNormalizer.normalizePrefix("0120", null))
        assertNull(PhoneNumberNormalizer.normalizePrefix("abc", "81"))
        assertNull(PhoneNumberNormalizer.normalizePrefix("", "81"))
    }

    @Test fun callingCodeMatching() {
        assertEquals("81", CallingCodes.match("819012345678"))
        assertEquals("1", CallingCodes.match("14155552671"))
        assertEquals("44", CallingCodes.match("442079460958"))
        assertEquals("353", CallingCodes.match("35312345678"))
        assertEquals("998", CallingCodes.match("99812345678"))
        assertNull(CallingCodes.match("999"))
        assertNull(CallingCodes.match(""))
        assertTrue(CallingCodes.isKnown("91"))
        assertFalse(CallingCodes.isKnown("999"))
    }

    @Test fun callingCodeTableIsPrefixFree() {
        val codes = CallingCodes.all().keys
        for (a in codes) for (b in codes) if (a != b) assertFalse("$a is a prefix of $b", b.startsWith(a))
    }

    @Test fun emergencyNumbersAreRecognised() {
        assertTrue(EmergencyNumbers.isEmergency(n("112")))
        assertTrue(EmergencyNumbers.isEmergency(n("911")))
        assertTrue(EmergencyNumbers.isEmergency(n("110", "81")))
        assertFalse(EmergencyNumbers.isEmergency(n("+819012345678")))
        assertFalse(EmergencyNumbers.isEmergency(n("12345")))
    }
}
