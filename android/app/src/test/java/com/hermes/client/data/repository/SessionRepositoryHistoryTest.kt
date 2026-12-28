package com.hermes.client.data.repository

import com.hermes.client.data.network.HermesRestApi
import com.hermes.client.data.network.MessageDto
import com.hermes.client.data.network.MessageOrder
import com.hermes.client.domain.Role
import io.mockk.mockk
import io.mockk.every
import io.mockk.coEvery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * History used to drop every role="tool" row before mapping, so a rebuilt turn had calls without
 * outcomes while the live turn had both. The rows are still not turns, but they are joined back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRepositoryHistoryTest {
    @Test fun linkRechecksEveryPageAndRejectsChangedBoundaries() = runTest {
        val rest = mockk<HermesRestApi>()
        val rows = (1..503).map { MessageDto(id = it, role = "user", content = "Question $it") }
        coEvery { rest.messagesRaw("s", "profile", "mac", 100, any(), MessageOrder.OLDEST, true) } answers { arg<Int>(4).toString() }
        coEvery { rest.messagesRaw("s", "profile", "mac", 100, 0, MessageOrder.LATEST, true) } returns "tail"
        every { rest.parseMessages("tail") } returns rows.takeLast(100)
        for (offset in 0..400 step 100) every { rest.parseMessages(offset.toString()) } returns rows.drop(offset).take(100)
        every { rest.parseMessages("500") } returns rows.drop(500)
        val repository = SessionRepository(rest, this)
        val all = repository.linkHistory("s", "profile", "mac")
        assertEquals(rows.map { it.content }, all.map { it.text })
        every { rest.parseMessages("500") } returnsMany listOf(rows.drop(500), rows.drop(501))
        assertTrue(runCatching { repository.linkHistory("s", "profile", "mac") }.isFailure)
        every { rest.parseMessages("500") } returns rows.drop(499)
        assertTrue(runCatching { repository.linkHistory("s", "profile", "mac") }.isFailure)
    }

    @Test fun runningLinkStopsAtInitialTailButRejectsEdits() = runTest {
        val rest = mockk<HermesRestApi>()
        val rows = (1..105).map { MessageDto(id = it, role = "user", content = "Question $it") }
        coEvery { rest.messagesRaw("s", "profile", "mac", 100, any(), MessageOrder.OLDEST, true) } answers { arg<Int>(4).toString() }
        coEvery { rest.messagesRaw("s", "profile", "mac", 100, 0, MessageOrder.LATEST, true) } returns "tail"
        every { rest.parseMessages("tail") } returns rows.take(102).takeLast(100)
        every { rest.parseMessages("0") } returns rows.take(100)
        every { rest.parseMessages("100") } returns rows.drop(100)
        val repository = SessionRepository(rest, this)
        assertEquals(102, repository.linkHistory("s", "profile", "mac", freezeTail = true).size)
        every { rest.parseMessages("100") } returns rows.drop(100).map { it.copy(content = "changed") }
        assertTrue(runCatching { repository.linkHistory("s", "profile", "mac", freezeTail = true) }.isFailure)
    }

    private fun calls(json: String): JsonElement = Json.parseToJsonElement(json)

    @Test fun historyJoinsToolResultRowsOntoTheAssistantTurn() = runTest {
        val rest = mockk<HermesRestApi>()
        rest.stubTranscript("s1", "personal", listOf(
            MessageDto(id = 1, role = "user", content = "昨天数据如何？"),
            MessageDto(
                id = 2, role = "assistant", content = "",
                toolCalls = calls("""[{"id":"call_a","type":"function","function":{"name":"terminal","arguments":"{\"command\":\"date\"}"}}]"""),
            ),
            MessageDto(id = 3, role = "tool", toolCallId = "call_a", toolName = "terminal",
                content = """{"output": "2026-09-05 Saturday CST", "exit_code": 0}"""),
            MessageDto(id = 4, role = "assistant", content = "完成"),
        ))
        val repository = SessionRepository(rest, this)

        val history = repository.history("s1", "personal")

        // The tool row is not a turn …
        assertEquals(listOf(Role.USER, Role.ASSISTANT, Role.ASSISTANT), history.map { it.role })
        // … but its outcome is on the card.
        val call = history[1].tools.single()
        assertEquals("terminal", call.name)
        assertEquals("date", call.command)
        assertEquals(0, call.exitCode)
        assertTrue(call.output.contains("2026-09-05 Saturday CST"))
    }
}
