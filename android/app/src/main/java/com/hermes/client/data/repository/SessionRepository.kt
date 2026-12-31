package com.hermes.client.data.repository

import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import kotlinx.serialization.json.jsonObject
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.data.network.HermesRestApi
import com.hermes.client.data.network.MessageDto
import com.hermes.client.data.network.MessageOrder
import com.hermes.client.data.network.SearchResultDto
import com.hermes.client.data.network.SessionStatsDto
import com.hermes.client.domain.CompactionCarrier
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.HistoryLocator
import com.hermes.client.domain.Session
import com.hermes.client.domain.toDomain
import com.hermes.client.data.auth.AccountRoutingContext
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.ConversationDeviceStore
import com.hermes.client.domain.isRenderable
import kotlinx.coroutines.CoroutineScope
import com.hermes.client.data.network.SessionValidation
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Mirror the desktop sidebar session list: show interactive, used sessions only. Sessions whose
 * source is in [SessionRepository.EXCLUDED_SOURCES] — scheduled/internal automation and every
 * messaging platform (telegram/slack/email/… live in their own surfaces) — plus empty (0-message)
 * scratch sessions are hidden. A null/unknown source is kept.
 */
private fun Session.isInteractive(): Boolean =
    messageCount > 0 && (source == null || source !in SessionRepository.EXCLUDED_SOURCES)

/**
 * One older page merged into a conversation's transcript (HG-104): [messages] is the whole known
 * transcript afterwards, [reachedStart] whether its first row is now held, [added] how many rows
 * the page contributed.
 */
data class OlderHistoryPage(
    val messages: List<ChatMessage>,
    val reachedStart: Boolean,
    val added: Int,
)

internal class SessionChangeObserver(val changed: () -> Unit) :
    kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    // Identity only, so the UI need not retain the deferred or its response.
    var readId: Any = Any()
    companion object Key : kotlin.coroutines.CoroutineContext.Key<SessionChangeObserver>
}

class SessionRepository(
    private val rest: HermesRestApi,
    private val scope: CoroutineScope,
    /** Optional disk cache for raw transcript payloads. */
    private val transcripts: TranscriptStore? = null,
    private val accountSessions: AccountSessionManager? = null,
    private val conversationDevices: ConversationDeviceStore? = null,
    private val files: ChatFileRepository? = null,
    private val archiveClient: com.hermes.client.data.network.HermesGatewayClient? = null,
) {
    /**
     * Every non-archived, non-empty, non-internal session on the current route, WITHOUT the
     * messaging-source part of [isInteractive]. Both list readers fetch the same complete set,
     * so a bot session is resolvable by id no matter which surface loaded first.
     * [cachedAllProfiles] applies the interactive filter on the way out, so the Chats list is
     * unchanged; without this split [cachedSession] returned null for every messaging session,
     * which is why a bot conversation opened with no title and the profile's default model.
     */
    private class ListSnapshot(val route: String, val rows: List<Session>, val chatsLoaded: Boolean)
    @Volatile private var listSnapshot: ListSnapshot? = null

    private fun currentList() = listSnapshot?.takeIf { it.route == routeKey(accountSessions?.routingContext()) }

    private fun requireRoute(route: String) {
        if (routeKey(accountSessions?.routingContext()) != route) {
            throw kotlinx.coroutines.CancellationException("Session list owner changed")
        }
    }
    private val _loadedSessionTokens = MutableStateFlow<Set<String>?>(null)

    /**
     * [cachedSessionTokens] as of the last [listAllProfiles], published so the notification
     * coordinator recounts the launcher badge the moment a list lands and can persist it for a
     * push-woken process that never loads one (HG-103). Null until the first load.
     */
    val loadedSessionTokens: StateFlow<Set<String>?> = _loadedSessionTokens.asStateFlow()
    /** Raw row windows behind [historyCache], same keys and size (HG-104). */
    private val windowCache = object : LinkedHashMap<String, TranscriptWindow>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TranscriptWindow>?): Boolean =
            size > 10
    }

    /** Serializes read-merge-write of a window: a tail merge and an older page can race. */
    private val windowLock = Mutex()
    private class MappedHistory(val window: TranscriptWindow, val messages: List<ChatMessage>)
    private val historyCache = object : LinkedHashMap<String, MappedHistory>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MappedHistory>?): Boolean =
            size > 10
    }

    // A transcript and the cross-profile session list are each fetched by several independent
    // owners (chat open, history reconciliation, foreground recovery, the sessions screen, the
    // startup coordinator). They all wake up together after a reconnect, so before coalescing a
    // single recovery downloaded the SAME 0.5 MB transcript up to seven times in five seconds
    // (measured 2026-09-03 in the gateway access log). Identical concurrent fetches now share one
    // round trip; sequential retries still issue a fresh request, which is what the "wait for
    // Hermes to commit the turn" reconciliation ladder depends on.
    private class Fetch(val result: Deferred<*>, val changed: StateFlow<Boolean>, val id: Any = Any())
    private val inFlightFetches = mutableMapOf<String, Fetch>()

    /**
     * Runs [block] once per [key] while a call is in flight, handing every concurrent caller the
     * same result. The work runs on [scope], not the caller, so one caller giving up (the startup
     * gate abandons recovery after its own budget) neither cancels the shared fetch nor fails the
     * other waiters — and the response finishes instead of leaving the Connector streaming into an
     * aborted request. Each REST call carries its own deadline, so an entry cannot linger.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> coalesced(
        key: String,
        fresh: Boolean = false,
        validate: Boolean = false,
        block: suspend () -> T,
    ): T = kotlinx.coroutines.coroutineScope {
        val login = accountSessions?.session?.value?.modelSyncGeneration
        val fetchKey = "$login:$key"
        val fetch = synchronized(inFlightFetches) {
            inFlightFetches[fetchKey]?.takeUnless { fresh } ?: run {
                val changed = MutableStateFlow(false)
                val result = scope.async {
                    if (accountSessions?.session?.value?.modelSyncGeneration != login) {
                        throw kotlinx.coroutines.CancellationException("Login changed")
                    }
                    val batch = SessionValidation { changed.value = true }
                    val value = if (validate) kotlinx.coroutines.withContext(batch) { block() } else block()
                    if (accountSessions?.session?.value?.modelSyncGeneration != login) {
                        throw kotlinx.coroutines.CancellationException("Login changed")
                    }
                    batch.commit()
                    value
                }
                Fetch(result, changed).also { started ->
                    inFlightFetches[fetchKey] = started
                    result.invokeOnCompletion {
                        synchronized(inFlightFetches) {
                            if (inFlightFetches[fetchKey] === started) inFlightFetches.remove(fetchKey)
                        }
                    }
                }
            }
        }
        // Notify every live waiter on its own dispatcher, including late joiners.
        val observer = coroutineContext[SessionChangeObserver]
        observer?.readId = fetch.id
        val onChanged = observer?.changed
        val monitor = if (onChanged == null) null else launch {
            fetch.changed.first { it }
            onChanged()
        }
        try {
            fetch.result.await() as T
        } finally {
            monitor?.cancel()
        }
    }

    companion object {
        /**
         * Sources created by Hermes machinery rather than by a person's conversation. Upstream's
         * human-facing session pickers exclude kanban/tool/oneshot; cron has its own app surface,
         * and subagent is retained for older Hermes data. Keep this separate from messaging
         * sources so the Bots segment cannot accidentally classify new machinery as a channel.
         */
        val INTERNAL_SESSION_SOURCES: Set<String> = setOf(
            "cron", "subagent", "tool", "kanban", "oneshot",
        )

        /**
         * Sources hidden from the interactive sessions list. Local sources (cli/tui/desktop/…)
         * and the app's own `hermes-dispatch` sessions are NOT excluded — they show in the list.
         */
        val EXCLUDED_SOURCES: Set<String> = INTERNAL_SESSION_SOURCES + setOf(
            "telegram", "discord", "slack", "mattermost", "matrix", "signal", "whatsapp",
            "bluebubbles", "homeassistant", "email", "sms", "webhook", "api_server",
            "weixin", "wecom", "qqbot", "yuanbao", "dingtalk", "feishu",
        )
        private val INTERNAL_TOOL_ROLES = setOf("tool", "function", "tool_result", "tool_call")

        // Coalescing keys. The two list keys are distinct because they are different queries;
        // `activityFeed` keeps cron sessions, so it deliberately does NOT share the list key.
        private const val LIST_ALL_KEY = "sessions:all"
        private const val BOT_LIST_KEY = "sessions:bots"
        private const val ARCHIVED_ALL_KEY = "sessions:archived"
        private const val HISTORY_KEY_PREFIX = "history:"
        private const val OLDER_HISTORY_KEY_PREFIX = "history-older:"

        /** 200 pages of 100 rows: far past any real conversation, short of looping forever. */
        const val FULL_HISTORY_MAX_PAGES = 200

        /** Full pages that add nothing tolerated per older-page request before giving up (as the Web client). */
        const val OLDER_PAGE_MAX_ATTEMPTS = 5
    }

    suspend fun list(profile: String? = null, deviceId: String? = null): List<Session> {
        val defaultContext = accountSessions?.routingContext()
        val context = if (!deviceId.isNullOrBlank() && defaultContext != null) {
            defaultContext.copy(deviceId = deviceId)
        } else {
            defaultContext
        }
        return bindToRoute(
            rest.sessions(limit = 50, offset = 0, profile = profile, deviceId = context?.deviceId)
                .map { it.toDomain() },
            context,
        )
    }

    /**
     * All non-archived sessions across every profile, each tagged with its true profile.
     * This is the desktop-mirror list source — it replaces the single-profile [list] for the
     * sessions screen. The endpoint already excludes archived; the filter is defensive.
     * [isInteractive] hides internal automation + empty sessions so the counts match a human
     * session picker.
     */
    suspend fun listAllProfiles(): List<Session> {
        val context = accountSessions?.routingContext()
        val route = routeKey(context)
        val epoch = pinEpoch.get()
        return coalesced("$LIST_ALL_KEY:$route:$epoch", validate = true) {
            requireRoute(route)
            val all = bindToRoute(
                loadSessionPages(context, INTERNAL_SESSION_SOURCES),
                context,
            ).filter { !it.archived && it.messageCount > 0 }
            requireRoute(route)
            // Only this method sets the loaded flag: it is the Chats list's "finished loading"
            // gate, and botSessions() populating the same cache must not satisfy it.
            if (pinEpoch.get() != epoch) throw kotlinx.coroutines.CancellationException("Stale pin snapshot")
            listSnapshot = ListSnapshot(route, all, true)
            _loadedSessionTokens.value = all.sessionTokens()
            all.filter { it.isInteractive() }
        }
    }

    private data class StartupList(val route: String, val login: String?)
    private val startupList = java.util.concurrent.atomic.AtomicReference<StartupList?>()

    /** Stage the complete list without exposing it before startup has verified the route. */
    internal suspend fun prepareStartupList(): () -> Unit {
        val context = accountSessions?.routingContext()
        val route = routeKey(context)
        val login = accountSessions?.session?.value?.modelSyncGeneration
        val batch = SessionValidation {}
        val timing = kotlin.coroutines.coroutineContext[com.hermes.client.data.diagnostics.StartupTiming]
        val rows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default + batch) {
            val pages = loadSessionPages(context, INTERNAL_SESSION_SOURCES)
            requireRoute(route)
            if (accountSessions?.session?.value?.modelSyncGeneration != login)
                throw kotlinx.coroutines.CancellationException("Startup list login changed")
            timing?.mark("list-binding", "start rows=${pages.size}")
            val bound = bindToRoute(pages, context)
            timing?.mark("list-binding", "complete rows=${bound.size}")
            bound.filter { !it.archived && it.messageCount > 0 }
        }
        timing?.mark("list", "rows=${rows.size}")
        return {
            requireRoute(route)
            if (accountSessions?.session?.value?.modelSyncGeneration != login)
                throw kotlinx.coroutines.CancellationException("Startup list login changed")
            batch.commit()
            listSnapshot = ListSnapshot(route, rows, true)
            _loadedSessionTokens.value = rows.sessionTokens()
            startupList.set(StartupList(route, login))
        }
    }

    internal fun consumeStartupList(): Boolean {
        val prepared = startupList.getAndSet(null)
        return prepared != null && hasLoadedAllProfiles() &&
            prepared == StartupList(routeKey(accountSessions?.routingContext()), accountSessions?.session?.value?.modelSyncGeneration)
    }

    /**
     * Every non-archived, non-empty, non-internal session across profiles, WITHOUT the messaging
     * filter. [listAllProfiles] drops messaging sources on purpose — they would flood the Chats
     * list — so the Bots segment needs its own read of the same endpoint.
     */
    suspend fun botSessions(): List<Session> {
        val context = accountSessions?.routingContext()
        val route = routeKey(context)
        val epoch = pinEpoch.get()
        return coalesced("$BOT_LIST_KEY:$route:$epoch") {
            requireRoute(route)
            val all = bindToRoute(
                loadSessionPages(context, INTERNAL_SESSION_SOURCES),
                context,
            ).filter { !it.archived && it.messageCount > 0 }
            requireRoute(route)
            if (pinEpoch.get() != epoch) throw kotlinx.coroutines.CancellationException("Stale pin snapshot")
            listSnapshot = ListSnapshot(route, all, currentList()?.chatsLoaded == true)
            all
        }
    }

    /**
     * The session row for [sessionId], from cache when warm and otherwise through the same
     * coalesced cross-profile read [listAllProfiles] uses. The chat screen calls this instead of
     * [list], which is a 50-row recency window: a session outside it silently came back without a
     * title or a model, and for messaging sessions that was every session older than the last 50.
     */
    suspend fun sessionMeta(sessionId: String, profile: String? = null, deviceId: String? = null): Session? {
        cachedSession(sessionId, profile, deviceId)?.let { return it }
        runCatching { listAllProfiles() }
        return cachedSession(sessionId, profile, deviceId)
    }

    fun cachedAllProfiles(): List<Session> = currentList()?.rows.orEmpty().filter { it.isInteractive() }

    /** Distinguishes a successfully loaded empty list from a list that has not been fetched yet. */
    fun hasLoadedAllProfiles(): Boolean = currentList()?.chatsLoaded == true

    /**
     * Read tokens for every session this process knows about, or null when nothing has been
     * loaded yet. The launcher badge intersects the persisted unread set with this: that set is
     * unbounded and only [SessionReadStore.markRead] ever shrinks it, so a token whose session no
     * longer reaches the list can never be cleared by opening it — the badge would keep counting
     * something the user cannot see, let alone act on.
     *
     * Deliberately built from the unfiltered cache rather than [cachedAllProfiles]: a bot or
     * non-interactive session that really is unread should still count. Archived and empty
     * sessions are already gone by the time they land here, and those are correctly invisible.
     */
    fun cachedSessionTokens(): Set<String>? {
        return currentList()?.takeIf { it.chatsLoaded }?.rows?.sessionTokens()
    }

    private fun List<Session>.sessionTokens(): Set<String> =
        mapTo(HashSet()) { SessionReadStore.token(it.profile, it.id, it.deviceId) }

    fun cachedSession(sessionId: String, profile: String? = null, deviceId: String? = null): Session? =
        currentList()?.rows?.firstOrNull {
            it.id == sessionId &&
                (profile.isNullOrBlank() || it.profile == profile) &&
                (deviceId.isNullOrBlank() || it.deviceId == deviceId)
        }

    /**
     * Mission Control feed source: like [listAllProfiles] but KEEPS cron-produced sessions, so a
     * scheduled run's actual output (which the gateway stores as a real `source="cron"` session)
     * is openable straight from the activity feed. Still drops archived + empty sessions.
     */
    suspend fun activityFeed(): List<Session> {
        val context = accountSessions?.routingContext()
        return bindToRoute(
            rest.profileSessions(deviceId = context?.deviceId).sessions.map { it.toDomain() },
            context,
        )
            .filter { !it.archived && it.messageCount > 0 }
    }

    /** All archived sessions across every profile (the cross-profile archived view). */
    suspend fun archivedAllProfiles(afterMutation: Boolean = false): List<Session> {
        val context = accountSessions?.routingContext()
        return coalesced("$ARCHIVED_ALL_KEY:${routeKey(context)}", fresh = afterMutation) {
            bindToRoute(
                loadSessionPages(context, EXCLUDED_SOURCES, archivedOnly = true),
                context,
            ).filter { it.archived && it.isInteractive() }
        }
    }

    /**
     * Read the complete filtered list before publishing it. This also brings back phone-local
     * pins beyond page one without rewriting their stored identity. Messaging rows are retained
     * in the shared live cache; the Chats/Bots surfaces keep their own final filters.
     *
     * Hermes can append server-pinned rows outside the requested window. Advance by the server
     * page width, never by the returned/deduplicated count, and dedupe by (profile, id).
     * A partial/error response never replaces the last complete cache. The finite guard fails
     * through the existing retryable list error instead of silently truncating a huge list.
     */
    private suspend fun loadSessionPages(
        context: AccountRoutingContext?,
        excludeSources: Set<String>,
        archivedOnly: Boolean = false,
    ): List<Session> {
        val initialRoute = routeKey(context)
        val rows = LinkedHashMap<Pair<String?, String>, Session>()
        var offset = 0
        var previousPage: List<Pair<String?, String>>? = null
        val previousPins by lazy {
            currentList()?.rows.orEmpty().filter { it.pinned ?: it.previouslyPinned }
                .associateBy { it.profile to it.id }
        }
        fun requireSameRoute() {
            if (initialRoute != routeKey(accountSessions?.routingContext())) {
                throw kotlinx.coroutines.CancellationException("Session list route changed")
            }
        }
        val timing = kotlin.coroutines.coroutineContext[com.hermes.client.data.diagnostics.StartupTiming]
        repeat(200) { pageIndex ->
            requireSameRoute()
            val page = rest.profileSessions(
                limit = 500, archivedOnly = archivedOnly, deviceId = context?.deviceId,
                offset = offset, excludeSources = excludeSources, minMessages = 1,
            )
            requireSameRoute()
            if (page.errors.isNotEmpty() || (page.offset != null && page.offset != offset)) {
                throw java.io.IOException("Incomplete session list or unsupported cursor")
            }
            val width = page.limit ?: 500
            if (width !in 1..500) throw java.io.IOException("Invalid session list page width")
            val mapped = page.sessions.map { dto ->
                val row = dto.toDomain()
                if (row.pinned != null || archivedOnly) row else {
                    val last = previousPins[row.profile to row.id]
                    row.copy(previouslyPinned = last != null && last.lineageRootId == row.lineageRootId)
                }
            }
            timing?.mark("list-page", "page=${pageIndex + 1} rows=${mapped.size}")
            val keys = mapped.map { it.profile to it.id }
            if (keys.isNotEmpty() && keys == previousPage) {
                throw java.io.IOException("Session list cursor did not advance")
            }
            mapped.forEach { rows[it.profile to it.id] = it }
            // Totals can include hidden/compression rows, so a short actual page is terminal too.
            if (mapped.size < width || (page.total > 0 && offset + width >= page.total)) {
                return rows.values.toList()
            }
            previousPage = keys
            offset += width
        }
        throw java.io.IOException("Session list pagination exceeded its safety budget")
    }
    suspend fun stats(profile: String? = null): SessionStatsDto = rest.sessionStats(profile)
    /** Message-content search over the same interactive sources the list shows. */
    suspend fun search(query: String, profile: String? = null): List<SearchResultDto> =
        rest.searchSessions(
            query,
            profile,
            excludeSources = EXCLUDED_SOURCES,
            deviceId = accountSessions?.routingContext()?.deviceId,
        )
    suspend fun archived(profile: String? = null): List<Session> =
        accountSessions?.routingContext().let { context ->
            bindToRoute(rest.archivedSessions(profile, context?.deviceId).map { it.toDomain() }, context)
        }
    // Tool/function turns are model context, not conversation turns. Their payload format is not
    // stable (untrusted wrappers, command result JSON, escaped markdown, skill documents, etc.),
    // so trying to recognize individual payload shapes will always leak the next variant. Remove
    // these roles at the data boundary and render only user/assistant/system conversation history.
    // Live tool activity still appears through tool.start/tool.complete as compact status cards.
    suspend fun history(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
    ): List<ChatMessage> =
        coalesced("$HISTORY_KEY_PREFIX${historyKey(sessionId, profile, deviceId)}", validate = true) {
            val key = historyKey(sessionId, profile, deviceId)
            // Only the newest page travels (HG-104). It is merged into what this device already
            // holds, so older rows loaded earlier — from disk or by scrolling up — are kept and
            // the caller still receives the whole known transcript, as it always has.
            val raw = rest.messagesRaw(
                sessionId, profile, deviceId,
                limit = TranscriptWindow.HISTORY_PAGE_SIZE,
                order = MessageOrder.LATEST,
                preview = true,
            )
            val tail = TranscriptWindow.rowsOf(raw)
            windowLock.withLock {
                requireHistoryOwner(key, sessionId, profile, deviceId)
                val latest = TranscriptWindow.mergeTail(knownWindow(key), tail, TranscriptWindow.HISTORY_PAGE_SIZE)
                // The held window can grow while the validated tail is in flight. Reuse only
                // an exact complete window, and still restore local attachments and reconcile.
                val cached = synchronized(historyCache) { historyCache[key] }
                if (cached != null && cached.window == latest && cached.messages.none { it.files.isNotEmpty() }) cached.messages
                else commitWindow(key, latest, sessionId, profile, deviceId).messages
            }
        }

    /**
     * Load one page older than what is held for this conversation and merge it in front
     * (HG-104). [OlderHistoryPage.messages] is the whole known transcript after the merge, mapped
     * the same way [history] maps it; [OlderHistoryPage.added] is how many rows the page brought.
     * With nothing held yet this degenerates into loading the newest page.
     */
    suspend fun olderHistory(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
    ): OlderHistoryPage =
        coalesced("$OLDER_HISTORY_KEY_PREFIX${historyKey(sessionId, profile, deviceId)}") {
            val key = historyKey(sessionId, profile, deviceId)
            val before = windowLock.withLock { knownWindow(key) }
            if (before != null && before.reachedStart) {
                return@coalesced OlderHistoryPage(mapWindow(before, sessionId, profile, deviceId), reachedStart = true, added = 0)
            }
            // A full page that adds nothing lies inside rows already held (the conversation grew
            // by more than a page since the window loaded): skip one page further and ask again,
            // a bounded number of times. Only a short page marks the start.
            var skip = 0
            var attempt = 0
            var result: OlderHistoryPage
            do {
                val raw = rest.messagesRaw(
                    sessionId, profile, deviceId,
                    // Include one held boundary row: IDs can go backwards after compaction,
                    // so only an actual overlap proves that this page precedes the window.
                    limit = TranscriptWindow.HISTORY_PAGE_SIZE + 1,
                    offset = maxOf(0, (before?.serverRows ?: 0) - 1) + skip,
                    order = MessageOrder.LATEST,
                    preview = true,
                )
                val page = TranscriptWindow.rowsOf(raw)
                attempt++
                skip += TranscriptWindow.HISTORY_PAGE_SIZE
                result = windowLock.withLock {
                    // Re-read: a tail merge may have landed while the page was in flight.
                    val current = knownWindow(key) ?: TranscriptWindow(emptyList(), reachedStart = false)
                    // A refresh may have reset to another compaction generation or reached the
                    // beginning while this request travelled. Its old offset no longer names the
                    // current window; do not revive removed/rewound rows from the stale page.
                    if (current.reachedStart || (before != null && before.rows.isNotEmpty() &&
                            current.rows.none { it["id"] == before.rows.first()["id"] })) {
                        return@withLock OlderHistoryPage(mapWindow(current, sessionId, profile, deviceId), current.reachedStart, added = 0)
                    }
                    val boundary = current.rows.firstOrNull()?.get("id")
                    if (boundary != null && page.none { it["id"] == boundary }) {
                        if (page.size < TranscriptWindow.HISTORY_PAGE_SIZE + 1 || attempt == OLDER_PAGE_MAX_ATTEMPTS) {
                            throw com.hermes.client.data.error.HistoryPageChangedException()
                        }
                        return@withLock OlderHistoryPage(mapWindow(current, sessionId, profile, deviceId), reachedStart = false, added = 0)
                    }
                    val merge = TranscriptWindow.mergeOlder(current, page, TranscriptWindow.HISTORY_PAGE_SIZE + 1)
                    val committed = commitWindow(key, merge.window, sessionId, profile, deviceId)
                    OlderHistoryPage(committed.messages, merge.window.reachedStart, merge.added)
                }
            } while (result.added == 0 && !result.reachedStart && attempt < OLDER_PAGE_MAX_ATTEMPTS)
            result
        }

    /**
     * The whole conversation, paging older until its first row (HG-104). For a caller that needs
     * the entire transcript rather than what is on screen — attaching another conversation as a
     * document. [maxPages] only guards against an upstream that never stops answering full pages;
     * [TranscriptWindow.mergeOlder] already ends on a page that adds nothing.
     */
    suspend fun fullHistory(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
        maxPages: Int = FULL_HISTORY_MAX_PAGES,
    ): List<ChatMessage> {
        val rows = mutableListOf<MessageDto>()
        val seen = mutableSetOf<Int>()
        var offset = 0
        repeat(maxPages) {
            // Attachment/export callers need every original byte, independent of the UI window.
            val page = rest.parseMessages(rest.messagesRaw(
                sessionId, profile, deviceId, limit = 500, offset = offset, order = MessageOrder.OLDEST,
            ))
            page.forEach { row -> if (row.id == null || seen.add(row.id)) rows.add(row) }
            if (page.size < 500) return restoreFiles(mapHistory(rows), sessionId, profile, deviceId)
            offset += page.size
        }
        return restoreFiles(mapHistory(rows), sessionId, profile, deviceId)
    }

    // Verify the same ordered rows twice. Never publish a capped window, an unstable page
    // boundary or the local optimistic tail as a complete public transcript.
    internal suspend fun linkHistory(
        id: String, profile: String?, device: String,
        freezeTail: Boolean = false,
        tooLarge: () -> Nothing = { throw com.hermes.client.data.error.HistoryPageChangedException() },
    ): List<ChatMessage> {
        val rows = mutableListOf<MessageDto>()
        val limit = TranscriptWindow.HISTORY_PAGE_SIZE
        var chars = 0L
        suspend fun read(offset: Int, order: MessageOrder = MessageOrder.OLDEST): List<MessageDto> {
            val raw = rest.messagesRaw(id, profile, device, limit = limit, offset = offset, order = order, preview = true)
            if (order == MessageOrder.OLDEST && offset == rows.size) {
                chars += raw.length
                if (chars > 32L * 1024 * 1024) tooLarge()
            }
            return rest.parseMessages(raw)
        }
        // Anchor running conversations before walking the history. An append must neither
        // invalidate the draft nor bring a later message into a public snapshot.
        val tail = if (freezeTail) read(0, MessageOrder.LATEST) else null
        if (tail != null) check(tail.isNotEmpty() && tail.last().id != null)
        val seen = mutableSetOf<Int>()
        repeat(FULL_HISTORY_MAX_PAGES) {
            val batch = read(rows.size)
            val boundary = if (tail == null) -1 else batch.indexOfFirst { it.id == tail.last().id }
            val page = if (boundary < 0) batch else batch.take(boundary + 1)
            check(page.all { it.id != null && seen.add(it.id) })
            rows.addAll(page)
            if (boundary >= 0 || page.size < limit) {
                if (tail != null) check(boundary >= 0 && rows.takeLast(limit) == tail)
                for (offset in 0 until rows.size step limit) {
                    val expected = rows.subList(offset, minOf(offset + limit, rows.size))
                    val actual = read(offset)
                    check((if (tail == null) actual else actual.take(expected.size)) == expected)
                }
                // A short or malformed oldest page must not silently omit the newest answers.
                if (tail == null) check(read(0, MessageOrder.LATEST).map { it.id } == rows.takeLast(limit).map { it.id })
                return restoreFiles(mapHistory(rows), id, profile, device)
            }
        }
        tooLarge()
    }

    suspend fun fullHistoryRow(locator: HistoryLocator, deviceId: String?): MessageDto? =
        rest.fullHistoryRow(locator.sessionId, locator.profile, deviceId, locator.rowId, locator.offset)

    /**
     * Whether rows older than those held may exist: false once the first row is loaded, null when
     * nothing is held in memory — [olderHistory] then settles it from disk or with one request.
     * Memory only, so it is cheap to ask on every scroll.
     */
    fun hasOlderHistory(sessionId: String, profile: String? = null, deviceId: String? = null): Boolean? =
        synchronized(windowCache) { windowCache[historyKey(sessionId, profile, deviceId)] }
            ?.let { !it.reachedStart }

    /**
     * The transcript a previous app run left on disk, mapped through [mapHistory] — the same
     * function the network path uses, so a cached transcript renders exactly like a fresh one and
     * a mapping fix reaches old payloads without a migration.
     *
     * Null when nothing is stored, when the payload no longer parses (an app that changed its DTOs
     * simply refetches), or when it maps to nothing renderable. Populating the memory cache here
     * means the second open in the same run does not touch the disk either.
     */
    suspend fun diskHistory(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
    ): List<ChatMessage>? {
        val key = historyKey(sessionId, profile, deviceId)
        val raw = transcripts?.read(key) ?: return null
        val window = TranscriptWindow.fromStored(raw) ?: return null
        val loaded = runCatching { mapWindow(window, sessionId, profile, deviceId) }.getOrNull()
        if (loaded.isNullOrEmpty() || key != historyKey(sessionId, profile, deviceId)) return null
        // The network may have answered first; a stored copy never replaces a fresher one.
        synchronized(windowCache) { if (!windowCache.containsKey(key)) windowCache[key] = window }
        synchronized(historyCache) { if (!historyCache.containsKey(key)) historyCache[key] = MappedHistory(window, loaded) }
        return loaded
    }

    /** The window held for [key]: memory first, then disk. Call under [windowLock]. */
    private suspend fun knownWindow(key: String): TranscriptWindow? {
        synchronized(windowCache) { windowCache[key] }?.let { return it }
        val raw = transcripts?.read(key) ?: return null
        return TranscriptWindow.fromStored(raw)
    }

    private class Committed(val messages: List<ChatMessage>)

    /** Map [window], cache both forms, and persist it. Call under [windowLock]. */
    private suspend fun commitWindow(key: String, window: TranscriptWindow, sessionId: String, profile: String?, deviceId: String?): Committed {
        val payload = window.payload()
        val loaded = restoreFiles(mapHistory(rest.parseMessages(payload)), sessionId, profile, deviceId)
        requireHistoryOwner(key, sessionId, profile, deviceId)
        synchronized(windowCache) { windowCache[key] = window }
        synchronized(historyCache) { historyCache[key] = MappedHistory(window, loaded) }
        // Persisting must not sit between the caller and its transcript: gzip plus a file
        // write is pure overhead on the path a screen is waiting on. The store's own budget
        // and failure handling make a dropped write a non-event.
        transcripts?.let { store -> scope.launch { store.write(key, payload) } }
        return Committed(loaded)
    }

    private suspend fun mapWindow(window: TranscriptWindow, sessionId: String, profile: String?, deviceId: String?): List<ChatMessage> =
        restoreFiles(mapHistory(rest.parseMessages(window.payload())), sessionId, profile, deviceId)

    private suspend fun restoreFiles(messages: List<ChatMessage>, sessionId: String, profile: String?, deviceId: String?): List<ChatMessage> =
        files?.restoreSentFiles(messages, sessionId, profile, deviceId) ?: messages

    // Tool-result rows never become turns of their own, but they are the only place the
    // persisted outcome of a call lives: join them back onto the assistant turn's cards
    // by tool_call_id so a rebuilt timeline matches the one that streamed live.
    private fun mapHistory(rows: List<MessageDto>): List<ChatMessage> {
        val toolResults = rows
            .filter { it.role.lowercase() in INTERNAL_TOOL_ROLES && !it.toolCallId.isNullOrBlank() }
            .associateBy { it.toolCallId!! }
        val mapped = rows
            .filterNot { it.role.lowercase() in INTERNAL_TOOL_ROLES }
            .mapIndexed { i, dto ->
                val m = dto.toDomain(toolResults)
                dto to m.copy(id = "h-$i-${m.id}")
            }
        return CompactionCarrier.withoutReplayCopies(mapped)
            // A compaction handoff projected down to nothing is machine scaffolding, not a
            // turn anyone took. Indices are assigned first so ids stay stable across the drop.
            .filter { it.isRenderable() }
    }

    fun cachedHistory(sessionId: String, profile: String? = null, deviceId: String? = null): List<ChatMessage>? =
        synchronized(historyCache) { historyCache[historyKey(sessionId, profile, deviceId)]?.messages }

    // Old device-only disk keys have no verifiable owner. Refill rather than migrate them.
    private fun cacheOwner(): String = accountSessions?.session?.value?.let {
        listOf(it.baseUrl, it.accountId, it.modelSyncGeneration, it.deviceRouteMode.name)
            .joinToString("") { part -> "${part.length}:$part" }
    }.orEmpty()

    private fun historyKey(sessionId: String, profile: String?, deviceId: String?): String {
        val owner = cacheOwner()
        if (accountSessions == null) return (deviceId?.takeIf { it.isNotBlank() }?.let { "$it/" } ?: "") +
            "${profile.orEmpty()}/$sessionId"
        val device = deviceId ?: accountSessions.routingContext()?.deviceId
        return "owned:$owner" + listOf(device.orEmpty(), profile.orEmpty(), sessionId)
            .joinToString("") { part -> "${part.length}:$part" }
    }

    private fun requireHistoryOwner(key: String, sessionId: String, profile: String?, deviceId: String?) {
        if (key != historyKey(sessionId, profile, deviceId)) {
            throw kotlinx.coroutines.CancellationException("History owner changed")
        }
    }

    fun currentDeviceId(): String? = accountSessions?.routingContext()?.deviceId

    fun bindConversation(profile: String?, sessionId: String, deviceId: String? = currentDeviceId()) {
        val account = accountSessions?.session?.value ?: return
        val device = deviceId?.takeIf { it.isNotBlank() } ?: return
        conversationDevices?.bind(account.accountId, profile, sessionId, device)
    }

    private fun bindToRoute(items: List<Session>, context: AccountRoutingContext?): List<Session> {
        if (context == null) return items
        if (items.isNotEmpty()) {
            conversationDevices?.bindAll(context.accountId, context.deviceId, items.map { session ->
                ConversationDeviceStore.SessionRef(session.profile, session.id)
            })
        }
        return items.map { it.copy(deviceId = context.deviceId) }
    }

    private fun routeKey(context: AccountRoutingContext?): String =
        cacheOwner() + (context?.let { "${it.accountId}:${it.deviceId}" } ?: "legacy")

    // Separate reads started before a pin write from the mandatory post-write readback.
    private val pinEpoch = java.util.concurrent.atomic.AtomicLong()

    suspend fun setPinned(row: Session, pinned: Boolean) {
        val context = checkNotNull(accountSessions?.routingContext())
        val scope = routeKey(context)
        val profile = requireNotNull(row.profile)
        val root = row.lineageRootId ?: row.id
        fun current(): Boolean = routeKey(accountSessions?.routingContext()) == scope &&
            accountSessions?.transportRoutingContext() == context && row.deviceId == context.deviceId
        check(current() && row.pinned == !pinned && !row.archived && !row.pendingLocalCreation)
        val cached = checkNotNull(cachedSession(row.id, profile, row.deviceId))
        check(cached.lineageRootId == row.lineageRootId && cached.pinned == row.pinned &&
            cached.title == row.title && cached.runtimeRevision == row.runtimeRevision)
        mutateFenced(root, profile, row.deviceId) { _, _ ->
            try {
                rest.writePin(root, profile, context.deviceId, pinned, current = ::current)
            } finally {
                pinEpoch.incrementAndGet()
            }
        }
    }

    private val archiveInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    // All mutations carry the session's profile so the gateway hits the right per-profile DB
    // (otherwise the call 404s and the change silently no-ops). Hermes ≥ 0.22.5 additionally
    // fences every session write (upstream change 2026-10-16): without a fresh request id and
    // the row's runtime revision the answer is 409 client_upgrade_required and nothing changes —
    // the silent archive no-op of HG-250. A concurrent edit answers 409 revision_conflict; the
    // intent is surfaced to the user without automatically replaying any session mutation.
    suspend fun rename(sessionId: String, title: String, profile: String?, deviceId: String? = null) =
        mutateFenced(sessionId, profile, deviceId) { requestId, revision ->
            rest.patchSession(sessionId, title = title, profile = profile, deviceId = deviceId,
                requestId = requestId, expectedRevision = revision)
        }
    suspend fun archive(
        sessionId: String,
        archived: Boolean,
        profile: String?,
        deviceId: String? = null,
    ) {
        val context = accountSessions?.routingContext()
        val archiveOwner = routeKey(context)
        val priorPin = if (archived) cachedSession(sessionId, profile, deviceId)?.takeIf { it.pinned == true } else null
        val canonicalProfile = profile?.takeIf { it.isNotBlank() } ?: "default"
        val key = "${routeKey(context)}:$canonicalProfile:$sessionId"
        if (!archiveInFlight.add(key)) throw SessionArchiveFailure(AppError(
            AppErrorCode.SESSION_ARCHIVE_REFUSED, false, "archive already in progress", "session_archive"))
        fun requireRoute() {
            if (archiveOwner != routeKey(accountSessions?.routingContext()) ||
                (deviceId != null && context?.deviceId != deviceId)) {
                throw kotlinx.coroutines.CancellationException("Archive device route changed")
            }
        }
        try {
            requireRoute()
            val client = archiveClient ?: throw SessionArchiveFailure(AppError(
                AppErrorCode.ARCHIVE_INCOMPATIBLE, false, stage = "archive_backend"))
            val backend = client.archiveBackend()
            requireRoute()
            archiveWithBackend(backend.mode, sessionId, archived,
                rpc = {
                    requireRoute()
                    client.callArchive(backend, kotlinx.serialization.json.buildJsonObject {
                        put("session_id", kotlinx.serialization.json.JsonPrimitive(sessionId))
                        put("archived", kotlinx.serialization.json.JsonPrimitive(archived))
                        if (!profile.isNullOrBlank()) put("profile", kotlinx.serialization.json.JsonPrimitive(profile))
                    }).jsonObject
                },
                rest = {
                    requireRoute()
                    // Preserve the fence, but never replay an archive intent on conflict.
                    // The shared rename/delete retry can re-read another profile after a route change.
                    val revision = cachedSession(sessionId, profile, deviceId)?.runtimeRevision ?: 0
                    rest.patchSession(sessionId, archived = archived, profile = profile, deviceId = deviceId,
                        requestId = java.util.UUID.randomUUID().toString(), expectedRevision = revision)
                },
                read = {
                    requireRoute()
                    // Fresh uncached pages AFTER the ambiguous write, pinned to its original Mac.
                    loadSessionPages(context, emptySet(), archivedOnly = archived)
                        .firstOrNull { it.id == sessionId && (it.profile?.takeIf { it.isNotBlank() } ?: "default") == canonicalProfile }?.archived
                },
            )
            requireRoute()
            if (priorPin != null && context != null && priorPin.deviceId == context.deviceId && profile != null) {
                val root = priorPin.lineageRootId ?: sessionId
                try {
                    // RPC archive preserves the pin. Check after taking the write fence so a
                    // subsequent restore cannot silently lose its pin.
                    rest.writePin(root, profile, context.deviceId, false, stillNeeded = {
                        requireRoute()
                        val row = loadSessionPages(context, emptySet(), archivedOnly = true).firstOrNull {
                            it.archived && it.profile == profile && (it.lineageRootId ?: it.id) == root
                        }
                        checkNotNull(row?.pinned)
                    }, current = { requireRoute(); true })
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    throw SessionArchiveFailure(AppError(AppErrorCode.SESSION_PIN_UNCONFIRMED, false, stage = "archive_pin"))
                } finally {
                    pinEpoch.incrementAndGet()
                }
            }
        } finally { archiveInFlight.remove(key) }
    }
    suspend fun delete(sessionId: String, profile: String?, deviceId: String? = null, rowRevision: Int? = null) {
        mutateFenced(sessionId, profile, deviceId, rowRevision) { requestId, revision ->
            rest.deleteSession(sessionId, profile, deviceId, requestId = requestId, expectedRevision = revision)
        }
        val account = accountSessions?.session?.value ?: return
        conversationDevices?.remove(account.accountId, profile, sessionId)
    }

    private suspend fun mutateFenced(
        sessionId: String,
        profile: String?,
        deviceId: String?,
        rowRevision: Int? = null,
        write: suspend (requestId: String, expectedRevision: Int) -> Unit,
    ) {
        val context = accountSessions?.routingContext()
        val targetContext = context?.let { if (deviceId != null) it.copy(deviceId = deviceId) else it }
        val key = "${routeKey(targetContext)}:${profile?.takeIf { it.isNotBlank() } ?: "default"}:$sessionId"
        if (!archiveInFlight.add(key)) throw SessionArchiveFailure(AppError(
            AppErrorCode.SESSION_MUTATION_REFUSED, false, stage = "session_mutation"))
        fun current() {
            if (routeKey(context) != routeKey(accountSessions?.routingContext())) throw kotlinx.coroutines.CancellationException("Session mutation route changed")
        }
        try {
            current()
            val initial = rowRevision ?: cachedSession(sessionId, profile, deviceId)?.runtimeRevision ?: 0
            write(java.util.UUID.randomUUID().toString(), initial)
            current()
        } finally { archiveInFlight.remove(key) }
    }

    // ── Filesystem, for the project folder picker ───────────────────────────────────────────
    // Thin passthroughs: the picker needs the Mac's directory tree, and this repository already
    // owns the REST client. Upstream reports a bad path in the body, not as an HTTP failure.

    suspend fun browseFolder(path: String): com.hermes.client.data.network.FsListDto = rest.fsList(path)

    suspend fun defaultBrowseFolder(): String? = rest.fsDefaultCwd()

    suspend fun gitRootOf(path: String): String? = rest.fsGitRoot(path)
}
