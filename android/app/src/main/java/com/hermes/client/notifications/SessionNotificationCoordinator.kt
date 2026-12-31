package com.hermes.client.notifications

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.hermes.client.data.diagnostics.DebugLog
import com.hermes.client.data.progress.isTerminalVerdict
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.repository.NotificationSettings
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SessionReadStore
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.ui.localization.AppLanguageProvider
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns the notification shade for sessions: observes [SessionRuntimeStore] and keeps exactly one
 * card per session in sync with its phase. WebSocket events, Relay inbox events, and a future push
 * all reach the shade only through the store, so there is one id scheme and one dedup rule.
 *
 * [refresh] is synchronous and idempotent so headless entry points (the JobScheduler fallback)
 * can flush the shade before they finish, without waiting for the flow collector.
 */
@Singleton
class SessionNotificationCoordinator @Inject constructor(
    private val runtimes: SessionRuntimeStore,
    private val settings: NotificationSettings,
    private val notifier: HermesNotifier,
    private val languages: AppLanguageProvider,
    private val profiles: ProfileManager,
    private val sessions: SessionRepository,
    private val badge: LauncherBadge,
    private val readStore: SessionReadStore,
    private val appScope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)
    private val foreground = MutableStateFlow(false)
    private val actionStates = MutableStateFlow<Map<SessionRuntimeKey, NotificationActionState>>(emptyMap())
    private val dismissed = ConcurrentHashMap<SessionRuntimeKey, NotificationKind>()
    @Volatile private var prefs = NotificationPrefs()
    @Volatile private var prefsLoaded = false
    @Volatile private var persistedKnownSessions: Set<String>? = null
    @Volatile private var persistedKnownLoaded = false

    private val lock = Any()
    private val posted = HashMap<SessionRuntimeKey, NotificationSpec>()
    private val retainedResults = mutableSetOf<Int>()
    private var postedBadge: Int? = null
    private var postedSummary: NotificationSummary? = null

    val appInForeground: Boolean get() = foreground.value

    /** Must be called from the main thread (Application.onCreate). */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { runtimes.setAppInForeground(true); foreground.value = true }
                Lifecycle.Event.ON_STOP -> { runtimes.setAppInForeground(false); foreground.value = false }
                else -> Unit
            }
        })
        // Drop the cards a previous process left that are stale on sight — an ongoing "running"
        // card after a kill describes a run nobody is watching any more. The 「需要你处理」 cards
        // stay: they do not need updating, they need to be tappable, and the shade is the only
        // place an approval survives a swipe-away at all (HG-31, see retainSessionResults).
        runCatching { retainedResults.addAll(notifier.retainSessionResults()) }
        // Persist every list load so a later push-woken process, which never loads one, can still
        // count the badge (HG-103).
        appScope.launch {
            sessions.loadedSessionTokens.filterNotNull().collect { tokens ->
                runCatching { readStore.saveKnownSessions(tokens) }
                    .onFailure { DebugLog.log("badge", "saving known sessions failed: ${it.javaClass.simpleName}") }
            }
        }
        appScope.launch {
            merge(
                runtimes.runtimes,
                runtimes.visibleSessions,
                runtimes.notificationHints,
                // refresh() reads this to decide what to suppress, so it has to be a trigger too:
                // a key leaving the restored set usually coincides with a runtime change, but
                // markRead clears it without necessarily moving the phase.
                runtimes.restoredKeys,
                runtimes.restoreComplete,
                // The badge counts unread sessions, and markRead can clear one without moving any
                // phase — without this the icon would keep a count the session list has dropped.
                runtimes.unreadTokens,
                // A list landing is when the badge can first be counted in this process, and until
                // then the persisted set arriving from disk is — both have to recount it (HG-103).
                sessions.loadedSessionTokens,
                readStore.knownSessions.onEach { persistedKnownSessions = it; persistedKnownLoaded = true },
                foreground,
                settings.prefs.onEach { prefs = it; prefsLoaded = true },
                actionStates,
                profiles.list,
                languages.language,
            ).conflate().collect { refresh() }
        }
    }

    /**
     * Headless flush for entry points that may run before the prefs collector has delivered
     * (a JobScheduler cold start): load the preferences first, then project.
     */
    suspend fun refreshAfterPrefs() {
        if (!prefsLoaded) {
            prefs = settings.prefs.first()
            prefsLoaded = true
        }
        // The push path runs this right after waking the process; without the persisted set it
        // would skip the badge for exactly the notification it is posting (HG-103).
        if (!persistedKnownLoaded) {
            persistedKnownSessions = readStore.knownSessions.first()
            persistedKnownLoaded = true
        }
        refresh()
    }

    /**
     * Re-project every session and apply the difference to the shade. Safe from any thread: the
     * whole plan/apply cycle is serialized so a slower caller can never re-post a stale plan over a
     * newer one.
     */
    fun refresh() = synchronized(lock) {
        val restored = runtimes.restoreComplete.value
        val snapshot = runtimes.runtimes.value.toMutableMap()
        runtimes.notificationHints.value.forEach { (key, hint) ->
            hint.project(key, snapshot[key])?.let { snapshot[key] = it }
        }
        // A phase restored from disk is an honest thing to draw in a row, but not yet enough to
        // assert on the high-importance channel: this process has not verified the claim with any
        // live evidence. Planning around them also leaves the real card a previous process posted
        // untouched, since nothing is in `posted` yet to diff a Cancel out of (HG-31).
        val unconfirmed = runtimes.restoredKeys.value
        val plan = planNotifications(
            runtimes = snapshot.filterKeys { it !in unconfirmed }.values,
            visible = runtimes.visibleSessions.value,
            appInForeground = foreground.value,
            prefs = prefs,
            language = languages.current,
            showProfile = profiles.list.value.size > 1,
            titleOf = { key -> sessions.cachedSession(key.sessionId, key.profile, key.deviceId)?.title },
            actionStates = actionStates.value,
            dismissed = dismissed,
        )
        if (restored && prefsLoaded && retainedResults.isNotEmpty()) {
            val stillUnread = snapshot.values.filter { it.phase.isTerminalVerdict && it.key in unconfirmed }
                .mapNotNull { runtime ->
                    val input = runtime.toNotificationInput(null, false, NotificationActionState.NONE)
                    projectSessionNotification(input, prefs)?.id
                }.toSet()
            val replaced = plan.cards.values.map { it.id }.toSet()
            retainedResults.removeIf { id ->
                if (id !in stillUnread && id !in replaced) runCatching { notifier.cancel(id) }
                id !in stillUnread
            }
        }
        // A card the user looked at in the open chat must not return when they navigate away.
        plan.seen.forEach { (key, kind) -> dismissed[key] = kind }
        // A dismissal only covers the kind that was swiped; a new state is a new card.
        dismissed.entries.removeIf { (key, kind) ->
            val runtime = snapshot[key] ?: return@removeIf true
            val current = kindFor(runtime.toNotificationInput(null, false, NotificationActionState.NONE))
            current != kind && key !in plan.seen
        }
        // Action feedback lives only while the card still waits for the user.
        actionStates.update { states ->
            states.filterKeys { key -> plan.cards[key]?.kind?.needsUser == true }
        }
        // Counted from the plan rather than the shade: a card suppressed because the user is
        // looking at that very chat is not something the icon should still be asking about.
        // Null until a session list has ever loaded — see [badgeCount] and [knownSessionsForBadge].
        val badgeNumber = badgeCount(
            runtimes.unreadTokens.value,
            plan.cards,
            knownSessionsForBadge(sessions.cachedSessionTokens(), persistedKnownSessions),
            retained = snapshot.keys.filter { notificationIdFor(it) in retainedResults },
        )
        run {
            val ops = diffPlan(posted, postedSummary, plan).toMutableList()
            if (plan.summary != null && plan.summary == postedSummary && badgeNumber != postedBadge) {
                ops += NotificationOp.Summary(plan.summary)
            }
            val failed = mutableSetOf<SessionRuntimeKey>()
            ops.forEach { op ->
                runCatching {
                    when (op) {
                        is NotificationOp.Post -> if (!notifier.post(op.spec)) {
                            op.spec.sessionKey?.let { failed.add(it) }
                        }
                        is NotificationOp.Cancel -> notifier.cancel(op.id)
                        is NotificationOp.Summary -> op.summary?.let { notifier.postSummary(it, badgeNumber ?: 0) } ?: notifier.cancelSummary()
                    }
                }.onFailure {
                    if (op is NotificationOp.Post) op.spec.sessionKey?.let(failed::add)
                    DebugLog.log("notif", "apply ${op.javaClass.simpleName} failed: ${it.javaClass.simpleName}")
                }
            }
            posted.clear()
            posted.putAll(plan.cards.filterKeys { it !in failed })
            postedBadge = badgeNumber
            postedSummary = plan.summary
        }
        // Outside the ops loop: the OEM badge is not a notification and has to be corrected even
        // when the shade itself did not change — the last unread being read is exactly that case.
        badgeNumber?.let { badge.apply(it) }
    }

    /** The user swiped the session card away; do not repost it until its state changes. */
    fun markDismissed(key: SessionRuntimeKey, kind: NotificationKind) {
        dismissed[key] = kind
        synchronized(lock) { posted.remove(key) }
        refresh()
    }

    fun markActionPending(key: SessionRuntimeKey) = setActionState(key, NotificationActionState.PENDING)
    fun markActionFailed(key: SessionRuntimeKey) = setActionState(key, NotificationActionState.FAILED)
    fun clearActionState(key: SessionRuntimeKey) = setActionState(key, NotificationActionState.NONE)

    private fun setActionState(key: SessionRuntimeKey, state: NotificationActionState) {
        actionStates.update { states ->
            if (state == NotificationActionState.NONE) states - key else states + (key to state)
        }
        refresh()
    }
}
