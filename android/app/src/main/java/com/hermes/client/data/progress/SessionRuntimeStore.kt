package com.hermes.client.data.progress

import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.GatewayRpcException
import com.hermes.client.data.network.LifecycleEventDto
import com.hermes.client.data.repository.SeenTurn
import com.hermes.client.data.repository.lifecycleCursorPreferenceName
import com.hermes.client.data.network.RELAY_RESPONSE_TOO_LARGE_CODE
import com.hermes.client.data.network.ServerEvent
import com.hermes.client.data.network.ServerRequests
import com.hermes.client.data.network.bool
import com.hermes.client.data.network.str
import com.hermes.client.data.network.todoCounts
import com.hermes.client.data.diagnostics.DebugLog
import com.hermes.client.data.repository.ChatMediaRepository
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ActiveSessionStatus
import com.hermes.client.data.repository.PersistedClarify
import com.hermes.client.data.repository.PersistedQuestion
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SessionPhaseRecord
import com.hermes.client.data.repository.SessionPhaseSnapshot
import com.hermes.client.data.repository.SessionReadMarkers
import com.hermes.client.data.repository.SessionReadStore
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.data.repository.SessionAccess
import com.hermes.client.data.repository.SessionAccessState
import com.hermes.client.data.repository.SUBAGENT_STATUS_EVENTS
import com.hermes.client.data.repository.reconcileSubagents
import com.hermes.client.data.repository.withoutCompletedSubagents
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.ui.chat.ReplySync
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.DeliveryState
import com.hermes.client.domain.ImageTransferState
import com.hermes.client.domain.Role
import com.hermes.client.ui.chat.ChatUiState
import com.hermes.client.ui.chat.ClarifyQuestion
import com.hermes.client.ui.chat.ClarifyRequest
import com.hermes.client.ui.chat.markInterrupted
import com.hermes.client.ui.chat.organizedForDisplay
import com.hermes.client.ui.chat.reduce
import com.hermes.client.ui.chat.approvalNoLongerOpenNotice
import com.hermes.client.ui.chat.clarifyExpiredNotice
import com.hermes.client.ui.chat.withApprovalAnswered
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.chat.withServerRequestCancelled
import com.hermes.client.ui.chat.withUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CoroutineStart
import java.util.concurrent.ConcurrentHashMap

data class SessionRuntimeKey(
    val profile: String?,
    val sessionId: String,
    /** Opaque account-mode Mac route; null for legacy sessions. */
    val deviceId: String? = null,
)

/** List-only evidence never registers a chat, mutates read receipts or grants control. */
internal data class ListRunHint(
    val running: Boolean,
    val terminal: Long,
    val occurred: Long,
) {
    fun project(key: SessionRuntimeKey, runtime: SessionRuntime?): SessionRuntime? {
        if (runtime != null && (runtime.key != key || runtime.phase.isActive ||
                runtime.lastTerminalAt != terminal || runtime.occurredAt != occurred)) return runtime
        if (runtime == null && (terminal != 0L || occurred != 0L || !running)) return null
        val base = runtime ?: SessionRuntime(key)
        return base.copy(chat = base.chat.copy(remoteRunning = running))
    }
}

enum class ManualHistoryResult { CHANGED, UNCHANGED, BUSY }

/**
 * Upstream's list-level "something changed" broadcast.
 *
 * It names no session — it is about the list, not about one conversation — which is why every one
 * of them used to be dropped by the session-scoped event path. Two screens act on it now: the
 * session list refreshes, and [SessionRuntimeStore] asks about the conversations on screen.
 * Declared here rather than inside the store's private companion so both can name the same string.
 */
internal const val SESSIONS_CHANGED_EVENT = "sessions.changed"

enum class SessionRunPhase {
    IDLE,
    SUBMITTING,
    THINKING,
    STREAMING,
    USING_TOOL,
    WAITING_APPROVAL,
    WAITING_CLARIFICATION,
    WAITING_ATTENTION,
    RECONNECTING,
    COMPLETED_UNREAD,
    FAILED,
    INTERRUPTED,
}

/**
 * Outcomes a row keeps showing until the user opens the chat (docs/DESIGN.md §5.2). A stop
 * issued from this app is deliberately NOT one of these: markInterrupted goes straight to IDLE.
 */
val SessionRunPhase.isTerminalVerdict: Boolean
    get() = this == SessionRunPhase.COMPLETED_UNREAD ||
        this == SessionRunPhase.INTERRUPTED ||
        this == SessionRunPhase.FAILED

val SessionRunPhase.isActive: Boolean
    get() = this in setOf(
        SessionRunPhase.SUBMITTING,
        SessionRunPhase.THINKING,
        SessionRunPhase.STREAMING,
        SessionRunPhase.USING_TOOL,
        SessionRunPhase.WAITING_APPROVAL,
        SessionRunPhase.WAITING_CLARIFICATION,
        SessionRunPhase.WAITING_ATTENTION,
        SessionRunPhase.RECONNECTING,
    )

data class SessionRuntime(
    val key: SessionRuntimeKey,
    val liveHandle: String? = null,
    val chat: ChatUiState = ChatUiState.empty(),
    val phase: SessionRunPhase = SessionRunPhase.IDLE,
    val toolName: String? = null,
    val lastEventAt: Long = 0L,
    val startedLocally: Boolean = false,
    /** Session title as last reported by Hermes (lifecycle event or an opened chat); null if unknown. */
    val title: String? = null,
    /** Todo counts from the latest `todo` tool result; 0/0 until the run reports a list. */
    val todoDone: Int = 0,
    val todoTotal: Int = 0,
    /** Wall-clock start of the current or most recent run; drives the elapsed chronometer. */
    val runStartedAt: Long? = null,
    /** When the run last reached a terminal state (complete/error/idle); 0 = never. */
    val lastTerminalAt: Long = 0L,
    /** When the state now described by [phase] happened — event time, not sync time. */
    val occurredAt: Long = 0L,
    /**
     * The active phase this run was in when the socket dropped; restored once it is back. Only
     * meaningful while [phase] is RECONNECTING and cleared by [normalized] otherwise.
     */
    val phaseBeforeReconnect: SessionRunPhase? = null,
    // Only compare server-stamped history against a server-stamped start, never the phone clock.
    val observedStart: Long? = null,
    val previousReplyId: Long? = null,
) {
    val hasRunningProcesses: Boolean get() = chat.backgroundProcesses.any { it.running }
    val hasRunningSubagents: Boolean get() = chat.subagents.any { it.active }
    val hasActiveWork: Boolean get() = phase.isActive || hasRunningProcesses || hasRunningSubagents
}

/**
 * The store's invariant, applied to every committed runtime: [SessionRuntime.phase] is the single
 * source of truth for "is this turn running". `isGenerating` is derived from it, and a phase that
 * is not active leaves no assistant bubble streaming.
 *
 * Every session-level terminal writer (an observed `run.completed`, `session.info{running:false}`,
 * finishLocal, markFailed) used to clear phase and isGenerating and forget the bubble, so a turn
 * that had finished on the Mac kept rendering "生成中" with a live chronometer for as long as the
 * process lived, and the unlocked composer let a second live bubble stack under it (HG-6, HG-7).
 * Normalizing here instead of fixing each writer means a writer that forgets cannot desync the
 * committed state.
 *
 * The same rule covers the pending cards: an approval or clarify request is only meaningful while
 * the run is waiting on it. Hermes answers an unanswered approval itself (deny after the timeout)
 * and moves on without telling the client, so a card that outlives the run came back as a modal
 * 需要审批 sheet on the next open of a finished conversation, and answering it flipped the finished
 * session to a phantom 思考中 (emulator pass, 2026-09-06).
 */
internal fun SessionRuntime.normalized(): SessionRuntime {
    val active = phase.isActive
    val messages = if (active) chat.messages else chat.messages.map { message ->
        if (message.role == Role.ASSISTANT && message.isStreaming) {
            message.copy(isStreaming = false).organizedForDisplay()
        } else message
    }
    return copy(
        chat = chat.copy(
            replySync = if (active || phase == SessionRunPhase.FAILED || phase == SessionRunPhase.INTERRUPTED)
                null else chat.replySync,
            remoteRunning = !active && chat.remoteRunning,
            isGenerating = active,
            runStartedAt = if (active) runStartedAt else null,
            messages = messages,
            pendingApproval = if (active) chat.pendingApproval else null,
            queuedApprovals = if (active) chat.queuedApprovals else emptyList(),
            pendingClarify = if (active) chat.pendingClarify else null,
        ),
        phaseBeforeReconnect = if (phase == SessionRunPhase.RECONNECTING) phaseBeforeReconnect else null,
    )
}

/**
 * A reconnect used to collapse every active phase into THINKING, so a run that was waiting for the
 * user came back as "思考中" and nobody was told they were being waited on (HG-8). Pending cards are
 * authoritative for approval and clarification; WAITING_ATTENTION is known only to the observer,
 * so it is remembered across the outage.
 */
internal fun SessionRuntime.restoredPhaseAfterReconnect(): SessionRunPhase = when {
    chat.pendingApproval != null -> SessionRunPhase.WAITING_APPROVAL
    chat.pendingClarify != null -> SessionRunPhase.WAITING_CLARIFICATION
    else -> phaseBeforeReconnect
        ?.takeIf { it.isActive && it != SessionRunPhase.RECONNECTING }
        ?: SessionRunPhase.THINKING
}

/**
 * Process-lifetime source of truth for every live conversation.
 *
 * A ChatViewModel belongs to one navigation entry and is destroyed when the user returns to the
 * sessions list. Gateway events do not stop then, so collecting them in that ViewModel loses all
 * reasoning/deltas produced off-screen. This singleton folds the hot WebSocket stream once and
 * keeps per-session snapshots that both the list and any chat screen can observe.
 */
class SessionRuntimeStore(
    private val chatRepository: ChatRepository,
    private val appScope: CoroutineScope,
    private val profiles: ProfileManager,
    private val readStore: SessionReadMarkers? = null,
    /**
     * Cross-process snapshot of run state (HG-31). Null in tests and in any build that does not
     * want it: null means nothing is written and nothing is restored, so the store behaves
     * exactly as it did before this existed.
     */
    private val phaseStore: SessionPhaseSnapshot? = null,
    private val sessionRepository: SessionRepository? = null,
    private val mediaRepository: ChatMediaRepository? = null,
    private val accountSessions: AccountSessionManager? = null,
    /** Wall clock, injectable so staleness and expiry can be driven by a test. */
    private val clock: () -> Long = { System.currentTimeMillis() },
    /**
     * Whether the foreground watchdog runs. Off by default so a test's advanceUntilIdle never
     * chases a rescheduling timer; production turns it on (AppModule).
     */
    private val watchdogEnabled: Boolean = false,
    private val sendReadReceipt: (suspend (String) -> Unit)? = null,
) {
    internal fun launchSessionCreation(
        context: kotlin.coroutines.CoroutineContext,
        block: suspend CoroutineScope.() -> Unit,
    ): kotlinx.coroutines.Job = appScope.launch(context, block = block)

    internal val sendListFeedback = MutableStateFlow<Map<String, SendListFeedback>>(emptyMap())

    internal fun publishSendListFeedback(entry: SendListFeedback) {
        sendListFeedback.update { entries ->
            val next = entries + (entry.id to entry)
            val expired = next.values.filter { it.accepted }.sortedByDescending { it.startedAt }.drop(64)
            next - expired.map { it.id }.toSet()
        }
    }

    internal fun reserveSendListFeedback(entry: SendListFeedback): Boolean {
        while (true) {
            val current = sendListFeedback.value
            if (entry.id in current) return false
            if (sendListFeedback.compareAndSet(current, current + (entry.id to entry))) return true
        }
    }

    internal fun updateSendListFeedback(id: String, change: (SendListFeedback) -> SendListFeedback?) {
        sendListFeedback.update { entries ->
            val entry = entries[id] ?: return@update entries
            val next = change(entry)
            if (next == null) entries - id else entries + (id to next)
        }
    }

    internal fun rekeySendListFeedback(provisionalId: String, recoveredId: String) {
        sendListFeedback.update { entries ->
            val entry = entries[provisionalId] ?: return@update entries
            (entries - provisionalId) + (recoveredId to entry.copy(id = recoveredId))
        }
    }

    internal fun reconcileSendListFeedback(
        route: com.hermes.client.data.auth.AccountRoutingContext,
        rows: List<com.hermes.client.domain.Session>,
    ) {
        sendListFeedback.update { entries ->
            entries.map { (id, entry) ->
                if (entry.owner.accountId != route.accountId || entry.owner.deviceId != route.deviceId ||
                    rows.none(entry::caughtUp)
                ) id to entry
                else id to entry.copy(synchronized = true, previewTitle = "")
            }.toMap()
        }
    }

    private val deliveryReceipts = LinkedHashSet<Pair<String, String>>()

    internal fun recordDeliveryReceipt(token: String, messageId: String) = synchronized(deliveryReceipts) {
        deliveryReceipts.add(token to messageId)
        if (deliveryReceipts.size > 256) deliveryReceipts.remove(deliveryReceipts.first())
        Unit
    }

    internal fun hasDeliveryReceipt(token: String, messageId: String): Boolean =
        synchronized(deliveryReceipts) { token to messageId in deliveryReceipts }

    // One-shot dialog handoff only. A message id is never an authorization to switch or send.
    private val modelQuestions = linkedSetOf<String>()

    internal fun deferModelQuestion(id: String) = synchronized(modelQuestions) {
        modelQuestions.add(id)
        if (modelQuestions.size > 64) modelQuestions.remove(modelQuestions.first())
    }

    internal fun takeModelQuestion(id: String): Boolean = synchronized(modelQuestions) { modelQuestions.remove(id) }

    private val activeSendJobs = java.util.concurrent.ConcurrentHashMap<SessionRuntimeKey, kotlinx.coroutines.Job>()

    internal fun activeSend(key: SessionRuntimeKey): kotlinx.coroutines.Job? = activeSendJobs[key]

    internal fun activeSendsOnDevice(deviceId: String): List<kotlinx.coroutines.Job> =
        activeSendJobs.entries.filter { it.key.deviceId == deviceId }.map { it.value }

    internal fun launchSend(
        key: SessionRuntimeKey,
        context: kotlin.coroutines.CoroutineContext,
        block: suspend CoroutineScope.() -> Unit,
    ): kotlinx.coroutines.Job {
        val job = appScope.launch(context, start = kotlinx.coroutines.CoroutineStart.LAZY, block = block)
        activeSendJobs.putIfAbsent(key, job)?.let { existing ->
            job.cancel()
            return existing
        }
        job.invokeOnCompletion { activeSendJobs.remove(key, job) }
        job.start()
        return job
    }

    private val _runtimes = MutableStateFlow<Map<SessionRuntimeKey, SessionRuntime>>(emptyMap())
    val runtimes: StateFlow<Map<SessionRuntimeKey, SessionRuntime>> = _runtimes.asStateFlow()
    private var pendingAttachmentOwner: String? = null

    /** Compose calls this only after account storage is available; app startup stays lazy. */
    fun bindPendingAttachmentOwner(owner: String) {
        if (pendingAttachmentOwner == owner) return
        if (pendingAttachmentOwner != null) {
            sendListFeedback.value = emptyMap()
            _runtimes.value.values.flatMap { it.chat.pendingAttachments }.forEach { it.stagedFile?.delete() }
            _runtimes.update { map -> map.mapValues { (_, runtime) -> runtime.copy(chat = runtime.chat.copy(pendingAttachments = emptyList())) } }
        }
        pendingAttachmentOwner = owner
    }
    private val _unreadTokens = MutableStateFlow<Set<String>>(emptySet())
    val unreadTokens: StateFlow<Set<String>> = _unreadTokens.asStateFlow()

    private val aliases = ConcurrentHashMap<String, SessionRuntimeKey>()
    /**
     * Events that arrived for a session id nothing is aliased to yet — a run started on the Mac,
     * a scheduled run, a handle the phone has not resumed. They used to be dropped on the floor
     * (observed as `unmatched reasoning.delta … awaiting history reconciliation`); a dropped
     * message.complete then left the turn open until the lifecycle inbox caught up minutes
     * later. Held briefly and replayed in order the moment an alias for that id appears.
     */
    private val pendingEvents = ConcurrentHashMap<String, ArrayDeque<Pair<Long, ServerEvent>>>()
    private val replaying = ThreadLocal<Boolean>()
    private val processPollJobs = ConcurrentHashMap<SessionRuntimeKey, Job>()
    private val processPollGraceRemaining = ConcurrentHashMap<SessionRuntimeKey, Int>()
    private val historyReconcileJobs = ConcurrentHashMap<SessionRuntimeKey, Job>()
    private val reuseReconcileAt = ConcurrentHashMap<SessionRuntimeKey, Long>()

    /** Wall clock for gates that expire by quiet time; injectable so tests can age a runtime. */
    internal var nowProvider: () -> Long = { System.currentTimeMillis() }
    private data class RunScope(val login: String?, val device: String?, val profile: String, val generation: Int)
    private val visibleChecks = ConcurrentHashMap<SessionRuntimeKey, Job>()
    private class ProjectRead(val result: kotlinx.coroutines.Deferred<Map<String, Boolean>>, var observers: Int = 0)
    private val projectReads = mutableMapOf<RunScope, ProjectRead>()

    // Keep read-only cross-surface hints separate from chat ownership. A stopped list or
    // backgrounded chat cannot confirm progress again, so its last observation has a short lease.
    internal val notificationHints = MutableStateFlow<Map<SessionRuntimeKey, ListRunHint>>(emptyMap())
    private val notificationExpiry = ConcurrentHashMap<SessionRuntimeKey, Job>()

    @Synchronized
    private fun rememberProgress(key: SessionRuntimeKey, hint: ListRunHint) {
        notificationExpiry.remove(key)?.cancel()
        if (!hint.running) {
            notificationHints.update { it - key }
            return
        }
        notificationHints.update { it + (key to hint) }
        val timer = appScope.launch(start = CoroutineStart.LAZY) {
            delay(WATCHDOG_TICK_MS + 15_000L)
            synchronized(this@SessionRuntimeStore) {
                if (notificationExpiry[key] === coroutineContext[Job]) notificationHints.update { it - key }
            }
        }
        notificationExpiry.put(key, timer)?.cancel()
        timer.invokeOnCompletion { notificationExpiry.remove(key, timer) }
        timer.start()
    }

    private val hintExpiry = ConcurrentHashMap<SessionRuntimeKey, Job>()
    private val visible = ConcurrentHashMap.newKeySet<SessionRuntimeKey>()
    private val _visibleSessions = MutableStateFlow<Set<SessionRuntimeKey>>(emptySet())
    /** Sessions whose chat screen is currently composed (regardless of app foreground state). */
    val visibleSessions: StateFlow<Set<SessionRuntimeKey>> = _visibleSessions.asStateFlow()
    private data class ReadChange(
        val token: String,
        val unread: Boolean,
        val seen: SeenTurn? = null,
        val enrichOnly: Boolean = false,
    )
    private val readPersistenceQueue = Channel<ReadChange>(Channel.UNLIMITED)
    private val seenTurns = ConcurrentHashMap<String, SeenTurn>()
    private data class ObservedEnd(val occurred: Long, val event: String, val localTerminal: Long)
    private val observedEnds = ConcurrentHashMap<String, ObservedEnd>()
    private val receiptLoad = Mutex()
    private var receiptsReady = false

    suspend fun prepareLifecycleSync() = receiptLoad.withLock {
        if (!receiptsReady) {
            readStore?.seenTurns()?.forEach { (id, saved) ->
                seenTurns.compute(id) { _, current ->
                    when {
                        current == null -> saved
                        current.eventId.isEmpty() -> saved.copy(viewedAt = current.viewedAt, socketOnly = current.socketOnly)
                        else -> current
                    }
                }
            }
            receiptsReady = true
        }
    }

    private val reported = ConcurrentHashMap<String, String>()

    // The inbox read endpoint belongs to the signed-in installation. Network failure must
    // neither block the local write queue nor turn an already seen result into a new alert.
    private fun reportSeen(token: String, id: String, eventId: String) {
        val send = sendReadReceipt ?: return
        if (reported.put(id, eventId) == eventId) return
        appScope.launch {
            try {
                if (id == receiptId(token)) send(eventId) else reported.remove(id, eventId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reported.remove(id, eventId)
                DebugLog.log("lifecycle", "read acknowledgement failed: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun receiptId(token: String): String {
        val scope = accountSessions?.lifecycleCursorScope() ?: "legacy"
        return lifecycleCursorPreferenceName(scope) + "/" + token
    }

    /** Read marks queued for disk but not written yet: token to unread. See [overlayPendingReadMarks]. */
    private val pendingReadMarks = ConcurrentHashMap<String, Boolean>()
    @Volatile private var lastActiveKey: SessionRuntimeKey? = null
    // A composed chat screen stays "visible" while the phone is locked; only a visible chat in a
    // foreground app is actually being read. Completion folds use this to decide read vs unread.
    @Volatile private var appInForeground = false
    @Volatile private var connected = false
    private val lastProbeAt = ConcurrentHashMap<SessionRuntimeKey, Long>()
    /** A completed observer turn cannot be reopened by delayed socket deltas from that turn. */
    private val observedTerminalFence = ConcurrentHashMap.newKeySet<SessionRuntimeKey>()
    private val fenceProbeJobs = ConcurrentHashMap.newKeySet<SessionRuntimeKey>()
    /** Compare Connector timestamps only with other Connector timestamps, never the phone clock. */
    private val lastLifecycleOccurred = ConcurrentHashMap<SessionRuntimeKey, Long>()
    /**
     * Throttle for [onSessionsChanged]. The broadcast arrives in bursts — one per list mutation
     * upstream makes — and it names no session, so unlike [lastProbeAt] there is nothing to key it
     * by; one clock for the whole store is the honest shape.
     */
    @Volatile private var lastSessionsChangedProbeAt = 0L
    private val probeFailures = ConcurrentHashMap<SessionRuntimeKey, Int>()
    @Volatile private var watchdogJob: Job? = null
    /**
     * Until the disk snapshot has been applied, every key a live event or a read-mark has already
     * touched is remembered here, so the restore never overwrites fresher truth (HG-31).
     */
    private val _restoreComplete = MutableStateFlow(phaseStore == null)
    val restoreComplete = _restoreComplete.asStateFlow()
    @Volatile private var seeded = false
    private val touchedBeforeSeed = ConcurrentHashMap.newKeySet<SessionRuntimeKey>()
    private val _restoredKeys = MutableStateFlow<Set<SessionRuntimeKey>>(emptySet())
    /**
     * Runtimes whose phase came off disk and has not yet been confirmed by live evidence. The
     * notification coordinator suppresses cards for these: the row may honestly say "waiting", but
     * this process has not verified that claim, and a high-importance card asserts more than that.
     */
    val restoredKeys: StateFlow<Set<SessionRuntimeKey>> = _restoredKeys.asStateFlow()

    // Hilt creates this store before encrypted account storage can be opened.
    private val loginObserver by lazy {
        accountSessions?.let { manager ->
            var login = manager.session.value?.modelSyncGeneration
            appScope.launch(start = CoroutineStart.LAZY) {
                manager.session.map { it?.modelSyncGeneration }.distinctUntilChanged().collect {
                    if (it != login) {
                        notificationHints.value = emptyMap()
                        invalidateVisibleChecks()
                    }
                    login = it
                }
            }
        }
    }

    init {
        phaseStore?.let { store -> appScope.launch { seedAndPersist(store) } }
        readStore?.let { store ->
            appScope.launch {
                store.unread.collect { _unreadTokens.value = overlayPendingReadMarks(it, pendingReadMarks) }
            }
            // Serialize disk mutations. Launching one coroutine per mark can let a slower older
            // markUnread finish after markRead and resurrect a badge the user already cleared.
            appScope.launch {
                for ((token, unread, seen, enrichOnly) in readPersistenceQueue) {
                    if (enrichOnly) {
                        store.enrichReceipt(requireNotNull(seen))
                        continue
                    }
                    when {
                        unread -> store.markUnread(token)
                        seen != null -> {
                            store.markSeen(token, seen)
                            if (seen.eventId.isNotEmpty()) reportSeen(token, seen.id, seen.eventId)
                        }
                        else -> store.markRead(token)
                    }
                    // Only if no newer mark for the token was queued meanwhile.
                    pendingReadMarks.remove(token, unread)
                }
            }
        }
        appScope.launch {
            chatRepository.events.collect { event ->
                try {
                    applyEvent(event)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DebugLog.log("event", "failed ${event.type} session=${event.sessionId ?: "-"}: ${error.message}")
                }
            }
        }
        appScope.launch {
            var previous: ConnectionState? = null
            chatRepository.connectionState.collect { current ->
                connected = current is ConnectionState.Connected
                if (!connected) invalidateVisibleChecks()
                else visible.forEach { checkVisibleRun(it) }
                // Check the claims restored from disk as soon as there is a transport to ask over.
                // The probe fired right after the seed is usually a no-op — on a cold start the
                // socket is not up yet — and resumeRunningSessions() below only covers RECONNECTING,
                // so a restored WAITING_* would otherwise never be reconciled at all. Unlike the
                // Connected branch further down this fires on the FIRST Connected too, which is
                // precisely the cold start (HG-31). probe() rate-limits per run, so the overlap
                // with the seed's own attempt costs nothing.
                if (connected && _restoredKeys.value.isNotEmpty()) {
                    probeActiveRuntimes(reason = "cold-start-restore", staleOnly = false)
                }
                if (current is ConnectionState.Reconnecting || current is ConnectionState.Error ||
                    current is ConnectionState.Disconnected
                ) {
                    val activeDevice = accountSessions?.transportRoutingContext()?.deviceId
                    _runtimes.update { map ->
                        map.mapValues { (_, runtime) ->
                            if (runtime.phase.isActive &&
                                runtime.phase != SessionRunPhase.RECONNECTING &&
                                (runtime.key.deviceId == null || runtime.key.deviceId == activeDevice)
                            ) {
                                runtime.copy(
                                    phase = SessionRunPhase.RECONNECTING,
                                    phaseBeforeReconnect = runtime.phase,
                                ).normalized()
                            } else runtime
                        }
                    }
                    DebugLog.log("phase") {
                        val held = _runtimes.value.values.filter { it.phase == SessionRunPhase.RECONNECTING }
                        "${held.size} active run(s) → RECONNECTING cause=connection:${current::class.simpleName}" +
                            held.joinToString(prefix = " [", postfix = "]") { "${it.key.sessionId}:${it.phaseBeforeReconnect}" }
                    }
                }
                if (current is ConnectionState.Connected && previous != null && previous !is ConnectionState.Connected) {
                    resumeRunningSessions()
                    // WebSocket notifications are not replayed across a disconnect, so a run
                    // that was streaming has to be re-read to recover the gap. An idle chat that
                    // merely happens to be on screen has no gap to recover: nothing was streaming,
                    // and the foreground startup gate already refreshes the visible destination
                    // (ForegroundRecoveryCoordinator) when the app comes back. Pulling its whole
                    // transcript here too was the common case of the reconnect fetch storm.
                    _runtimes.value.values
                        .filter { it.phase.isActive || it.chat.isGenerating }
                        .forEach { runtime ->
                            val expectation = expectationFor(runtime).let { expected ->
                                // A stream interrupted mid-answer may not be a literal prefix of
                                // Hermes' persisted final formatting. Preserve the user-turn guard,
                                // but let authoritative REST replace the partial assistant body.
                                if (runtime.phase == SessionRunPhase.RECONNECTING || runtime.chat.isGenerating) {
                                    expected.copy(lastAssistantText = "")
                                } else expected
                            }
                            scheduleHistoryReconciliation(runtime.key, expectation)
                        }
                }
                previous = current
            }
        }
    }

    // ---- HG-31: cross-process run state -------------------------------------------------------

    /**
     * What of a runtime is worth keeping across process death. Returns null for anything that would
     * be a lie once restored.
     *
     * There is no text in here on purpose: a stream mutates `chat.messages` dozens of times a
     * second and nothing else, so the projection is unchanged and `distinctUntilChanged` collapses
     * the whole stream to zero writes. [SessionRuntime.lastEventAt] is the one field that moves
     * with every event, so it is quantized to the minute — plenty for a 30-minute staleness cap.
     */
    private fun SessionRuntime.toPersistedRecord(): SessionPhaseRecord? {
        // A process killed mid-submit almost certainly never got the prompt out; restoring
        // "正在发送…" would spin forever because no event will ever resolve it.
        if (phase == SessionRunPhase.SUBMITTING) return null
        if (phase == SessionRunPhase.IDLE && chat.pendingClarify == null) return null
        return SessionPhaseRecord(
            sessionId = key.sessionId,
            profile = key.profile,
            deviceId = key.deviceId,
            phase = phase.name,
            needsReplyCheck = chat.replySync != null,
            observedStart = observedStart,
            previousReplyId = previousReplyId,
            phaseBeforeReconnect = phaseBeforeReconnect?.name,
            occurredAt = occurredAt,
            lastEventAt = lastEventAt / 60_000L * 60_000L,
            lastTerminalAt = lastTerminalAt,
            runStartedAt = runStartedAt,
            todoDone = todoDone,
            todoTotal = todoTotal,
            clarify = chat.pendingClarify?.let { request ->
                PersistedClarify(
                    requestId = request.requestId,
                    questions = request.questions.map {
                        PersistedQuestion(it.qid, it.question, it.choices, it.multiSelect)
                    },
                    lockedAnswers = request.lockedAnswers,
                    serverRequest = request.serverRequest,
                )
            },
            // The approval card is deliberately absent; see SessionPhaseStore's KDoc.
        )
    }

    /**
     * Whether a stored record may be restored at all.
     *
     * Terminal verdicts never expire: they are conclusions waiting to be seen (docs/DESIGN.md §5.2)
     * and the thing that clears them — `markRead` — is itself persistent. Letting the words expire
     * while the unread dot they explain does not would recreate the very mismatch HG-31 is about.
     *
     * Active phases expire at [ACTIVE_RUN_HARD_CAP_MS], measured from the *stored* lastEventAt. An
     * expired record is dropped, never marked interrupted: `markUnconfirmed` may write a verdict
     * because it holds evidence (silent past the cap AND unreachable twice); a cold start holds
     * none, and inventing a conclusion from a timestamp is exactly what this fix is trying to stop.
     */
    private fun SessionPhaseRecord.survives(now: Long, route: String?): Boolean {
        val restored = runCatching { SessionRunPhase.valueOf(phase) }.getOrNull() ?: return false
        if (restored.isTerminalVerdict) return true
        if (!restored.isActive) return clarify != null
        if (now - lastEventAt > ACTIVE_RUN_HARD_CAP_MS) return false
        // A running phase is healed by resumeRunningSessions(), which only touches the current
        // transport route. Off-route it would sit at "正在恢复连接…" forever, since probe() skips
        // RECONNECTING. A wait is still worth showing off-route — opening it routes to that Mac.
        val waiting = restored == SessionRunPhase.WAITING_APPROVAL ||
            restored == SessionRunPhase.WAITING_CLARIFICATION ||
            restored == SessionRunPhase.WAITING_ATTENTION
        if (waiting) return true
        return deviceId == null || route == null || deviceId == route
    }

    /**
     * Has the user already seen this persisted terminal verdict?
     *
     * A terminal verdict is only ever written alongside the unread marker that explains it (the two
     * are created together by `markUnread` and cleared together by `markRead`), so a verdict whose
     * token is absent from the read store describes a conversation that has since been opened. The
     * row only shows 已完成 while unread (docs/DESIGN.md §5.2), so restoring it would resurrect a
     * status the dot has already dropped — the exact loop HG-138 reported: open the conversation,
     * the dot disappears, yet the verdict returns on every cold start.
     *
     * Only meaningful when the read store answered; [unreadTokens] is null when it is absent or its
     * read failed, and then nothing is retired. Non-terminal records (a waiting run, a clarify card)
     * never carry an unread marker and are never checked.
     */
    private fun SessionPhaseRecord.alreadySeenWithoutMarker(unreadTokens: Set<String>?): Boolean {
        if (unreadTokens == null) return false
        val restored = runCatching { SessionRunPhase.valueOf(phase) }.getOrNull() ?: return false
        if (!restored.isTerminalVerdict) return false
        return SessionReadStore.token(profile, sessionId, deviceId) !in unreadTokens
    }

    /**
     * Fold a stored record onto a runtime.
     *
     * A phase that means "this process is watching a live stream" (thinking, streaming, using a
     * tool) is restored as RECONNECTING instead: there is no socket, no handle and nothing
     * arriving, so saying 「思考中」 would be the same class of lie `normalized()` was built to stop.
     * RECONNECTING is literally true and already self-heals — the first Connected transition runs
     * `resumeRunningSessions()`, and `restoredPhaseAfterReconnect()` falls back to exactly the
     * phase stored here. Streaming is the clearest case: messages are deliberately not persisted,
     * so restoring STREAMING verbatim would pair 「正在输出…」 with a bubble that never grows.
     */
    private fun SessionRuntime.withRestored(record: SessionPhaseRecord): SessionRuntime {
        val stored = SessionRunPhase.valueOf(record.phase)
        val watching = stored == SessionRunPhase.THINKING || stored == SessionRunPhase.STREAMING ||
            stored == SessionRunPhase.USING_TOOL
        val phase = if (watching) SessionRunPhase.RECONNECTING else stored
        val held = when {
            watching -> stored
            stored == SessionRunPhase.RECONNECTING ->
                record.phaseBeforeReconnect?.let { runCatching { SessionRunPhase.valueOf(it) }.getOrNull() }
            else -> null
        }
        val clarify = record.clarify?.let { card ->
            ClarifyRequest(
                requestId = card.requestId,
                questions = card.questions.map {
                    ClarifyQuestion(it.qid, it.question, it.choices, it.multiSelect)
                },
                lockedAnswers = card.lockedAnswers,
                serverRequest = card.serverRequest,
            )
        }
        return copy(
            phase = phase,
            phaseBeforeReconnect = held,
            observedStart = record.observedStart,
            previousReplyId = record.previousReplyId,
            chat = chat.copy(
                pendingClarify = clarify,
                // No running job survives process death. Recheck on the next open.
                replySync = if (record.needsReplyCheck) ReplySync.INCOMPLETE else null,
            ),
            occurredAt = record.occurredAt,
            // Restoring the stored value, not now(): renewing the lease on every cold start would
            // make the staleness cap unreachable and a dead run immortal.
            lastEventAt = record.lastEventAt,
            lastTerminalAt = record.lastTerminalAt,
            runStartedAt = record.runStartedAt,
            todoDone = record.todoDone,
            todoTotal = record.todoTotal,
        )
    }

    /**
     * Apply the disk snapshot, then start writing it. Sequential inside one coroutine on purpose:
     * if the writer ran first it would persist the empty startup map and erase the very file being
     * restored from.
     */
    private suspend fun seedAndPersist(store: SessionPhaseSnapshot) {
        val records = store.read()
        val route = accountSessions?.transportRoutingContext()?.deviceId
        val now = clock()
        val skipped = touchedBeforeSeed
        // The unread marker and a terminal verdict are two halves of one fact (HG-31): the marker
        // is the "not yet seen" flag, the verdict is the line that explains it. A verdict that
        // survives without its marker is one the user has already read — `markRead` clears the
        // marker and the verdict together, and the row only shows 已完成 while unread
        // (docs/DESIGN.md §5.2) — so restoring it would resurrect a 「已完成」 the dot has already
        // dropped (HG-138). Null means the read store answered nothing (absent, or its read threw),
        // in which case the check is skipped and today's behavior is unchanged.
        val unreadTokens = readStore?.let { runCatching { it.unread.first() }.getOrNull() }
        var restored = 0
        var retired = 0
        records.filter { it.survives(now, route) }.forEach { record ->
            if (record.alreadySeenWithoutMarker(unreadTokens)) {
                retired++
                return@forEach
            }
            val key = restoredKey(record)
            // A live event that beat the disk read is fresher truth; never overwrite it.
            if (key in skipped) return@forEach
            // Suppress before publishing the runtime, including during a multi-record restore.
            _restoredKeys.update { it + key }
            if (key in skipped) {
                _restoredKeys.update { it - key }
                return@forEach
            }
            updateRuntime(key, cause = "restore") { if (key in skipped) it else it.withRestored(record) }
            restored++
        }
        seeded = true
        _restoreComplete.value = true
        DebugLog.log("phase", "restored $restored runtime(s) from disk (skipped ${skipped.size} already live)")
        if (retired > 0) {
            DebugLog.log("phase", "retired $retired restored verdict(s) whose unread marker was already cleared")
        }
        // Covers the case where the transport is already up by the time the snapshot lands; the
        // usual cold start is still offline here and answers OFFLINE, which the connection
        // collector above then retries the moment there is a socket.
        probeActiveRuntimes(reason = "cold-start-restore", staleOnly = false)
        _runtimes
            .map { map -> map.values.mapNotNull { it.toPersistedRecord() } }
            .distinctUntilChanged()
            .collect { projection ->
                store.write(projection)
                delay(PHASE_PERSIST_MIN_INTERVAL_MS)
            }
    }

    /**
     * The key a stored record is restored under.
     *
     * Records written before HG-137 can carry a null profile: a lifecycle completion folded with no
     * runtime at hand filed Hermes' default identity that way. Normalizing it to the same label a
     * session row and an opened chat use means the restored runtime and the runtime opening
     * registers share one key, so the terminal verdict is retired by the same `markRead` instead of
     * surviving as an alias and coming back on every cold start.
     */
    private fun restoredKey(record: SessionPhaseRecord): SessionRuntimeKey =
        key(record.sessionId, record.profile?.ifBlank { null } ?: DEFAULT_PROFILE, record.deviceId)

    /**
     * Did the answer we just sent actually reach a run that was still waiting for it?
     *
     * `approval.respond` returns nothing and the Gateway is a byte tunnel, so the only available
     * evidence is whether the run is still alive afterwards. `lastTerminalAt < respondedAt` is the
     * half that stops the false positive: an approval that was accepted and whose command then
     * finished the whole turn inside the settle window ends with a terminal *after* the answer.
     */
    suspend fun confirmInputAccepted(key: SessionRuntimeKey, respondedAt: Long): Boolean {
        continueAfterInput(key)
        probe(key, force = true)
        withTimeoutOrNull(APPROVAL_CONFIRM_SETTLE_MS) {
            runtimes.map { it[key]?.phase?.isActive }.first { it != true }
        }
        val runtime = _runtimes.value[key] ?: return true
        if (runtime.phase.isActive) return true
        return runtime.lastTerminalAt >= respondedAt
    }

    fun key(sessionId: String, profile: String?, deviceId: String? = null): SessionRuntimeKey =
        SessionRuntimeKey(profile?.ifBlank { null }, sessionId, deviceId?.ifBlank { null })

    fun register(sessionId: String, profile: String?, deviceId: String? = null): SessionRuntimeKey {
        val key = key(sessionId, profile, deviceId)
        aliases[sessionId] = key
        _runtimes.update { map ->
            if (key in map) map else pruneIdleRuntimes(
                map + (key to SessionRuntime(key = key, lastEventAt = System.currentTimeMillis())),
            )
        }
        val retained = _runtimes.value.keys
        aliases.entries.filter { it.value !in retained }.forEach { aliases.remove(it.key, it.value) }
        observedTerminalFence.retainAll(retained)
        lastLifecycleOccurred.keys.removeIf { it !in retained }
        if (lastActiveKey !in retained) lastActiveKey = null
        replayPending(sessionId)
        return key
    }

    private fun pruneIdleRuntimes(map: Map<SessionRuntimeKey, SessionRuntime>): Map<SessionRuntimeKey, SessionRuntime> {
        val protected = map.values.filter { runtime ->
            runtime.hasActiveWork ||
                runtime.chat.pendingAttachments.isNotEmpty() ||
                runtime.phase.isTerminalVerdict ||
                runtime.key in visible ||
                SessionReadStore.token(runtime.key.profile, runtime.key.sessionId, runtime.key.deviceId) in _unreadTokens.value
        }.mapTo(mutableSetOf()) { it.key }
        val recentIdle = map.values.asSequence()
            .filter { it.key !in protected }
            .sortedByDescending { it.lastEventAt }
            .take(MAX_CACHED_IDLE_RUNTIMES)
            .mapTo(protected) { it.key }
        return map.filterKeys { it in recentIdle }
    }

    /**
     * Move a runtime to a new stored session id, keeping everything it holds — most importantly the
     * transcript, which at this point contains the message the user typed and is watching.
     *
     * Used when upstream reclaims a conversation and the client replaces it with a fresh one: the
     * work is the same work, only its id upstream changed. The old id keeps resolving to the moved
     * runtime so a frame still in flight for it is not dropped, and the stale live handle is
     * cleared because it belongs to the conversation that is gone.
     */
    fun rekey(old: SessionRuntimeKey, newSessionId: String): SessionRuntimeKey {
        val next = key(newSessionId, old.profile, old.deviceId)
        if (next == old) return old
        _runtimes.update { map ->
            val runtime = map[old] ?: return@update map
            (map - old) + (next to runtime.copy(key = next, liveHandle = null))
        }
        // Everything that resolved to the old key — its stored id and every live handle it ever
        // carried — now resolves to the new one, so an event still in flight for the dead
        // conversation lands on the runtime that inherited its work instead of being dropped.
        aliases.entries.filter { it.value == old }.forEach { aliases[it.key] = next }
        aliases[newSessionId] = next
        if (observedTerminalFence.remove(old)) observedTerminalFence.add(next)
        lastLifecycleOccurred.remove(old)?.let { lastLifecycleOccurred[next] = it }
        if (visible.remove(old)) visible.add(next)
        if (lastActiveKey == old) lastActiveKey = next
        replayPending(newSessionId)
        return next
    }

    fun bindLiveHandle(key: SessionRuntimeKey, handle: String?) {
        // A resume got through, so whatever made the last one undeliverable is no longer true.
        // The user opening the conversation is the retry; the reconnect loop is not.
        if (!handle.isNullOrBlank()) undeliverableResumes.remove(key)
        aliases[key.sessionId] = key
        if (!handle.isNullOrBlank()) aliases[handle] = key
        _runtimes.update { map ->
            val current = map[key] ?: SessionRuntime(key)
            map + (key to current.copy(liveHandle = handle ?: current.liveHandle))
        }
        if (!handle.isNullOrBlank()) scheduleProcessPolling(key, PROCESS_DISCOVERY_GRACE_POLLS)
        replayPending(key.sessionId)
        if (!handle.isNullOrBlank()) replayPending(handle)
    }

    /**
     * Resolve a transient gateway runtime handle to the durable session/profile used by REST
     * history and navigation. Notifications must use this rather than treating every event id as
     * a stored conversation id; otherwise tapping a completion alert can open an empty chat.
     */
    fun notificationTarget(eventSessionId: String?): SessionRuntimeKey? {
        val id = eventSessionId?.takeIf { it.isNotBlank() } ?: return null
        return aliases[id] ?: _runtimes.value.keys.firstOrNull { it.sessionId == id }
    }

    private fun invalidateVisibleChecks() {
        visibleChecks.values.forEach { it.cancel() }
        visibleChecks.clear()
        val pending = synchronized(projectReads) { projectReads.values.toList().also { projectReads.clear() } }
        pending.forEach { it.result.cancel() }
        _runtimes.update { map ->
            map.mapValues { (_, r) ->
                if (r.chat.remoteRunning) r.copy(chat = r.chat.copy(remoteRunning = false)) else r
            }
        }
    }

    private suspend fun projectFlags(scope: RunScope): Map<String, Boolean> {
        val read = appScope.async(start = CoroutineStart.LAZY) {
            try {
                withTimeoutOrNull(5_000L) {
                    chatRepository.projectRuns(scope.profile, scope.device, scope.generation)
                }.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
        }
        // Chat and list may share the same RPC in a split layout. Only the last
        // departing observer owns cancellation of an unfinished shared request.
        val shared = synchronized(projectReads) {
            val current = projectReads[scope]?.takeUnless { it.result.isCompleted }
                ?: ProjectRead(read).also { projectReads[scope] = it }
            current.observers++
            current
        }
        if (shared.result !== read) read.cancel()
        return try {
            shared.result.await()
        } finally {
            val last = synchronized(projectReads) {
                --shared.observers == 0 && projectReads.remove(scope, shared)
            }
            if (last) shared.result.cancel()
        }
    }

    // Called only while the list is resumed. Keep a single bounded projection per
    // visible device/profile, so scrolling within one group never issues per-row reads.
    internal suspend fun observeListRuns(
        rows: Flow<Set<SessionRuntimeKey>>,
        publish: (Map<SessionRuntimeKey, ListRunHint>) -> Unit,
    ) = kotlinx.coroutines.coroutineScope {
        val login = accountSessions?.session?.map { it?.modelSyncGeneration } ?: flowOf(null)
        val route = accountSessions?.transportRouteEpoch ?: flowOf(0L)
        val visibleRows = MutableStateFlow<Set<SessionRuntimeKey>>(emptySet())
        launch { rows.collect { visibleRows.value = it } }
        try {
            combine(chatRepository.connectionState, login, route) { state, owner, epoch ->
                Triple(state, owner, epoch)
            }.distinctUntilChanged().collectLatest { (state, owner, epoch) ->
                publish(emptyMap())
                if (state !is ConnectionState.Connected || (accountSessions != null && owner == null)) return@collectLatest
                val generation = chatRepository.connectionGeneration
                val hints = mutableMapOf<SessionRuntimeKey, ListRunHint>()
                val jobs = mutableMapOf<RunScope, Job>()
                kotlinx.coroutines.coroutineScope {
                    visibleRows.map { keys ->
                        keys.filter(::isCurrentDeviceRoute).mapTo(mutableSetOf()) {
                            RunScope(owner, it.deviceId, it.profile ?: DEFAULT_PROFILE, generation)
                        }
                    }.distinctUntilChanged().collect { scopes ->
                        for (scope in jobs.keys - scopes) {
                            jobs.remove(scope)?.cancel()
                            hints.keys.removeAll { scope.matches(it) }
                        }
                        publish(hints.toMap())
                        for (scope in scopes - jobs.keys) jobs[scope] = launch {
                            delay(250L) // coalesce layout and scroll churn
                            while (isActive && connected && appInForeground) {
                                val before = _runtimes.value
                                val flags = try {
                                    projectFlags(scope)
                                } catch (cancelled: CancellationException) {
                                    if (!isActive) throw cancelled
                                    emptyMap()
                                }
                                if (!isActive || !connected || !appInForeground ||
                                    chatRepository.connectionGeneration != generation ||
                                    accountSessions?.session?.value?.modelSyncGeneration != owner ||
                                    (accountSessions?.transportRouteEpoch?.value ?: 0L) != epoch) break
                                hints.keys.removeAll { scope.matches(it) }
                                for ((id, running) in flags) {
                                    val key = SessionRuntimeKey(scope.profile, id, scope.device)
                                    val previous = before[key]
                                    val hint = ListRunHint(running, previous?.lastTerminalAt ?: 0L, previous?.occurredAt ?: 0L)
                                    if (previous?.phase?.isActive != true) rememberProgress(key, hint)
                                    if (previous?.phase?.isActive == true || (!running && previous?.chat?.remoteRunning != true)) continue
                                    hints[key] = hint
                                }
                                publish(hints.toMap())
                                delay(WATCHDOG_TICK_MS)
                            }
                        }
                    }
                }
            }
        } finally {
            publish(emptyMap())
        }
    }

    private fun RunScope.matches(key: SessionRuntimeKey) =
        key.deviceId == device && (key.profile ?: DEFAULT_PROFILE) == profile

    // Opening a chat must not wait for the minute tick. Unlike probe(), this
    // path must never fall back to attaching to the session on a failed read.
    private fun refreshProjectHint(key: SessionRuntimeKey) = checkVisibleRun(key, snapshotRead = true)

    internal fun checkVisibleRun(key: SessionRuntimeKey, snapshotRead: Boolean = false) {
        if (!connected || !isWatched(key) || !isCurrentDeviceRoute(key)) return
        val before = _runtimes.value[key] ?: return
        if (before.phase.isActive || (accountSessions != null && accountSessions.session.value == null)) return
        loginObserver?.start()
        val scope = RunScope(accountSessions?.session?.value?.modelSyncGeneration,
            key.deviceId, key.profile ?: DEFAULT_PROFILE, chatRepository.connectionGeneration)
        lateinit var job: Job
        fun current(): Boolean = visibleChecks[key] === job && job.isActive && connected && isWatched(key) &&
            isCurrentDeviceRoute(key) && chatRepository.connectionGeneration == scope.generation &&
            accountSessions?.session?.value?.modelSyncGeneration == scope.login
        // A resume can restate idle while a lease read is in flight. This changes
        // lastEventAt, but neither starts nor ends the cross-process turn.
        fun unchanged(r: SessionRuntime) = r.phase == before.phase &&
            r.lastTerminalAt == before.lastTerminalAt && r.occurredAt == before.occurredAt
        job = appScope.launch(start = CoroutineStart.LAZY) {
            val status = if (snapshotRead) null else withTimeoutOrNull(5_000L) { readActiveStatus(key) }
            if (!current() || _runtimes.value[key]?.let(::unchanged) != true) return@launch
            if ((status == ActiveSessionStatus.WORKING || status == ActiveSessionStatus.WAITING) &&
                _runtimes.value[key]?.lastEventAt == before.lastEventAt
            ) {
                applyActiveStatus(key, status) { current() && unchanged(it) && it.lastEventAt == before.lastEventAt }
                return@launch
            }
            val running = projectFlags(scope)[key.sessionId] ?: return@launch
            _runtimes.update { map ->
                val r = map[key] ?: return@update map
                if (!current() || !unchanged(r)) map
                else map + (key to r.copy(chat = r.chat.copy(remoteRunning = running)))
            }
            if (!current()) return@launch
            rememberProgress(key, ListRunHint(running, before.lastTerminalAt, before.occurredAt))
            if (!running && before.chat.remoteRunning) requestReuseReconcile(key)
            if (running) expireRemoteHint(key)
        }
        if (visibleChecks.putIfAbsent(key, job) == null) {
            job.invokeOnCompletion { visibleChecks.remove(key, job) }
            job.start()
        } else job.cancel()
    }

    private fun expireRemoteHint(key: SessionRuntimeKey) {
        val timer = appScope.launch(start = CoroutineStart.LAZY) {
            delay(WATCHDOG_TICK_MS + 15_000L)
            _runtimes.update { map ->
                val r = map[key] ?: return@update map
                if (r.chat.remoteRunning) map + (key to r.copy(chat = r.chat.copy(remoteRunning = false))) else map
            }
        }
        hintExpiry.put(key, timer)?.cancel()
        timer.invokeOnCompletion { hintExpiry.remove(key, timer) }
        timer.start()
    }

    fun setVisible(key: SessionRuntimeKey, value: Boolean) {
        if (value) {
            val opened = visible.add(key)
            // Visibility is the read receipt. It must not depend on REST history succeeding: the
            // transcript may fail to refresh while the user is nevertheless looking at this
            // conversation (HG-80). Future completions become unread after setVisible(false).
            markRead(key)
            if (opened) checkVisibleRun(key)
        } else {
            visible -= key
            visibleChecks.remove(key)?.cancel()
        }
        _visibleSessions.value = visible.toSet()
        if (value && appInForeground) scheduleWatchdog()
    }

    /**
     * Process foreground state from ProcessLifecycleOwner. Returning to the foreground with a chat
     * still open means the user is now looking at whatever finished while the phone was locked.
     */
    fun setAppInForeground(foreground: Boolean) {
        appInForeground = foreground
        if (!foreground) invalidateVisibleChecks()
        if (foreground) visible.toList().forEach { key ->
            if (_runtimes.value[key]?.phase?.isTerminalVerdict == true) markRead(key)
        }
        // Waking up is the one moment Doze cannot have hidden: whatever finished while the phone
        // slept is asked about now instead of whenever the inbox next gets polled.
        if (foreground) {
            probeActiveRuntimes(reason = "foreground", staleOnly = false)
            visible.filter { _runtimes.value[it]?.phase?.isActive != true }
                .forEach { key -> appScope.launch {
                    probe(key, includeIdle = true)
                    refreshProjectHint(key)
                } }
            scheduleWatchdog()
        }
    }

    enum class ProbeResult { PROBED, RATE_LIMITED, OFFLINE, FAILED, GAVE_UP, IDLE }

    /**
     * Fold the explicit read-only `session.access` answer. Unlike the historical response-shaped
     * `session.info` push, this value is returned directly to the caller and cannot be lost between
     * reconnecting the socket and installing the event collector (HG-67).
     */
    fun applyAuthoritativeAccess(
        key: SessionRuntimeKey,
        access: SessionAccess,
        cause: String = "session.access",
    ) {
        val running = access.running ?: return
        val settling = !running && _runtimes.value[key]?.phase?.isActive == true
        if (running) observedTerminalFence.remove(key)
        else if (settling) observedTerminalFence.add(key)
        updateRuntime(key, cause = cause) { runtime ->
            val wasActive = runtime.phase.isActive
            val nextPhase = if (running) {
                when {
                    runtime.phase == SessionRunPhase.RECONNECTING -> runtime.restoredPhaseAfterReconnect()
                    runtime.phase.isActive -> runtime.phase
                    else -> SessionRunPhase.THINKING
                }
            } else {
                when {
                    !runtime.phase.isActive -> runtime.phase
                    isWatched(key) -> SessionRunPhase.IDLE
                    else -> SessionRunPhase.COMPLETED_UNREAD
                }
            }
            val now = clock()
            runtime.copy(
                phase = nextPhase,
                chat = if (!running && wasActive) runtime.chat.awaitReply() else runtime.chat,
                toolName = if (running) runtime.toolName else null,
                startedLocally = if (running) runtime.startedLocally else false,
                runStartedAt = when {
                    running && runtime.runStartedAt == null -> now
                    running -> runtime.runStartedAt
                    else -> null
                },
                lastEventAt = now,
                lastTerminalAt = if (!running && wasActive) now else runtime.lastTerminalAt,
                occurredAt = if (running != wasActive) now else runtime.occurredAt,
            )
        }
        if (settling) {
            if (isWatched(key)) markRead(key) else markUnread(key)
            _runtimes.value[key]?.takeIf { it.chat.replySync == ReplySync.CHECKING }?.let {
                scheduleHistoryReconciliation(key, expectationFor(it).copy(lastAssistantText = ""))
            }
        }
    }

    private fun ChatUiState.awaitReply() =
        if (sessionRepository == null) this else copy(replySync = ReplySync.CHECKING)

    private suspend fun inspectAccess(key: SessionRuntimeKey, liveHandle: String?): SessionAccess? =
        try {
            chatRepository.sessionAccess(key.sessionId, key.profile, liveHandle)
                .takeUnless { it.state == SessionAccessState.UNKNOWN }
                ?.also { applyAuthoritativeAccess(key, it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Compatibility path for an older managed Hermes: keep the pushed session.info and
            // transcript reconciliation behaviour until the read-only method is available.
            DebugLog.log("session", "access s=${key.sessionId} unavailable: ${error.message}")
            null
        }

    /**
     * Ask the same read-only Hermes snapshot used by Desktop and the Connector whether this turn
     * is working, waiting, or idle. On older Hermes, fall back to resume/access and transcript
     * reconciliation. A transport error never invents a terminal state: the old hard-cap policy
     * still needs two failed probes before marking an unreachable run interrupted.
     */
    suspend fun probe(
        key: SessionRuntimeKey,
        force: Boolean = false,
        includeIdle: Boolean = false,
    ): ProbeResult {
        val runtime = _runtimes.value[key] ?: return ProbeResult.IDLE
        val believedActive =
            runtime.phase.isActive && runtime.phase != SessionRunPhase.RECONNECTING
        // Every automatic caller asks only about runs the store already believes are active — that
        // is the cheap half, and the half that cannot mislead. [includeIdle] opens the other
        // direction for the callers that have a reason to distrust an idle phase (the user pressing
        // refresh, a sessions.changed broadcast): upstream had been running a conversation for
        // minutes while the phone showed nothing, and no probe would ever have asked (HG-57).
        if (!believedActive && !includeIdle) return ProbeResult.IDLE
        if (!connected) return ProbeResult.OFFLINE
        if (!isCurrentDeviceRoute(key)) return ProbeResult.OFFLINE
        val now = clock()
        if (!force && !believedActive && visibleChecks[key]?.isActive == true) return ProbeResult.RATE_LIMITED
        if (!force && now - (lastProbeAt[key] ?: 0L) < PROBE_MIN_INTERVAL_MS) return ProbeResult.RATE_LIMITED
        lastProbeAt[key] = now
        // Desktop and the Connector observer read this same in-memory snapshot. It reports both
        // directions of change without attaching the phone to a PC-owned conversation.
        val liveStatus = readActiveStatus(key)
        if (liveStatus == ActiveSessionStatus.STARTING && !believedActive) return ProbeResult.PROBED
        if (liveStatus != null && liveStatus != ActiveSessionStatus.STARTING) {
            // An async answer must not overwrite a newer event or a fresh local prompt.
            val current = _runtimes.value[key]
            if (current === runtime && isCurrentDeviceRoute(key) &&
                !(liveStatus == ActiveSessionStatus.IDLE && runtime.phase == SessionRunPhase.SUBMITTING &&
                    runtime.startedLocally && now - runtime.lastEventAt < SUBMITTING_SNAPSHOT_GRACE_MS)
            ) {
                applyActiveStatus(key, liveStatus)
                probeFailures.remove(key)
            }
            return ProbeResult.PROBED
        }
        return runCatching { chatRepository.resume(key.sessionId, key.profile) }
            .fold(
                onSuccess = { handle ->
                    probeFailures.remove(key)
                    bindLiveHandle(key, handle)
                    if (!handle.isNullOrBlank()) inspectAccess(key, handle)
                    // A phase restored from disk and never confirmed since gets a much shorter
                    // leash than a run this process watched start — see [RESTORED_CLAIM_SETTLE_MS].
                    val unconfirmed = key in _restoredKeys.value
                    val silentLongEnough =
                        now - runtime.lastEventAt > (if (unconfirmed) RESTORED_CLAIM_SETTLE_MS else STALE_RUN_MS)
                    if (believedActive && silentLongEnough) {
                        settleSilentRunFromHistory(key, runtime, unconfirmed)
                    }
                    ProbeResult.PROBED
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    val failures = probeFailures.merge(key, 1, Int::plus) ?: 1
                    DebugLog.log("session", "probe s=${key.sessionId} failed ($failures): ${error.message}")
                    val silentFor = now - runtime.lastEventAt
                    // Only a run we believed was active can be declared interrupted. An idle
                    // conversation that fails a curiosity probe has no verdict to lose: writing one
                    // would be inventing an outcome, which is the thing markUnconfirmed exists not
                    // to do.
                    if (believedActive &&
                        failures >= PROBE_FAILURES_BEFORE_GIVING_UP && silentFor > ACTIVE_RUN_HARD_CAP_MS
                    ) {
                        DebugLog.log("session", "probe s=${key.sessionId}: silent ${silentFor / 60_000} min and unreachable, marking interrupted")
                        markUnconfirmed(key)
                        probeFailures.remove(key)
                        ProbeResult.GAVE_UP
                    } else ProbeResult.FAILED
                },
            )
    }

    internal suspend fun readQueueRunStatus(key: SessionRuntimeKey): ActiveSessionStatus? =
        if (connected && isCurrentDeviceRoute(key)) readActiveStatus(key, requireLiveRow = true) else null

    private val chatQueues = mutableMapOf<Pair<String?, SessionRuntimeKey>,
        MutableStateFlow<com.hermes.client.ui.chat.QueuedChatMessages>>()

    // Queue mutations come from the main-thread chat coordinator. Use the same owner and stored
    // session on reopen, even when the live handle has changed.
    internal fun chatQueue(account: String?, key: SessionRuntimeKey) =
        chatQueues.getOrPut(account to key) {
            MutableStateFlow(com.hermes.client.ui.chat.QueuedChatMessages())
        }

    private suspend fun readActiveStatus(key: SessionRuntimeKey, requireLiveRow: Boolean = false): ActiveSessionStatus? {
        return try {
            // Upstream accepts `profile` but its response does not include one. If this client
            // knows the stored id under two profiles on this Mac, a bare-id match is unsafe.
            if (_runtimes.value.keys.any { other ->
                    other != key && other.sessionId == key.sessionId &&
                        other.deviceId == key.deviceId && other.profile != key.profile
                }) return null
            val matches = chatRepository.activeSessions(key.profile).sessions
                .filter { it.storedId == key.sessionId }
            when (matches.size) {
                0 -> if (requireLiveRow) null else ActiveSessionStatus.IDLE
                1 -> matches.single().let { row ->
                    if (requireLiveRow && row.runtimeId != _runtimes.value[key]?.liveHandle) null else row.status
                }
                else -> null // The snapshot has no profile; duplicate stored ids are ambiguous.
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.log("session", "active_list s=${key.sessionId} unavailable: ${error.message}")
            null // Older Hermes: retain the resume/access/history compatibility path.
        }
    }

    private fun applyActiveStatus(
        key: SessionRuntimeKey,
        status: ActiveSessionStatus,
        accept: (SessionRuntime) -> Boolean = { true },
    ) {
        val wasActive = _runtimes.value[key]?.phase?.isActive == true
        if (status == ActiveSessionStatus.IDLE && wasActive) observedTerminalFence.add(key)
        else if (status != ActiveSessionStatus.IDLE) observedTerminalFence.remove(key)
        val now = clock()
        updateRuntime(key, cause = "active_list:${status.name.lowercase()}") { runtime ->
            if (!accept(runtime)) return@updateRuntime runtime
            val nextPhase = when (status) {
                ActiveSessionStatus.WORKING -> when (runtime.phase) {
                    SessionRunPhase.SUBMITTING, SessionRunPhase.THINKING,
                    SessionRunPhase.STREAMING, SessionRunPhase.USING_TOOL -> runtime.phase
                    else -> SessionRunPhase.THINKING
                }
                ActiveSessionStatus.WAITING -> when (runtime.phase) {
                    SessionRunPhase.WAITING_APPROVAL, SessionRunPhase.WAITING_CLARIFICATION -> runtime.phase
                    else -> SessionRunPhase.WAITING_ATTENTION
                }
                ActiveSessionStatus.IDLE -> when {
                    !runtime.phase.isActive -> runtime.phase
                    isWatched(key) -> SessionRunPhase.IDLE
                    else -> SessionRunPhase.COMPLETED_UNREAD
                }
                ActiveSessionStatus.STARTING -> runtime.phase
            }
            runtime.copy(
                phase = nextPhase,
                chat = if (status == ActiveSessionStatus.IDLE && runtime.phase.isActive)
                    runtime.chat.awaitReply() else runtime.chat,
                toolName = if (status == ActiveSessionStatus.IDLE) null else runtime.toolName,
                startedLocally = if (status == ActiveSessionStatus.IDLE) false else runtime.startedLocally,
                runStartedAt = if (nextPhase.isActive) runtime.runStartedAt ?: now else null,
                lastEventAt = now,
                lastTerminalAt = if (status == ActiveSessionStatus.IDLE && wasActive) now else runtime.lastTerminalAt,
                occurredAt = if (nextPhase != runtime.phase) now else runtime.occurredAt,
            )
        }
        if (status == ActiveSessionStatus.IDLE && wasActive) {
            if (isWatched(key)) markRead(key) else markUnread(key)
            _runtimes.value[key]?.let {
                scheduleHistoryReconciliation(key, expectationFor(it).copy(lastAssistantText = ""))
            }
        }
    }

    /**
     * A successful `session.resume` proves the conversation exists. It does NOT prove this turn is
     * still running -- resume answers exactly the same for a run that finished minutes ago. The
     * only signal that retires a phase is a pushed `session.info{running:false}`, and that push is
     * response-shaped: we neither own it nor can version-negotiate it (docs/HERMES_CONTRACT.md).
     * When it does not arrive, nothing corrects the store. HG-59 spun for ten minutes across 86
     * probes, every single one of them successful, while 21 REST answers already carried the
     * finished turn.
     *
     * So for a run that has gone quiet, give the push a moment to land and then read the one
     * authoritative thing we CAN fetch: the transcript. A persisted assistant body means this run
     * produced its answer and the phase is stale.
     *
     * Requiring that body is what keeps this honest, and it has to be the body rather than a turn
     * count because `message.start` already left an empty assistant placeholder locally. A bare
     * silence timeout would retire a long tool call -- precisely the run that legitimately goes
     * quiet for minutes -- so the transcript, not the clock, casts the deciding vote.
     *
     * [unconfirmedClaim] marks the cold-start case (HG-100), where two things are different. The
     * run is reached sooner ([RESTORED_CLAIM_SETTLE_MS]), because a phase that only a disk snapshot
     * vouches for has earned no benefit of the doubt. And the body check above is worth nothing
     * here: the local message list was itself loaded from REST moments earlier, so the "persisted
     * answer" it is compared against is the same bytes, and the comparison passes no matter what
     * the run is doing. The replacement evidence is the shape of the tail -- upstream persists the
     * user turn when the prompt is submitted and the assistant turn only when it completes, so a
     * transcript ending in a user turn is a run still in flight, and this must leave it alone.
     * (Tool rows cannot appear at the tail: `SessionRepository.mapHistory` folds them onto the
     * assistant turn they answer and drops the rows themselves.)
     */
    private suspend fun settleSilentRunFromHistory(
        key: SessionRuntimeKey,
        observed: SessionRuntime,
        unconfirmedClaim: Boolean = false,
    ) {
        val repository = sessionRepository ?: return
        delay(SESSION_INFO_GRACE_MS)
        val waited = _runtimes.value[key] ?: return
        // The push landed while we waited, or a fresh prompt moved the run on: nothing to settle.
        if (!waited.phase.isActive || waited.phase == SessionRunPhase.RECONNECTING) return
        if (waited.lastEventAt != observed.lastEventAt) return
        val expectation = expectationFor(waited)
        val history = try {
            repository.history(key.sessionId, key.profile, key.deviceId).map { it.organizedForDisplay() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.log("session", "settle s=${key.sessionId} could not read history: ${error.message}")
            return
        }
        if (!history.covers(expectation)) return
        // The cold-start evidence, standing in for a body check that cannot discriminate here.
        if (unconfirmedClaim) {
            val tail = history.lastOrNull { it.role == Role.USER || it.role == Role.ASSISTANT }
            if (tail?.role != Role.ASSISTANT) {
                DebugLog.log("session", "settle s=${key.sessionId}: transcript ends on a ${tail?.role ?: "-"} turn -- still running")
                return
            }
        }
        // `message.start` already put an empty assistant placeholder in the local list, so a turn
        // count cannot tell "answered" from "still going" -- the body is what distinguishes them.
        val persisted = history.lastOrNull { it.role == Role.ASSISTANT }?.text.orEmpty().trim()
        if (persisted.isEmpty()) return
        // Never retire a run using a snapshot that holds less than what this phone already saw.
        val local = waited.chat.messages.lastOrNull { it.role == Role.ASSISTANT }?.text.orEmpty().trim()
        if (persisted.length < local.length) return
        val now = clock()
        DebugLog.log("session") {
            "settle s=${key.sessionId}: silent ${(now - observed.lastEventAt) / 1000}s, " +
                "upstream has persisted a ${persisted.length}-char answer -- already answered"
        }
        updateRuntime(key, cause = "probe:history-settled") { runtime ->
            if (!runtime.phase.isActive || runtime.phase == SessionRunPhase.RECONNECTING) {
                return@updateRuntime runtime
            }
            runtime.copy(
                chat = runtime.chat.copy(isGenerating = false),
                phase = if (isWatched(key)) SessionRunPhase.IDLE else SessionRunPhase.COMPLETED_UNREAD,
                toolName = null,
                startedLocally = false,
                lastTerminalAt = now,
            )
        }
        if (isWatched(key)) markRead(key) else markUnread(key)
        // Same relaxation the observed run.completed path uses: the phone may hold only a partial
        // streaming prefix, so demanding that exact assistant body back would reject the
        // authoritative answer forever.
        _runtimes.value[key]?.let { settled ->
            scheduleHistoryReconciliation(key, expectationFor(settled).copy(lastAssistantText = ""))
        }
    }

    /**
     * Probe every active runtime; [staleOnly] restricts it to runs silent past [STALE_RUN_MS] —
     * or past the shorter [RESTORED_CLAIM_SETTLE_MS] for a phase still vouched for by nothing but
     * the disk snapshot, so the watchdog reaches a ghost run on the same leash [probe] uses.
     */
    fun probeActiveRuntimes(reason: String, staleOnly: Boolean) {
        val now = clock()
        val candidates = _runtimes.value.values.filter { runtime ->
            val silentPast =
                if (runtime.key in _restoredKeys.value) RESTORED_CLAIM_SETTLE_MS else STALE_RUN_MS
            runtime.phase.isActive && runtime.phase != SessionRunPhase.RECONNECTING &&
                (!staleOnly || now - runtime.lastEventAt > silentPast)
        }
        if (candidates.isEmpty()) return
        DebugLog.log("session", "probing ${candidates.size} active run(s): $reason")
        candidates.forEach { runtime -> appScope.launch { probe(runtime.key) } }
    }

    private fun scheduleWatchdog() {
        if (!watchdogEnabled || !appInForeground) return
        if (watchdogJob?.isActive == true) return
        watchdogJob = appScope.launch {
            delay(WATCHDOG_TICK_MS)
            watchdogJob = null
            if (!appInForeground) return@launch
            probeActiveRuntimes(reason = "watchdog", staleOnly = true)
            visible.filter { _runtimes.value[it]?.phase?.isActive != true }
                .forEach { key -> launch {
                    probe(key, includeIdle = true)
                    refreshProjectHint(key)
                } }
            if (_runtimes.value.values.any { it.phase.isActive } || visible.isNotEmpty()) scheduleWatchdog()
        }
    }

    /** A run silent past the hard cap whose Mac no longer answers: the outcome is unconfirmed. */
    private fun markUnconfirmed(key: SessionRuntimeKey) {
        val now = clock()
        updateRuntime(key, cause = "probe:gave-up") { runtime ->
            runtime.copy(
                chat = runtime.chat.markInterrupted(),
                phase = if (isWatched(key)) SessionRunPhase.IDLE else SessionRunPhase.INTERRUPTED,
                toolName = null,
                lastEventAt = now,
                startedLocally = false,
                lastTerminalAt = now,
                occurredAt = now,
            )
        }
        if (!isWatched(key)) markUnread(key)
    }

    private fun isWatched(key: SessionRuntimeKey): Boolean = appInForeground && key in visible

    /** Record the session title so a notification can name the task; blank titles are ignored. */
    fun setTitle(key: SessionRuntimeKey, title: String?) {
        val clean = title?.trim()?.takeIf { it.isNotBlank() } ?: return
        if (_runtimes.value[key]?.title == clean) return
        updateRuntime(key) { it.copy(title = clean) }
    }

    /**
     * A notification-shade answer came back from Hermes; settle the card it was for.
     *
     * By the card's own id, never "whatever is on screen now": the notification can be older than
     * the state — X answered elsewhere, Y queued behind it and now showing — and settling the head
     * would have removed Y unanswered. An old-protocol approval has no id and settles the head, as
     * `approval.respond` does upstream; a clarify is only touched if it is still the request the
     * action named.
     *
     * [expired]: Hermes said the request was no longer open. That is a lost action, and a lost
     * action is never silent: the conversation gets the same notice the in-app sheet shows
     * (HR-APPROVAL-003 / HR-CLARIFY-001) instead of the run being moved on as if it had landed.
     */
    fun settleShadeAnswer(key: SessionRuntimeKey, answer: ShadeAnswer, expired: Boolean, language: AppLanguage) {
        var answeredLastCard = false
        updateRuntime(key, cause = if (expired) "shade-answer-expired" else "shade-answer") { runtime ->
            val chat = runtime.chat
            val settled = if (answer.approval) {
                if (answer.serverRequest && !answer.requestId.isNullOrBlank()) {
                    chat.withServerRequestCancelled(answer.requestId)
                } else chat.withApprovalAnswered()
            } else {
                val request = chat.pendingClarify
                val same = request != null &&
                    (answer.requestId.isNullOrBlank() || request.requestId == answer.requestId)
                val next = when {
                    !same -> request
                    expired -> null
                    !answer.questionId.isNullOrBlank() ->
                        request!!.copy(lockedAnswers = request.lockedAnswers + (answer.questionId to answer.answer))
                            .takeIf { it.currentQuestion != null }
                    else -> null
                }
                chat.copy(pendingClarify = next)
            }
            answeredLastCard = !expired && settled.pendingApproval == null && settled.pendingClarify == null
            val withNotice = if (!expired) settled else settled.copy(
                messages = settled.messages + ChatMessage(
                    id = "s-${settled.messages.size}",
                    role = Role.SYSTEM,
                    text = if (answer.approval) approvalNoLongerOpenNotice(language) else clarifyExpiredNotice(language),
                ),
            )
            runtime.copy(chat = withNotice)
        }
        // Still waiting on another card (the next queued approval, the rest of a batch) stays
        // waiting; continueAfterInput reads the cards itself.
        if (!expired && (answer.approval || answeredLastCard)) continueAfterInput(key)
    }

    /**
     * Foreground recovery gate for the conversation currently under the startup overlay. It
     * refreshes the authoritative transcript and replaces the stale socket handle before the UI
     * is revealed, so returning to a chat never exposes a second full-screen loading state.
     */
    suspend fun recoverVisibleSession(key: SessionRuntimeKey): Boolean {
        val repository = sessionRepository ?: return false
        if (key.deviceId != null && accountSessions?.routeToDevice(key.deviceId) == true) {
            chatRepository.reconnect()
        }
        val runtime = _runtimes.value[key] ?: SessionRuntime(key)
        val expectation = expectationFor(runtime).let { expected ->
            if (runtime.phase == SessionRunPhase.RECONNECTING || runtime.chat.isGenerating) {
                expected.copy(lastAssistantText = "")
            } else expected
        }
        var accepted = false
        for (delayMs in FOREGROUND_RECOVERY_DELAYS_MS) {
            if (delayMs > 0L) delay(delayMs)
            try {
                val history = repository.history(key.sessionId, key.profile, key.deviceId)
                    .map { it.organizedForDisplay() }
                accepted = acceptReconciledHistory(key, history, expectation)
                if (accepted) break
                DebugLog.log("history", "foreground recovery s=${key.sessionId} waiting for complete history")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DebugLog.log("history", "foreground recovery s=${key.sessionId} failed: ${error.message}")
            }
        }
        if (!accepted) return false

        // A live handle is what a *running* session hands back; a session that finished while the
        // app was away has none, and asking for one is not a failure. Treating the missing handle
        // as failure was HG-1: recovery reported false, the startup gate turned that into a
        // full-screen "couldn't load", and the transcript accepted just above was already correct.
        // History acceptance is the success criterion — the handle only decides whether there is
        // a live stream left to re-attach to.
        val beforeStatus = _runtimes.value[key]
        val liveStatus = if (isCurrentDeviceRoute(key)) readActiveStatus(key) else null
        if (liveStatus != null && liveStatus != ActiveSessionStatus.STARTING &&
            _runtimes.value[key] === beforeStatus && isCurrentDeviceRoute(key)
        ) applyActiveStatus(key, liveStatus)
        val handle = if (liveStatus == ActiveSessionStatus.IDLE) null else try {
            chatRepository.resume(key.sessionId, key.profile)?.takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.log("session", "foreground resume s=${key.sessionId} failed: ${error.message}")
            null
        }
        if (handle != null) bindLiveHandle(key, handle)
        if (liveStatus == null) inspectAccess(key, handle)
        markRead(key)
        val media = mediaRepository
        if (media != null) {
            runCatching {
                val committed = _runtimes.value[key]?.chat?.messages.orEmpty()
                acceptHydratedImages(key, media.hydrateMessages(committed, key.profile))
            }.onFailure { error ->
                if (error is CancellationException) throw error
                DebugLog.log("media", "foreground hydration s=${key.sessionId} failed: ${error.message}")
            }
        }
        return true
    }

    /** Clear unread once the chat is actually foreground-visible. */
    fun markRead(key: SessionRuntimeKey) {
        // Bypasses updateRuntime, so it carries its own pre-seed guard: a verdict the user has
        // already cleared must not be restored from a snapshot written before they cleared it.
        if (!seeded) touchedBeforeSeed += key
        // A terminal verdict can sit under a profile alias of this same conversation on this same
        // Mac (a lifecycle fold with no runtime at hand used to file the default identity as null,
        // HG-137). Opening the chat has to retire every alias, or the survivor is protected from
        // `pruneIdleRuntimes` as a terminal verdict, is written back, and returns on the next cold
        // start while the row — which looks the conversation up by id and device, not profile —
        // keeps rendering it. [terminalVerdictAliases] keeps this to one conversation: same session
        // id, same Mac, and the same profile-normalized identity.
        val aliases = terminalVerdictAliases(key)
        if (key in _restoredKeys.value) _restoredKeys.update { it - key }
        if (aliases.isNotEmpty()) _restoredKeys.update { it - aliases }
        val token = SessionReadStore.token(key.profile, key.sessionId, key.deviceId)
        val current = _runtimes.value[key]
        val receipt = if (current?.phase?.isActive != true && current?.chat?.remoteRunning != true &&
            ((current?.lastTerminalAt ?: 0L) > 0L || token in _unreadTokens.value)
        ) {
            val id = receiptId(token)
            val end = observedEnds[id]
            val previous = seenTurns[id]
            // Reopening stale cached content is not evidence of a later completed turn.
            val viewedAt = if (previous != null && current != null &&
                current.lastTerminalAt <= previous.viewedAt && token !in _unreadTokens.value
            ) previous.viewedAt else System.currentTimeMillis()
            // A known Connector end bounds this read even if the phone opened it much later.
            // Only a different local completion needs the viewing-time fallback.
            val socketOnly = when {
                end != null -> end.localTerminal != current?.lastTerminalAt
                previous != null && token !in _unreadTokens.value && viewedAt == previous.viewedAt -> previous.socketOnly
                else -> true
            }
            SeenTurn(id, viewedAt, end?.occurred ?: previous?.connectorAt ?: 0L,
                end?.event ?: previous?.eventId.orEmpty(), socketOnly).also { seenTurns[id] = it }
        } else null
        val wasUnread = token in _unreadTokens.value
        if (wasUnread || aliases.isNotEmpty()) {
            DebugLog.log("lifecycle") { "read cleared s=${key.sessionId} unread=$wasUnread verdicts=${aliases.size}" }
        }
        _unreadTokens.update { it - token }
        if (readStore != null) pendingReadMarks[token] = false
        _runtimes.update { map ->
            var changed = false
            val next = map.mapValues { (candidate, runtime) ->
                if ((candidate == key || candidate in aliases) && runtime.phase.isTerminalVerdict) {
                    changed = true
                    runtime.copy(phase = SessionRunPhase.IDLE).normalized()
                } else runtime
            }
            if (changed) next else map
        }
        if (readStore != null) readPersistenceQueue.trySend(ReadChange(token, false, receipt))
    }

    /**
     * Other runtimes in this process that the same open should retire: they must hold a terminal
     * verdict and carry the *same read token*, which is what makes them the same conversation.
     *
     * The token encodes profile (with Hermes' default identity normalized to one label), session id
     * and Mac route, so this deliberately does NOT reach a same-id conversation in another profile or
     * on another Mac — those are different conversations and stay untouched
     * (docs/ACCOUNT_MODE_TEST_PLAN.md). See the call site in [markRead].
     */
    private fun terminalVerdictAliases(key: SessionRuntimeKey): Set<SessionRuntimeKey> {
        val token = SessionReadStore.token(key.profile, key.sessionId, key.deviceId)
        return _runtimes.value.values
            .filter { runtime ->
                runtime.phase.isTerminalVerdict &&
                    SessionReadStore.token(
                        runtime.key.profile, runtime.key.sessionId, runtime.key.deviceId,
                    ) == token
            }
            .mapTo(mutableSetOf()) { it.key }
    }

    private fun markUnread(key: SessionRuntimeKey) {
        val token = SessionReadStore.token(key.profile, key.sessionId, key.deviceId)
        _unreadTokens.update { it + token }
        if (readStore != null) {
            pendingReadMarks[token] = true
            readPersistenceQueue.trySend(ReadChange(token, true))
        }
    }

    fun markHistoryLoading(key: SessionRuntimeKey, cached: List<ChatMessage>?) {
        updateRuntime(key) { runtime ->
            val base = runtime.chat
            runtime.copy(
                chat = base.copy(
                    messages = if (base.messages.isEmpty() && !cached.isNullOrEmpty()) {
                        com.hermes.client.ui.chat.inheritStreamFields(
                            cached, emptyList(), runtime.phase.isActive, runtime.runStartedAt,
                        )
                    } else base.messages,
                    historyLoading = true,
                    historyLoaded = !cached.isNullOrEmpty() || base.historyLoaded,
                    historyError = null,
                ),
            )
        }
        scheduleProcessPolling(key, PROCESS_DISCOVERY_GRACE_POLLS)
    }

    /**
     * Late-arriving transcript from the disk cache ([com.hermes.client.data.repository.TranscriptStore]).
     *
     * Unlike [markHistoryLoading] this cannot be handed its content synchronously — reading and
     * parsing a stored payload is IO — so it has to defend against the two things that can happen
     * while it is in flight: the network answering first, and the session starting to stream. Both
     * are authoritative over a stored copy, so this applies only while there is still nothing to
     * show. `historyLoading` deliberately stays true: the refresh really is still running, and the
     * chat surface renders that as the top progress line once content exists (docs/DESIGN.md §5.4).
     */
    fun acceptCachedHistory(key: SessionRuntimeKey, messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        updateRuntime(key) { runtime ->
            if (runtime.chat.messages.isNotEmpty() || runtime.chat.historyLoaded) return@updateRuntime runtime
            runtime.copy(
                chat = runtime.chat.copy(
                    messages = com.hermes.client.ui.chat.inheritStreamFields(
                        messages, emptyList(), runtime.phase.isActive, runtime.runStartedAt,
                    ),
                    historyLoaded = true,
                    historyError = null,
                ),
            )
        }
    }

    /** Do not let a slower REST response overwrite deltas received after that request started. */
    /**
     * [incoming] unless it is equal to [current], in which case the instance already on screen.
     *
     * Equality alone does not spare a Compose list from being walked again; identity does, and a
     * transcript that is refetched on every open is the case where that matters.
     */
    private fun sameOrAligned(incoming: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> =
        if (incoming == current) current else incoming

    /** A refused local turn has no server row for REST to cover, but must remain visible. */
    private fun ChatMessage.isUnsentLocalTurn(): Boolean =
        serverId == null && (delivery == DeliveryState.FAILED || delivery == DeliveryState.UNDELIVERABLE || delivery == DeliveryState.UNCONFIRMED)

    private fun SessionRuntime.withoutUnsentLocalTurns(): SessionRuntime =
        copy(chat = chat.copy(messages = chat.messages.filterNot { it.isUnsentLocalTurn() }))

    // The observer only knows that work stopped. Resolve its provisional verdict from
    // the accepted tail, never from an older page, the disk cache or a local unsent turn.
    private fun SessionRuntime.withReplyVerdict(snapshot: List<ChatMessage>): SessionRuntime {
        if (chat.replySync == null || phase.isActive) return this
        val user = snapshot.indexOfLast { it.role == Role.USER && it.displayKind == null }
        val index = snapshot.indexOfLast { it.role == Role.ASSISTANT &&
            (it.interrupted || it.displayKind == null) }
        if (index <= user) return this
        val row = snapshot[index]
        if (row.isStreaming || row.isError || (previousReplyId != null && row.serverId == previousReplyId)) return this
        if (observedStart != null && row.timestamp != null && row.timestamp < observedStart - 1_000L) return this
        val delivered = row.text.isNotBlank() ||
            row.images.any { row.deliveredImageIds?.contains(it.id) != false } ||
            row.files.any { row.deliveredFileIds?.contains(it.id) != false }
        if (!row.interrupted && (!delivered || row.finishReason == "tool_calls" ||
                (row.finishReason == null && row.tools.isNotEmpty()))) return this
        return copy(
            phase = if (row.interrupted && phase == SessionRunPhase.COMPLETED_UNREAD)
                SessionRunPhase.INTERRUPTED else phase,
            chat = chat.copy(replySync = null),
        )
    }

    // Before the terminal row is committed, a page of tools can cover every role
    // count while erasing text already streamed to this phone. Wait for the next read.
    private fun SessionRuntime.losesPendingPrefix(snapshot: List<ChatMessage>): Boolean {
        if (chat.replySync == null) return false
        fun List<ChatMessage>.hasAnswer(localOnly: Boolean): Boolean {
            for (i in indices.reversed()) {
                val row = this[i]
                if (row.role == Role.USER) break
                if (row.role == Role.ASSISTANT && row.displayKind == null && !row.isError &&
                    row.text.isNotBlank() && (!localOnly || row.serverId == null)) return true
            }
            return false
        }
        return chat.messages.hasAnswer(localOnly = true) && !snapshot.hasAnswer(localOnly = false)
    }

    fun acceptHistory(
        key: SessionRuntimeKey,
        messages: List<ChatMessage>,
        requestStartedAt: Long,
    ) {
        updateRuntime(key) { runtime ->
            val unsent = runtime.chat.messages.filter { it.isUnsentLocalTurn() }
            val coveredRuntime = runtime.withoutUnsentLocalTurns()
            val live = coveredRuntime.chat.messages
            // A tail page merged into the repository's window; rows on screen older than that
            // window stay in front (HG-104), and the in-flight assistant tail stays after it
            // (HG-141). The "is the live copy ahead?" comparisons below only look at the rows the
            // snapshot spans — held rows older than it say nothing about it.
            val grafted = com.hermes.client.ui.chat.graftOlderHead(messages, live)
            val snapshot = snapshotForReconcile(messages, coveredRuntime)
            val spanned = com.hermes.client.ui.chat.rowsFrom(live, grafted.firstOrNull()?.serverId)
            val liveChars = spanned.sumOf { it.text.length + it.thinking.length }
            val historyChars = grafted.sumOf { it.text.length + it.thinking.length }
            // COMPLETED_UNREAD and a lastEventAt past the request start once kept a stale restored
            // transcript on screen through every re-entry (HG-124 relapse, 0.1.142): the snapshot
            // fetched to repair it was discarded unread, while the manual refresh — which judges
            // coverage with the same tolerance — showed the new content. Both clauses now yield to
            // a snapshot that covers every local turn, and to a strictly-ahead snapshot once the
            // local lead is a dead send the server never persisted (staleLocalLead).
            //
            // An ACTIVE run used to keep the live copy unconditionally, so reopening a session
            // another device was running discarded every refreshed transcript while the page sat
            // frozen on its first user turn (HG-141); it now keeps the live copy only when the
            // snapshot — with the in-flight tail appended — does not cover the settled turns.
            val coveredBySnapshot = snapshot.covers(expectationFor(coveredRuntime).copy(lastAssistantText = ""))
            val keepLive = live.isNotEmpty() && (
                coveredRuntime.losesPendingPrefix(snapshot) ||
                (runtime.chat.replySync != null && !coveredBySnapshot) ||
                (runtime.phase.isActive && !coveredBySnapshot) ||
                    (!runtime.phase.isActive && (
                        spanned.size > grafted.size ||
                            liveChars > historyChars ||
                            (!coveredBySnapshot && !staleLocalLead(coveredRuntime, snapshot) && (
                                runtime.phase == SessionRunPhase.COMPLETED_UNREAD ||
                                    runtime.lastEventAt > requestStartedAt
                                ))
                        ))
                )
            runtime.copy(
                chat = runtime.chat.copy(
                    // Same identity alignment as acceptReconciledHistory: reuse the retained
                    // runtime's ids so id-derived list keys survive the swap. Without it,
                    // reopening a session chatted in this app run replaced every u-*/a-* id
                    // with h-* in one frame — a full LazyColumn remount (visible ghost flash)
                    // and a lost viewport anchor.
                    messages = if (keepLive) {
                        runtime.chat.messages
                    } else {
                        // Reuse the list already on screen when the answer says the same thing.
                        // Every `open()` refetches the whole transcript — the same 47 rows were
                        // pulled twice in two seconds, and the same 5 rows four times in twenty
                        // (HG-61) — and handing Compose an equal-but-new list for each of those is
                        // how re-entering a conversation looked like it was replaying the answer.
                        sameOrAligned(
                            com.hermes.client.ui.chat.inheritStreamFields(
                                com.hermes.client.ui.chat.alignMessageIds(snapshot, live),
                                live,
                                runActive = runtime.phase.isActive,
                                runStartedAt = runtime.runStartedAt,
                            ),
                            runtime.chat.messages,
                        ) + unsent
                    },
                    historyLoading = false,
                    historyLoaded = true,
                    historyError = null,
                ),
            ).let { if (keepLive || !coveredBySnapshot) it else it.withReplyVerdict(snapshot) }
        }
    }

    /**
     * User-requested authoritative refresh for an already visible conversation. Unlike initial
     * history loading this never exposes a loading state or clears the current transcript first.
     * If a run starts while the request is in flight, retain the live state and let the caller
     * queue one refresh after completion instead of overwriting unpersisted deltas.
     */
    fun acceptManualHistory(key: SessionRuntimeKey, messages: List<ChatMessage>): ManualHistoryResult {
        val before = _runtimes.value[key] ?: return ManualHistoryResult.BUSY
        val previous = before.chat.messages
        // A run in progress no longer defers the refresh: "something looks wrong" is exactly the
        // moment the user must not be told to wait for a completion the phone may never hear
        // (HG-8). The transcript is refreshed the way a reconnect reconcile is — accepted only
        // when REST covers every locally observed turn — and the phase is left to the events.
        val active = before.phase.isActive || before.chat.isGenerating
        val snapshotBefore = snapshotForReconcile(messages, before.withoutUnsentLocalTurns())
        if (before.withoutUnsentLocalTurns().losesPendingPrefix(snapshotBefore)) return ManualHistoryResult.BUSY
        if ((active || before.chat.replySync != null) && !snapshotBefore.covers(expectationFor(before).copy(lastAssistantText = ""))) {
            return ManualHistoryResult.BUSY
        }
        updateRuntime(key, cause = "manual-refresh") { runtime ->
            if (runtime.lastTerminalAt != before.lastTerminalAt || runtime.runStartedAt != before.runStartedAt)
                return@updateRuntime runtime
            val unsent = runtime.chat.messages.filter { it.isUnsentLocalTurn() }
            val live = runtime.withoutUnsentLocalTurns()
            // Older pages already on screen stay (HG-104); the refresh answers for the tail,
            // and the in-flight assistant tail stays after it (HG-141).
            val snapshot = snapshotForReconcile(messages, live)
            runtime.copy(
                chat = runtime.chat.copy(
                    messages = com.hermes.client.ui.chat.inheritStreamFields(
                        com.hermes.client.ui.chat.inheritTimestamps(
                            com.hermes.client.ui.chat.alignMessageIds(snapshot, live.chat.messages),
                            live.chat.messages,
                        ),
                        live.chat.messages,
                        runActive = runtime.phase.isActive,
                        runStartedAt = runtime.runStartedAt,
                    ) + unsent,
                    historyLoading = false,
                    historyLoaded = true,
                    historyError = null,
                ),
            ).withReplyVerdict(snapshot)
        }
        val committed = _runtimes.value[key]?.chat?.messages ?: return ManualHistoryResult.BUSY
        // Inherited stream fields (reasoning, tool results, the live tail) legitimately differ
        // from the raw REST rows; compare with them normalized out, as the reconcile does.
        fun ChatMessage.comparable() = copy(timestamp = null, id = "", thinking = "", tools = emptyList(), isStreaming = false)
        val after = _runtimes.value[key] ?: return ManualHistoryResult.BUSY
        val expected = snapshotForReconcile(messages, after.withoutUnsentLocalTurns()) +
            after.chat.messages.filter { it.isUnsentLocalTurn() }
        val accepted = committed.size == expected.size &&
            committed.zip(expected).all { (a, b) -> a.comparable() == b.comparable() }
        if (!accepted) return ManualHistoryResult.BUSY
        return if (previous == committed) ManualHistoryResult.UNCHANGED else ManualHistoryResult.CHANGED
    }

    /**
     * Put the rows of an older page in front of the transcript (HG-104). [merged] is the whole
     * known transcript after the page was merged; only rows older than the first one on screen
     * are taken, so nothing already shown — and no id, key or anchor of it — changes. With
     * reverseLayout the new rows land beyond the top of the list, where the reader is scrolling to.
     * Returns how many rows were added.
     */
    fun prependOlderHistory(key: SessionRuntimeKey, merged: List<ChatMessage>): Int {
        var added = 0
        updateRuntime(key, cause = "older-page") { runtime ->
            val older = com.hermes.client.ui.chat.olderRowsFor(merged, runtime.chat.messages)
            added = older.size
            if (older.isEmpty()) runtime
            else runtime.copy(chat = runtime.chat.copy(messages = older + runtime.chat.messages))
        }
        return added
    }

    /** The transcript as committed right now — what is on screen, after any id alignment. */
    fun messagesFor(key: SessionRuntimeKey): List<ChatMessage> =
        _runtimes.value[key]?.chat?.messages.orEmpty()

    /**
     * Apply asynchronously downloaded thumbnails without replacing newer live text/deltas.
     *
     * **Matched by IMAGE id, not by message id** (HG-44). Message ids are not stable across this
     * boundary: [acceptHistory] runs `alignMessageIds`, which rewrites a REST row's `h-*` id to the
     * local `u-*`/`a-*` it corresponds to. One caller hydrates the list it fetched — i.e. the one
     * from BEFORE that rewrite — so every lookup missed and the downloaded thumbnails were dropped
     * without a word. The symptom was exact: images visible while the message was live, and three
     * waiting marks forever after the first reconcile replaced it with remote-only rows.
     *
     * Image ids are stable by construction on both sides. An outgoing image keeps its attachment
     * uuid, and one parsed out of history is keyed on its own remote path
     * (`domain/Mappers.kt` `remoteImage`), so the same picture has the same id whichever route it
     * arrived by. Matching on them makes this correct for every caller instead of only the ones
     * that happen to pass a post-alignment list.
     */
    fun acceptHydratedImages(key: SessionRuntimeKey, hydrated: List<ChatMessage>) {
        val byImageId = hydrated
            .flatMap { it.images }
            // Images that gained something, and images that gave up. A failed hydrate comes back
            // with no local path and must not overwrite a copy that still has one — but dropping
            // the failure entirely left the on-screen state READY with nothing to show, which is
            // the bubble that spins forever (HG-143); FAILED reaches the UI so the cell can show
            // its broken state, and the next transcript reload retries the download.
            .filter { !it.localPath.isNullOrBlank() || it.state == ImageTransferState.FAILED }
            .associateBy { it.id }
        if (byImageId.isEmpty()) return
        updateRuntime(key) { runtime ->
            runtime.copy(chat = runtime.chat.copy(messages = runtime.chat.messages.map { message ->
                if (message.images.none { byImageId.containsKey(it.id) }) {
                    message
                } else {
                    message.copy(images = message.images.map { existing ->
                        val incoming = byImageId[existing.id] ?: return@map existing
                        if (incoming.state == ImageTransferState.FAILED && !existing.localPath.isNullOrBlank()) {
                            existing
                        } else {
                            incoming
                        }
                    })
                }
            }))
        }
    }

    fun historyFailed(key: SessionRuntimeKey, message: String) {
        updateRuntime(key) { runtime ->
            runtime.copy(
                chat = runtime.chat.copy(
                    historyLoading = false,
                    historyLoaded = runtime.chat.messages.isNotEmpty(),
                    historyError = message,
                ),
            )
        }
        _runtimes.value[key]?.let { scheduleHistoryReconciliation(key, expectationFor(it)) }
    }

    fun updateChat(key: SessionRuntimeKey, transform: (ChatUiState) -> ChatUiState) {
        updateRuntime(key) { it.copy(chat = transform(it.chat)) }
    }

    fun beginPrompt(
        key: SessionRuntimeKey,
        shownText: String,
        images: List<com.hermes.client.domain.ChatImage> = emptyList(),
        files: List<com.hermes.client.domain.ChatFile> = emptyList(),
        messageId: String = "u-${System.nanoTime()}",
        clearPendingAttachments: Boolean = true,
    ) {
        observedTerminalFence.remove(key)
        unlinkPreviousEnd(key)
        historyReconcileJobs.remove(key)?.cancel()
        lastActiveKey = key
        updateRuntime(key, cause = "prompt") { runtime ->
            runtime.copy(
                chat = runtime.chat.withUserMessage(shownText, images, files, messageId).let { chat ->
                    chat.copy(
                        pendingAttachments = if (clearPendingAttachments) emptyList() else chat.pendingAttachments,
                        subagents = chat.subagents.withoutCompletedSubagents(),
                    )
                },
                phase = SessionRunPhase.SUBMITTING,
                observedStart = null,
                previousReplyId = null,
                toolName = null,
                lastEventAt = System.currentTimeMillis(),
                startedLocally = true,
                todoDone = 0,
                todoTotal = 0,
                runStartedAt = System.currentTimeMillis(),
                occurredAt = System.currentTimeMillis(),
            )
        }
        scheduleProcessPolling(key, PROCESS_DISCOVERY_GRACE_POLLS)
    }

    fun updateUserImages(
        key: SessionRuntimeKey,
        messageId: String,
        transform: (List<com.hermes.client.domain.ChatImage>) -> List<com.hermes.client.domain.ChatImage>,
    ) {
        updateRuntime(key) { runtime ->
            runtime.copy(chat = runtime.chat.copy(messages = runtime.chat.messages.map { message ->
                if (message.id == messageId) message.copy(images = transform(message.images)) else message
            }))
        }
    }

    fun updateUserDelivery(
        key: SessionRuntimeKey,
        messageId: String,
        delivery: com.hermes.client.domain.DeliveryState,
    ) {
        updateRuntime(key) { runtime ->
            runtime.copy(chat = runtime.chat.copy(messages = runtime.chat.messages.map { message ->
                if (message.id == messageId) message.copy(delivery = delivery) else message
            }))
        }
    }

    fun removeMessage(key: SessionRuntimeKey, messageId: String) {
        updateRuntime(key) { runtime ->
            runtime.copy(chat = runtime.chat.copy(messages = runtime.chat.messages.filterNot { it.id == messageId }))
        }
    }

    fun updateUserFiles(
        key: SessionRuntimeKey,
        messageId: String,
        transform: (List<com.hermes.client.domain.ChatFile>) -> List<com.hermes.client.domain.ChatFile>,
    ) {
        updateRuntime(key) { runtime ->
            runtime.copy(chat = runtime.chat.copy(messages = runtime.chat.messages.map { message ->
                if (message.id == messageId) message.copy(files = transform(message.files)) else message
            }))
        }
    }

    /**
     * The user pressed stop in this app. They already know, so the row carries no verdict: the
     * runtime goes straight to IDLE (the transcript keeps its 已中断 note). lastTerminalAt still
     * advances so the observer's own run.interrupted a moment later is folded as a replay.
     */
    fun markInterrupted(key: SessionRuntimeKey) {
        updateRuntime(key, cause = "stop") { runtime ->
            runtime.copy(
                chat = runtime.chat.markInterrupted(),
                phase = SessionRunPhase.IDLE,
                toolName = null,
                lastEventAt = System.currentTimeMillis(),
                startedLocally = false,
                lastTerminalAt = System.currentTimeMillis(),
                occurredAt = System.currentTimeMillis(),
            )
        }
    }

    fun markFailed(key: SessionRuntimeKey, state: ChatUiState) {
        updateRuntime(key, cause = "send-failed") { runtime ->
            runtime.copy(
                chat = state.copy(isGenerating = false),
                phase = if (isWatched(key)) SessionRunPhase.IDLE else SessionRunPhase.FAILED,
                toolName = null,
                lastEventAt = System.currentTimeMillis(),
                startedLocally = false,
                lastTerminalAt = System.currentTimeMillis(),
                occurredAt = System.currentTimeMillis(),
            )
        }
        if (!isWatched(key)) markUnread(key)
    }

    fun finishLocal(key: SessionRuntimeKey) {
        updateRuntime(key, cause = "finish-local") { runtime ->
            runtime.copy(
                chat = runtime.chat.copy(isGenerating = false),
                phase = SessionRunPhase.IDLE,
                toolName = null,
                lastEventAt = System.currentTimeMillis(),
                startedLocally = false,
                lastTerminalAt = System.currentTimeMillis(),
                occurredAt = System.currentTimeMillis(),
            )
        }
    }

    fun continueAfterInput(key: SessionRuntimeKey) {
        updateRuntime(key, cause = "input-answered") { runtime ->
            // An answer to a card on a run this store has already seen end must not restart it:
            // Hermes has moved on, nothing will follow, and the phantom 思考中 would sit there until
            // the watchdog gave up. A runtime that has never seen a terminal (fresh process answering
            // from the notification shade) still gets the optimistic THINKING.
            if (!runtime.phase.isActive && runtime.lastTerminalAt > 0L) {
                DebugLog.log("phase") {
                    "s=${key.sessionId} input answered after the run ended (${runtime.phase}); not restarting"
                }
                return@updateRuntime runtime
            }
            runtime.copy(
                // Answering one card does not end the wait while another is still showing (the
                // next queued approval, or the rest of a batch).
                phase = when {
                    runtime.chat.pendingApproval != null -> SessionRunPhase.WAITING_APPROVAL
                    runtime.chat.pendingClarify != null -> SessionRunPhase.WAITING_CLARIFICATION
                    else -> SessionRunPhase.THINKING
                },
                lastEventAt = System.currentTimeMillis(),
                startedLocally = true,
                occurredAt = System.currentTimeMillis(),
            )
        }
    }

    // The previous Mac end cannot identify a new socket turn, even within the same millisecond.
    private fun unlinkPreviousEnd(key: SessionRuntimeKey) {
        if (observedEnds.isEmpty()) return
        val id = receiptId(SessionReadStore.token(key.profile, key.sessionId, key.deviceId))
        observedEnds.computeIfPresent(id) { _, end -> end.copy(localTerminal = -1L) }
    }

    /** Fold sanitized Relay observations into the same state read by session/chat/activity UIs. */
    fun applyObservedLifecycle(event: LifecycleEventDto) {
        val key = observedLifecycleKey(event)
        val now = System.currentTimeMillis()
        val occurred = parseOccurredAt(event.occurredAt) ?: now
        val token = SessionReadStore.token(key.profile, key.sessionId, key.deviceId)
        val id = receiptId(token)
        val end = observedEnds[id]
        val receipt = seenTurns[id]
        val seen = receipt?.covers(
            event.eventId, occurred, parseOccurredAt(event.relayReceivedAt), waiting = event.event == "run.waiting",
        ) == true
        if (seen || end?.event == event.eventId) {
            if (seen && event.event in setOf("run.completed", "run.interrupted", "run.unknown")) {
                // The first inbox copy of a socket-only result identifies that completed
                // turn. Enrich its receipt without moving the viewing time or clearing a new turn.
                if (occurred > receipt.connectorAt && occurred > (end?.occurred ?: 0L)) {
                    val enriched = receipt.copy(connectorAt = occurred, eventId = event.eventId, socketOnly = false)
                    if (seenTurns.replace(id, receipt, enriched)) {
                        val local = _runtimes.value[key]?.lastTerminalAt?.takeIf { it <= receipt.viewedAt } ?: 0L
                        observedEnds[id] = ObservedEnd(occurred, event.eventId, local)
                        if (readStore != null) readPersistenceQueue.trySend(ReadChange(token, false, enriched, true))
                    }
                }
                reportSeen(token, id, event.eventId)
            }
            DebugLog.log("lifecycle") { "seen event ignored s=${key.sessionId}" }
            return
        }
        val previousLifecycleAt = lastLifecycleOccurred[key]
        // Inbox delivery can reorder runs. A terminal from the previous turn must not end the
        // newer one, nor may an old start remove the terminal fence.
        if (previousLifecycleAt != null && occurred < previousLifecycleAt &&
            event.event in setOf("run.started", "run.resumed", "run.waiting", "run.completed",
                "run.interrupted", "run.unknown")
        ) {
            DebugLog.log("lifecycle", "stale ${event.event} ignored s=${key.sessionId}")
            return
        }
        if (event.event in setOf("run.started", "run.resumed", "run.waiting", "run.completed",
                "run.interrupted", "run.unknown")) lastLifecycleOccurred[key] = occurred
        when (event.event) {
            "run.started", "run.resumed", "run.waiting" -> observedTerminalFence.remove(key)
            "run.completed", "run.interrupted", "run.unknown" -> observedTerminalFence.add(key)
        }
        // Connector observations are the authoritative bridge between Hermes' short-lived runtime
        // handle and its durable database key. Preserve both aliases so a later WebSocket
        // completion/progress notification always opens the stored conversation.
        event.runtimeSessionId.takeIf { it.isNotBlank() }?.let { aliases[it] = key }
        aliases[event.storedSessionId] = key
        event.runtimeSessionId.takeIf { it.isNotBlank() }?.let(::replayPending)
        replayPending(event.storedSessionId)
        // Delivery latency as the phone sees it (phone clock minus the Mac's stamp). 26% of
        // completions were more than 30s late on 2026-09-05; this line makes that visible per run.
        DebugLog.log("lifecycle") {
            "${event.event} s=${key.sessionId} event=${event.eventId} state=${event.state} late=${(now - occurred) / 1000}s"
        }
        val title = event.title?.trim()?.takeIf { it.isNotBlank() }
        // The inbox replays a terminal transition the live socket already delivered (or that the
        // user already read) a few seconds later. Folding it again would resurrect an unread badge,
        // re-alert the card, or flip a finished run to "unconfirmed", so a terminal observation
        // arriving shortly after the runtime's own terminal transition is a no-op. Phone clock only:
        // the Connector stamp is the Mac's clock. A failed/interrupted runtime is NOT deduped for
        // run.completed — the observer confirming the run actually finished must win there.
        val current = _runtimes.value[key]
        // Short turns can complete between two observer polls, with no run.started.
        // A distinct, newer Connector terminal is positive evidence for another turn.
        val distinctEnd = end != null && end.event != event.eventId && occurred > end.occurred &&
            current?.lastTerminalAt == end.localTerminal
        val recentTerminal = !distinctEnd && current != null && !current.phase.isActive && current.lastTerminalAt > 0L &&
            now - current.lastTerminalAt <= TERMINAL_REPLAY_WINDOW_MS
        val replay = when (event.event) {
            "run.completed" -> recentTerminal &&
                (current.phase == SessionRunPhase.IDLE || current.phase == SessionRunPhase.COMPLETED_UNREAD ||
                    (current.phase == SessionRunPhase.INTERRUPTED && current.chat.messages.lastOrNull()?.interrupted == true))
            "run.interrupted", "run.unknown" -> recentTerminal
            else -> false
        }
        if (event.event in setOf("run.completed", "run.interrupted", "run.unknown")) {
            observedEnds[id] = ObservedEnd(occurred, event.eventId, if (replay) current!!.lastTerminalAt else now)
        }
        if (replay) {
            if (current?.phase == SessionRunPhase.IDLE && seenTurns.containsKey(id)) markRead(key)
            DebugLog.log("lifecycle") { "replay ignored s=${key.sessionId} event=${event.eventId}" }
            title?.let { setTitle(key, it) }
            return
        }
        updateRuntime(key, cause = "lifecycle:${event.event}") { runtime ->
            // Only a new run can make an already visible answer stale. Completion
            // alone may arrive after REST, and the whole inbox can replay in one batch.
            val entering = !runtime.phase.isActive &&
                event.event in setOf("run.started", "run.resumed", "run.waiting")
            val titled = runtime.copy(
                title = title ?: runtime.title,
                previousReplyId = when {
                    entering -> runtime.chat.messages.lastOrNull {
                        it.role == Role.USER || it.role == Role.ASSISTANT
                    }?.takeIf { it.role == Role.ASSISTANT && (it.timestamp == null || it.timestamp < occurred) }?.serverId
                    !runtime.phase.isActive && event.event == "run.completed" -> null
                    else -> runtime.previousReplyId
                },
            )
            when (event.event) {
                "run.started", "run.resumed" -> titled.copy(
                    chat = runtime.chat.copy(
                        isGenerating = true,
                        subagents = if (event.event == "run.started" && !runtime.phase.isActive) {
                            runtime.chat.subagents.withoutCompletedSubagents()
                        } else runtime.chat.subagents,
                    ),
                    phase = SessionRunPhase.THINKING,
                    observedStart = if (event.event == "run.started") parseOccurredAt(event.occurredAt)
                        else runtime.observedStart,
                    toolName = null,
                    lastEventAt = now,
                    runStartedAt = if (runtime.phase.isActive) runtime.runStartedAt else occurred,
                    todoDone = if (runtime.phase.isActive) runtime.todoDone else 0,
                    todoTotal = if (runtime.phase.isActive) runtime.todoTotal else 0,
                    occurredAt = occurred,
                )
                "run.waiting" -> titled.copy(
                    chat = runtime.chat.copy(isGenerating = true),
                    phase = when (runtime.phase) {
                        SessionRunPhase.WAITING_APPROVAL,
                        SessionRunPhase.WAITING_CLARIFICATION -> runtime.phase
                        else -> SessionRunPhase.WAITING_ATTENTION
                    },
                    lastEventAt = now,
                    occurredAt = if (runtime.phase == SessionRunPhase.WAITING_APPROVAL ||
                        runtime.phase == SessionRunPhase.WAITING_CLARIFICATION
                    ) runtime.occurredAt else occurred,
                )
                "run.completed" -> titled.copy(
                    chat = runtime.chat.awaitReply(),
                    phase = if (isWatched(key)) SessionRunPhase.IDLE else SessionRunPhase.COMPLETED_UNREAD,
                    toolName = null,
                    lastEventAt = now,
                    startedLocally = false,
                    lastTerminalAt = now,
                    occurredAt = occurred,
                )
                "run.interrupted", "run.unknown" -> titled.copy(
                    chat = runtime.chat.markInterrupted(),
                    phase = if (isWatched(key)) SessionRunPhase.IDLE else SessionRunPhase.INTERRUPTED,
                    toolName = null,
                    lastEventAt = now,
                    startedLocally = false,
                    lastTerminalAt = now,
                    occurredAt = occurred,
                )
                else -> titled
            }
        }
        when (event.event) {
            "run.completed" -> {
                val watched = isWatched(key)
                DebugLog.log("lifecycle") {
                    "completion receipt s=${key.sessionId} event=${event.eventId} action=${if (watched) "read" else "unread"}"
                }
                if (watched) markRead(key) else markUnread(key)
                _runtimes.value[key]?.let { runtime ->
                    // The observer confirms that Hermes has finished, but it does not carry the
                    // final assistant body. A phone that was backgrounded may only hold an early
                    // streaming prefix (or a differently formatted partial snapshot), so requiring
                    // REST to contain that exact assistant text can reject the authoritative final
                    // answer forever. Preserve the user-turn identity/count guard, but let the
                    // completed REST assistant turn replace the partial body.
                    scheduleHistoryReconciliation(
                        key,
                        expectationFor(runtime).copy(lastAssistantText = ""),
                    )
                }
            }
            "run.interrupted", "run.unknown" -> if (isWatched(key)) markRead(key) else markUnread(key)
        }
    }

    /**
     * Connector events omit `profile` for Hermes' default identity while session-list rows
     * normalize the same identity to "default". Prefer an already registered runtime for the
     * session (and specifically its default-profile variant) so completion does not update a
     * shadow `(null, session)` entry while the visible `(default, session)` chat stays generating.
     * If the process has no runtime yet, retaining null is safe: the notification route explicitly
     * opens the default profile and its fresh history request is authoritative.
     */
    private fun observedLifecycleKey(event: LifecycleEventDto): SessionRuntimeKey {
        val profile = event.profile?.trim()?.ifBlank { null }
        val candidates = _runtimes.value.keys.filter {
            it.sessionId == event.storedSessionId && (it.deviceId == null || it.deviceId == event.deviceId)
        }
        if (profile != null) {
            candidates.firstOrNull { it.profile == profile }?.let { return it }
        } else {
            candidates.singleOrNull()?.let { return it }
            candidates.firstOrNull { it.profile == null || it.profile == DEFAULT_PROFILE }?.let { return it }
        }
        // A completion observed while this process holds no runtime for the session used to be
        // keyed with a null profile. That record persisted and restored under a key the chat never
        // registers, so opening the conversation retired a different runtime and the verdict came
        // back on every cold start (HG-137). Session rows and the chat both normalize Hermes'
        // default identity to "default", so fold there too.
        return key(event.storedSessionId, profile ?: DEFAULT_PROFILE, event.deviceId)
    }

    private fun updateRuntime(
        key: SessionRuntimeKey,
        cause: String = "update",
        transform: (SessionRuntime) -> SessionRuntime,
    ) {
        aliases[key.sessionId] = key
        // Before the disk snapshot lands, remember that this key already carries live knowledge.
        if (!seeded && cause != "restore") touchedBeforeSeed += key
        // Any live event about a restored runtime confirms it; it may drive notifications again.
        // `reconnect` is NOT that: it re-asserts the disk snapshot because `session.access` could
        // not be read, so it carries exactly as much evidence as `restore` did — none. Counting it
        // used to clear the suppression and publish an ongoing, non-dismissable 「运行中」 card for a
        // run that had already finished while the process was dead, and hold the keep-alive policy
        // at its highest tier behind it (HG-100).
        if (cause !in UNCONFIRMED_CAUSES && key in _restoredKeys.value) _restoredKeys.update { it - key }
        val before = if (DebugLog.isEnabled()) _runtimes.value[key] else null
        _runtimes.update { map ->
            val next = transform(map[key] ?: SessionRuntime(key)).normalized()
            val terminal = cause == "lifecycle:run.completed" || cause == "lifecycle:run.unknown" ||
                cause == "lifecycle:run.interrupted" || cause == "event:message.complete" || cause == "event:error"
            map + (key to if (terminal && next.chat.remoteRunning)
                next.copy(chat = next.chat.copy(remoteRunning = false)) else next)
        }
        val after = _runtimes.value[key]
        if (after?.phase != SessionRunPhase.IDLE && key in notificationHints.value) {
            notificationHints.update { it - key }
        }
        if (after?.phase?.isActive == true) scheduleWatchdog()
        if (DebugLog.isEnabled() && after != null) logTransition(key, before, after, cause)
    }

    /**
     * One diagnostic line per change of the three things a user can see — phase, isGenerating,
     * how many bubbles are streaming — with what caused it. This is the line that was missing on
     * 2026-09-05: the whole HG-6/7/8 reconstruction would have been a grep. Costs nothing unless
     * diagnostics are on; never fires for a delta that changes only text.
     */
    private fun logTransition(key: SessionRuntimeKey, before: SessionRuntime?, after: SessionRuntime, cause: String) {
        val streamingAfter = after.chat.messages.count { it.role == Role.ASSISTANT && it.isStreaming }
        val streamingBefore = before?.chat?.messages?.count { it.role == Role.ASSISTANT && it.isStreaming } ?: 0
        if (before?.phase == after.phase && before.chat.isGenerating == after.chat.isGenerating &&
            streamingBefore == streamingAfter
        ) return
        DebugLog.log("phase") {
            "s=${key.sessionId} ${before?.phase ?: "-"}→${after.phase} gen=${after.chat.isGenerating} " +
                "streaming=$streamingAfter cause=$cause"
        }
    }

    private fun resolve(event: ServerEvent): SessionRuntimeKey? {
        val id = event.sessionId
        if (id != null) {
            aliases[id]?.let { return it }
            _runtimes.value.keys.firstOrNull { it.sessionId == id }?.let { return it }
            if (event.type == "message.start" || event.type == "session.info") {
                return register(id, profiles.active.value)
            }
            if (replaying.get() == true) {
                DebugLog.log("event", "dropped ${event.type} session=$id: still unmatched after replay")
            } else {
                bufferUnmatched(id, event)
                DebugLog.log("event", "buffered ${event.type} session=$id until its session is known")
            }
            return null
        }
        val active = _runtimes.value.values.filter { it.phase.isActive }
        if (active.size == 1) return active.single().key
        if (active.size > 1) {
            DebugLog.log("event", "ambiguous ${event.type} without session id across ${active.size} runs")
        } else {
            DebugLog.log("event", "unmatched ${event.type} without session id")
        }
        return null
    }

    private fun bufferUnmatched(id: String, event: ServerEvent) {
        val now = clock()
        val queue = pendingEvents.getOrPut(id) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && now - queue.first().first > PENDING_EVENT_TTL_MS) queue.removeFirst()
            if (queue.size >= PENDING_EVENT_CAP) queue.removeFirst()
            queue.addLast(now to event)
        }
    }

    /** Apply, in arrival order, whatever was held for [id]; anything older than the TTL is gone. */
    private fun replayPending(id: String) {
        val queue = pendingEvents.remove(id) ?: return
        val now = clock()
        val due = synchronized(queue) { queue.filter { now - it.first <= PENDING_EVENT_TTL_MS }.map { it.second } }
        if (due.isEmpty()) return
        DebugLog.log("event", "replaying ${due.size} buffered event(s) for session=$id")
        replaying.set(true)
        try {
            due.forEach { event ->
                try {
                    applyEvent(event)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DebugLog.log("event", "replay failed ${event.type} session=$id: ${error.message}")
                }
            }
        } finally {
            replaying.set(false)
        }
    }

    /**
     * Upstream's "something in the session list moved" broadcast.
     *
     * It carries no session id — it is a list-level notice, not a session event — so [resolve]
     * could only ever guess at one: with a single active run it attributed the event to that run
     * (refreshing its `lastEventAt` and quietly postponing the watchdog), and otherwise dropped it
     * as `unmatched`/`ambiguous`. Either way nothing was learned from it, while the phone logged
     * hundreds of them during HG-57, in which a conversation ran upstream for minutes with no
     * indication on screen.
     *
     * So it is handled here instead, before resolution: treat it as "go and ask", and ask about the
     * conversations actually on screen. That is the one place where a probe is worth spending
     * whether or not the phase claims to be running — see [probe]'s `includeIdle`.
     */
    private fun onSessionsChanged() {
        val now = clock()
        if (now - lastSessionsChangedProbeAt < SESSIONS_CHANGED_PROBE_MIN_INTERVAL_MS) return
        val watched = visible.toList()
        if (watched.isEmpty()) return
        lastSessionsChangedProbeAt = now
        watched.forEach { key -> appScope.launch { probe(key, includeIdle = true) } }
    }

    /**
     * Whether this event means "a turn just produced an answer here", which is the only thing that
     * may create an unread badge.
     *
     * `message.complete` always does. `session.info{running:false}` only does when a turn was
     * actually in flight — and that distinction is the whole of HG-62. Hermes answers every
     * `session.resume` with a `session.info{running}`, and the client resumes every session on every
     * reconnect, so an idle conversation receives this event constantly. Folding it as a completion
     * marked a conversation from 09-14, five messages, untouched for four days, unread again:
     *
     *   s=20260914_094040_ce65ba IDLE→COMPLETED_UNREAD gen=false streaming=0 cause=event:session.info
     *   reconcile 20260914_094040_ce65ba: 5 messages, accepted=true
     *
     * The badge then persisted, so every cold start restored it — which is why the report reads as
     * "restarting the app marks things unread" when restarting is only when it becomes visible.
     */
    private fun saysATurnJustFinished(event: ServerEvent, wasRunning: Boolean): Boolean = when (event.type) {
        "message.complete" -> true
        "session.info" -> wasRunning && event.bool("running") == false
        else -> false
    }

    /**
     * Whether this event asserts anything at all about the run it is attributed to. Everything
     * Hermes emits about a turn does; a `session.info` carrying no `running` bit does not, and
     * neither does an event type this build has no fold for. Used to decide whether the arrival is
     * worth a fresh `lastEventAt` — see the call site in [applyEvent] for why that matters (HG-100).
     */
    private fun ServerEvent.saysSomethingAboutTheRun(): Boolean = when (type) {
        "session.info" -> bool("running") != null
        "message.start", "message.delta", "message.complete",
        "reasoning.delta", "reasoning.available",
        "tool.start", "tool.complete", "agent.terminal.output",
        "approval.request", "clarify.request", "error",
        ServerRequests.CANCEL_EVENT, ServerRequests.OPEN_SNAPSHOT_EVENT,
        -> true
        else -> false
    }

    private fun applyEvent(event: ServerEvent) {
        if (event.type == SESSIONS_CHANGED_EVENT) { onSessionsChanged(); return }
        val key = resolve(event) ?: return
        if (key in observedTerminalFence && event.type in setOf(
                "message.start", "message.delta", "reasoning.delta", "reasoning.available",
                "tool.start", "tool.complete", "approval.request", "clarify.request", "session.info",
            )) {
            // A new PC turn will be confirmed by run.started or the shared snapshot. One burst
            // of old deltas may ask once; it may not restart the timer before that confirmation.
            if (fenceProbeJobs.add(key)) appScope.launch {
                try { probe(key, includeIdle = true) }
                finally { fenceProbeJobs.remove(key) }
            }
            return
        }
        if (event.type == "message.start") {
            unlinkPreviousEnd(key)
            lastActiveKey = key
        }
        // Whether a turn was in flight when this event arrived. Read BEFORE the fold, because the
        // fold is what retires the phase, and the unread decision below depends on which of the two
        // things `session.info{running:false}` is saying — see [saysATurnJustFinished].
        val wasRunning = _runtimes.value[key]?.phase?.isActive == true
        val withdrewACard = event.type == ServerRequests.CANCEL_EVENT && _runtimes.value[key]?.chat?.let {
            it.withServerRequestCancelled(event.str("id")) != it
        } == true
        updateRuntime(key, cause = "event:${event.type}") { runtime ->
            val reduced = try {
                runtime.chat.reduce(event)
            } catch (error: Exception) {
                DebugLog.log("event", "reducer rejected ${event.type} session=${event.sessionId ?: "-"}: ${error.message}")
                runtime.chat
            }
            val withNewTurn = if (event.type == "message.start" && !runtime.phase.isActive) {
                reduced.copy(subagents = reduced.subagents.withoutCompletedSubagents())
            } else reduced
            val withTerminalOutput = if (event.type == "agent.terminal.output") {
                val processId = event.str("process_id")
                val chunk = event.str("chunk").orEmpty()
                withNewTurn.copy(backgroundProcesses = withNewTurn.backgroundProcesses.map { process ->
                    if (process.id == processId) process.copy(
                        outputTail = (process.outputTail + chunk).takeLast(PROCESS_OUTPUT_TAIL_CHARS),
                    ) else process
                })
            } else withNewTurn
            val nextPhase = when (event.type) {
                "message.start", "reasoning.delta", "reasoning.available" -> SessionRunPhase.THINKING
                "message.delta" -> SessionRunPhase.STREAMING
                "tool.start" -> SessionRunPhase.USING_TOOL
                "tool.complete" -> if (withTerminalOutput.isGenerating) SessionRunPhase.THINKING else runtime.phase
                "approval.request" -> SessionRunPhase.WAITING_APPROVAL
                "clarify.request" -> SessionRunPhase.WAITING_CLARIFICATION
                ServerRequests.CANCEL_EVENT, ServerRequests.OPEN_SNAPSHOT_EVENT ->
                    phaseAfterWithdrawal(runtime.phase, withTerminalOutput)
                "message.complete" -> if (isWatched(key)) SessionRunPhase.IDLE else SessionRunPhase.COMPLETED_UNREAD
                "error" -> SessionRunPhase.FAILED
                "session.info" -> when (event.bool("running")) {
                    true -> if (runtime.phase.isActive) runtime.phase else SessionRunPhase.THINKING
                    // Only a turn that WAS running can have just finished. For an idle conversation
                    // `running:false` restates a fact, and treating it as a completion is what put
                    // an unread dot on a four-day-old conversation that had not gained a single
                    // message (HG-62).
                    false -> when {
                        !runtime.phase.isActive -> runtime.phase
                        isWatched(key) -> SessionRunPhase.IDLE
                        else -> SessionRunPhase.COMPLETED_UNREAD
                    }
                    null -> runtime.phase
                }
                else -> runtime.phase
            }
            val finalChat = if (event.type == "session.info") {
                when (event.bool("running")) {
                    true -> withTerminalOutput.copy(isGenerating = true)
                    false -> withTerminalOutput.copy(isGenerating = false)
                    null -> withTerminalOutput
                }
            } else withTerminalOutput
            val now = System.currentTimeMillis()
            // `lastTerminalAt` drives the replay-dedup window, so an idle conversation's routine
            // `session.info{running:false}` must not keep stamping it (HG-62).
            val terminal = event.type == "error" || saysATurnJustFinished(event, wasRunning)
            val starting = !runtime.phase.isActive && (
                event.type == "message.start" ||
                    (event.type == "session.info" && event.bool("running") == true)
                )
            val phaseChanged = nextPhase != runtime.phase
            // An event that asserted nothing must not postpone the watchdog. The common case is a
            // `session.info` with no `running` bit: the probe's own `session.resume` draws one, it
            // restates nothing, and `logTransition` stays silent because phase/gen/streaming are
            // all unchanged — yet it used to stamp `lastEventAt`, which is the input BOTH the
            // stale-run threshold and `settleSilentRunFromHistory`'s grace check read. A run whose
            // completion was missed therefore kept deferring its own self-heal on the strength of
            // the probes sent to resolve it, which is why HG-100's log is a bare row of
            // `probing 1 active run(s)` with no verdict between them, forever.
            // The same reasoning already retired `sessions.changed` as a credit (HG-57,
            // `SessionsChangedProbeTest`); this generalizes it to every event.
            val informative = event.saysSomethingAboutTheRun() || phaseChanged || terminal || starting
            val todo = if (event.type == "tool.complete" && event.str("name") == "todo") {
                event.todoCounts()
            } else null
            runtime.copy(
                chat = when {
                    event.type == "message.complete" -> finalChat.copy(replySync = null)
                    event.type == "session.info" && terminal -> finalChat.awaitReply()
                    else -> finalChat
                },
                phase = nextPhase,
                toolName = when (event.type) {
                    "tool.start" -> event.str("name")?.ifBlank { null }
                    "tool.complete", "message.complete", "error" -> null
                    else -> runtime.toolName
                },
                lastEventAt = if (informative) now else runtime.lastEventAt,
                // Sticky: only an authoritative "this session is no longer running" clears the
                // flag. A run can emit message.complete (or a recoverable error) and keep working
                // — background processes still running, another message to follow — and dropping
                // the flag there used to hand the session back to the idle-background policy,
                // which closed the socket mid-run. Terminal transitions the app performs itself
                // (finishLocal / markFailed / markInterrupted) and observed run.completed /
                // run.interrupted still clear it.
                startedLocally = when (event.type) {
                    "session.info" -> if (event.bool("running") == false) false else runtime.startedLocally
                    else -> runtime.startedLocally
                },
                runStartedAt = if (starting) now else runtime.runStartedAt,
                todoDone = when {
                    starting -> 0
                    todo != null -> todo.first
                    else -> runtime.todoDone
                },
                todoTotal = when {
                    starting -> 0
                    todo != null -> todo.second
                    else -> runtime.todoTotal
                },
                lastTerminalAt = if (terminal) now else runtime.lastTerminalAt,
                occurredAt = if (phaseChanged || terminal || starting) now else runtime.occurredAt,
            )
        }
        if (event.type == "session.info" && event.bool("running") == false && wasRunning) {
            observedTerminalFence.add(key)
        }
        if (event.type in setOf("tool.complete", "message.complete", "agent.terminal.output") ||
            event.type in SUBAGENT_STATUS_EVENTS
        ) {
            scheduleProcessPolling(key, PROCESS_DISCOVERY_GRACE_POLLS)
        }
        if (event.type == ServerRequests.CANCEL_EVENT && withdrewACard) {
            // A withdrawal says the question is gone, not what the run did next: a timed-out
            // approval continues, an interrupt ends the run. Ask rather than guess.
            appScope.launch { probe(key, force = true) }
        }
        if (saysATurnJustFinished(event, wasRunning) || event.type == "error") {
            if (isWatched(key)) markRead(key) else markUnread(key)
            if (event.type == "message.complete" && mediaRepository != null) {
                // The final WebSocket event may already contain @image or Markdown image output.
                // Hydrate that snapshot immediately instead of waiting for the eventually
                // consistent REST history reconciliation passes below.
                val snapshot = _runtimes.value[key]?.chat?.messages.orEmpty()
                appScope.launch {
                    val hydrated = mediaRepository.hydrateMessages(snapshot, key.profile)
                    acceptHydratedImages(key, hydrated)
                }
            }
            _runtimes.value[key]?.let {
                val expected = expectationFor(it)
                scheduleHistoryReconciliation(key, if (it.chat.replySync == null) expected
                    else expected.copy(lastAssistantText = ""))
            }
        }
    }

    private data class HistoryExpectation(
        val userTurns: Int,
        val assistantTurns: Int,
        val lastUserText: String,
        val lastAssistantText: String,
        /**
         * Role and Hermes row id of every user/assistant turn counted above, so coverage can be
         * judged on the rows a snapshot actually spans (HG-104). A tail page starting at row N
         * cannot contain the turns this phone holds from before N, and must not be refused for it.
         */
        val turns: List<Pair<Role, Long?>> = emptyList(),
        /** Hermes row id of the turns [lastUserText]/[lastAssistantText] came from, for the same window exemption. */
        val lastUserServerId: Long? = null,
        val lastAssistantServerId: Long? = null,
    ) {
        /** Turns of [role] a snapshot beginning at row [start] must contain; all of them when null. */
        fun turnsFrom(role: Role, start: Long?): Int = when {
            start == null || turns.isEmpty() -> if (role == Role.USER) userTurns else assistantTurns
            else -> {
                val boundary = turns.indexOfFirst { it.second == start }
                if (boundary >= 0) turns.drop(boundary).count { it.first == role }
                else turns.count { it.first == role && it.second == null }
            }
        }
    }

    private fun expectationFor(runtime: SessionRuntime): HistoryExpectation {
        // An assistant turn the WebSocket is still folding has no server row yet — Hermes persists
        // the assistant turn only when it completes. While THIS PHONE WATCHES a run another device
        // started, that bubble is covered by [snapshotForReconcile]'s appended tail instead of by the snapshot,
        // and must not enter the coverage expectation or every fetch of the running session is
        // refused for lacking it (HG-141). A run this phone started keeps the old demand — the
        // foreground recovery gate and the HG-6/7/8 protections wait for Hermes to commit the
        // turn rather than let a half-fetched transcript pass as recovered. A user turn the phone
        // holds without an id is an unacknowledged send and KEEPS its expectation either way:
        // the snapshot must not silently drop it.
        val watchingARemoteRun = runtime.phase.isActive && !runtime.startedLocally
        val settled = runtime.chat.messages.filterNot {
            it.isUnsentLocalTurn() ||
                (watchingARemoteRun && it.role == Role.ASSISTANT && it.isStreaming && it.serverId == null)
        }
        return HistoryExpectation(
            userTurns = settled.count { it.role == Role.USER },
            assistantTurns = settled.count { it.role == Role.ASSISTANT },
            turns = settled
                .filter { it.role == Role.USER || it.role == Role.ASSISTANT }
                .map { it.role to it.serverId },
            lastUserText = settled.lastOrNull { it.role == Role.USER }?.text.orEmpty().matchText(),
            lastAssistantText = settled.lastOrNull { it.role == Role.ASSISTANT }?.text.orEmpty().matchText(),
            lastUserServerId = settled.lastOrNull { it.role == Role.USER }?.serverId,
            lastAssistantServerId = settled.lastOrNull { it.role == Role.ASSISTANT }?.serverId,
        )
    }

    /**
     * Reconcile several times because Hermes can emit its terminal event slightly before the final
     * database transaction becomes visible through REST. Every pass is safe: a snapshot that does
     * not yet cover the locally observed turn is rejected, while a later authoritative snapshot
     * repairs missing WebSocket start/delta/complete events.
     */
    private fun scheduleHistoryReconciliation(
        key: SessionRuntimeKey,
        expectation: HistoryExpectation,
    ) {
        val repository = sessionRepository ?: return
        historyReconcileJobs.remove(key)?.cancel()
        val checking = _runtimes.value[key]?.chat?.replySync == ReplySync.CHECKING
        lateinit var job: Job
        job = appScope.launch(start = CoroutineStart.LAZY) {
            try {
                for (delayMs in HISTORY_RECONCILE_DELAYS_MS) {
                    delay(delayMs)
                    if (checking && _runtimes.value[key]?.chat?.replySync != ReplySync.CHECKING) return@launch
                    val history = try {
                        repository.history(key.sessionId, key.profile, key.deviceId).map { it.organizedForDisplay() }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        DebugLog.log("history", "reconcile s=${key.sessionId} failed: ${error.message}")
                        continue
                    }
                    if (historyReconcileJobs[key] !== job ||
                        (checking && _runtimes.value[key]?.chat?.replySync != ReplySync.CHECKING)) return@launch
                    val accepted = acceptReconciledHistory(key, history, expectation)
                    if (_runtimes.value[key]?.chat?.replySync == ReplySync.CHECKING) continue
                    DebugLog.log(
                        "history",
                        "reconcile ${key.sessionId}: ${history.size} messages, accepted=$accepted",
                    )
                    if (accepted) {
                        if (mediaRepository != null) {
                            val committed = _runtimes.value[key]?.chat?.messages.orEmpty()
                            val hydrated = mediaRepository.hydrateMessages(committed, key.profile)
                            acceptHydratedImages(key, hydrated)
                        }
                        // The ladder exists to wait out a turn Hermes has not committed yet. Once
                        // an authoritative snapshot is accepted there is nothing left to wait for,
                        // and every further rung re-downloads the WHOLE transcript: four passes
                        // over a 0.5 MB conversation, on every reconnect, is what turned a routine
                        // socket blip into minutes of stalled traffic (measured 2026-09-03).
                        break
                    }
                }
                if (checking && historyReconcileJobs[key] === job) updateRuntime(key) { runtime ->
                    if (runtime.chat.replySync != ReplySync.CHECKING) runtime
                    else runtime.copy(chat = runtime.chat.copy(replySync = ReplySync.INCOMPLETE))
                }
            } finally {
                historyReconcileJobs.remove(key, job)
            }
        }
        historyReconcileJobs[key] = job
        job.start()
    }

    /**
     * One bounded reconcile when open() reuses an already-live session (HG-124): reuse used to be
     * a pure short-circuit, so a transcript gone stale behind the coverage gate stayed stale for
     * as long as the ViewModel lived. Throttled so repeated open() calls — configuration changes,
     * overlay round-trips — cost at most one ladder per interval.
     */
    fun requestReuseReconcile(key: SessionRuntimeKey) {
        val runtime = _runtimes.value[key] ?: return
        val now = nowProvider()
        if (now - (reuseReconcileAt[key] ?: 0L) < REUSE_RECONCILE_MIN_INTERVAL_MS) return
        reuseReconcileAt[key] = now
        scheduleHistoryReconciliation(key, expectationFor(runtime))
    }

    private fun acceptReconciledHistory(
        key: SessionRuntimeKey,
        messages: List<ChatMessage>,
        expectation: HistoryExpectation,
    ): Boolean {
        // The ladder spans seconds; judging a snapshot against the expectation captured when it
        // was scheduled rejects exactly the server-ahead snapshots HG-124 taught the gate to
        // accept — a cross-device prompt that landed mid-ladder made "current.lastUserText !=
        // expectation.lastUserText" refuse every remaining rung while the page sat stale (HG-141).
        // The expectation is therefore re-derived at acceptance time, carrying over only the
        // relaxations the scheduler chose (an interrupted stream's un-final assistant body).
        fun effective(runtime: SessionRuntime): HistoryExpectation =
            expectationFor(runtime).let {
                if (expectation.lastAssistantText.isBlank()) it.copy(lastAssistantText = "") else it
            }
        DebugLog.log("history") {
            val runtime = _runtimes.value[key]
            val snapshot = runtime?.let { snapshotForReconcile(messages, it.withoutUnsentLocalTurns()) } ?: messages
            val reason = if (runtime == null) null else snapshot.coverageGap(effective(runtime))
            if (reason == null) "reconcile s=${key.sessionId}: ${snapshot.size} rows cover the local turns"
            else {
                val expired = runtime?.let { staleLocalLead(it.withoutUnsentLocalTurns(), snapshot) } == true
                if (expired) "reconcile s=${key.sessionId}: stale local lead expired (HG-124), accepting over: $reason"
                else "reconcile s=${key.sessionId} rejected: $reason"
            }
        }
        updateRuntime(key, cause = "reconcile") { runtime ->
            val unsent = runtime.chat.messages.filter { it.isUnsentLocalTurn() }
            val live = runtime.withoutUnsentLocalTurns()
            // The newest page merged into the repository's window. Older rows the screen holds
            // beyond that window stay in front of it (HG-104), and the in-flight assistant tail
            // this phone is folding stays after it (HG-141).
            val snapshot = snapshotForReconcile(messages, live)
            // It is safe to refresh text while a run is still active as long as REST covers every
            // locally observed turn. Keep the phase unchanged; a terminal event/session.info still
            // owns the transition to idle. This also recovers deltas lost during reconnect.
            // The one refusal with no rung left to wait for is a lead the server has moved past
            // without ever persisting: an idle, long-quiet runtime holding rows REST will never
            // carry refused every fetch forever while the page sat stale (HG-124).
            if (live.losesPendingPrefix(snapshot)) return@updateRuntime runtime
            if (!snapshot.covers(effective(runtime)) && !staleLocalLead(live, snapshot)) {
                return@updateRuntime runtime
            }
            runtime.copy(
                chat = runtime.chat.copy(
                    // Order matters: identity first (list keys/anchors survive the swap), then
                    // timestamps inherited onto the aligned list.
                    messages = com.hermes.client.ui.chat.inheritStreamFields(
                        com.hermes.client.ui.chat.inheritTimestamps(
                            com.hermes.client.ui.chat.alignMessageIds(snapshot, live.chat.messages),
                            live.chat.messages,
                        ),
                        live.chat.messages,
                        runActive = runtime.phase.isActive,
                        runStartedAt = runtime.runStartedAt,
                    ) + unsent,
                    historyLoading = false,
                    historyLoaded = true,
                    historyError = null,
                ),
            ).withReplyVerdict(snapshot)
        }
        // StateFlow.update may retry its transform under contention, so keep the transform free of
        // side effects and derive acceptance from the committed snapshot afterward.
        // Timestamp inheritance, id alignment and stream-field inheritance all mutate the committed
        // list relative to the raw REST result, so acceptance compares content with stamps, ids,
        // reasoning, tools and streaming state normalized out. Comparing the inherited fields would
        // never match, and a reconcile that never "accepts" re-downloads the whole transcript on
        // every rung of the ladder (the 2026-09-03 fetch storm).
        val committedRuntime = _runtimes.value[key] ?: return false
        val committed = committedRuntime.chat.messages
        fun ChatMessage.comparable() = copy(
            timestamp = null, id = "", thinking = "", tools = emptyList(), isStreaming = false,
        )
        // Against the snapshot as grafted onto what was committed: the head it kept is the
        // committed list's own, so only the part the network answered for can differ.
        val expected = snapshotForReconcile(messages, committedRuntime.withoutUnsentLocalTurns()) +
            committedRuntime.chat.messages.filter { it.isUnsentLocalTurn() }
        return committed.size == expected.size &&
            committed.zip(expected).all { (a, b) -> a.comparable() == b.comparable() }
    }

    // An empty terminal marker may be the only server row after a streamed prefix.
    // Only carry visible local text across the same prompt, never the hidden payload.
    private fun preserveInterruptedPrefix(rows: List<ChatMessage>, live: List<ChatMessage>): List<ChatMessage> {
        val end = rows.lastOrNull() ?: return rows
        if (!end.interrupted || end.role != Role.ASSISTANT || end.text.isNotBlank()) return rows
        val user = rows.indexOfLast { it.role == Role.USER }
        val localUser = live.indexOfLast { it.role == Role.USER }
        if (user < 0 || localUser < 0) return rows
        val prompt = live[localUser]
        if (prompt.serverId != null) {
            if (prompt.serverId != rows[user].serverId) return rows
        } else if (prompt.text.isBlank() || prompt.text != rows[user].text ||
            rows.count { it.role == Role.USER } != live.count { it.role == Role.USER }) return rows
        if (rows.drop(user + 1).any { it.role == Role.ASSISTANT && it.text.isNotBlank() }) return rows
        val prefix = live.drop(localUser + 1).lastOrNull {
            it.role == Role.ASSISTANT && it.displayKind == null && !it.isError && it.text.isNotBlank() &&
                (it.serverId == null || (it.interrupted && it.serverId == end.serverId))
        } ?: return rows
        val visible = ChatMessage(end.id, Role.ASSISTANT, prefix.text, timestamp = end.timestamp,
            serverId = end.serverId, interrupted = true, finishReason = end.finishReason)
        return rows.dropLast(1) + visible
    }

    /**
     * The newest page grafted onto the rows the screen already holds (HG-104), with the in-flight
     * assistant bubbles this phone is folding appended after it while the run is active. Hermes
     * persists an assistant turn only when it completes, so a snapshot of a running session is
     * structurally one assistant turn short; without the append, accepting such a snapshot would
     * drop the live bubble's streamed text (HG-8), and refusing it instead left a cross-device
     * run's transcript frozen on the phone forever (HG-141). Appending only when the snapshot did
     * not bring the turn back itself keeps HG-122's in-progress REST row from being duplicated.
     */
    private fun snapshotForReconcile(messages: List<ChatMessage>, runtime: SessionRuntime): List<ChatMessage> {
        val grafted = preserveInterruptedPrefix(
            com.hermes.client.ui.chat.graftOlderHead(messages, runtime.chat.messages),
            runtime.chat.messages,
        )
        // Same ownership line as [expectationFor]: only a run this phone is merely watching needs
        // the append; a locally started run's in-flight turn is demanded from the snapshot itself.
        if (!runtime.phase.isActive || runtime.startedLocally) return grafted
        val pending = runtime.chat.messages.filter {
            it.role == Role.ASSISTANT && it.isStreaming && it.serverId == null
        }
        if (pending.isEmpty()) return grafted
        val start = grafted.firstOrNull()?.serverId
        val spannedAssistants = com.hermes.client.ui.chat.rowsFrom(runtime.chat.messages, start)
            .count { it.role == Role.ASSISTANT }
        val snapshotAssistants = grafted.count { it.role == Role.ASSISTANT }
        return if (snapshotAssistants >= spannedAssistants) grafted else grafted + pending
    }

    private fun List<ChatMessage>.covers(expectation: HistoryExpectation): Boolean = coverageGap(expectation) == null

    /** Null when the snapshot covers every locally observed turn; otherwise why it does not. */
    private fun List<ChatMessage>.coverageGap(expectation: HistoryExpectation): String? {
        val users = filter { it.role == Role.USER }
        val assistants = filter { it.role == Role.ASSISTANT }
        // Counted over the rows this snapshot spans: a tail page is judged on the tail (HG-104).
        val start = firstOrNull()?.serverId
        val expectedUsers = expectation.turnsFrom(Role.USER, start)
        val expectedAssistants = expectation.turnsFrom(Role.ASSISTANT, start)
        if (users.size < expectedUsers) return "userTurns ${users.size}<$expectedUsers"
        if (assistants.size < expectedAssistants) return "assistantTurns ${assistants.size}<$expectedAssistants"
        // Upstream staples its own attachment bookkeeping onto the persisted user row, and
        // Mappers only strips the shapes it knows, anchored to whole lines. A turn sent with
        // images therefore comes back longer than what the user typed, and an equality test
        // rejects that snapshot forever (HG-59): the phone kept a finished run spinning for ten
        // minutes while every REST answer already carried the result. The remote row containing
        // the local text is what "covers" has to mean, because the exact persisted shape belongs
        // to Hermes and we cannot version-negotiate it.
        //
        // "Containing the local text" cannot mean the LAST remote row either. A prompt sent from
        // another device reaches Hermes without a single message.* event ever reaching this
        // phone — only the run.started/run.completed pair does — so the REST snapshot can be a
        // whole turn AHEAD of the expectation, with the local turns still inside it. Judging
        // coverage by last-row equality rejected exactly that snapshot three times in a row
        // (HG-124, 20260924_102646_68e7a7) while the page sat stale until a manual refresh. The
        // count checks above already refuse snapshots that lag; here the local text just has to
        // survive in SOME remote row, with the HG-59 contains() tolerance intact.
        //
        // The window exemption mirrors turnsFrom's (HG-104): once a long cross-device run has
        // pushed the turn this text came from out of the newest page, no fetch of that page can
        // ever contain it again, and an in-window-only presence test would refuse every snapshot
        // forever while the page sat stale (HG-141). A null id keeps the test — that is an
        // unacknowledged local send the snapshot genuinely must still show.
        val userTurnInWindow = expectation.lastUserServerId == null ||
            start == null || any { it.serverId == expectation.lastUserServerId }
        if (userTurnInWindow &&
            expectation.lastUserText.isNotBlank() &&
            users.none {
                val remote = it.text.orEmpty().matchText()
                remote == expectation.lastUserText || remote.contains(expectation.lastUserText)
            }
        ) {
            return "last user turn differs"
        }
        if (expectation.lastAssistantText.isBlank()) return null
        // Same direction as the user branch: a cross-device round appends a newer assistant turn
        // after the one this phone watched stream, so coverage is presence, not last-row equality.
        // Same window exemption too: a turn that slid out of the newest page cannot be demanded
        // back from it (HG-141).
        val assistantTurnInWindow = expectation.lastAssistantServerId == null ||
            start == null || any { it.serverId == expectation.lastAssistantServerId }
        if (!assistantTurnInWindow) return null
        if (assistants.any {
                val persisted = it.text.orEmpty().matchText()
                persisted == expectation.lastAssistantText || persisted.contains(expectation.lastAssistantText)
            }
        ) return null
        return "last assistant text not yet persisted"
    }

    private fun String.matchText(): String = trim().replace(Regex("\\s+"), " ")

    /**
     * True when the local transcript's only lead over [snapshot] is rows Hermes never persisted —
     * a failed or interrupted send. The runtime must be idle, quiet for [STALE_LOCAL_LEAD_MS]
     * (the reconcile ladder runs for seconds after a commit-worthy event, never minutes), and the
     * snapshot's newest turn must be strictly newer than the newest one held locally, so an answer
     * that finished live and is only waiting on its commit stays protected (HG-124).
     */
    private fun staleLocalLead(runtime: SessionRuntime, snapshot: List<ChatMessage>): Boolean {
        if (runtime.phase.isActive || runtime.chat.isGenerating) return false
        if (runtime.lastEventAt <= 0L || nowProvider() - runtime.lastEventAt < STALE_LOCAL_LEAD_MS) return false
        val newestLocal = runtime.chat.messages.lastOrNull { it.timestamp != null }?.timestamp
        val newestRemote = snapshot.lastOrNull { it.timestamp != null }?.timestamp
        if (newestRemote == null) return false
        return newestLocal == null || newestRemote > newestLocal
    }

    /** Relay lifecycle events stamp ISO-8601 `occurredAt`; a malformed stamp falls back to now. */
    private fun parseOccurredAt(value: String?): Long? {
        val text = value?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrNull()
    }

    private suspend fun refreshProcesses(key: SessionRuntimeKey) {
        if (!isCurrentDeviceRoute(key)) return
        val runtime = _runtimes.value[key] ?: return
        val handle = runtime.liveHandle ?: return
        runCatching { chatRepository.listProcesses(handle) }
            .onSuccess { processes ->
                updateRuntime(key) { current ->
                    current.copy(
                        chat = current.chat.copy(backgroundProcesses = processes),
                        lastEventAt = if (processes.any { it.running }) {
                            System.currentTimeMillis()
                        } else current.lastEventAt,
                    )
                }
            }
        val requestedAt = System.currentTimeMillis()
        runCatching { chatRepository.listSubagents(handle) }
            .onSuccess { snapshot ->
                updateRuntime(key) { current ->
                    current.copy(chat = current.chat.copy(
                        subagents = reconcileSubagents(current.chat.subagents, snapshot, requestedAt),
                    ))
                }
            }
    }

    private fun scheduleProcessPolling(key: SessionRuntimeKey, gracePolls: Int = 0) {
        if (_runtimes.value[key]?.liveHandle.isNullOrBlank()) return
        if (gracePolls > 0) {
            processPollGraceRemaining.merge(key, gracePolls, ::maxOf)
        }
        val existing = processPollJobs[key]
        if (existing?.isActive == true) return
        val job = appScope.launch(start = CoroutineStart.LAZY) {
            try {
                do {
                    refreshProcesses(key)
                    val current = _runtimes.value[key] ?: break
                    val graceRemaining = processPollGraceRemaining.compute(key) { _, remaining ->
                        ((remaining ?: 0) - 1).coerceAtLeast(0)
                    } ?: 0
                    if (!current.hasActiveWork && graceRemaining <= 0) break
                    delay(PROCESS_POLL_MS)
                } while (isActive)
            } finally {
                processPollJobs.remove(key)
                processPollGraceRemaining.remove(key)
            }
        }
        processPollJobs[key] = job
        job.start()
    }

    /**
     * Conversations whose `session.resume` answer was too large for the relay to deliver.
     *
     * Resuming one of these is not a request that might succeed next time: the answer is the whole
     * transcript with every attachment re-inlined, so it is the same bytes again, and it only grows.
     * Before this the client asked anyway on every reconnect — 234 `session.resume` calls and zero
     * answers in HG-65 — and each attempt cost the Mac several seconds of re-reading images to
     * build a reply nobody could receive.
     *
     * Cleared by [bindLiveHandle]: a resume that lands proves the condition is gone.
     */
    private val undeliverableResumes = java.util.Collections.newSetFromMap(
        ConcurrentHashMap<SessionRuntimeKey, Boolean>(),
    )

    private suspend fun resumeRunningSessions() {
        val candidates = _runtimes.value.values.filter {
            it.phase == SessionRunPhase.RECONNECTING && isCurrentDeviceRoute(it.key)
        }
        candidates.forEach { runtime ->
            val liveStatus = readActiveStatus(runtime.key)
            if (liveStatus != null && liveStatus != ActiveSessionStatus.STARTING) {
                if (_runtimes.value[runtime.key] === runtime && isCurrentDeviceRoute(runtime.key)
                ) applyActiveStatus(runtime.key, liveStatus)
                // Reattach this phone's own stream after reconnect. A run started on PC only
                // needs its status mirrored here; probing must not steal its transport.
                if (!runtime.startedLocally || liveStatus == ActiveSessionStatus.IDLE) return@forEach
            }
            if (runtime.key in undeliverableResumes) {
                // History still reaches the phone — the REST path is chunked, so it is not subject
                // to the frame ceiling that stopped the resume — and it is what decides whether the
                // run finished. So the conversation recovers; it just recovers the other way.
                DebugLog.log("session", "resume after reconnect s=${runtime.key.sessionId} skipped: answer is undeliverable")
                scheduleHistoryReconciliation(
                    runtime.key,
                    expectationFor(runtime).copy(lastAssistantText = ""),
                )
                return@forEach
            }
            runCatching { chatRepository.resume(runtime.key.sessionId, runtime.key.profile) }
                .onSuccess { handle ->
                    bindLiveHandle(runtime.key, handle)
                    val access = if (handle.isNullOrBlank()) null else inspectAccess(runtime.key, handle)
                    if (access?.running == null) {
                        updateRuntime(runtime.key, cause = "reconnect") {
                            if (it.phase == SessionRunPhase.RECONNECTING) {
                                it.copy(phase = it.restoredPhaseAfterReconnect())
                            } else it
                        }
                    }
                }
                .onFailure { error ->
                    // Resume can race a task completing while the socket was down. Do not invent
                    // an interruption: lifecycle sync and authoritative history decide whether it
                    // finished, is still running, or genuinely stopped.
                    if ((error as? GatewayRpcException)?.code == RELAY_RESPONSE_TOO_LARGE_CODE) {
                        undeliverableResumes.add(runtime.key)
                    }
                    DebugLog.log("session", "resume after reconnect s=${runtime.key.sessionId} failed: ${error.message}")
                    scheduleHistoryReconciliation(
                        runtime.key,
                        expectationFor(runtime).copy(lastAssistantText = ""),
                    )
                }
        }
    }

    private fun isCurrentDeviceRoute(key: SessionRuntimeKey): Boolean =
        accountSessions == null || key.deviceId == null ||
            key.deviceId == accountSessions.transportRoutingContext()?.deviceId

    private companion object {
        const val PROCESS_POLL_MS = 5_000L
        const val SUBMITTING_SNAPSHOT_GRACE_MS = 30_000L
        /**
         * How long after a local terminal transition an inbox terminal event counts as the same
         * one. The inbox lags the live socket by the 2–3 s poll (plus the 45 s socket grace when
         * going idle), so two minutes covers a replay without swallowing a later run.
         */
        const val TERMINAL_REPLAY_WINDOW_MS = 2 * 60_000L
        const val PROCESS_DISCOVERY_GRACE_POLLS = 4
        const val PROCESS_OUTPUT_TAIL_CHARS = 4_000
        const val DEFAULT_PROFILE = "default"
        val HISTORY_RECONCILE_DELAYS_MS = longArrayOf(250L, 1_000L, 3_000L, 10_000L)
        val FOREGROUND_RECOVERY_DELAYS_MS = longArrayOf(0L, 250L, 750L, 1_500L)
        /** Keep recent idle histories warm without retaining every session opened in this process. */
        const val MAX_CACHED_IDLE_RUNTIMES = 20
        /** How long an event for a not-yet-aliased session waits for its alias before it is dropped. */
        const val PENDING_EVENT_TTL_MS = 60_000L
        const val PENDING_EVENT_CAP = 200
        /** A foreground run this long without any event is asked about by the watchdog. */
        const val STALE_RUN_MS = 3 * 60_000L
        /**
         * The same question for a phase that is still nothing but a disk claim (HG-100). Three
         * minutes is the benefit of the doubt owed to a run THIS process watched start: it may be
         * inside a long tool call, and nothing about its silence is suspicious. A phase restored
         * from disk has no such standing — the process that saw it start is gone, `session.access`
         * is absent upstream so nothing can confirm it, and the run may well have finished while
         * the app was dead. Thirty seconds is long enough for a genuine run's next event to land
         * (a reconnect plus the first delta) and short enough that a ghost does not outlive the
         * user's patience. The transcript still casts the deciding vote either way.
         */
        const val RESTORED_CLAIM_SETTLE_MS = 30_000L
        const val WATCHDOG_TICK_MS = 60_000L
        /** One probe per run per minute, however many triggers fire. */
        const val PROBE_MIN_INTERVAL_MS = 60_000L
        /**
         * How long an idle runtime must stay quiet before a strictly-ahead snapshot may retire
         * local rows Hermes never persisted. The coverage gate exists to wait out a turn's commit;
         * a failed or interrupted send is a lead the server will never match, and without this
         * expiry it refuses every fetch forever (HG-124: 20260924_102646_68e7a7 sat three hours
         * stale through six full fetches that were all refused).
         */
        const val STALE_LOCAL_LEAD_MS = 10 * 60_000L
        /** At most one reuse-triggered reconcile ladder per session per 30 s. */
        const val REUSE_RECONCILE_MIN_INTERVAL_MS = 30_000L
        /**
         * A burst of these arrives whenever upstream touches the list (a title, a usage update),
         * and each one would otherwise fan out a resume per visible conversation. Five seconds is
         * short enough that a state change the user is watching for is noticed while they are still
         * looking, and long enough that a burst costs one round of probes rather than twenty. The
         * per-run [PROBE_MIN_INTERVAL_MS] still applies underneath.
         */
        const val SESSIONS_CHANGED_PROBE_MIN_INTERVAL_MS = 5_000L
        /** Silent this long AND unreachable twice: the outcome is unconfirmed, the row stops spinning. */
        const val ACTIVE_RUN_HARD_CAP_MS = 30 * 60_000L
        /**
         * How long a probe waits for Hermes' `session.info{running}` before going to read the
         * transcript instead. Matches the 1.5s the chat screen already allows that push
         * (docs/DESIGN.md §5.4); past it, the answer is not coming on this round.
         */
        const val SESSION_INFO_GRACE_MS = 1_500L
        const val PROBE_FAILURES_BEFORE_GIVING_UP = 2
        /** Tail window that coalesces a burst of phase changes into one whole-file rewrite. */
        const val PHASE_PERSIST_MIN_INTERVAL_MS = 2_000L
        /** How long to wait for a run to settle before calling an approval answer undelivered. */
        const val APPROVAL_CONFIRM_SETTLE_MS = 2_500L
        /**
         * Causes that say nothing about whether the run is still live, so a runtime stays in
         * [restoredKeys] through them (HG-100). `restore` writes the claim and `reconnect` repeats
         * it when `session.access` cannot be read. The three history causes refresh TEXT: each one
         * deliberately leaves the phase to the events (see `acceptReconciledHistory` and
         * `acceptManualHistory`), so treating them as confirmation would credit the claim with
         * evidence its own code declines to act on — and on a cold start the reconnect drags a
         * reconcile along behind it, which is how the marker used to be cleared within the second.
         */
        val UNCONFIRMED_CAUSES = setOf("restore", "reconnect", "reconcile", "manual-refresh", "older-page")
    }
}

/**
 * The phase after `request.cancel` withdrew a card. A run still holding another card keeps waiting
 * on it; a run whose last card went away is no longer waiting on the user, and is assumed to carry
 * on (a timed-out approval or clarify does) until the probe the store sends says otherwise.
 */
/**
 * The unread set as the store should see it: what DataStore last emitted, with every mark that is
 * still queued for disk applied on top (HG-103).
 *
 * DataStore emits the whole persisted set, and it can emit a value older than a mark this process
 * already made — its first read in a fresh process, or any emission that lands before the queued
 * write does. Taking that value as-is put back a session the user had just opened: a push-woken
 * process had persisted it unread, the user opened the app and read it, and the next emission
 * restored it, so the launcher badge went to +1 after reading instead of down.
 */
internal fun overlayPendingReadMarks(persisted: Set<String>, pending: Map<String, Boolean>): Set<String> {
    if (pending.isEmpty()) return persisted
    val result = persisted.toMutableSet()
    pending.forEach { (token, unread) -> if (unread) result += token else result -= token }
    return result
}

internal fun phaseAfterWithdrawal(current: SessionRunPhase, chat: ChatUiState): SessionRunPhase = when {
    chat.pendingApproval != null -> SessionRunPhase.WAITING_APPROVAL
    chat.pendingClarify != null -> SessionRunPhase.WAITING_CLARIFICATION
    current == SessionRunPhase.WAITING_APPROVAL || current == SessionRunPhase.WAITING_CLARIFICATION ->
        SessionRunPhase.THINKING
    else -> current
}

/** What a notification-shade action answered; see [SessionRuntimeStore.settleShadeAnswer]. */
data class ShadeAnswer(
    val approval: Boolean,
    val requestId: String?,
    val serverRequest: Boolean,
    val questionId: String? = null,
    val answer: String = "",
)
