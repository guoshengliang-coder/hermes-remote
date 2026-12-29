package com.hermes.client.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.mikepenz.markdown.model.MarkdownState
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.ReferenceLinkHandler
import com.mikepenz.markdown.model.parseMarkdown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalHistoryMarkdown = staticCompositionLocalOf<HistoryMarkdown?> { null }

internal data class HistoryBlock(val anchor: String, val text: String)

/** One mounted transcript. No measured sizes, composables or live-stream states survive here. */
internal class HistoryMarkdown(
    private val scope: CoroutineScope,
    private val maxBlocks: Int = 128,
    private val maxChars: Int = 128_000,
) {
    private val ready = LinkedHashMap<HistoryBlock, MarkdownState>(16, .75f, true)
    private var chars = 0
    private val pending = mutableMapOf<HistoryBlock, SharedParse>()

    // Called on the composition thread. Only the parse itself runs on a worker.
    fun acquire(block: HistoryBlock): MarkdownState {
        ready[block]?.let { return it }
        val entry = pending.getOrPut(block) {
            SharedParse().also { parse ->
                parse.job = scope.launch {
                    parse.load(block.text)
                    pending.remove(block)
                    put(block, parse)
                }
            }
        }
        entry.readers++
        return entry
    }

    fun release(block: HistoryBlock, reader: MarkdownState) {
        val entry = pending[block] ?: return
        if (entry !== reader) return
        if (--entry.readers == 0) scope.launch {
            // The lazy item and prefetch effects can trade ownership in one apply pass.
            yield()
            if (entry.readers == 0 && pending[block] === entry) {
                pending.remove(block)
                entry.job.cancel()
            }
        }
    }

    operator fun get(block: HistoryBlock) = ready[block]

    private fun put(block: HistoryBlock, parsed: MarkdownState) {
        if (block.text.length > maxChars || (parsed.state.value as? State.Success)?.content != block.text) return
        if (ready.put(block, parsed) == null) chars += block.text.length
        while (chars > maxChars || ready.size > maxBlocks) {
            val oldest = ready.keys.first()
            ready.remove(oldest)
            chars -= oldest.text.length
        }
    }
}

/** A single immutable input. Publish references before Success just as the renderer does. */
private class SharedParse : MarkdownState {
    var readers = 0
    lateinit var job: Job
    override val state = MutableStateFlow<State>(State.Loading())
    override val links = MutableStateFlow<Map<String, String>>(emptyMap())
    override suspend fun parse(): State = state.first { it !is State.Loading }

    suspend fun load(text: String) {
        val refs = mutableMapOf<String, String>()
        val result = withContext(Dispatchers.Default) {
            parseMarkdown(text, referenceLinkHandler = object : ReferenceLinkHandler {
                override fun store(label: String, destination: String?) { refs[label.lowercase()] = destination.orEmpty() }
                override fun find(label: String) = refs[label.lowercase()].orEmpty()
            })
        }
        links.value = refs
        state.value = result
    }
}

@Composable
internal fun rememberHistoryBlock(cache: HistoryMarkdown, block: HistoryBlock): MarkdownState {
    var parsed by remember(cache, block) { mutableStateOf(cache[block]) }
    DisposableEffect(cache, block) {
        val reader = cache.acquire(block)
        parsed = reader
        onDispose { cache.release(block, reader) }
    }
    return parsed ?: remember(block) { SharedParse() }
}

/** Prepare only the nearest settled answer on either side. No layout or image requests. */
@Composable
internal fun PrepareHistoryNeighbor(cache: HistoryMarkdown, message: ChatMessage?) {
    if (message == null || message.role != Role.ASSISTANT || message.isStreaming || message.isError ||
        message.text.length > 16_384
    ) return
    key(cache, message.id, message.text) {
        val blocks by produceState(emptyList<HistoryBlock>()) {
            value = withContext(Dispatchers.Default) {
                assistantDisplayBlocks(message.text).take(24).mapIndexedNotNull { i, part ->
                    if (part !is AssistantDisplayBlock.Prose) null
                    else HistoryBlock("${message.id}:markdown:$i", withCjkEmphasisRepaired(part.content))
                }
            }
        }
        for (block in blocks) {
            DisposableEffect(cache, block) {
                val reader = cache.acquire(block)
                onDispose { cache.release(block, reader) }
            }
        }
    }
}

/**
 * reverseLayout measures the first visible turn from its bottom. When it enters from below,
 * a late Markdown measurement must instead keep its top attached to the preceding turn.
 * Apply only the size delta, leaving the user's own offset changes and scroll mutex alone.
 */
internal class IncomingTurn {
    private var height: Int? = null

    fun placed(list: LazyListState, key: String, size: Int, pending: Boolean, restoring: Boolean) {
        val previous = height
        height = null
        if (restoring || (previous == null && !pending)) return
        // At the latest edge keep following the tail, even if a placeholder was visible mid-drag.
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) return
        val visible = list.layoutInfo.visibleItemsInfo
        // A fast drag can pass the whole placeholder before its text arrives.
        if (previous == null && !(list.isScrollInProgress && list.lastScrolledBackward)) return
        if (visible.none { it.key == key }) return
        if (pending) height = size
        if (previous != null && size > previous) list.dispatchRawDelta((size - previous).toFloat())
    }
}
