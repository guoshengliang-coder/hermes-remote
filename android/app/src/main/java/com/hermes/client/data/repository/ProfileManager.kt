package com.hermes.client.data.repository

import com.hermes.client.data.network.ProfileDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

internal const val DEFAULT_NEW_CHAT_PROFILE = "default"

/**
 * App-wide source of truth for the active profile and the profile list.
 *
 * A singleton so the navigation drawer (which switches profiles) and the Sessions screen
 * (which must reload when the tenant changes) share one state. [changed] is bumped on every
 * successful switch so observers can react without polling.
 */
@Singleton
class ProfileManager @Inject constructor(
    private val profiles: ProfileRepository,
    private val accounts: com.hermes.client.data.auth.AccountSessionManager? = null,
) {
    data class Catalog(
        val route: com.hermes.client.data.auth.AccountRoutingContext?,
        val profiles: List<ProfileDto>,
        val login: String? = null,
        val request: Long = 0,
    )
    private val _catalog = MutableStateFlow(Catalog(null, emptyList()))
    val catalog = _catalog.asStateFlow()
    private val switchMutex = Mutex()
    private val _list = MutableStateFlow<List<ProfileDto>>(emptyList())
    val list: StateFlow<List<ProfileDto>> = _list.asStateFlow()

    private val _active = MutableStateFlow<String?>(null)
    val active: StateFlow<String?> = _active.asStateFlow()

    private val _changed = MutableStateFlow(0)
    val changed: StateFlow<Int> = _changed.asStateFlow()

    private var completedOwner: Pair<com.hermes.client.data.auth.AccountRoutingContext, String?>? = null

    /** The shell can reuse the complete profile read already made by the startup gate. */
    suspend fun refreshIfMissing() {
        val reusable = switchMutex.withLock {
            val route = accounts?.routingContext()
            val login = accounts?.session?.value?.modelSyncGeneration
            route != null && completedOwner == (route to login) && _catalog.value.route == route
        }
        if (reusable) return
        refresh()
    }

    private val refreshSequence = java.util.concurrent.atomic.AtomicLong()

    internal val latestRequest: Long get() = refreshSequence.get()

    suspend fun refresh() = coroutineScope {
        val request = refreshSequence.incrementAndGet()
        val route = accounts?.routingContext()
        val login = accounts?.session?.value?.modelSyncGeneration
        fun isCurrent() = request == refreshSequence.get() && accounts?.routingContext() == route &&
            accounts?.session?.value?.modelSyncGeneration == login
        val switchRevision = switchMutex.withLock {
            if (!isCurrent()) return@coroutineScope
            completedOwner = null
            if (route != _catalog.value.route) {
                _catalog.value = Catalog(route, emptyList())
                _list.value = emptyList()
                _active.value = null
            }
            _changed.value
        }
        val catalogRequest = async { optionalProfileRead { profiles.list() } }
        val activeRequest = async { optionalProfileRead { profiles.active() } }
        val catalogRead = catalogRequest.await()
        catalogRead?.onSuccess { items ->
            switchMutex.withLock {
                if (isCurrent()) {
                    _catalog.value = Catalog(route, items, login, request)
                    _list.value = items
                }
            }
        }
        activeRequest.await()?.onSuccess { name ->
            switchMutex.withLock {
                if (isCurrent() && _changed.value == switchRevision) {
                    _active.value = name
                    if (route != null && catalogRead != null) completedOwner = route to login
                }
            }
        }
        Unit
    }

    private suspend fun <T> optionalProfileRead(read: suspend () -> T): Result<T>? = try {
        Result.success(read())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Switches the gateway's active profile and reports whether the target is ready to use. */
    suspend fun switchTo(name: String): Boolean = switchMutex.withLock {
        if (name == _active.value) return@withLock true
        try {
            profiles.setActive(name)
            _active.value = name
            _changed.value = _changed.value + 1
            true
        } catch (cancelled: CancellationException) {
            // A superseded chat-open request must actually stop here. Swallowing cancellation via
            // runCatching allowed an older tap to complete after a newer one and leave the gateway
            // on the wrong profile before navigation.
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
}
