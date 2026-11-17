package com.patronhubdevs.callsmsguard.data

import com.patronhubdevs.callsmsguard.core.backup.BackupSnapshot
import com.patronhubdevs.callsmsguard.core.backup.QuarantinedMessage
import com.patronhubdevs.callsmsguard.core.backup.TrustedContact
import com.patronhubdevs.callsmsguard.core.call.CallRulesSnapshot
import com.patronhubdevs.callsmsguard.core.flow.CallRecord
import com.patronhubdevs.callsmsguard.core.flow.EventType
import com.patronhubdevs.callsmsguard.core.flow.GuardEvent
import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer
import com.patronhubdevs.callsmsguard.core.rules.AddressType
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import com.patronhubdevs.callsmsguard.core.sms.SmsReason
import com.patronhubdevs.callsmsguard.core.sms.SmsRulesSnapshot
import com.patronhubdevs.callsmsguard.core.threat.ScanResult
import com.patronhubdevs.callsmsguard.core.threat.SenderReputationCalculator
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.core.threat.ThreatRuleValidator
import com.patronhubdevs.callsmsguard.core.threat.ThreatScanner
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import com.patronhubdevs.callsmsguard.platform.SettingsStore
import com.patronhubdevs.callsmsguard.platform.SmsProviderGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class RuleScope { CALL, SMS }

data class EventRow(val id: Long, val type: EventType?, val timeMillis: Long, val title: String, val details: String?)

data class CallRow(val id: Long, val canonical: String, val timeMillis: Long, val action: String, val reason: String, val explanation: String)

/**
 * All persistence for the app. Methods are blocking and must not be called on the main thread;
 * the ViewModels wrap them in Dispatchers.IO. Validation lives here (backed by core logic) so the
 * UI only has to display the returned error text.
 */
class GuardRepository(
    private val db: GuardDatabase,
    private val settings: SettingsStore,
    private val provider: SmsProviderGateway,
    private val scanner: ThreatScanner = ThreatScanner(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // ---- Observation for the UI ---------------------------------------------------------

    fun observeRules(scope: RuleScope): Flow<List<NumberRule>> = db.numberRules().observe(scope.name).map { list -> list.map { it.toRule() } }
    fun observeThreatRules(): Flow<List<ThreatRule>> = db.threatRules().observe().map { list -> list.map { it.toRule() } }
    fun observeTrusted(): Flow<List<TrustedContact>> = db.trustedContacts().observe().map { list -> list.map { TrustedContact(it.id, it.name, it.canonical) } }
    fun observeQuarantine(): Flow<List<QuarantinedMessage>> = db.quarantine().observe().map { list -> list.map { it.toMessage() } }
    fun observeQuarantineCount(): Flow<Int> = db.quarantine().observeCount()
    fun observeEvents(limit: Int = 25): Flow<List<EventRow>> = db.events().observeRecent(limit).map { list -> list.map { it.toRow() } }
    fun observeCalls(limit: Int = 40): Flow<List<CallRow>> =
        db.callRecords().observeRecent(limit).map { list -> list.map { CallRow(it.id, it.canonical, it.timeMillis, it.action, it.reason, it.explanation) } }

    fun observeEventCount(types: List<EventType>, sinceMillis: Long): Flow<Int> = db.events().observeCount(types.map { it.name }, sinceMillis)

    // ---- Snapshots used by call screening and SMS delivery ------------------------------

    fun callSnapshot(): CallRulesSnapshot =
        CallRulesSnapshot(settings.get().callConfig(), db.numberRules().list(RuleScope.CALL.name).map { it.toRule() }, trustedKeys())

    fun smsSnapshot(): SmsRulesSnapshot = SmsRulesSnapshot(
        settings.get().smsConfig(),
        db.numberRules().list(RuleScope.SMS.name).map { it.toRule() },
        db.threatRules().list().map { it.toRule() },
        trustedKeys(),
    )

    private fun trustedKeys(): Set<String> = db.trustedContacts().list().map { it.canonical }.toSet()

    fun recentCallTimes(canonical: String, sinceMillis: Long): List<Long> =
        if (canonical.isEmpty()) emptyList() else db.callRecords().recentTimes(canonical, sinceMillis)

    // ---- Bookkeeping --------------------------------------------------------------------

    fun recordCall(r: CallRecord) {
        db.callRecords().insert(CallRecordEntity(0, r.canonicalNumber, r.timeMillis, r.action.name, r.reason.name, r.explanation))
    }

    fun recordEvent(e: GuardEvent) {
        db.events().insert(EventEntity(0, e.type.name, clock(), e.title, e.details))
    }

    fun senderStats(key: String): SenderStats =
        db.senderStats().get(key)?.let { SenderStats(it.total, it.quarantined, it.released, it.spam) } ?: SenderStats()

    fun recordSender(key: String, quarantined: Boolean) {
        val cur = db.senderStats().get(key) ?: SenderStatsEntity(key, 0, 0, 0, 0)
        db.senderStats().upsert(cur.copy(total = cur.total + 1, quarantined = cur.quarantined + if (quarantined) 1 else 0))
    }

    fun saveQuarantine(m: QuarantinedMessage): Long = db.quarantine().insert(m.toEntity().copy(id = 0))

    // ---- Rules --------------------------------------------------------------------------

    /** Returns an error message for the user, or null on success. */
    fun addNumberRule(scope: RuleScope, action: RuleAction, kind: MatchKind, raw: String, label: String?): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Enter a phone number${if (scope == RuleScope.SMS) " or sender name" else ""}."
        if (scope == RuleScope.CALL && trimmed.any { it.isLetter() }) return "Call rules need a phone number or prefix."
        val pattern = AddressNormalizer.canonicalPattern(trimmed, kind, settings.get().homeCallingCode)
            ?: return "That is not a usable ${if (kind == MatchKind.PREFIX) "prefix" else "number"}."
        val id = db.numberRules().insert(NumberRuleEntity(0, scope.name, action.name, kind.name, pattern, label?.trim()?.ifEmpty { null }, clock()))
        return if (id == -1L) "That rule already exists." else null
    }

    fun deleteNumberRule(id: Long) = db.numberRules().delete(id)

    fun addThreatRule(name: String, pattern: String, isRegex: Boolean, caseSensitive: Boolean, weight: Int): String? {
        ThreatRuleValidator.validate(pattern, isRegex, weight)?.let { return it }
        val label = name.trim().ifEmpty { pattern.take(30) }
        db.threatRules().insert(ThreatRuleEntity(0, label, pattern, isRegex, caseSensitive, weight, true))
        return null
    }

    fun setThreatRuleEnabled(id: Long, enabled: Boolean) = db.threatRules().setEnabled(id, enabled)
    fun deleteThreatRule(id: Long) = db.threatRules().delete(id)

    fun addTrusted(name: String, raw: String): String? {
        val address = AddressNormalizer.canonicalize(raw, settings.get().homeCallingCode)
        if (address.type != AddressType.NUMERIC) return "Enter a valid phone number."
        val label = name.trim().ifEmpty { raw.trim() }
        val id = db.trustedContacts().insert(TrustedContactEntity(0, label, address.key))
        return if (id == -1L) "That contact is already trusted." else null
    }

    fun deleteTrusted(id: Long) = db.trustedContacts().delete(id)

    // ---- Quarantine workflow (nothing here deletes without an explicit user action) -------

    /** Restores a message to the system inbox. Needs the SMS role; the quarantined copy is kept if that fails. */
    fun release(id: Long, allowSender: Boolean): String? {
        val q = db.quarantine().get(id) ?: return "That message no longer exists."
        val restored = provider.insert(q.sender, q.body, q.receivedAt, q.receivedAt)
        if (!restored) return "Could not restore the message. Set this app as your default SMS app first; it stays in quarantine until then."
        if (allowSender && q.senderKey.isNotEmpty()) {
            val pattern = q.senderKey
            db.numberRules().insert(NumberRuleEntity(0, RuleScope.SMS.name, RuleAction.ALLOW.name, MatchKind.EXACT.name, pattern, "Released from quarantine", clock()))
        }
        if (q.senderKey.isNotEmpty()) {
            val cur = db.senderStats().get(q.senderKey) ?: SenderStatsEntity(q.senderKey, 1, 1, 0, 0)
            db.senderStats().upsert(cur.copy(released = cur.released + 1))
        }
        db.quarantine().delete(id)
        recordEvent(GuardEvent(EventType.SMS_RELEASED, "Message released to inbox", "From ${q.sender.ifEmpty { "unknown sender" }}."))
        return null
    }

    fun markSpam(id: Long) {
        val q = db.quarantine().get(id) ?: return
        if (q.senderKey.isEmpty()) return
        val cur = db.senderStats().get(q.senderKey) ?: SenderStatsEntity(q.senderKey, 1, 1, 0, 0)
        db.senderStats().upsert(cur.copy(spam = cur.spam + 1))
    }

    fun blockSender(id: Long): String? {
        val q = db.quarantine().get(id) ?: return "That message no longer exists."
        if (q.senderKey.isEmpty()) return "This message has no sender to block."
        db.numberRules().insert(NumberRuleEntity(0, RuleScope.SMS.name, RuleAction.BLOCK.name, MatchKind.EXACT.name, q.senderKey, "Blocked from quarantine", clock()))
        return null
    }

    /** Permanent removal; only called after the user confirms. */
    fun deleteQuarantined(id: Long) = db.quarantine().delete(id)

    // ---- Manual scanning ----------------------------------------------------------------

    fun scan(text: String, sender: String?): ScanResult {
        val home = settings.get().homeCallingCode
        val rep = sender?.takeIf { it.isNotBlank() }?.let {
            val key = AddressNormalizer.canonicalize(it, home).key
            if (key.isEmpty()) null else SenderReputationCalculator.compute(senderStats(key))
        }
        return scanner.scan(text, db.threatRules().list().map { it.toRule() }, rep)
    }

    // ---- Backup / restore / maintenance -------------------------------------------------

    fun snapshot(): BackupSnapshot = BackupSnapshot(
        createdAtMillis = clock(),
        settings = settings.get(),
        callRules = db.numberRules().list(RuleScope.CALL.name).map { it.toRule() },
        smsRules = db.numberRules().list(RuleScope.SMS.name).map { it.toRule() },
        threatRules = db.threatRules().list().map { it.toRule() },
        trustedContacts = db.trustedContacts().list().map { TrustedContact(it.id, it.name, it.canonical) },
        quarantined = db.quarantine().list().map { it.toMessage() },
    )

    /** Replaces rules, trusted contacts, quarantine and settings atomically. Events and call history are kept. */
    fun restore(s: BackupSnapshot) {
        db.runInTransaction {
            db.numberRules().clear(); db.threatRules().clear(); db.trustedContacts().clear(); db.quarantine().clear()
            s.callRules.forEach { db.numberRules().insert(it.toEntity(RuleScope.CALL)) }
            s.smsRules.forEach { db.numberRules().insert(it.toEntity(RuleScope.SMS)) }
            s.threatRules.forEach { db.threatRules().insert(ThreatRuleEntity(it.id, it.name, it.pattern, it.isRegex, it.caseSensitive, it.weight, it.enabled)) }
            s.trustedContacts.forEach { db.trustedContacts().insert(TrustedContactEntity(it.id, it.name, it.canonical)) }
            s.quarantined.forEach { db.quarantine().insert(it.toEntity()) }
        }
        val current = settings.get()
        settings.update { s.settings.copy(lastCallRoleState = current.lastCallRoleState, lastSmsRoleState = current.lastSmsRoleState) }
    }

    /** Removes old call history and events. Quarantined messages are never pruned. */
    fun prune(retentionDays: Int) {
        val cutoff = clock() - retentionDays.coerceAtLeast(1) * 86_400_000L
        db.callRecords().pruneBefore(cutoff)
        db.events().pruneBefore(cutoff)
    }

    /** Everything the app stores locally; used by "delete all data". */
    fun clearEverything() {
        db.runInTransaction {
            db.numberRules().clear(); db.threatRules().clear(); db.trustedContacts().clear(); db.quarantine().clear()
            db.callRecords().clear(); db.events().clear(); db.senderStats().clear()
        }
    }

    // ---- Mapping ------------------------------------------------------------------------

    private fun NumberRuleEntity.toRule() = NumberRule(id, RuleAction.valueOf(action), MatchKind.valueOf(kind), pattern, label)

    private fun NumberRule.toEntity(scope: RuleScope) = NumberRuleEntity(id, scope.name, action.name, kind.name, pattern, label, clock())

    private fun ThreatRuleEntity.toRule() = ThreatRule(id, name, pattern, isRegex, caseSensitive, weight, enabled)

    private fun QuarantineEntity.toMessage() = QuarantinedMessage(
        id, sender, senderKey, body, receivedAt,
        runCatching { Verdict.valueOf(verdict) }.getOrDefault(Verdict.SUSPICIOUS), score,
        runCatching { SmsReason.valueOf(reason) }.getOrDefault(SmsReason.THREAT_CONTENT), explanation, findingsText,
    )

    private fun QuarantinedMessage.toEntity() = QuarantineEntity(id, sender, senderKey, body, receivedAtMillis, verdict.name, score, reason.name, explanation, findingsText)

    private fun EventEntity.toRow() = EventRow(id, runCatching { EventType.valueOf(type) }.getOrNull(), timeMillis, title, details)
}
