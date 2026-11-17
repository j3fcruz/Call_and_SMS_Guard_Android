package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.backup.QuarantinedMessage
import com.patronhubdevs.callsmsguard.core.call.CallAction
import com.patronhubdevs.callsmsguard.core.call.CallConfig
import com.patronhubdevs.callsmsguard.core.call.CallDataSource
import com.patronhubdevs.callsmsguard.core.call.CallLookup
import com.patronhubdevs.callsmsguard.core.call.CallReason
import com.patronhubdevs.callsmsguard.core.call.CallRulesSnapshot
import com.patronhubdevs.callsmsguard.core.call.CallScreeningProcessor
import com.patronhubdevs.callsmsguard.core.flow.CallFlow
import com.patronhubdevs.callsmsguard.core.flow.CallRecord
import com.patronhubdevs.callsmsguard.core.flow.ContactLookup
import com.patronhubdevs.callsmsguard.core.flow.EventType
import com.patronhubdevs.callsmsguard.core.flow.GuardEvent
import com.patronhubdevs.callsmsguard.core.flow.IncomingSmsHandler
import com.patronhubdevs.callsmsguard.core.flow.RoleWatch
import com.patronhubdevs.callsmsguard.core.flow.SenderStatsStore
import com.patronhubdevs.callsmsguard.core.flow.SmsNotifier
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleGateway
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.sms.SmsAction
import com.patronhubdevs.callsmsguard.core.sms.SmsConfig
import com.patronhubdevs.callsmsguard.core.sms.SmsReason
import com.patronhubdevs.callsmsguard.core.sms.SmsRulesSnapshot
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors

class FlowsTest {
    private val phishing = "URGENT: Your PayPal account has been suspended. Verify now: http://paypal-secure-login.xyz/verify"
    private val benign = "See you at 7?"

    private class Fakes(
        var rules: SmsRulesSnapshot = SmsRulesSnapshot(SmsConfig(defaultCallingCode = "81"), emptyList(), emptyList(), emptySet()),
        var inboxOk: Boolean = true,
        var quarantineOk: Boolean = true,
        var rulesThrow: Boolean = false,
    ) {
        val inbox = mutableListOf<Triple<String?, String, Long>>()
        val quarantined = mutableListOf<QuarantinedMessage>()
        val events = mutableListOf<GuardEvent>()
        val stats = mutableMapOf<String, SenderStats>()
        val notifications = mutableListOf<String>()

        fun handler(evaluator: com.patronhubdevs.callsmsguard.core.sms.SmsEvaluator? = null): IncomingSmsHandler {
            val statsStore = object : SenderStatsStore {
                override fun stats(senderKey: String) = stats[senderKey] ?: SenderStats()
                override fun record(senderKey: String, quarantined: Boolean) {
                    val s = stats[senderKey] ?: SenderStats()
                    stats[senderKey] = s.copy(total = s.total + 1, quarantined = s.quarantined + if (quarantined) 1 else 0)
                }
            }
            val notifier = object : SmsNotifier {
                override fun newMessage(sender: String?, body: String) { notifications.add("new:$sender") }
                override fun quarantined(sender: String?) { notifications.add("quarantined:$sender") }
            }
            val provider = com.patronhubdevs.callsmsguard.core.flow.SmsRulesProvider {
                if (rulesThrow) throw IllegalStateException("db closed")
                rules
            }
            val sink = com.patronhubdevs.callsmsguard.core.flow.QuarantineSink { m ->
                if (!quarantineOk) throw IllegalStateException("disk full")
                quarantined.add(m.copy(id = quarantined.size + 1L)); quarantined.size.toLong()
            }
            val writer = com.patronhubdevs.callsmsguard.core.flow.SmsInboxWriter { s, b, t, _ ->
                if (!inboxOk) false else { inbox.add(Triple(s, b, t)); true }
            }
            val evSink = com.patronhubdevs.callsmsguard.core.flow.EventSink { events.add(it) }
            val contacts = ContactLookup { false }
            return if (evaluator == null) IncomingSmsHandler(provider, statsStore, sink, writer, evSink, notifier, contacts)
            else IncomingSmsHandler(provider, statsStore, sink, writer, evSink, notifier, contacts, evaluator)
        }
    }

    @Test fun cleanMessageGoesToInboxAndNotifies() {
        val f = Fakes()
        val r = f.handler().handle("+819012345678", benign, 1_000)
        assertEquals(SmsAction.INBOX, r.action)
        assertTrue(r.storedInInbox)
        assertEquals(listOf(Triple<String?, String, Long>("+819012345678", benign, 1_000)), f.inbox)
        assertTrue(f.quarantined.isEmpty())
        assertEquals(listOf("new:+819012345678"), f.notifications)
        assertTrue(f.events.isEmpty())
        assertEquals(1, f.stats.getValue("+819012345678").total)
    }

    @Test fun phishingIsQuarantinedIntactWithExplanationAndNeverDeleted() {
        val f = Fakes()
        val r = f.handler().handle("+819012345678", phishing, 2_000)
        assertEquals(SmsAction.QUARANTINE, r.action)
        assertFalse(r.storedInInbox)
        assertNotNull(r.quarantineId)
        assertTrue(f.inbox.isEmpty())
        val q = f.quarantined.single()
        assertEquals(phishing, q.body) // stored verbatim
        assertEquals(2_000L, q.receivedAtMillis)
        assertTrue(q.findingsText.isNotBlank())
        assertEquals(SmsReason.THREAT_CONTENT, q.reason)
        assertEquals(EventType.SMS_QUARANTINED, f.events.single().type)
        assertEquals(listOf("quarantined:+819012345678"), f.notifications)
        assertEquals(1, f.stats.getValue("+819012345678").quarantined)
    }

    @Test fun trustedSenderWithSuspiciousContentIsDeliveredAndFlagged() {
        val f = Fakes()
        f.rules = f.rules.copy(trusted = setOf("+819012345678"))
        val r = f.handler().handle("090-1234-5678", phishing, 3_000)
        assertEquals(SmsAction.INBOX, r.action)
        assertTrue(r.storedInInbox)
        assertEquals(EventType.SMS_FLAGGED, f.events.single().type)
    }

    @Test fun quarantineFailureFallsBackToDeliveryNotLoss() {
        val f = Fakes(quarantineOk = false)
        val r = f.handler().handle("+819012345678", phishing, 4_000)
        assertTrue(r.storedInInbox)
        assertEquals(1, f.inbox.size)
        assertTrue(f.events.any { it.type == EventType.ERROR })
    }

    @Test fun inboxFailureKeepsMessageRecoverableInQuarantine() {
        val f = Fakes(inboxOk = false)
        val r = f.handler().handle("+819012345678", benign, 5_000)
        assertFalse(r.storedInInbox)
        assertNotNull(r.quarantineId)
        assertEquals(benign, f.quarantined.single().body)
        assertTrue(f.events.any { it.type == EventType.ERROR })
    }

    @Test fun sentTimestampIsPreservedForTheInbox() {
        val seen = mutableListOf<Long>()
        val handler = IncomingSmsHandler(
            { SmsRulesSnapshot(SmsConfig(), emptyList(), emptyList(), emptySet()) },
            object : SenderStatsStore { override fun stats(senderKey: String) = SenderStats(); override fun record(senderKey: String, quarantined: Boolean) {} },
            { 1L }, { _, _, _, sent -> seen.add(sent); true }, { }, object : SmsNotifier { override fun newMessage(sender: String?, body: String) {}; override fun quarantined(sender: String?) {} },
            { false },
        )
        handler.handle("+819012345678", benign, receivedAtMillis = 5_000, sentAtMillis = 4_000)
        assertEquals(listOf(4_000L), seen)
    }

    @Test fun totalStorageFailureDoesNotThrow() {
        val f = Fakes(inboxOk = false, quarantineOk = false)
        val r = f.handler().handle("+819012345678", benign, 6_000)
        assertFalse(r.storedInInbox)
        assertNull(r.quarantineId)
    }

    @Test fun evaluationErrorsFailSafeToInbox() {
        val f = Fakes()
        val r = f.handler { _, _, _ -> throw IllegalStateException("boom") }.handle("+819012345678", phishing, 7_000)
        assertTrue(r.storedInInbox)
        assertEquals(SmsReason.ENGINE_ERROR, r.decision!!.reason)
        assertEquals(phishing, f.inbox.single().second)
    }

    @Test fun ruleLoadingErrorsFailSafeToInbox() {
        val f = Fakes(rulesThrow = true)
        val r = f.handler().handle("+819012345678", phishing, 8_000)
        assertTrue(r.storedInInbox)
        assertTrue(f.events.any { it.type == EventType.ERROR })
    }

    @Test fun blockedSenderGoesToQuarantineNotTrash() {
        val f = Fakes()
        f.rules = f.rules.copy(senderRules = listOf(blockExact("a:scam co")))
        val r = f.handler().handle("SCAM CO", benign, 9_000)
        assertEquals(SmsAction.QUARANTINE, r.action)
        assertEquals(SmsReason.BLOCK_RULE_EXACT, f.quarantined.single().reason)
    }

    // --- Call flow ----------------------------------------------------------------------

    private val executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    @After fun shutdown() { executor.shutdownNow() }

    private class Source(val snapshot: CallRulesSnapshot) : CallDataSource {
        override fun loadRules() = snapshot
        override fun lookup(canonical: String, rawNumber: String?) = CallLookup(false, false, emptyList())
    }

    private fun callFlow(records: MutableList<CallRecord>, events: MutableList<GuardEvent>, deadline: Long = 1_000) =
        CallFlow(CallScreeningProcessor(executor = executor, deadlineMillis = deadline), { records.add(it) }, { events.add(it) })

    @Test fun blockedCallIsRecordedAndEventLogged() {
        val records = mutableListOf<CallRecord>(); val events = mutableListOf<GuardEvent>()
        val flow = callFlow(records, events)
        val src = Source(CallRulesSnapshot(CallConfig(defaultCallingCode = "81"), listOf<NumberRule>(blockExact("+819012345678")), emptySet()))
        val d = flow.decide("090-1234-5678", false, 10_000, src)
        assertEquals(CallAction.SILENCE, d.action)
        flow.record(d, 10_000)
        assertEquals(CallAction.SILENCE, records.single().action)
        assertEquals("+819012345678", records.single().canonicalNumber)
        assertEquals(EventType.CALL_SILENCED, events.single().type)
    }

    @Test fun allowedCallsAreLoggedForRepeatDetectionButCreateNoEvent() {
        val records = mutableListOf<CallRecord>(); val events = mutableListOf<GuardEvent>()
        val flow = callFlow(records, events)
        val d = flow.decide("+819012345678", false, 11_000, Source(CallRulesSnapshot(CallConfig(), emptyList(), emptySet())))
        flow.record(d, 11_000)
        assertEquals(1, records.size)
        assertTrue(events.isEmpty())
    }

    @Test fun failOpenIsVisibleToTheUser() {
        val records = mutableListOf<CallRecord>(); val events = mutableListOf<GuardEvent>()
        val flow = callFlow(records, events, deadline = 100)
        val slow = object : CallDataSource {
            override fun loadRules(): CallRulesSnapshot { Thread.sleep(2_000); return CallRulesSnapshot(CallConfig(), emptyList(), emptySet()) }
            override fun lookup(canonical: String, rawNumber: String?) = CallLookup(false, false, emptyList())
        }
        val d = flow.decide("+819012345678", false, 12_000, slow)
        assertEquals(CallReason.FAIL_OPEN, d.reason)
        flow.record(d, 12_000)
        assertEquals(EventType.CALL_FAIL_OPEN, events.single().type)
    }

    @Test fun bookkeepingFailuresNeverBreakScreening() {
        val flow = CallFlow(CallScreeningProcessor(executor = executor, deadlineMillis = 1_000), { throw IllegalStateException("db") }, { throw IllegalStateException("db") })
        val src = Source(CallRulesSnapshot(CallConfig(defaultCallingCode = "81"), listOf(blockExact("+819012345678")), emptySet()))
        flow.record(flow.decide("+819012345678", false, 1, src), 1) // must not throw
    }

    // --- Role watch ---------------------------------------------------------------------

    private fun gateway(call: RoleState, sms: RoleState) = object : RoleGateway {
        override fun state(capability: Capability) = if (capability == Capability.SMS) sms else call
    }

    @Test fun roleRevocationProducesAnEvent() {
        val r = RoleWatch.observe(gateway(RoleState.NOT_HELD, RoleState.HELD), lastCall = RoleState.HELD.ordinal, lastSms = RoleState.HELD.ordinal)
        assertEquals(RoleState.NOT_HELD, r.callState)
        assertEquals(listOf(EventType.ROLE_REVOKED), r.events.map { it.type })
        assertTrue(r.events.single().title.startsWith("Call"))
    }

    @Test fun roleGrantProducesAnEventAndFirstObservationDoesNot() {
        val granted = RoleWatch.observe(gateway(RoleState.HELD, RoleState.NOT_HELD), lastCall = RoleState.NOT_HELD.ordinal, lastSms = RoleState.NOT_HELD.ordinal)
        assertEquals(listOf(EventType.ROLE_GRANTED), granted.events.map { it.type })
        val first = RoleWatch.observe(gateway(RoleState.HELD, RoleState.HELD), lastCall = -1, lastSms = -1)
        assertTrue(first.events.isEmpty())
    }

    @Test fun unchangedRolesProduceNoEvents() {
        val r = RoleWatch.observe(gateway(RoleState.HELD, RoleState.NOT_HELD), RoleState.HELD.ordinal, RoleState.NOT_HELD.ordinal)
        assertTrue(r.events.isEmpty())
    }
}
