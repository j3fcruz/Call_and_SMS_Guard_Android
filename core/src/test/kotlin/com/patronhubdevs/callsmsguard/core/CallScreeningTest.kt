package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.call.BlockMode
import com.patronhubdevs.callsmsguard.core.call.CallAction
import com.patronhubdevs.callsmsguard.core.call.CallConfig
import com.patronhubdevs.callsmsguard.core.call.CallDataSource
import com.patronhubdevs.callsmsguard.core.call.CallInput
import com.patronhubdevs.callsmsguard.core.call.CallLookup
import com.patronhubdevs.callsmsguard.core.call.CallReason
import com.patronhubdevs.callsmsguard.core.call.CallRulesSnapshot
import com.patronhubdevs.callsmsguard.core.call.CallScreeningEngine
import com.patronhubdevs.callsmsguard.core.call.CallScreeningProcessor
import com.patronhubdevs.callsmsguard.core.call.CallerCategory
import com.patronhubdevs.callsmsguard.core.call.CountryFilter
import com.patronhubdevs.callsmsguard.core.call.CountryFilterMode
import com.patronhubdevs.callsmsguard.core.call.RepeatedCallConfig
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors

class CallScreeningTest {
    private val engine = CallScreeningEngine()
    private val now = 1_700_000_000_000L

    private fun snap(
        config: CallConfig = CallConfig(defaultCallingCode = "81"),
        rules: List<NumberRule> = emptyList(),
        trusted: Set<String> = emptySet(),
    ) = CallRulesSnapshot(config, rules, trusted)

    private fun call(
        number: String?,
        hidden: Boolean = false,
        book: Boolean = false,
        emergency: Boolean = false,
        history: List<Long> = emptyList(),
    ) = CallInput(number, hidden, book, emergency, history, now)

    @Test fun disabledProtectionAllowsEverything() {
        val d = engine.decide(call("+819012345678"), snap(CallConfig(enabled = false), listOf(blockExact("+819012345678"))))
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallReason.PROTECTION_DISABLED, d.reason)
    }

    @Test fun emergencyNumbersAreNeverBlocked() {
        val rules = listOf(blockExact("112"), blockPrefix("1"), blockExact("911"))
        val cfg = CallConfig(defaultCallingCode = "81", blockHiddenNumbers = true, blockMode = BlockMode.REJECT)
        assertEquals(CallReason.EMERGENCY_NUMBER, engine.decide(call("112"), snap(cfg, rules)).reason)
        assertEquals(CallAction.ALLOW, engine.decide(call("911"), snap(cfg, rules)).action)
        // Platform-reported emergency numbers (SIM/network specific) are honoured even if unknown to us.
        val d = engine.decide(call("+819099990000", emergency = true), snap(cfg, listOf(blockExact("+819099990000"))))
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallerCategory.EMERGENCY, d.category)
    }

    @Test fun trustedContactsAreNeverBlockedAutomatically() {
        val cfg = CallConfig(
            defaultCallingCode = "81", blockMode = BlockMode.REJECT,
            countryFilter = CountryFilter(CountryFilterMode.ALLOW_ONLY_LISTED, setOf("44")),
            repeated = RepeatedCallConfig(true, 2, 10),
        )
        val rules = listOf(blockExact("+819012345678"), blockPrefix("+81"))
        val d = engine.decide(call("090-1234-5678", history = listOf(now - 1000)), snap(cfg, rules, setOf("+819012345678")))
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallReason.TRUSTED_CONTACT, d.reason)
        assertEquals(CallerCategory.TRUSTED, d.category)
    }

    @Test fun addressBookIsOnlyTrustedWhenOptedIn() {
        val rules = listOf(blockExact("+819012345678"))
        val off = engine.decide(call("+819012345678", book = true), snap(rules = rules))
        assertEquals(CallAction.SILENCE, off.action)
        val on = engine.decide(call("+819012345678", book = true), snap(CallConfig(defaultCallingCode = "81", trustAddressBook = true), rules))
        assertEquals(CallAction.ALLOW, on.action)
        assertEquals(CallReason.ADDRESS_BOOK_CONTACT, on.reason)
    }

    @Test fun hiddenNumbersFollowTheSetting() {
        assertEquals(CallReason.HIDDEN_NUMBER_ALLOWED, engine.decide(call(null, hidden = true), snap()).reason)
        assertEquals(CallAction.ALLOW, engine.decide(call(""), snap()).action)
        val block = CallConfig(defaultCallingCode = "81", blockHiddenNumbers = true)
        val d = engine.decide(call(null, hidden = true), snap(block))
        assertEquals(CallAction.SILENCE, d.action)
        assertEquals(CallReason.HIDDEN_NUMBER_BLOCKED, d.reason)
        val reject = engine.decide(call(null, hidden = true), snap(block.copy(blockMode = BlockMode.REJECT)))
        assertEquals(CallAction.REJECT, reject.action)
    }

    @Test fun blacklistBlocksUsingConfiguredMode() {
        val rules = listOf(blockExact("+819012345678"))
        assertEquals(CallAction.SILENCE, engine.decide(call("090-1234-5678"), snap(rules = rules)).action)
        val reject = engine.decide(call("090-1234-5678"), snap(CallConfig(defaultCallingCode = "81", blockMode = BlockMode.REJECT), rules))
        assertEquals(CallAction.REJECT, reject.action)
        assertEquals(CallReason.BLOCK_RULE_EXACT, reject.reason)
        assertEquals(CallerCategory.USER_BLOCKED, reject.category)
        assertTrue(reject.isBlocked)
    }

    @Test fun whitelistBeatsBlacklistAndCountryAndRepeatedRules() {
        val cfg = CallConfig(
            defaultCallingCode = "81",
            countryFilter = CountryFilter(CountryFilterMode.BLOCK_LISTED, setOf("81")),
            repeated = RepeatedCallConfig(true, 2, 10),
        )
        val rules = listOf(allowExact("+819012345678"), blockPrefix("+8190"))
        val d = engine.decide(call("+819012345678", history = listOf(now - 1000, now - 2000)), snap(cfg, rules))
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallReason.ALLOW_RULE_EXACT, d.reason)
    }

    @Test fun prefixRulesWork() {
        val rules = listOf(blockPrefix("+81120"), allowPrefix("+81120555"))
        assertEquals(CallReason.BLOCK_RULE_PREFIX, engine.decide(call("0120-111-222"), snap(rules = rules)).reason)
        assertEquals(CallReason.ALLOW_RULE_PREFIX, engine.decide(call("0120-555-222"), snap(rules = rules)).reason)
    }

    @Test fun countryBlockListMatchesCallingCode() {
        val cfg = CallConfig(defaultCallingCode = "81", countryFilter = CountryFilter(CountryFilterMode.BLOCK_LISTED, setOf("7", "234")))
        val ru = engine.decide(call("+7 912 345 6789"), snap(cfg))
        assertEquals(CallAction.SILENCE, ru.action)
        assertEquals(CallReason.COUNTRY_BLOCKED, ru.reason)
        assertEquals(CallerCategory.COUNTRY_POLICY, ru.category)
        assertEquals(CallAction.SILENCE, engine.decide(call("+234 803 123 4567"), snap(cfg)).action)
        assertEquals(CallAction.ALLOW, engine.decide(call("+44 20 7946 0958"), snap(cfg)).action)
        assertEquals(CallAction.ALLOW, engine.decide(call("090-1234-5678"), snap(cfg)).action)
    }

    @Test fun countryAllowOnlyListBlocksEverythingElse() {
        val cfg = CallConfig(defaultCallingCode = "81", countryFilter = CountryFilter(CountryFilterMode.ALLOW_ONLY_LISTED, setOf("81")))
        assertEquals(CallAction.ALLOW, engine.decide(call("090-1234-5678"), snap(cfg)).action)
        val us = engine.decide(call("+1 415 555 2671"), snap(cfg))
        assertEquals(CallAction.SILENCE, us.action)
        assertEquals(CallReason.COUNTRY_NOT_ALLOWED, us.reason)
        // Explicit allow rules and trusted contacts still win over the country policy.
        assertEquals(CallAction.ALLOW, engine.decide(call("+14155552671"), snap(cfg, listOf(allowExact("+14155552671")))).action)
        assertEquals(CallAction.ALLOW, engine.decide(call("+14155552671"), snap(cfg, trusted = setOf("+14155552671"))).action)
        // Short codes carry no country and are not affected.
        assertEquals(CallAction.ALLOW, engine.decide(call("12345"), snap(cfg)).action)
    }

    @Test fun countryAllowOnlyDoesNotGuessWhenRegionUnknown() {
        val cfg = CallConfig(defaultCallingCode = null, countryFilter = CountryFilter(CountryFilterMode.ALLOW_ONLY_LISTED, setOf("81")))
        assertEquals(CallAction.ALLOW, engine.decide(call("09012345678"), snap(cfg)).action)
    }

    @Test fun repeatedCallsAreDetectedWithinTheWindowOnly() {
        val cfg = CallConfig(defaultCallingCode = "81", repeated = RepeatedCallConfig(true, 3, 10))
        val minute = 60_000L
        val two = listOf(now - 1 * minute, now - 5 * minute)
        val d = engine.decide(call("+819012345678", history = two), snap(cfg))
        assertEquals(CallAction.SILENCE, d.action)
        assertEquals(CallReason.REPEATED_CALLER, d.reason)
        assertEquals(CallerCategory.REPEATED, d.category)

        val one = engine.decide(call("+819012345678", history = listOf(now - minute)), snap(cfg))
        assertEquals(CallAction.ALLOW, one.action)

        val old = engine.decide(call("+819012345678", history = listOf(now - 30 * minute, now - 20 * minute, now - 11 * minute)), snap(cfg))
        assertEquals(CallAction.ALLOW, old.action)

        val disabled = engine.decide(call("+819012345678", history = two), snap(cfg.copy(repeated = RepeatedCallConfig(false, 3, 10))))
        assertEquals(CallAction.ALLOW, disabled.action)
    }

    @Test fun unmatchedCallIsAllowedWithExplanation() {
        val d = engine.decide(call("+819012345678"), snap())
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallReason.NO_RULE_MATCHED, d.reason)
        assertEquals("+819012345678", d.canonicalNumber)
        assertFalse(d.explanation.isBlank())
    }

    @Test fun decisionsAreDeterministic() {
        val rules = listOf(blockPrefix("+8190"), allowPrefix("+81"))
        val first = engine.decide(call("+819012345678"), snap(rules = rules))
        repeat(50) { assertEquals(first, engine.decide(call("+819012345678"), snap(rules = rules))) }
    }

    // --- Processor: deadline & fail-open -------------------------------------------------

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }

    @After fun shutdown() { executor.shutdownNow() }

    private class FakeSource(
        private val snapshot: CallRulesSnapshot,
        private val loadDelayMillis: Long = 0,
        private val fail: Boolean = false,
    ) : CallDataSource {
        override fun loadRules(): CallRulesSnapshot {
            if (fail) throw IllegalStateException("db unavailable")
            if (loadDelayMillis > 0) Thread.sleep(loadDelayMillis)
            return snapshot
        }
        override fun lookup(canonical: String, rawNumber: String?) = CallLookup(false, false, emptyList())
    }

    @Test fun processorReturnsNormalDecision() {
        val p = CallScreeningProcessor(executor = executor, deadlineMillis = 1_000)
        val d = p.decide("090-1234-5678", false, now, FakeSource(snap(rules = listOf(blockExact("+819012345678")))))
        assertEquals(CallAction.SILENCE, d.action)
    }

    @Test fun processorFailsOpenWhenTooSlow() {
        val p = CallScreeningProcessor(executor = executor, deadlineMillis = 200)
        val started = System.nanoTime()
        val d = p.decide("+819012345678", false, now, FakeSource(snap(rules = listOf(blockExact("+819012345678"))), loadDelayMillis = 3_000))
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallReason.FAIL_OPEN, d.reason)
        assertTrue("took ${elapsedMs}ms", elapsedMs < 1_500)
    }

    @Test fun processorFailsOpenOnErrors() {
        val p = CallScreeningProcessor(executor = executor, deadlineMillis = 1_000)
        val d = p.decide("+819012345678", false, now, FakeSource(snap(), fail = true))
        assertEquals(CallAction.ALLOW, d.action)
        assertEquals(CallReason.FAIL_OPEN, d.reason)
    }

    @Test fun defaultDeadlineIsBelowAndroidsFiveSeconds() {
        assertTrue(CallScreeningProcessor.DEFAULT_DEADLINE_MILLIS < 5_000)
    }
}
