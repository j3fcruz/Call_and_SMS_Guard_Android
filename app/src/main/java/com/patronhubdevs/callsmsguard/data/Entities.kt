package com.patronhubdevs.callsmsguard.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** scope is "CALL" or "SMS"; action/kind are the core enum names. */
@Entity(
    tableName = "number_rules",
    indices = [Index(value = ["scope", "action", "kind", "pattern"], unique = true)],
)
data class NumberRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scope: String,
    val action: String,
    val kind: String,
    val pattern: String,
    val label: String?,
    val createdAt: Long,
)

@Entity(tableName = "threat_rules")
data class ThreatRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val pattern: String,
    val isRegex: Boolean,
    val caseSensitive: Boolean,
    val weight: Int,
    val enabled: Boolean,
)

@Entity(tableName = "trusted_contacts", indices = [Index(value = ["canonical"], unique = true)])
data class TrustedContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val canonical: String,
)

/** Messages held for review. Rows are only ever removed by an explicit user action. */
@Entity(tableName = "quarantine", indices = [Index("receivedAt")])
data class QuarantineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val senderKey: String,
    val body: String,
    val receivedAt: Long,
    val verdict: String,
    val score: Int,
    val reason: String,
    val explanation: String,
    val findingsText: String,
)

@Entity(tableName = "call_records", indices = [Index("canonical"), Index("timeMillis")])
data class CallRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val canonical: String,
    val timeMillis: Long,
    val action: String,
    val reason: String,
    val explanation: String,
)

@Entity(tableName = "events", indices = [Index("timeMillis")])
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val timeMillis: Long,
    val title: String,
    val details: String?,
)

@Entity(tableName = "sender_stats")
data class SenderStatsEntity(
    @PrimaryKey val senderKey: String,
    val total: Int,
    val quarantined: Int,
    val released: Int,
    val spam: Int,
)
