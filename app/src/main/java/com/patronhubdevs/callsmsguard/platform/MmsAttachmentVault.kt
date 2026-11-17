package com.patronhubdevs.callsmsguard.platform

import android.content.Context
import com.patronhubdevs.callsmsguard.core.mms.AttachmentVault
import com.patronhubdevs.callsmsguard.core.mms.MmsLimits
import com.patronhubdevs.callsmsguard.core.mms.MmsPart
import java.io.File
import java.io.IOException

/**
 * Attachments and outgoing PDUs are stored one file each, AES-256-GCM encrypted with a non-exportable
 * Android Keystore key (see [KeystoreCipher]); each file is bound to its own name so files cannot be
 * swapped. Size is bounded; nothing is kept in plain text except transiently in the cache scratch area.
 */
class MmsAttachmentVault(context: Context) : AttachmentVault {
    private val dir = File(context.noBackupFilesDir, "mms").apply { mkdirs() }
    private val cipher = KeystoreCipher("callsmsguard.mms.v1")

    private fun file(key: String) = SecureFile(File(dir, "$key.bin"), cipher, "mms:$key")

    override fun save(messageId: Long, index: Int, part: MmsPart): String {
        if (part.data.size > MmsLimits.MAX_PART_BYTES) throw IOException("Attachment is too large")
        val key = "m${messageId}_a$index"
        file(key).write(part.data)
        return key
    }

    /** Decrypts one attachment; null if the file is gone. Throws [SecureStorageException] if unreadable. */
    fun load(fileKey: String): ByteArray? = file(fileKey).read()

    override fun savePdu(messageId: Long, pdu: ByteArray) = file("m${messageId}_pdu").write(pdu)
    override fun loadPdu(messageId: Long): ByteArray? = file("m${messageId}_pdu").read()
    override fun deletePdu(messageId: Long) = file("m${messageId}_pdu").delete()

    override fun deleteAll(messageId: Long) {
        dir.listFiles { f -> f.name.startsWith("m${messageId}_") }?.forEach { it.delete() }
    }

    /** "Delete all local data". */
    fun deleteEverything() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun totalBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
}
