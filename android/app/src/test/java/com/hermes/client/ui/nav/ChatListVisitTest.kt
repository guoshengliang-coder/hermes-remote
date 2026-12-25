package com.hermes.client.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListVisitTest {
    @Test fun readOnlyAndUnrelatedEntriesDoNotReveal() {
        val visit = ChatListVisit()
        visit.open("chat")
        visit.back("chat", emptyList())
        assertTrue(visit.returnedSendIds.isEmpty())
        visit.open("chat")
        visit.back("other-entry", listOf("send"))
        assertTrue(visit.returnedSendIds.isEmpty())
    }

    @Test fun onlyTheMatchingEntryCanReturnOnceAndLeavingCancelsIt() {
        val visit = ChatListVisit()
        visit.open("first")
        visit.open("second")
        visit.back("second", listOf("latest"))
        assertEquals(listOf("latest"), visit.returnedSendIds)
        visit.clear()
        visit.back("second", listOf("latest"))
        assertTrue(visit.returnedSendIds.isEmpty())
        visit.open("third")
        visit.back("third", listOf("pending"))
        visit.open("fourth")
        assertTrue(visit.returnedSendIds.isEmpty())
    }
}
