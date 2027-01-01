package com.hermes.client.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.LocalContentColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import android.widget.Toast
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.domain.ToolCall
import com.hermes.client.data.repository.SubagentPhase
import com.hermes.client.data.repository.SubagentStatus
import com.hermes.client.ui.localization.localizedSummary
import com.hermes.client.domain.ToolStatus
import com.hermes.client.domain.ChatImage
import com.hermes.client.domain.ImageTransferState
import com.hermes.client.domain.ChatFile
import com.hermes.client.domain.FileTransferState
import com.hermes.client.ui.components.ExternalLinkIcon
import com.hermes.client.ui.components.rememberSafeUriHandler
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.localized
import com.hermes.client.ui.localization.localizedMessage
import com.hermes.client.ui.theme.Motion
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.compose.elements.listDepth
import com.mikepenz.markdown.model.DefaultMarkdownInlineContent
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownPadding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

data class ChatViewportAnchor(
    val blockKey: String,
    val offsetFromTopPx: Float,
    /** Position of the reading line inside the old block, resilient to width-driven reflow. */
    val blockFraction: Float = Float.NaN,
    /** Position of that same reading line inside the viewport. */
    val viewportFraction: Float = Float.NaN,
    /** Stable LazyColumn item identity and offset for exact same-width restoration. */
    val lazyItemKey: String? = null,
    val lazyItemIndex: Int = -1,
    val lazyItemOffset: Int = 0,
    val viewportWidthPx: Int = 0,
    /** Fullscreen overlays wait briefly for their original width before semantic fallback. */
    val preferExactWidth: Boolean = false,
    /** Distinguishes an open overlay from its post-dismiss restore across Activity recreation. */
    val overlayLocked: Boolean = false,
)

enum class ChatViewportMode { FOLLOWING_LIVE, BROWSING_HISTORY, OVERLAY_LOCKED, LAYOUT_RESTORING }

data class ChatExactRestoreTarget(val index: Int, val offset: Int)

/**
 * Semantic viewport state shared by the transcript and fullscreen overlays. Block coordinates are
 * deliberately transient; the semantic reading line plus an exact same-width lazy-item fallback
 * are saveable across configuration changes.
 */
class ChatViewportController(restored: ChatViewportAnchor? = null) {
    private val blockBounds = mutableMapOf<String, Rect>()
    private var viewportBounds: Rect? = null
    private var heldAnchor: ChatViewportAnchor? = restored
    private var lastWidth = 0
    private var lastConfigurationWidth = 0
    private var pinnedToBottom = true
    private var latestLazyItemKey: String? = null
    private var latestLazyItemIndex = -1
    private var latestLazyItemOffset = 0

    var mode: ChatViewportMode by mutableStateOf(when {
        restored?.overlayLocked == true -> ChatViewportMode.OVERLAY_LOCKED
        restored != null -> ChatViewportMode.LAYOUT_RESTORING
        else -> ChatViewportMode.FOLLOWING_LIVE
    })
        private set

    var restoreGeneration by androidx.compose.runtime.mutableIntStateOf(if (restored == null) 0 else 1)
        private set

    fun updateViewport(bounds: Rect) { viewportBounds = bounds }
    fun updateListPosition(key: String?, index: Int, offset: Int) {
        latestLazyItemKey = key
        latestLazyItemIndex = index
        latestLazyItemOffset = offset
    }
    internal fun blockTop(key: String): Float? = blockBounds[key]?.top
    fun updateBlock(key: String, bounds: Rect) { blockBounds[key] = bounds }
    private val outputTailPositions = mutableMapOf<String, Float>()
    private val outputParsedContent = mutableMapOf<String, String?>()
    private val parsingBlocks = mutableSetOf<String>()
    // Retained Success may still describe the previous input while its replacement parses.
    private val retainedBlocks = mutableSetOf<String>()
    private var restoreAwaitingParse = false
    var pendingParses by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    fun updateOutputParsedContent(key: String, content: String?, retained: Boolean = false) {
        if (retained) retainedBlocks.add(key) else retainedBlocks.remove(key)
        // Loading is not a new parsed presentation. Keep the last published success until
        // its replacement succeeds or removeBlock disposes it; slow parsing must not erase
        // the baseline and suppress the first growth of every rendered snapshot.
        if (content != null) outputParsedContent[key] = content
        val wasPending = parsingBlocks.isNotEmpty()
        if (content == null) parsingBlocks.add(key) else parsingBlocks.remove(key)
        pendingParses = parsingBlocks.size
        if (content != null && wasPending && pendingParses == 0 && restoreAwaitingParse && isRestoring()) {
            restoreAwaitingParse = false
            restoreGeneration++
        }
    }
    internal fun waitingForFinalLayout(prefix: String) =
        hasPendingProse(prefix) || retainedBlocks.any { it.startsWith(prefix) }

    fun hasPendingProse(prefix: String): Boolean = parsingBlocks.any { it.startsWith(prefix) }
    fun parsedOutputContent(key: String): String? = outputParsedContent[key]
    fun updateOutputTail(key: String, y: Float) { outputTailPositions[key] = y }
    fun isOutputTailVisible(key: String): Boolean {
        val viewport = viewportBounds ?: return false
        val y = outputTailPositions[key] ?: return false
        return mode != ChatViewportMode.OVERLAY_LOCKED && mode != ChatViewportMode.LAYOUT_RESTORING &&
            y > viewport.top && y <= viewport.bottom
    }
    fun removeBlock(key: String) {
        retainedBlocks.remove(key)
        blockBounds.remove(key); outputTailPositions.remove(key); outputParsedContent.remove(key)
        parsingBlocks.remove(key)
        pendingParses = parsingBlocks.size
    }
    fun setPinnedToBottom(value: Boolean) {
        pinnedToBottom = value
        if (mode != ChatViewportMode.OVERLAY_LOCKED && mode != ChatViewportMode.LAYOUT_RESTORING) {
            mode = if (value) ChatViewportMode.FOLLOWING_LIVE else ChatViewportMode.BROWSING_HISTORY
        }
    }

    private fun withExactPosition(anchor: ChatViewportAnchor): ChatViewportAnchor = anchor.copy(
        lazyItemKey = latestLazyItemKey,
        lazyItemIndex = latestLazyItemIndex,
        lazyItemOffset = latestLazyItemOffset,
        viewportWidthPx = lastWidth,
    )

    fun currentAnchor(): ChatViewportAnchor? {
        if (pinnedToBottom) return heldAnchor ?: withExactPosition(BOTTOM_ANCHOR)
        val viewport = viewportBounds ?: return heldAnchor
        val visible = blockBounds.entries.filter { (_, bounds) ->
            bounds.bottom > viewport.top && bounds.top < viewport.bottom
        }
        // Anchor one physical pixel inside the viewport rather than exactly on its boundary.
        // That avoids floating-point edge ambiguity while still choosing the smallest Markdown
        // block crossing the reader's first visible line instead of its much larger whole turn.
        val readingLine = viewport.top + 1f
        val chosen = visible
            .filter { (_, bounds) -> bounds.top <= readingLine && bounds.bottom > readingLine }
            .minByOrNull { (_, bounds) -> bounds.height }
            ?: visible.minByOrNull { (_, bounds) -> kotlin.math.abs(bounds.top - readingLine) }
            ?: return heldAnchor
        val bounds = chosen.value
        val referenceY = readingLine.coerceIn(bounds.top, bounds.bottom)
        val blockFraction = if (bounds.height > 0f) {
            ((referenceY - bounds.top) / bounds.height).coerceIn(0f, 1f)
        } else 0f
        val viewportFraction = if (viewport.height > 0f) {
            ((referenceY - viewport.top) / viewport.height).coerceIn(0f, 1f)
        } else 0f
        return withExactPosition(ChatViewportAnchor(
            blockKey = chosen.key,
            offsetFromTopPx = bounds.top - viewport.top,
            blockFraction = blockFraction,
            viewportFraction = viewportFraction,
        ))
    }

    fun holdCurrent() {
        if (heldAnchor == null) currentAnchor()?.let { heldAnchor = it }
    }

    fun lockForOverlay() {
        val anchor = heldAnchor ?: currentAnchor()
        if (anchor != null) heldAnchor = anchor.copy(preferExactWidth = true, overlayLocked = true)
        mode = ChatViewportMode.OVERLAY_LOCKED
    }

    fun requestHeldRestore() {
        if (heldAnchor != null) {
            heldAnchor = heldAnchor?.copy(overlayLocked = false)
            mode = ChatViewportMode.LAYOUT_RESTORING
            restoreGeneration++
        }
    }

    /** Drop a refresh-only capture when no geometry changed or the request failed. */
    fun releaseHeldAnchor() {
        if (mode == ChatViewportMode.OVERLAY_LOCKED || mode == ChatViewportMode.LAYOUT_RESTORING) return
        heldAnchor = null
    }

    fun onViewportWidth(width: Int) {
        if (lastWidth > 0 && width > 0 && width != lastWidth) {
            // onSizeChanged runs before the children's new global positions are published, so the
            // registry still describes the old layout at this point.
            if (heldAnchor == null) holdCurrent()
            if (mode != ChatViewportMode.OVERLAY_LOCKED) requestHeldRestore()
        }
        if (width > 0) lastWidth = width
    }

    fun onConfigurationWidth(widthDp: Int) {
        if (lastConfigurationWidth > 0 && widthDp > 0 && widthDp != lastConfigurationWidth) {
            // Composition observes configuration/window-width changes before the new child layout
            // is positioned, which is the most reliable capture edge across foldable OEMs.
            if (heldAnchor == null) holdCurrent()
            if (mode != ChatViewportMode.OVERLAY_LOCKED) requestHeldRestore()
        }
        if (widthDp > 0) lastConfigurationWidth = widthDp
    }

    fun correctionPx(): Float? {
        val anchor = heldAnchor ?: return null
        if (anchor.blockKey == BOTTOM_ANCHOR_KEY) return 0f
        val viewport = viewportBounds ?: return null
        val block = blockBounds[anchor.blockKey] ?: return null
        if (anchor.viewportWidthPx > 0 && lastWidth == anchor.viewportWidthPx) {
            // A restored Markdown placeholder can briefly change a turn's height at the same
            // width. Scaling the old fraction by that temporary height moves a whole turn.
            return block.top - (viewport.top + anchor.offsetFromTopPx)
        }
        return if (anchor.blockFraction.isFinite() && anchor.viewportFraction.isFinite()) {
            val currentReadingLine = block.top + block.height * anchor.blockFraction
            val desiredReadingLine = viewport.top + viewport.height * anchor.viewportFraction
            currentReadingLine - desiredReadingLine
        } else {
            // Backwards-compatible fallback for anchors saved by 0.1.68.
            block.top - (viewport.top + anchor.offsetFromTopPx)
        }
    }

    fun restoringBottom(): Boolean = heldAnchor?.blockKey == BOTTOM_ANCHOR_KEY

    fun isRestoring(): Boolean = mode == ChatViewportMode.LAYOUT_RESTORING && heldAnchor != null
    fun waitForPendingParse() { restoreAwaitingParse = pendingParses > 0 }

    fun waitingForExactWidth(): Boolean {
        val anchor = heldAnchor ?: return false
        return anchor.preferExactWidth && anchor.viewportWidthPx > 0 && lastWidth != anchor.viewportWidthPx
    }

    fun exactRestoreTarget(lazyKeys: List<String>): ChatExactRestoreTarget? {
        val anchor = heldAnchor ?: return null
        if (anchor.viewportWidthPx <= 0 || lastWidth != anchor.viewportWidthPx) return null
        return restoreTarget(lazyKeys)
    }

    /**
     * First stage of every non-bottom restore. Stable item identity remains useful after a width
     * change even though its old pixel offset is only approximate: it composes the original turn,
     * making the finer Markdown/row anchor available for the semantic correction stage.
     */
    fun restoreTarget(lazyKeys: List<String>): ChatExactRestoreTarget? {
        val anchor = heldAnchor ?: return null
        val key = anchor.lazyItemKey
        val index = when {
            key != null -> lazyKeys.indexOf(key).takeIf { it >= 0 }
            anchor.lazyItemIndex >= 0 -> anchor.lazyItemIndex.takeIf { it < lazyKeys.size }
            else -> null
        } ?: return null
        return ChatExactRestoreTarget(index, anchor.lazyItemOffset)
    }

    fun cancelRestoreForUser() {
        if (mode != ChatViewportMode.LAYOUT_RESTORING) return
        heldAnchor = null
        restoreAwaitingParse = false
        mode = ChatViewportMode.BROWSING_HISTORY
        restoreGeneration++
    }

    fun finishRestore(generation: Int) {
        if (generation == restoreGeneration) {
            heldAnchor = null
            restoreAwaitingParse = false
            mode = if (pinnedToBottom) ChatViewportMode.FOLLOWING_LIVE else ChatViewportMode.BROWSING_HISTORY
        }
    }

    fun saveAnchor(): ChatViewportAnchor? = heldAnchor ?: currentAnchor()

    companion object {
        private const val BOTTOM_ANCHOR_KEY = "__chat_bottom__"
        private val BOTTOM_ANCHOR = ChatViewportAnchor(BOTTOM_ANCHOR_KEY, 0f, 1f, 1f)

        val Saver = androidx.compose.runtime.saveable.listSaver<ChatViewportController, Any>(
            save = { controller ->
                controller.saveAnchor()?.let {
                    listOf(
                        it.blockKey,
                        it.offsetFromTopPx,
                        it.blockFraction,
                        it.viewportFraction,
                        it.lazyItemKey.orEmpty(),
                        it.lazyItemIndex,
                        it.lazyItemOffset,
                        it.viewportWidthPx,
                        it.preferExactWidth,
                        it.overlayLocked,
                    )
                } ?: emptyList()
            },
            restore = { values ->
                if (values.size < 2) ChatViewportController()
                else ChatViewportController(
                    ChatViewportAnchor(
                        blockKey = values[0] as String,
                        offsetFromTopPx = values[1] as Float,
                        blockFraction = (values.getOrNull(2) as? Float) ?: Float.NaN,
                        viewportFraction = (values.getOrNull(3) as? Float) ?: Float.NaN,
                        lazyItemKey = (values.getOrNull(4) as? String)?.ifEmpty { null },
                        lazyItemIndex = (values.getOrNull(5) as? Int) ?: -1,
                        lazyItemOffset = (values.getOrNull(6) as? Int) ?: 0,
                        viewportWidthPx = (values.getOrNull(7) as? Int) ?: 0,
                        preferExactWidth = (values.getOrNull(8) as? Boolean) ?: false,
                        overlayLocked = (values.getOrNull(9) as? Boolean) ?: false,
                    ),
                )
            },
        )
    }
}

internal val LocalChatViewportController = staticCompositionLocalOf<ChatViewportController?> { null }

@Composable
fun ChatMessageList(
    state: ChatUiState,
    // From the nav argument (NOT ChatUiState: that object is a mirror of runtime.chat and any
    // flag written into it is overwritten on the next runtime collect — the 0.1.88 bug).
    isNewSession: Boolean = false,
    sessionId: String,
    modifier: Modifier = Modifier,
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    isGenerating: Boolean = false,
    outputHapticsEnabled: Boolean = false,
    outputHapticConfig: com.hermes.client.data.haptics.OutputHapticConfig = com.hermes.client.data.haptics.OutputHapticConfig(),
    onEditResend: (String) -> Unit = {},
    onRetrySend: (String) -> Unit = {},
    onCheckDelivery: (String) -> Unit = {},
    onRemoveUnknownNotice: (String) -> Unit = {},
    deliveryRecovery: Map<String, MessageDeliveryRecovery> = emptyMap(),
    onDiscardSend: (String) -> Unit = {},
    sendDiagnosticFor: (String) -> String? = { null },
    sendErrorCodeFor: (String) -> com.hermes.client.data.error.AppErrorCode? = { null },
    onRegenerate: () -> Unit = {},
    onRetryWithModel: () -> Unit = {},
    onOpenTableFullscreen: (String) -> Unit = {},
    isSpeaking: Boolean = false,
    onReadAloud: (String) -> Unit = {},
    onStopReading: () -> Unit = {},
    onOpenImage: (String, ChatImage) -> Unit = { _, _ -> },
    onFileOpen: (ChatFile) -> Unit = {},
    onFileShare: (ChatFile) -> Unit = {},
    highlightIndex: Int? = null,
    scrollToBottomTick: Long = 0L,
    viewportController: ChatViewportController? = null,
    onBlankAreaTap: () -> Unit = {},
    openPromptListTick: Long = 0L,
    openArtifactsTick: Long = 0L,
    artifactScope: String = sessionId,
    /** Active in-chat search (query + which mark the counter points at) for the text marks. */
    searchContext: ChatSearchContext? = null,
    /**
     * The search bar is up. Not the same thing as `searchContext != null`, which goes null again
     * on a blank query — the floating controls stand down for the whole session of searching.
     */
    searchOpen: Boolean = false,
    /** The older-page load at the top of the transcript (HG-104). */
    olderHistory: OlderHistoryUiState = OlderHistoryUiState(),
    historyChanged: Boolean = false,
    onRetryReply: () -> Unit = {},
    /** The reader scrolled to the top: load the page before it. */
    onLoadOlder: () -> Unit = {},
    onRetryOlder: () -> Unit = {},
    /** 我的提问 opened; it lists the whole conversation, so the rest of it is paged in. */
    onPromptListOpened: () -> Unit = {},
    onArtifactsOpened: () -> Unit = onPromptListOpened,
) {
    val language = LocalAppLanguage.current
    val enteredWithoutContent = remember(sessionId) { state.messages.isEmpty() }
    val semanticViewport = viewportController ?: remember(sessionId) { ChatViewportController() }
    val restoringOnEntry = remember(sessionId, semanticViewport) { semanticViewport.isRestoring() }
    val configurationWidth = com.hermes.client.ui.workspace.LocalChatWidth.current.takeIf { it > 0f }?.toInt()
        ?: LocalConfiguration.current.screenWidthDp
    androidx.compose.runtime.DisposableEffect(semanticViewport, configurationWidth) {
        val firstIndex = listState.firstVisibleItemIndex
        val firstKey = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == firstIndex }
            ?.key as? String
        semanticViewport.updateListPosition(
            firstKey,
            firstIndex,
            listState.firstVisibleItemScrollOffset,
        )
        semanticViewport.onConfigurationWidth(configurationWidth)
        onDispose { }
    }
    val visibleProcesses = remember(state.backgroundProcesses) { state.backgroundProcesses.filter { it.running } }
    val visibleSubagents = state.subagents
    // Hermes stores a tool-using answer as multiple adjacent assistant records. Present them as
    // one consumer-facing turn so the action row appears once and acts on the complete answer.
    // During streaming only the tail changes. Cache the settled prefix so each token groups one
    // message instead of walking a potentially huge history on the main thread.
    // One 64ms gate for the WHOLE streaming tail — text, thinking, and tool churn together.
    // WebSocket deltas arrive far faster than display frames; recomposing the tail item per delta
    // thrashed layout, and gating only the markdown text (the previous design) still let every
    // delta reflow the thinking and tool sections around it. Each snapshot also runs the cheap
    // streaming stabilizer so half-open fences and unfinished tool payloads cannot restyle
    // already-rendered lines between snapshots. Full sanitization stays deferred to
    // message.complete — per-token regex passes would approach O(n²).
    val toolDataPlaceholder = localized(language, "工具数据接收中…", "Receiving tool data…")
    val latestMessages by rememberUpdatedState(state.messages)
    val assistantSource = remember(state.messages) { state.messages.latestAssistantTurnSource() }
    val latestAssistantSource by rememberUpdatedState(assistantSource)
    val latestPlaceholder by rememberUpdatedState(toolDataPlaceholder)
    // The reveal cursor belongs to this mounted page, not to the saved conversation. Restoring
    // it after a run grew or finished off-screen would replay already-existing text.
    var touchingTail by remember(sessionId) { mutableStateOf(false) }
    var activeStreamId by remember(sessionId) { mutableStateOf<String?>(null) }
    var revealedCount by remember(sessionId) { androidx.compose.runtime.mutableIntStateOf(0) }
    var renderedTail by remember(sessionId) { mutableStateOf<ChatMessage?>(null) }
    LaunchedEffect(sessionId) {
        var renderedSource: ChatMessage? = null
        // ChatViewModel opens asynchronously: the first composition can be an empty loading
        // state even when the retained runtime already has a long live answer. Establish the
        // baseline from the first actual transcript, not that pre-open isGenerating value.
        val entryMessages = androidx.compose.runtime.snapshotFlow { latestMessages }.first { it.isNotEmpty() }
        entryMessages.latestAssistantTurnSource()?.takeIf { it.isStreaming }?.let { existing ->
            activeStreamId = existing.id
            revealedCount = existing.text.length
            renderedSource = existing
            renderedTail = withContext(Dispatchers.Default) {
                existing.stabilizedForStreaming(latestPlaceholder)
            }
        }
        // Typewriter reveal: decouple the display from the network's bursty delta cadence.
        // This executor deliberately survives message.start -> delta -> complete. The previous
        // effect restarted around those boundaries and briefly rendered the authoritative full
        // tail before rewinding to a short prefix. Completion also bypassed the reveal buffer and
        // replaced it with the full answer in one frame. Both paths looked like screen flashing.
        while (isActive) {
            val newest = latestAssistantSource
            if (newest?.isStreaming == true && activeStreamId != newest.id) {
                activeStreamId = newest.id
                // A later REST/cache row is persisted content, not a new delta burst. Live rows
                // without a server id keep ordinary typewriter pacing from character zero.
                revealedCount = if (newest.serverId != null) newest.text.length else 0
                renderedSource = null
                renderedTail = newest.copy(text = "", thinking = "", tools = emptyList(), images = emptyList(), files = emptyList())
            }
            if (newest != null && newest.id == activeStreamId) {
                // Between down and touch slop the list still reports "at bottom".
                // Hold presentation (including completion) only, never event processing.
                if (touchingTail && listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset == 0
                ) {
                    delay(STREAM_RENDER_INTERVAL_MS)
                    continue
                }
                val target = newest.text.length
                // An authoritative completion may correct/shorten the last delta. That is the only
                // legal backwards move; ordinary streaming prefixes are strictly monotone.
                if (target < revealedCount) revealedCount = target
                val paced = nextRevealCount(revealedCount, target)
                if (newest != renderedSource || paced != revealedCount) {
                    renderedSource = newest
                    revealedCount = paced
                    val cut = surrogateSafeCut(newest.text, revealedCount)
                    val visible = if (cut >= target) newest else newest.copy(text = newest.text.take(cut))
                    // Regex-based organization of a long tail is a few milliseconds — enough to
                    // steal from a 16ms frame, so snapshot off the main thread.
                    val candidate = withContext(Dispatchers.Default) {
                        visible.stabilizedForStreaming(latestPlaceholder)
                    }
                    renderedTail = retainVisibleStreamingSnapshot(renderedTail, candidate)
                }
                if (!newest.isStreaming && revealedCount >= target) {
                    // Publish the exact final presentation first, then release the visual buffer
                    // only after its measured height has settled. The settled transcript takes
                    // over with identical content, so message.complete cannot snap the final row.
                    renderedTail = withContext(Dispatchers.Default) { newest.organizedForDisplay() }
                    // Keep ownership of the live-tail item until its height animation reaches the
                    // exact final Markdown measurement. Releasing after one frame disabled that
                    // animation mid-flight and reintroduced a small completion snap.
                    val published = android.os.SystemClock.uptimeMillis()
                    repeat(5) { androidx.compose.runtime.withFrameNanos { } }
                    delay(STREAM_SIZE_ANIMATION_MS - (android.os.SystemClock.uptimeMillis() - published))
                    if (latestAssistantSource?.id == newest.id && latestAssistantSource?.isStreaming == false) {
                        activeStreamId = null
                        renderedTail = null
                        renderedSource = null
                    }
                }
            }
            delay(STREAM_RENDER_INTERVAL_MS)
        }
    }
    // Keep the authoritative final record out of the settled prefix while its visual buffer drains.
    // A newly observed streaming record starts as an empty indicator instead of flashing a burst
    // of text and then rewinding when the reveal executor gets its first frame.
    val presentingSource = assistantSource?.takeIf { source ->
        source.isStreaming || source.id == activeStreamId
    }
    val latestUserIndex = state.messages.indexOfLast { it.role == Role.USER }
    val settledMessages = if (presentingSource != null) {
        state.messages.filterIndexed { index, message ->
            index <= latestUserIndex || message.role != Role.ASSISTANT
        }
    } else state.messages
    val settledTurns = remember(sessionId, settledMessages) { settledMessages.organizedConversationTurns() }
    val effectiveTail = presentingSource?.let { source ->
        renderedTail?.takeIf { it.id == source.id }
            ?: if (activeStreamId == source.id && revealedCount > 0) {
                val cut = surrogateSafeCut(source.text, revealedCount.coerceAtMost(source.text.length))
                source.copy(text = source.text.take(cut)).stabilizedForStreaming(toolDataPlaceholder)
            } else {
                source.copy(text = "", thinking = "", tools = emptyList(), images = emptyList(), files = emptyList())
            }
    }
    val displayMessages = remember(settledTurns, effectiveTail) {
        // display_kind=hidden rows are context-only (compaction wrappers etc.) and
        // must not occupy a turn slot at all.
        val visible = settledTurns.filterNot(::isHiddenTimelineMessage)
        val tail = effectiveTail ?: return@remember visible
        val previous = visible.lastOrNull()
        if (previous?.role == Role.ASSISTANT && tail.role == Role.ASSISTANT) {
            visible.dropLast(1) + mergeAssistantTurns(previous, tail)
        } else {
            visible + tail
        }
    }
    val displayKeys = remember(displayMessages) { displayMessages.conversationRenderKeys() }
    val lazyKeys = remember(displayKeys) { listOf("bottom-edge") + displayKeys.asReversed() }
    // Only the most recent assistant turn can be regenerated — regenerating an earlier one
    // would silently drop everything the user and agent said after it.
    val lastAssistantId = displayMessages.lastOrNull { it.role == Role.ASSISTANT }?.id
    val processesVisible = visibleProcesses.isNotEmpty()
    val sessionRunIndicator = showsSessionRunIndicator(isGenerating, state.messages)

    // reverseLayout pins the viewport to the newest content natively: while the list rests at
    // (firstVisibleItemIndex = 0, offset = 0), a growing streaming turn stays glued to the bottom
    // with ZERO programmatic scrolling. The previous forward layout chased the tail with an
    // instant scrollToItem every 64ms — the visible stream jitter — and needed pixel-tolerance
    // "did we land" checks that made the jump button unreliable on dense screens.
    val atBottom = remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        }
    }
    // ---- Turn navigation (docs/DESIGN.md §5.4 上一组对话胶囊 / 我的提问) ----------------------
    // The visible span is the only layout-derived value: a small IntRange that changes when an
    // item enters or leaves the viewport, not on every scrolled pixel, so the pill recomposes a
    // handful of times per screen of scrolling rather than per frame.
    val turnGroups = remember(displayMessages) { turnGroups(displayMessages) }
    val turnCount = displayMessages.size
    val visibleSpan = remember(listState, turnCount) {
        derivedStateOf {
            var lowest = Int.MAX_VALUE
            var highest = -1
            for (item in listState.layoutInfo.visibleItemsInfo) {
                val messageIndex = listMessageIndex(turnCount, item.index) ?: continue
                if (messageIndex < lowest) lowest = messageIndex
                if (messageIndex > highest) highest = messageIndex
            }
            if (highest < 0) null else lowest..highest
        }
    }
    val turnTopInsetPx = with(androidx.compose.ui.platform.LocalDensity.current) { (2.dp - TURN_SPACING).roundToPx() }
    // One owner for programmatic turn jumps, mirroring bottomRequests: a user drag steals the
    // scroll mutex and surfaces as CancellationException, which is the user's call.
    val jumpRequests = remember(sessionId, artifactScope) { Channel<TurnJumpRequest>(Channel.CONFLATED) }
    // Landing feedback (docs/DESIGN.md §5.4, decision 2026-09-03): the prompt jumped to shows an
    // outline only — no fill, unlike the search highlight — that fades over TURN_JUMP_FLASH_MS.
    // It starts when the jump has LANDED, not when the row was tapped: closing the sheet and the
    // scroll itself take most of a second, and a fade started at the tap was gone on arrival.
    var jumpFlashIndex by remember(sessionId) { mutableStateOf<Int?>(null) }
    var jumpFlashTick by remember(sessionId) { mutableStateOf(0L) }
    val jumpFlash = remember(sessionId) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(jumpFlashTick) {
        if (jumpFlashIndex != null) {
            // Hold at full strength first so the eye catches it, then fade.
            jumpFlash.snapTo(1f)
            delay(TURN_JUMP_FLASH_HOLD_MS)
            jumpFlash.animateTo(0f, tween((TURN_JUMP_FLASH_MS - TURN_JUMP_FLASH_HOLD_MS).toInt(), easing = Motion.Standard))
            jumpFlashIndex = null
        }
    }
    LaunchedEffect(sessionId, listState, jumpRequests) {
        for (request in jumpRequests) {
            try {
                listState.alignItemTopToViewport(request.listIndex, turnTopInsetPx)
                jumpFlashIndex = request.anchorIndex
                jumpFlashTick = System.nanoTime()
            } catch (stolen: CancellationException) {
                // The user dragged during the jump: no landing to announce.
                currentCoroutineContext().ensureActive()
            }
        }
    }
    // Single owner of programmatic bottom snaps. A user drag holds the scroll mutex at UserInput
    // priority, so a losing Default-priority snap surfaces as a CancellationException; swallow the
    // theft (the user wants control) and rethrow only when this effect itself is being cancelled.
    // One uncaught theft used to kill the old scroll executor for the rest of the screen.
    val bottomRequests = remember(sessionId) { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(sessionId, listState, bottomRequests) {
        for (request in bottomRequests) {
            try {
                listState.scrollToItem(0)
            } catch (stolen: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
    }

    val jumpToGroup: (Int) -> Unit = { groupIndex ->
        turnGroups.getOrNull(groupIndex)?.let { group ->
            semanticViewport.cancelRestoreForUser()
            jumpRequests.trySend(TurnJumpRequest(messageListIndex(turnCount, group.anchorIndex), group.anchorIndex))
        }
    }
    var promptListOpen by remember(sessionId) { mutableStateOf(false) }
    var artifactsOpen by remember(artifactScope) { mutableStateOf(false) }
    var artifactContext by remember(artifactScope) { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = artifactContext && !artifactsOpen && !searchOpen) {
        artifactContext = false; artifactsOpen = true
    }
    val artifactsListState = androidx.compose.runtime.key(artifactScope) { rememberLazyListState() }
    var artifacts by remember(artifactScope) { mutableStateOf(emptyList<ConversationArtifact>()) }
    LaunchedEffect(artifactScope, artifactsOpen, displayMessages) {
        if (artifactsOpen) artifacts = withContext(Dispatchers.Default) { conversationArtifacts(displayMessages) }
    }
    LaunchedEffect(openArtifactsTick) { if (openArtifactsTick > 0L) { artifactsOpen = true; artifactContext = false } }
    val artifactsHistoryLoader by androidx.compose.runtime.rememberUpdatedState(onArtifactsOpened)
    LaunchedEffect(artifactsOpen, state.historyLoaded) { if (artifactsOpen) artifactsHistoryLoader() }
    if (artifactsOpen) {
        ConversationArtifactsSheet(artifacts, olderHistory.copy(loading = olderHistory.loading || (!state.historyLoaded && state.historyError == null)), artifactsListState,
            initialHistoryError = state.historyError,
            onRetry = { artifactsHistoryLoader() }, onOpenImage = onOpenImage,
            onOpenFile = onFileOpen, onShareFile = onFileShare,
            onContext = { artifact ->
                val index = displayMessages.indexOfFirst { it.id == artifact.messageId }
                if (index >= 0) {
                    artifactsOpen = false; artifactContext = true
                    semanticViewport.cancelRestoreForUser()
                    jumpRequests.trySend(TurnJumpRequest(messageListIndex(turnCount, index), index))
                }
            }, onDismiss = { artifactsOpen = false })
    }
    LaunchedEffect(openPromptListTick) { if (openPromptListTick > 0L) promptListOpen = true }
    val latestPromptListOpened by androidx.compose.runtime.rememberUpdatedState(onPromptListOpened)
    LaunchedEffect(promptListOpen) { if (promptListOpen) latestPromptListOpened() }
    if (promptListOpen) {
        val currentGroupIndex = visibleSpan.value?.let { groupIndexOf(turnGroups, it.first) } ?: turnGroups.lastIndex
        val rows = remember(turnGroups, displayMessages, currentGroupIndex, language) {
            promptRows(turnGroups, displayMessages, currentGroupIndex, language) { formatTimeSeparator(it, language) }
        }
        PromptListSheet(
            rows = rows,
            onPick = { row ->
                promptListOpen = false
                jumpToGroup(row.groupIndex)
            },
            onLatest = {
                promptListOpen = false
                bottomRequests.trySend(Unit)
            },
            onDismiss = { promptListOpen = false },
        )
    }
    // Capture an exact same-width fallback when a gesture settles. Unlike observing offsets, this
    // emits only at the beginning/end of a scroll, so it does not put per-frame work back onto the
    // hot fling path that previous versions worked hard to remove.
    LaunchedEffect(listState, semanticViewport) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (!scrolling) {
                    val firstIndex = listState.firstVisibleItemIndex
                    val firstKey = listState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.index == firstIndex }
                        ?.key as? String
                    semanticViewport.updateListPosition(
                        firstKey,
                        firstIndex,
                        listState.firstVisibleItemScrollOffset,
                    )
                }
            }
    }

    // Both fullscreen overlays have to freeze the same scroll position, so they share one capture.
    val captureViewportForOverlay: () -> Unit = {
        val firstIndex = listState.firstVisibleItemIndex
        val firstKey = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == firstIndex }
            ?.key as? String
        semanticViewport.updateListPosition(
            firstKey,
            firstIndex,
            listState.firstVisibleItemScrollOffset,
        )
        semanticViewport.lockForOverlay()
    }

    val openImageViewer: (String, ChatImage) -> Unit = { messageId, image ->
        captureViewportForOverlay()
        onOpenImage(messageId, image)
    }

    val openTableFullscreen: (String) -> Unit = { raw ->
        captureViewportForOverlay()
        onOpenTableFullscreen(raw)
    }

    // Sending returns to the bottom because the USER pressed send — driven directly by that
    // action via [scrollToBottomTick]. The previous inference (watching the last user turn's
    // content-derived render key) misfired whenever background history reconciliation nudged
    // that key (text normalization, image metadata hydration, occurrence shifts), yanking a
    // reader mid-history to the bottom. Data changes must never steal the viewport.
    LaunchedEffect(scrollToBottomTick) {
        if (scrollToBottomTick > 0L) {
            // submit() updates the tick before the ViewModel's launched send job appends the user
            // turn, and the IME/composer also resize the viewport. Wait for those two layout edges
            // so the one explicit snap targets the new transcript, not the old pre-send bottom.
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            bottomRequests.trySend(Unit)
        }
    }

    // ---- Diagnostics probes ---------------------------------------------------------------
    // Installed ONLY while Settings→诊断 is on. The previous always-installed version read
    // listState.layoutInfo inside snapshotFlow — that made it emit on EVERY layout pass of a
    // fling and burned a main-thread collect per frame even with diagnostics off, which is
    // exactly the kind of frame cost that collapses a hard fling into a single-frame jump.
    val probesEnabled = com.hermes.client.data.diagnostics.DebugLog.isEnabled()
    if (probesEnabled) {
        // Probe A: viewport anchor movements. Observes only the anchor INDEX (offset/layoutInfo
        // deliberately not read); the key is sampled once, only when a jump is detected.
        LaunchedEffect(listState, sessionId) {
            var lastIndex = -1
            androidx.compose.runtime.snapshotFlow { listState.firstVisibleItemIndex }
                .collect { index ->
                    if (lastIndex > 3 && index <= 1) {
                        com.hermes.client.data.diagnostics.DebugLog.log(
                            "anchor",
                            "JUMP index $lastIndex->$index key=" +
                                "${listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key} " +
                                "scrolling=${listState.isScrollInProgress}",
                        )
                    }
                    lastIndex = index
                }
        }
        // Probe B: render-key churn — the signature of keys being reshuffled under a reader.
        var probeKeys by remember(sessionId) { mutableStateOf<List<String>>(emptyList()) }
        LaunchedEffect(displayKeys) {
            val old = probeKeys
            if (old.isNotEmpty() && old.size == displayKeys.size && old != displayKeys) {
                val changed = old.indices.count { old[it] != displayKeys[it] }
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "keys",
                    "reshuffle: $changed/${displayKeys.size} keys changed, tail=${displayKeys.takeLast(2)}",
                )
            } else if (old.size != displayKeys.size) {
                com.hermes.client.data.diagnostics.DebugLog.log("keys", "count ${old.size} -> ${displayKeys.size}")
            }
            probeKeys = displayKeys
        }
    }

    // Search-highlight navigation, mapped from turn order to the reversed list order. The size is
    // a key on purpose: new turns shift the reversed index of the same logical match. Offset 1
    // skips the permanent bottom-edge slot at index 0.
    LaunchedEffect(highlightIndex, searchContext, displayMessages.size) {
        val target = highlightIndex ?: return@LaunchedEffect
        val listIndex = 1 + (displayMessages.lastIndex - target)
        if (listIndex >= 0) {
            try {
                // A visible oversized turn is already mounted. Resetting it to its edge
                // would first move away from the current mark before the precise relocation.
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == listIndex }) {
                    listState.scrollToItem(listIndex)
                }
            } catch (stolen: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
    }

    val restoreGeneration = semanticViewport.restoreGeneration
    LaunchedEffect(restoreGeneration, listState, lazyKeys) {
        if (restoreGeneration <= 0 || !semanticViewport.isRestoring()) return@LaunchedEffect
        // MutatorMutex cancels the job owning a scroll, including a LaunchedEffect itself. Give
        // each attempt its own child job: a layout mutation may cancel that attempt, while the
        // bounded restore survives. Cancelling this effect still cancels its child immediately.
        suspend fun scrollAttempt(block: suspend () -> Unit): Boolean = kotlinx.coroutines.coroutineScope {
            val attempt = async { block() }
            try { attempt.await(); true }
            catch (stolen: CancellationException) { currentCoroutineContext().ensureActive(); false }
        }
        var stableFrames = 0
        var coarseTargetApplied = false
        var offsetTargetApplied = false
        var settled = false
        var previousLayout: List<Triple<Any, Int, Int>>? = null
        var geometryFrames = 0
        for (attempt in 0 until VIEWPORT_RESTORE_MAX_FRAMES) {
            androidx.compose.runtime.withFrameNanos { }
            if (!semanticViewport.isRestoring()) return@LaunchedEffect
            if (semanticViewport.restoringBottom()) {
                if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                    stableFrames = 0
                    if (!scrollAttempt { listState.scrollToItem(0) }) continue
                } else {
                    stableFrames++
                    if (stableFrames >= VIEWPORT_RESTORE_STABLE_FRAMES) {
                        settled = true
                        break
                    }
                }
                continue
            }
            // Fullscreen rotation can trigger a short chain of configurations. Prefer returning
            // to the captured width, but do not require it: after the wait, the same stable turn
            // is still the correct coarse target at any width.
            if (
                semanticViewport.waitingForExactWidth() &&
                attempt < VIEWPORT_EXACT_WIDTH_WAIT_FRAMES
            ) continue
            if (!coarseTargetApplied) {
                val target = semanticViewport.restoreTarget(lazyKeys)
                if (target == null) continue
                if (
                    listState.firstVisibleItemIndex != target.index ||
                    listState.firstVisibleItemScrollOffset != 0
                ) {
                    // First compose the saved item at offset zero. Applying a large saved offset
                    // to its short Markdown placeholder skips it before parsing can finish.
                    if (!scrollAttempt { listState.scrollToItem(target.index, 0) }) continue
                }
                coarseTargetApplied = true
                stableFrames = 0
                continue
            }
            // Parsing a restored turn can change its measured height after the coarse scroll.
            // The final parse also resumes a restore that outlived the bounded frame budget.
            if (semanticViewport.pendingParses > 0) { stableFrames = 0; geometryFrames = 0; continue }
            val layout = listState.layoutInfo.visibleItemsInfo.map { Triple(it.key, it.offset, it.size) }
            geometryFrames = if (layout == previousLayout) geometryFrames + 1 else 0
            previousLayout = layout
            // Parsing completion precedes layout/global-position publication. Correcting against
            // placeholder measurements can hit the list's end and dispose the saved landmark.
            if (geometryFrames < VIEWPORT_RESTORE_STABLE_FRAMES) continue
            if (!offsetTargetApplied) {
                val target = semanticViewport.restoreTarget(lazyKeys) ?: continue
                if (!scrollAttempt { listState.scrollToItem(target.index, target.offset) }) continue
                offsetTargetApplied = true
                geometryFrames = 0
                stableFrames = 0
                continue
            }
            val correction = semanticViewport.correctionPx() ?: continue
            if (kotlin.math.abs(correction) <= VIEWPORT_RESTORE_TOLERANCE_PX) {
                stableFrames++
                if (stableFrames >= VIEWPORT_RESTORE_STABLE_FRAMES) {
                    settled = true
                    break
                }
            } else {
                stableFrames = 0
                geometryFrames = 0
                // reverseLayout reverses the scroll axis: a block moved down by +N pixels
                // needs a -N programmatic delta to return to its previous window coordinate.
                if (!scrollAttempt { listState.scrollBy(-correction) }) continue
            }
        }
        // Never discard the semantic anchor merely because async Markdown needed longer than the
        // bounded frame budget. A later configuration/dismiss request can resume the transaction,
        // and a user drag still cancels it immediately.
        if (settled && semanticViewport.isRestoring()) {
            semanticViewport.finishRestore(restoreGeneration)
        } else if (semanticViewport.isRestoring()) {
            semanticViewport.waitForPendingParse()
        }
    }

    if (displayMessages.isEmpty() && visibleProcesses.isEmpty()) {
        when {
            // A locally created session has nothing to load and nothing to fail: the greeting
            // overlay (ChatScreen) owns this area, so render only the blank ground for it.
            isNewSession -> Box(modifier.fillMaxSize())
            state.replySync == ReplySync.INCOMPLETE -> ReplySyncFailure(onRetryReply)
            state.replySync == ReplySync.CHECKING || state.historyLoading -> ChatHistorySkeleton(modifier.fillMaxSize())
            state.historyError != null -> Box(
                modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    state.historyError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    localized(language, "发条消息，开始和 Hermes 对话。", "Send a message to start chatting with Hermes."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    // Loading completion only means that authoritative rows exist. Markdown and LazyColumn still
    // need several frames to measure the answer and restore the tail or saved reading position.
    // Readiness belongs to this mounted list, not the saved conversation: a new navigation entry
    // rebuilds Markdown/layout even when the predecessor was already visible. Only a cold entry
    // shows a skeleton while this local transaction settles; cached content never waits on HTTP.
    var initialPresentationReady by remember(sessionId) { mutableStateOf(false) }
    val waitingForInitialTail by rememberUpdatedState(
        presentingSource?.text?.isNotEmpty() == true && effectiveTail?.text.isNullOrEmpty(),
    )
    LaunchedEffect(
        sessionId,
        state.historyLoading,
        state.historyLoaded,
        state.isGenerating,
        displayMessages.size,
    ) {
        if (initialPresentationReady) return@LaunchedEffect
        val immediate = immediatePresentationDecision(
            alreadyPresented = initialPresentationReady,
            isGenerating = state.isGenerating,
            historyLoading = state.historyLoading,
            historyLoaded = state.historyLoaded,
            hasTranscript = displayMessages.isNotEmpty(),
        )
        when {
            immediate != null -> initialPresentationReady = immediate
            else -> {
                var previousSignature: List<Triple<Any, Int, Int>>? = null
                var stableFrames = 0
                var layoutFrames = 0
                while (isActive) {
                    androidx.compose.runtime.withFrameNanos { }
                    val visible = listState.layoutInfo.visibleItemsInfo
                    // A live tail is prepared off the main thread. Its initial empty placeholder
                    // and a paused Markdown parse can look geometrically stable but are not ready.
                    if (visible.isEmpty() || semanticViewport.pendingParses > 0 ||
                        semanticViewport.isRestoring() || waitingForInitialTail
                    ) {
                        stableFrames = 0
                        previousSignature = null
                        // Suspend until async work completes instead of requesting an unbounded
                        // series of frames while the parser or saved-position restore is waiting.
                        androidx.compose.runtime.snapshotFlow {
                            semanticViewport.pendingParses == 0 &&
                                !semanticViewport.isRestoring() && !waitingForInitialTail
                        }.first { it }
                        continue
                    }
                    layoutFrames++
                    val signature = visible.map { Triple(it.key, it.offset, it.size) }
                    stableFrames = if (signature == previousSignature) stableFrames + 1 else 0
                    previousSignature = signature
                    val settledAtTail = listState.firstVisibleItemIndex == 0 &&
                        listState.firstVisibleItemScrollOffset == 0
                    if (((settledAtTail || restoringOnEntry) && stableFrames >= INITIAL_PRESENTATION_STABLE_FRAMES) ||
                        layoutFrames >= INITIAL_PRESENTATION_MAX_FRAMES
                    ) {
                        // Bound only usable layout frames. Slow parsing/restoration must not
                        // exhaust the budget and expose a short placeholder on frame 31.
                        initialPresentationReady = true
                        return@LaunchedEffect
                    }
                }
            }
        }
    }
    // HG-104: the transcript opens on its newest page. Reaching the top edge — a few turns early,
    // so the page is usually in before the reader arrives — asks for the page before it. Keyed on
    // the transition into "near the top", so a page that adds nothing is not requested again
    // until the reader scrolls away and back.
    val latestLoadOlder by androidx.compose.runtime.rememberUpdatedState(onLoadOlder)
    LaunchedEffect(sessionId, listState, initialPresentationReady) {
        if (!initialPresentationReady) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            info.totalItemsCount > 1 && lastVisible >= info.totalItemsCount - 1 - OLDER_HISTORY_PREFETCH_ITEMS
        }
            .distinctUntilChanged()
            .collect { nearTop -> if (nearTop) latestLoadOlder() }
    }
    val transcriptAlpha by animateFloatAsState(
        targetValue = if (initialPresentationReady) 1f else 0f,
        animationSpec = tween(durationMillis = INITIAL_PRESENTATION_CROSSFADE_MS),
        label = "chat-history-reveal",
    )

    // Claude-style keyboard dismissal: a downward drag on the conversation collapses the IME
    // instead of requiring a tap on whitespace. Observation-only — it never consumes scroll.
    val keyboard = LocalSoftwareKeyboardController.current
    val imeDismissConnection = remember(keyboard) {
        object : NestedScrollConnection {
            // hide() is an IPC; calling it on every pre-scroll frame of a downward drag was a
            // per-frame cost on the hot scroll path. Latch once per gesture, re-arm on rest.
            private var hidThisGesture = false
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 4f && !hidThisGesture) {
                    hidThisGesture = true
                    keyboard?.hide()
                }
                return Offset.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                hidThisGesture = false
                return Velocity.Zero
            }
        }
    }

    StreamingOutputHaptics(
        sessionId = sessionId,
        source = latestAssistantSource,
        displayed = displayMessages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT },
        enabled = outputHapticsEnabled && transcriptAlpha >= 0.99f,
        config = outputHapticConfig,
        generating = isGenerating,
        viewport = semanticViewport,
        toolDataPlaceholder = toolDataPlaceholder,
    )
    // Keep raw network packets out of the lazy content lambda until the next
    // paced presentation is ready.
    val presenting = presentingSource != null
    val runStartedAt = state.runStartedAt
    val historyScope = key(sessionId) { androidx.compose.runtime.rememberCoroutineScope() }
    val history = remember(historyScope) { HistoryMarkdown(historyScope) }
    val live = remember(history, displayKeys.lastOrNull()) { LiveTurnHeight() }
    CompositionLocalProvider(LocalChatViewportController provides semanticViewport, LocalHistoryMarkdown provides history) {
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            // Item 0 renders at the bottom edge. A viewport resting at (index 0, offset 0) stays
            // pinned to the newest content as it grows — the whole "follow the tail" machinery of
            // the previous forward layout is simply the physics of this orientation.
            reverseLayout = true,
            modifier = Modifier
                .fillMaxSize()
                .alpha(transcriptAlpha)
                .testTag("chat-message-list")
                .onGloballyPositioned { semanticViewport.updateViewport(it.boundsInWindow()) }
                .onSizeChanged { semanticViewport.onViewportWidth(it.width) }
                // A simple tap on conversation whitespace exits the expanded composer. Drag gestures
                // remain scrolling gestures, and taps consumed by message actions are left alone.
                .pointerInput(sessionId, listState) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        touchingTail = true
                        try {
                            while (awaitPointerEvent().changes.any { it.pressed }) Unit
                        } finally {
                            touchingTail = false
                        }
                    }
                }
                .pointerInput(onBlankAreaTap) { detectTapGestures { onBlankAreaTap() } }
                .nestedScroll(imeDismissConnection)
                .padding(horizontal = 22.dp, vertical = 10.dp),
        ) {
            // Index 0 is a PERMANENT slot pinned to the bottom edge. When the processes card lived
            // in a conditional item, every process start/stop inserted or removed it at index 0,
            // shoving the pinned viewport up by a card height and snapping it back — the largest
            // single source of visible jumping during agent runs. A permanent slot only grows and
            // shrinks in place, which the bottom-pinned layout absorbs smoothly — and because new
            // turns now insert ABOVE this anchored slot, a pinned viewer sees them without any
            // programmatic scroll at all. The 1dp spacer keeps the empty slot measurable so the
            // at-bottom check stays exactly (index 0, offset 0).
            item(key = "bottom-edge") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = tween(
                                durationMillis = STREAM_SIZE_ANIMATION_MS,
                                easing = LinearOutSlowInEasing,
                            ),
                            alignment = Alignment.BottomStart,
                        ),
                ) {
                    if (processesVisible || visibleSubagents.isNotEmpty() || sessionRunIndicator ||
                        state.replySync == ReplySync.INCOMPLETE) {
                        Column(Modifier.padding(top = TURN_SPACING), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // The run is active but no bubble is streaming yet (docs/DESIGN.md §5.6):
                            // the indicator belongs to the session's run, so it lives in this
                            // permanent slot rather than in a bubble that may not exist.
                            if (sessionRunIndicator) {
                                RunningStatusLine(sessionRunPlaceholder(sessionId, runStartedAt))
                            }
                            if (state.replySync == ReplySync.INCOMPLETE) ReplySyncFailure(onRetryReply)
                            if (visibleSubagents.isNotEmpty()) SubagentsCard(visibleSubagents)
                            if (processesVisible) BackgroundProcessesCard(visibleProcesses)
                        }
                    } else {
                        Spacer(Modifier.height(1.dp))
                    }
                }
            }
            // Stable turn keys are independent of list position and gateway ids. The latter can be
            // duplicated (model name) or replaced when REST history reconciles a locally streamed
            // turn — and with reverseLayout they are also what keeps an upward reader anchored
            // while new turns insert at the bottom of the list. Inter-turn spacing rides on each
            // turn's top edge instead of Arrangement.spacedBy so the permanent (possibly empty)
            // bottom slot never contributes a phantom gap.
            val turnCount = displayMessages.size
            itemsIndexed(
                displayMessages.asReversed(),
                key = { reversed, _ -> displayKeys[turnCount - 1 - reversed] },
            ) { reversed, msg ->
                val index = turnCount - 1 - reversed
                val canRegenerate = msg.id == lastAssistantId && !isGenerating
                // Every settled assistant turn carries its action row (HG-95): long press now
                // selects text in place, so the row is the way to a turn's actions, earlier turns
                // included. AssistantTurn itself withholds it while the turn is still streaming;
                // 重新生成 stays on the latest turn only, through canRegenerate.
                val showAssistantActions = true
                val smoothLiveResize = index == displayMessages.lastIndex && presenting
                val timestamp = msg.timestamp?.takeIf { msg.role != Role.SYSTEM && timelineNoteFor(msg) == null }
                val previousTs = if (timestamp == null) null else (index - 1 downTo 0).firstNotNullOfOrNull { i ->
                    val prior = displayMessages[i]
                    prior.timestamp?.takeIf { prior.role != Role.SYSTEM && timelineNoteFor(prior) == null }
                }
                val turnAnchorKey = "${msg.id}:turn"
                val turnViewport = LocalChatViewportController.current
                val latestReply = reversed == 0 && msg.role == Role.ASSISTANT
                if (latestReply) androidx.compose.runtime.DisposableEffect(live) {
                    onDispose { live.clear() }
                }
                val incoming = remember(history, turnAnchorKey, msg.text) { IncomingTurn() }
                val prosePrefix = "${msg.id}:markdown:"
                androidx.compose.runtime.DisposableEffect(turnViewport, turnAnchorKey) {
                    onDispose { turnViewport?.removeBlock(turnAnchorKey) }
                }
                Column(
                    Modifier
                        .padding(top = TURN_SPACING)
                        .then(
                            if (latestReply) {
                                Modifier.onPlaced {
                                    live.placed(
                                        listState, it.size.height,
                                        keepTracking = smoothLiveResize ||
                                            (live.tracking && semanticViewport.waitingForFinalLayout(prosePrefix)),
                                        skip = semanticViewport.isRestoring() || searchOpen,
                                    )
                                }.onGloballyPositioned { live.commit(listState) }
                            } else Modifier
                        )
                        .then(if (smoothLiveResize) liveReplySize(listState, live) else Modifier)
                        // A visible prompt shares the reply's movement. Bridging only the reply
                        // would briefly change the spacing between them during a slow frame.
                        .then(
                            if (presenting || live.tracking) {
                                Modifier.offset { androidx.compose.ui.unit.IntOffset(0, live.placementOffset) }
                            } else Modifier
                        )
                        .onGloballyPositioned {
                            turnViewport?.updateBlock(turnAnchorKey, it.boundsInWindow(clipBounds = false))
                            if (!smoothLiveResize && !(latestReply && live.tracking) && msg.role == Role.ASSISTANT && !msg.isStreaming) {
                                incoming.placed(
                                    listState, msg.id, it.size.height,
                                    semanticViewport.hasPendingProse(prosePrefix), semanticViewport.isRestoring(),
                                )
                            }
                        },
                ) {
                    if (timestamp != null && showsTimeSeparator(previousTs, timestamp)) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            HorizontalDivider(Modifier.weight(1f))
                            Text(chatDay(timestamp, language), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            HorizontalDivider(Modifier.weight(1f))
                        }
                    }
                    MessageBubble(
                        msg,
                        canRegenerate,
                        showAssistantActions,
                        onEditResend,
                        onRetrySend,
                        onCheckDelivery,
                        onRemoveUnknownNotice,
                        deliveryRecovery[msg.id] ?: MessageDeliveryRecovery(),
                        onDiscardSend,
                        sendDiagnosticFor,
                        sendErrorCodeFor,
                        onRegenerate,
                        onRetryWithModel,
                        openTableFullscreen,
                        isSpeaking,
                        onReadAloud,
                        onStopReading,
                        openImageViewer,
                        onFileOpen,
                        onFileShare,
                        smoothLiveResize = smoothLiveResize,
                        landingAlpha = if (index == jumpFlashIndex) jumpFlash.value else 0f,
                        searchContext = searchContext,
                    )
                }
            }
            // Above the first turn (reverseLayout: the last item), so it appears where the reader
            // is scrolling to and never moves what they are reading.
            olderHistory.error?.let { error ->
                item(key = OLDER_HISTORY_ERROR_KEY) {
                    HistoryFailedRow(error, onRetry = if (error.retryable) onRetryOlder else null)
                }
            }
        }
        if (artifactContext && !searchOpen) {
            Surface(onClick = { artifactContext = false; artifactsOpen = true },
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
                color = MaterialTheme.colorScheme.surface, shape = CircleShape, shadowElevation = 4.dp) {
                Text(localized(language, "返回产物", "Back to artifacts"), modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.labelLarge)
            }
        }
        ChatScrollControls(
            listState, semanticViewport, sessionId, visibleSpan, atBottom, initialPresentationReady,
            searchOpen, history, displayMessages, turnGroups, jumpToGroup,
            onOpenList = { promptListOpen = true },
            onLatest = { bottomRequests.trySend(Unit) },
        )
        if (enteredWithoutContent && transcriptAlpha < 1f) {
            ChatHistorySkeleton(
                Modifier
                    .fillMaxSize()
                    .alpha(1f - transcriptAlpha),
            )
        }
        // Showing a stored transcript while the authoritative one is still on its way is exactly
        // the "refresh with content already visible" row of docs/DESIGN.md §5.4's table: a 2dp
        // line that does not cover what is being read, never a skeleton over readable text.
        // An older page on its way is the same row of that table: 加载更多 (HG-104).
        val checkingChange = state.replySync == ReplySync.CHECKING ||
            (historyChanged && state.historyLoading && state.historyLoaded)
        val revealChange = com.hermes.client.ui.components.showSessionUpdate(sessionId, checkingChange)
        if (transcriptAlpha >= 1f && (revealChange || olderHistory.loading)) {
            com.hermes.client.ui.components.TopProgressLine(
                Modifier.fillMaxWidth().align(Alignment.TopCenter),
            )
        }
    }
    }
}

// Read scroll state in a separate restart scope. Crossing a row boundary should update
// navigation and prefetch without rebuilding the transcript or scanning process state.
@Composable
private fun androidx.compose.foundation.layout.BoxScope.ChatScrollControls(
    listState: androidx.compose.foundation.lazy.LazyListState,
    semanticViewport: ChatViewportController,
    sessionId: String,
    spanState: androidx.compose.runtime.State<IntRange?>,
    bottomState: androidx.compose.runtime.State<Boolean>,
    initialPresentationReady: Boolean,
    searchOpen: Boolean,
    history: HistoryMarkdown,
    displayMessages: List<ChatMessage>,
    turnGroups: List<TurnGroup>,
    jumpToGroup: (Int) -> Unit,
    onOpenList: () -> Unit,
    onLatest: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val atBottom = bottomState.value
    val visibleSpan = spanState.value
    androidx.compose.runtime.SideEffect { semanticViewport.setPinnedToBottom(atBottom) }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged) {
        if (isDragged) semanticViewport.cancelRestoreForUser()
    }
    if (initialPresentationReady) visibleSpan?.let { span ->
        // Look through the intervening user prompt (often on screen for only one frame).
        fun neighbor(index: Int, step: Int): ChatMessage? {
            val next = displayMessages.getOrNull(index + step)
            return if (next?.role == Role.USER) displayMessages.getOrNull(index + 2 * step) else next
        }
        PrepareHistoryNeighbor(history, neighbor(span.last, 1))
        PrepareHistoryNeighbor(history, neighbor(span.first, -1))
    }
    val pillTarget = visibleSpan?.let { span ->
        turnPillFor(
            turnGroups,
            topVisibleMessageIndex = span.first,
            visibleMessageRange = span,
            atBottom = atBottom,
            searchOpen = searchOpen,
        )
    }
    // Turn-jump pill: names the group under the viewport's top edge once its prompt has left
    // the screen; a plain fade so it never shifts the transcript. The last content is held
    // through the exit fade so the label does not blank out while disappearing.
    val pillContent = pillTarget?.let { target ->
        val group = turnGroups.getOrNull(target.groupIndex) ?: return@let null
        val prompt = group.promptIndex?.let { displayMessages.getOrNull(it) }
        val label = if (prompt == null) localized(language, "会话开始", "Start of chat") else promptSummary(prompt, language)
        Triple(target.groupIndex, label, target.showList)
    }
    var heldPillContent by remember { mutableStateOf(pillContent) }
    if (pillContent != null && pillContent != heldPillContent) {
        androidx.compose.runtime.SideEffect { heldPillContent = pillContent }
    }
    // Scroll-indicator timing (docs/DESIGN.md §5.4): the pill fades TURN_PILL_IDLE_HIDE_MS after
    // the list settles and comes straight back when it moves. collectLatest cancels a pending
    // hide the moment a new scroll begins. It stays tappable until the fade starts.
    var pillIdleHidden by remember(sessionId) { mutableStateOf(false) }
    LaunchedEffect(listState, sessionId) {
        androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    pillIdleHidden = false
                } else {
                    delay(TURN_PILL_IDLE_HIDE_MS)
                    pillIdleHidden = true
                }
            }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
        // 92% per Stitch 基线-聊天页/滑动引导胶囊 (was 70%). This is only a backstop: the
        // label's own 190dp cap (TURN_PILL_LABEL_MAX_WIDTH) is what actually decides the width.
        val pillMaxWidth = maxWidth * 0.92f
        androidx.compose.animation.AnimatedVisibility(
            visible = initialPresentationReady && pillContent != null && !pillIdleHidden,
            enter = androidx.compose.animation.fadeIn(animationSpec = tween(com.hermes.client.ui.theme.Motion.DurationShort)),
            exit = androidx.compose.animation.fadeOut(animationSpec = tween(com.hermes.client.ui.theme.Motion.DurationShort)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
        ) {
            val content = pillContent ?: heldPillContent
            if (content != null) {
                val (groupIndex, label, showList) = content
                TurnJumpPill(
                    label = label,
                    showList = showList,
                    onJump = { jumpToGroup(groupIndex) },
                    onOpenList = onOpenList,
                    modifier = Modifier.widthIn(max = pillMaxWidth),
                )
            }
        }
    }
    // Hidden while ANY scroll (drag or fling) is in progress: the tap that arrests a hard
    // fling is the same gesture users aim at the conversation, and with the button already
    // materialized under the thumb it used to swallow that tap as a click -> scrollToItem(0)
    // -> the "sudden snap to bottom". While scrolling the node simply does not exist, so the
    // arresting tap cannot hit it. Avoid an exit animation here: AnimatedVisibility keeps its
    // exiting subtree interactive until the fade completes, recreating the same ghost target.
    if (scrollToBottomShown(initialPresentationReady, atBottom, listState.isScrollInProgress, searchOpen)) {
        Surface(
            onClick = onLatest,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 6.dp,
        ) {
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = localized(language, "回到最新消息", "Jump to latest message"),
                // Neutral tint + 48dp target: this is a navigation aid, not a semantic
                // action, so it follows the composer's quiet icon language instead of
                // spending accent color (audit: accent density already runs high).
                modifier = Modifier.padding(12.dp).size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReplySyncFailure(retry: () -> Unit) {
    HistoryFailedRow(
        com.hermes.client.data.error.AppError(com.hermes.client.data.error.AppErrorCode.HISTORY_INCOMPLETE, true),
        retry,
        tag = "reply-sync-error",
    )
}

/** Start the older-page load this many turns before the very top (HG-104). */
internal const val OLDER_HISTORY_PREFETCH_ITEMS = 3

internal const val OLDER_HISTORY_ERROR_KEY = "older-history-error"

/**
 * The older page could not be loaded (HG-104). A quiet line above the first turn, in the time
 * separator's register rather than an alert: everything below it is intact, only the part above is
 * missing. The retry is offered only when the classified failure says retrying can help.
 */
@Composable
private fun HistoryFailedRow(
    error: com.hermes.client.data.error.AppError,
    onRetry: (() -> Unit)?,
    tag: String = "older-history-error",
) {
    val language = LocalAppLanguage.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = TURN_SPACING, bottom = 4.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = error.localizedMessage(language),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (onRetry != null) {
            androidx.compose.material3.TextButton(onClick = onRetry) {
                Text(localized(language, "重试", "Retry"))
            }
        }
    }
}

/**
 * Stable render keys survive local-id to REST-id replacement and adjacent assistant-record merges.
 * User text anchors a conversation turn; assistant/system ordinals only advance inside that turn.
 */
/**
 * Whether the transcript can be shown without waiting, or null for "lay it out, wait for the
 * coordinates to stop moving, then reveal".
 *
 * The masked state exists for one reason: a cold open would otherwise show a frame of user
 * bubbles before the list settles on the assistant tail. It was keyed on `historyLoading`, which
 * also covers the refresh that runs behind a transcript we already have — so a cache hit sat
 * fully laid out at alpha 0 with the skeleton over it until the network answered, and the memory
 * cache bought layout work rather than the wait (docs/DESIGN.md §5.4 rule 4). The question is not
 * "is a request running" but "is there anything to show".
 */
internal fun immediatePresentationDecision(
    alreadyPresented: Boolean = false,
    isGenerating: Boolean,
    historyLoading: Boolean,
    historyLoaded: Boolean,
    hasTranscript: Boolean = false,
): Boolean? = when {
    // Presentation is monotone for a composed session: refresh/completion may update content but
    // must never put an already readable transcript back behind the cold-open skeleton.
    alreadyPresented -> true
    // Cached/live text still needs first-mount parsing/layout and saved-position restoration.
    hasTranscript -> null
    // A live run with no transcript has only its running indicator to paint.
    isGenerating -> true
    // Cold open: nothing to draw yet, so the skeleton owns the screen.
    historyLoading && !historyLoaded -> false
    // Not loading and nothing loaded — an error or a brand-new session. Reveal the empty ground.
    !historyLoaded -> true
    // Content in hand. Settle the layout, then reveal, whether or not a refresh is still running.
    else -> null
}

internal fun List<ChatMessage>.conversationRenderKeys(): List<String> = map { it.id }

internal fun ChatMessage.streamContentRevision(): Int =
    text.length + thinking.length + images.sumOf { it.localPath.orEmpty().length + it.state.ordinal } + tools.sumOf { tool ->
        tool.name.length + tool.output.length + if (tool.status == ToolStatus.RUNNING) 1 else 2
    }

@Composable
private fun ChatHistorySkeleton(modifier: Modifier = Modifier) {
    // One skeleton language app-wide: same base, same highlight, same 1200ms sweep as the list
    // skeleton (ui/components/BrandLoader.kt). This used to run at its own 1350ms.
    val base = com.hermes.client.ui.components.skeletonBaseColor()
    val highlight = com.hermes.client.ui.components.skeletonHighlightColor()
    val sweep = com.hermes.client.ui.components.rememberSkeletonSweep()
    fun Modifier.bar(widthFraction: Float): Modifier = this
        .fillMaxWidth(widthFraction)
        .height(18.dp)
        .clip(RoundedCornerShape(9.dp))
        .drawBehind {
            val centerX = (-0.55f + sweep * 2.1f) * size.width
            val halfBand = size.width * 0.34f
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(base, highlight, base),
                    start = Offset(centerX - halfBand, 0f),
                    end = Offset(centerX + halfBand, 0f),
                ),
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
            )
        }
    Column(
        modifier
            .testTag("chat-history-skeleton")
            .padding(horizontal = 24.dp, vertical = 22.dp),
        // Bottom-anchored like the reverseLayout transcript it precedes, so the skeleton->content
        // transition doesn't move the visual mass from the top of the pane to the bottom.
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
    ) {
        Box(Modifier.bar(0.82f))
        Box(Modifier.bar(0.94f))
        Box(Modifier.bar(0.68f))
        Spacer(Modifier.height(18.dp))
        Box(Modifier.bar(0.9f))
        Box(Modifier.bar(0.74f))
    }
}

// Hybrid layout: the user's own turns stay as compact right-aligned bubbles, while the agent's
// turns render full-width and document-style (like the desktop / modern AI apps) so long answers,
// code, and tool traces have room to breathe and read as a transcript rather than an SMS thread.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    msg: ChatMessage,
    canRegenerate: Boolean,
    showAssistantActions: Boolean,
    onEditResend: (String) -> Unit,
    onRetrySend: (String) -> Unit,
    onCheckDelivery: (String) -> Unit,
    onRemoveUnknownNotice: (String) -> Unit,
    deliveryRecovery: MessageDeliveryRecovery,
    onDiscardSend: (String) -> Unit,
    sendDiagnosticFor: (String) -> String?,
    sendErrorCodeFor: (String) -> com.hermes.client.data.error.AppErrorCode?,
    onRegenerate: () -> Unit,
    onRetryWithModel: () -> Unit,
    onOpenTableFullscreen: (String) -> Unit,
    isSpeaking: Boolean,
    onReadAloud: (String) -> Unit,
    onStopReading: () -> Unit,
    onOpenImage: (String, ChatImage) -> Unit,
    onFileOpen: (ChatFile) -> Unit,
    onFileShare: (ChatFile) -> Unit,
    smoothLiveResize: Boolean = false,
    landingAlpha: Float = 0f,
    searchContext: ChatSearchContext? = null,
) {
    // Server-injected timeline markers render as a quiet centered note (no bubble,
    // no long-press actions) — see TimelineNote.kt for the classification rules.
    timelineNoteFor(msg)?.let { note ->
        TimelineNoteRow(note, msg)
        return
    }
    val interrupted = msg.role == Role.ASSISTANT && msg.interrupted && !msg.isStreaming
    androidx.compose.runtime.CompositionLocalProvider(
        LocalChatSearch provides searchContext,
        LocalTurnIsCurrentHit provides (searchContext != null && searchContext.currentMessageId == msg.id),
    ) {
        when (msg.role) {
            Role.USER -> {
                UserBubble(msg, onEditResend, onOpenImage, onFileOpen, onFileShare, landingAlpha = landingAlpha, onRetrySend = onRetrySend, onCheckDelivery = onCheckDelivery, onRemoveUnknownNotice = onRemoveUnknownNotice, deliveryRecovery = deliveryRecovery, onDiscardSend = onDiscardSend, sendDiagnostic = sendDiagnosticFor(msg.id), sendErrorCode = sendErrorCodeFor(msg.id))
                if (msg.timestamp != null) Row(Modifier.fillMaxWidth().padding(top = 5.dp, end = 3.dp),
                    horizontalArrangement = Arrangement.End) { MessageTime(msg.timestamp) }
            }
            else -> if (!interrupted || msg.text.isNotBlank() || msg.tools.isNotEmpty() ||
                msg.thinking.isNotBlank() || msg.images.isNotEmpty() || msg.files.isNotEmpty()
            ) AssistantTurn(
                msg, canRegenerate && !interrupted, showAssistantActions && (!interrupted || msg.text.isNotBlank()),
                onRegenerate, onRetryWithModel, onOpenTableFullscreen, isSpeaking, onReadAloud, onStopReading,
                onOpenImage, onFileOpen, onFileShare, smoothLiveResize = smoothLiveResize, landingAlpha = landingAlpha,
            )
        }
    }
    if (interrupted) {
        val language = LocalAppLanguage.current
        Text(
            localized(language, "本轮已中断", "Turn interrupted") +
                if (msg.serverId != null) " (${com.hermes.client.data.error.AppErrorCode.RUN_UNCONFIRMED.value})" else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/**
 * Send failures whose bubble must not offer a tap, keyed by the code the send actually failed with.
 *
 * docs/ERROR_HANDLING.md: `retryable = false` means the tap is withheld, not merely discouraged —
 * "an offer that cannot work is worse than none, because the user keeps paying for it" (HG-29).
 * A code lands here when no amount of tapping on this phone can change the answer:
 *  - SESS-001, the conversation is gone upstream and could not be silently replaced;
 *  - SESS-015, the restored send's attachment files did not survive to be read back (the disk
 *    copies were evicted, or the record predates the paths — HG-208), so replaying it would
 *    deliver less than the user meant;
 *  - SESS-016, the Mac's Hermes cannot reach its PDF rendering dependency (HG-58) — the fix is on
 *    the Mac, and until it happens every attempt repeats the same 5028;
 *  - SESS-017, the conversation's own answer is larger than the relay can carry, and it only ever
 *    grows, so the next attempt is the same bytes again.
 *
 * SESS-013 is deliberately absent: another client owning the conversation clears by itself, so that
 * one keeps its tap and only names the cause.
 */
internal val TERMINAL_SEND_ERROR_CODES = setOf(
    com.hermes.client.data.error.AppErrorCode.SESSION_NOT_FOUND,
    com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST,
    com.hermes.client.data.error.AppErrorCode.PDF_RENDER_DEPENDENCY_MISSING,
    com.hermes.client.data.error.AppErrorCode.SESSION_TOO_LARGE,
)

/**
 * The sentence a failed send shows. The code decides it, not the delivery state: `FAILED` covers
 * several causes and they must not share one sentence, or the user retries into the same refusal
 * (docs/ERROR_HANDLING.md, docs/DESIGN.md §5.4).
 *
 * Every [TERMINAL_SEND_ERROR_CODES] member needs its own branch, because those withhold the tap —
 * falling through to 「未发送 · 点按重试」 promises a retry the bubble will not perform. HG-162 is
 * exactly that gap: a send restored after a restart, whose staged attachments did not survive,
 * printed the retry copy with no retry behind it.
 * `DeliveryStateTest.every_terminal_send_code_has_its_own_sentence_and_none_offers_a_retry` fails if
 * a code joins the set without a sentence here.
 *
 * The four terminal ones and SESS-013 carry no 「未发送 ·」 prefix: the dimmed bubble and the error
 * mark already say it did not send, and the prefix pushes the compact code onto a second line at
 * 360dp / fontScale 1.3.
 */
internal fun failedSendLabel(
    code: com.hermes.client.data.error.AppErrorCode,
    language: AppLanguage,
): String = when (code) {
    com.hermes.client.data.error.AppErrorCode.FIRST_MODEL_UNVERIFIED ->
        localized(language, "模型未确认 · 核对后点按重试", "Model unverified · Check and tap to retry")
    com.hermes.client.data.error.AppErrorCode.SESSION_NOT_FOUND ->
        localized(language, "会话不存在或已被删除", "This conversation no longer exists")
    com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST ->
        // Says what is gone and what to do about it, because the tap cannot fix this one.
        localized(language, "附件已丢失，请重新选择后发送", "Attachments are gone — pick them again")
    com.hermes.client.data.error.AppErrorCode.PDF_RENDER_DEPENDENCY_MISSING ->
        // Names the Mac, because that is where the fix is.
        localized(language, "Mac 缺少 PDF 渲染依赖", "Mac is missing a PDF renderer")
    com.hermes.client.data.error.AppErrorCode.SESSION_TOO_LARGE ->
        // Names the conversation rather than the message: the message is not what is too big, the
        // transcript it lands in is.
        localized(language, "会话内容过大，无法传输", "Conversation too large to send")
    com.hermes.client.data.error.AppErrorCode.SESSION_OWNED_ELSEWHERE ->
        localized(language, "会话正在另一个客户端运行", "Running on another client")
    else -> localized(language, "未发送 · 点按重试", "Not sent · Tap to retry")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UserBubble(
    msg: ChatMessage,
    onEditResend: (String) -> Unit,
    onOpenImage: (String, ChatImage) -> Unit,
    onFileOpen: (ChatFile) -> Unit,
    onFileShare: (ChatFile) -> Unit,
    landingAlpha: Float = 0f,
    onRetrySend: (String) -> Unit = {},
    onCheckDelivery: (String) -> Unit = {},
    onRemoveUnknownNotice: (String) -> Unit = {},
    deliveryRecovery: MessageDeliveryRecovery = MessageDeliveryRecovery(),
    onDiscardSend: (String) -> Unit = {},
    sendDiagnostic: String? = null,
    sendErrorCode: com.hermes.client.data.error.AppErrorCode? = null,
) {
    val language = LocalAppLanguage.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var selectingText by remember { mutableStateOf(false) }
    // Delivery three-state (docs/DESIGN.md §5.4): the "sending" look is revealed only after
    // 250ms without an ack, so the common sub-300ms send never flickers; "failed" shows at once.
    val unknown = msg.delivery == com.hermes.client.domain.DeliveryState.UNCONFIRMED
    val sending = msg.delivery == com.hermes.client.domain.DeliveryState.SENDING
    // Undeliverable looks like failed (dimmed bubble, error marker) but says something different
    // and offers no tap: the conversation is gone upstream, so retrying is not on the table.
    val undeliverable = msg.delivery == com.hermes.client.domain.DeliveryState.UNDELIVERABLE
    val failed = msg.delivery == com.hermes.client.domain.DeliveryState.FAILED || undeliverable
    var revealSending by remember(msg.id) { mutableStateOf(false) }
    LaunchedEffect(msg.id, sending) {
        if (sending) { delay(SENDING_REVEAL_DELAY_MS); revealSending = true } else revealSending = false
    }
    val dim = revealSending || failed || unknown
    val bg by animateColorAsState(
        targetValue = if (msg.isError) MaterialTheme.colorScheme.errorContainer
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (dim) 0.5f else 0.78f),
        animationSpec = tween(if (dim) 200 else 190),
        label = "userBubbleFill",
    )
    val textColor by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dim) 0.7f else 1f),
        animationSpec = tween(if (dim) 200 else 190),
        label = "userBubbleText",
    )
    val accent = MaterialTheme.colorScheme.primary
    val userShape = RoundedCornerShape(22.dp, 22.dp, 7.dp, 22.dp)
    // Proportional cap instead of a fixed 320dp: a fixed value reads fine on a phone but
    // leaves user bubbles oddly narrow on tablets/landscape. ~82% tracks the Claude app.
    val bubbleMaxWidth = ((com.hermes.client.ui.workspace.LocalChatWidth.current.takeIf { it > 0f }
        ?: LocalConfiguration.current.screenWidthDp.toFloat()) * 0.82f).dp
    val sendingLabel = localized(language, "发送中", "Sending")
    // The status line is driven by the code the send actually failed with, not by the delivery
    // state: FAILED covers several causes and they must not share one sentence. "点按重试" alone
    // is only honest when nothing more specific is known — a refusal the user can act on (the
    // conversation is open on another client) has to say so, or the tap just repeats it.
    val failedErrorCode = sendErrorCode
        ?: if (undeliverable) com.hermes.client.data.error.AppErrorCode.SESSION_NOT_FOUND
        else com.hermes.client.data.error.AppErrorCode.MESSAGE_SEND_FAILED
    val failedLabel = failedSendLabel(failedErrorCode, language)
    val failedCode = failedErrorCode.compact
    val attachmentsLost = failedErrorCode == com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST
    // Whether the tap is offered follows the same rule as the copy: the code decides, not the
    // delivery state. `retryable = failed && !undeliverable` was true for every FAILED bubble,
    // so a terminal code that never got its own DeliveryState — SESS-015's restored send whose
    // attachments are gone, and now SESS-016 — still took the click and still printed
    // "点按重试", with only ChatViewModel.retrySend's early return behind it. That is the belt
    // without the braces docs/ERROR_HANDLING.md asks for: a non-retryable failure must not carry
    // a retry affordance at all.
    val retryable = failed && !undeliverable && failedErrorCode !in TERMINAL_SEND_ERROR_CODES
    // In a channel conversation the right-hand column carries two different speakers: the person
    // on the other app, and anything typed here. Naming them apart is not decoration — a blanket
    // peer label would sign the reader's own words with somebody else's name.
    val speaker = userTurnLabel(msg.id, LocalLocallySentIds.current, LocalBotOrigin.current, language)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      Column(horizontalAlignment = Alignment.End) {
        if (speaker != null) {
            Text(
                speaker,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        Box {
            Column(
                Modifier
                    .widthIn(max = bubbleMaxWidth)
                    // Asymmetric corners (a small "tail" corner) mark this as the sender's bubble.
                    .clip(userShape)
                    .background(bg)
                    // Landing outline: border only, fading. A search hit draws NOTHING here
                    // (HG-46) — the marked words already say which turn you are on, and a tinted,
                    // outlined bubble on top of them was the loudest thing on the screen.
                    .then(
                        if (landingAlpha > 0f) Modifier.border(1.5.dp, accent.copy(alpha = landingAlpha), userShape)
                        else Modifier,
                    )
                    .padding(horizontal = 16.dp, vertical = 11.dp)
                    .semantics {
                        if (revealSending) stateDescription = sendingLabel
                        if (failed) stateDescription = "$failedLabel $failedCode"
                    }
                    // Tap opens the actions (HG-95); long press belongs to text selection. A failed
                    // send that can be retried keeps its tap as the retry, which its label says.
                    .clickable(
                        onClickLabel = if (retryable) localized(language, "重试", "Retry")
                        else localized(language, "更多操作", "More actions"),
                    ) { if (retryable) onRetrySend(msg.id) else menuOpen = true },
            ) {
              CompositionLocalProvider(LocalContentColor provides textColor) {
                if (msg.images.isNotEmpty()) {
                    ChatImageGrid(msg.images) { onOpenImage(msg.id, it) }
                    if (msg.text.isNotBlank() || msg.files.isNotEmpty()) Spacer(Modifier.height(8.dp))
                }
                if (msg.files.isNotEmpty()) {
                    ChatFileList(msg.files, onFileOpen, onFileShare)
                    if (msg.text.isNotBlank()) Spacer(Modifier.height(8.dp))
                }
                if (msg.text.isNotBlank()) {
                    val renderedUrlTokens = remember(msg.text, language) {
                        renderUserUrlTokens(msg.text, localized(language, "链接", "Link"))
                    }
                    val linkStyles = hermesLinkStyles()
                    val visibleText = searchHighlighted(renderedUrlTokens.text).let { highlighted ->
                        AnnotatedString.Builder(highlighted).apply {
                            renderedUrlTokens.links.forEach { link ->
                                addLink(
                                    androidx.compose.ui.text.LinkAnnotation.Url(link.url, styles = linkStyles),
                                    link.start,
                                    link.endExclusive,
                                )
                            }
                        }.toAnnotatedString()
                    }
                    CompositionLocalProvider(LocalUriHandler provides rememberSafeUriHandler()) {
                        SelectionContainer(Modifier.testTag("chat-selectable-${msg.id}")) {
                            val searchTarget = rememberSearchTextTarget()
                            Text(
                                visibleText,
                                modifier = searchTarget.modifier,
                                onTextLayout = searchTarget::onTextLayout,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 17.sp,
                                    lineHeight = 25.sp,
                                    letterSpacing = 0.sp,
                                ),
                            )
                        }
                    }
                }
              }
            }
            // Tail marker: breathing ring while sending, error "!" when it failed. Sits on the
            // tail corner over an 18dp disc of the page background so it never touches the text.
            if (revealSending || failed) {
                DeliveryTailMarker(failed = failed, modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp))
            }
            if (menuOpen) {
                MessageActionSheet(
                    actions = buildList {
                        add(MessageAction(Icons.Rounded.ContentCopy, localized(language, "复制", "Copy")) {
                            copyToClipboard(msg.text, clipboard, context, localized(language, "已复制", "Copied"))
                        })
                        if (!attachmentsLost && !unknown) {
                            add(MessageAction(Icons.Rounded.Edit, localized(language, "编辑并重新发送", "Edit & resend")) { onEditResend(msg.id) })
                        }
                        if (sending) {
                            add(MessageAction(Icons.Rounded.Undo, localized(language, "撤回", "Withdraw")) { onDiscardSend(msg.id) })
                        }
                        if ((failed || unknown) && sendDiagnostic != null) {
                            add(MessageAction(Icons.Rounded.ContentCopy, localized(language, "复制诊断信息", "Copy diagnostics")) {
                                copyToClipboard(sendDiagnostic, clipboard, context, localized(language, "诊断信息已复制", "Diagnostics copied"))
                            })
                        }
                        add(MessageAction(Icons.Rounded.SelectAll, localized(language, "查看原文 / 选择", "View source / Select")) { selectingText = true })
                    },
                    onDismiss = { menuOpen = false },
                )
            }
            if (selectingText) {
                TextSelectionDialog(text = msg.text, onDismiss = { selectingText = false })
            }
        }
        if (unknown) {
            Box(Modifier.widthIn(max = bubbleMaxWidth)) {
                UnknownDeliveryActions(msg.id, deliveryRecovery, onCheckDelivery, onRemoveUnknownNotice) { diagnostic ->
                    copyToClipboard(diagnostic, clipboard, context, localized(language, "诊断信息已复制", "Diagnostics copied"))
                }
            }
        }
        if (failed) {
            // Action copy in error colour, then the compact code (docs/ERROR_HANDLING.md
            // presentation rules) in the neutral colour so it reads as a footnote, not a shout.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(top = 4.dp, end = 4.dp)
                    .then(
                        if (retryable) {
                            Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                onRetrySend(msg.id)
                            }
                        } else Modifier,
                    ),
            ) {
                // The code is the identity the user reads back to us, so it never breaks: the
                // sentence is what gives way on a narrow screen at a large font scale.
                Text(
                    failedLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    failedCode,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                // Withdraw sits at the row's end because it is the one thing the failure state
                // cannot infer: tap on the bubble or this row retries; withdraw restores the
                // turn to the composer (HG-220), leaving the sentence's retry target intact.
                Text(
                    if (attachmentsLost) localized(language, "丢弃", "Discard") else localized(language, "撤回", "Withdraw"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(start = 12.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { onDiscardSend(msg.id) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            if (!attachmentsLost) {
                TextButton(onClick = { onEditResend(msg.id) }) {
                    Text(localized(language, "编辑并重新发送", "Edit & resend"))
                }
            }
        }
      }
    }
}

private const val SENDING_REVEAL_DELAY_MS = 250L

/**
 * Whether the sending ring breathes. Screenshot tests provide false: an infinite transition
 * never lets the compose clock go idle, so a golden image could never be captured.
 */
val LocalDeliveryMotionEnabled = androidx.compose.runtime.staticCompositionLocalOf { true }

/**
 * 18dp disc in the page background carrying a 12dp glyph: a stroke ring that breathes
 * (alpha 0.35↔1, 1200ms) while sending, or an error-coloured "!" circle when the send failed.
 */
@Composable
private fun DeliveryTailMarker(failed: Boolean, modifier: Modifier = Modifier) {
    val disc = MaterialTheme.colorScheme.background
    val ringColor = MaterialTheme.colorScheme.onSurfaceVariant
    val errorColor = MaterialTheme.colorScheme.error
    val alpha = if (failed || !LocalDeliveryMotionEnabled.current) 1f else {
        val transition = rememberInfiniteTransition(label = "sendingRing")
        val breathing by transition.animateFloat(
            initialValue = 0.35f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(600, easing = LinearOutSlowInEasing), RepeatMode.Reverse),
            label = "sendingRingAlpha",
        )
        breathing
    }
    androidx.compose.foundation.Canvas(modifier.size(18.dp)) {
        drawCircle(color = disc)
        val r = 5.dp.toPx()
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.7.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        if (failed) {
            drawCircle(color = errorColor, radius = r, style = stroke)
            val cx = center.x
            drawLine(errorColor, androidx.compose.ui.geometry.Offset(cx, center.y - r * 0.55f), androidx.compose.ui.geometry.Offset(cx, center.y + r * 0.1f), strokeWidth = 1.7.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawCircle(color = errorColor, radius = 0.9.dp.toPx(), center = androidx.compose.ui.geometry.Offset(cx, center.y + r * 0.5f))
        } else {
            drawCircle(color = ringColor.copy(alpha = alpha), radius = r, style = stroke)
        }
    }
}

@Composable
internal fun ChatFileList(
    files: List<ChatFile>,
    onOpen: (ChatFile) -> Unit,
    onShare: (ChatFile) -> Unit,
    modifier: Modifier = Modifier,
    // The artifacts sheet owns those two: it renders its own footer inside the card and the
    // playback hint is redundant there (the card plays and the download button is right below).
    showPlaybackHint: Boolean = true,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        files.forEach { file ->
            val metadata = LocalChatFileMetadata.current
            LaunchedEffect(file.remotePath, file.localPath, file.state, metadata) {
                if (file.state == FileTransferState.READY) metadata?.load(file)
            }
            val info = metadata?.info(file) ?: FileCardInfo(file.sizeBytes)
            val fileKind = com.hermes.client.ui.components.fileIconKind(file.name, file.mimeType)
            val downloads = LocalChatFileDownloads.current
            val task = downloads?.tasks?.firstOrNull { it.remotePath == file.remotePath }
            val complete = file.localPath != null || task?.status == com.hermes.client.data.downloads.ArtifactDownloadStatus.COMPLETE
            val busy = task?.status in setOf(com.hermes.client.data.downloads.ArtifactDownloadStatus.QUEUED,
                com.hermes.client.data.downloads.ArtifactDownloadStatus.RUNNING)
            val needsDownload = !complete && (info.sizeBytes ?: 0) > com.hermes.client.domain.ARTIFACT_DOWNLOAD_LIMIT_BYTES
            // The whole card opens the file (docs/DESIGN.md §5.4, HG-12). It used to be inert
            // everywhere except two small icon buttons, so tapping the obvious target — the file
            // name — did nothing at all. A file still uploading or failed stays UNCLICKABLE: a
            // ripple that leads nowhere is the same dead end in a friendlier costume.
            val video = isVideoAttachment(file)
            val shareable = file.state == FileTransferState.READY &&
                (file.remotePath != null || file.localPath != null) && !busy &&
                (complete || (!info.tooLarge && !needsDownload))
            val openable = if (video) file.state == FileTransferState.READY &&
                (file.remotePath != null || file.localPath != null) && (complete || !info.tooLarge) else shareable
            val openLabel = if (video) localized(LocalAppLanguage.current, "播放视频", "Play video")
                else localized(LocalAppLanguage.current, "打开文件", "Open file")
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (openable) {
                            Modifier.clickable(onClickLabel = openLabel) { onOpen(file) }
                        } else {
                            Modifier
                        }
                    ),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top) {
                        Box(Modifier.width(32.dp).height(48.dp), contentAlignment = Alignment.TopCenter) {
                            Icon(
                                com.hermes.client.ui.components.attachmentIcon(fileKind),
                                contentDescription = null, modifier = Modifier.padding(top = 4.dp).size(24.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                            val detail = listOfNotNull(
                                if (fileKind == com.hermes.client.ui.components.FileIconKind.WEB) "HTML"
                                else file.name.substringAfterLast('.', "").uppercase(java.util.Locale.ROOT).ifBlank { file.mimeType?.substringAfter('/') },
                                info.sizeBytes?.let(::artifactSizeLabel) ?: localized(LocalAppLanguage.current, "大小未知", "Size unknown"),
                            ).joinToString(" · ")
                            if (detail.isNotBlank()) {
                                Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        when (file.state) {
                            FileTransferState.UPLOADING -> com.hermes.client.ui.components.LoadingDots(size = 22.dp)
                            FileTransferState.FAILED -> Icon(com.hermes.client.ui.components.AlertTriangleIcon, contentDescription = localized(LocalAppLanguage.current, "文件不可用", "File unavailable"))
                            // Only 分享 keeps a button: 打开 is the whole card now, and one action
                            // does not get two entry points.
                            FileTransferState.READY -> {
                                if (file.remotePath != null || file.localPath != null) {
                                    IconButton(onClick = { onShare(file) }, enabled = shareable, modifier = Modifier.size(48.dp)) {
                                        Icon(com.hermes.client.ui.components.ShareStrokeIcon, localized(LocalAppLanguage.current, "分享文件", "Share file"), modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                    }
                    // Download controls never participate in the header's vertical alignment (HG-227).
                    val hasDownloadActions = downloads != null && file.state == FileTransferState.READY &&
                        file.remotePath != null && !complete &&
                        (busy || (!info.tooLarge && (info.independentDownloads || task != null || needsDownload)))
                    if (complete || info.tooLarge || (video && task == null) || (needsDownload && task == null) ||
                        (task != null && task.status != com.hermes.client.data.downloads.ArtifactDownloadStatus.CANCELLED) || hasDownloadActions) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (info.tooLarge && !complete) {
                                Text(
                                    artifactLimitMessage(info, LocalAppLanguage.current),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            if (complete) {
                                Text(localized(LocalAppLanguage.current, "已下载", "Downloaded"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (video && !info.tooLarge && task == null) {
                                val hint = when {
                                    info.limitKnown && !info.independentDownloads ->
                                        localized(LocalAppLanguage.current, "当前服务需先下载再播放", "This service downloads before playback")
                                    showPlaybackHint -> localized(LocalAppLanguage.current, "可在线播放，也可下载", "Play online or download")
                                    else -> null
                                }
                                hint?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else if (needsDownload && !info.tooLarge && task == null) {
                                Text(localized(LocalAppLanguage.current, "请先下载，再打开或分享", "Download before opening or sharing"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (task != null && !complete && task.status != com.hermes.client.data.downloads.ArtifactDownloadStatus.CANCELLED) {
                                val received = if (task.status == com.hermes.client.data.downloads.ArtifactDownloadStatus.RUNNING) task.progressBytes ?: task.downloaded else task.downloaded
                                val status = if (task.waitingForPlayback) localized(LocalAppLanguage.current, "为播放让路", "Waiting for playback") else when (task.status) {
                                    com.hermes.client.data.downloads.ArtifactDownloadStatus.PAUSED -> localized(LocalAppLanguage.current, "已暂停", "Paused")
                                    com.hermes.client.data.downloads.ArtifactDownloadStatus.WAITING -> localized(LocalAppLanguage.current, "等待重试", "Waiting to retry")
                                    com.hermes.client.data.downloads.ArtifactDownloadStatus.QUEUED -> localized(LocalAppLanguage.current, "等待下载", "Queued")
                                    com.hermes.client.data.downloads.ArtifactDownloadStatus.FAILED -> localized(LocalAppLanguage.current, "下载未完成", "Download incomplete")
                                    else -> localized(LocalAppLanguage.current, "正在下载", "Downloading")
                                }
                                val progressLabel = listOf(status, "${artifactSizeLabel(received)} / ${task.sizeBytes?.let(::artifactSizeLabel) ?: "—"}").joinToString(" · ")
                                Text(progressLabel,
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (task.status == com.hermes.client.data.downloads.ArtifactDownloadStatus.RUNNING) {
                                    androidx.compose.material3.LinearProgressIndicator(
                                        progress = { (received.toFloat() / (task.sizeBytes ?: 1).coerceAtLeast(1)).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                                }
                                task.errorCode?.let { value -> com.hermes.client.data.error.AppErrorCode.fromValue(value)?.let { code ->
                                    Text(com.hermes.client.data.error.AppError(code, false).localizedMessage(LocalAppLanguage.current),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                } }
                            }
                            if (downloads != null && file.state == FileTransferState.READY && file.remotePath != null && !complete) {
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (busy && task != null) {
                                        TextButton(onClick = { downloads.pause(task.id) }) { Text(localized(LocalAppLanguage.current, "暂停", "Pause")) }
                                        TextButton(onClick = { downloads.cancel(task.id) }) { Text(localized(LocalAppLanguage.current, "取消", "Cancel")) }
                                    } else if (!info.tooLarge && (info.independentDownloads || task != null || needsDownload)) {
                                        TextButton(onClick = { downloads.download(file) }) {
                                            Text(when (task?.status) {
                                                com.hermes.client.data.downloads.ArtifactDownloadStatus.PAUSED,
                                                com.hermes.client.data.downloads.ArtifactDownloadStatus.WAITING -> localized(LocalAppLanguage.current, "继续", "Resume")
                                                com.hermes.client.data.downloads.ArtifactDownloadStatus.FAILED ->
                                                    if (task.errorCode == "HR-FILE-011") localized(LocalAppLanguage.current, "重新下载", "Download again")
                                                    else if (task.downloaded > 0) localized(LocalAppLanguage.current, "继续", "Resume")
                                                    else localized(LocalAppLanguage.current, "重试", "Retry")
                                                else -> localized(LocalAppLanguage.current, "下载", "Download")
                                            })
                                        }
                                        if (task != null && task.status != com.hermes.client.data.downloads.ArtifactDownloadStatus.CANCELLED) TextButton(onClick = { downloads.cancel(task.id) }) {
                                            Text(localized(LocalAppLanguage.current, "取消", "Cancel"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    footer?.invoke(this)
                }
            }
        }
    }
}

@Composable
private fun BackgroundProcessesCard(processes: List<com.hermes.client.data.repository.BackgroundProcess>) {
    val language = LocalAppLanguage.current
    val running = processes.count { it.running }
    var expanded by remember(processes.map { it.id }) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running > 0) {
                    com.hermes.client.ui.components.LoadingDots(size = 17.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    if (running > 0) localized(language, "后台任务运行中 · $running", "$running background task(s) running")
                    else localized(language, "后台任务已结束", "Background tasks finished"),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
            processes.forEach { process ->
                Text(
                    process.command.ifBlank { localized(language, "后台进程", "Background process") },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (expanded && process.outputTail.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            process.outputTail.takeLast(4_000),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SubagentsCard(subagents: List<SubagentStatus>) {
    val language = LocalAppLanguage.current
    val active = subagents.count { it.active }
    var expanded by remember(subagents.map { it.id }) { mutableStateOf(false) }
    val title = if (active > 0) {
        localized(language, "${subagents.size} 个子代理 · $active 个运行中", "${subagents.size} subagents · $active running")
    } else {
        localized(language, "${subagents.size} 个子代理 · 已结束", "${subagents.size} subagents · finished")
    }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.testTag("subagent-status-card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active > 0) {
                    com.hermes.client.ui.components.LoadingDots(size = 17.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Icon(
                    if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
            val shown = if (expanded) subagents else subagents.take(3)
            shown.forEach { child ->
                val fallback = localized(language, "子代理", "Subagent")
                Text(
                    child.goal.ifBlank { fallback },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val phase = when (child.status) {
                    SubagentPhase.QUEUED -> localized(language, "等待中", "Queued")
                    SubagentPhase.RUNNING -> localized(language, "运行中", "Running")
                    SubagentPhase.COMPLETED -> localized(language, "已完成", "Completed")
                    SubagentPhase.FAILED -> localized(language, "失败", "Failed")
                    SubagentPhase.INTERRUPTED -> localized(language, "已中断", "Interrupted")
                }
                val failure = child.failure
                val activity = when {
                    failure != null -> "${failure.localizedSummary(language)} ${failure.code.compact}"
                    !child.active -> child.result
                    child.currentTool.isNotBlank() && child.progress.isNotBlank() ->
                        "${child.currentTool} · ${child.progress}"
                    child.currentTool.isNotBlank() -> child.currentTool
                    child.progress.isNotBlank() -> child.progress
                    child.lastTool.isNotBlank() -> localized(
                        language, "最近工具：${child.lastTool}", "Last tool: ${child.lastTool}",
                    )
                    else -> ""
                }
                Text(
                    listOf(phase, activity).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) 5 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!expanded && shown.size < subagents.size) {
                Text(
                    localized(language, "还有 ${subagents.size - shown.size} 个", "${subagents.size - shown.size} more"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AssistantTurn(
    msg: ChatMessage,
    canRegenerate: Boolean,
    showActions: Boolean,
    onRegenerate: () -> Unit,
    onRetryWithModel: () -> Unit,
    onOpenTableFullscreen: (String) -> Unit,
    isSpeaking: Boolean,
    onReadAloud: (String) -> Unit,
    onStopReading: () -> Unit,
    onOpenImage: (String, ChatImage) -> Unit,
    onFileOpen: (ChatFile) -> Unit,
    onFileShare: (ChatFile) -> Unit,
    smoothLiveResize: Boolean = false,
    landingAlpha: Float = 0f,
) {
    val language = LocalAppLanguage.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var selectingText by remember { mutableStateOf(false) }
    var feedback by remember(msg.id) { mutableStateOf(0) }
    val selectableProse = remember { movableContentOf { body: @Composable () -> Unit -> body() } }
    // The streaming tail arrives pre-throttled: ChatMessageList publishes whole-message snapshots
    // at STREAM_RENDER_INTERVAL_MS, so text, thinking, and tools reflow together at one cadence.
    val renderedText = msg.text
    // The read-aloud affordance is meaningless mid-stream; skipping the regex strip until the
    // turn settles avoids running it on every render snapshot.
    val speakable = if (msg.isStreaming) false else remember(msg.text) { speechText(msg.text).isNotBlank() }
    val accent = MaterialTheme.colorScheme.primary
    val hlShape = RoundedCornerShape(12.dp)
    Box {
        Column(
            Modifier
                .fillMaxWidth()
                // No conditional padding here: the border draws within existing bounds, so
                // toggling it causes no layout shift (a conditional .padding would). A search hit
                // draws nothing at all now (HG-46); only the turn-jump landing still outlines.
                .then(
                    if (landingAlpha > 0f) Modifier.clip(hlShape).border(1.5.dp, accent.copy(alpha = landingAlpha), hlShape)
                    else Modifier,
                )
                // No long-press here any more (HG-95): a long press on the prose starts a selection
                // in place, and the turn's actions live in its action row below.
                .padding(vertical = 2.dp),
        ) {
            if (msg.thinking.isNotBlank()) ThinkingCard(msg.id, msg.thinking, msg.thinkingParts)
            remember(msg.tools) { groupToolsForDisplay(msg.tools) }.forEach { group ->
                when (group) {
                    is ToolDisplayGroup.Single -> SemanticToolCard(group.tool, completed = !msg.isStreaming)
                    is ToolDisplayGroup.Timeline -> ToolTimelineCard(
                        group.tools,
                        completed = !msg.isStreaming,
                        stateKey = "${msg.id}:${group.tools.first().id}",
                        searchQuery = LocalChatSearch.current?.query,
                    )
                }
            }
            if (msg.images.isNotEmpty()) {
                ChatImageGrid(msg.images) { onOpenImage(msg.id, it) }
                if (renderedText.isNotBlank() || msg.files.isNotEmpty()) Spacer(Modifier.height(8.dp))
            }
            if (renderedText.isNotBlank()) {
              val proseBody: @Composable () -> Unit = {
                if (msg.isError) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val searchTarget = rememberSearchTextTarget()
                        Text(
                            searchHighlighted(renderedText),
                            onTextLayout = searchTarget::onTextLayout,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = searchTarget.modifier.padding(12.dp),
                        )
                    }
                } else {
                    // `::preview` directives become blocks of their own (InlinePreview.kt); search
                    // and output haptics index through the same function, so block numbers agree.
                    val blocks = remember(renderedText) { assistantDisplayBlocks(renderedText) }
                    // Which mark is "the one" is answered by ordinal, not by position: prefix sums
                    // of the marks per block let each block name its own marks in turn coordinates.
                    val searchQuery = LocalChatSearch.current?.query
                    val preparedRanges = LocalChatSearch.current?.markdownRanges.orEmpty()
                    val isCurrentHit = LocalTurnIsCurrentHit.current
                    val markPrefix = remember(blocks, searchQuery, preparedRanges, isCurrentHit) {
                        val terms = searchQuery?.let { searchHighlightTerms(it) }.orEmpty()
                        if (terms.isEmpty() || !isCurrentHit) IntArray(blocks.size) else {
                            val prefix = IntArray(blocks.size)
                            var running = 0
                            blocks.forEachIndexed { i, block ->
                                prefix[i] = running
                                if (block is AssistantDisplayBlock.Prose) {
                                    val content = withCjkEmphasisRepaired(block.content)
                                    running += (preparedRanges[content] ?: markdownSearchRangesFor(content, terms)).size
                                }
                            }
                            prefix
                        }
                    }
                    Column {
                        blocks.forEachIndexed { blockIndex, block ->
                            key(blockIndex) {
                                when (block) {
                                    is AssistantDisplayBlock.Prose -> AssistantMarkdownBlock(
                                        content = block.content,
                                        settled = !msg.isStreaming && !smoothLiveResize,
                                        anchorKey = "${msg.id}:markdown:$blockIndex",
                                        onOpenTableFullscreen = onOpenTableFullscreen,
                                        modifier = Modifier.testTag("chat-block-${msg.id}-$blockIndex"),
                                        searchRangeOffset = markPrefix.getOrElse(blockIndex) { 0 },
                                    )
                                    is AssistantDisplayBlock.Preview -> InlinePreviewBlock(
                                        directive = block.directive,
                                        anchorKey = "${msg.id}:preview:$blockIndex",
                                        streaming = msg.isStreaming,
                                    )
                                }
                            }
                        }
                    }
                }
              }
              // Selectable only once the turn has settled: mid-stream the text under a selection
              // keeps moving, so handles would jump or drop. The body is movable content so that
              // stepping into the SelectionContainer at message.complete moves the rendered
              // blocks instead of recreating them — a fresh Markdown() would re-parse and flash
              // an empty frame exactly when the turn lands.
              if (msg.isStreaming) {
                  selectableProse(proseBody)
              } else {
                  SelectionContainer(Modifier.testTag("chat-selectable-${msg.id}")) { selectableProse(proseBody) }
              }
            }
            // Attachments sit BELOW the prose (docs/DESIGN.md §5.4, decision 2026-09-05): an assistant
            // file is the artifact the prose just delivered, and a long report scrolls the card out of
            // view when it renders on top — users read to the end and conclude nothing was delivered.
            if (msg.files.isNotEmpty()) {
                if (renderedText.isNotBlank() || msg.images.isNotEmpty()) Spacer(Modifier.height(8.dp))
                ChatFileList(msg.files, onFileOpen, onFileShare, Modifier.testTag("chat-files-${msg.id}"))
            }
            // An error turn gets the row too, trimmed to 复制 + ⋯: with the long-press menu gone,
            // the row is the only way left to its 重新生成 / 换个模型重试 (HG-95).
            val showCompletedActions = showActions && !msg.isStreaming && msg.text.isNotBlank()
            if (!msg.isStreaming && !showCompletedActions && msg.timestamp != null &&
                (msg.images.isNotEmpty() || msg.files.isNotEmpty() || msg.tools.isNotEmpty() || msg.thinking.isNotBlank())) {
                MessageTime(msg.timestamp)
            }
            if (msg.isStreaming || showCompletedActions) Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("turn-footer-${msg.id}")) {
                if (msg.isStreaming) {
                    // Full status may be tall. Release that space when prose replaces it; only
                    // the compact indicator/action-row minimum remains.
                    RunningStatusLine(msg)
                } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().align(Alignment.BottomStart),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    msg.timestamp?.let {
                        MessageTime(it)
                        VerticalDivider(Modifier.padding(start = 12.dp, end = 4.dp).height(14.dp))
                    }
                    IconButton(
                        onClick = { copyToClipboard(msg.text, clipboard, context, localized(language, "已复制", "Copied")) },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, localized(language, "复制回复", "Copy response"), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!msg.isError) {
                    IconButton(
                        onClick = { feedback = if (feedback == 1) 0 else 1 },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ThumbUp,
                            localized(language, "有帮助", "Helpful"),
                            Modifier.size(20.dp),
                            tint = if (feedback == 1) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { feedback = if (feedback == -1) 0 else -1 },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ThumbDown,
                            localized(language, "需要改进", "Needs improvement"),
                            Modifier.size(20.dp),
                            tint = if (feedback == -1) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (speakable) {
                        IconButton(
                            onClick = { if (isSpeaking) onStopReading() else onReadAloud(msg.text) },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Rounded.VolumeUp, if (isSpeaking) localized(language, "停止朗读", "Stop reading") else localized(language, "朗读", "Read aloud"), Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (canRegenerate) {
                        IconButton(onClick = onRegenerate, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Rounded.Refresh, localized(language, "重新生成", "Regenerate"), Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    }
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.MoreHoriz, localized(language, "更多操作", "More actions"), Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                }
            }
        }
        if (menuOpen) {
            MessageActionSheet(
                actions = buildList {
                    add(MessageAction(Icons.Rounded.ContentCopy, localized(language, "复制", "Copy")) {
                        copyToClipboard(msg.text, clipboard, context, localized(language, "已复制", "Copied"))
                    })
                    if (canRegenerate) {
                        add(MessageAction(Icons.Rounded.Refresh, localized(language, "重新生成", "Regenerate")) { onRegenerate() })
                        add(MessageAction(Icons.Rounded.SwapHoriz, localized(language, "换个模型重试", "Retry with another model")) { onRetryWithModel() })
                    }
                    if (speakable && !msg.isError) {
                        add(
                            MessageAction(
                                Icons.Rounded.VolumeUp,
                                if (isSpeaking) localized(language, "停止朗读", "Stop reading") else localized(language, "朗读", "Read aloud"),
                            ) { if (isSpeaking) onStopReading() else onReadAloud(msg.text) },
                        )
                    }
                    // Last (HG-95): selecting now happens in place, so the fullscreen page is only
                    // for the Markdown source, or for a turn too long to drag a handle across.
                    add(MessageAction(Icons.Rounded.SelectAll, localized(language, "查看原文 / 选择", "View source / Select")) { selectingText = true })
                },
                onDismiss = { menuOpen = false },
            )
        }
        if (selectingText) {
            TextSelectionDialog(text = msg.text, onDismiss = { selectingText = false })
        }
    }
}

// A deliberately small alphabet. Punctuation that can start Markdown, a URL, an
// entity or a list, indentation and line breaks all go through the normal renderer.
internal fun literalChatLine(text: String): Boolean =
    text.isNotEmpty() && text.first() != ' ' && text.last() != ' ' &&
        text.all { it.isLetterOrDigit() || it in " ，。！？、；：（）“”‘’,?" }

private class LiteralPrefix {
    var last: String? = null
}

@Composable
private fun LiteralParagraph(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier) {
    Box(
        modifier.padding(top = MD_BLOCK).fillMaxWidth().wrapContentWidth().widthIn(max = READING_WIDTH)
            .fillMaxWidth().padding(vertical = 6.dp),
    ) {
        Text(text, style = style)
    }
}

/**
 * Assistant prose, rendered. Deliberately not private: the bot transcript is a second renderer
 * over the same history, and when it drew this text with a bare [Text] every table, bullet and
 * `**bold**` reached the reader as literal Markdown punctuation.
 */
@Composable
internal fun AssistantMarkdownBlock(
    content: String,
    anchorKey: String,
    onOpenTableFullscreen: (String) -> Unit,
    modifier: Modifier = Modifier,
    searchRangeOffset: Int = 0,
    settled: Boolean = false,
) {
    val viewport = LocalChatViewportController.current
    androidx.compose.runtime.DisposableEffect(viewport, anchorKey) {
        onDispose { viewport?.removeBlock(anchorKey) }
    }
    val body = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 18.sp,
        lineHeight = 30.sp,
        letterSpacing = 0.sp,
    )
    val history = LocalHistoryMarkdown.current
    val startedSettled = remember(history, anchorKey) { settled }
    val measured = modifier.onGloballyPositioned {
        viewport?.updateBlock(anchorKey, it.boundsInWindow(clipBounds = false))
        // Use the unclipped bottom: seeing the top of a long answer is not seeing new output.
        viewport?.updateOutputTail(anchorKey, it.localToWindow(androidx.compose.ui.geometry.Offset(0f, it.size.height.toFloat())).y)
    }
    val prefix = remember(history, anchorKey) { LiteralPrefix() }
    if (!startedSettled && LocalChatSearch.current == null && remember(content) { literalChatLine(content) }) {
        androidx.compose.runtime.SideEffect {
            prefix.last = content
            viewport?.updateOutputParsedContent(anchorKey, content)
        }
        LiteralParagraph(content, body, measured)
        return
    }
    val components = remember(onOpenTableFullscreen, anchorKey) {
        chatMarkdownComponents(onOpenTableFullscreen, anchorKey)
    }
    val linkStyles = hermesLinkStyles()
    // Chinese sentences keep their punctuation inside the emphasis and start the next word right
    // after it — exactly the shape CommonMark refuses to close — so `**关键问题：…？**有的话` reached
    // the reader as four literal asterisks. Repaired for display only; copy, share, export and
    // read-aloud all read the original message text. See CjkEmphasis.kt (HG-24).
    val renderable = remember(content) { withCjkEmphasisRepaired(content) }
    // HG-195: the default clears Success to Loading on every input update. A pending async
    // parse then removes the already visible block, collapsing its height and bouncing the
    // bottom-pinned transcript. Keep that presentation until the next Success is ready.
    // A live block must keep its existing parser when it settles (no blank completion frame).
    val markdownState = if (history != null && startedSettled && settled) {
        rememberHistoryBlock(history, HistoryBlock(anchorKey, renderable))
    } else {
        com.mikepenz.markdown.model.rememberMarkdownState(renderable, retainState = true)
    }
    val parsed by markdownState.state.collectAsState()
    // Read during composition, not only inside SideEffect: otherwise the metadata observer
    // misses parser-only updates even though HermesMarkdown itself displays the final text.
    val parsedContent = (parsed as? com.mikepenz.markdown.model.State.Success)?.content
    androidx.compose.runtime.SideEffect {
        viewport?.updateOutputParsedContent(anchorKey, parsedContent, parsedContent != null && parsedContent != renderable)
    }
    // The first formatted suffix creates a new parser. Keep the last painted
    // literal until its replacement is ready, including when search is opened.
    val lastLiteral = prefix.last
    if (parsedContent == null && lastLiteral != null) {
        LiteralParagraph(lastLiteral, body, measured)
        return
    }
    if (lastLiteral != null) androidx.compose.runtime.SideEffect { prefix.last = null }
    HermesMarkdown(
        surface = MarkdownSurface.CHAT,
        state = markdownState,
        searchRangeOffset = searchRangeOffset,
        modifier = measured,
        typography = markdownTypography(
            h1 = MaterialTheme.typography.headlineSmall.copy(lineHeight = 34.sp),
            h2 = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 32.sp),
            h3 = body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
            h4 = body.copy(lineHeight = 28.sp, fontWeight = FontWeight.Bold),
            h5 = body.copy(lineHeight = 28.sp, fontWeight = FontWeight.Bold),
            h6 = body.copy(lineHeight = 28.sp, fontWeight = FontWeight.Bold),
            text = body,
            paragraph = body,
            ordered = body,
            bullet = body,
            list = body,
            quote = body.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            textLink = linkStyles,
            table = hermesTableTextStyle(),
        ),
        components = components,
        padding = markdownPadding(
            block = MD_BLOCK,
            list = MD_LIST,
            listItemTop = MD_LIST_ITEM,
            listItemBottom = MD_LIST_ITEM,
            listIndent = MD_LIST_INDENT,
        ),
        dimens = markdownDimens(tableCellWidth = CHAT_TABLE_CELL_WIDTH, tableCellPadding = CHAT_TABLE_CELL_PADDING),
    )
}

// A busy Markdown frame can outlast the entire tween. Count at most one quarter of
// the transition per frame so the reader still sees intermediate positions.
internal fun liveFrameMillis(nanos: Long, scale: Float): Float =
    if (scale <= 0f) STREAM_SIZE_ANIMATION_MS.toFloat()
    else (nanos / 1_000_000f / scale).coerceIn(0f, STREAM_SIZE_ANIMATION_MS / 4f)

private class ReplySize {
    var shown by androidx.compose.runtime.mutableIntStateOf(-1)
    var target = -1
    var translate = false
    var animation: kotlinx.coroutines.Job? = null
}

@Composable
private fun liveReplySize(list: androidx.compose.foundation.lazy.LazyListState, live: LiveTurnHeight): Modifier {
    val pinned = remember(list) {
        androidx.compose.runtime.derivedStateOf {
            list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val size = remember { ReplySize() }
    return Modifier.clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val target = child.height
        if (target != size.target) {
            // Once both heights cover the viewport there is no visible preceding
            // turn to move. Measure the list once and move only this layer.
            val viewport = androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
                list.layoutInfo.viewportSize.height
            }
            size.translate = viewport > 0 && size.shown >= viewport && target > size.shown
            size.target = target
            if (size.shown < 0) {
                size.shown = target
            } else if (size.animation?.isActive != true) {
                size.animation = scope.launch {
                    var start = size.shown
                    var goal = size.target
                    var last = androidx.compose.runtime.withFrameNanos { it }
                    var elapsed = 0f
                    while (elapsed < STREAM_SIZE_ANIMATION_MS) {
                        val now = androidx.compose.runtime.withFrameNanos { it }
                        // Retarget the running clock: restarting on each delta could starve
                        // animation entirely when tokens arrive faster than layout.
                        if (goal != size.target) {
                            start = size.shown
                            goal = size.target
                            elapsed = 0f
                        }
                        val scale = coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor ?: 1f
                        elapsed += liveFrameMillis(now - last, scale)
                        last = now
                        val fraction = (elapsed / STREAM_SIZE_ANIMATION_MS).coerceAtMost(1f)
                        size.shown = start + ((goal - start) * fraction).toInt()
                    }
                }
            }
        }
        val translate = size.translate && pinned.value
        val height = if (translate) target else size.shown
        layout(child.width, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            val offset = if (translate) target - size.shown else 0
            live.revealOffset = offset
            child.placeRelativeWithLayer(0, offset)
        }
    }
}

private const val STREAM_RENDER_INTERVAL_MS = 64L
private const val STREAM_SIZE_ANIMATION_MS = 120
private const val INITIAL_PRESENTATION_CROSSFADE_MS = 120
private const val INITIAL_PRESENTATION_MAX_FRAMES = 30
private const val INITIAL_PRESENTATION_STABLE_FRAMES = 4
// Long enough for a large asynchronously parsed answer after a fold/unfold, still bounded so an
// exotic missing landmark cannot keep a frame loop alive indefinitely.
private const val VIEWPORT_RESTORE_MAX_FRAMES = 90
private const val VIEWPORT_EXACT_WIDTH_WAIT_FRAMES = 18
// A fresh destination animates in for ~190ms while its Markdown publishes measurements.
private const val VIEWPORT_RESTORE_STABLE_FRAMES = 12
private const val VIEWPORT_RESTORE_TOLERANCE_PX = 0.75f
private val TURN_SPACING = 22.dp

// Assistant body layout scale (DESIGN.md §5.4). Compose trims the half-leading above the first
// line and below the last line of every Text, so the 30sp body lineHeight buys air INSIDE a
// paragraph or list item and none at all BETWEEN two of them. Before this scale existed, two
// list items sat 11dp apart while two wrapped lines of ONE item sat 12.6dp apart — the item
// boundary was weaker than the line boundary, which is what made numbered answers read as a wall.
private val MD_BLOCK = 5.dp        // base block gap, before paragraph-specific padding
private val MD_LIST = 4.dp         // above/below a whole list; the item padding already
                                   // separates the group, so a big value here punches a hole
private val MD_LIST_ITEM = 5.dp    // each side of an item -> ~17dp between items
private val MD_LIST_INDENT = 20.dp // per nesting level (library default 8dp read as noise)
private val MD_RULE_GAP = 16.dp    // above/below a thematic break
private val MD_BLOCK_ELEMENT_GAP = 8.dp // code blocks and table cards against their neighbours
private val MD_QUOTE_GAP = 8.dp    // a quote is a block, not a paragraph continuation
// Headings: generous above (a heading opens a chapter), modest but unambiguous below. The old
// values gave h2 6dp above and NOTHING below, gluing every heading to its first paragraph.
private val MD_H1_TOP = 22.dp
private val MD_H2_TOP = 20.dp
private val MD_H3_TOP = 16.dp
private val MD_H4_TOP = 14.dp
private val MD_H_BOTTOM_LARGE = 8.dp
private val MD_H_BOTTOM_SMALL = 6.dp

private val MARKDOWN_LINK_TYPES = setOf(
    MarkdownElementTypes.INLINE_LINK,
    MarkdownElementTypes.AUTOLINK,
    MarkdownElementTypes.FULL_REFERENCE_LINK,
    MarkdownElementTypes.SHORT_REFERENCE_LINK,
    GFMTokenTypes.GFM_AUTOLINK,
)

/**
 * Whether this AST node is a link that should get the external-link glyph in front of it.
 *
 * A GFM autolink is only a link when it stands on its own in the prose. The parser also emits one
 * inside `[label](url)` — as the LINK_DESTINATION, and as the LINK_TEXT too when the label happens
 * to be a URL — and those are parts of the surrounding INLINE_LINK, not links in their own right.
 * Counting them would put two or three glyphs on a single link.
 */
internal fun shouldPrefixLinkIcon(node: ASTNode): Boolean {
    if (node.type !in MARKDOWN_LINK_TYPES) return false
    if (node.type != GFMTokenTypes.GFM_AUTOLINK) return true
    return node.parent?.type !in NESTED_AUTOLINK_PARENTS
}

internal enum class MarkdownLinkIconKind { EXTERNAL, GITHUB }

/** The GitHub mark identifies a verified GitHub destination, never text that merely resembles one. */
internal fun linkIconKind(node: ASTNode, content: String): MarkdownLinkIconKind? {
    if (!shouldPrefixLinkIcon(node)) return null
    val destination = when (node.type) {
        MarkdownElementTypes.INLINE_LINK -> node.children
            .firstOrNull { it.type == MarkdownElementTypes.LINK_DESTINATION }
            ?.let { content.substring(it.startOffset, it.endOffset) }
        MarkdownElementTypes.AUTOLINK, GFMTokenTypes.GFM_AUTOLINK ->
            content.substring(node.startOffset, node.endOffset)
        else -> null // Reference links need definition resolution; keep their existing glyph.
    }?.trim()?.removeSurrounding("<", ">")
    val uri = destination?.let { runCatching { java.net.URI(it) }.getOrNull() }
    val scheme = uri?.scheme?.lowercase(java.util.Locale.ROOT)
    return if (
        (scheme == "http" || scheme == "https") &&
        uri?.host?.equals("github.com", ignoreCase = true) == true
    ) MarkdownLinkIconKind.GITHUB else MarkdownLinkIconKind.EXTERNAL
}

/** Parents whose GFM_AUTOLINK child is a component of an enclosing link, not a link itself. */
private val NESTED_AUTOLINK_PARENTS = setOf(
    MarkdownElementTypes.LINK_TEXT,
    MarkdownElementTypes.LINK_DESTINATION,
    MarkdownElementTypes.LINK_LABEL,
)
// One marker column for both list types, so ordered and unordered share a text edge. Sized in sp,
// not dp: 28sp clears a two-digit "10." beside 17sp body — a list running past nine items keeps a
// straight left edge instead of stepping right at item 10 — and it has to keep clearing it when
// the reader turns the system font up.
private val MD_MARKER_WIDTH = 28.sp

private val messageClock = java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.US)

@Composable
private fun MessageTime(timestamp: Long) {
    val time = java.time.Instant.ofEpochMilli(timestamp).atZone(java.time.ZoneId.systemDefault())
    Text(time.format(messageClock), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun chatDay(timestamp: Long, language: com.hermes.client.ui.localization.AppLanguage): String {
    val zone = java.time.ZoneId.systemDefault()
    val date = java.time.Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    val prefix = when (date) {
        today -> localized(language, "今天 · ", "Today · ")
        today.minusDays(1) -> localized(language, "昨天 · ", "Yesterday · ")
        else -> ""
    }
    val year = prefix.isEmpty() && date.year != today.year
    val zh = if (year) "yyyy 年 M 月 d 日" else "M 月 d 日"
    val en = if (year) "MMM d yyyy" else "MMM d"
    return prefix + date.format(java.time.format.DateTimeFormatter.ofPattern(localized(language, zh, en), java.util.Locale.US))
}

/** "14:32" today, "昨天 14:32" yesterday, "8月30日 14:32" this year, full date otherwise. */
internal fun formatTimeSeparator(ts: Long, language: com.hermes.client.ui.localization.AppLanguage): String {
    val zone = java.time.ZoneId.systemDefault()
    val time = java.time.Instant.ofEpochMilli(ts).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val date = time.toLocalDate()
    val hm = "%02d:%02d".format(time.hour, time.minute)
    val zh = language == com.hermes.client.ui.localization.AppLanguage.ZH
    return when {
        date == today -> hm
        date == today.minusDays(1) -> if (zh) "昨天 $hm" else "Yesterday $hm"
        date.year == today.year ->
            if (zh) "${time.monthValue}月${time.dayOfMonth}日 $hm" else "${date.month.name.take(3)} ${time.dayOfMonth}, $hm"
        else ->
            if (zh) "${time.year}年${time.monthValue}月${time.dayOfMonth}日 $hm" else "${date.month.name.take(3)} ${time.dayOfMonth} ${time.year}, $hm"
    }
}

private fun copyToClipboard(
    text: String,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    context: android.content.Context,
    copiedMessage: String,
) {
    if (text.isNotBlank()) {
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
    }
}

private val READING_WIDTH = 612.dp

internal fun readingTableWidth(table: ASTNode): Dp {
    val header = table.children.firstOrNull { it.type == GFMElementTypes.HEADER }
    val count = header?.children?.count { it.type == GFMTokenTypes.CELL } ?: 0
    return maxOf(READING_WIDTH, CHAT_TABLE_CELL_WIDTH * count)
}

@Composable
private fun ReadingColumn(
    node: ASTNode,
    modifier: Modifier = Modifier,
    maxWidth: Dp = READING_WIDTH,
    content: @Composable () -> Unit,
) {
    val frame = if (node.parent?.type == MarkdownElementTypes.MARKDOWN_FILE) {
        Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = maxWidth).fillMaxWidth()
    } else Modifier
    Column(frame.then(modifier)) { content() }
}

// The streaming parser can give each paragraph its own root. Split the gap across
// both neighbours so a newly appended paragraph never needs to restyle its predecessor.
internal fun standaloneEmphasis(node: ASTNode): Boolean =
    node.parent?.type == MarkdownElementTypes.MARKDOWN_FILE &&
        node.children.singleOrNull()?.type == MarkdownElementTypes.STRONG

/**
 * Markdown component set that renders code blocks/fences with a copy button. The library's fence
 * renderer already extracts the clean code text and hands it to this block, so we just overlay a
 * copy affordance on the default code rendering.
 */
private fun chatMarkdownComponents(
    onOpenTableFullscreen: (String) -> Unit,
    anchorPrefix: String,
): MarkdownComponents =
    markdownComponents(
        paragraph = { m ->
            val spacing = when {
                m.node.parent?.type != MarkdownElementTypes.MARKDOWN_FILE -> Modifier
                standaloneEmphasis(m.node) -> Modifier.padding(top = 12.dp, bottom = 2.dp)
                else -> Modifier.padding(vertical = 6.dp)
            }
            ReadingColumn(m.node, spacing) {
                SearchableMarkdownText(m.content, m.node, m.typography.paragraph)
            }
        },
        text = { m -> SearchableMarkdownText(m.content, m.node, m.typography.text) },
        heading5 = { m -> ReadingColumn(m.node) { SearchableMarkdownHeader(m.content, m.node, m.typography.h5) } },
        heading6 = { m -> ReadingColumn(m.node) { SearchableMarkdownHeader(m.content, m.node, m.typography.h6) } },
        setextHeading1 = { m -> ReadingColumn(m.node) { SearchableMarkdownHeader(m.content, m.node, m.typography.h1, setext = true) } },
        setextHeading2 = { m -> ReadingColumn(m.node) { SearchableMarkdownHeader(m.content, m.node, m.typography.h2, setext = true) } },
        codeFence = { m ->
            ReadingColumn(m.node) {
                MarkdownCodeFence(m.content, m.node, style = m.typography.code) { code, language, style ->
                    CodeWithCopy(code, language, style)
                }
            }
        },
        codeBlock = { m ->
            ReadingColumn(m.node) {
                MarkdownCodeBlock(m.content, m.node, style = m.typography.code) { code, language, style ->
                    CodeWithCopy(code, language, style)
                }
            }
        },
        // Section headings get breathing room above so long answers read in visual chapters
        // (approved normal-content mockup): spacing carries the hierarchy, not decoration. The
        // space BELOW matters just as much — without it a heading reads as the paragraph's first
        // line rather than as its title.
        heading1 = { m ->
            ReadingColumn(m.node, Modifier.padding(top = MD_H1_TOP, bottom = MD_H_BOTTOM_LARGE)) {
                SearchableMarkdownHeader(m.content, m.node, m.typography.h1)
            }
        },
        heading2 = { m ->
            ReadingColumn(m.node, Modifier.padding(top = MD_H2_TOP, bottom = MD_H_BOTTOM_LARGE)) {
                SearchableMarkdownHeader(m.content, m.node, m.typography.h2)
            }
        },
        heading3 = { m ->
            ReadingColumn(m.node, Modifier.padding(top = MD_H3_TOP, bottom = MD_H_BOTTOM_SMALL)) {
                SearchableMarkdownHeader(m.content, m.node, m.typography.h3)
            }
        },
        heading4 = { m ->
            ReadingColumn(m.node, Modifier.padding(top = MD_H4_TOP, bottom = MD_H_BOTTOM_SMALL)) {
                SearchableMarkdownHeader(m.content, m.node, m.typography.h4)
            }
        },
        // A proportional marker column let "10." push its text further right than "9.", so the
        // left edge of a 10+ item list came out ragged. Reserve one fixed column instead.
        orderedList = { m ->
            // markerModifier is not a composable lambda, so resolve the scaled width out here.
            val markerWidth = with(LocalDensity.current) { MD_MARKER_WIDTH.toDp() }
            ReadingColumn(m.node) {
                com.mikepenz.markdown.compose.elements.MarkdownOrderedList(
                    content = m.content,
                    node = m.node,
                    depth = m.listDepth,
                    markerModifier = { Modifier.widthIn(min = markerWidth) },
                )
            }
        },
        // Same fixed column for bullets, so ordered and unordered lists share one text edge.
        // Rebuilt on MarkdownListItems rather than MarkdownBulletList because the latter hangs
        // padding(bottom = listItemBottom) on the marker itself: at listItemBottom = 5dp that
        // lifted every bullet off its own first baseline.
        unorderedList = { m ->
            val markerWidth = with(LocalDensity.current) { MD_MARKER_WIDTH.toDp() }
            ReadingColumn(m.node) {
                com.mikepenz.markdown.compose.elements.MarkdownListItems(
                    content = m.content,
                    node = m.node,
                    depth = m.listDepth,
                    markerModifier = { Modifier.widthIn(min = markerWidth) },
                ) { _, _, _ ->
                    MarkdownBullet(m.listDepth, m.typography.bullet)
                }
            }
        },
        // Passing a custom component set drops the M3 checkbox that m3 Markdown() injects by
        // default, which rendered GFM task lists as the literal text "[ ]" / "[x]".
        checkbox = { m ->
            com.mikepenz.markdown.m3.elements.MarkdownCheckBox(m.content, m.node, m.typography.text)
        },
        horizontalRule = {
            Column(Modifier.padding(vertical = MD_RULE_GAP)) {
                com.mikepenz.markdown.compose.elements.MarkdownDivider(Modifier.fillMaxWidth())
            }
        },
        // Without an outer margin a quote sat 10.7dp under its paragraph — closer than two
        // wrapped lines of that paragraph, so it read as a continuation rather than an aside.
        blockQuote = { m ->
            ReadingColumn(m.node, Modifier.padding(vertical = MD_QUOTE_GAP)) {
                com.mikepenz.markdown.compose.elements.MarkdownBlockQuote(m.content, m.node)
            }
        },
        // Tables render as a card with a header bar (label + copy-as-TSV + fullscreen), matching
        // the code-block header pattern. Copy produces tab-separated text that pastes into
        // Excel/Sheets as real cells; fullscreen opens a roomy dialog for wide tables.
        table = { m ->
            val raw = remember(m.content, m.node) {
                m.content.substring(m.node.startOffset, m.node.endOffset)
            }
            ReadingColumn(m.node, maxWidth = readingTableWidth(m.node)) {
                ChatTableCard(raw = raw, chartIdentity = "$anchorPrefix:table:${m.node.startOffset}", onOpenFullscreen = { onOpenTableFullscreen(raw) }) {
                    StyledMarkdownTable(
                        m.content,
                        m.node,
                        m.typography.table,
                        chat = true,
                        anchorPrefix = "$anchorPrefix:table:${m.node.startOffset}",
                    )
                }
            }
        },
    )

/**
 * List bullet drawn rather than typeset. A "\u2022" glyph sits at Latin x-height, which reads as
 * floating well above the optical centre of a CJK line, and the library additionally hangs
 * listItemBottom padding on the marker text. Drawing inside a box exactly one line tall centres
 * the mark on the item's first line at any font scale, and gives the three depths one geometry.
 */
@Composable
private fun MarkdownBullet(depth: Int, style: TextStyle) {
    val color = com.mikepenz.markdown.compose.LocalMarkdownColors.current.text
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(Modifier.height(lineHeight), contentAlignment = Alignment.Center) {
        when (depth % 3) {
            0 -> Canvas(Modifier.size(5.dp)) { drawCircle(color) }
            1 -> Canvas(Modifier.size(5.5.dp)) {
                drawCircle(color, radius = size.minDimension / 2f - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            }
            else -> Canvas(Modifier.size(4.5.dp)) { drawRect(color) }
        }
    }
}

/** The styled table body shared by the in-chat card and the fullscreen dialog. */
@Composable
private fun StyledMarkdownTable(
    content: String,
    node: org.intellij.markdown.ast.ASTNode,
    style: TextStyle,
    anchorPrefix: String? = null,
    chat: Boolean = false,
) {
    val labelLength = remember(content, node, chat) { if (chat) statusLabelLength(content, node) else null }
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    fun Modifier.tableGrid(cells: Int, first: Float?): Modifier = drawBehind {
        val stroke = 1.dp.toPx()
        drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), stroke)
        for (i in 1 until cells) {
            val fraction = first ?: (i.toFloat() / cells)
            val x = size.width * if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) {
                1f - fraction
            } else fraction
            drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), stroke)
        }
    }
    fun cellCount(rowNode: org.intellij.markdown.ast.ASTNode): Int =
        rowNode.children.count { it.type == org.intellij.markdown.flavours.gfm.GFMTokenTypes.CELL }.coerceAtLeast(1)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = if (constraints.hasBoundedWidth) maxWidth else 0.dp
        // Both the cell weights and the grid use this one boundary, including at large font scales.
        val first = labelLength?.let {
            val labelWidth = with(LocalDensity.current) { style.fontSize.toDp() * it }
            statusColumnFraction(available.value, labelWidth.value)
        }
        com.mikepenz.markdown.compose.elements.MarkdownTable(
            content,
            node,
            style = style,
            headerBlock = { c, header, tableWidth, s ->
                SemanticAnchorBox(
                    anchorKey = anchorPrefix?.let { "$it:header:${header.startOffset}" },
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                        .tableGrid(cellCount(header), first),
                ) {
                    if (chat) {
                        SearchableMarkdownTableRow(
                            c, header, available, tableWidth, s.copy(fontWeight = FontWeight.SemiBold),
                            header = true, first = first,
                        )
                    } else com.mikepenz.markdown.compose.elements.MarkdownTableHeader(
                        c,
                        header,
                        tableWidth,
                        s.copy(fontWeight = FontWeight.SemiBold),
                        // Library default is maxLines = 1 + ellipsis, which silently truncated
                        // real cell content on device. Wrap instead.
                        maxLines = Int.MAX_VALUE,
                    )
                }
            },
            rowBlock = { c, row, tableWidth, s ->
                SemanticAnchorBox(
                    anchorKey = anchorPrefix?.let { "$it:row:${row.startOffset}" },
                    modifier = Modifier.tableGrid(cellCount(row), first),
                ) {
                    if (chat) {
                        SearchableMarkdownTableRow(c, row, available, tableWidth, s, first = first)
                    } else com.mikepenz.markdown.compose.elements.MarkdownTableRow(
                        c,
                        row,
                        tableWidth,
                        s,
                        maxLines = Int.MAX_VALUE,
                    )
                }
            },
        )
    }
}

/** A zero-style semantic landmark; table rows give cross-width restores line-sized precision. */
@Composable
private fun SemanticAnchorBox(
    anchorKey: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val viewport = LocalChatViewportController.current
    if (anchorKey == null || viewport == null) {
        Box(modifier) { content() }
        return
    }
    androidx.compose.runtime.DisposableEffect(viewport, anchorKey) {
        onDispose { viewport.removeBlock(anchorKey) }
    }
    Box(modifier.onGloballyPositioned { viewport.updateBlock(anchorKey, it.boundsInWindow(clipBounds = false)) }) {
        content()
    }
}

/** Gallery/sample entry: renders a raw markdown table with the chat table styling. */
@Composable
internal fun StyledMarkdownTableSample(raw: String) {
    HermesMarkdown(
        surface = MarkdownSurface.CHAT,
        content = raw,
        modifier = Modifier.fillMaxWidth(),
        typography = markdownTypography(textLink = hermesLinkStyles(), table = hermesTableTextStyle()),
        components = markdownComponents(
            table = { m -> StyledMarkdownTable(m.content, m.node, m.typography.table, chat = true) },
        ),
        dimens = markdownDimens(tableCellWidth = CHAT_TABLE_CELL_WIDTH, tableCellPadding = CHAT_TABLE_CELL_PADDING),
    )
}

internal enum class TableExportAction { SAVE, SHARE }

/**
 * Renders [raw] as a FULL-WIDTH table on a zero-sized, non-clipping host: the content records
 * into a GraphicsLayer without ever drawing to screen, so exports contain every column even
 * when the on-screen card shows a scrollable slice. immediate parsing guarantees the table is
 * present on the first frame; two frame-waits let layout+draw complete before capture.
 */
@Composable
internal fun OffscreenTableExporter(raw: String, action: TableExportAction, onDone: () -> Unit) {
    val context = LocalContext.current
    val language = LocalAppLanguage.current
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val columns = remember(raw) { markdownTableColumnCount(raw) }
    val tableWidth = (columns.coerceAtLeast(1) * 170 + 24).dp
    val mdState = com.mikepenz.markdown.model.rememberMarkdownState(raw, immediate = true)
    Box(
        Modifier
            .size(0.dp)
            .wrapContentSize(align = Alignment.TopStart, unbounded = true),
    ) {
        Column(
            Modifier
                .width(tableWidth)
                .background(MaterialTheme.colorScheme.background)
                // record only — no drawLayer, so nothing appears on screen.
                .drawWithContent { layer.record { this@drawWithContent.drawContent() } },
        ) {
            HermesMarkdown(
                // EXPORT: renders from cache and never starts a download (DESIGN.md §5.13), and
                // leaves the search highlight out of a saved image.
                surface = MarkdownSurface.EXPORT,
                state = mdState,
                modifier = Modifier.fillMaxWidth(),
                typography = markdownTypography(
                    textLink = hermesLinkStyles(),
                    table = hermesTableTextStyle(exportScale = true),
                ),
                components = markdownComponents(
                    table = { m -> StyledMarkdownTable(m.content, m.node, m.typography.table) },
                ),
                dimens = markdownDimens(tableCellWidth = 170.dp, tableCellPadding = EXPORT_TABLE_CELL_PADDING),
            )
        }
    }
    LaunchedEffect(raw, action) {
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        runCatching {
            val bmp = layer.toImageBitmap().asAndroidBitmap()
            when (action) {
                TableExportAction.SAVE -> {
                    val uri = TableExport.saveToGallery(context, bmp)
                    Toast.makeText(
                        context,
                        if (uri != null) localized(language, "已保存到相册", "Saved to gallery")
                        else localized(language, "保存失败", "Couldn't save"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                TableExportAction.SHARE ->
                    TableExport.share(context, bmp, localized(language, "分享表格图片", "Share table image"))
            }
        }.onFailure {
            Toast.makeText(context, localized(language, "导出失败", "Export failed"), Toast.LENGTH_SHORT).show()
        }
        onDone()
    }
}

@Composable
internal fun ChatTableCard(
    raw: String,
    onOpenFullscreen: () -> Unit,
    chartIdentity: String = "",
    content: @Composable () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val language = LocalAppLanguage.current
    val chart = rememberTableChart(raw, chartIdentity)
    val chartScope = LocalTableChartScope.current
    var exportAction by remember { mutableStateOf<TableExportAction?>(null) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.padding(vertical = MD_BLOCK_ELEMENT_GAP),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DisableSelection { Text(localized(language, "表格", "Table"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)) }
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(markdownTableToTsv(raw)))
                        Toast.makeText(context, localized(language, "表格已复制，可直接粘贴为单元格", "Table copied as cells"), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = localized(language, "复制表格", "Copy table"),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { if (exportAction == null) exportAction = TableExportAction.SAVE },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = localized(language, "保存为图片", "Save as image"),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { if (exportAction == null) exportAction = TableExportAction.SHARE },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = localized(language, "分享表格图片", "Share table image"),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { chart?.let { it.releaseRendererFocus?.invoke(); chartScope?.active?.invoke(it.key, chartIdentity) }; onOpenFullscreen() }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.OpenInFull,
                        contentDescription = localized(language, "展开", "Expand"),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content()
        }
    }
    exportAction?.let { action ->
        OffscreenTableExporter(raw, action) { exportAction = null }
    }
}

/** Roomy fullscreen view for wide tables: full width, larger cells, both-axis scrolling. */
private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun TableFullscreenDialog(raw: String, chart: TableChartController? = null, onDismiss: () -> Unit) {
    val language = LocalAppLanguage.current
    val activity = LocalContext.current.findActivity()
    var exportAction by remember { mutableStateOf<TableExportAction?>(null) }
    var ownsOrientation by androidx.compose.runtime.saveable.rememberSaveable(raw) { mutableStateOf(false) }
    val isLandscape =
        LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    // Orientation is reset ONLY on the explicit close paths (button / back-dismiss). The previous
    // composition-teardown hook also fired during the rotation-triggered Activity recreation and
    // yanked a freshly forced landscape straight back to portrait when auto-rotate was off.
    fun close() {
        chart?.releaseRendererFocus?.invoke()
        // Opening/closing an overlay must not renegotiate the Activity configuration. Some
        // foldables recreate or remeasure the chat even when UNSPECIFIED is assigned twice. Hand
        // orientation back only when this viewer's rotate button actually took ownership.
        if (ownsOrientation) {
            activity?.requestedOrientation =
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ownsOrientation = false
        }
        onDismiss()
    }
    Dialog(
        onDismissRequest = { close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Immersive while viewing: the DIALOG owns its own window (hiding bars on the Activity
        // window does nothing while the dialog holds focus). Swipe from an edge brings them
        // back transiently; closing the dialog restores them automatically with the window.
        val dialogView = androidx.compose.ui.platform.LocalView.current
        LaunchedEffect(Unit) {
            val window = (dialogView.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                ?: return@LaunchedEffect
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, dialogView)
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    // Edge-to-edge window: keep interactive chrome clear of cutouts/bars while the
                    // background paints the full screen.
                    .windowInsetsPadding(
                        androidx.compose.foundation.layout.WindowInsets.displayCutout,
                    ),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { close() }) { Text(localized(language, "关闭", "Close")) }
                    Text(
                        localized(language, "表格", "Table"),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    IconButton(
                        onClick = { if (exportAction == null) exportAction = TableExportAction.SAVE },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = localized(language, "保存为图片", "Save as image"),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { if (exportAction == null) exportAction = TableExportAction.SHARE },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = localized(language, "分享表格图片", "Share table image"),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Manual rotate for users with auto-rotate locked; sensor rotation also works
                    // because the open state survives the recreation (rememberSaveable above).
                    IconButton(
                        onClick = {
                            if (ownsOrientation && isLandscape) {
                                activity?.requestedOrientation =
                                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                ownsOrientation = false
                            } else if (!isLandscape) {
                                ownsOrientation = true
                                activity?.requestedOrientation =
                                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ScreenRotation,
                            contentDescription = localized(language, "旋转屏幕", "Rotate screen"),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (chart != null) {
                    TableChartToggle(chart, Modifier.padding(horizontal = 12.dp))
                    TableChartNotice(chart)
                }
                // Only fullscreen loads the renderer. Keep a hidden instance for source-table
                // switching/initial recognition; the chat card never mounts a WebView.
                if (chart != null && chart.failure?.code != com.hermes.client.data.error.AppErrorCode.CHART_RENDER_FAILED) {
                    OfflineTableChart(chart, if (chart.view == "chart") Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(1.dp))
                }
                if (chart?.view != "chart") {
                val columns = remember(raw) { markdownTableColumnCount(raw) }
                val exportCellWidth = maxOf(170, (LocalConfiguration.current.screenWidthDp - 24) / columns.coerceAtLeast(1))
                val tableWidth = (columns.coerceAtLeast(1) * exportCellWidth + 24).dp
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                ) {
                    // immediate = true parses synchronously: the async default parsed off the
                    // first frame and nothing recomposed this subtree afterwards, leaving the
                    // dialog blank until ANY interaction forced a recomposition.
                    val mdState = com.mikepenz.markdown.model.rememberMarkdownState(raw, immediate = true)
                    Box(Modifier.horizontalScroll(rememberScrollState())) {
                    Column(
                        Modifier
                            .width(tableWidth)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        HermesMarkdown(
                            surface = MarkdownSurface.FULLSCREEN,
                            state = mdState,
                            modifier = Modifier.fillMaxWidth(),
                            typography = markdownTypography(
                                textLink = hermesLinkStyles(),
                                table = hermesTableTextStyle(exportScale = true),
                            ),
                            components = markdownComponents(
                                table = { m -> StyledMarkdownTable(m.content, m.node, m.typography.table) },
                            ),
                            dimens = markdownDimens(
                                tableCellWidth = exportCellWidth.dp,
                                tableCellPadding = EXPORT_TABLE_CELL_PADDING,
                            ),
                        )
                    }
                    }
                    Spacer(Modifier.height(24.dp))
                }
                }
                exportAction?.let { action ->
                    OffscreenTableExporter(raw, action) { exportAction = null }
                }
            }
        }
    }
}

@Composable
internal fun CodeWithCopy(code: String, language: String?, style: TextStyle) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val appLanguage = LocalAppLanguage.current
    // Unified diffs get semantic red/green rows instead of a flat code block.
    if (remember(code, language) { looksLikeDiff(code, language) }) {
        DiffBlock(code)
        return
    }
    // Header-bar form (approved phase-3 mockup): language label + copy affordance live in a
    // slim tinted bar above the code, so the copy button no longer floats over code text and
    // the language is visible at a glance.
    Column(
        Modifier
            .padding(vertical = MD_BLOCK_ELEMENT_GAP)
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        // The header is chrome, not prose: a drag across the turn must not pick up "kotlin".
        DisableSelection {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                language?.takeIf { it.isNotBlank() }?.lowercase() ?: "code",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(code))
                    Toast.makeText(context, localized(appLanguage, "代码已复制", "Code copied"), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    Icons.Rounded.ContentCopy,
                    contentDescription = localized(appLanguage, "复制代码", "Copy code"),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        }
        Text(
            text = code,
            style = style,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        )
    }
}

/**
 * Full-screen plain-text view, reached as 「查看原文 / 选择」 at the end of a message's action menu.
 * Selecting a passage happens in place in the transcript since HG-95; this page stays for what the
 * transcript cannot give: the Markdown source verbatim, and one scrollable text for a turn too long
 * to drag a selection handle across.
 *
 * It opens on the prose ([readableText]) rather than the markdown source, because the usual reason
 * to come here is to quote a sentence somewhere else and `**bold**` is not what the reader saw.
 * The source is one tap away for the times you do want it verbatim.
 */
@Composable
private fun TextSelectionDialog(text: String, onDismiss: () -> Unit) {
    val language = LocalAppLanguage.current
    // Saveable: a rotation mid-selection must not silently swap what you were reading.
    var showSource by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val prose = remember(text) { readableText(text) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = localized(language, "关闭", "Close"),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        localized(language, "查看原文 / 选择", "View source / Select"),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showSource = !showSource }) {
                        Text(
                            if (showSource) localized(language, "显示正文", "Show text")
                            else localized(language, "显示原文", "Show source"),
                        )
                    }
                }
                SelectionContainer(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                ) {
                    Text(
                        if (showSource) text else prose,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 26.sp),
                        modifier = Modifier.padding(bottom = 24.dp),
                    )
                }
            }
        }
    }
}

/** Three pulsing dots while the agent composes its first token — replaces the literal "…". */
/** One row of the message action sheet: icon + label, closing the sheet after the action. */
private data class MessageAction(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
)

// Message actions surface as a bottom sheet instead of a DropdownMenu: the menu anchors to the
// full-width message composable, so it used to pop far from the finger. A sheet always arrives
// from the bottom, near the thumb, with roomy icon+label rows.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActionSheet(actions: List<MessageAction>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = com.hermes.client.ui.components.hermesSheetState()) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            actions.forEach { action ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { action.onClick(); onDismiss() }
                        .padding(horizontal = 24.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        action.icon,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        action.label,
                        modifier = Modifier.padding(start = 16.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }
}

/**
 * Whether the transcript needs a session-level running indicator: the run is active but no
 * assistant bubble carries the streaming state. Happens when the Relay observes `run.started`
 * before `message.start` arrives, or when a history reconcile swapped the in-flight row out
 * (HG-8, 2026-09-05). Pure so the rule is unit-testable.
 */
internal fun showsSessionRunIndicator(isGenerating: Boolean, messages: List<ChatMessage>): Boolean =
    isGenerating && messages.none { it.role == Role.ASSISTANT && it.isStreaming }

/**
 * A content-less streaming record for [RunningStatusLine]. [runStartedAt] gives the line something
 * true to count from while its initial label explains what the dots mean.
 *
 * It used to carry no timestamp either, which is what made a long silent wait indistinguishable
 * from a message that never left: HG-56 sat here for four and a half minutes before the first
 * token, showing one mark and a stop button, and the user reasonably concluded the send had failed
 * and sent it again.
 */
internal fun sessionRunPlaceholder(sessionId: String, runStartedAt: Long? = null) = ChatMessage(
    id = "run-indicator-$sessionId",
    role = Role.ASSISTANT,
    text = "",
    isStreaming = true,
    timestamp = runStartedAt,
)

/**
 * The one thing on screen that says "your Mac is working". It stays put from the moment the turn
 * starts to the first token to the tool that follows: only the text beside it changes, so nothing
 * jumps (docs/DESIGN.md §5.6).
 */
@Composable
internal fun RunningStatusLine(msg: ChatMessage) {
    val language = LocalAppLanguage.current
    val prose = msg.text.trim()
    val placeholder = localized(language, "工具数据接收中…", "Receiving tool data…")
    val showText = prose.isEmpty() || prose == placeholder || prose == "*$placeholder*"
    val hasOutput = msg.text.isNotBlank() || msg.tools.isNotEmpty() || msg.thinking.isNotBlank()
    val status = runningStatusFor(if (showText) msg.copy(text = "") else msg)
    // Live elapsed time, anchored on the turn's real timestamp (not a local counter), so a
    // process restart or reconnect still shows the true duration of the run.
    var nowTick by remember(msg.id) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(msg.id) {
        while (isActive) {
            nowTick = System.currentTimeMillis()
            delay(1000)
        }
    }
    val elapsedSuffix = msg.timestamp?.let { start ->
        " · " + formatElapsedTime(nowTick - start, zh = language == com.hermes.client.ui.localization.AppLanguage.ZH)
    }.orEmpty()
    val waitLabel = if (hasOutput) null else runWaitElapsedLabel(
        msg.timestamp, nowTick, zh = language == com.hermes.client.ui.localization.AppLanguage.ZH,
    )
    val label = if (!hasOutput) waitLabel ?: localized(language, "正在准备…", "Preparing…") else when (status) {
        is RunningStatus.Tool -> localized(language, "正在运行 ", "Running ") + status.label + "…" + elapsedSuffix
        is RunningStatus.Thinking -> status.preview + elapsedSuffix
        RunningStatus.Generating -> localized(language, "生成中…", "Generating…") + elapsedSuffix
    }
    var details by androidx.compose.runtime.saveable.rememberSaveable(msg.id) { mutableStateOf<String?>(null) }
    Row(
        Modifier.padding(top = 8.dp).fillMaxWidth().then(
            if (showText) Modifier.clickable(onClickLabel = localized(language, "查看完整状态", "View full status")) { details = label }
            else Modifier,
        ),
        verticalAlignment = Alignment.Top,
    ) {
        com.hermes.client.ui.components.LoadingDots(
            size = 14.dp,
            modifier = Modifier.padding(end = 8.dp, top = 2.dp).graphicsLayer { },
            contentDescription = localized(language, "正在生成", "Generating"),
        )
        if (showText) Text(
            label,
            style = when (status) {
                is RunningStatus.Tool -> MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                is RunningStatus.Thinking -> MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic)
                else -> MaterialTheme.typography.bodySmall
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag("running-status-text"),
        )
    }
    details?.let { snapshot ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { details = null },
            title = { Text(localized(language, "运行状态", "Run status")) },
            text = { SelectionContainer(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) { Text(snapshot, modifier = Modifier.testTag("running-status-details")) } },
            confirmButton = { TextButton(onClick = { details = null }) { Text(localized(language, "关闭", "Close")) } },
        )
    }
}

/**
 * One quiet line standing in for something folded away — reasoning, a finished tool timeline
 * (docs/DESIGN.md §5.4, HG-15). Deliberately NOT a chip and NOT a bordered card: these controls
 * are rarely opened and sit above the answer, so card weight there reads as noise. 0.1.94 folded
 * the content but kept the container, which is why the complaint survived that fix.
 */
@Composable
internal fun QuietFoldSummary(
    label: String,
    expanded: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickableNoIndication(onClick = onClick)
            .padding(vertical = 5.dp)
            .semantics { this.contentDescription = contentDescription },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.weight(1f))
        Icon(
            if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(12.dp),
        )
    }
}

@Composable
internal fun ThinkingCard(messageId: String, text: String, parts: List<com.hermes.client.domain.HistoryThinkingPart> = emptyList()) {
    val language = LocalAppLanguage.current
    // rememberSaveable keyed by the message id: plain remember lost the expanded state whenever
    // the item scrolled out of the Lazy viewport and was recycled.
    // Keep the nullable saved-state shape from the previous release; its automatic choice now folds.
    var userExpanded by androidx.compose.runtime.saveable.rememberSaveable(messageId) { mutableStateOf<Boolean?>(null) }
    val expanded = userExpanded == true
    val loader = LocalHistoryFullRowLoader.current
    var fullText by remember(messageId, parts) { mutableStateOf<String?>(null) }
    var loading by remember(messageId, parts) { mutableStateOf(false) }
    var failure by remember(messageId, parts) { mutableStateOf<com.hermes.client.data.error.AppError?>(null) }
    var retry by remember(messageId, parts) { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(expanded, parts, retry, loader) {
        if (!expanded || fullText != null || parts.none { it.source != null }) return@LaunchedEffect
        loading = true
        failure = null
        try {
            val resolved = mutableListOf<String>()
            for (part in parts) {
                val source = part.source
                resolved += if (source == null) part.text else {
                    val row = loader?.invoke(source)?.takeIf { it.id == source.rowId }
                        ?: error("history row missing")
                    row.reasoningContent ?: row.reasoning ?: part.text
                }
            }
            fullText = resolved.joinToString("\n\n")
        } catch (cause: Exception) {
            failure = com.hermes.client.data.error.AppError(
                com.hermes.client.data.error.AppErrorCode.HISTORY_PREVIEW_FAILED,
                retryable = true, technicalCause = cause.javaClass.simpleName, stage = "history_full_reasoning",
            )
        } finally {
            loading = false
        }
    }
    val shown = fullText ?: text
    // Live and historical reasoning both start folded; only a reader action changes it.
    QuietFoldSummary(
        label = if (expanded) localized(language, "收起思考过程", "Hide reasoning")
        else localized(language, "查看思考过程", "View reasoning"),
        expanded = expanded,
        contentDescription = localized(language, "思考过程", "Reasoning"),
        onClick = { userExpanded = !expanded },
    )
    if (expanded) {
        SelectionContainer {
            // Not search-marked: reasoning is out of the search scope (HG-45), and marking text
            // the counter does not count is a worse mismatch than not marking it.
            Text(
                shown,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )
        }
        if (loading) Text(localized(language, "正在读取全文…", "Loading full content…"))
        failure?.let { error -> androidx.compose.material3.TextButton(onClick = { retry++ }) {
            Text(error.localizedMessage(language))
        } }
    }
}
