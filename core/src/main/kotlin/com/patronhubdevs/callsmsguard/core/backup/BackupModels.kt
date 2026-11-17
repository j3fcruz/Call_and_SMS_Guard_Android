package com.patronhubdevs.callsmsguard.core.backup

import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.core.settings.AppSettingsCodec
import com.patronhubdevs.callsmsguard.core.sms.SmsReason
import com.patronhubdevs.callsmsguard.core.threat.Finding
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.core.threat.Verdict

data class TrustedContact(val id: Long, val name: String, val canonical: String)

data class QuarantinedMessage(
    val id: Long,
    val sender: String,
    val senderKey: String,
    val body: String,
    val receivedAtMillis: Long,
    val verdict: Verdict,
    val score: Int,
    val reason: SmsReason,
    val explanation: String,
    /** Pre-rendered findings (see [FindingsFormatter]). */
    val findingsText: String,
)

object FindingsFormatter {
    fun format(findings: List<Finding>): String = findings.joinToString("\n") { f ->
        val sign = if (f.weight >= 0) "+" else ""
        buildString {
            append("$sign${f.weight}  ${f.title}: ${f.explanation}")
            f.evidence?.let { append("  [$it]") }
        }
    }
}

/** Everything the user can export. The system SMS inbox and call history are not part of it. */
data class BackupSnapshot(
    val createdAtMillis: Long,
    val settings: AppSettings,
    val callRules: List<NumberRule>,
    val smsRules: List<NumberRule>,
    val threatRules: List<ThreatRule>,
    val trustedContacts: List<TrustedContact>,
    val quarantined: List<QuarantinedMessage>,
)

object BackupCodec {
    private const val MAGIC = 0x50484753 // "PHGS"
    private const val VERSION = 1

    fun encode(s: BackupSnapshot): ByteArray {
        val w = BinaryWriter()
        w.int(MAGIC)
        w.int(VERSION)
        w.long(s.createdAtMillis)
        AppSettingsCodec.write(w, s.settings)
        writeRules(w, s.callRules)
        writeRules(w, s.smsRules)
        w.int(s.threatRules.size)
        for (t in s.threatRules) {
            w.long(t.id); w.string(t.name); w.string(t.pattern); w.bool(t.isRegex)
            w.bool(t.caseSensitive); w.int(t.weight); w.bool(t.enabled)
        }
        w.int(s.trustedContacts.size)
        for (c in s.trustedContacts) { w.long(c.id); w.string(c.name); w.string(c.canonical) }
        w.int(s.quarantined.size)
        for (q in s.quarantined) {
            w.long(q.id); w.string(q.sender); w.string(q.senderKey); w.string(q.body); w.long(q.receivedAtMillis)
            w.int(q.verdict.ordinal); w.int(q.score); w.int(q.reason.ordinal); w.string(q.explanation); w.string(q.findingsText)
        }
        return w.toByteArray()
    }

    fun decode(bytes: ByteArray): BackupSnapshot {
        val r = BinaryReader(bytes)
        if (r.int() != MAGIC) throw BackupFormatException("Not a backup payload")
        val version = r.int()
        if (version != VERSION) throw BackupFormatException("Unsupported backup version $version")
        val created = r.long()
        val settings = AppSettingsCodec.read(r)
        val callRules = readRules(r)
        val smsRules = readRules(r)
        val threat = List(r.count(30)) {
            ThreatRule(r.long(), r.requireString(), r.requireString(), r.bool(), r.bool(), r.int(), r.bool())
        }
        val trusted = List(r.count(20)) { TrustedContact(r.long(), r.requireString(), r.requireString()) }
        val quarantined = List(r.count(60)) {
            QuarantinedMessage(
                id = r.long(), sender = r.requireString(), senderKey = r.requireString(), body = r.requireString(),
                receivedAtMillis = r.long(),
                verdict = Verdict.entries.getOrNull(r.int()) ?: throw BackupFormatException("Bad verdict"),
                score = r.int(),
                reason = SmsReason.entries.getOrNull(r.int()) ?: throw BackupFormatException("Bad reason"),
                explanation = r.requireString(), findingsText = r.requireString(),
            )
        }
        return BackupSnapshot(created, settings, callRules, smsRules, threat, trusted, quarantined)
    }

    private fun writeRules(w: BinaryWriter, rules: List<NumberRule>) {
        w.int(rules.size)
        for (r in rules) { w.long(r.id); w.int(r.action.ordinal); w.int(r.kind.ordinal); w.string(r.pattern); w.string(r.label) }
    }

    private fun readRules(r: BinaryReader): List<NumberRule> = List(r.count(24)) {
        NumberRule(
            id = r.long(),
            action = RuleAction.entries.getOrNull(r.int()) ?: throw BackupFormatException("Bad rule action"),
            kind = MatchKind.entries.getOrNull(r.int()) ?: throw BackupFormatException("Bad rule kind"),
            pattern = r.requireString(),
            label = r.string(),
        )
    }
}
