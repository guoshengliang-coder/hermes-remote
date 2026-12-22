package com.hermes.client.data.network

import com.hermes.client.data.repository.SessionChangeObserver
import com.hermes.client.data.repository.SessionRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.junit4.MockWebServerRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SessionValidationTest {
    @get:Rule val serverRule = MockWebServerRule()
    private val server get() = serverRule.server
    private val tag = "\"" + "a".repeat(64) + "\""
    private var login = "one"
    private val rest by lazy {
        HermesRestApi(testHttpClient(), Json { ignoreUnknownKeys = true }) {
            testAccountConnection(server.url("/").toString().trimEnd('/')).copy(login = login)
        }
    }

    private fun enqueue(code: Int, body: String = "", validator: String? = tag) {
        val response = MockResponse.Builder().code(code)
        if (validator != null) response.addHeader("ETag", validator)
        if (body.isNotEmpty()) response.body(body)
        server.enqueue(response.build())
    }

    @Test fun listRevalidatesAndDoesNotCrossLogin() = runTest {
        val repo = SessionRepository(rest, backgroundScope)
        val page = """{"sessions":[{"id":"first","message_count":1}]}"""
        enqueue(200, page)
        enqueue(304)
        enqueue(200, page)
        val first = repo.listAllProfiles()
        assertEquals(1, first.size)
        assertEquals(first, repo.listAllProfiles())
        login = "two"
        repo.listAllProfiles()
        assertNull(server.takeRequest().headers["If-None-Match"])
        assertEquals(tag, server.takeRequest().headers["If-None-Match"])
        assertNull(server.takeRequest().headers["If-None-Match"])
    }

    @Test fun historyUnchangedAndLegacyFallback() = runTest {
        val repo = SessionRepository(rest, backgroundScope)
        val page = """{"messages":[{"id":1,"role":"user","content":"before"}]}"""
        val historyTag = tag.replaceFirst("\"", "\"hr1-")
        enqueue(200, page, historyTag)
        enqueue(304, validator = historyTag)
        enqueue(200, page, null)
        enqueue(200, page.replace("before", "after"), null)
        var changed = 0
        withContext(SessionChangeObserver { changed++ }) {
            repeat(3) { assertEquals("before", repo.history("s").single().text) }
            assertEquals(0, changed)
            assertEquals("after", repo.history("s").single().text)
        }
        assertEquals(1, changed)
        assertNull(server.takeRequest().headers["If-None-Match"])
        assertEquals(historyTag, server.takeRequest().headers["If-None-Match"])
    }

    @Test fun firstPageHitStillReadsChangedSecondPage() = runTest {
        val repo = SessionRepository(rest, backgroundScope)
        fun page(id: String, offset: Int) =
            """{"sessions":[{"id":"$id","message_count":1}],"limit":1,"total":2,"offset":$offset}"""
        enqueue(200, page("a", 0))
        enqueue(200, page("b", 1), tag.replace('a', 'b'))
        enqueue(304)
        enqueue(200, page("c", 1), tag.replace('a', 'c'))
        assertEquals(listOf("a", "b"), repo.listAllProfiles().map { it.id })
        assertEquals(listOf("a", "c"), repo.listAllProfiles().map { it.id })
        repeat(2) { assertNull(server.takeRequest().headers["If-None-Match"]) }
        assertEquals(tag, server.takeRequest().headers["If-None-Match"])
        assertEquals(tag.replace('a','b'), server.takeRequest().headers["If-None-Match"])
    }

    @Test fun retiredOrEvictedPagesAreNotReused() {
        val cache = SessionPages(5)
        val owner = SessionPages.Owner("local", "account", "generation", "device", "explicit")
        val batch = SessionValidation {}
        cache.begin(owner, "/a", batch).accept("first", tag)
        cache.begin(owner, "/b", batch).accept("next", tag)
        assertEquals(4, batch.stagedChars)
        cache.begin(owner, "/large", batch).accept("oversize", tag)
        assertEquals(4, batch.stagedChars)
        batch.commit()
        assertNull(cache.begin(owner, "/a", batch).previous)
        assertNotNull(cache.begin(owner, "/b", batch).previous)
        val late = SessionValidation {}
        cache.begin(owner, "/a", late).accept("late", tag)
        assertNull(cache.begin(owner.copy(device = "another"), "/b", batch).previous)
        late.commit()
        assertNull(cache.begin(owner, "/a", batch).previous)
    }

    @Test fun unexpected304RetriesOnceWithoutValidator() = runTest {
        enqueue(304)
        enqueue(200, """{"sessions":[]}""")
        assertTrue(SessionRepository(rest, backgroundScope).listAllProfiles().isEmpty())
        assertEquals(2, server.requestCount)
    }
}
