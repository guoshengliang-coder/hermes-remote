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

    @Test fun formattedAndAmbiguousTextKeepsTheMarkdownRenderer() {
        assertTrue(literalChatLine("第 18 段，继续生成。"))
        assertTrue(literalChatLine("Hello world"))
        listOf(
            "", "    code", "1. item", "- item", "> quote", "# Heading", "first\nsecond",
            "**强调**", "[link](https://example.org)", "www.example.org", "a@b.org",
            "&amp;", "a | b", "~~~", "末尾  ",
        ).forEach { assertFalse(it, literalChatLine(it)) }
    }

    @Test fun liveLiteralParagraphMatchesHistoryWithoutParsingEveryPrefix() {
        val viewport = ChatViewportController()
        val value = androidx.compose.runtime.mutableStateOf("第 17 段，继续生成。")
        val parses = AtomicInteger()
        mockkConstructor(MarkdownParser::class)
        every { anyConstructed<MarkdownParser>().buildMarkdownTreeFromString(any()) } answers {
            if (firstArg<String>().startsWith("第 17")) parses.incrementAndGet()
            callOriginal()
        }
        try {
            compose.setContent {
                HermesTheme(darkTheme = false) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalChatViewportController provides viewport) {
                        androidx.compose.foundation.layout.Column {
                            AssistantMarkdownBlock(value.value, "live", {})
                            AssistantMarkdownBlock("第 18 段，继续生成。", "history", {}, settled = true)
                            AssistantMarkdownBlock("第 19 段，继续生成。", "end", {}, settled = true)
                        }
                    }
                }
            }
            compose.waitUntil(10000) { viewport.parsedOutputContent("history") != null && viewport.parsedOutputContent("live") != null }
            val live = compose.onNodeWithText(value.value).fetchSemanticsNode().boundsInRoot
            val history = compose.onNodeWithText("第 18 段，继续生成。").fetchSemanticsNode().boundsInRoot
            compose.runOnIdle {
                assertEquals(history.height, live.height, 1f)
                assertEquals(history.left, live.left, 1f)
                assertEquals(history.top - viewport.blockTop("history")!!, live.top - viewport.blockTop("live")!!, 1f)
                assertEquals(viewport.blockTop("end")!! - viewport.blockTop("history")!!,
                    viewport.blockTop("history")!! - viewport.blockTop("live")!!, 1f)
                assertEquals("literal prefix should not start a Markdown parser", 0, parses.get())
                value.value += " **重点**"
            }
            compose.waitForIdle()
            compose.waitUntil(10000) { viewport.parsedOutputContent("live") == value.value }
            compose.waitForIdle()
            assertEquals(value.value, viewport.parsedOutputContent("live"))
            compose.onNodeWithText("第 17 段，继续生成。 重点").assertExists()
            assertTrue(parses.get() > 0)
        } finally {
            unmockkConstructor(MarkdownParser::class)
        }
    }

    @Test fun inactiveSearchDoesNotRecomposeEveryParagraphWhenTailParses() {
        val viewport = ChatViewportController()
        val commits = AtomicInteger()
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalChatViewportController provides viewport) {
                rememberSearchTextTarget()
                androidx.compose.runtime.SideEffect { commits.incrementAndGet() }
            }
        }
        val initial = compose.runOnIdle { commits.get() }
        compose.runOnIdle { viewport.updateOutputParsedContent("tail", null) }
        compose.runOnIdle { viewport.updateOutputParsedContent("tail", "ready") }
        compose.runOnIdle { assertEquals(initial, commits.get()) }
    }

    @Test fun slowFramesCannotSkipTheEntireHeightTransition() {
        assertEquals(30f, liveFrameMillis(170_000_000L, 1f), 0f)
        assertEquals(16f, liveFrameMillis(16_000_000L, 1f), 0f)
        assertEquals(8f, liveFrameMillis(16_000_000L, 2f), 0f)
        assertEquals(120f, liveFrameMillis(16_000_000L, 0f), 0f)
    }

    @Test fun liveAppendKeepsReadingPosition() {
        val list = LazyListState()
        val viewport = ChatViewportController()
        val prefix = (1..40).joinToString("\n\n") { "第 $it 段，测试正文。".repeat(6) }
        val text = androidx.compose.runtime.mutableStateOf(prefix)
        val streaming = androidx.compose.runtime.mutableStateOf(true)
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        compose.setContent {
            HermesTheme {
                scope = rememberCoroutineScope()
                val state = ChatUiState(historyLoaded = true, isGenerating = streaming.value, messages = listOf(
                    ChatMessage("u", Role.USER, "问题"),
                    ChatMessage("a", Role.ASSISTANT, text.value, isStreaming = streaming.value),
                ))
                ChatMessageList(state = state, sessionId = "live", listState = list, viewportController = viewport)
            }
        }
        compose.waitUntil(10000) { viewport.parsedOutputContent("a:markdown:39") != null }
        compose.waitForIdle()
        val replyHeight = list.layoutInfo.visibleItemsInfo.first { it.index == 1 }.size
        val viewportHeight = list.layoutInfo.viewportSize.height
        compose.runOnIdle { scope.launch { list.scrollToItem(1, replyHeight - viewportHeight + 150) } }
        compose.waitForIdle()
        assertEquals(1, list.firstVisibleItemIndex)
        fun top() = compose.onNodeWithTag("chat-block-a-26", useUnmergedTree = true)
            .fetchSemanticsNode().positionInRoot.y
        val before = top()
        val prompt = checkNotNull(viewport.blockTop("u:turn"))
        val reply = checkNotNull(viewport.blockTop("a:turn"))
        fun checkPosition() {
            assertEquals(before, top(), 1f)
            assertEquals(prompt, checkNotNull(viewport.blockTop("u:turn")), 1f)
            assertEquals(reply, checkNotNull(viewport.blockTop("a:turn")), 1f)
        }
        compose.mainClock.autoAdvance = false
        try {
            text.value += "\n\n新增段落"
            compose.waitUntil(10000) {
                compose.mainClock.advanceTimeByFrame()
                checkPosition()
                viewport.parsedOutputContent("a:markdown:40") != null
            }
            repeat(12) {
                compose.mainClock.advanceTimeByFrame()
                checkPosition()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }

        compose.runOnIdle { scope.launch { list.scrollToItem(1, 700) } }
        compose.waitForIdle()
        val node = compose.onNodeWithTag("chat-message-list")
        node.performTouchInput { down(center); moveBy(Offset(0f, 90f), 32L) }
        compose.waitForIdle()
        val held = top()
        compose.runOnIdle { text.value += "\n\n再加一段" }
        compose.waitUntil(10000) { viewport.parsedOutputContent("a:markdown:41") != null }
        compose.waitForIdle()
        assertEquals(held, top(), 1f)
        for (dy in listOf(70f, -100f, 30f)) {
            val start = top()
            node.performTouchInput { moveBy(Offset(0f, dy), 32L) }
            compose.waitForIdle()
            assertEquals(start + dy, top(), 1f)
        }
        node.performTouchInput { up() }
        compose.runOnIdle { scope.launch { list.scrollToItem(0) } }
        compose.waitForIdle()
        val pinned = top()
        compose.mainClock.autoAdvance = false
        try {
            node.performTouchInput { down(center) }
            text.value += "\n\n回到底部"
            compose.mainClock.advanceTimeBy(300)
            assertNull(viewport.parsedOutputContent("a:markdown:42"))
            assertEquals(pinned, top(), 1f)
            node.performTouchInput { up() }
            val frames = mutableListOf<Float>()
            compose.waitUntil(10000) {
                compose.mainClock.advanceTimeByFrame()
                frames.add(top())
                assertEquals(top(), viewport.blockTop("a:markdown:26")!!, 1f)
                viewport.parsedOutputContent("a:markdown:42") != null
            }
            repeat(12) {
                compose.mainClock.advanceTimeByFrame()
                frames.add(top())
                assertEquals(top(), viewport.blockTop("a:markdown:26")!!, 1f)
            }
            assertTrue("expected a smooth rise: $frames", frames.any { it < pinned && it > frames.last() })
            assertTrue(frames.zipWithNext().all { (a, b) -> b <= a + 1f })
            assertEquals(0, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)

            // Interrupt another reveal after the first visible step. The unshown
            // part of the paragraph must not count as a gesture or be applied twice.
            val initial = top()
            text.value += "\n\n滑动打断"
            compose.waitUntil(10000) {
                compose.mainClock.advanceTimeByFrame()
                top() < initial
            }
            val during = top()
            val delta = compose.runOnIdle { list.dispatchRawDelta(90f) }
            assertEquals(90f, delta, 1f)
            repeat(12) {
                compose.mainClock.advanceTimeByFrame()
                assertEquals(during + delta, top(), 1f)
            }
            compose.runOnIdle { scope.launch { list.scrollToItem(0) } }
            compose.mainClock.advanceTimeBy(160)
            val beforeCompletion = top()
            node.performTouchInput { down(center) }
            text.value += "\n\n最后一段"
            streaming.value = false
            compose.mainClock.advanceTimeBy(300)
            assertNull(viewport.parsedOutputContent("a:markdown:44"))
            assertEquals(beforeCompletion, top(), 1f)
            node.performTouchInput { up() }
            compose.waitUntil(10000) {
                compose.mainClock.advanceTimeByFrame()
                viewport.parsedOutputContent("a:markdown:44") != null
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun completionKeepsBaselineUntilRetainedMarkdownIsReplaced() {
        val viewport = ChatViewportController()
        val list = mockk<LazyListState>(relaxed = true)
        every { list.firstVisibleItemIndex } returns 1
        val turn = LiveTurnHeight()
        turn.placed(list, 400, keepTracking = true, skip = false)
        viewport.updateOutputParsedContent("a:markdown:0", "old", retained = true)
        turn.placed(list, 400, viewport.waitingForFinalLayout("a:markdown:"), skip = false)
        assertTrue(turn.tracking)
        viewport.updateOutputParsedContent("a:markdown:0", "final")
        turn.placed(list, 520, viewport.waitingForFinalLayout("a:markdown:"), skip = false)
        assertEquals(120, turn.placementOffset)
        verify(exactly = 0) { list.dispatchRawDelta(any()) }
        turn.commit(list)
        turn.commit(list)
        verify(exactly = 1) { list.dispatchRawDelta(120f) }
        assertFalse(turn.tracking)
    }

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
