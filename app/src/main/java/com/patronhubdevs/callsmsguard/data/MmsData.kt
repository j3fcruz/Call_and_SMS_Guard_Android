package com.patronhubdevs.callsmsguard.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import com.patronhubdevs.callsmsguard.core.mms.MmsDirection
import com.patronhubdevs.callsmsguard.core.mms.MmsRecord
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.core.mms.MmsStore
import com.patronhubdevs.callsmsguard.platform.MmsAttachmentVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Entity(
    tableName = "mms_messages",
    indices = [Index(value = ["direction", "transactionId"], unique = true), Index("dateMillis")],
)
data class MmsMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val direction: String,
    val status: String,
    val address: String,
    val subject: String?,
    val text: String,
    val dateMillis: Long,
    val transactionId: String?,
    val contentLocation: String?,
    val expiresAtMillis: Long?,
    val sizeBytes: Long,
    val attempts: Int,
    val lastError: String?,
    val attachmentCount: Int,
)

/** Metadata only; the bytes live in an individually encrypted file named [fileKey]. */
@Entity(tableName = "mms_attachments", indices = [Index("messageId")])
data class MmsAttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: Long,
    val contentType: String,
    val name: String?,
    val sizeBytes: Long,
    val fileKey: String,
)

@Dao
interface MmsDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(message: MmsMessageEntity): Long

    @Update
    fun update(message: MmsMessageEntity)

    @Query("SELECT * FROM mms_messages WHERE id = :id")
    fun get(id: Long): MmsMessageEntity?

    @Query("SELECT * FROM mms_messages WHERE direction = :direction AND transactionId = :tid LIMIT 1")
    fun findByTransactionId(direction: String, tid: String): MmsMessageEntity?

    @Query("DELETE FROM mms_messages WHERE id = :id")
    fun delete(id: Long)

    @Query("SELECT * FROM mms_messages ORDER BY dateMillis ASC")
    fun observeAll(): Flow<List<MmsMessageEntity>>

    @Insert
    fun insertAttachment(attachment: MmsAttachmentEntity): Long

    @Query("SELECT * FROM mms_attachments WHERE messageId = :messageId ORDER BY id")
    fun attachments(messageId: Long): List<MmsAttachmentEntity>

    @Query("DELETE FROM mms_attachments WHERE messageId = :messageId")
    fun deleteAttachments(messageId: Long)

    @Query("DELETE FROM mms_messages")
    fun clearMessages()

    @Query("DELETE FROM mms_attachments")
    fun clearAttachments()
}

/**
 * Picture-message metadata lives in its own encrypted database file, opened with the same
 * Keystore-wrapped key as the main database. A separate file means adding MMS needs no migration of
 * the existing database, so existing rules, quarantine and history cannot be put at risk by it.
 */
@Database(entities = [MmsMessageEntity::class, MmsAttachmentEntity::class], version = 1, exportSchema = true)
abstract class MmsDatabase : RoomDatabase() {
    abstract fun mms(): MmsDao

    companion object {
        const val FILE_NAME = "guard_mms.db"

        fun open(context: Context, keyProvider: DatabaseKeyProvider): MmsDatabase {
            System.loadLibrary("sqlcipher")
            val key = keyProvider.getOrCreate()
            val passphrase = ("x'" + key.joinToString("") { "%02x".format(it) } + "'").toByteArray(Charsets.US_ASCII)
            key.fill(0)
            return Room.databaseBuilder(context.applicationContext, MmsDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        }

        fun deleteFiles(context: Context) {
            context.applicationContext.deleteDatabase(FILE_NAME)
        }
    }
}

data class AttachmentInfo(val id: Long, val messageId: Long, val contentType: String, val name: String?, val sizeBytes: Long, val fileKey: String)

internal fun MmsMessageEntity.toRecord() = MmsRecord(
    id, MmsDirection.valueOf(direction), MmsStatus.valueOf(status), address, subject, text, dateMillis, transactionId,
    contentLocation, expiresAtMillis, sizeBytes, attempts, lastError, attachmentCount,
)

internal fun MmsRecord.toEntity() = MmsMessageEntity(
    id, direction.name, status.name, address, subject, text, dateMillis, transactionId, contentLocation, expiresAtMillis,
    sizeBytes, attempts, lastError, attachmentCount,
)

/** Room-backed store used by the core MmsEngine. Blocking; called off the main thread. */
class RoomMmsStore(private val dao: MmsDao) : MmsStore {
    override fun findByTransactionId(direction: MmsDirection, transactionId: String): MmsRecord? =
        dao.findByTransactionId(direction.name, transactionId)?.toRecord()

    override fun insert(record: MmsRecord): Long {
        val id = dao.insert(record.toEntity().copy(id = 0))
        if (id != -1L) return id
        // A unique-index conflict means the same notification arrived concurrently: return the existing row.
        return record.transactionId?.let { dao.findByTransactionId(record.direction.name, it)?.id } ?: -1L
    }

    override fun update(record: MmsRecord) = dao.update(record.toEntity())
    override fun get(id: Long): MmsRecord? = dao.get(id)?.toRecord()

    override fun addAttachment(messageId: Long, contentType: String, name: String?, sizeBytes: Long, fileKey: String) {
        dao.insertAttachment(MmsAttachmentEntity(0, messageId, contentType, name, sizeBytes, fileKey))
    }

    override fun delete(id: Long) {
        dao.deleteAttachments(id)
        dao.delete(id)
    }
}

/** Read access for the UI. */
class MmsRepository(private val dao: MmsDao, private val vault: MmsAttachmentVault) {
    fun observeAll(): Flow<List<MmsRecord>> = dao.observeAll().map { list -> list.map { it.toRecord() } }

    fun attachments(messageId: Long): List<AttachmentInfo> =
        dao.attachments(messageId).map { AttachmentInfo(it.id, it.messageId, it.contentType, it.name, it.sizeBytes, it.fileKey) }

    /** Decrypts one attachment. Null if missing or unreadable. */
    fun loadBytes(attachment: AttachmentInfo): ByteArray? = try { vault.load(attachment.fileKey) } catch (e: Exception) { null }

    fun clearAll() {
        dao.clearAttachments()
        dao.clearMessages()
        vault.deleteEverything()
    }
}
