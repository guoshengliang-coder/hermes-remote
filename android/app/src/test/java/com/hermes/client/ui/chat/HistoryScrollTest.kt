package com.hermes.client.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.hermes.client.data.repository.BackgroundProcess
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.ui.theme.HermesTheme
import kotlinx.coroutines.runBlocking
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.launch
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-notnight-420dpi")
class HistoryScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reachingBottomDiscardsLateHeightCorrection() {
        val list = mockk<LazyListState>(relaxed = true)
        every { list.isScrollInProgress } returns true
        every { list.lastScrolledBackward } returns true
        every { list.layoutInfo.visibleItemsInfo } returns listOf(
            mockk<androidx.compose.foundation.lazy.LazyListItemInfo> { every { key } returns "reply" },
        )
        val turn = IncomingTurn()
        every { list.firstVisibleItemIndex } returns 1
        turn.placed(list, "reply", 120, pending = true, restoring = false)
        every { list.firstVisibleItemIndex } returns 0
        every { list.firstVisibleItemScrollOffset } returns 0
        turn.placed(list, "reply", 400, pending = true, restoring = false)
        every { list.isScrollInProgress } returns false
        every { list.firstVisibleItemIndex } returns 1
        turn.placed(list, "reply", 500, pending = false, restoring = false)
        verify(exactly = 0) { list.dispatchRawDelta(any()) }
    }

    @Test fun scrollingDoesNotRescanSessionProcesses() {
        val scans = AtomicInteger()
        val processes = object : List<BackgroundProcess> by emptyList() {
            override fun iterator(): Iterator<BackgroundProcess> {
                scans.incrementAndGet()
                return emptyList<BackgroundProcess>().iterator()
            }
        }
        val state = ChatUiState(
            historyLoaded = true,
            backgroundProcesses = processes,
            messages = (1..60).map { ChatMessage("u$it", Role.USER, "第${it}次提问") },
        )
        val list = LazyListState()
        compose.setContent {
            HermesTheme { ChatMessageList(state = state, sessionId = "scan", listState = list) }
        }
        compose.waitForIdle()
        val before = scans.get()
        assertTrue(before > 0)
        compose.onNodeWithTag("chat-message-list").performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, 120f), 32L) }
        }
        compose.waitForIdle()
        assertTrue(list.firstVisibleItemIndex > 0)
        assertEquals(before, scans.get())
        compose.onNodeWithTag("chat-message-list").performTouchInput { cancel() }
    }

    @Test fun returningReplyDoesNotDisplacePreviousTurn() = crossBoundary(false)
    @Test fun lateFirstParseKeepsReadingPositionUnderFinger() = crossBoundary(true)

    @Test fun parsedBlocksKeepReferencesAndRespectBothLimits() = runBlocking {
        val scope = this
        val cache = HistoryMarkdown(scope, maxBlocks = 2, maxChars = 60)
        val link = HistoryBlock("a", "[test][ref]\n\n[ref]: https://example.org")
        val small = HistoryBlock("b", "hello")
        val third = HistoryBlock("c", "world")
        val large = HistoryBlock("d", "x".repeat(59))
        val oversized = HistoryBlock("e", "y".repeat(61))
        suspend fun load(block: HistoryBlock) {
            val reader = cache.acquire(block)
            reader.parse()
            cache.release(block, reader)
        }
        load(link)
        load(small)
        assertNull(cache[link.copy(text = "changed")])
        assertNull(HistoryMarkdown(scope)[link])
        assertEquals("https://example.org", cache[link]!!.links.value.values.single())
        load(third)
        assertNull(cache[small])
        assertNotNull(cache[link])
        load(large)
        assertNull(cache[link])
        assertNull(cache[third])
        load(oversized)
        assertNull(cache[oversized])
        assertNotNull(cache[large])
    }

    @Test fun lateParseAfterPassingAnotherPrompt() = crossBoundary(true, 4)

    private fun crossBoundary(hold: Boolean, steps: Int = 2) {
        val parses = AtomicInteger()
        val release = CountDownLatch(if (hold) 1 else 0)
        mockkConstructor(MarkdownParser::class)
        every { anyConstructed<MarkdownParser>().buildMarkdownTreeFromString(any()) } answers {
            if (firstArg<String>().startsWith("目标正文")) {
                parses.incrementAndGet()
                check(release.await(20, TimeUnit.SECONDS))
            }
            callOriginal()
        }
        val target = "目标正文。这是一段普通正文，试着缓慢上下滑动，看看手指停住时，之前读到的内容还在不在原来的位置。"
        val state = ChatUiState(historyLoaded = true, messages = (1..15).flatMap { n ->
            listOf(
                ChatMessage("u$n", Role.USER, "第${n}次提问"),
                ChatMessage("a$n", Role.ASSISTANT, if (n == 8) target else "第${n}次回答。".repeat(180)),
            )
        })
        // Start far enough away that even the first layout of empty blocks misses item 15.
        val list = LazyListState()
        val viewport = ChatViewportController()
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        fun go(index: Int) {
            compose.runOnIdle { scope.launch { list.scrollToItem(index) } }
            compose.waitForIdle()
            compose.waitUntil(5000) { viewport.pendingParses == 0 }
            compose.waitForIdle()
        }
        fun anchor() = list.layoutInfo.visibleItemsInfo.single { it.index == 17 }.offset
        try {
            compose.setContent {
                HermesTheme {
                    scope = rememberCoroutineScope()
                    ChatMessageList(state = state, sessionId = "scroll", listState = list, viewportController = viewport)
                }
            }
            compose.waitForIdle()
            if (!hold) {
                go(15)
                compose.onNodeWithText(target).assertExists()
                go(1)
            }
            go(17)
            compose.runOnIdle { scope.launch { list.scrollToItem(17, 50) } }
            compose.waitForIdle()
            val node = compose.onNodeWithTag("chat-message-list")
            node.performTouchInput { down(Offset(center.x, height * .8f)) }
            repeat(3) {
                node.performTouchInput { moveBy(Offset(0f, -70f), 32L) }
                compose.waitForIdle()
            }
            val before = anchor()
            repeat(steps) {
                node.performTouchInput { moveBy(Offset(0f, -70f), 32L) }
                compose.waitForIdle()
                assertEquals("drag step $it", before + 70 * (it + 1), anchor())
            }
            assertTrue(parses.get() > 0)
            release.countDown()
            compose.waitUntil(5000) { viewport.pendingParses == 0 }
            compose.waitForIdle()
            compose.onNodeWithText(target).assertExists()
            assertEquals("late layout", before + 70 * steps, anchor())
            assertEquals("one parse per block", 1, parses.get())
            node.performTouchInput { up() }
        } finally {
            release.countDown()
            unmockkConstructor(MarkdownParser::class)
        }
    }
}
