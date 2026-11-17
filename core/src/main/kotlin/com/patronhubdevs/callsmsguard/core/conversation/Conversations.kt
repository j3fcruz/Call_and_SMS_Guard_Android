package com.patronhubdevs.callsmsguard.core.conversation

import com.patronhubdevs.callsmsguard.core.rules.AddressNormalizer

/** One SMS thread or one MMS conversation, as seen by the merger (platform types stay out of core). */
data class ThreadInput(
    val address: String,
    val snippet: String,
    val lastDateMillis: Long,
    val unreadCount: Int,
    val messageCount: Int,
    val smsThreadId: Long?,
)

data class ConversationSummary(
    val key: String,
    val address: String,
    val snippet: String,
    val lastDateMillis: Long,
    val unreadCount: Int,
    val messageCount: Int,
    val smsThreadId: Long?,
    val hasMms: Boolean,
)

enum class ItemKind { SMS, MMS }

data class ConversationItem(
    val kind: ItemKind,
    val localId: Long,
    val dateMillis: Long,
    val incoming: Boolean,
    val text: String,
    val subject: String? = null,
    val attachmentCount: Int = 0,
    val statusNote: String? = null,
)

/**
 * Unified conversation model: SMS (from the system provider) and MMS (from the encrypted store) that
 * involve the same person land in ONE conversation, whatever format the number was written in.
 */
object ConversationMerger {
    fun key(address: String, defaultCallingCode: String?): String =
        address.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .map { part -> AddressNormalizer.canonicalize(part, defaultCallingCode).key.ifEmpty { "raw:" + part.lowercase() } }
            .sorted().joinToString(",")

    fun merge(sms: List<ThreadInput>, mms: List<ThreadInput>, defaultCallingCode: String?): List<ConversationSummary> {
        val out = LinkedHashMap<String, ConversationSummary>()
        fun add(t: ThreadInput, isMms: Boolean) {
            val k = key(t.address, defaultCallingCode)
            val cur = out[k]
            out[k] = if (cur == null) {
                ConversationSummary(k, t.address, t.snippet, t.lastDateMillis, t.unreadCount, t.messageCount, t.smsThreadId, isMms)
            } else {
                val newer = t.lastDateMillis > cur.lastDateMillis
                cur.copy(
                    snippet = if (newer) t.snippet else cur.snippet,
                    lastDateMillis = maxOf(cur.lastDateMillis, t.lastDateMillis),
                    unreadCount = cur.unreadCount + t.unreadCount,
                    messageCount = cur.messageCount + t.messageCount,
                    smsThreadId = cur.smsThreadId ?: t.smsThreadId,
                    hasMms = cur.hasMms || isMms,
                )
            }
        }
        sms.forEach { add(it, false) }
        mms.forEach { add(it, true) }
        return out.values.sortedByDescending { it.lastDateMillis }
    }

    fun items(sms: List<ConversationItem>, mms: List<ConversationItem>): List<ConversationItem> =
        (sms + mms).sortedWith(compareBy({ it.dateMillis }, { it.kind.ordinal }, { it.localId }))
}
