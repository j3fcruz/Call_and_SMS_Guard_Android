package com.patronhubdevs.callsmsguard.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NumberRuleDao {
    @Query("SELECT * FROM number_rules WHERE scope = :scope ORDER BY id DESC")
    fun observe(scope: String): Flow<List<NumberRuleEntity>>

    @Query("SELECT * FROM number_rules WHERE scope = :scope ORDER BY id DESC")
    fun list(scope: String): List<NumberRuleEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(rule: NumberRuleEntity): Long

    @Query("DELETE FROM number_rules WHERE id = :id")
    fun delete(id: Long)

    @Query("DELETE FROM number_rules")
    fun clear()
}

@Dao
interface ThreatRuleDao {
    @Query("SELECT * FROM threat_rules ORDER BY id DESC")
    fun observe(): Flow<List<ThreatRuleEntity>>

    @Query("SELECT * FROM threat_rules ORDER BY id DESC")
    fun list(): List<ThreatRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(rule: ThreatRuleEntity): Long

    @Query("UPDATE threat_rules SET enabled = :enabled WHERE id = :id")
    fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM threat_rules WHERE id = :id")
    fun delete(id: Long)

    @Query("DELETE FROM threat_rules")
    fun clear()
}

@Dao
interface TrustedContactDao {
    @Query("SELECT * FROM trusted_contacts ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<TrustedContactEntity>>

    @Query("SELECT * FROM trusted_contacts ORDER BY name COLLATE NOCASE")
    fun list(): List<TrustedContactEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(contact: TrustedContactEntity): Long

    @Query("DELETE FROM trusted_contacts WHERE id = :id")
    fun delete(id: Long)

    @Query("DELETE FROM trusted_contacts")
    fun clear()
}

@Dao
interface QuarantineDao {
    @Query("SELECT * FROM quarantine ORDER BY receivedAt DESC")
    fun observe(): Flow<List<QuarantineEntity>>

    @Query("SELECT * FROM quarantine ORDER BY receivedAt DESC")
    fun list(): List<QuarantineEntity>

    @Query("SELECT * FROM quarantine WHERE id = :id")
    fun get(id: Long): QuarantineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(message: QuarantineEntity): Long

    @Query("DELETE FROM quarantine WHERE id = :id")
    fun delete(id: Long)

    @Query("DELETE FROM quarantine")
    fun clear()

    @Query("SELECT COUNT(*) FROM quarantine")
    fun observeCount(): Flow<Int>
}

@Dao
interface CallRecordDao {
    @Query("SELECT timeMillis FROM call_records WHERE canonical = :canonical AND timeMillis >= :since")
    fun recentTimes(canonical: String, since: Long): List<Long>

    @Insert
    fun insert(record: CallRecordEntity): Long

    @Query("SELECT * FROM call_records ORDER BY timeMillis DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<CallRecordEntity>>

    @Query("DELETE FROM call_records WHERE timeMillis < :cutoff")
    fun pruneBefore(cutoff: Long)

    @Query("DELETE FROM call_records")
    fun clear()
}

@Dao
interface EventDao {
    @Insert
    fun insert(event: EventEntity): Long

    @Query("SELECT * FROM events ORDER BY timeMillis DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<EventEntity>>

    @Query("SELECT COUNT(*) FROM events WHERE type IN (:types) AND timeMillis >= :since")
    fun observeCount(types: List<String>, since: Long): Flow<Int>

    @Query("DELETE FROM events WHERE timeMillis < :cutoff")
    fun pruneBefore(cutoff: Long)

    @Query("DELETE FROM events")
    fun clear()
}

@Dao
interface SenderStatsDao {
    @Query("SELECT * FROM sender_stats WHERE senderKey = :key")
    fun get(key: String): SenderStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(stats: SenderStatsEntity)

    @Query("DELETE FROM sender_stats")
    fun clear()
}
