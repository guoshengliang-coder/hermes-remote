package com.hermes.client.ui.sessions

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import com.hermes.client.ui.localization.localizedSummary
import com.hermes.client.ui.localization.localizedMessage
import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.client.domain.Session
import com.hermes.client.data.progress.SessionRunPhase
import com.hermes.client.data.progress.SessionRuntime
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.data.progress.ListRunHint
import androidx.lifecycle.repeatOnLifecycle
import com.hermes.client.data.progress.isActive
import com.hermes.client.data.repository.SessionReadStore
import com.hermes.client.ui.chat.ChatLaunch
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.localized
import com.hermes.client.ui.theme.StatusTone
import com.hermes.client.ui.theme.statusColor
import com.hermes.client.ui.components.SectionHeader
import com.hermes.client.ui.components.SectionTone
import kotlinx.coroutines.launch

/** A notice belongs only to the visible list, never to its next composition. */
@Composable
internal fun SessionRefreshNotices(
    notices: kotlinx.coroutines.flow.Flow<Pair<ListOwner, AppError>>,
    show: (ListOwner, AppError) -> Unit,
) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val currentShow by androidx.compose.runtime.rememberUpdatedState(show)
    LaunchedEffect(lifecycle, notices) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            notices.collect { (owner, error) -> currentShow(owner, error) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    vm: SessionsViewModel = hiltViewModel(),
    onOpen: (ChatLaunch) -> Unit,
    onOpenCard: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenProjects: () -> Unit = {},
    onOpenArchived: () -> Unit = {},
    onOpenCron: () -> Unit = {},
    /** One scheduled job by id — the alert strip's destination when exactly one job is failing. */
    onOpenCronJob: (String) -> Unit = {},
    onOpenMessaging: () -> Unit = {},
    onUnauthorized: () -> Unit = {},
    companion: Boolean = false,
    selectedSession: String? = null,
    selectedDevice: String? = null,
    selectedProfile: String? = null,
    onOpenRegular: (ChatLaunch) -> Unit = onOpen,
    returnedSendIds: List<String> = emptyList(),
    onRevealHandled: () -> Unit = {},
) {
    val rawState by vm.state.collectAsStateWithLifecycle()
    val activeProfile by vm.activeProfile.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val hidden = com.hermes.client.ui.components.LocalHiddenProfiles.current
    val names = profiles.map { if (it.isDefault) "default" else it.name }.filterNot(hidden::contains)
    var filter by remember(vm.roleFilterScope()) { mutableStateOf<Set<String>?>(null) }
    val state = rawState.copy(
        sessions = rawState.sessions.filter { (it.profile ?: "default") !in hidden && (filter == null || (it.profile ?: "default") in filter.orEmpty()) },
        botSessions = rawState.botSessions.filter { (it.profile ?: "default") !in hidden },
    )
    val health by vm.health.collectAsStateWithLifecycle()
    val viewMode by vm.viewMode.collectAsStateWithLifecycle()
    val showBots = remember(state.configuredChannels, state.botSessions) {
        showBotsTab(state.configuredChannels, state.botSessions.size)
    }
    // The channel count decides whether the segment exists; the sessions fill it.
    LaunchedEffect(Unit) { vm.refreshChannelCount() }
    LaunchedEffect(viewMode) { if (viewMode == ViewMode.BOTS) vm.loadBots() }
    // A segment that disappears (last channel removed, history archived) must not strand the user
    // on an empty view.
    LaunchedEffect(showBots, viewMode) {
        if (!showBots && viewMode == ViewMode.BOTS) vm.setViewMode(ViewMode.SESSIONS)
    }
    val runtimes by vm.runtimes.collectAsStateWithLifecycle()
    val unreadTokens by vm.unreadTokens.collectAsStateWithLifecycle()
    val draftTokens by vm.draftTokens.collectAsStateWithLifecycle()
    val unsentTokens by vm.unsentTokens.collectAsStateWithLifecycle()
    val sessionsWithPendingSends by vm.sessionsWithPendingSends.collectAsStateWithLifecycle()
    val defaultProjectPath by vm.defaultProjectPath.collectAsStateWithLifecycle()
    // Session whose「移动到项目…」picker is open (from the long-press menu).
    var moveTarget by remember { mutableStateOf<Session?>(null) }
    val context = LocalContext.current
    val language = LocalAppLanguage.current
    val refreshingScopes by vm.refreshingScopes.collectAsStateWithLifecycle()
    val refreshScope = vm.roleFilterScope()
    val pinLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, pinLifecycle, refreshScope, viewMode) {
        pinLifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            var interval = 15_000L
            while (true) {
                kotlinx.coroutines.delay(interval)
                interval = if (vm.checkPins(viewMode == ViewMode.BOTS)) 15_000L else (interval * 2).coerceAtMost(120_000L)
            }
        }
    }
    val rowMutationFailed by vm.rowMutationFailed.collectAsStateWithLifecycle()
    val legacy by vm.legacyPins.collectAsStateWithLifecycle()
    val pinBusy by vm.pinBusy.collectAsStateWithLifecycle()
    if (legacy.isNotEmpty() && !state.loading && state.error == null && rowMutationFailed == null) {
        androidx.compose.runtime.key(refreshScope) {
            val owner = vm.pinDeviceId
            val candidates = (state.sessions + state.botSessions)
                .filter { it.deviceId == owner }.distinctBy { it.profile to it.id }
            LegacyPinImport(vm.pinDeviceName, legacy, candidates, pinBusy) {
                rows, chosen -> vm.importPins(rows, chosen)
            }
        }
    }
    val changedScope by vm.changedScope.collectAsStateWithLifecycle()
    val refreshing = refreshScope in refreshingScopes && changedScope == refreshScope && viewMode == ViewMode.SESSIONS
    if (state.sessions.isNotEmpty() && viewMode == ViewMode.SESSIONS) {
        SessionRefreshNotices(vm.refreshNotices) { owner, error ->
            if (owner == vm.listOwner() && vm.state.value.error == error) {
                Toast.makeText(context, error.localizedMessage(language), Toast.LENGTH_LONG).show()
            }
        }
    }
    val showRefreshProgress = com.hermes.client.ui.components.showSessionUpdate(refreshScope, refreshing)
    val refreshLabel = localized(language, "正在更新会话", "Updating chats")
    // The Chats list always creates in the gateway's launch directory — the default project.
    // Creating INTO a project is the Projects page's job (docs/DESIGN.md §5.3).
    val creator = rememberSessionCreator(vm, activeProfile, onOpen)
    val recoveryScope = vm.roleFilterScope()
    var pendingCreation by remember(recoveryScope) { mutableStateOf<Session?>(null) }
    val openExisting = { session: Session ->
        if (session.pendingLocalCreation) pendingCreation = session else onOpenRegular(ChatLaunch.existing(session))
    }
    pendingCreation?.let { local ->
        var recoveryOpen by remember(recoveryScope, local.id) { mutableStateOf(true) }
        androidx.compose.runtime.DisposableEffect(recoveryScope, local.id) {
            recoveryOpen = true
            onDispose { recoveryOpen = false }
        }
        var record by remember(local.id) { mutableStateOf<com.hermes.client.data.repository.UnsentRecord?>(null) }
        LaunchedEffect(local.id) { record = vm.awaitPendingCreation(local) }
        val pending = record
        var retrying by remember(local.id) { mutableStateOf(false) }
        val creating = sessionsWithPendingSends.any {
            it.id == local.id && it.profile == local.profile && it.deviceId == local.deviceId && it.localSendInProgress
        }
        if (pending == null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { recoveryOpen = false; pendingCreation = null },
                title = { Text(localized(language, "新会话", "New chat")) },
                text = { if (creating) Text(localized(language, "正在新建会话…", "Creating conversation…")) },
                confirmButton = { TextButton(onClick = { recoveryOpen = false; pendingCreation = null }) { Text(localized(language, "关闭", "Close")) } },
            )
        } else {
            val localizedError = AppError(
                if (pending.deliveryUnconfirmed) AppErrorCode.SESSION_CREATE_UNCONFIRMED else AppErrorCode.MESSAGE_SEND_FAILED,
                retryable = true,
            )
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { recoveryOpen = false; pendingCreation = null },
                title = { Text(localized(language, "新会话", "New chat")) },
                text = { androidx.compose.foundation.layout.Column {
                    Text(if (creating) localized(language, "正在新建会话…", "Creating conversation…")
                        else localizedError.localizedMessage(language))
                    if (pending.text.isNotBlank()) {
                        androidx.compose.foundation.text.selection.SelectionContainer { Text(pending.text) }
                    }
                    pending.attachmentMeta.forEach { attachment -> Text(attachment.name) }
                } },
                confirmButton = {
                    TextButton(enabled = !retrying && !creating, onClick = {
                        retrying = true
                        vm.launchSessionCreation {
                            try {
                                val created = vm.retryPendingCreation(local)
                                if (recoveryOpen && vm.roleFilterScope() == recoveryScope && pendingCreation?.id == local.id) {
                                    pendingCreation = null
                                    onOpen(ChatLaunch.new(created.id, local.profile, created.deviceId))
                                }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                if (recoveryOpen && vm.roleFilterScope() == recoveryScope) {
                                    val failure = com.hermes.client.data.error.newChatFailure(error, vm.consecutiveDroppedConnections)
                                    android.widget.Toast.makeText(context, failure.localizedMessage(language), android.widget.Toast.LENGTH_LONG).show()
                                    record = vm.pendingCreation(local)
                                }
                            } finally { retrying = false }
                        }
                    }) {
                        Text(localized(language, "重试发送", "Retry send"))
                    }
                },
                dismissButton = { TextButton(onClick = { recoveryOpen = false; pendingCreation = null }) {
                    Text(localized(language, "关闭", "Close"))
                } },
            )
        }
    }

    // I1: route to Setup when a 401 is received
    LaunchedEffect(state.unauthorized) {
        if (state.unauthorized) onUnauthorized()
    }

    // A profile switch is a gateway write; on failure the UI stays on the old profile — say so.
    val switchFailed by vm.switchFailed.collectAsStateWithLifecycle()
    LaunchedEffect(switchFailed) {
        switchFailed?.let {
            Toast.makeText(context, localized(language, "切换身份失败，仍在当前身份", "Couldn't switch profile — staying on the current one"), Toast.LENGTH_SHORT).show()
            vm.clearSwitchFailed()
        }
    }

    // A refused row action (archive / rename / delete) used to be swallowed silently (HG-250);
    // the row stays as it was, and the refusal is named once.
    LaunchedEffect(rowMutationFailed) {
        rowMutationFailed?.takeUnless(::isArchiveFailure)?.let { failure ->
            Toast.makeText(context, failure.localizedSummary(language), Toast.LENGTH_SHORT).show()
            vm.clearRowMutationFailed()
        }
    }


    rowMutationFailed?.takeIf(::isArchiveFailure)?.let { failure ->
        SessionArchiveErrorDialog(failure, vm::clearRowMutationFailed) {
            vm.clearRowMutationFailed(); vm.refresh()
        }
    }

    // Re-fetch on every resume — notably when returning from a chat. The "sessions" nav entry
    // (and its ViewModel) stays alive across navigation, so init() runs only once; without this
    // a session created or updated while in a chat never appears until a profile switch or app
    // restart. Mirrors the same ON_RESUME refresh used by CronScreen.
    androidx.compose.runtime.key(companion) {
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
            if (!companion) vm.onVisible()
        }
    }

    Scaffold(
        topBar = {
            Box {
                Column {
                    ChatsTopBar(
                        activeProfile = activeProfile,
                        visibleProfiles = names,
                        currentFilter = filter,
                        onFilter = { filter = it },
                        onOpenCard = onOpenCard,
                        onOpenSearch = onOpenSearch,
                        onOpenProjects = onOpenProjects,
                        onOpenArchived = onOpenArchived,
                    )
                    // Zero or two segments: without a messaging channel there is nothing to switch
                    // between, so the row is absent entirely (docs/DESIGN.md §5.16).
                    val modes = remember(showBots) { chatsSegmentModes(showBots) }
                    if (modes.isNotEmpty()) {
                        ChatsSegmentedRow(
                            tabs = modes.map {
                                it to when (it) {
                                    ViewMode.SESSIONS -> localized(language, "会话", "Chats")
                                    ViewMode.BOTS -> localized(language, "机器人", "Bots")
                                }
                            },
                            selected = viewMode,
                            onSelect = { vm.setViewMode(it) },
                        )
                    }
                }
                if (showRefreshProgress) {
                    com.hermes.client.ui.components.TopProgressLine(
                        modifier = Modifier.align(Alignment.BottomCenter).semantics {
                            contentDescription = refreshLabel
                        },
                    )
                }
            }
        },
        floatingActionButton = {
            // Bot conversations are started by the other side; nothing to create here.
            if (viewMode == ViewMode.BOTS) return@Scaffold
            NewSessionFab(creator, cwd = null)
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (viewMode == ViewMode.BOTS) {
                // ── Bots: what Hermes has been saying on other apps. Rows open the ordinary chat
                // screen — there is no second transcript renderer any more (docs/DESIGN.md §5.16).
                val sections = remember(state.botSessions) { botSections(state.botSessions) }
                Box(Modifier.fillMaxSize()) {
                    when {
                        state.botsLoading && state.botSessions.isEmpty() ->
                            com.hermes.client.ui.components.ListLoadingState()
                        state.botError != null ->
                            com.hermes.client.ui.components.ErrorState(
                                error = state.botError!!,
                                onRetry = { vm.loadBots() },
                            )
                        sections.isEmpty() ->
                            com.hermes.client.ui.components.EmptyState(
                                title = localized(language, "还没有机器人对话", "No bot conversations yet"),
                                subtitle = localized(
                                    language,
                                    "别人在钉钉、Slack 这些应用里找 Hermes 聊过之后，记录会出现在这里。",
                                    "Once someone talks to Hermes on DingTalk, Slack or another app, the record shows up here.",
                                ),
                            )
                        else -> {
                            // One clock for the whole list, taken when the list is built rather than
                            // per row, so every 「12 分钟前」 on screen is measured from the same
                            // instant. It re-reads whenever the sessions reload — which ON_RESUME
                            // and the segment switch already do.
                            val nowMs = remember(state.botSessions) { System.currentTimeMillis() }
                            val isPinned = { s: Session -> s.pinned ?: s.previouslyPinned }
                            // Collapsible, keyed by channel — the same `rememberSaveable` list the
                            // Chats segment uses, not a second mechanism.
                            var collapsed by androidx.compose.runtime.saveable.rememberSaveable {
                                androidx.compose.runtime.mutableStateOf(emptyList<String>())
                            }
                            val toggle: (String) -> Unit = { k ->
                                collapsed = if (k in collapsed) collapsed - k else collapsed + k
                            }
                            LazyColumn(Modifier.fillMaxSize()) {
                                sections.forEach { section ->
                                    val key = "bot-${section.source}"
                                    item(key = "bot-hdr-${section.source}") {
                                        SectionHeader(
                                            botSourceLabel(section.source),
                                            section.sessions.size,
                                            SectionTone.CHANNEL,
                                            collapsed = key in collapsed,
                                            onToggle = { toggle(key) },
                                        )
                                    }
                                    if (key in collapsed) return@forEach
                                    items(section.sessions, key = { "bot-${it.id}" }) { s ->
                                        // The SAME row as the Chats segment (HG-54): hand-drawn
                                        // layout, long-press sheet, 28dp trailing slot. `unread` /
                                        // `hasDraft` / `hasUnsent` stay false — this list carries no
                                        // read state, and the heavier title tier is what unread
                                        // MEANS (docs/DESIGN.md §5.2).
                                        SessionRow(
                                            session = s, selected = s.id == selectedSession && s.deviceId == selectedDevice && s.profile == selectedProfile,
                                            isPinned = isPinned(s),
                                            defaultProjectPath = defaultProjectPath,
                                            onMoveToProject = { moveTarget = s },
                                            runtime = vm.runtimeFor(s, runtimes),
                                            isBot = true,
                                            nowMs = nowMs,
                                            onOpen = { onOpen(ChatLaunch.existing(s)) },
                                            onTogglePin = { vm.togglePin(s) },
                                            onRename = { vm.performRename(s, it) },
                                            onArchive = { vm.performArchive(s, true) },
                                            onDelete = { vm.performDelete(s, false) },
                                            onRefreshMutation = vm::refresh,
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // ── Sessions mode ───────────────────────────────────────────────────────────
                // Cron alert strip: HealthStrip's pattern — only rendered when something needs
                // attention, tap goes to the cron screen.
                if (health.total > 0) {
                    val label = when {
                        // One outage, named, with its fallout — not a count of symptoms.
                        health.channels.size == 1 && health.standaloneCronJobs == 0 -> {
                            val channel = health.channels.single()
                            if (channel.affectedJobs > 0) {
                                localized(
                                    language,
                                    "${channel.name} 未连接 · ${channel.affectedJobs} 个定时任务受影响",
                                    "${channel.name} is not connected · ${channel.affectedJobs} scheduled job(s) affected",
                                )
                            } else {
                                localized(
                                    language,
                                    "${channel.name} 未连接",
                                    "${channel.name} is not connected",
                                )
                            }
                        }
                        health.channels.isEmpty() -> localized(
                            language,
                            "${health.standaloneCronJobs} 个定时任务需要处理",
                            "${health.standaloneCronJobs} scheduled job(s) need attention",
                        )
                        else -> localized(
                            language,
                            "${health.total} 项需要处理",
                            "${health.total} things need attention",
                        )
                    }
                    // One shared definition (ui/components/IncidentStrip.kt): the cron list used
                    // to draw its own full-bleed strip, which is exactly how the two drifted apart.
                    val soleJob = health.soleStandaloneJob
                    com.hermes.client.ui.components.IncidentStrip(
                        label = label,
                        // Root cause first: when a channel is down that is where the fix is.
                        icon = if (health.hasChannelCause) Icons.Rounded.Forum else Icons.Rounded.Schedule,
                        // Where the tap lands, in order of how specific the answer can be
                        // (HG-50, 2026-09-14): a channel outage goes to the channel, because that
                        // is where the fix is and the jobs behind it are symptoms. Otherwise, one
                        // failing job goes straight to that job — the list would show a single row
                        // and ask the user to tap it again. Several go to the list, which is the
                        // only place they can be seen together.
                        onClick = when {
                            health.hasChannelCause -> onOpenMessaging
                            soleJob != null -> ({ onOpenCronJob(soleJob.jobId) })
                            else -> onOpenCron
                        },
                    )
                }
                // Reveal newly promoted 需要你处理 sessions: LazyColumn's scroll anchoring
                // otherwise leaves them hidden above the viewport (see NeedsYouReveal.kt).
                val sessionsListState = rememberLazyListState()
                val revealScope = rememberCoroutineScope()
                val returnedSend = returnedSendIds.takeIf { it.isNotEmpty() }?.let { ids ->
                    val feedback by vm.sendFeedback.collectAsStateWithLifecycle()
                    val entry = com.hermes.client.data.progress.latestVisitSend(ids, feedback)?.takeIf {
                        vm.ownsSend(it) && (it.owner.profile ?: "default") !in hidden &&
                            (filter == null || (it.owner.profile ?: "default") in filter.orEmpty())
                    }
                    androidx.compose.runtime.DisposableEffect(ids, refreshScope, filter) {
                        onDispose { onRevealHandled() }
                    }
                    LaunchedEffect(ids, entry == null) {
                        if (entry != null) kotlinx.coroutines.delay(10_000)
                        onRevealHandled()
                    }
                    LaunchedEffect(ids, sessionsListState) {
                        sessionsListState.interactionSource.interactions.collect {
                            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) onRevealHandled()
                        }
                    }
                    entry?.takeIf { it.prepared || it.accepted }
                }
                var needsYouPill by remember { mutableStateOf(0) }
                val needsYouIds = remember(sessionsWithPendingSends, runtimes) {
                    splitNeedsYou(sessionsWithPendingSends) { s -> vm.runtimeFor(s, runtimes)?.phase }
                        .first.map { "${it.profile.orEmpty()}:${it.id}" }.toSet()
                }
                var revealedNeedsYou by remember { mutableStateOf<Set<String>?>(null) }
                LaunchedEffect(needsYouIds) {
                    val previous = revealedNeedsYou
                    revealedNeedsYou = needsYouIds
                    if (needsYouIds.isEmpty()) needsYouPill = 0
                    if (previous == null) return@LaunchedEffect  // first composition: nothing is "new"
                    when (
                        needsYouRevealAction(
                            previous, needsYouIds,
                            sessionsListState.firstVisibleItemIndex,
                            sessionsListState.isScrollInProgress || returnedSendIds.isNotEmpty(),
                        )
                    ) {
                        NeedsYouReveal.SCROLL_TO_TOP -> sessionsListState.animateScrollToItem(0)
                        NeedsYouReveal.SHOW_PILL -> needsYouPill = needsYouIds.size
                        NeedsYouReveal.NONE -> Unit
                    }
                }
                // The pill dissolves once the reader reaches the top on their own.
                LaunchedEffect(sessionsListState) {
                    snapshotFlow { sessionsListState.firstVisibleItemIndex }
                        .collect { if (it == 0) needsYouPill = 0 }
                }
                // Same anchoring problem as 需要你处理 above, with a deliberate action behind it:
                // a just-pinned row moves into the 已置顶 section at the top, which LazyColumn
                // inserts ABOVE the viewport. Unlike an unsolicited promotion this one was asked
                // for, so follow it up unconditionally instead of offering a pill (HG-11).
                val pinReveals by vm.pinRevealRequests.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize()) {
                    // Delegated properties do not smart-cast; the local also makes the
                    // "pins, drafts and unsent sends are known from here down" boundary explicit.
                    val drafts = draftTokens
                    val unsent = unsentTokens
                    when {
                        drafts == null || unsent == null ||
                            (state.loading && sessionsWithPendingSends.isEmpty()) ->
                            com.hermes.client.ui.components.ListLoadingState()
                        state.error != null && sessionsWithPendingSends.isEmpty() -> com.hermes.client.ui.components.ErrorState(
                            error = state.error!!,
                            onRetry = { vm.refresh() },
                        )
                        sessionsWithPendingSends.isEmpty() ->
                            com.hermes.client.ui.components.EmptyState(
                                title = localized(language, "暂无会话", "No sessions yet"),
                                subtitle = localized(language, "点击右下角的加号开始对话。", "Tap the plus button to start a conversation."),
                                actionLabel = localized(language, "新建会话", "New session"),
                                onAction = { creator.create(null) },
                            )
                        else -> {
                            val isPinned = { s: Session -> s.pinned ?: s.previouslyPinned }
                            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
                            val rowKeys = androidx.compose.runtime.rememberUpdatedState(
                                remember(sessionsWithPendingSends) {
                                    sessionsWithPendingSends.filterNot { it.pendingLocalCreation }.associate {
                                        sessionListItemKey(it) to SessionRuntimeKey(it.profile ?: "default", it.id, it.deviceId)
                                    }
                                }
                            )
                            var hints by remember(refreshScope) {
                                mutableStateOf(emptyMap<SessionRuntimeKey, ListRunHint>())
                            }
                            LaunchedEffect(vm, lifecycle, sessionsListState, refreshScope) {
                                lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                                    vm.observeListRuns(snapshotFlow {
                                        sessionsListState.layoutInfo.visibleItemsInfo.mapNotNullTo(mutableSetOf()) {
                                            rowKeys.value[it.key as? String]
                                        }
                                    }) { hints = it }
                                }
                            }
                            GroupedSessionsList(
                                sessions = sessionsWithPendingSends,
                                isPinned = isPinned,
                                runtimeFor = { session ->
                                    val runtime = vm.runtimeFor(session, runtimes)
                                    val key = rowKeys.value[sessionListItemKey(session)]
                                    if (key == null) runtime else hints[key]?.project(key, runtime) ?: runtime
                                },
                                unreadTokens = unreadTokens,
                                draftTokens = drafts,
                                unsentTokens = unsent,
                                defaultProjectPath = defaultProjectPath,
                                selectedSession = selectedSession,
                                selectedDevice = selectedDevice,
                                selectedProfile = selectedProfile,
                                listState = sessionsListState,
                                pinReveal = pinReveals,
                                pinTarget = vm.pinRevealTarget,
                                returnedSend = returnedSend,
                                onRevealHandled = onRevealHandled,
                                onOpen = { openExisting(it) },
                                onMoveToProject = { moveTarget = it },
                                onTogglePin = { vm.togglePin(it) },
                                onRename = { session, title -> vm.performRename(session, title) },
                                onArchive = { vm.performArchive(it, true) },
                                onDelete = { vm.performDelete(it, false) },
                                onRefreshMutation = vm::refresh,
                            )
                        }
                    }
                    if (needsYouPill > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(18.dp),
                            shadowElevation = 4.dp,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
                        ) {
                            Row(
                                Modifier
                                    .clickable {
                                        needsYouPill = 0
                                        onRevealHandled()
                                        revealScope.launch { sessionsListState.animateScrollToItem(0) }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    localized(language, "$needsYouPill 个会话需要处理", "$needsYouPill session(s) need you"),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        }
                    }
                    if (state.loading && sessionsWithPendingSends.isNotEmpty()) {
                        // Content already on screen: a 2dp line at the top, never a cover.
                        com.hermes.client.ui.components.TopProgressLine(
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
        }
    }

    moveTarget?.let { target ->
        // The shared catalog, not a local derivation: this sheet and the Projects page must offer
        // the same projects under the same names.
        val projects by vm.pickerProjects.collectAsStateWithLifecycle()
        LaunchedEffect(target) { vm.refreshPickerProjects() }
        ProjectPickerSheet(
            projects = projects,
            currentProjectId = projectOf(target, projects)?.id,
            onDismiss = { moveTarget = null },
            onPick = { project -> vm.moveToProject(target, project) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SessionRow(
    session: Session,
    isPinned: Boolean,
    defaultProjectPath: String?,
    onMoveToProject: () -> Unit,
    runtime: SessionRuntime? = null,
    unread: Boolean = false,
    hasDraft: Boolean = false,
    hasUnsent: Boolean = false,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: suspend (String) -> com.hermes.client.data.error.AppError?,
    onArchive: suspend () -> com.hermes.client.data.error.AppError?,
    onDelete: suspend () -> com.hermes.client.data.error.AppError?,
    /**
     * Renders this row for the Bots segment (HG-54): no project in the subline, 模型未知 instead of
     * a silently missing model, and a status line of `<relative time> · <N messages>` instead of
     * the runtime phase. Everything else — the hand-drawn layout, the long-press sheet, the 28dp
     * trailing slot — is deliberately the SAME component, which is what the item asked for.
     */
    isBot: Boolean = false,
    /** Only read when [isBot]; passed in rather than read from a clock so the row stays testable. */
    nowMs: Long = 0L,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onRefreshMutation: () -> Unit = {},
) {
    val feedback = rememberSessionActionFeedback(session.deviceId, session.profile, session.id)
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingArchive by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val language = LocalAppLanguage.current
    val rowRuntime = runtime?.takeUnless { item ->
        item.phase == SessionRunPhase.SUBMITTING &&
            item.chat.messages.lastOrNull { it.role == com.hermes.client.domain.Role.USER }?.delivery ==
            com.hermes.client.domain.DeliveryState.SENT
    }
    val trailing: (@Composable () -> Unit)? = if (session.localSendInProgress && rowRuntime?.phase?.isActive != true) {
        { com.hermes.client.ui.components.RunSpinner(size = 18.dp) }
    } else when (sessionRowTrailing(rowRuntime, unread)) {
        SessionRowTrailing.RUNTIME -> ({ RuntimeIndicator(rowRuntime!!) })
        SessionRowTrailing.UNREAD -> ({ UnreadIndicator() })
        SessionRowTrailing.NONE -> null
    }
    // Moving a running session is refused by the gateway (4009); grey the item out instead of
    // letting the tap fail.
    val moveEnabled = runtime?.hasActiveWork != true && runtime?.phase?.isActive != true

    // Drawn by hand rather than with Material's `ListItem` — `px-4 py-1.5 flex items-center gap-3`,
    // straight off the mock (docs/DESIGN.md §5.2).
    //
    // `ListItem` cannot express this layout. It enforces a line-count floor of 56 / 72 / 88dp and
    // the mock's two-line row is 49.1dp, below even the one-line floor; forcing an exact height
    // from outside does beat the floor but leaves only 33dp inside its own fixed 8+8 padding for
    // 37.1dp of content, so the text clips. Three long-standing defects were all that one floor:
    // a CJK subline that wrapped tipped the row into the three-line tier (88dp, ANDROID_SMOKE
    // A-05); three-line rows are TOP-aligned, so a hole opened under the subline; and the running
    // spinner sat at the top of the row instead of centred. `verticalAlignment = CenterVertically`
    // with no floor at all settles all three.
    //
    // The height is never set. It is padding plus content, exactly as the mock computes it, which
    // is what keeps font scaling and CJK wrapping working instead of clipping.
    //
    // No container colour is needed: `ListItem` defaulted to `surface`, and this theme has
    // `background == surface` in both schemes (ui/theme/Color.kt), so the row was always the same
    // paper as the page behind it.
    Row(
        // The padding sits INSIDE the click, so the ripple covers the whole row rather than only
        // the text.
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .semantics { this.selected = selected }
            .combinedClickable(
                onClick = onOpen,
                onLongClick = if (session.pendingLocalCreation) null else ({
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                }),
            )
            .padding(
                horizontal = 16.dp,
                vertical = com.hermes.client.ui.tuning.tunedRowPaddingV(), // TUNING-TEMP
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // No leading slot: the pinned marker rides in the subline so every title shares one left
        // edge (docs/DESIGN.md §5.2). Title, project · model, then the live status line. No profile
        // text: the list is scoped to one profile and identity lives only in the avatar (§1).
        Column(Modifier.weight(1f)) {
            Text(
                session.title,
                // Unread carries the heavier tier (docs/DESIGN.md §5.2, decision 2026-09-11). The
                // dot stays: weight is a second signal, and a row can be unread with the dot
                // scrolled past.
                style = com.hermes.client.ui.tuning.tunedRowTitle(unread), // TUNING-TEMP
                // `truncate` in the mock. Wrapping to a second line was what made row height vary
                // with title length; one line keeps every two-line row the same height.
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            androidx.compose.foundation.layout.Spacer(Modifier.size(com.hermes.client.ui.tuning.tunedSublineGap())) // TUNING-TEMP
            SessionSubline(
                session,
                defaultProjectPath = defaultProjectPath,
                pinned = isPinned,
                hasDraft = hasDraft,
                isBot = isBot,
            )
            // Gate on the TEXT, not on the phase. The phase-based guard let a blank label through,
            // and a blank Text still costs a full line — under `ListItem` that used to tip the row
            // into the 88dp tier; now it would just add an empty line. Either way it is wrong.
            //
            // The bot line answers a different question — when, and how much — so it takes the
            // prose face and a neutral colour rather than borrowing a runtime phase's hue, which
            // would claim a run state that no one here is in.
            val unsentLine = !isBot && sessionStatusIsUnsent(rowRuntime, hasUnsent)
            val statusText = when {
                session.localSendInProgress && rowRuntime?.phase?.isActive != true -> localized(language, "正在发送…", "Sending…")
                session.pendingCreationUnconfirmed -> localized(language, "新建会话未确认", "Conversation creation unconfirmed")
                isBot -> botStatusLine(session, nowMs, language)
                else -> sessionStatusLine(rowRuntime, language, hasUnsent)
            }
            statusText?.let { label ->
                androidx.compose.foundation.layout.Spacer(Modifier.size(com.hermes.client.ui.tuning.tunedStatusGap())) // TUNING-TEMP
                Text(
                    label,
                    // Only the running line is monospaced in the mock; the verdicts
                    // (已完成 / 运行失败 / 已中断 / 未发送) stay on the prose face.
                    style = com.hermes.client.ui.tuning.tunedStatus(!isBot && !unsentLine && rowRuntime?.phase?.isActive == true), // TUNING-TEMP
                    // 未发送 borrows the same red as 运行失败 rather than inventing a tone: both are
                    // "this did not work", and a second red would have to justify itself in
                    // design-conformance.json (docs/DESIGN.md §7).
                    color = when {
                        session.localSendInProgress -> statusColor(StatusTone.RUNNING)
                        isBot || session.pendingCreationUnconfirmed -> MaterialTheme.colorScheme.outline
                        unsentLine -> statusColor(StatusTone.BAD)
                        rowRuntime?.chat?.remoteRunning == true -> statusColor(StatusTone.RUNNING)
                        rowRuntime?.chat?.replySync != null -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> runtimeColor(rowRuntime!!.phase)
                    },
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        // `w-7`, and the mock keeps the column even when it is empty (`<div class="w-7 shrink-0">`).
        // Always reserving it is the point: the spinner, the status dot and the unread dot land on
        // one vertical line, and every title truncates at the same x whether or not its row has an
        // indicator.
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { trailing?.invoke() }
    }

    if (menuOpen) {
        val currentLabel = projectLabelOf(session, defaultProjectPath)
            ?: localized(language, "默认项目", "Default project")
        com.hermes.client.ui.components.RowActionSheet(
            typeLabel = localized(language, "会话", "Chat"),
            title = session.title,
            onDismiss = { menuOpen = false },
        ) {
            SessionActionItems(
                isPinned = isPinned,
                currentProjectLabel = currentLabel,
                moveEnabled = moveEnabled,
                onTogglePin = { menuOpen = false; onTogglePin() },
                onRename = { menuOpen = false; renaming = true },
                onMoveToProject = { menuOpen = false; onMoveToProject() },
                // Archiving ALWAYS asks (docs/DESIGN.md §5.2, HG-5). This used to call onArchive()
                // straight from the menu while `confirmingArchive` sat here unreachable, so the
                // list archived on one tap and the chat page's same action asked — the two were
                // documented as identical and had not been for months. The mock's trailing
                // 「可在归档箱恢复」 is extra reassurance, not a replacement for the dialog.
                onArchive = { menuOpen = false; confirmingArchive = true },
                onDelete = { menuOpen = false; confirmingDelete = true },
            )
        }
    }

    if (renaming) {
        var title by remember { mutableStateOf(session.title) }
        SessionActionDialog(
            feedback = feedback,
            title = localized(language, "重命名会话", "Rename session"),
            action = localized(language, "保存", "Save"),
            pendingLabel = localized(language, "保存中…", "Saving…"),
            enabled = title.isNotBlank(),
            onDismiss = { renaming = false },
            onConfirm = {
                feedback.submit({ onRename(title.trim()) }) {
                    renaming = false
                    Toast.makeText(context, localized(language, "已保存", "Saved"), Toast.LENGTH_SHORT).show()
                }
            },
            onRefresh = onRefreshMutation,
        ) {
            OutlinedTextField(
                value = title,
                enabled = !feedback.pending,
                onValueChange = { title = it },
                singleLine = true,
            )
        }
    }

    if (confirmingArchive) {
        SessionActionDialog(
            feedback = feedback,
            title = localized(language, "归档这个对话？", "Archive this conversation?"),
            action = localized(language, "归档", "Archive"),
            pendingLabel = localized(language, "归档中…", "Archiving…"),
            onDismiss = { confirmingArchive = false },
            onConfirm = {
                feedback.submit(onArchive) {
                    confirmingArchive = false
                    Toast.makeText(context, localized(language, "已归档", "Archived"), Toast.LENGTH_SHORT).show()
                }
            },
            onRefresh = onRefreshMutation,
        ) {
            Text(localized(language,
                "归档后它会从会话列表移到「已归档」，随时可以恢复。",
                "It moves out of your conversation list into 已归档, and you can restore it any time.",
            ))
        }
    }

    if (confirmingDelete) {
        SessionActionDialog(
            feedback = feedback,
            title = localized(language, "删除会话？", "Delete session?"),
            action = localized(language, "删除", "Delete"),
            pendingLabel = localized(language, "删除中…", "Deleting…"),
            destructive = true,
            onDismiss = { confirmingDelete = false },
            onConfirm = {
                feedback.submit(onDelete) {
                    confirmingDelete = false
                    Toast.makeText(context, localized(language, "已删除", "Deleted"), Toast.LENGTH_SHORT).show()
                }
            },
            onRefresh = onRefreshMutation,
        ) {
            Text(localized(language, "“${session.title}”将被永久删除。已分享的网页仍可访问，可在设置的「我的分享」中撤销。", "\"${session.title}\" will be permanently deleted. Links remain available until revoked in Settings → My shares."))
        }
    }
}

/**
 * The five actions a live session row offers, in the mock's order.
 *
 * Its own composable so the Roborazzi goldens can draw them without a live `ModalBottomSheet`
 * (`sessions.chats.default.row-menu.*` in `ScreenshotTest`), and so the archived list's shorter set sits beside it as an
 * obvious sibling rather than a copy.
 *
 * Copy is the mock's: 「移动到项目」 without the ellipsis (the chevron already says a picker
 * follows), and 归档会话 / 删除会话 spelled out because a sheet titled with the session name reads
 * better with the noun repeated than with a bare verb.
 */
@Composable
internal fun SessionActionItems(
    isPinned: Boolean,
    currentProjectLabel: String,
    moveEnabled: Boolean,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onMoveToProject: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val language = LocalAppLanguage.current
    com.hermes.client.ui.components.RowActionItem(
        icon = Icons.Rounded.PushPin,
        label = if (isPinned) localized(language, "取消置顶", "Unpin") else localized(language, "置顶", "Pin"),
        onClick = onTogglePin,
    )
    com.hermes.client.ui.components.RowActionItem(
        icon = Icons.Rounded.Edit,
        label = localized(language, "重命名", "Rename"),
        onClick = onRename,
    )
    com.hermes.client.ui.components.RowActionItem(
        icon = com.hermes.client.ui.components.FolderStrokeIcon,
        label = localized(language, "移动到项目", "Move to project"),
        // The project moved from a subline 「当前：X」 to the row's trailing edge, per the mock. It
        // is the row's current VALUE, and a value belongs where the chevron that changes it is.
        value = currentProjectLabel,
        onClick = onMoveToProject,
        // The gateway refuses to move a running session (4009); grey it out rather than let the
        // tap fail.
        enabled = moveEnabled,
    )
    com.hermes.client.ui.components.RowActionItem(
        // The house stroke box, not Material's filled `Icons.Rounded.Archive`. The mock draws a
        // stroke box, and the same action already uses this glyph in the top bar and on the
        // archived list — one screen had been showing two archive icons.
        icon = com.hermes.client.ui.components.ArchiveBoxIcon,
        label = localized(language, "归档会话", "Archive"),
        hint = localized(language, "可在归档箱恢复", "Restorable"),
        onClick = onArchive,
    )
    com.hermes.client.ui.components.RowActionDivider()
    com.hermes.client.ui.components.RowActionItem(
        icon = Icons.Rounded.Delete,
        label = localized(language, "删除会话", "Delete"),
        hint = localized(language, "不可撤销", "Permanent"),
        destructive = true,
        onClick = onDelete,
    )
}

/**
 * The status line's text, or null when there is nothing to say.
 *
 * Never returns a blank string, and that is the whole point: a composed text node still occupies a
 * full line box when its content is empty, so a
 * blank label silently promotes the row from Material's two-line height (72dp) to its three-line
 * height (88dp) and — because three-line list items are top-aligned rather than centred — leaves
 * 40dp of empty space below the subline. Pinned by SessionStatusLineTest.
 */
internal fun sessionStatusLine(
    runtime: SessionRuntime?,
    language: com.hermes.client.ui.localization.AppLanguage,
    hasUnsent: Boolean = false,
): String? {
    if (sessionStatusIsUnsent(runtime, hasUnsent)) return localized(language, "未发送", "Not sent")
    val value = runtime ?: return null
    if (value.chat.remoteRunning && !value.phase.isActive) return localized(language, "会话运行中", "Conversation running")
    if (value.phase == SessionRunPhase.IDLE && !value.hasRunningProcesses) return null
    if (value.phase == SessionRunPhase.COMPLETED_UNREAD) when (value.chat.replySync) {
        com.hermes.client.ui.chat.ReplySync.CHECKING -> return localized(language, "正在同步", "Syncing")
        com.hermes.client.ui.chat.ReplySync.INCOMPLETE -> return localized(language, "待核对", "Unconfirmed")
        null -> Unit
    }
    return runtimeLabel(value, language).takeIf { it.isNotBlank() }
}

/**
 * Whether the status line is reporting a refused send rather than a run (HG-49).
 *
 * A message that was submitted and refused outranks every SETTLED state — idle, 已完成, 运行失败,
 * 已中断 — because it is the one thing on the row that is waiting on the user, and unlike a run it
 * will not resolve itself. It does NOT outrank a run still in flight: what is happening now is more
 * informative, and the unsent message is still there when the run ends.
 *
 * Pure so that precedence is unit-testable without a Compose runtime, exactly like
 * [sessionRowTrailing] and [sessionStatusPaint].
 */
internal fun sessionStatusIsUnsent(runtime: SessionRuntime?, hasUnsent: Boolean): Boolean =
    hasUnsent && runtime?.phase?.isActive != true

private fun runtimeLabel(runtime: SessionRuntime, language: com.hermes.client.ui.localization.AppLanguage): String {
    if (!runtime.phase.isActive && runtime.hasRunningProcesses) {
        val count = runtime.chat.backgroundProcesses.count { it.running }
        return localized(language, "后台任务运行中 · $count", "$count background task(s) running")
    }
    return when (runtime.phase) {
    SessionRunPhase.SUBMITTING -> localized(language, "正在发送…", "Sending…")
    SessionRunPhase.THINKING -> localized(language, "思考中…", "Thinking…")
    SessionRunPhase.STREAMING -> localized(language, "正在输出…", "Responding…")
    SessionRunPhase.USING_TOOL -> runtime.toolName?.let {
        localized(language, "正在使用 ${toolDisplayName(it, language)}…", "Using ${toolDisplayName(it, language)}…")
    } ?: localized(language, "正在使用工具…", "Using a tool…")
    SessionRunPhase.WAITING_APPROVAL -> localized(language, "等待你的确认", "Waiting for approval")
    SessionRunPhase.WAITING_CLARIFICATION -> localized(language, "等待你的回答", "Waiting for your answer")
    SessionRunPhase.WAITING_ATTENTION -> localized(language, "等待你处理", "Needs your attention")
    SessionRunPhase.RECONNECTING -> localized(language, "正在恢复连接…", "Reconnecting…")
    SessionRunPhase.COMPLETED_UNREAD -> localized(language, "已完成", "Completed")
    SessionRunPhase.FAILED -> localized(language, "运行失败", "Run failed")
    SessionRunPhase.INTERRUPTED -> localized(language, "已中断", "Interrupted")
    SessionRunPhase.IDLE -> ""
    }
}

private fun toolDisplayName(raw: String, language: com.hermes.client.ui.localization.AppLanguage): String = when {
    raw.contains("search", ignoreCase = true) -> localized(language, "搜索", "Search")
    raw.contains("browser", ignoreCase = true) -> localized(language, "浏览器", "Browser")
    raw.contains("terminal", ignoreCase = true) || raw.contains("shell", ignoreCase = true) -> localized(language, "终端", "Terminal")
    else -> raw.substringAfterLast('.').replace('_', ' ').take(18)
}

/** What the row's trailing slot shows. Pure so the terminal-state rule is unit-testable. */
internal enum class SessionRowTrailing { RUNTIME, UNREAD, NONE }

/**
 * Active work always shows its indicator; otherwise unread wins; a finished run shows the green
 * completed dot only. 已中断 / 运行失败 keep their status line but no dot: the neutral terminal
 * dot sat 1dp from the unread dot and read as unread (docs/DESIGN.md §5.2, decision 2026-09-02).
 */
internal fun sessionRowTrailing(runtime: SessionRuntime?, unread: Boolean): SessionRowTrailing = when {
    runtime?.hasActiveWork == true || runtime?.chat?.remoteRunning == true -> SessionRowTrailing.RUNTIME
    unread -> SessionRowTrailing.UNREAD
    runtime?.phase == SessionRunPhase.COMPLETED_UNREAD && runtime.chat.replySync == null -> SessionRowTrailing.RUNTIME
    else -> SessionRowTrailing.NONE
}

/**
 * Which colour SOURCE a runtime phase draws from. Split out of [runtimeColor] so the mapping is
 * testable without a Compose runtime — in particular that COMPLETED_UNREAD no longer resolves to
 * the brand colour.
 */
internal enum class SessionStatusPaint { WAITING, FAILED, COMPLETED, RUNNING }

internal fun sessionStatusPaint(phase: SessionRunPhase): SessionStatusPaint = when (phase) {
    SessionRunPhase.WAITING_APPROVAL, SessionRunPhase.WAITING_CLARIFICATION,
    SessionRunPhase.WAITING_ATTENTION -> SessionStatusPaint.WAITING
    SessionRunPhase.FAILED -> SessionStatusPaint.FAILED
    SessionRunPhase.COMPLETED_UNREAD -> SessionStatusPaint.COMPLETED
    // Everything left is a run in flight — thinking, streaming, using a tool, reconnecting.
    else -> SessionStatusPaint.RUNNING
}

@Composable
private fun runtimeColor(phase: SessionRunPhase) = when (sessionStatusPaint(phase)) {
    SessionStatusPaint.WAITING -> statusColor(StatusTone.WARN)
    SessionStatusPaint.FAILED -> statusColor(StatusTone.BAD)
    // Deliberately NOT primary: with a blue brand, a blue "done" is indistinguishable from the
    // chrome around it (section headers, FAB). Green carries the status; see StatusColors.kt.
    SessionStatusPaint.COMPLETED -> statusColor(StatusTone.GOOD)
    // Its own hue, not onSurfaceVariant. This used to be the same grey as the subline beside it,
    // so a running session looked exactly like a parked one (DESIGN.md §2.1, decision 2026-09-10).
    // StatusTone.RUNNING is a deep blue on paper (#0369A1) and cyan on the dark surface (#67E8F9).
    SessionStatusPaint.RUNNING -> statusColor(StatusTone.RUNNING)
}

@Composable
private fun RuntimeIndicator(runtime: SessionRuntime) {
    val phase = runtime.phase
    val color = runtimeColor(phase)
    if ((phase.isActive || runtime.hasRunningProcesses || runtime.chat.remoteRunning) &&
        phase !in setOf(
            SessionRunPhase.WAITING_APPROVAL,
            SessionRunPhase.WAITING_CLARIFICATION,
            SessionRunPhase.WAITING_ATTENTION,
        )
    ) {
        // Blue with a faint track under it, per the design source — not the cyan the status TEXT
        // uses, and not Material's bare trackless arc. The words carry what is happening; the
        // spinner only says that something is (docs/DESIGN.md §5.2). These four literals now live
        // in RunSpinner, which the model sheet shares.
        com.hermes.client.ui.components.RunSpinner(size = 18.dp)
    } else {
        // The DOT is a mark, so waiting draws it in the bright graphic amber while the sentence
        // beside it stays on the deep text amber (StatusColors.kt). Every other tone uses one
        // colour for both.
        val dot = if (sessionStatusPaint(phase) == SessionStatusPaint.WAITING) {
            com.hermes.client.ui.theme.warnGraphicColor()
        } else {
            color
        }
        Box(
            Modifier
                .size(10.dp)
                .background(dot, androidx.compose.foundation.shape.CircleShape),
        )
    }
}

@Composable
private fun UnreadIndicator() {
    Box(
        Modifier
            .size(9.dp)
            .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape),
    )
}


/**
 * Which segments the Chats row shows. The row carries CONTENT — which batch of chats you are
 * looking at — so it holds Bots and nothing else; Projects and Archive organise chats and live in
 * the overflow menu instead (docs/DESIGN.md §5.16, 2026-09-09). With no messaging channel there
 * is only one batch, so the row is empty and the caller renders nothing at all.
 */
internal fun chatsSegmentModes(showBots: Boolean): List<ViewMode> =
    if (showBots) listOf(ViewMode.SESSIONS, ViewMode.BOTS) else emptyList()

/**
 * `[avatar 36] 会话 [search][more]`. Search keeps a top-bar slot on purpose: it is how you find a
 * chat you cannot name, and burying it would cost a tap without buying any room. The overflow
 * holds the two pages that organise chats rather than show them — so the centred title now has
 * 52dp on the left against two actions on the right, which is why it has its own screenshot.
 */
@Composable
internal fun ChatsTopBar(
    activeProfile: String?,
    onOpenCard: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenArchived: () -> Unit,
    visibleProfiles: List<String> = listOfNotNull(activeProfile),
    currentFilter: Set<String>? = null,
    onFilter: (Set<String>?) -> Unit = {},
) {
    val language = LocalAppLanguage.current
    var menuOpen by remember { mutableStateOf(false) }
    com.hermes.client.ui.components.HermesTopBar(
        title = localized(language, "会话", "Chats"),
        navigationIcon = {
            // The active profile's avatar IS the identity signal — and the door to
            // the card page, the app's only profile-switch point.
            IconButton(onClick = onOpenCard) {
                if (visibleProfiles.isEmpty()) Icon(com.hermes.client.ui.nav.GearIcon, localized(language, "设置", "Settings")) else Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                    visibleProfiles.take(3).forEach { name ->
                        com.hermes.client.ui.components.ProfileAvatar(name, size = if (visibleProfiles.size == 1) com.hermes.client.ui.tuning.tunedAvatarSize() else 18.dp)
                    }
                }
            }
        },
        centered = true,
        centeredHeight = com.hermes.client.ui.tuning.tunedTopBarHeight(), // TUNING-TEMP
        actions = {
            // A 20dp glyph in a full 48dp touch target. The mock's `w-8 h-8` button is NOT a size
            // to copy: it only ever paints on `hover:bg-stone-200/50`, so at rest those 32px are
            // invisible and the glyph is the whole of what is drawn. Sizing the button to 32dp
            // would import nothing visible and cost the touch target — Android has no hover.
            var filtering by remember { mutableStateOf(false) }
            IconButton(onClick = onOpenSearch) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = localized(language, "搜索", "Search"),
                    modifier = Modifier.size(com.hermes.client.ui.tuning.tunedTopBarGlyph()), // TUNING-TEMP
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = localized(language, "更多", "More"),
                        modifier = Modifier.size(com.hermes.client.ui.tuning.tunedTopBarGlyph()), // TUNING-TEMP
                    )
                }
                if (filtering) com.hermes.client.ui.components.RolePickerSheet(
                    names = visibleProfiles,
                    title = localized(language, "筛选角色", "Filter by role"),
                    selected = currentFilter ?: visibleProfiles.toSet(),
                    multiple = true,
                    onAll = { onFilter(null) },
                    onPick = { name ->
                        val selected = currentFilter ?: visibleProfiles.toSet()
                        onFilter(if (name in selected) selected - name else selected + name)
                    },
                    onDismiss = { filtering = false },
                )
                // Same menu shape as the chat screen's (docs/DESIGN.md §5.4): navigation first,
                // 20dp leading glyphs, 16dp corners on `surface`.
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    if (visibleProfiles.size > 1) DropdownMenuItem(
                        leadingIcon = { Icon(com.hermes.client.ui.components.RoleFilterIcon, null, Modifier.size(20.dp)) },
                        text = { Text(localized(language, "筛选角色", "Filter by role")) },
                        onClick = { menuOpen = false; filtering = true },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(com.hermes.client.ui.components.FolderStrokeIcon, contentDescription = null, Modifier.size(20.dp))
                        },
                        text = { Text(localized(language, "项目", "Projects")) },
                        onClick = { menuOpen = false; onOpenProjects() },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(com.hermes.client.ui.components.ArchiveBoxIcon, contentDescription = null, Modifier.size(20.dp))
                        },
                        text = { Text(localized(language, "已归档", "Archived")) },
                        onClick = { menuOpen = false; onOpenArchived() },
                    )
                }
            }
        },
    )
}

/**
 * The Chats segment row. Extracted so its width can be pinned by a screenshot test — at most two
 * labels now that Projects and Archive have moved out, but the tightest case (English at
 * fontScale 1.3) is still one that would only ever be noticed on a device.
 */
@Composable
internal fun ChatsSegmentedRow(
    tabs: List<Pair<ViewMode, String>>,
    selected: ViewMode,
    onSelect: (ViewMode) -> Unit,
) {
    // Icons are back here, and only here. They were dropped on 2026-09-01 because four segments
    // left 91.5dp per cell and the glyphs squeezed the labels; two segments give ~183dp, so that
    // constraint is gone. The other five switches stay text-only — they sit inside settings forms
    // where a glyph would be decoration, not a landmark. The check glyph stays gone everywhere:
    // that one shifted labels sideways on every switch, which no amount of width fixes.
    com.hermes.client.ui.components.SegmentedCapsule(
        options = tabs.map { it.first },
        selected = selected,
        onSelect = onSelect,
        label = { mode -> tabs.first { it.first == mode }.second },
        icon = { mode ->
            when (mode) {
                ViewMode.SESSIONS -> com.hermes.client.ui.components.ChatBubbleStrokeIcon
                ViewMode.BOTS -> com.hermes.client.ui.components.BotStrokeIcon
            }
        },
        // `px-4 pt-1 pb-1.5` in the mock.
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
    )
}
