package com.hermes.client.ui.cron

import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.network.CronJobDto
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.ToolsRepository
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject

/** Shared only for the lifetime of this activity. All accesses are on the ViewModels' main thread. */
@ActivityRetainedScoped
class CronSnapshots @Inject constructor(
    private val tools: ToolsRepository,
    private val profiles: ProfileManager,
    private val accounts: AccountSessionManager? = null,
) {
    internal data class Owner(val account: String?, val login: String?, val mac: String?, val profile: String?)
    internal class Scope(val owner: Owner)
    internal class Snapshot(val scope: Scope, val jobs: List<CronJobDto>, val sampledAt: Long)

    private val latest = MutableStateFlow<Snapshot?>(null)
    internal val snapshots = latest.asStateFlow()
    private var active: Scope? = null
    private var sequence = 0L
    private var discardThrough = 0L

    // A background read may finish after a long suspension. Do not timestamp it as fresh
    // on resume, even if the replacement request fails.
    internal fun invalidatePendingReads() {
        discardThrough = sequence
    }

    // Use a new identity even on A -> B -> A, so a late A response cannot re-enter.
    internal fun scope(): Scope {
        val session = accounts?.session?.value
        val owner = Owner(session?.accountId, session?.modelSyncGeneration, session?.selectedDeviceId, profiles.active.value)
        active?.takeIf { it.owner == owner }?.let { return it }
        return Scope(owner).also {
            active = it
            latest.value = null
        }
    }

    internal val scopes get() = combine(profiles.active, accounts?.session ?: flowOf(null)) { _, _ ->
        scope()
    }.distinctUntilChanged()

    internal suspend fun refresh(scope: Scope, clock: () -> Long = System::currentTimeMillis) {
        if (scope !== this.scope()) return
        val request = ++sequence
        val jobs = tools.cronJobs(scope.owner.profile)
        currentCoroutineContext().ensureActive()
        if (scope !== this.scope() || request <= discardThrough) return
        discardThrough = request
        latest.value = Snapshot(scope, jobs, clock())
    }
}
