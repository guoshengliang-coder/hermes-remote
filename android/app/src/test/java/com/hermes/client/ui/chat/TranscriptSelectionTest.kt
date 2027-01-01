package com.hermes.client.ui.chat

import com.hermes.client.domain.*
import com.hermes.client.data.network.MessageDto
import com.hermes.client.ui.localization.AppLanguage
import org.junit.Assert.*
import org.junit.Test

class TranscriptSelectionTest {
    private fun history() = (1..10).flatMap {
        listOf(ChatMessage("q$it", Role.USER, "Question $it", serverId = it * 2L),
            ChatMessage("a$it", Role.ASSISTANT, "Answer $it", serverId = it * 2L + 1))
    }

    @Test fun rangesAndExportsContainOnlySelectedRows() {
        val rows = history()
        val turns = shareTurns(rows, false)
        val selection = TranscriptSelection(turns.filter { it.number in setOf(9, 7) })
        assertEquals("已选 2 轮 · 第 7、9 轮", selection.summary(AppLanguage.ZH))
        assertEquals("7–9", shareRange(listOf(7, 8, 9)))
        assertEquals(listOf("q7", "a7", "q9", "a9"), selection.messages.map { it.id })
        for (body in listOf(transcriptText(selection.messages),
            transcriptMarkdown("Chat excerpt", selection.messages, AppLanguage.EN, 0))) {
            assertTrue("Question 7" in body && "Answer 9" in body)
            assertFalse("Question 8" in body || "Answer 8" in body)
        }
        assertTrue(selection.matches(rows + ChatMessage("new", Role.USER, "new"), true))
        assertEquals(selection.messages, selection.linkRows(rows, false))
        assertNull(selection.linkRows(rows.drop(2), false))
        assertNull(selection.linkRows(rows + rows[12], false))
        assertFalse(selection.matches(rows.drop(2), false))
        assertFalse(selection.matches(rows.map { if (it.id == "a7") it.copy(text = "edited") else it }, false))
        assertTrue(selection.matches(rows.map { it.copy(id = "rest-${it.id}") }, false, persisted = true))
        assertFalse(selection.matches(rows.map { it.copy(serverId = null) }, false, persisted = true))
        assertFalse(selection.matches(rows.map { it.copy(serverId = it.serverId!! + 1) }, false, persisted = true))
    }

    @Test fun mappedHistoryRetainsMediaProvenanceAfterDisplayCleanup() {
        for (marker in listOf("--- Attached Context ---", "--- Context Warnings ---", COMPRESSION_SNAPSHOT_HEADER)) {
            val stored = listOf(
                MessageDto(id = 1, role = "user", content = "Q\n$marker\nprivate\nMEDIA:/tmp/hidden.pdf").toDomain(),
                MessageDto(id = 2, role = "assistant", content = "A").toDomain(),
            )
            assertTrue(stored.first().files.isNotEmpty())
            val display = stored.map { it.organizedForDisplay() }
            val selected = TranscriptSelection(shareTurns(display, false))
            assertEquals("Q", selected.messages.first().text)
            assertTrue(selected.messages.first().files.isEmpty())
            assertTrue(requireNotNull(selected.linkRows(stored, false)).first().files.isEmpty())
        }
    }

    @Test fun stripsPrivateContextBeforeExportsAndPublicMediaLookup() {
        val rows = listOf(
            ChatMessage("q", Role.USER, "Question\n--- Attached Context ---\nprivate", serverId = 1),
            ChatMessage("a", Role.ASSISTANT, "<think>private</think>Answer<think>internal", serverId = 2,
                images = listOf(ChatImage("private")), files = listOf(ChatFile("x", "private.csv"))),
            ChatMessage("q2", Role.USER, "unselected", serverId = 3),
            ChatMessage("a2", Role.ASSISTANT, "::preview{file=\"other.html\"}", serverId = 4),
        )
        val selected = TranscriptSelection(shareTurns(rows, false).take(1))
        val link = requireNotNull(selected.linkRows(rows, false)).mapNotNull(::publicTurn)
        for (body in listOf(selected.messages, link)) {
            assertEquals(listOf("Question", "Answer"), body.map { it.text })
            assertTrue(body.all { it.images.isEmpty() && it.files.isEmpty() })
        }
        assertFalse(shareTurns(rows.take(1) + rows[1].copy(text = "<think>private"), false).single().complete)
    }

    @Test fun incompleteTurnsKeepOrdinalsAndPrivateRowsStayOut() {
        val rows = listOf(
            ChatMessage("g", Role.ASSISTANT, "intro"),
            ChatMessage("q", Role.USER, "same"),
            ChatMessage("n", Role.USER, "note", displayKind = "model_switch"),
            ChatMessage("s", Role.SYSTEM, "private"),
            ChatMessage("h", Role.ASSISTANT, "hidden", displayKind = "hidden"),
            ChatMessage("a", Role.ASSISTANT, "first", thinking = "private",
                files = listOf(ChatFile("private", "private.txt")), deliveredFileIds = emptySet()),
            ChatMessage("b", Role.ASSISTANT, "second"),
            ChatMessage("q2", Role.USER, "same"),
            ChatMessage("a2", Role.ASSISTANT, "incomplete", interrupted = true),
            ChatMessage("q3", Role.USER, "third", delivery = DeliveryState.FAILED),
            ChatMessage("q4", Role.USER, "", files = listOf(ChatFile("x", "data.csv"))),
            ChatMessage("a4", Role.ASSISTANT, "tail"),
        )
        val turns = shareTurns(rows, true)
        assertEquals(listOf(true, false, false, false), turns.map { it.complete })
        assertEquals(listOf("q", "a", "b"), turns.first().rows.map { it.id })
        assertTrue(turns.first().rows.all { it.files.isEmpty() && it.thinking.isEmpty() })
        assertTrue(shareTurns(rows, false).last().complete)
        assertFalse(shareTurns(rows.dropLast(1), false).last().complete)
    }
}
