package com.patronhubdevs.callsmsguard.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.patronhubdevs.callsmsguard.platform.KeystoreCipher
import com.patronhubdevs.callsmsguard.platform.SecureFile
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.security.SecureRandom

@Database(
    entities = [
        NumberRuleEntity::class,
        ThreatRuleEntity::class,
        TrustedContactEntity::class,
        QuarantineEntity::class,
        CallRecordEntity::class,
        EventEntity::class,
        SenderStatsEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class GuardDatabase : RoomDatabase() {
    abstract fun numberRules(): NumberRuleDao
    abstract fun threatRules(): ThreatRuleDao
    abstract fun trustedContacts(): TrustedContactDao
    abstract fun quarantine(): QuarantineDao
    abstract fun callRecords(): CallRecordDao
    abstract fun events(): EventDao
    abstract fun senderStats(): SenderStatsDao

    companion object {
        const val FILE_NAME = "guard.db"

        /**
         * Opens the encrypted database. The 256-bit key is random, generated on first use, and kept
         * only as ciphertext wrapped by a non-exportable Android Keystore key. SQLCipher gets it in
         * raw-key form, so no passphrase-derivation step slows opening.
         */
        fun open(context: Context, keyProvider: DatabaseKeyProvider): GuardDatabase {
            System.loadLibrary("sqlcipher")
            val key = keyProvider.getOrCreate()
            val passphrase = ("x'" + key.joinToString("") { "%02x".format(it) } + "'").toByteArray(Charsets.US_ASCII)
            key.fill(0)
            return Room.databaseBuilder(context.applicationContext, GuardDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        }

        fun deleteFiles(context: Context) {
            context.applicationContext.deleteDatabase(FILE_NAME)
        }
    }
}

/** Creates and stores the database key. Throws SecureStorageException if it can no longer be read. */
class DatabaseKeyProvider(context: Context) {
    private val file = SecureFile(
        File(context.noBackupFilesDir, "db.key"),
        KeystoreCipher("callsmsguard.dbkey.v1"),
        "database-key",
    )

    fun getOrCreate(): ByteArray {
        file.read()?.let { return it }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        file.write(key)
        return key
    }

    fun reset() = file.delete()
}
