package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer
import com.patronhubdevs.callsmsguard.core.rules.AddressType
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.MatchLevel
import com.patronhubdevs.callsmsguard.core.rules.RuleMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RuleMatcherTest {
    private fun addr(raw: String) = AddressNormalizer.canonicalize(raw, "81")
    private fun level(rules: List<com.patronhubdevs.callsmsguard.core.rules.NumberRule>, raw: String) =
        RuleMatcher.findMatch(rules, addr(raw))?.level

    @Test fun exactAllowBeatsExactBlockAndPrefixBlock() {
        val rules = listOf(blockExact("+819012345678"), allowExact("+819012345678"), blockPrefix("+8190"))
        assertEquals(MatchLevel.EXACT_ALLOW, level(rules, "090-1234-5678"))
    }

    @Test fun exactBlockBeatsPrefixAllow() {
        val rules = listOf(allowPrefix("+8190"), blockExact("+819099999999"))
        assertEquals(MatchLevel.EXACT_BLOCK, level(rules, "+81 90 9999 9999"))
        assertEquals(MatchLevel.PREFIX_ALLOW, level(rules, "+81 90 1111 1111"))
    }

    @Test fun longerPrefixWinsRegardlessOfAction() {
        val rules = listOf(allowPrefix("+81"), blockPrefix("+81120"))
        assertEquals(MatchLevel.PREFIX_BLOCK, level(rules, "+81 120 123 456"))
        assertEquals(MatchLevel.PREFIX_ALLOW, level(rules, "+81 3 1234 5678"))

        val reversed = listOf(blockPrefix("+81"), allowPrefix("+81120"))
        assertEquals(MatchLevel.PREFIX_ALLOW, level(reversed, "+81 120 123 456"))
        assertEquals(MatchLevel.PREFIX_BLOCK, level(reversed, "+81 3 1234 5678"))
    }

    @Test fun equalPrefixAllowWins() {
        val rules = listOf(blockPrefix("+8190"), allowPrefix("+8190"))
        assertEquals(MatchLevel.PREFIX_ALLOW, level(rules, "+819012345678"))
    }

    @Test fun noMatchReturnsNull() {
        assertNull(level(listOf(blockPrefix("+1900")), "+819012345678"))
    }

    @Test fun unknownAddressNeverMatches() {
        val rules = listOf(blockPrefix(""), allowPrefix("a:"))
        assertNull(RuleMatcher.findMatch(rules, AddressNormalizer.canonicalize("", "81")))
        assertNull(RuleMatcher.findMatch(rules, AddressNormalizer.canonicalize(null, "81")))
    }

    @Test fun alphanumericSendersAreCaseInsensitive() {
        val a = AddressNormalizer.canonicalize("  My BANK ", "81")
        assertEquals(AddressType.ALPHANUMERIC, a.type)
        assertEquals("a:my bank", a.key)
        val rules = listOf(blockExact("a:my bank"))
        assertNotNull(RuleMatcher.findMatch(rules, a))
    }

    @Test fun alphanumericPrefixDoesNotMatchNumbers() {
        val rules = listOf(blockPrefix("a:bank"))
        assertNotNull(RuleMatcher.findMatch(rules, AddressNormalizer.canonicalize("BANK-ALERT", "81")))
        assertNull(RuleMatcher.findMatch(rules, AddressNormalizer.canonicalize("+819012345678", "81")))
    }

    @Test fun canonicalPatternBuilding() {
        assertEquals("+819012345678", AddressNormalizer.canonicalPattern("090 1234 5678", MatchKind.EXACT, "81"))
        assertEquals("+81120", AddressNormalizer.canonicalPattern("0120", MatchKind.PREFIX, "81"))
        assertEquals("a:acme", AddressNormalizer.canonicalPattern(" ACME ", MatchKind.EXACT, "81"))
        assertNull(AddressNormalizer.canonicalPattern("   ", MatchKind.EXACT, "81"))
    }
}
