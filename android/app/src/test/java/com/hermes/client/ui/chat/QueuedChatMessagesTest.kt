package com.hermes.client.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueuedChatMessagesTest {
    private val first = QueuedChatMessage("b", "Follow-up B", emptyList())
    private val second = QueuedChatMessage("c", "Follow-up C", emptyList())

    @Test fun naturalCompletionTakesMessagesInOrder() {
        val queue = QueuedChatMessages(messages = listOf(first, second))
        assertEquals(first, queue.next)
        assertEquals(second, queue.remove(first.id).next)
    }

    @Test fun forcingLaterMessagePreservesHead() {
        val queue = QueuedChatMessages(messages = listOf(first, second), forceId = second.id)
        assertEquals(second, queue.next)
        assertEquals(first, queue.remove(second.id).next)
    }

    @Test fun ordinaryStopPausesEveryWaitingMessage() {
        val queue = QueuedChatMessages(messages = listOf(first, second), paused = true)
        assertNull(queue.next)
        assertEquals(listOf(first, second), queue.messages)
    }
    @Test fun clearingPausedQueueLetsNewMessagesRun() {
        val empty = QueuedChatMessages(messages = listOf(first), paused = true).remove(first.id)
        assertEquals(second, empty.copy(messages = listOf(second)).next)
    }

    @Test fun stopInFlightPreventsAutomaticDispatch() {
        val queue = QueuedChatMessages(messages = listOf(first, second), forceId = second.id, stopping = true)
        assertNull(queue.next)
    }
}
