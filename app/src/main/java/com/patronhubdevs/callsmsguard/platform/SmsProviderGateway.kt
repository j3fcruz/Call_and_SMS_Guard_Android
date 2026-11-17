package com.patronhubdevs.callsmsguard.platform

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import com.patronhubdevs.callsmsguard.core.flow.SmsInboxWriter

data class SmsThread(
    val threadId: Long,
    val address: String,
    val snippet: String,
    val lastDateMillis: Long,
    val unreadCount: Int,
    val messageCount: Int,
)

data class SmsRow(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val dateMillis: Long,
    val type: Int,
    val read: Boolean,
) {
    val isIncoming: Boolean get() = type == Telephony.Sms.MESSAGE_TYPE_INBOX
    val isFailed: Boolean get() = type == Telephony.Sms.MESSAGE_TYPE_FAILED
}

/**
 * Access to the system SMS provider. Writing requires this app to be the default SMS app; every
 * call fails safely (returns false/empty) when it is not. The provider is the source of truth for
 * delivered messages so they survive switching to another SMS app. It is managed by Android and is
 * not encrypted by this app; only quarantined messages live in the app's encrypted database.
 */
class SmsProviderGateway(private val context: Context) : SmsInboxWriter {
    private val resolver get() = context.contentResolver

    override fun insert(sender: String?, body: String, receivedAtMillis: Long, sentAtMillis: Long): Boolean {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, sender.orEmpty())
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, receivedAtMillis)
            put(Telephony.Sms.DATE_SENT, sentAtMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
        }
        return resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) != null
    }

    /** Newest-first conversation summaries (bounded). Empty if the provider cannot be read. */
    fun conversations(rowLimit: Int = 5000): List<SmsThread> {
        class Acc(val address: String, val snippet: String, val last: Long) { var unread = 0; var count = 0 }
        val projection = arrayOf(
            Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
            Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ,
        )
        val threads = LinkedHashMap<Long, Acc>()
        try {
            resolver.query(Telephony.Sms.CONTENT_URI, projection, null, null, "${Telephony.Sms.DATE} DESC")?.use { c ->
                val iThread = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
                val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val iType = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val iRead = c.getColumnIndexOrThrow(Telephony.Sms.READ)
                var rows = 0
                while (c.moveToNext() && rows < rowLimit) {
                    rows++
                    val id = c.getLong(iThread)
                    val acc = threads.getOrPut(id) {
                        Acc(c.getString(iAddr).orEmpty(), c.getString(iBody).orEmpty().take(120), c.getLong(iDate))
                    }
                    acc.count++
                    if (c.getInt(iType) == Telephony.Sms.MESSAGE_TYPE_INBOX && c.getInt(iRead) == 0) acc.unread++
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return threads.map { (id, a) -> SmsThread(id, a.address, a.snippet, a.last, a.unread, a.count) }
    }

    /** Messages of one thread, oldest first. */
    fun messages(threadId: Long): List<SmsRow> {
        val projection = arrayOf(
            Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
            Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ,
        )
        val out = ArrayList<SmsRow>()
        try {
            resolver.query(
                Telephony.Sms.CONTENT_URI, projection, "${Telephony.Sms.THREAD_ID} = ?", arrayOf(threadId.toString()),
                "${Telephony.Sms.DATE} ASC",
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(Telephony.Sms._ID)
                val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val iType = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val iRead = c.getColumnIndexOrThrow(Telephony.Sms.READ)
                while (c.moveToNext()) {
                    out.add(SmsRow(c.getLong(iId), threadId, c.getString(iAddr).orEmpty(), c.getString(iBody).orEmpty(), c.getLong(iDate), c.getInt(iType), c.getInt(iRead) != 0))
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    fun markThreadRead(threadId: Long) {
        try {
            val values = ContentValues().apply { put(Telephony.Sms.READ, 1); put(Telephony.Sms.SEEN, 1) }
            resolver.update(Telephony.Sms.CONTENT_URI, values, "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0", arrayOf(threadId.toString()))
        } catch (e: Exception) {
            // Not the default SMS app: nothing to do.
        }
    }

    /** User-initiated deletion of one message from the system inbox. */
    fun deleteMessage(id: Long): Boolean = try {
        resolver.delete(Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, id.toString()), null, null) > 0
    } catch (e: Exception) {
        false
    }

    /** User-initiated deletion of a whole conversation. */
    fun deleteThread(threadId: Long): Boolean = try {
        resolver.delete(Telephony.Sms.CONTENT_URI, "${Telephony.Sms.THREAD_ID} = ?", arrayOf(threadId.toString())) > 0
    } catch (e: Exception) {
        false
    }

    /** Stores a message about to be sent in the outbox and returns its URI. */
    fun insertOutgoing(address: String, body: String, nowMillis: Long): Uri? = try {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, nowMillis)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            put(Telephony.Sms.THREAD_ID, Telephony.Threads.getOrCreateThreadId(context, address))
        }
        resolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
    } catch (e: Exception) {
        null
    }

    fun setMessageType(uri: Uri, type: Int) {
        try {
            resolver.update(uri, ContentValues().apply { put(Telephony.Sms.TYPE, type) }, null, null)
        } catch (e: Exception) {
            // best effort
        }
    }

    fun threadIdFor(address: String): Long? = try {
        Telephony.Threads.getOrCreateThreadId(context, address)
    } catch (e: Exception) {
        null
    }
}
