package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.conversation.ConversationItem
import com.patronhubdevs.callsmsguard.core.conversation.ConversationMerger
import com.patronhubdevs.callsmsguard.core.conversation.ItemKind
import com.patronhubdevs.callsmsguard.core.conversation.ThreadInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    @Test fun smsAndMmsWithTheSamePersonShareOneConversationWhateverTheNumberFormat() {
        val sms = listOf(ThreadInput("090-1234-5678", "see you", 1_000, 1, 5, 42L))
        val mms = listOf(ThreadInput("+81 90 1234 5678", "[photo]", 2_000, 2, 1, null))
        val merged = ConversationMerger.merge(sms, mms, "81")
        assertEquals(1, merged.size)
        val c = merged.single()
        assertEquals("[photo]", c.snippet) // newest wins
        assertEquals(6, c.messageCount); assertEquals(3, c.unreadCount)
        assertEquals(42L, c.smsThreadId); assertTrue(c.hasMms)
        assertEquals("090-1234-5678", c.address)
    }

    @Test fun differentPeopleStayApartAndAreSortedNewestFirst() {
        val merged = ConversationMerger.merge(
            listOf(ThreadInput("+15551110000", "a", 10, 0, 1, 1L), ThreadInput("+15552220000", "b", 30, 0, 1, 2L)),
            listOf(ThreadInput("+15553330000", "c", 20, 0, 1, null)), null,
        )
        assertEquals(listOf("b", "c", "a"), merged.map { it.snippet })
        assertFalse(merged.first { it.snippet == "a" }.hasMms)
    }

    @Test fun groupConversationsMatchRegardlessOfRecipientOrder() {
        assertEquals(ConversationMerger.key("+15551110000, +15552220000", null), ConversationMerger.key("+15552220000,+15551110000", null))
        assertFalse(ConversationMerger.key("+15551110000", null) == ConversationMerger.key("+15551110000,+15552220000", null))
    }

    @Test fun alphanumericSendersMergeCaseInsensitively() {
        val m = ConversationMerger.merge(listOf(ThreadInput("MyBank", "x", 1, 0, 1, 1L)), listOf(ThreadInput("mybank", "y", 2, 0, 1, null)), "81")
        assertEquals(1, m.size)
    }

    @Test fun itemsInterleaveByTimeWithAStableOrder() {
        val sms = listOf(ConversationItem(ItemKind.SMS, 1, 100, true, "a"), ConversationItem(ItemKind.SMS, 2, 300, false, "c"))
        val mms = listOf(ConversationItem(ItemKind.MMS, 7, 200, true, "b", attachmentCount = 2), ConversationItem(ItemKind.MMS, 8, 300, true, "d"))
        val items = ConversationMerger.items(sms, mms)
        assertEquals(listOf("a", "b", "c", "d"), items.map { it.text })
        assertEquals(ConversationMerger.items(sms, mms), ConversationMerger.items(sms.reversed(), mms.reversed()))
    }
}
