package com.hermes.client.ui.chat

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.hermes.client.ui.workspace.rememberConversationState
import com.hermes.client.ui.workspace.rememberConversationValue
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.launch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.data.network.ConnectionState
import com.hermes.client.ui.components.connectionBannerModel
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.localized
import com.hermes.client.ui.localization.localizedMessage

/**
 * HG-144: last-resort cap on the "Finishing recognition…" wait. Well above the session's own
 * bounds (endpoint 10s + handshake 10s + init 10s + final 8s are failure paths, not a normal
 * run — a healthy finish lands in ~1-2s), so it only ever fires when the callbacks were lost,
 * which is exactly the hang this backstop exists for.
 */
internal const val VOICE_WAITING_BACKSTOP_MS = 20_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    sessionId: String,
    sessionDeviceId: String? = null,
    sessionProfile: String? = null,
    initialTitle: String? = null,
    isNewSession: Boolean = false,
    /** Search text handed over from the search screen; consumed once per chat entry. */
    initialQuery: String? = null,
    vm: ChatViewModel = hiltViewModel(),
    onMenu: () -> Unit = {},
    /** Escape hatch from a zero-hit in-chat search to the global search, carrying the query. */
    onSearchAll: ((String) -> Unit)? = null,
    /**
     * The top bar's ＋. This one STACKS on the current chat (HG-39) — it is the only chat entry
     * point that does, see HermesNav.openStackedChat.
     */
    onNewChat: (ChatLaunch) -> Unit = {},
    /**
     * Upstream replaced this conversation with a fresh id. This one must REPLACE the entry, not
     * stack: it is the same conversation under a new name, and stacking would leave the dead id
     * one back-press away — and pile up another layer every time it happens.
     */
    onSessionRecreated: (String) -> Unit = { id -> onNewChat(ChatLaunch.new(id, sessionProfile, sessionDeviceId)) },
    /** Prompt library, reached from the composer's 常用提示 sheet — Settings no longer lists it. */
    onManagePrompts: () -> Unit = {},
    /**
     * HG-40: open the conversation something was just delivered into. Canonical, not stacked —
     * after handing content to another conversation the next move is to work in it, not to come
     * straight back here (docs/SESSION_EXCHANGE_REQUIREMENTS.md §6.5).
     */
    onOpenDelivered: (ChatLaunch) -> Unit = {},
    onUnauthorized: () -> Unit = {},
    localDraft: Boolean = false,
    draftCwd: String? = null,
    draftBusy: Boolean = false,
    onDraftSend: ((FirstTurn) -> Unit)? = null,
    draftRoleSwitch: (@Composable () -> Unit)? = null,
    greetingHourOfDay: Int = java.time.LocalTime.now().hour,
    onUserBack: () -> Unit = onMenu,
) {
    val language = LocalAppLanguage.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var resolvedOwner by remember(sessionId, sessionDeviceId, sessionProfile) { mutableStateOf(sessionProfile) }
    val ownerProfile = resolvedOwner
    if (ownerProfile == null) {
        LaunchedEffect(sessionId, sessionDeviceId) {
            resolvedOwner = try {
                vm.resolveLegacyOwner(sessionId, sessionDeviceId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (resolvedOwner == null) {
                val error = com.hermes.client.data.error.AppError(com.hermes.client.data.error.AppErrorCode.SESSION_PROFILE_UNCONFIRMED, false)
                android.widget.Toast.makeText(context, error.localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
                onMenu()
            }
        }
        return
    }
    if (com.hermes.client.ui.components.LocalDeviceProfileHidden.current(sessionDeviceId, ownerProfile)) {
        LaunchedEffect(sessionId, ownerProfile) { onMenu() }
        return
    }
    androidx.compose.runtime.DisposableEffect(sessionId) {
        val safeSession = sessionId.hashCode()
        com.hermes.client.data.diagnostics.CrashReporter.breadcrumb("chat", "mount chat#$safeSession")
        onDispose {
            com.hermes.client.data.diagnostics.CrashReporter.breadcrumb("chat", "dispose chat#$safeSession")
        }
    }
    LaunchedEffect(sessionId, sessionDeviceId, ownerProfile, initialTitle, isNewSession) {
        if (localDraft) vm.openLocalDraft(sessionId, ownerProfile, draftCwd, sessionDeviceId) else vm.open(
            sessionId,
            ownerProfile,
            initialTitle,
            isNewSession,
            language,
            requestedDeviceId = sessionDeviceId,
        )
        vm.setScreenVisible(sessionId, true)
    }
    androidx.compose.runtime.DisposableEffect(vm, sessionId) {
        onDispose { vm.setScreenVisible(sessionId, false) }
    }
    LaunchedEffect(language) { vm.setAppLanguage(language) }
    // A local draft has no model output and does not need another settings VM in its dialog.
    val outputHaptics = if (localDraft) com.hermes.client.ui.settings.OutputHapticsSettingsState() else {
        val settingsVm: com.hermes.client.ui.settings.SettingsViewModel = hiltViewModel()
        val outputSettings by settingsVm.outputHaptics.state.collectAsStateWithLifecycle()
        outputSettings
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var outputHapticsStopped by rememberSaveable(sessionId) { mutableStateOf(false) }
    // A stopped visual tail stays silent after its network terminal event.
    LaunchedEffect(state.isGenerating) { if (state.isGenerating) outputHapticsStopped = false }
    val stopGeneration = { outputHapticsStopped = true; vm.stop() }

    val connState by vm.connectionState.collectAsStateWithLifecycle()
    val sessionAccessState by vm.sessionAccessState.collectAsStateWithLifecycle()
    // Null while the connection is fine, and also during a short outage the user should never
    // learn about (see connectionBanner). connState itself stays raw for send-enablement.
    val bannerState by vm.connectionBanner.collectAsStateWithLifecycle()
    var connectionWasInterrupted by remember(sessionId) { mutableStateOf(false) }
    var recoveryNotice by remember(sessionId) { mutableStateOf<String?>(null) }
    LaunchedEffect(bannerState, sessionId) {
        // "Connection restored" is only news to someone who was told it broke. Keying this off the
        // banner rather than the raw state means a blip announces neither the loss nor the repair.
        if (bannerState == null) {
            if (connectionWasInterrupted) {
                recoveryNotice = localized(
                    language,
                    "连接已恢复，正在同步会话…",
                    "Connection restored. Synchronizing the conversation…",
                )
                connectionWasInterrupted = false
                kotlinx.coroutines.delay(3_000L)
                recoveryNotice = null
            }
        } else {
            connectionWasInterrupted = true
            recoveryNotice = null
        }
    }
    val unauthorized by vm.unauthorized.collectAsStateWithLifecycle()
    val recreatedSessionId by vm.recreatedSessionId.collectAsStateWithLifecycle()
    val sessionTitle by vm.sessionTitle.collectAsStateWithLifecycle()
    val workspace by vm.workspace.collectAsStateWithLifecycle()
    val workspaceProjects by vm.workspaceProjects.collectAsStateWithLifecycle()
    var projectSheetOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    val loadedModel by vm.currentModel.collectAsStateWithLifecycle()
    val currentModel = if (isNewSession || localDraft)
        vm.initialModel(sessionId, ownerProfile, sessionDeviceId, localDraft, loadedModel) else loadedModel
    val draftModelRead by vm.draftModelRead.collectAsStateWithLifecycle()
    val botOrigin by vm.botOrigin.collectAsStateWithLifecycle()
    val locallySentIds by vm.locallySentIds.collectAsStateWithLifecycle()
    val botNoticeNeeded by vm.botNoticeNeeded.collectAsStateWithLifecycle()
    val providers by vm.providers.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val currentProvider by vm.currentProvider.collectAsStateWithLifecycle()
    val modelSheet by vm.modelSheet.collectAsStateWithLifecycle()
    val refreshingConversation by vm.refreshing.collectAsStateWithLifecycle()
    val deliveryRecovery by vm.deliveryRecovery.collectAsStateWithLifecycle()
    val historyChanged by vm.historyChanged.collectAsStateWithLifecycle()
    LaunchedEffect(state.historyError, state.historyLoaded) {
        if (state.historyLoaded) state.historyError?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val olderHistory by vm.olderHistory.collectAsStateWithLifecycle()
    var modelSheetOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    // "Retry with another model": the model sheet doubles as the picker; when this flag is set,
    // a successful switch immediately re-submits the last prompt on the new model.
    var retryAfterModelSwitch by rememberSaveable(sessionId) { mutableStateOf(false) }
    // Raw markdown of the table currently viewed fullscreen. Hoisted to the SCREEN level (and
    // saveable) because anything living inside the markdown tree vanishes during the re-parse
    // window on rotation, taking a dialog hosted there down with it.
    var fullscreenTableKey by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var fullscreenTableIdentity by rememberSaveable(sessionId) { mutableStateOf("") }
    var fullscreenTableRaw by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    // Mac path of the `::preview` page open full screen; hoisted and saveable for the same reason.
    var fullscreenPreviewPath by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    // Which image is open fullscreen, and in which message. Ids rather than indices: hydration
    // refreshes msg.images, and an index would then point at a different photo. Saveable, because
    // the old per-grid `remember` lived inside a LazyColumn item and a rotation or a history
    // reconcile silently closed whatever the user was looking at.
    var viewerOwner by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var viewerImageId by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    // Which pending attachment the image editor is open on.
    var editAttachmentId by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    // Collapsing the sheet (swipe/outside tap) parks the request instead of skipping it:
    // the reopen strip below brings it back, and the session stays in "needs you" on Home.
    var clarifyCollapsed by remember(sessionId, state.pendingClarify?.requestId) { mutableStateOf(false) }
    // Monotonic signal: bumped by submit(); the message list scrolls to bottom when it changes.
    var sendToBottomTick by remember(sessionId) { mutableStateOf(0L) }
    val commands by vm.commands.collectAsStateWithLifecycle()
    val pathItems by vm.pathItems.collectAsStateWithLifecycle()
    val speaking by vm.speaking.collectAsStateWithLifecycle()
    val savedPrompts by vm.savedPrompts.collectAsStateWithLifecycle()
    var showPromptSheet by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.stopReading() } }
    val draftState = if (localDraft) rememberConversationState("chat:$sessionId:draft") { "" } else vm.composerDraft
    var draft by draftState
    var composerFocused by rememberSaveable(sessionId) { mutableStateOf(false) }
    var searchOpen by rememberConversationState("chat:$sessionId:searchOpen") { false }
    var query by rememberConversationState("chat:$sessionId:query") { "" }
    var currentMatch by rememberConversationState("chat:$sessionId:match") { 0 }
    // A query handed over from the search screen opens the in-chat search pre-filled; the first
    // hit is positioned by the usual match/highlight flow once history has loaded. Consumed once
    // per chat entry so rotation or returning here does not re-open it.
    var initialQueryConsumed by rememberConversationState("chat:$sessionId:initialQueryConsumed") { false }
    LaunchedEffect(sessionId, initialQuery) {
        val q = initialQuery?.trim().orEmpty()
        if (q.isNotEmpty() && !initialQueryConsumed) {
            initialQueryConsumed = true
            query = q
            searchOpen = true
        }
    }
    // Keyed by session: without the key, opening a different session in this screen slot
    // inherited the previous session's scroll position.
    val listState = rememberConversationValue("chat:$sessionId:list", androidx.compose.foundation.lazy.LazyListState.Saver) { androidx.compose.foundation.lazy.LazyListState() }
    val viewportController = rememberConversationValue("chat:$sessionId:viewport", ChatViewportController.Saver) { ChatViewportController() }
    LaunchedEffect(refreshingConversation) {
        if (refreshingConversation) viewportController.holdCurrent()
    }
    LaunchedEffect(vm, language) {
        vm.refreshEvents.collect { event ->
            when (event) {
                ChatViewModel.ConversationRefreshEvent.RUN_ENDED -> {
                    androidx.compose.runtime.withFrameNanos { }
                    viewportController.requestHeldRestore()
                    android.widget.Toast.makeText(
                        context,
                        localized(language, "已同步 · 运行已结束", "Synced · the run had finished"),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
                ChatViewModel.ConversationRefreshEvent.STILL_RUNNING -> {
                    viewportController.releaseHeldAnchor()
                    val elapsed = vm.lastConfirmedRunElapsedMs.value?.let { ms ->
                        " · " + localized(language, "已运行 ", "running for ") +
                            formatElapsedTime(ms, zh = language == com.hermes.client.ui.localization.AppLanguage.ZH)
                    }.orEmpty()
                    android.widget.Toast.makeText(
                        context,
                        localized(language, "已同步 · 仍在运行", "Synced · still running") + elapsed,
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
                ChatViewModel.ConversationRefreshEvent.SUCCEEDED_CHANGED -> {
                    // Let the stable-id message updates reach layout before the restore
                    // transaction samples row/block geometry.
                    androidx.compose.runtime.withFrameNanos { }
                    viewportController.requestHeldRestore()
                    android.widget.Toast.makeText(
                        context,
                        localized(language, "当前对话已刷新", "Conversation refreshed"),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
                ChatViewModel.ConversationRefreshEvent.SUCCEEDED_UNCHANGED -> {
                    viewportController.releaseHeldAnchor()
                    android.widget.Toast.makeText(
                        context,
                        localized(language, "当前对话已刷新", "Conversation refreshed"),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
                ChatViewModel.ConversationRefreshEvent.FAILED -> {
                    viewportController.releaseHeldAnchor()
                    android.widget.Toast.makeText(
                        context,
                        localized(
                            language,
                            "刷新失败，当前内容已保留（HR-SYNC-001）",
                            "Refresh failed; current content was kept (HR-SYNC-001)",
                        ),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }
    // In-chat search looks through the whole conversation, not only the pages scrolled into view
    // (HG-104). Matches fill in as the older pages land.
    LaunchedEffect(searchOpen) { if (searchOpen) vm.loadEntireHistoryInBackground() }
    // Search the same merged turns rendered by ChatMessageList so highlight indices stay aligned.
    val conversationTurns = remember(state.messages, searchOpen) {
        if (searchOpen) state.messages.organizedConversationTurns() else emptyList()
    }
    val searchLinkWord = localized(language, "链接", "Link")
    var preparedMatches by remember { mutableStateOf<PreparedChatSearch?>(null) }
    LaunchedEffect(query, conversationTurns, searchLinkWord) {
        preparedMatches = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            prepareChatSearch(conversationTurns, query, searchLinkWord)
        }
    }
    val currentSearch = preparedMatches?.takeIf { it.query == query && it.messages === conversationTurns }
    val matches = currentSearch?.hits.orEmpty()
    // Reset the cursor when the QUERY changes — not when `matches` changes: `matches` is a fresh
    // list instance on every streamed token, which would otherwise yank the cursor to 0 mid-search.
    var previousQuery by rememberConversationState("chat:$sessionId:previousQuery") { query }
    LaunchedEffect(query, searchOpen) {
        if (query != previousQuery) currentMatch = 0
        previousQuery = query
    }
    // Coerce currentMatch into range so the highlight stays in sync with the (coerced) counter during
    // the transient window after `matches` shrinks but before the reset effect runs.
    val currentHit = if (searchOpen && matches.isNotEmpty()) matches[currentMatch.coerceAtMost(matches.lastIndex)] else null
    val highlightIndex = currentHit?.turnIndex
    val chatSearchContext = if (searchOpen && query.isNotBlank()) {
        ChatSearchContext(
            query = query,
            currentMessageId = currentHit?.let { conversationTurns.getOrNull(it.turnIndex)?.id },
            currentOccurrence = currentHit?.occurrence,
            markdownRanges = currentSearch?.markdownRanges.orEmpty(),
        )
    } else null
    // Highlight scrolling lives inside ChatMessageList: with reverseLayout the turn index must be
    // mapped to the reversed list index, and the list owns that mapping.
    // System back closes the search bar first (rather than leaving the chat) when it's open.
    androidx.activity.compose.BackHandler(enabled = searchOpen) { searchOpen = false; query = "" }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    androidx.activity.compose.BackHandler(enabled = !searchOpen && composerFocused) {
        composerFocused = false
        focusManager.clearFocus()
    }
    androidx.activity.compose.BackHandler(
        enabled = !searchOpen && !composerFocused && fullscreenTableRaw == null && fullscreenPreviewPath == null && viewerOwner == null,
    ) {
        onUserBack()
    }
    val focusRequester = remember(sessionId) { FocusRequester() }

    fun collapseComposer(clearDraft: Boolean = false) {
        if (clearDraft) draft = ""
        composerFocused = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    LaunchedEffect(sessionId) {
        // A fresh navigation entry must never inherit the outgoing chat's IME/focus state.
        collapseComposer()
    }
    // One toast for the whole batch: six separate ones for six unreadable conversations would
    // bury the chips that did arrive (HG-38).
    LaunchedEffect(sessionId) {
        vm.sessionAttachFailures.collect { count ->
            android.widget.Toast.makeText(
                context,
                com.hermes.client.data.error.AppError(
                    com.hermes.client.data.error.AppErrorCode.SESSION_TRANSCRIPT_UNAVAILABLE,
                    retryable = true,
                ).localizedMessage(language) + localized(language, "（$count 个）", " ($count)"),
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }
    LaunchedEffect(composerFocused) {
        // The compact and expanded layouts use different field placements. Re-request focus after
        // expansion so the keyboard remains open instead of flashing and immediately collapsing.
        if (composerFocused) focusRequester.requestFocus()
    }
    val initialDraft by vm.initialDraft.collectAsStateWithLifecycle()
    val editingUnsentId by vm.editingUnsentId.collectAsStateWithLifecycle()
    val composerRecoveryError by vm.composerRecoveryError.collectAsStateWithLifecycle()
    val messageActionScope = androidx.compose.runtime.rememberCoroutineScope()
    var messageActionBusy by remember(sessionId) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(initialDraft) {
        initialDraft?.let { draft = vm.initialDraftForComposer(draft); vm.clearInitialDraft() }
    }
    // Persist the unsent composer text (HG-41). Keyed on the value rather than wired into each
    // assignment: `draft` is written by typing, dictation, slash fill, prompt insert, @-mention
    // completion, edit-and-resend and the share handoff, and one missed site is a lost draft.
    androidx.compose.runtime.LaunchedEffect(sessionId, draft, state.pendingAttachments) { vm.rememberDraft(draft) }

    fun editUnsent(messageId: String, withdraw: Boolean = false) {
        if (messageActionBusy) return
        messageActionBusy = true
        val previousDraft = draft
        messageActionScope.launch {
            try {
                val result = vm.prepareUnsentComposer(messageId, previousDraft, withdraw)
                result.error?.let {
                    android.widget.Toast.makeText(context, it.localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
                }
                result.text?.let {
                    draft = if (draft == previousDraft) it else appendDictation(draft, it)
                    composerFocused = true
                    focusRequester.requestFocus()
                }
            } finally {
                messageActionBusy = false
            }
        }
    }
    // Slash-command palette: when the draft is a "/query", show matching commands.
    val slashMatches = if (draft.startsWith("/") && !draft.contains(' ')) {
        val q = draft.drop(1).lowercase()
        commands.filter { it.first.removePrefix("/").lowercase().startsWith(q) }
    } else emptyList()
    // "@" mention picker: the last whitespace-separated token starting with "@".
    val atWord = draft.substringAfterLast(' ').takeIf { it.startsWith("@") }
    LaunchedEffect(atWord) { if (atWord != null) vm.completePath(atWord) else vm.clearPathItems() }
    val showPath = slashMatches.isEmpty() && atWord != null && pathItems.isNotEmpty()

    fun insertAt(text: String) {
        val base = draft.dropLast(atWord?.length ?: 0)
        draft = base + text + (if (text.endsWith(":")) "" else " ")
    }
    val connected = connState is ConnectionState.Connected
    val sessionWritable = sessionAccessState != com.hermes.client.data.repository.SessionAccessState.OWNED_ELSEWHERE
    LaunchedEffect(sessionWritable) {
        // An occupied session has no editable control. Drop any focus inherited from the moment
        // before session.access landed so tapping the replacement cannot reopen the IME.
        if (!sessionWritable) collapseComposer()
    }
    var preparingAttachments by remember(sessionId) { androidx.compose.runtime.mutableIntStateOf(0) }
    val attachingSessions by vm.attachingSessions.collectAsStateWithLifecycle()
    val queued by vm.queuedMessages.collectAsStateWithLifecycle()
    val queueScope = androidx.compose.runtime.rememberCoroutineScope()
    var savingQueue by remember(sessionId) { mutableStateOf(false) }
    val hasOutgoingContent = draft.isNotBlank() || state.pendingAttachments.isNotEmpty()
    val remoteOnly = state.remoteRunning && !state.isGenerating
    val showRemoteStop = remoteOnly && !hasOutgoingContent
    val showStop = state.isGenerating && sessionWritable && (!hasOutgoingContent || !vm.queueAvailable)
    val canSend = !savingQueue && !queued.stopping && !draftBusy && !messageActionBusy && composerRecoveryError == null && preparingAttachments == 0 && attachingSessions == 0 && canSend(
        connected,
        draft.isNotBlank(),
        state.pendingAttachments.isNotEmpty(),
        state.isGenerating && (onDraftSend != null || !vm.queueAvailable),
        writable = sessionWritable,
    )
    val haptic = LocalHapticFeedback.current

    // Shown once per channel, before the first message a person sends into one of its
    // conversations. A dialog rather than a line above the composer: the composer already carries
    // the AI-generated disclaimer under it, and two grey micro-lines around one control is noise.
    var botNoticeOpen by remember { mutableStateOf(false) }
    var pendingVoiceText by remember(sessionId) { mutableStateOf<String?>(null) }

    fun submitTyped() {
        val sentText = draft
        fun clearSubmittedDraft() {
            if (draft != sentText) return
            draft = ""
            vm.clearDraft()
            sendToBottomTick = System.currentTimeMillis()
            collapseComposer()
        }
        if (state.isGenerating || queued.messages.isNotEmpty()) {
            if (savingQueue) return
            savingQueue = true
            queueScope.launch {
                try {
                    if (vm.enqueueMessage(sentText)) clearSubmittedDraft()
                } finally {
                    savingQueue = false
                }
            }
            return
        }
        vm.send(sentText) { failure ->
            if (failure != null) {
                android.widget.Toast.makeText(context, failure.localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
            } else clearSubmittedDraft()
        }
    }

    fun submit() {
        if (!canSend) return
        if (botNoticeNeeded) {
            botNoticeOpen = true
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        if (onDraftSend != null) { onDraftSend(vm.firstTurn(draft)); return }
        submitTyped()
    }

    // Image attach: read picked/captured bytes and stage them onto the session.
    var creatingNewChat by remember { mutableStateOf(false) }
    var confirmArchive by rememberSaveable(sessionId) { mutableStateOf(false) }

    // Share-transcript format picker + the offscreen image export it can start.
    val shareOwner = vm.chartNamespace()
    var sharePicker by remember(shareOwner) { mutableStateOf<SharePickerState?>(null) }
    var shareFormatSheet by remember(shareOwner) { mutableStateOf(false) }
    var transcriptImageExporting by remember(shareOwner) { mutableStateOf(false) }
    // HG-40: format is chosen first and destination second, so the format has to outlive the sheet
    // that chose it. [shareFormat] holds it while the destination is being picked; once the target
    // picker opens, [pendingShareFormat] carries it the rest of the way.
    var shareFormat by remember(shareOwner) { mutableStateOf<ShareFormat?>(null) }
    var pendingShareFormat by remember(shareOwner) { mutableStateOf<ShareFormat?>(null) }
    var sharePickerOpen by remember(shareOwner) { mutableStateOf(false) }
    // Non-null while the long image is being rendered FOR a conversation rather than for the
    // system sheet; carries the target so the sink knows where the bytes go.
    var imageDeliveryTarget by remember(shareOwner) { mutableStateOf<ChatLaunch?>(null) }
    var preparingShare by remember(shareOwner) { mutableStateOf(false) }
    // Menu entry to the prompt list; the list itself lives in ChatMessageList, which owns the turns.
    var promptListTick by remember { mutableStateOf(0L) }
    var artifactsTick by remember { mutableStateOf(0L) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showPhotoGallery by rememberSaveable { mutableStateOf(false) }
    var galleryPermissionDenied by rememberSaveable { mutableStateOf(false) }
    var galleryAccessRevision by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var showSessionPicker by remember { mutableStateOf(false) }
    var savingImageId by remember { mutableStateOf<String?>(null) }
    var pendingSaveAsImage by remember { mutableStateOf<com.hermes.client.domain.ChatImage?>(null) }
    var showCameraPermissionDialog by rememberSaveable { mutableStateOf(false) }
    var cameraLaunchRequest by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val attachScope = androidx.compose.runtime.rememberCoroutineScope()
    // Export work MUST NOT hang off a scope remembered inside the share sheet's `if` block: the
    // format handlers dismiss the sheet first, which forgets that block and cancels its scope
    // before the export's first suspension point resumes. The write, the share sheet AND the
    // failure toast all disappeared together, so the tap read as "nothing happened" (HG-9).
    val exportScope = androidx.compose.runtime.rememberCoroutineScope()
    // The top bar's ＋. Creation is a gateway round trip, so the button holds a spinner and
    // refuses re-entry until it settles — double-tapping used to create two conversations.
    var choosingNewProfile by remember { mutableStateOf(false) }
    val startNewChat: () -> Unit = { if (!creatingNewChat) choosingNewProfile = true }


    fun showAttachmentError(message: String?) {
        android.widget.Toast.makeText(
            context,
            message ?: localized(language, "无法读取附件（HR-FILE-001）", "Unable to read attachment (HR-FILE-001)"),
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }

    fun showImageMessage(message: String, long: Boolean = false) {
        android.widget.Toast.makeText(
            context,
            message,
            if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    val saveImageDocument = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val image = pendingSaveAsImage
        pendingSaveAsImage = null
        val destination = result.data?.data
        if (result.resultCode != android.app.Activity.RESULT_OK || image == null || destination == null) return@rememberLauncherForActivityResult
        savingImageId = image.id
        vm.saveImageToUri(image, destination) { saved ->
            savingImageId = null
            saved.onSuccess {
                showImageMessage(localized(language, "图片已保存", "Image saved"))
            }.onFailure {
                showImageMessage(localized(language, "保存图片失败（HR-MEDIA-001）", "Unable to save image (HR-MEDIA-001)"), long = true)
            }
        }
    }

    fun saveImageAs(image: com.hermes.client.domain.ChatImage) {
        if (savingImageId != null) return
        pendingSaveAsImage = image
        saveImageDocument.launch(
            android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = vm.imageExportMimeType(image)
                putExtra(android.content.Intent.EXTRA_TITLE, vm.imageExportName(image))
            },
        )
    }

    fun saveImage(image: com.hermes.client.domain.ChatImage) {
        if (savingImageId != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            savingImageId = image.id
            vm.saveImageToGallery(image) { saved ->
                savingImageId = null
                saved.onSuccess { result ->
                    showImageMessage(
                        localized(language, "已保存到相册：${result.displayName}", "Saved to Photos: ${result.displayName}"),
                    )
                }.onFailure {
                    showImageMessage(localized(language, "保存图片失败（HR-MEDIA-001）", "Unable to save image (HR-MEDIA-001)"), long = true)
                }
            }
        } else saveImageAs(image)
    }

    fun shareImage(image: com.hermes.client.domain.ChatImage) {
        vm.prepareImageForShare(image) { prepared ->
            prepared.onSuccess { local ->
                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    local,
                )
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = vm.imageExportMimeType(image)
                    putExtra(android.content.Intent.EXTRA_STREAM, contentUri)
                    clipData = android.content.ClipData.newRawUri(vm.imageExportName(image), contentUri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching {
                    context.startActivity(
                        android.content.Intent.createChooser(
                            intent,
                            localized(language, "分享图片", "Share image"),
                        ),
                    )
                }.onFailure { showImageMessage(localized(language, "无法分享图片（HR-MEDIA-001）", "Unable to share image (HR-MEDIA-001)"), long = true) }
            }.onFailure {
                showImageMessage(localized(language, "图片尚未加载完成（HR-MEDIA-001）", "Image is not ready (HR-MEDIA-001)"), long = true)
            }
        }
    }

    fun stageUri(uri: Uri, fallbackName: String = "attachment") {
        preparingAttachments++
        attachScope.launch {
            var stagedFile: java.io.File? = null
            try {
                val attachment = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    prepareAttachment(context, uri, fallbackName)
                }
                stagedFile = attachment.stagedFile
                if (attachment.stagedFile != null) vm.stageAttachment(attachment.stagedFile, attachment.mimeType, attachment.name)
                else vm.stageAttachment(attachment.bytes, attachment.mimeType, attachment.name)
                stagedFile = null
            } catch (error: Throwable) {
                stagedFile?.delete()
                if (error is kotlinx.coroutines.CancellationException) throw error
                showAttachmentError(
                    if (error is AttachmentTooLargeException)
                        com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.UPLOAD_TOO_LARGE,
                            retryable = false,
                        ).localizedMessage(language)
                    else null,
                )
            } finally {
                preparingAttachments--
            }
        }
    }

    fun stagePhotoUrisInOrder(uris: List<Uri>) {
        preparingAttachments++
        attachScope.launch {
            try {
                var failures = 0
                for (uri in uris) {
                    var stagedFile: java.io.File? = null
                    try {
                        val attachment = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            prepareAttachment(context, uri, "photo.jpg")
                        }
                        stagedFile = attachment.stagedFile
                        if (attachment.stagedFile != null) vm.stageAttachment(attachment.stagedFile, attachment.mimeType, attachment.name)
                        else vm.stageAttachment(attachment.bytes, attachment.mimeType, attachment.name)
                        stagedFile = null
                    } catch (error: Throwable) {
                        stagedFile?.delete()
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        failures++
                    }
                }
                if (failures > 0) {
                    showAttachmentError(
                        localized(
                            language,
                            "$failures 张照片无法读取（HR-FILE-001）",
                            "$failures photo(s) couldn't be read (HR-FILE-001)",
                        ),
                    )
                }
            } finally {
                preparingAttachments--
            }
        }
    }

    val fileMetadata = remember(vm, vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId)) { ChatFileMetadataState(vm::fileMetadata) }
    val fileTasks by vm.fileDownloads.collectAsStateWithLifecycle()
    val fileOwner = rememberDownloadOwner(vm, vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId), vm::observeDownloadOwner)
    val scopedFileTasks = fileTasks.filter { it.owner == fileOwner &&
        (it.status != com.hermes.client.data.downloads.ArtifactDownloadStatus.COMPLETE || vm.completedDownload(it) != null) }
    val fileLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var oversizedFile by remember(vm, vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId)) { mutableStateOf<com.hermes.client.domain.ChatFile?>(null) }
    oversizedFile?.let { file ->
        AlertDialog(
            onDismissRequest = { oversizedFile = null },
            title = { Text(localized(language, "文件超过下载上限", "File exceeds download limit")) },
            text = { Text(artifactLimitMessage(fileMetadata.info(file), language)) },
            confirmButton = {
                TextButton(onClick = { oversizedFile = null }) { Text(localized(language, "知道了", "OK")) }
            },
        )
    }

    var videoFile by rememberVideoFile(vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId))
    videoFile?.let { file ->
        val feedbackScope = vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId)
        val completedTask = scopedFileTasks.firstOrNull { it.remotePath == file.remotePath && vm.completedDownload(it) != null }
        val complete = file.localPath?.let { java.io.File(it) }?.takeIf { it.isFile }
            ?: completedTask?.let(vm::completedDownload)
        VideoPlayerDialog(file.name, prepare = { vm.prepareVideo(file) },
            feedbackContext = VideoFeedbackContext(feedbackScope, file.remotePath ?: file.localPath ?: file.id,
                sessionTitle ?: sessionId,
                downloadedGeneration = completedTask?.let { task -> task.etag?.let { etag -> task.sizeBytes?.let { size ->
                    com.hermes.client.data.video.ArtifactRangeCache.identity(task.owner, task.remotePath, etag, size)
                } } },
                attach = { vm.stageVideoFeedback(it, feedbackScope) }),
            downloaded = complete != null,
            openExternally = complete?.let { local -> { openCompletedVideo(context, local, file.mimeType) {
                showAttachmentError(it.localizedMessage(language))
            } } },
            download = { vm.downloadFile(file) { showAttachmentError(com.hermes.client.data.error.artifactDownloadError(it).localizedMessage(language)) } },
            onDismiss = { videoFile = null })
    }

    fun handleFile(file: com.hermes.client.domain.ChatFile, share: Boolean) {
        val info = fileMetadata.info(file)
        val savedTask = scopedFileTasks.firstOrNull { it.remotePath == file.remotePath }
        val saved = savedTask?.let(vm::completedDownload)
        val fileMimeType = file.mimeType ?: savedTask?.mimeType ?: android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) ?: "application/octet-stream"
        if (info.tooLarge && saved == null) {
            oversizedFile = file
            return
        }
        if (!share && isVideoAttachment(file)) {
            videoFile = file.copy(localPath = saved?.path ?: file.localPath)
            return
        }
        android.widget.Toast.makeText(
            context,
            localized(language, "正在准备文件…", "Preparing file…"),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
        val requestedWorkspace = vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId)
        vm.fetchFile(file.copy(sizeBytes = info.sizeBytes, localPath = saved?.path ?: file.localPath)) fileResult@ { result ->
            if (!fileLifecycle.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                requestedWorkspace != vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId)) return@fileResult
            result.onSuccess { local ->
                val contentUri = attachmentFileUri(context, local, file.name)
                val intent = if (share) {
                    android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = fileMimeType
                        putExtra(android.content.Intent.EXTRA_STREAM, contentUri)
                    }
                } else {
                    android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                        setDataAndType(contentUri, fileMimeType)
                    }
                }.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching {
                    context.startActivity(
                        if (share) android.content.Intent.createChooser(intent, file.name) else intent,
                    )
                }.onFailure {
                    // The download already succeeded — the phone simply has no handler for this
                    // MIME type. Reporting it as a transfer failure sent a 2026-09-05 investigation
                    // after the wrong layer entirely.
                    showAttachmentError(
                        com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.ATTACHMENT_NO_VIEWER,
                            retryable = false,
                            technicalCause = it.message,
                            stage = if (share) "attachment_share" else "attachment_open",
                        ).localizedMessage(language),
                    )
                }
            }.onFailure { error ->
                val failure = com.hermes.client.data.error.artifactDownloadError(error)
                if (failure.code == com.hermes.client.data.error.AppErrorCode.ARTIFACT_TOO_LARGE) {
                    fileMetadata.reject(file)
                    oversizedFile = file
                } else showAttachmentError(failure.localizedMessage(language))
            }
        }
    }

    val pickFiles = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.take(ATTACH_CAP).forEach { stageUri(it) }
    }

    fun galleryHasAnyAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 34 ->
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        Build.VERSION.SDK_INT >= 33 -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        else -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    fun galleryHasFullAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 33 -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        else -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    val requestGalleryPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        galleryPermissionDenied = !galleryHasAnyAccess()
        galleryAccessRevision++
        showPhotoGallery = true
    }
    fun requestGalleryAccess() {
        val permissions = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        requestGalleryPermission.launch(permissions)
    }
    fun launchGallery() {
        if (galleryHasAnyAccess()) {
            galleryPermissionDenied = false
            showPhotoGallery = true
        } else {
            requestGalleryAccess()
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        if (showPhotoGallery) {
            galleryPermissionDenied = !galleryHasAnyAccess()
            galleryAccessRevision++
        }
    }

    // Camera: zxing contributes CAMERA to the merged manifest, so Android requires the runtime grant
    // even though capture is delegated to the system camera. Honor/MagicOS enforces this strictly.
    // rememberSaveable (Uri is Parcelable): survive process death while the camera app is foregrounded,
    // so the captured photo isn't dropped when we return.
    var captureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var captureFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        CompatibleTakePictureContract(),
    ) { ok ->
        val uri = captureUri
        val file = captureFilePath?.let(::File)
        // A few OEM cameras write the full file but return RESULT_CANCELED. Trust a non-empty
        // output file in that case; never stage an empty placeholder even when RESULT_OK was sent.
        if (uri != null && file?.isFile == true && file.length() > 0L) {
            stageUri(uri, "camera-${System.currentTimeMillis()}.jpg")
        } else if (ok) {
            showAttachmentError(localized(language, "相机没有返回可用的照片", "The camera didn't return a usable photo"))
        }
        if (file?.length() == 0L) file.delete()
        uri?.let { revokeCameraUriPermission(context, it) }
        captureUri = null
        captureFilePath = null
    }

    val requestCameraPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) cameraLaunchRequest += 1 else showCameraPermissionDialog = true
    }

    fun launchCamera() {
        val cameraIntent = android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
        if (cameraIntent.resolveActivity(context.packageManager) == null) {
            showAttachmentError(localized(language, "没有可用的相机应用", "No camera app is available"))
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            cameraLaunchRequest += 1
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(cameraLaunchRequest) {
        if (cameraLaunchRequest == 0) return@LaunchedEffect
        runCatching {
            // Do the cache sweep + file creation off the main thread (disk I/O can jank/ANR),
            // then return to the main thread to set the uri and launch the camera.
            val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // Prior captures are already staged in-memory, so their temp files are disposable.
                context.cacheDir.listFiles { f -> f.name.startsWith("capture_") }?.forEach { it.delete() }
                File(context.cacheDir, "capture_${System.currentTimeMillis()}.jpg")
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            captureUri = uri
            captureFilePath = file.absolutePath
            grantCameraUriPermissions(context, uri)
            takePhoto.launch(uri)
        }.onFailure {
            captureUri?.let { uri -> revokeCameraUriPermission(context, uri) }
            captureUri = null
            captureFilePath?.let(::File)?.delete()
            captureFilePath = null
            showAttachmentError(null)
        }
    }

    var voiceMode by remember(sessionId) { mutableStateOf(false) }
    var microphonePermissionDialog by remember { mutableStateOf(false) }
    var voiceHeld by remember(sessionId) { mutableStateOf(false) }
    var voiceWaiting by remember(sessionId) { mutableStateOf(false) }
    var voiceTranscript by remember(sessionId) { mutableStateOf("") }
    var voiceZone by remember(sessionId) { mutableStateOf(VoiceReleaseAction.SEND) }
    var voiceReleaseIntent by remember(sessionId) { mutableStateOf(VoiceReleaseAction.SEND) }
    // HG-153: the two swipe targets as the overlay actually drew them, in root coordinates — the
    // judgement hit-tests against these instead of guessing the overlay's geometry. Null until that
    // overlay has been laid out, and cleared on every press so a stale target cannot judge the next
    // recording.
    var voiceTargets by remember(sessionId) { mutableStateOf<VoiceTargets?>(null) }
    var voiceStartedAt by remember(sessionId) { mutableStateOf(0L) }
    var voiceCaptureStartedAt by remember(sessionId) { mutableStateOf(0L) }
    // HG-146: drives the recording clock and the central waveform in [VoiceRecordingOverlay].
    var voiceElapsedMs by remember(sessionId) { mutableStateOf(0L) }
    var voiceSession by remember(sessionId) { mutableStateOf<DoubaoVoiceSession?>(null) }
    val voiceScope = androidx.compose.runtime.rememberCoroutineScope()
    val voiceNamespace = vm.chartNamespace()
    val voiceRecordingKey = com.hermes.client.data.voice.VoiceRecordingStore.scope(voiceNamespace)
    val currentVoiceKey by androidx.compose.runtime.rememberUpdatedState(voiceRecordingKey)
    val voiceStore = remember(voiceNamespace) { com.hermes.client.data.voice.VoiceRecordingStore(context) }
    var pendingVoice by remember(voiceNamespace) { mutableStateOf<com.hermes.client.data.voice.VoiceRecording?>(null) }
    var recoveredVoice by remember(voiceNamespace) { mutableStateOf(false) }
    var voiceStorageBusy by remember(voiceNamespace) { mutableStateOf(false) }
    var voiceRecoveryLoaded by remember(voiceNamespace) { mutableStateOf(false) }
    var voiceProblem by remember(voiceNamespace) { mutableStateOf<AppError?>(null) }
    var voiceNotice by remember(voiceNamespace) { mutableStateOf("") }
    LaunchedEffect(voiceStore, voiceRecordingKey) {
        pendingVoice = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { voiceStore.list(voiceRecordingKey).firstOrNull() }.getOrNull() }
        recoveredVoice = pendingVoice != null
        voiceRecoveryLoaded = true
        while (true) {
            kotlinx.coroutines.delay(if (pendingVoice?.active == true) 2_000 else 60_000)
            val live = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { voiceStore.list(voiceRecordingKey) }.getOrDefault(emptyList()) }
            if (pendingVoice != null) pendingVoice = live.firstOrNull { it.id == pendingVoice?.id }
        }
    }
    rememberVoiceSessionDisposer(voiceRecordingKey, voiceSession)
    fun voiceError(code: AppErrorCode, retained: Boolean? = null) {
        val retention = retained?.let {
            if (it) localized(language, "已识别的文字已放入输入框，请检查后发送。", "Recognized text is in the input. Review it before sending.")
            else localized(language, "本次没有可保留的文字。", "There is no text to keep from this recording.")
        }.orEmpty()
        android.widget.Toast.makeText(
            context, AppError(code, retryable = true).localizedMessage(language) + " " + retention, android.widget.Toast.LENGTH_LONG,
        ).show()
    }
    val microphonePermission = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            collapseComposer()
            voiceMode = true
        } else microphonePermissionDialog = true
    }
    fun enterVoiceMode() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            collapseComposer()
            voiceMode = true
        } else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun submitVoice(text: String, recording: com.hermes.client.data.voice.VoiceRecording? = null) {
        if (onDraftSend != null) {
            draft = appendDictation(draft, text)
            voiceMode = false
            onDraftSend(vm.firstTurn(draft).copy(onDelivered = recording?.let { saved -> { runCatching { voiceStore.remove(saved.id) }; Unit } }))
            return
        }
        val previousDraft = draft
        val receipt = recording?.let { saved -> { runCatching { voiceStore.remove(saved.id) }; Unit } }
        fun keepVoiceText() {
            draft = appendDictation(draft, text)
            voiceMode = false
            composerFocused = true
        }
        val admitted = preparingAttachments == 0 && vm.sendVoiceText(text, previousDraft, receipt) { failure ->
            if (failure != null) {
                android.widget.Toast.makeText(context, failure.localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
                keepVoiceText()
            } else if (draft == previousDraft) {
                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                draft = ""
                vm.clearDraft()
                sendToBottomTick = System.currentTimeMillis()
                collapseComposer()
            }
        }
        if (!admitted) keepVoiceText()
    }
    fun beginVoice(replay: com.hermes.client.data.voice.VoiceRecording? = null, retrySend: Boolean = false) {
        if (voiceSession != null || replay?.active == true || !voiceRecoveryLoaded || voiceStorageBusy || !sessionWritable ||
            (replay == null && (pendingVoice != null || !connected || state.isGenerating || preparingAttachments > 0 || attachingSessions > 0))) return
        val originKey = voiceRecordingKey
        val draftAtStart = draft
        voiceProblem = null
        voiceNotice = ""
        voiceTranscript = ""
        voiceZone = VoiceReleaseAction.SEND
        voiceReleaseIntent = if (replay == null || retrySend && replay.complete && !replay.limited && !recoveredVoice) VoiceReleaseAction.SEND else VoiceReleaseAction.EDIT
        voiceTargets = null
        voiceHeld = replay == null
        voiceWaiting = replay != null
        voiceStartedAt = android.os.SystemClock.elapsedRealtime()
        voiceElapsedMs = 0L
        voiceCaptureStartedAt = 0L
        lateinit var session: DoubaoVoiceSession
        session = DoubaoVoiceSession(context, voiceScope, vm::voiceEndpoint, recordingScope = originKey, replay = replay, store = voiceStore) { event ->
            if (voiceSession !== session || currentVoiceKey != originKey) return@DoubaoVoiceSession
            when (event) {
                VoiceEvent.Started -> if (voiceHeld) {
                    voiceCaptureStartedAt = android.os.SystemClock.elapsedRealtime()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
                VoiceEvent.LimitReached -> {
                    voiceHeld = false
                    voiceWaiting = true
                    voiceElapsedMs = VOICE_RECORDING_LIMIT_MS
                    voiceReleaseIntent = VoiceReleaseAction.EDIT
                }
                is VoiceEvent.Degraded -> {
                    val code = when (event.reason) {
                        VoiceFailure.DISCONNECTED -> AppErrorCode.VOICE_DISCONNECTED
                        VoiceFailure.RECOGNITION -> AppErrorCode.VOICE_RECOGNITION_FAILED
                        else -> AppErrorCode.VOICE_UNAVAILABLE
                    }
                    voiceNotice = localized(language, "实时识别暂不可用，正在本机录音，可继续说。", "Live recognition is unavailable. Recording locally; keep talking.") + " " + code.value
                }
                is VoiceEvent.Progress -> voiceTranscript = localized(language,
                    "正在重新识别：已发送 ${event.sentMs / 1000} / ${event.totalMs / 1000} 秒音频",
                    "Recognizing again: ${event.sentMs / 1000} / ${event.totalMs / 1000}s of audio sent")
                is VoiceEvent.Partial -> voiceTranscript = event.text
                is VoiceEvent.Final -> {
                    voiceHeld = false
                    voiceWaiting = false
                    voiceSession = null
                    val text = event.text.trim()
                    val record = session.savedRecording
                    val baseDraft = draft
                    voiceStorageBusy = true
                    voiceScope.launch {
                        try {
                            if (text.isBlank() && record != null) {
                                pendingVoice = record
                                voiceMode = false
                                voiceProblem = AppError(AppErrorCode.VOICE_EMPTY, retryable = true)
                                return@launch
                            }
                            if (record != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { voiceStore.handoff(record.id, appendDictation(baseDraft, text), baseDraft) }
                            if (currentVoiceKey != originKey) return@launch
                            pendingVoice = null
                            voiceNotice = ""
                            if (event.limited || voiceReleaseIntent == VoiceReleaseAction.EDIT || !sessionWritable ||
                                vm.connectionState.value !is ConnectionState.Connected || vm.state.value.isGenerating ||
                                preparingAttachments > 0 || vm.attachingSessions.value > 0 || draft != baseDraft || replay != null && draft != draftAtStart || record?.complete == false) {
                                if (text.isNotBlank()) draft = appendDictation(draft, text)
                                vm.persistVoiceDraft(draft)
                                if (record != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { voiceStore.remove(record.id) }
                                voiceMode = false
                                composerFocused = true
                                if (event.limited) voiceNotice = if (text.isBlank()) localized(language, "已录满 5 分钟，但没有识别到文字。", "The 5-minute limit was reached, but no speech was recognized.")
                                    else localized(language, "已录满 5 分钟，文字已放入输入框。", "The 5-minute limit was reached. Text is in the input.")
                            } else if (text.isBlank()) {
                                voiceError(AppErrorCode.VOICE_EMPTY, false)
                            } else if (botNoticeNeeded) {
                                pendingVoiceText = text
                                botNoticeOpen = true
                            } else submitVoice(text, record)
                        } catch (_: Exception) {
                            if (currentVoiceKey == originKey) {
                                pendingVoice = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { voiceStore.list(originKey).firstOrNull() }.getOrNull() }
                                voiceProblem = AppError(AppErrorCode.VOICE_STORAGE_FAILED, retryable = true)
                            }
                        } finally { if (currentVoiceKey == originKey) voiceStorageBusy = false }
                    }
                }
                is VoiceEvent.Failed -> {
                    voiceHeld = false
                    voiceWaiting = false
                    voiceSession = null
                    pendingVoice = session.savedRecording
                    recoveredVoice = replay != null && recoveredVoice
                    val code = when (event.reason) {
                        VoiceFailure.STORAGE -> AppErrorCode.VOICE_STORAGE_FAILED
                        VoiceFailure.MICROPHONE, VoiceFailure.CONNECTION, VoiceFailure.TIMEOUT -> AppErrorCode.VOICE_UNAVAILABLE
                        VoiceFailure.RECOGNITION -> AppErrorCode.VOICE_RECOGNITION_FAILED
                        VoiceFailure.FINAL_TIMEOUT -> AppErrorCode.VOICE_FINAL_TIMEOUT
                        VoiceFailure.DISCONNECTED -> AppErrorCode.VOICE_DISCONNECTED
                    }
                    voiceProblem = AppError(code, retryable = true)
                    if (pendingVoice == null && event.partialText.isNotBlank()) {
                        draft = appendDictation(draft, event.partialText)
                        voiceMode = false
                        composerFocused = true
                    }
                    voiceNotice = if (pendingVoice != null) localized(language, "录音已保留，可重试，无需重新说。", "Recording kept. Retry without recording again.")
                        else localized(language, "本次没有可保留的录音，请检查输入框内的文字。", "No audio could be kept. Check the text in the input.")
                }
            }
        }
        voiceSession = session
        session.start()
    }
    fun releaseVoice(action: VoiceReleaseAction) {
        if (voiceWaiting) return
        val session = voiceSession ?: return
        voiceHeld = false
        if (action == VoiceReleaseAction.CANCEL || android.os.SystemClock.elapsedRealtime() - voiceStartedAt < 250) {
            session.cancel()
            voiceSession = null
            voiceTranscript = ""
            return
        }
        voiceReleaseIntent = action
        voiceWaiting = true
        session.finish()
    }

    /**
     * HG-144: the "Finishing recognition…" banner's only exits used to be the Final/Failed
     * callbacks, and a session stuck before its first withTimeout never fires either — the
     * banner then hangs forever with no error and no way out. Two exits now share this path:
     * the waiting backstop below, and tapping the banner. Both keep any partial transcript in
     * the draft, exactly like the Failed callback does.
     */
    fun settleWaiting(notify: Boolean) {
        val retained = voiceTranscript.isNotBlank()
        val session = voiceSession
        session?.cancel(keepRecording = true)
        voiceSession = null
        voiceHeld = false
        voiceWaiting = false
        if (session?.savedRecording != null) {
            val originKey = voiceRecordingKey
            voiceStorageBusy = true
            voiceScope.launch {
                try {
                    val saved = session.retainedRecording()
                    if (currentVoiceKey == originKey) pendingVoice = saved
                } finally { if (currentVoiceKey == originKey) voiceStorageBusy = false }
            }
            voiceMode = false
        } else if (voiceTranscript.isNotBlank()) {
            draft = appendDictation(draft, voiceTranscript)
            voiceMode = false
            composerFocused = true
        }
        voiceTranscript = ""
        voiceWaiting = false
        if (notify) voiceError(AppErrorCode.VOICE_FINAL_TIMEOUT, retained)
    }

    // Backstop, not the primary timeout: the session itself bounds endpoint/open/init/final, so
    // this only fires when some path left the callbacks behind. Generous on purpose — it must
    // never beat a session that is merely slow to a normal finish.
    LaunchedEffect(voiceWaiting) {
        if (!voiceWaiting) return@LaunchedEffect
        kotlinx.coroutines.delay(voiceSession?.waitingBudgetMs ?: VOICE_WAITING_BACKSTOP_MS)
        if (voiceSession != null) settleWaiting(notify = true)
    }

    val voiceLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val stopVoiceOnHide by androidx.compose.runtime.rememberUpdatedState({ if (voiceSession != null) settleWaiting(notify = false) })
    androidx.compose.runtime.DisposableEffect(voiceLifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) stopVoiceOnHide()
        }
        voiceLifecycle.lifecycle.addObserver(observer)
        onDispose { voiceLifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(sessionWritable) { if (!sessionWritable && voiceSession != null) settleWaiting(notify = false) }

    // HG-146: the recording clock, and the waveform it drives. Only while the finger is down;
    // it freezes on release so the waiting card keeps showing when the user let go.
    LaunchedEffect(voiceHeld, voiceCaptureStartedAt) {
        if (!voiceHeld || voiceCaptureStartedAt == 0L) return@LaunchedEffect
        while (true) {
            voiceElapsedMs = (android.os.SystemClock.elapsedRealtime() - voiceCaptureStartedAt).coerceAtMost(VOICE_RECORDING_LIMIT_MS)
            kotlinx.coroutines.delay(VOICE_WAVE_TICK_MS)
        }
    }

    // Upstream reclaimed this conversation and the send path replaced it with a fresh one. The
    // runtime — and the message in flight — already moved; re-navigate so the entry names the live
    // conversation instead of the dead id, which back-then-forward would otherwise reopen.
    LaunchedEffect(recreatedSessionId) {
        recreatedSessionId?.takeIf { it != sessionId }?.let(onSessionRecreated)
    }
    // I1: route back to Setup when the server returns 401
    LaunchedEffect(unauthorized) {
        if (unauthorized) onUnauthorized()
    }

    val chartMessages by androidx.compose.runtime.rememberUpdatedState(state.messages)
    val chartNamespace = vm.chartNamespace()
    val chartScope = remember(chartNamespace) {
        TableChartScope(context, chartNamespace, { chartMessages },
            active = { key, identity -> fullscreenTableKey = key; fullscreenTableIdentity = identity },
            fullscreenKey = { fullscreenTableKey.takeIf { fullscreenTableRaw != null } },
            prepare = { text ->
                fullscreenTableRaw = null
                viewportController.requestHeldRestore()
                draft = if (draft.isBlank()) text else "$draft\n\n$text"
                voiceMode = false
                composerFocused = true
            },
        )
    }
    // `::preview` cards (docs/DESIGN.md §5.23): one host per conversation and Mac, so pages are
    // fetched once per screen and a different conversation never sees another's documents. The
    // callbacks read through updated state: handleFile closes over this composition's downloads.
    val previewScope = androidx.compose.runtime.rememberCoroutineScope()
    val latestHandleFile by androidx.compose.runtime.rememberUpdatedState<(com.hermes.client.domain.ChatFile, Boolean) -> Unit>(::handleFile)
    val previewUriHandler by androidx.compose.runtime.rememberUpdatedState(com.hermes.client.ui.components.rememberSafeUriHandler())
    val previewHost = remember(vm, vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId)) {
        InlinePreviewHost(
            scope = previewScope,
            fetch = vm::previewDocument,
            cwd = { workspace?.cwd },
            open = { latestHandleFile(it, false) },
            share = { latestHandleFile(it, true) },
            openFullscreen = { fullscreenPreviewPath = it },
            openLink = { previewUriHandler.openUri(it) },
        )
    }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalTableChartScope provides chartScope,
        LocalInlinePreviewHost provides previewHost,
        LocalBotOrigin provides botOrigin,
        LocalLocallySentIds provides locallySentIds,
        LocalChatFileMetadata provides fileMetadata,
        LocalChatFileDownloads provides ChatFileDownloads(scopedFileTasks,
            download = { file -> vm.downloadFile(file) { error -> showAttachmentError(com.hermes.client.data.error.artifactDownloadError(error).localizedMessage(language)) } },
            pause = vm::pauseFileDownload, cancel = vm::cancelFileDownload),
    ) {
    // HG-146: the recording surface is a full-screen layer over the chat (scrim + card + swipe
    // targets + "正在聆听" dome), so the Scaffold is boxed instead of squeezing it into the bar.
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            // The search bar takes the top bar's place (docs/DESIGN.md §5.4): the transcript
            // does not move when search opens.
            if (searchOpen) ChatSearchBar(
                query = query,
                onQueryChange = { query = it },
                matchCount = matches.size,
                currentIndex = currentMatch,
                historyLoaded = state.historyLoaded,
                onPrevious = { if (matches.isNotEmpty()) currentMatch = (currentMatch - 1 + matches.size) % matches.size },
                onNext = { if (matches.isNotEmpty()) currentMatch = (currentMatch + 1) % matches.size },
                onClose = { searchOpen = false; query = "" },
                onSearchAll = onSearchAll,
            ) else ChatTopBar(
                title = sessionTitle,
                roleName = if (!newChatGreetingVisible(isNewSession, state.messages.size, state.isGenerating) && botOrigin == null)
                    com.hermes.client.ui.components.roleLabel(ownerProfile) else null,
                // HG-37: an empty new session keeps only 返回 and the title block.
                actionsVisible = chatTopBarActionsVisible(isNewSession, state.messages.size, state.isGenerating),
                creatingNewChat = creatingNewChat,
                refreshingConversation = refreshingConversation,
                promptsLabel = promptListTitle(botOrigin, language),
                onBack = onUserBack,
                onNewChat = startNewChat,
                onSearch = { searchOpen = true },
                onPrompts = { promptListTick = System.currentTimeMillis() },
                onArtifacts = { artifactsTick = System.nanoTime() },
                onRefresh = {
                    if (!state.isGenerating) viewportController.holdCurrent()
                    vm.refreshCurrentConversation()
                },
                onShare = {
                    if (state.messages.none { it.text.isNotBlank() || it.images.isNotEmpty() || it.files.isNotEmpty() }) {
                        android.widget.Toast.makeText(context, localized(language, "暂无可导出的内容", "Nothing to export yet"), android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        // Complete history anchors both the whole transcript and the picker ordinals.
                        if (!preparingShare && !transcriptImageExporting) exportScope.launch {
                            preparingShare = true
                            try {
                                if (vm.loadEntireHistory()) {
                                    val loaded = vm.state.value
                                    val top = listState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: 1
                                    val picker = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                        val visible = loaded.messages.organizedConversationTurns().filterNot(::isHiddenTimelineMessage)
                                        val anchor = listMessageIndex(visible.size, top) ?: visible.lastIndex
                                        val index = visible.take(anchor + 1).count { it.isPromptTurn() } - 1
                                        shareTurns(loaded.messages, loaded.isGenerating || loaded.remoteRunning) to index
                                    }
                                    if (vm.chartNamespace() == shareOwner) {
                                        sharePicker = SharePickerState(picker.first, picker.second)
                                        shareFormatSheet = true
                                    }
                                } else {
                                    vm.olderHistory.value.error?.let { error ->
                                        android.widget.Toast.makeText(
                                            context, error.localizedMessage(language), android.widget.Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }
                            } finally {
                                preparingShare = false
                            }
                        }
                    }
                },
                onArchive = { confirmArchive = true },
                subtitle = if (botOrigin != null || (workspace != null &&
                    (localDraft || workspaceProjects.any { it.id != com.hermes.client.ui.sessions.DEFAULT_PROJECT_ID }))) {
                    {
                        // Project · branch beneath the title: the workspace this chat's tools run in,
                        // and the door to change it. Only profiles that have projects at all get the
                        // project controls — plain chats still show their role beneath the title (HG-261).
                        val ws = workspace
                        val origin = botOrigin
                        if (origin != null) {
                            // A channel conversation says where it came from and who is on the other
                            // end. It takes the workspace row's place rather than a banner of its own:
                            // this is identity, not an alert, and the full-width slot below belongs to
                            // connection state, which must stay the loudest thing on the screen.
                            Text(
                                com.hermes.client.ui.sessions.botOriginLabel(
                                    origin.displayName, origin.chatType, origin.source, language,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else if (ws != null && (localDraft || workspaceProjects.any { it.id != com.hermes.client.ui.sessions.DEFAULT_PROJECT_ID })) {
                            WorkspaceSubtitle(
                                projectLabel = ws.projectLabel,
                                branch = ws.branch,
                                enabled = !state.isGenerating,
                                onClick = { projectSheetOpen = true },
                                compact = !newChatGreetingVisible(isNewSession, state.messages.size, state.isGenerating),
                            )
                        }
                    }
                } else null,
            )
        },
        bottomBar = {
            // While search is open the composer is gone (HG-46): it cannot be used from here, and
            // a full-width input under a list you are stepping through is mostly a way to tap the
            // wrong thing. Its INSET job survives it, though — the search field raises the same
            // keyboard, and with nothing consuming that inset the transcript would run underneath
            // it. So the bar keeps its height and gives up its content.
            if (searchOpen) {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
                )
                return@Scaffold
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (remoteOnly) {
                    RemoteRunLabel(language)
                }
                // HG-38: the chips all arrive at once when the last conversation is rendered, so
                // this line is the only thing saying work is in flight. Sits above the chip row,
                // where the chips it is promising will appear.
                if (editingUnsentId != null) {
                    composerRecoveryError?.let {
                        Text(it.localizedMessage(language), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    UnsentEditingNotice(onCancel = {
                        vm.cancelUnsentEdit()
                        draft = ""
                    })
                }
                if (attachingSessions > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        com.hermes.client.ui.components.LoadingDots(size = 16.dp)
                        Text(
                            localized(language, "正在生成 $attachingSessions 份对话记录…", "Preparing $attachingSessions transcripts…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                if (state.pendingAttachments.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.pendingAttachments, key = { it.id }) { a ->
                            if (a.kind == AttachmentKind.IMAGE) {
                                val thumb by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, a.contentKey) {
                                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        decodeSampled(ImageSource.Bytes(a.contentKey, a.bytes), reqPx = 200)
                                    }
                                }
                                Box(Modifier.size(58.dp)) {
                                    val bmp = thumb
                                    // The chip is the primary target and opens a preview: picking a
                                    // photo and then not being able to check which one it was is
                                    // what HG-35 complained about first.
                                    val openPreview = Modifier
                                        .size(58.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(
                                            onClickLabel = localized(language, "查看图片", "View image"),
                                        ) {
                                            viewerOwner = PENDING_VIEWER_OWNER
                                            viewerImageId = a.id
                                        }
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp,
                                            contentDescription = localized(language, "待发送图片", "Image ready to send"),
                                            modifier = openPreview,
                                            contentScale = ContentScale.Crop,
                                        )
                                    } else {
                                        Box(openPreview.background(MaterialTheme.colorScheme.surfaceVariant))
                                    }
                                    // 24dp disc, 32dp target. The two cannot both reach 48dp on a
                                    // 58dp chip; DESIGN.md §5.7 allows the badge to stay small
                                    // because Remove also exists at 46dp inside the preview.
                                    Box(
                                        Modifier.align(Alignment.TopEnd).size(32.dp)
                                            .clickable { vm.removeAttachment(a.id) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            Modifier.padding(2.dp).size(24.dp)
                                                .clip(androidx.compose.foundation.shape.CircleShape)
                                                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                localized(language, "移除附件", "Remove attachment"),
                                                tint = androidx.compose.ui.graphics.Color.White,
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.width(190.dp).height(58.dp),
                                ) {
                                    Row(
                                        Modifier.padding(start = 12.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Rounded.InsertDriveFile, contentDescription = null)
                                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                            Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                                            Text(attachmentSizeLabel(a.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(onClick = { vm.removeAttachment(a.id) }, modifier = Modifier.size(36.dp)) {
                                            Icon(Icons.Rounded.Close, localized(language, "移除文件", "Remove file"), modifier = Modifier.size(17.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (voiceNotice.isNotBlank()) Text(voiceNotice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                voiceProblem?.let { Text(it.localizedMessage(language), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp)) }
                pendingVoice?.let { saved ->
                    VoiceRecoveryCard(
                        recording = saved, recovered = recoveredVoice, language = language,
                        busy = voiceStorageBusy || voiceSession != null,
                        canSend = connected && sessionWritable && !state.isGenerating && !saved.limited,
                        onRetry = { beginVoice(saved, retrySend = true) },
                        onTranscribe = {
                            if (saved.text == null) beginVoice(saved)
                            else {
                                voiceStorageBusy = true
                                voiceScope.launch {
                                    try {
                                        if (draft != saved.text) draft = if (draft == saved.baseText) saved.text else appendDictation(draft, saved.text)
                                        vm.persistVoiceDraft(draft)
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { voiceStore.remove(saved.id) }
                                        pendingVoice = null; voiceMode = false; composerFocused = true
                                    } catch (_: Exception) { voiceProblem = AppError(AppErrorCode.VOICE_STORAGE_FAILED, retryable = true) }
                                    finally { voiceStorageBusy = false }
                                }
                            }
                        },
                        onDiscard = {
                            voiceStorageBusy = true
                            voiceScope.launch {
                                try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { voiceStore.remove(saved.id) }; pendingVoice = null; voiceProblem = null; voiceNotice = "" }
                                catch (_: Exception) { voiceProblem = AppError(AppErrorCode.VOICE_STORAGE_FAILED, retryable = true) }
                                finally { voiceStorageBusy = false }
                            }
                        },
                    )
                }
                if (queued.messages.isNotEmpty() && sessionWritable) {
                    QueuedChatBar(queued, connected, sessionId, language, vm::forceQueuedMessage, vm::removeQueuedMessage, vm::resumeQueuedMessages)
                }
                ComposerSurface(
                    expanded = sessionWritable && composerFocused,
                    modifier = Modifier.fillMaxWidth().heightIn(
                        min = when {
                            !sessionWritable -> 84.dp
                            composerFocused -> 126.dp
                            else -> 60.dp
                        },
                    ),
                ) {
                    if (!sessionWritable) {
                        SessionOwnershipComposer(
                            language = language,
                            refreshing = refreshingConversation,
                            onRetry = { vm.refreshCurrentConversation() },
                        )
                    } else if (voiceMode) {
                        VoiceComposerBar(
                            language = language,
                            holdLabel = localized(language, if (voiceHeld) "松开发送" else "按住说话", if (voiceHeld) "Release to send" else "Hold to talk"),
                            holdEnabled = voiceHeld || (!draftBusy && connected && !state.isGenerating && !voiceWaiting && !voiceStorageBusy && voiceRecoveryLoaded && pendingVoice == null &&
                                preparingAttachments == 0 && attachingSessions == 0),
                            keyboardEnabled = !voiceHeld && !voiceWaiting,
                            sessionWritable = sessionWritable,
                            isGenerating = state.isGenerating,
                            targets = voiceTargets,
                            onKeyboard = {
                                voiceSession?.cancel()
                                voiceSession = null
                                voiceHeld = false
                                voiceWaiting = false
                                voiceMode = false
                            },
                            onDown = { beginVoice() },
                            onZone = { voiceZone = it },
                            onRelease = { releaseVoice(it) },
                            onAdd = { showAttachSheet = true },
                            onStop = stopGeneration,
                            showRemoteStop = showRemoteStop,
                        )
                    } else if (composerFocused) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                readOnly = draftBusy || !sessionWritable || messageActionBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .onFocusChanged { if (it.isFocused) composerFocused = true },
                                placeholder = {
                                    Text(
                                        localized(language, "输入消息…", "Type a message…"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                },
                                // Height grows with CONTENT, not with focus: a pre-reserved second line
                                // made the composer jump a full row the moment it was tapped.
                                minLines = 1,
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                    disabledBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                ),
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(onClick = { enterVoiceMode() }, enabled = sessionWritable && !draftBusy) {
                                    Icon(Icons.Rounded.Mic, contentDescription = localized(language, "切换语音输入", "Switch to voice input"), modifier = Modifier.size(24.dp))
                                }
                                // Model chip. Layout contract (real-device regression: a long
                                // model name once pushed the send/attach buttons off-screen):
                                // the unweighted mic/attach/send are measured first at intrinsic
                                // size and can never be squeezed; this weighted Box is measured
                                // LAST and hands the chip only the leftover width — a long name
                                // ellipsizes instead of displacing the controls. The override
                                // state lives in the sheet's summary strip, not on the chip.
                                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    Surface(
                                        onClick = { modelSheetOpen = true },
                                        enabled = sessionWritable,
                                        color = androidx.compose.ui.graphics.Color.Transparent,
                                        shape = RoundedCornerShape(18.dp),
                                    ) {
                                        Row(
                                            Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            // Chip text: model plus this chat's reasoning effort
                                            // ("fable-5 · 高"). Local drafts expose their read state
                                            // rather than claiming an unknown default is known.
                                            val reasoningEffort by vm.reasoningEffort.collectAsStateWithLifecycle()
                                            val effortSuffix = com.hermes.client.ui.models.reasoningLabel(reasoningEffort)
                                                ?.let { " · " + it.resolve(language) } ?: ""
                                            Text(
                                                modelChipLabel(
                                                    currentModel, effortSuffix, botOrigin != null, language,
                                                    isLocalDraft = localDraft, defaultModelLoading = draftModelRead.loading,
                                                ),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (currentModel.isNullOrBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                                                else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            Icon(
                                                Icons.Rounded.ArrowDropDown,
                                                contentDescription = localized(language, "切换模型", "Switch model"),
                                                modifier = Modifier.size(20.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                                IconButton(onClick = { showAttachSheet = true }, enabled = sessionWritable && !draftBusy) {
                                    Icon(Icons.Rounded.Add, contentDescription = localized(language, "添加内容", "Add content"), modifier = Modifier.size(28.dp))
                                }
                                if (showRemoteStop) RemoteStopIndicator(language)
                                else ComposerActionButton(
                                    isStop = showStop,
                                    enabled = (showStop && !queued.stopping) || canSend,
                                    language = language,
                                    onClick = if (showStop) stopGeneration else ({ submit() }),
                                    queueing = state.isGenerating || queued.messages.isNotEmpty(),
                                )
                            }
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { enterVoiceMode() }, enabled = sessionWritable && !draftBusy) {
                                Icon(Icons.Rounded.Mic, contentDescription = localized(language, "切换语音输入", "Switch to voice input"), modifier = Modifier.size(24.dp))
                            }
                            ChatDraftField(
                                draft, { draft = it }, draftBusy || !sessionWritable,
                                Modifier.weight(1f).focusRequester(focusRequester)
                                    .onFocusChanged { if (it.isFocused) composerFocused = true },
                                onSend = { submit() },
                            )
                            when {
                                showStop -> ComposerActionButton(
                                    isStop = true, enabled = !queued.stopping, language = language, onClick = stopGeneration,
                                )
                                hasOutgoingContent -> ComposerActionButton(
                                    isStop = false, enabled = canSend, language = language, onClick = { submit() },
                                    queueing = state.isGenerating || queued.messages.isNotEmpty(),
                                )
                                else -> {
                                    IconButton(onClick = { showAttachSheet = true }, enabled = sessionWritable && !draftBusy) {
                                        Icon(Icons.Rounded.Add, contentDescription = localized(language, "添加内容", "Add content"), modifier = Modifier.size(28.dp))
                                    }
                                    if (showRemoteStop) RemoteStopIndicator(language)
                                }
                            }
                        }
                    }
                }
                Text(
                    localized(language, "内容由 AI 生成", "AI-generated content"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
            }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            bannerState?.let { banner ->
                ConnectionBanner(banner, onRetry = { vm.reconnect() })
            } ?: recoveryNotice?.let { ConnectionRecoveryBanner(it) }
            // Parked clarify: a slim strip that reopens the decision card.
            if (state.pendingClarify != null && clarifyCollapsed) {
                Surface(
                    onClick = { clarifyCollapsed = false },
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            localized(language, "Hermes 在等你的回答", "Hermes is waiting for your answer"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            localized(language, "继续回答", "Answer"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (slashMatches.isNotEmpty()) {
                // Typing "/" turns the message area into a full, scrollable command picker.
                Text(
                    localized(language, "命令", "COMMANDS"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                )
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(slashMatches) { (name, desc) ->
                        val cmd = if (name.startsWith("/")) name else "/$name"
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(cmd) },
                            supportingContent = { if (desc.isNotBlank()) Text(desc) },
                            modifier = Modifier.clickable { draft = "$cmd " },
                        )
                    }
                }
            } else if (showPath) {
                Text(
                    localized(language, "附件 / 提及", "ATTACH / MENTION"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                )
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(pathItems) { item ->
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(item.display) },
                            supportingContent = { if (item.meta.isNotBlank()) Text(item.meta) },
                            modifier = Modifier.clickable { insertAt(item.text) },
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalHistoryFullRowLoader provides { locator -> vm.fullHistoryRow(locator) },
                    ) {
                    ChatMessageList(
                        state = state,
                        outputHapticConfig = outputHaptics.config,
                        outputHapticsEnabled = outputHaptics.feedbackEnabled && !outputHapticsStopped &&
                            state.pendingApproval == null && state.pendingClarify == null &&
                            !projectSheetOpen && !modelSheetOpen && fullscreenTableRaw == null && fullscreenPreviewPath == null &&
                            viewerOwner == null && editAttachmentId == null && !showPromptSheet &&
                            !showAttachSheet && !showPhotoGallery && !confirmArchive,
                        isNewSession = isNewSession,
                        sessionId = sessionId,
                        listState = listState,
                        highlightIndex = highlightIndex,
                        searchContext = chatSearchContext,
                        searchOpen = searchOpen,
                        olderHistory = olderHistory,
                        historyChanged = historyChanged,
                        onRetryReply = { vm.refreshCurrentConversation() },
                        onLoadOlder = { vm.loadOlderHistory() },
                        onRetryOlder = { vm.retryOlderHistory() },
                        onPromptListOpened = { vm.loadEntireHistoryInBackground() },
                        onArtifactsOpened = { if (state.historyLoaded) vm.loadEntireHistoryInBackground() else vm.refreshCurrentConversation() },
                        scrollToBottomTick = sendToBottomTick,
                        openPromptListTick = promptListTick,
                        openArtifactsTick = artifactsTick,
                        artifactScope = vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId),
                        viewportController = viewportController,
                        isGenerating = state.isGenerating,
                        onEditResend = { editUnsent(it) },
                        onRetrySend = { if (editingUnsentId == it) editUnsent(it) else vm.retrySend(it) },
                        onCheckDelivery = vm::checkMessageDelivery,
                        onRemoveUnknownNotice = vm::removeUnknownNotice,
                        deliveryRecovery = deliveryRecovery,
                        onDiscardSend = {
                            if (vm.sendErrorCode(it) == AppErrorCode.UNSENT_ATTACHMENTS_LOST) vm.discardFailedSend(it)
                            else editUnsent(it, withdraw = true)
                        },
                        sendDiagnosticFor = { vm.sendDiagnostic(it) },
                        sendErrorCodeFor = { vm.sendErrorCode(it) },
                        onRegenerate = { vm.regenerate() },
                        onRetryWithModel = {
                            retryAfterModelSwitch = true
                            modelSheetOpen = true
                        },
                        onOpenTableFullscreen = { fullscreenTableRaw = it },
                        isSpeaking = speaking,
                        onReadAloud = { vm.readAloud(it) },
                        onStopReading = { vm.stopReading() },
                        onOpenImage = { messageId, image ->
                            viewerOwner = messageId
                            viewerImageId = image.id
                        },
                        onFileOpen = { handleFile(it, share = false) },
                        onFileShare = { handleFile(it, share = true) },
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                        onBlankAreaTap = {
                            if (composerFocused) {
                                composerFocused = false
                                focusManager.clearFocus()
                            }
                        },
                    )
                    }
                    // New-session greeting overlay: visible only while nothing has been said,
                    // fades out 150ms with the first message. Display-only — the composer keeps
                    // every control exactly where it already is.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = newChatGreetingVisible(isNewSession, state.messages.size, state.isGenerating),
                        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150)),
                        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)),
                    ) {
                        val identities = com.hermes.client.ui.components.LocalProfileIdentities.current
                        val reasoningEffort by vm.reasoningEffort.collectAsStateWithLifecycle()
                        val effortSuffix = com.hermes.client.ui.models.reasoningLabel(reasoningEffort)
                            ?.let { " · " + it.resolve(language) } ?: ""
                        NewChatGreeting(
                            profile = ownerProfile,
                            identityName = if (localDraft) com.hermes.client.ui.components.roleLabel(ownerProfile) else identities[ownerProfile]?.displayName,
                            modelLabel = modelChipLabel(currentModel, effortSuffix, isBot = false, language = language,
                                isLocalDraft = localDraft, defaultModelLoading = draftModelRead.loading),
                            connection = connState,
                            imeVisible = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0,
                            roleSwitch = draftRoleSwitch,
                            hourOfDay = greetingHourOfDay,
                        )
                    }
                    }
                }
            }
        }
    }
        if (voiceHeld || voiceWaiting) {
            VoiceRecordingOverlay(
                language = language,
                held = voiceHeld,
                waiting = voiceWaiting,
                transcript = listOf(voiceTranscript, voiceNotice).filter { it.isNotBlank() }.joinToString("\n"),
                cancelZone = voiceZone == VoiceReleaseAction.CANCEL,
                editZone = voiceZone == VoiceReleaseAction.EDIT,
                elapsedMs = voiceElapsedMs,
                onDismissWaiting = { settleWaiting(notify = false) },
                onTargetsMeasured = { voiceTargets = it },
            )
        }
    }
    }

    state.pendingApproval?.let { req ->
        ApprovalSheet(
            req = req,
            onRespond = { vm.respondApproval(it) },
            onDismiss = { /* keep pending: do nothing until the user chooses */ },
        )
    }

    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            sheetState = com.hermes.client.ui.components.hermesSheetState(),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Text(
                localized(language, "添加内容", "Add content"),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AttachmentActionCard(
                    icon = Icons.Rounded.PhotoCamera,
                    label = localized(language, "拍照", "Camera"),
                    modifier = Modifier.weight(1f),
                    onClick = { showAttachSheet = false; launchCamera() },
                )
                AttachmentActionCard(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = localized(language, "照片", "Photos"),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showAttachSheet = false
                        launchGallery()
                    },
                )
                AttachmentActionCard(
                    icon = Icons.Rounded.InsertDriveFile,
                    label = localized(language, "手机文件", "Files"),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showAttachSheet = false
                        pickFiles.launch(arrayOf(
                            "image/*",
                            "application/pdf",
                            "text/*",
                            "application/json",
                            "application/msword",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.ms-excel",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "application/vnd.ms-powerpoint",
                            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                            "audio/*",
                            "video/*",
                            "application/zip",
                            "application/octet-stream",
                        ))
                    },
                )
            }
            ListItem(
                headlineContent = { Text(localized(language, "常用提示", "Saved prompts"), style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text(localized(language, "插入已经保存的提示词", "Insert a saved prompt")) },
                leadingContent = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, contentDescription = null) },
                modifier = Modifier.clickable {
                    showAttachSheet = false
                    showPromptSheet = true
                }.padding(horizontal = 8.dp),
            )
            // A row, not a fourth tile: the three tiles above are all "take a file off this phone",
            // while this and 常用提示 are "pick something the system already has" (HG-38).
            ListItem(
                headlineContent = { Text(localized(language, "添加会话", "Add conversations"), style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text(localized(language, "把已有对话转成 Markdown 一起发出", "Send existing conversations along as Markdown")) },
                leadingContent = { Icon(Icons.Rounded.Forum, contentDescription = null) },
                modifier = Modifier.clickable {
                    showAttachSheet = false
                    showSessionPicker = true
                }.padding(horizontal = 8.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSessionPicker) {
        com.hermes.client.ui.sessions.SessionPickerDialog(
            mode = com.hermes.client.ui.sessions.SessionPickerMode.Reference(
                remainingAttachmentSlots(state.pendingAttachments.size),
            ),
            excludeSessionId = sessionId,
            onCancel = { showSessionPicker = false },
            onPicked = { picked ->
                showSessionPicker = false
                vm.attachSessions(picked)
            },
        )
    }

    if (showPhotoGallery) {
        PhotoGalleryDialog(
            selectionCap = remainingAttachmentSlots(state.pendingAttachments.size),
            accessRevision = galleryAccessRevision,
            permissionDenied = galleryPermissionDenied,
            limitedAccess = galleryHasAnyAccess() && !galleryHasFullAccess(),
            onCancel = { showPhotoGallery = false },
            onConfirm = { uris ->
                showPhotoGallery = false
                stagePhotoUrisInOrder(uris)
            },
            onRequestAccess = { requestGalleryAccess() },
            onOpenSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                )
            },
            onChooseFiles = {
                showPhotoGallery = false
                pickFiles.launch(arrayOf("image/*"))
            },
        )
    }

    if (showCameraPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showCameraPermissionDialog = false },
            title = { Text(localized(language, "需要相机权限", "Camera permission required")) },
            text = {
                Text(
                    localized(
                        language,
                        "拍照需要使用相机权限。请在系统设置中允许相机权限，然后重新点击拍照。",
                        "Taking a photo requires camera access. Allow it in system settings, then try again.",
                    ),
                )
            },
            dismissButton = {
                TextButton(onClick = { showCameraPermissionDialog = false }) {
                    Text(localized(language, "取消", "Cancel"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCameraPermissionDialog = false
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }.onFailure { showAttachmentError(null) }
                    },
                ) { Text(localized(language, "打开设置", "Open settings")) }
            },
        )
    }

    if (microphonePermissionDialog) {
        AlertDialog(
            onDismissRequest = { microphonePermissionDialog = false },
            title = { Text(localized(language, "需要麦克风权限", "Microphone permission required")) },
            text = { Text(AppError(AppErrorCode.MICROPHONE_PERMISSION_REQUIRED, retryable = true).localizedMessage(language)) },
            dismissButton = {
                TextButton(onClick = { microphonePermissionDialog = false }) {
                    Text(localized(language, "取消", "Cancel"))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    microphonePermissionDialog = false
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                        )
                    }
                }) { Text(localized(language, "打开设置", "Open settings")) }
            },
        )
    }

    state.pendingClarify?.let { req ->
        if (!clarifyCollapsed) {
            com.hermes.client.ui.chat.ClarifySheet(
                request = req,
                onAnswer = { vm.clarify(it) },
                onSkip = { vm.skipClarify() },
                onCollapse = { clarifyCollapsed = true },
            )
        }
    }

    LaunchedEffect(modelSheetOpen) {
        if (modelSheetOpen) {
            vm.ensureProviders()
            vm.refreshReasoning()
        }
    }
    // Resolved from state every frame rather than captured on open, so a hydration that completes
    // while the viewer is up simply appears, and a deletion that empties the list closes it.
    val viewerItems = remember(viewerOwner, viewerImageId, state.messages, state.pendingAttachments) {
        when (val owner = viewerOwner) {
            null -> emptyList()
            PENDING_VIEWER_OWNER -> state.pendingAttachments
                .filter { it.kind == AttachmentKind.IMAGE }
                .map { ImageViewerItem(it.id, ImageSource.Bytes(it.contentKey, it.bytes)) }
            else -> transcriptViewerItems(state.messages, owner, viewerImageId)
        }
    }
    val closeViewer = {
        val wasTranscript = viewerOwner != null && viewerOwner != PENDING_VIEWER_OWNER
        viewerOwner = null
        viewerImageId = null
        // Only the transcript viewer froze the list; the composer strip never moved it.
        if (wasTranscript) viewportController.requestHeldRestore()
    }
    LaunchedEffect(viewerOwner, viewerItems.isEmpty()) {
        // Pending bytes do not survive process death, so a restored viewer that resolves to nothing
        // closes itself instead of showing an empty pager.
        if (viewerOwner != null && viewerItems.isEmpty()) closeViewer()
    }
    LaunchedEffect(viewerOwner, viewerImageId) {
        // The bubble holds a downscaled preview (HG-115); fullscreen owes the real picture. Asked
        // for on open and on every page turn, so only the images actually looked at are fetched.
        // The preview stays on screen until the original lands — a picture that sharpens beats a
        // spinner over one we already have.
        if (viewerOwner != null && viewerOwner != PENDING_VIEWER_OWNER) {
            viewerImageId?.let(vm::ensureFullSizeImage)
        }
    }
    // The editor only ever works on a staged attachment: a sent image has been uploaded and has
    // nowhere to go back to, and "annotate and resend" is a separate feature.
    val editTarget = remember(editAttachmentId, state.pendingAttachments) {
        editAttachmentId?.let { id -> state.pendingAttachments.firstOrNull { it.id == id } }
    }
    LaunchedEffect(editAttachmentId, editTarget) {
        // The chip can be removed while the editor is open.
        if (editAttachmentId != null && editTarget == null) editAttachmentId = null
    }
    editTarget?.let { target ->
        com.hermes.client.ui.chat.imageedit.ImageEditorDialog(
            sourceBytes = target.bytes,
            onCancel = { editAttachmentId = null },
            onDone = { result ->
                editAttachmentId = null
                when (result) {
                    // Nothing changed, so the original bytes are kept byte-for-byte rather than
                    // being re-encoded and quietly downscaled.
                    is com.hermes.client.ui.chat.imageedit.ImageEditResult.Unchanged -> Unit
                    is com.hermes.client.ui.chat.imageedit.ImageEditResult.Failed ->
                        showAttachmentError(result.error.localizedMessage(language))
                    is com.hermes.client.ui.chat.imageedit.ImageEditResult.Edited -> {
                        val encoded = runCatching {
                            encodeUnderCap(result.bitmap, target.name, recycle = true)
                        }.getOrNull()
                        if (encoded == null) {
                            showAttachmentError(
                                AppError(AppErrorCode.IMAGE_EDIT_SAVE_FAILED, retryable = true)
                                    .localizedMessage(language),
                            )
                        } else {
                            // Same id, so the chip keeps its place in the strip and the upload order
                            // the user arranged is preserved.
                            vm.replaceAttachment(
                                target.id,
                                encoded.bytes,
                                encoded.mimeType,
                                editedAttachmentName(target.name),
                            )
                        }
                    }
                }
            },
        )
    }

    if (viewerOwner != null && viewerItems.isNotEmpty()) {
        ImageViewer(
            items = viewerItems,
            currentId = viewerImageId,
            chrome = if (viewerOwner == PENDING_VIEWER_OWNER) {
                ImageViewerChrome.Pending(
                    onEdit = { id -> closeViewer(); editAttachmentId = id },
                    onDelete = { id ->
                        val index = viewerItems.indexOfFirst { it.id == id }
                        val next = neighbourAfterRemoval(viewerItems, index)
                        vm.removeAttachment(id)
                        if (next == null) closeViewer() else viewerImageId = next.id
                    },
                )
            } else {
                ImageViewerChrome.Sent(
                    onSave = ::saveImage,
                    onSaveAs = ::saveImageAs,
                    onShare = ::shareImage,
                    savingImageId = savingImageId,
                )
            },
            onPageChange = { viewerImageId = it },
            onDismiss = closeViewer,
        )
    }

    fullscreenTableRaw?.let { raw ->
        androidx.compose.runtime.CompositionLocalProvider(LocalTableChartScope provides chartScope) {
        com.hermes.client.ui.chat.TableFullscreenDialog(
            raw = raw,
            chart = fullscreenTableKey?.let { chartScope.get(raw, fullscreenTableIdentity, it) },
            onDismiss = {
                fullscreenTableRaw = null
                viewportController.requestHeldRestore()
            },
        )
        }
    }

    fullscreenPreviewPath?.let { path ->
        InlinePreviewFullscreenDialog(path = path, host = previewHost, onDismiss = {
            fullscreenPreviewPath = null
            viewportController.requestHeldRestore()
        })
    }

    if (modelSheetOpen) {
        val providersLoading by vm.providersLoading.collectAsStateWithLifecycle()
        val providersError by vm.providersError.collectAsStateWithLifecycle()
        val catalogRefreshing by vm.catalogRefreshing.collectAsStateWithLifecycle()
        val modelOverridden by vm.sessionModelOverridden.collectAsStateWithLifecycle()
        val defaultModel by vm.defaultModel.collectAsStateWithLifecycle()
        val defaultProvider by vm.defaultProvider.collectAsStateWithLifecycle()
        val sheetReasoning by vm.reasoningEffort.collectAsStateWithLifecycle()
        val reasoningPending by vm.reasoningPending.collectAsStateWithLifecycle()
        val reasoningPresets by vm.reasoningPresetMap.collectAsStateWithLifecycle()
        val syncState = vm.modelSync?.state?.collectAsStateWithLifecycle()?.value
        val scopeForInstance = androidx.compose.runtime.rememberCoroutineScope()
        val instanceState = vm.instanceModels?.state?.collectAsStateWithLifecycle()?.value
        // The session's provider may be unknown (old metadata); resolve it from the catalog so
        // the current row/group can be marked.
        val resolvedCurrentProvider = if (localDraft) currentProvider else com.hermes.client.ui.models.resolveModelProvider(
            providers, currentProvider, currentModel,
        )
        // Collapsible groups: null until the user touches a header, meaning "auto" — favorites
        // pinned open, the current group open, everything else collapsed to one scannable line.
        var expandedGroups by remember(sessionId) { mutableStateOf<Set<String>?>(null) }
        val effectiveExpanded = expandedGroups ?: setOfNotNull(resolvedCurrentProvider)
        val groups = com.hermes.client.ui.models.modelSelectorGroups(
            providers = providers, favorites = favorites,
            currentProvider = resolvedCurrentProvider, currentModel = currentModel,
            expandedGroups = effectiveExpanded,
            presets = reasoningPresets,
            includeUnavailable = syncState?.useCloud == true,
            hidden = { p, m -> instanceState?.takeIf { it.active }?.snapshot?.hidden(p,m) == true },
            showHidden = instanceState?.showHidden == true,
        )
        val recents by vm.recentModels.collectAsStateWithLifecycle()
        // Provider display names come from the live catalogue, never from what was stored.
        val recentChips = recents.filter { instanceState?.takeIf { s -> s.active }?.snapshot?.hidden(it.provider,it.model) != true }.map { r ->
            r.copy(providerLabel = providers.firstOrNull { it.slug == r.provider }?.name ?: r.provider)
        }
        val currentSummary = currentModel?.takeIf { it.isNotBlank() }?.let { model ->
            com.hermes.client.ui.models.CurrentModelSummary(
                model = model,
                provider = providers.firstOrNull { it.slug == resolvedCurrentProvider }?.name
                    ?: resolvedCurrentProvider,
                badgeText = localized(language, "当前使用", "In use"),
                scopeText = if (modelOverridden) {
                    val default = defaultModel
                    if (default != null) localized(language, "此对话覆盖（默认是 $default）", "This chat override (default: $default)")
                    else localized(language, "此对话覆盖", "This chat override")
                } else localized(language, "跟随默认", "Following default"),
                showRestore = modelOverridden && defaultModel != null && vm.hasRestoreProvider(defaultProvider),
            )
        }
        com.hermes.client.ui.models.ModelSelectorSheet(
            groups = groups,
            syncPanel = {
                if (localDraft) DraftModelReadStatus(draftModelRead, onRetry = { vm.refreshDraftModel() })
                com.hermes.client.ui.models.InstanceModelSyncPanel(vm.instanceModels, vm::legacyModels, vm.modelSync, resolvedCurrentProvider, currentModel)
            },
            favoriteBlocked = { p, m -> if (instanceState?.active == true) instanceState.blocked() else syncState?.let { it.useCloud && it.blocked(p, m, "favorite") } == true },
            onToggleHidden = vm.instanceModels?.takeIf { instanceState?.active == true }?.let { remote ->
                { p, m, value -> scopeForInstance.launch { remote.set(p,m,"hidden",value,expectedOwner=instanceState?.owner.orEmpty()) }; Unit }
            },
            onToggleFavorite = vm::toggleFavorite,
            onSelect = { p, m ->
                vm.onSelectFromSheet(p, m) {
                    modelSheetOpen = false
                    if (retryAfterModelSwitch) {
                        retryAfterModelSwitch = false
                        vm.regenerate()
                    }
                }
            },
            onToggleGroup = { slug ->
                expandedGroups = if (slug in effectiveExpanded) effectiveExpanded - slug else effectiveExpanded + slug
            },
            pendingKey = modelSheet.pendingKey,
            error = modelSheet.error?.localizedMessage(language),
            notice = when (modelSheet.notice) {
                ChatViewModel.ModelSheetNotice.DEFERRED -> localized(
                    language, "已排队：下一次发送消息时将尝试切换，请在发送后查看当前模型。",
                    "Queued: Hermes will try to switch on the next message. Check the current model after sending.",
                )
                ChatViewModel.ModelSheetNotice.WARNING -> localized(
                    language, "模型已切换，但 Hermes 返回了提醒。请确认模型可以正常使用。",
                    "Model switched, but Hermes returned a warning. Check that the model works.",
                )
                null -> null
            },
            onDismiss = {
                modelSheetOpen = false
                retryAfterModelSwitch = false
                vm.dismissModelConfirmation()
            },
            onRefresh = { vm.ensureProviders(force = true) },
            refreshing = catalogRefreshing || (localDraft && draftModelRead.loading),
            currentSummary = currentSummary,
            onRestoreDefault = { vm.restoreDefaultModel { modelSheetOpen = false } },
            recents = recentChips,
            reasoningEffort = sheetReasoning,
            onSelectReasoning = vm::setReasoning,
            reasoningPending = reasoningPending || (syncState?.let { s -> s.useCloud && resolvedCurrentProvider != null && currentModel != null && s.blocked(resolvedCurrentProvider, currentModel.orEmpty(), "reasoningPreset") } == true),
            listLoading = providersLoading,
            listError = providersError,
            onRetryLoad = { vm.ensureProviders(force = true) },
        )
    }

    modelSheet.confirmation?.let { selection ->
        AlertDialog(
            onDismissRequest = vm::dismissModelConfirmation,
            title = { Text(localized(language, "确认切换模型", "Confirm model switch")) },
            text = { Text(localized(
                language,
                "${selection.model} 可能产生较高费用。确认后将仅为此对话切换。",
                "${selection.model} may incur higher costs. Confirm to switch this conversation only.",
            )) },
            dismissButton = {
                TextButton(onClick = vm::dismissModelConfirmation) {
                    Text(localized(language, "取消", "Cancel"))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.confirmModelSelection {
                        modelSheetOpen = false
                        if (selection.restoreDefault) retryAfterModelSwitch = false
                        else if (retryAfterModelSwitch) {
                            retryAfterModelSwitch = false
                            vm.regenerate()
                        }
                    }
                }) { Text(localized(language, "继续切换", "Switch model")) }
            },
        )
    }

    if (confirmArchive) {
        val feedback = com.hermes.client.ui.sessions.rememberSessionActionFeedback(vm.workspaceUiKey(sessionId, ownerProfile, sessionDeviceId))
        com.hermes.client.ui.sessions.SessionActionDialog(
            feedback = feedback,
            title = localized(language, "归档这个对话？", "Archive this conversation?"),
            action = localized(language, "归档", "Archive"),
            pendingLabel = localized(language, "归档中…", "Archiving…"),
            onDismiss = { confirmArchive = false },
            onConfirm = {
                feedback.submit(vm::archiveCurrentSession) {
                    confirmArchive = false
                    android.widget.Toast.makeText(
                        context, localized(language, "已归档", "Archived"), android.widget.Toast.LENGTH_SHORT,
                    ).show()
                    onMenu()
                }
            },
            onRefresh = { exportScope.launch { vm.recoverForForeground() } },
        ) {
            Text(localized(language,
                "归档后它会从会话列表移到「已归档」，随时可以恢复。",
                "It moves out of your conversation list into 已归档, and you can restore it any time.",
            ))
        }
    }

    if (botNoticeOpen) {
        val origin = botOrigin
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                pendingVoiceText?.let { draft = appendDictation(draft, it); voiceMode = false }
                pendingVoiceText = null
                botNoticeOpen = false
            },
            title = { Text(com.hermes.client.ui.sessions.botSendNoticeTitle(origin?.source, language)) },
            text = { Text(com.hermes.client.ui.sessions.botSendNoticeBody(origin?.source, language)) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        vm.acknowledgeBotNotice()
                        botNoticeOpen = false
                        // botNoticeNeeded has not recomposed yet, so go straight to the send
                        // rather than back through submit()'s gate.
                        val spoken = pendingVoiceText
                        if (spoken != null) {
                            submitVoice(spoken)
                            pendingVoiceText = null
                        } else {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            submitTyped()
                        }
                    },
                ) { Text(localized(language, "知道了，发送", "Got it, send")) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        pendingVoiceText?.let { draft = appendDictation(draft, it); voiceMode = false }
                        pendingVoiceText = null
                        botNoticeOpen = false
                    },
                ) { Text(localized(language, "取消", "Cancel")) }
            },
        )
    }

    // ── 分享对话: format first, then destination (HG-40, docs/SESSION_EXCHANGE_REQUIREMENTS.md §6).
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val activePicker = sharePicker
    val excerpt = activePicker?.selection
    val exportTitle = if (excerpt == null) sessionTitle else localized(language, "对话摘录", "Chat excerpt")
    val exportMessages = excerpt?.messages ?: state.messages
    fun shareCurrent(): Boolean {
        val latest = vm.state.value
        return shareOwner == vm.chartNamespace() && activePicker != null && sharePicker === activePicker && activePicker.selection === excerpt &&
            (excerpt == null || (latest.historyError == null && vm.olderHistory.value.error == null &&
                excerpt.matches(latest.messages, latest.isGenerating || latest.remoteRunning)))
    }
    fun validateShare(): Boolean {
        if (shareCurrent()) return true
        android.widget.Toast.makeText(context, com.hermes.client.data.error.AppError(
            com.hermes.client.data.error.AppErrorCode.HISTORY_INCOMPLETE, retryable = true,
        ).localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
        shareFormatSheet = false
        if (sharePicker === activePicker) sharePicker = null
        return false
    }
    var linkStarted by remember(shareOwner) { mutableStateOf(false) }
    if (shareFormatSheet || linkStarted) {
        val linkVm: TranscriptLinksViewModel = hiltViewModel(key = "share-$sessionId-$ownerProfile-$sessionDeviceId")
        val linkKey = shareOwner
        androidx.compose.runtime.DisposableEffect(linkVm, shareOwner) { onDispose { linkVm.close() } }
        val agentName = com.hermes.client.ui.components.LocalProfileIdentities.current[ownerProfile]?.displayName
            ?: com.hermes.client.ui.components.LocalRoleLabels.current[ownerProfile] ?: "Agent"
        val fileLabel = localized(language, "[附件未公开]", "[Attachment not shared]")
        val imageLabel = localized(language, "[图片未公开]", "[Image not shared]")
        val linkTitle = exportTitle?.takeIf { it.isNotBlank() } ?: localized(language, "对话记录", "Conversation")
        fun prepareLink(include: Boolean) {
            linkStarted = true
            linkVm.prepare(linkKey, linkTitle, agentName, workspace?.cwd, state.isGenerating || state.remoteRunning, include, fileLabel, imageLabel, excerpt) {
                shareCurrent()
            }
        }
        if (linkStarted) {
            val linkState by linkVm.state.collectAsStateWithLifecycle()
            LaunchedEffect(linkState.visible) {
                if (!linkVm.state.value.visible) {
                    linkStarted = false
                    sharePicker = null
                }
            }
            TranscriptLinkDialog(linkVm, ::prepareLink, ::validateShare)
        }
        if (shareFormatSheet) {
            ShareTranscriptSheet(
                picker = requireNotNull(sharePicker),
                onLink = {
                    shareFormatSheet = false
                    if (validateShare()) prepareLink(true)
                },
                onText = { shareFormatSheet = false; if (validateShare()) shareFormat = ShareFormat.TEXT },
                onMarkdown = { shareFormatSheet = false; if (validateShare()) shareFormat = ShareFormat.MARKDOWN },
                onImage = {
                    if (!validateShare()) return@ShareTranscriptSheet
                    // Strategy A (docs/DESIGN.md §5.13): refuse an over-budget transcript HERE, before
                    // the destination question. Being asked where to send something that cannot be
                    // produced is worse than being told early.
                    if (!transcriptImageFitsBudget(exportMessages, density)) {
                        android.widget.Toast.makeText(
                            context,
                            com.hermes.client.data.error.AppError(
                                com.hermes.client.data.error.AppErrorCode.TRANSCRIPT_IMAGE_FAILED, retryable = true,
                            ).localizedMessage(language),
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        shareFormatSheet = false
                        shareFormat = ShareFormat.IMAGE
                    }
                },
                onDismiss = { shareFormatSheet = false; sharePicker = null },
            )
        }
    }

    val shareSubject = if (excerpt != null) exportTitle.orEmpty() else localized(language, "Hermes GO 对话记录", "Hermes GO chat transcript")

    /** Hand the chosen format to the system share sheet — the behaviour that existed before HG-40. */
    fun shareOutside(format: ShareFormat) {
        if (!validateShare()) return
        when (format) {
            ShareFormat.TEXT -> {
                val body = transcriptText(exportMessages, language, botOrigin)
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, shareSubject)
                    putExtra(android.content.Intent.EXTRA_TEXT, body)
                }
                runCatching {
                    context.startActivity(android.content.Intent.createChooser(send, localized(language, "分享对话", "Share transcript")))
                }.onFailure {
                    android.widget.Toast.makeText(context, linkError(com.hermes.client.data.error.AppErrorCode.LINK_FAILED).localizedMessage(language), android.widget.Toast.LENGTH_SHORT).show()
                }
                sharePicker = null
            }
            ShareFormat.MARKDOWN -> {
                val now = System.currentTimeMillis()
                val markdown = transcriptMarkdown(
                    title = exportTitle,
                    messages = exportMessages,
                    language = language,
                    exportedAtMillis = now,
                    model = currentModel.takeIf { excerpt == null },
                    origin = botOrigin,
                )
                exportScope.launch {
                    val ok = TranscriptShare.shareMarkdown(
                        context = context,
                        baseName = transcriptFileBaseName(exportTitle, now),
                        markdown = markdown,
                        chooserTitle = localized(language, "分享对话", "Share transcript"),
                        subject = shareSubject,
                        stillCurrent = ::shareCurrent,
                    )
                    if (sharePicker === activePicker) sharePicker = null
                    if (!ok) {
                        android.widget.Toast.makeText(
                            context,
                            com.hermes.client.data.error.AppError(
                                com.hermes.client.data.error.AppErrorCode.TRANSCRIPT_FILE_FAILED,
                                retryable = true,
                            ).localizedMessage(language),
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            ShareFormat.IMAGE -> { transcriptImageExporting = true }
        }
    }

    /**
     * Deliver the chosen format into [targetId] and open it. Text and Markdown are ready
     * immediately; the long image has to be rendered first, so it parks the target and lets the
     * offscreen exporter below finish the job.
     */
    fun deliverInto(target: ChatLaunch, format: ShareFormat) {
        val targetId = target.sessionId
        if (!validateShare()) return
        when (format) {
            ShareFormat.TEXT -> {
                vm.deliverToSession(targetId, text = transcriptText(exportMessages, language, botOrigin))
                onOpenDelivered(target)
            }
            ShareFormat.MARKDOWN -> {
                val now = System.currentTimeMillis()
                val markdown = transcriptMarkdown(
                    title = exportTitle,
                    messages = exportMessages,
                    language = language,
                    exportedAtMillis = now,
                    model = currentModel.takeIf { excerpt == null },
                    origin = botOrigin,
                )
                vm.deliverToSession(
                    targetId,
                    attachments = listOf(
                        com.hermes.client.share.PendingShareAttachment(
                            bytes = markdown.toByteArray(Charsets.UTF_8),
                            mimeType = "text/markdown",
                            name = transcriptAttachmentName(exportTitle, now),
                        ),
                    ),
                )
                onOpenDelivered(target)
            }
            ShareFormat.IMAGE -> {
                imageDeliveryTarget = target
                transcriptImageExporting = true
            }
        }
    }

    shareFormat?.let { format ->
        ShareDestinationSheet(
            onIntoConversation = { pendingShareFormat = format; shareFormat = null; sharePickerOpen = true },
            onSystemShare = { shareFormat = null; shareOutside(format) },
            onDismiss = { shareFormat = null; shareFormatSheet = true },
        )
    }

    if (choosingNewProfile) {
        val choices by vm.profiles.collectAsStateWithLifecycle()
        NewProfileChat(choices, connState, creatingNewChat, {
            choosingNewProfile = false
            shareFormat = pendingShareFormat
            pendingShareFormat = null
        }, shareDestination = pendingShareFormat != null,
            destinationDevice = sessionDeviceId ?: vm.newChatDevice()) { owner, turn ->
            val format = pendingShareFormat
            if (!creatingNewChat) {
                creatingNewChat = true
                vm.launchSessionCreation {
                    try {
                        val target = ChatLaunch.new(vm.createNewSession(owner, turn), owner, sessionDeviceId)
                        if (choosingNewProfile) {
                            choosingNewProfile = false
                            pendingShareFormat = null
                            if (format != null) deliverInto(target, format) else onNewChat(target)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (error is com.hermes.client.data.error.FirstTurnCreationUnconfirmed) choosingNewProfile = false
                        val failure = com.hermes.client.data.error.newChatFailure(error, 0)
                        android.widget.Toast.makeText(context, failure.localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
                    } finally {
                        creatingNewChat = false
                    }
                }
            }
        }
    }
    if (sharePickerOpen) {
        com.hermes.client.ui.sessions.SessionPickerDialog(
            mode = com.hermes.client.ui.sessions.SessionPickerMode.Deliver,
            excludeSessionId = sessionId,
            onCancel = { sharePickerOpen = false; shareFormat = pendingShareFormat; pendingShareFormat = null },
            onPicked = { picked ->
                sharePickerOpen = false
                val target = picked.firstOrNull()
                val chosen = pendingShareFormat
                pendingShareFormat = null
                if (target != null && chosen != null) deliverInto(ChatLaunch.existing(target), chosen)
            },
            onNewConversation = {
                sharePickerOpen = false
                if (pendingShareFormat != null) choosingNewProfile = true
            },
        )
    }

    if (transcriptImageExporting) {
        val target = imageDeliveryTarget
        OffscreenTranscriptExporter(
            title = exportTitle,
            stillCurrent = ::shareCurrent,
            messages = exportMessages,
            exportedAtMillis = remember { System.currentTimeMillis() },
            origin = botOrigin,
            // Null sink = the system share sheet, exactly as before. A target means the same
            // picture goes into a conversation instead (HG-40).
            sink = if (target == null) null else { bitmap, _ ->
                val png = java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                if (!shareCurrent() || png.size > MAX_DIRECT_ATTACHMENT_BYTES) {
                    false
                } else {
                    vm.deliverToSession(
                        target.sessionId,
                        attachments = listOf(
                            com.hermes.client.share.PendingShareAttachment(
                                bytes = png,
                                mimeType = "image/png",
                                name = transcriptFileBaseName(exportTitle, System.currentTimeMillis()) + ".png",
                            ),
                        ),
                    )
                    true
                }
            },
            onDone = { ok ->
                transcriptImageExporting = false
                if (!ok && shareCurrent()) shareFormatSheet = true else sharePicker = null
                val delivered = imageDeliveryTarget
                imageDeliveryTarget = null
                when {
                    ok && delivered != null -> onOpenDelivered(delivered)
                    !ok -> android.widget.Toast.makeText(
                        context,
                        com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.TRANSCRIPT_IMAGE_FAILED,
                            retryable = true,
                        ).localizedMessage(language),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            },
        )
    }


    if (showPromptSheet) {
        val promptSheetState = com.hermes.client.ui.components.hermesSheetState()
        // Sheet gestures OFF (docs/DESIGN.md §5.8 global rule): scrolling the list never drags or
        // closes the sheet; closing is the grab bar, the scrim, or back.
        ModalBottomSheet(
            onDismissRequest = { showPromptSheet = false },
            sheetState = promptSheetState,
            sheetGesturesEnabled = false,
            dragHandle = { com.hermes.client.ui.components.SheetCloseHandle { showPromptSheet = false } },
        ) {
            SavedPromptSheetContent(
                prompts = savedPrompts,
                onPick = { p ->
                    draft = if (draft.isBlank()) p.body else draft.trimEnd() + "\n" + p.body
                    showPromptSheet = false
                    focusRequester.requestFocus()
                },
                onManage = {
                    showPromptSheet = false
                    onManagePrompts()
                },
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (projectSheetOpen) {
        val ws = workspace
        val currentId = com.hermes.client.ui.sessions.projectOf(
            com.hermes.client.domain.Session(
                id = sessionId, title = "", model = null, provider = null, messageCount = 0, // l10n-allow: lookup stub, never rendered
                profile = ownerProfile, cwd = ws?.cwd, gitRepoRoot = ws?.gitRepoRoot,
            ),
            workspaceProjects,
        )?.id
        com.hermes.client.ui.sessions.ProjectPickerSheet(
            projects = workspaceProjects,
            currentProjectId = currentId ?: com.hermes.client.ui.sessions.DEFAULT_PROJECT_ID.takeIf { localDraft },
            onDismiss = { projectSheetOpen = false },
            localOnly = localDraft,
            onPick = vm::moveToProject,
        )
    }
}

@Composable
internal fun UnsentEditingNotice(onCancel: () -> Unit) {
    val language = LocalAppLanguage.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            localized(language, "正在编辑未发送的消息", "Editing an unsent message"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        TextButton(onClick = onCancel) { Text(localized(language, "取消编辑", "Cancel edit")) }
    }
}

@Composable
internal fun SessionOwnershipComposer(
    language: com.hermes.client.ui.localization.AppLanguage,
    refreshing: Boolean,
    onRetry: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                localized(
                    language,
                    "该会话正在另一个客户端运行",
                    "This conversation is running in another client",
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                localized(
                    language,
                    "结束那边的运行后重试。草稿和附件会保留。（HR-SESS-013）",
                    "Finish it there, then retry. Your draft and attachments are preserved. (HR-SESS-013)",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        TextButton(onClick = onRetry, enabled = !refreshing) {
            Text(
                if (refreshing) localized(language, "检查中…", "Checking…")
                else localized(language, "重试", "Retry"),
            )
        }
    }
}

/**
 * Body of the composer's 常用提示 sheet.
 *
 * 「管理」 is the only way into the prompt library since HG-33 took the row out of Settings, so the
 * sheet that spends prompts is also the sheet that maintains them. Header shape follows the model
 * sheet (docs/DESIGN.md §5.8): centred title + count, action on the right.
 */
@Composable
internal fun SavedPromptSheetContent(
    prompts: List<com.hermes.client.data.repository.SavedPrompt>,
    onPick: (com.hermes.client.data.repository.SavedPrompt) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    Column(modifier) {
        Box(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(localized(language, "常用提示", "Saved prompts"), style = MaterialTheme.typography.titleMedium)
                Text(
                    localized(language, "${prompts.size} 条", "${prompts.size} prompts"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(
                onClick = onManage,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
            ) {
                Text(localized(language, "管理", "Manage"))
            }
        }
        if (prompts.isEmpty()) {
            Text(
                localized(language, "还没有常用提示，点右上角「管理」添加。", "No saved prompts yet — tap Manage to add one."),
                modifier = Modifier.padding(24.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth()) {
                items(prompts, key = { it.id }) { p ->
                    ListItem(
                        headlineContent = { Text(p.title) },
                        supportingContent = { Text(p.body.lineSequence().firstOrNull().orEmpty()) },
                        modifier = Modifier.clickable { onPick(p) },
                    )
                }
            }
        }
    }
}

/**
 * The stock TakePicture contract grants URI flags, but several OEM camera apps also require the
 * output Uri in ClipData. Keeping both makes the FileProvider hand-off portable without exposing it.
 */
internal class CompatibleTakePictureContract : ActivityResultContract<Uri, Boolean>() {
    override fun createIntent(context: Context, input: Uri): Intent =
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, input)
            clipData = ClipData.newRawUri("Hermes Remote photo", input)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == Activity.RESULT_OK
}

private fun grantCameraUriPermissions(context: Context, uri: Uri) {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
    context.packageManager.queryIntentActivities(cameraIntent, PackageManager.MATCH_DEFAULT_ONLY).forEach { info ->
        info.activityInfo?.packageName?.let { packageName ->
            runCatching { context.grantUriPermission(packageName, uri, flags) }
        }
    }
}

private fun revokeCameraUriPermission(context: Context, uri: Uri) {
    runCatching {
        context.revokeUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }
}

internal fun compactModelLabel(model: String?): String {
    val value = model?.trim()?.substringAfterLast('/')?.ifBlank { null } ?: return "Auto"
    return if (value.length <= 24) value else value.take(23) + "…"
}

internal fun adaptiveSessionTitleSize(title: String): Int = when {
    title.length <= 8 -> 24
    title.length <= 14 -> 20
    title.length <= 22 -> 18
    else -> 16
}

/**
 * Whether the chat top bar shows ＋ and ⋮ (HG-37, docs/DESIGN.md §5.4).
 *
 * An empty new session shows neither: ＋ would open a new conversation from a conversation that
 * is already new and empty, and every one of the five overflow items — search, my prompts,
 * refresh, share, archive — acts on a transcript that does not exist yet. The moment the first
 * message lands, or generation starts, both come back.
 *
 * This is the greeting overlay's predicate, negated, and deliberately the *same* expression:
 * the bar and the greeting describe one state, and the 0.1.88 bug was born of a second copy.
 * Note it reads the nav argument, not `ChatUiState` — that object mirrors `runtime.chat` and any
 * flag written into it is overwritten on the next collect (see ChatComponents.kt).
 *
 * An existing session that happens to have no messages is NOT this state: its actions stay, the
 * requirement is about 新会话 specifically, and refresh/share/archive are exactly what someone
 * looking at an unexpectedly empty old conversation reaches for.
 */
internal fun chatTopBarActionsVisible(
    isNewSession: Boolean,
    messageCount: Int,
    isGenerating: Boolean,
): Boolean = !newChatGreetingVisible(isNewSession, messageCount, isGenerating)

/**
 * What the composer opens with: this conversation's saved draft, plus any text a share just
 * delivered into it (HG-40 with HG-41).
 *
 * **Appended, never replaced.** A 分享到会话 landing on a conversation the user had already
 * started typing in must not delete the half-sentence they wrote — keeping exactly that is what
 * the draft cache exists for. Separated by a blank line, so the two read as two things.
 */
internal fun composerSeed(savedDraft: String?, sharedText: String?): String? {
    val draft = savedDraft?.takeIf { it.isNotBlank() }
    val shared = sharedText?.takeIf { it.isNotBlank() }
    return when {
        draft != null && shared != null -> draft.trimEnd() + "\n\n" + shared
        else -> draft ?: shared
    }
}

/** Which rendering of the transcript 「分享对话」 is working with (HG-40). */
internal enum class ShareFormat { TEXT, MARKDOWN, IMAGE }

/** The new-session greeting overlay's visibility; see [chatTopBarActionsVisible]. */
internal fun newChatGreetingVisible(
    isNewSession: Boolean,
    messageCount: Int,
    isGenerating: Boolean,
): Boolean = isNewSession && messageCount == 0 && !isGenerating

@Composable
private fun AttachmentActionCard(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(116.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(30.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/**
 * Cancels the live voice session when the conversation (or the screen) goes away. The session
 * itself must NOT key the effect: `beginVoice` assigns `voiceSession = session`, and a key change
 * runs the previous `onDispose`, which reads the *new* value — one recomposition (~18ms in the
 * HG-144 logs) after every press, cancelling the session it was meant to guard. That single line
 * killed every voice attempt from the feature's first release: the Final/Failed callbacks never
 * arrived, so the banner hung forever (0.1.151) or fell to the 20s backstop (0.1.152).
 * `rememberUpdatedState` hands `onDispose` the current session without re-keying on it.
 */
@Composable
internal fun rememberVoiceSessionDisposer(sessionId: String, voiceSession: DoubaoVoiceSession?) {
    val current by androidx.compose.runtime.rememberUpdatedState(voiceSession)
    androidx.compose.runtime.DisposableEffect(sessionId) {
        onDispose { current?.cancel(keepRecording = true) }
    }
}

@Composable
private fun ConnectionBanner(state: ConnectionState, onRetry: () -> Unit) {
    val language = LocalAppLanguage.current
    val model = connectionBannerModel(
        state,
        zh = language == com.hermes.client.ui.localization.AppLanguage.ZH,
    )
    var showDetails by remember(state) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (model.progress) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.errorContainer,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (model.progress) {
            com.hermes.client.ui.components.LoadingDots(
                size = 16.dp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = model.message,
            color = if (model.progress) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        if (model.error != null) {
            TextButton(onClick = { showDetails = true }) {
                Text(localized(language, "详情", "Details"))
            }
            TextButton(
                onClick = onRetry,
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) { Text(localized(language, "重试", "Retry")) }
        }
    }
    if (showDetails && model.error != null) {
        val diagnostic = model.error.sanitizedDiagnostic()
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(localized(language, "连接错误详情", "Connection error details")) },
            text = {
                Text(
                    localized(language, "错误码：", "Error code: ") + model.error.code.value +
                        "\n\n" + model.message + "\n\n" + diagnostic,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(diagnostic))
                    showDetails = false
                }) { Text(localized(language, "复制诊断", "Copy diagnostics")) }
            },
            dismissButton = {
                TextButton(onClick = { showDetails = false }) {
                    Text(localized(language, "关闭", "Close"))
                }
            },
        )
    }
}

@Composable
private fun ConnectionRecoveryBanner(message: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.hermes.client.ui.components.LoadingDots(
            size = 16.dp,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Text(
            message,
            modifier = Modifier.padding(start = 8.dp),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
internal fun ChatDraftField(value: String, onChange: (String) -> Unit, readOnly: Boolean, modifier: Modifier, onSend: () -> Unit) {
    val language = LocalAppLanguage.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        readOnly = readOnly,
        modifier = modifier,
        placeholder = {
            Text(
                localized(language, "输入消息…", "Type a message…"),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        },
        minLines = 1,
        maxLines = 3,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onSend() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            disabledBorderColor = androidx.compose.ui.graphics.Color.Transparent,
        ),
    )
}

@Composable
internal fun rememberDownloadOwner(
    source: Any, scope: String, observe: suspend ((String?) -> Unit) -> Unit,
): String? {
    var owner by remember(source, scope) { mutableStateOf<String?>(null) }
    LaunchedEffect(source, scope) { observe { owner = it } }
    return owner
}

@Composable
internal fun RemoteRunLabel(language: com.hermes.client.ui.localization.AppLanguage) {
    Text(
        localized(language, "会话运行中 · 请在电脑端停止", "Conversation running · Stop on your computer"),
        color = com.hermes.client.ui.theme.statusColor(com.hermes.client.ui.theme.StatusTone.RUNNING),
        style = MaterialTheme.typography.bodySmall,
    )
}
