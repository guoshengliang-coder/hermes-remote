package com.hermes.client.data.repository

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountRoutingContext
import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.data.network.SendTransportOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive

private const val REFRESH_MS = 300_000L

/** Freshness controls network work only. A confirmed value survives failed refreshes. */
@Singleton
class DraftDefaultModelStore internal constructor(
    private val config: ConfigRepository,
    private val accounts: AccountSessionManager,
    private val chat: ChatRepository,
    private val scope: CoroutineScope,
    private val disk: DraftModelCache? = null,
    private val profiles: ProfileManager? = null,
    private val clock: () -> Long,
) {
    @Inject constructor(
        config: ConfigRepository, accounts: AccountSessionManager, chat: ChatRepository, scope: CoroutineScope,
        @ApplicationContext context: Context, profiles: ProfileManager,
    ) : this(config, accounts, chat, scope,
        DraftModelCache(File(context.noBackupFilesDir, "draft-models.json")), profiles,
        android.os.SystemClock::elapsedRealtime)

    private val lock = Any()
    private val saved = linkedMapOf<ModelKey, SavedModel>()
    private val hints = mutableMapOf<ModelKey, ModelChoice>()
    private val writtenAfter = mutableMapOf<ModelKey, Long>()
    private val refreshed = mutableMapOf<ModelKey, Long>()
    private val retryAfter = linkedMapOf<ModelKey, Long>()
    private val requests = mutableMapOf<ModelKey, Deferred<Result<String>>>()
    private val watching = mutableMapOf<ModelKey, Int>()
    private val changes = MutableStateFlow(0L)
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val transitions = linkedMapOf<Pair<ModelKey, String>, ModelChoice>()

    internal fun owner(device: String? = null): ModelOwner? {
        val route = accounts.routingContext() ?: return null
        val session = accounts.session.value
        if (session != null && (session.accountId != route.accountId || session.selectedDeviceId != route.deviceId)) return null
        // The + action inside an existing conversation follows its transport, possibly a second Mac.
        if (device != null && route.deviceId != device &&
            accounts.transportRoutingContext() != AccountRoutingContext(route.accountId, device)) return null
        return ModelOwner(session?.baseUrl, route.accountId, device ?: route.deviceId, session?.modelSyncGeneration)
    }

    internal fun start() {
        start(ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) })
    }

    internal fun start(foreground: Flow<Boolean>) {
        if (disk != null) scope.launch {
            val restored = disk.load()
            synchronized(lock) {
                restored.forEach { saved.putIfAbsent(it.key, it) }
                trim()
                changes.value++
            }
            for (signal in writes) disk.save(synchronized(lock) { saved.values.toList() })
        }
        if (profiles != null) scope.launch {
            profiles.catalog.collect { acceptRoster(it) }
        }
        scope.launch {
            // Do not initialize the encrypted account store from Application.onCreate.
            combine(chat.connectionState, foreground) { connection, visible ->
                visible && connection is ConnectionState.Connected
            }.distinctUntilChanged().collectLatest { ready ->
                if (ready && accounts.routingContext() != null) {
                    accounts.session.map { owner() }.distinctUntilChanged().collectLatest { selected ->
                        if (selected != null) refreshVisible(selected)
                    }
                }
            }
        }
    }

    private suspend fun refreshVisible(selected: ModelOwner) = kotlinx.coroutines.coroutineScope {
        while (owner() == selected) {
            val roles = synchronized(lock) {
                watching.keys.toSet() + ModelKey(selected, DEFAULT_NEW_CHAT_PROFILE)
            }
            for (key in roles) launch {
                try {
                    if (owner(key.owner.device) == key.owner) read(key.profile, force = true, device = key.owner.device)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The picker reports a failed foreground read only if nothing is available.
                }
            }
            delay(REFRESH_MS)
        }
    }

    internal fun acceptRoster(catalog: ProfileManager.Catalog) {
        val selected = owner() ?: return
        if (selected.account != catalog.route?.accountId || selected.device != catalog.route.deviceId ||
            selected.login != catalog.login) return
        synchronized(lock) {
            hints.clear()
            for (item in catalog.profiles) {
                val model = item.model?.takeIf { it.isNotBlank() } ?: continue
                val key = ModelKey(selected, if (item.isDefault) DEFAULT_NEW_CHAT_PROFILE else item.name)
                if (catalog.request <= writtenAfter.getOrDefault(key, -1L)) continue
                hints[key] = ModelChoice(model, item.provider)
                if (saved[key]?.choice?.model != model) refreshed.remove(key)
            }
            changes.value++
        }
    }

    private fun choice(key: ModelKey): ModelChoice? {
        val hint = hints[key]
        val known = saved[key]?.choice ?: return hint
        return if (known.provider == null && hint?.model == known.model) hint else known
    }

    internal fun peek(profile: String, device: String? = null): ModelChoice? {
        val key = ModelKey(owner(device) ?: return null, profile)
        return synchronized(lock) { choice(key) }
    }

    internal fun observe(profile: String, device: String? = null): Flow<ModelChoice> = flow {
        val key = ModelKey(owner(device) ?: return@flow, profile)
        synchronized(lock) { watching[key] = watching.getOrDefault(key, 0) + 1 }
        try {
            changes.collect {
                if (owner(key.owner.device) == key.owner) synchronized(lock) { choice(key) }?.let { emit(it) }
            }
        } finally {
            synchronized(lock) {
                val count = watching.getValue(key) - 1
                if (count == 0) watching.remove(key) else watching[key] = count
            }
        }
    }.distinctUntilChanged()

    /** A handoff is display-only, bounded and specific to the just-created session. */
    internal fun handoff(profile: String, id: String, device: String?, choice: ModelChoice) {
        val selected = owner(device)?.takeIf { it.device == device } ?: return
        synchronized(lock) {
            transitions[ModelKey(selected, profile) to id] = choice
            if (transitions.size > 8) transitions.remove(transitions.keys.first())
        }
    }

    internal fun transition(profile: String, id: String, device: String?, consume: Boolean): ModelChoice? {
        val selected = owner(device) ?: return null
        val key = ModelKey(selected, profile) to id
        return synchronized(lock) { if (consume) transitions.remove(key) else transitions[key] }
    }

    internal fun onDefaultSet(selected: ModelOwner, profile: String, choice: ModelChoice) {
        if (selected != owner() || profile.isBlank() || choice.model.isBlank()) return
        val key = ModelKey(selected, profile)
        synchronized(lock) {
            hints.remove(key)
            writtenAfter[key] = profiles?.latestRequest ?: 0L
            requests.remove(key) // A GET issued before this write may finish later.
            publish(key, choice)
        }
    }

    private fun trim() {
        while (saved.size > 32) {
            val oldest = saved.minBy { it.value.savedAt }.key
            writtenAfter.remove(oldest)
            saved.remove(oldest)
            refreshed.remove(oldest)
        }
    }

    private fun publish(key: ModelKey, choice: ModelChoice) {
        saved[key] = SavedModel(key, choice, System.currentTimeMillis())
        retryAfter.remove(key)
        refreshed[key] = clock()
        trim()
        changes.value++
        if (disk != null) writes.trySend(Unit)
    }

    /** The settings endpoint can address an implicit active role. Never guess which one changed. */
    internal fun refreshAfterImplicitWrite(selected: ModelOwner) {
        if (selected != owner()) return
        synchronized(lock) {
            requests.keys.removeAll { it.owner == selected }
            refreshed.keys.removeAll { it.owner == selected }
            hints.keys.removeAll { it.owner == selected }
        }
        scope.launch {
            if (owner() == selected) runCatching { read(DEFAULT_NEW_CHAT_PROFILE, force = true) }
        }
    }

    private suspend fun fetch(key: ModelKey, route: AccountRoutingContext): String {
        val transport = SendTransportOwner(route) { route.takeIf { owner(key.owner.device) == key.owner } }
        suspend fun attempt(): String = withTimeoutOrNull(7_000) {
            val value = config.getDraftConfig(key.profile, transport)["model"] as? JsonPrimitive
            value?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
                ?: error("Default model missing")
        } ?: throw IOException("Default model read timed out")
        return try {
            attempt()
        } catch (error: Exception) {
            if (error !is IOException &&
                !(error is HermesApiException && error.code in setOf(502, 503, 504))) throw error
            delay(250)
            check(owner(key.owner.device) == key.owner)
            attempt()
        }
    }

    // Caller holds lock. Use request identity to reject late replies, including same-model provider changes.
    private fun newRead(key: ModelKey, route: AccountRoutingContext): Deferred<Result<String>> {
        lateinit var task: Deferred<Result<String>>
        task = scope.async(start = CoroutineStart.LAZY) {
            val result = runCatching { fetch(key, route) }
            synchronized(lock) {
                if (owner(key.owner.device) != key.owner) return@async Result.failure(IOException("Model owner changed"))
                if (requests[key] !== task) {
                    // Never return the old display cache as a confirmed restore target.
                    return@async Result.failure(IOException("Model read superseded"))
                }
                result.onSuccess { model ->
                    val provider = hints[key]?.takeIf { it.model == model }?.provider
                        ?: saved[key]?.choice?.takeIf { it.model == model }?.provider
                    publish(key, ModelChoice(model, provider))
                }.onFailure {
                    retryAfter[key] = clock() + 15_000
                    if (retryAfter.size > 32) retryAfter.remove(retryAfter.keys.first())
                }
            }
        }
        requests[key] = task
        task.invokeOnCompletion {
            synchronized(lock) { if (requests[key] === task) requests.remove(key) }
        }
        return task
    }

    suspend fun read(profile: String, force: Boolean = false, device: String? = null): String {
        val captured = owner(device) ?: error("No model read owner")
        val route = AccountRoutingContext(captured.account, captured.device)
        val key = ModelKey(captured, profile)
        val request = synchronized(lock) {
            val cached = choice(key)
            if (!force) {
                val now = clock()
                if (cached != null && refreshed[key]?.let { now - it < REFRESH_MS } == true) return cached.model
                if (requests[key] == null && retryAfter.getOrDefault(key, 0L) > now) {
                    return cached?.model ?: throw IOException("Default model retry deferred")
                }
            }
            val pending = requests[key] ?: newRead(key, route)
            if (!force && cached != null) {
                pending.start()
                return cached.model
            }
            pending
        }
        val model = request.await().getOrThrow()
        check(owner(device) == captured)
        return model
    }
}
