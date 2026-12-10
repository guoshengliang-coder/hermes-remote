package com.hermes.client.notifications

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.hermes.client.data.diagnostics.DebugLog
import com.hermes.client.data.network.HermesGatewayClient
import com.hermes.client.data.auth.CredentialStore
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.repository.LifecycleEventRepository
import com.hermes.client.data.repository.NotificationSettings
import com.hermes.client.data.repository.NotificationMonitoringStrategyStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private data class MonitoringDecision(
    val mode: LifecycleMonitoringMode,
    val prefs: NotificationPrefs,
    val appInForeground: Boolean,
    val foregroundEpoch: Long,
)

/**
 * Battery-aware process coordinator.
 *
 * Foreground: responsive two-second Relay inbox sync. Background with a phone-started run: the
 * existing foreground service remains alive. Background idle: no socket or app timer; Android's
 * persisted JobScheduler wakeup is the periodic path.
 *
 * FCM (HG-94, `push/`) sits beside this policy rather than inside it: on a phone with Google Play
 * services and a push-enabled Relay, a data-only wake hint triggers the same inbox sync sooner.
 * It changes none of the modes below, and the 15-minute job stays scheduled as the fallback for
 * phones without Google Play services, builds without Firebase values, and lost pushes.
 */
@Singleton
class LifecycleMonitoringCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: NotificationSettings,
    private val runtimes: SessionRuntimeStore,
    private val events: LifecycleEventRepository,
    private val dispatcher: LifecycleNotificationDispatcher,
    private val strategyStore: NotificationMonitoringStrategyStore,
    private val gatewayClient: HermesGatewayClient,
    private val credentials: CredentialStore,
    private val appScope: CoroutineScope,
    private val accountSessions: AccountSessionManager? = null,
) {
    private val started = AtomicBoolean(false)
    private val foreground = MutableStateFlow(false)
    private val foregroundEpoch = MutableStateFlow(0L)
    private val ownershipLock = Any()
    private var decisionGeneration = 0L
    @Volatile internal var lifecycleSeam: ((String) -> Unit)? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            // "Hot start" is the axis every socket question turns on — Doze, a refused foreground
            // service, the background grace timer — and it used to leave no trace at all, so the
            // word had no corresponding line and had to be inferred from a CONNECTION_RECOVERY
            // ladder appearing.
            when (event) {
                Lifecycle.Event.ON_START -> {
                    DebugLog.log("lifecycle", "app foregrounded")
                    synchronized(ownershipLock) {
                        foreground.value = true
                        if (GatewayConnectionService.budgetApplies) {
                            GatewayConnectionService.backgroundBudget.enterForeground()
                            // Even when StateFlow conflates a quick foreground visit, restart an
                            // active background service under the new budget when the app leaves.
                            GatewayConnectionService.stop(context)
                            foregroundEpoch.value++
                        }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    DebugLog.log("lifecycle", "app backgrounded")
                    synchronized(ownershipLock) { foreground.value = false }
                }
                else -> Unit
            }
        })
        appScope.launch {
            combine(
                settings.prefs,
                foreground.combine(foregroundEpoch) { visible, epoch -> visible to epoch },
                // Keep-alive covers runs this phone is responsible for: ones it started, and
                // ones whose chat it currently has open (a composed chat stays "visible" across an
                // app switch). A purely remote run nobody is watching here is left to the inbox.
                runtimes.runtimes.combine(runtimes.visibleSessions) { map, visible ->
                    map.values.any { (it.startedLocally || it.key in visible) && it.hasActiveWork }
                }.distinctUntilChanged(),
                strategyStore.strategy,
                GatewayConnectionService.backgroundBudget.exhausted,
            ) { prefs, foregroundState, trackedActiveRun, strategy, budgetExhausted ->
                val (appInForeground, epoch) = foregroundState
                val mode = lifecycleMonitoringMode(prefs.enabled, appInForeground, trackedActiveRun, strategy)
                MonitoringDecision(
                    if (mode == LifecycleMonitoringMode.ACTIVE_BACKGROUND && budgetExhausted) {
                        LifecycleMonitoringMode.IDLE_BACKGROUND
                    } else mode,
                    prefs,
                    appInForeground,
                    epoch,
                )
            }.distinctUntilChanged().collectLatest { decision ->
                // Publish ownership before applying it. A previous grace timer can be past its
                // final suspension point; its close must not overtake a newer connect().
                val generation = synchronized(ownershipLock) { ++decisionGeneration }
                // One failed step must never take the monitoring loop down with it. Android can
                // refuse a background foreground-service start (Android 12+), the JobScheduler and
                // the encrypted credential store can both throw, and this collector is the only
                // thing that restores the socket when the app comes back — a crash here would
                // silently disable background connectivity for the rest of the process.
                try {
                    // A normal FOREGROUND → IDLE_BACKGROUND move closes the socket 45s later and
                    // used to print nothing, leaving `socket closed: client closing` as the only
                    // evidence and no cause anywhere near it.
                    DebugLog.log("lifecycle", "monitoring mode ${decision.mode}")
                    apply(decision, generation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DebugLog.log("lifecycle", "monitoring step ${decision.mode} failed: ${error.message}")
                }
            }
        }
    }

    private fun closeIfCurrent(generation: Long, reason: String) {
        synchronized(ownershipLock) {
            // If the close wins the lock, the next foreground/active decision will reconnect.
            // If a newer decision wins, this stale close cannot undo that decision's connection.
            if (generation != decisionGeneration || foreground.value) return
            gatewayClient.close(reason)
        }
    }

    private suspend fun apply(decision: MonitoringDecision, generation: Long) {
        when (decision.mode) {
            LifecycleMonitoringMode.DISABLED -> {
                GatewayConnectionService.stop(context)
                LifecycleEventJobScheduler.cancel(context)
                // Notifications being disabled must not make a brief app switch feel like
                // a broken connection. collectLatest cancels this grace period immediately
                // if the app returns to the foreground.
                delay(BACKGROUND_SOCKET_GRACE_MS)
                if (foreground.value) return
                closeIfCurrent(generation, "notifications disabled")
            }
            LifecycleMonitoringMode.FOREGROUND -> {
                // IDLE_BACKGROUND deliberately closes the socket for battery life. A
                // retained Activity/ViewModel is not recreated when the user comes back,
                // so foreground ownership must explicitly restore the singleton client.
                // connect() is idempotent and will not duplicate an already-live socket.
                if (accountSessions?.hasLoadedConnection() == true) {
                    gatewayClient.connect()
                }
                GatewayConnectionService.stop(context)
                LifecycleEventJobScheduler.cancel(context)
                pollUntilModeChanges(decision.prefs, FOREGROUND_POLL_MS, appInForeground = true)
            }
            LifecycleMonitoringMode.ACTIVE_BACKGROUND -> {
                LifecycleEventJobScheduler.cancel(context)
                // The previous idle grace may have passed its last ownership check just as this
                // run became active. start() on an already-running service does not call onCreate,
                // so explicitly restore the socket after that possible close.
                gatewayClient.connect()
                if (!GatewayConnectionService.start(context)) {
                    LifecycleEventJobScheduler.schedule(context)
                    // The system refused the foreground service (Android 12+ restricts background
                    // starts). The run is still worth following, so the socket stays — but without
                    // a service this is an ordinary background process that the system can freeze
                    // or kill at any time, so hold it on a lease instead of indefinitely.
                    // collectLatest cancels this the moment the app returns or the run ends.
                    DebugLog.log("lifecycle", "no foreground service; holding the socket on a lease")
                    delay(UNPROTECTED_ACTIVE_GRACE_MS)
                    if (foreground.value) return
                    DebugLog.log("lifecycle", "unprotected keep-alive lease expired; closing")
                    closeIfCurrent(generation, "keep-alive lease expired")
                }
            }
            LifecycleMonitoringMode.IDLE_BACKGROUND -> {
                GatewayConnectionService.stop(context)
                LifecycleEventJobScheduler.schedule(context)
                // Keep a short lease for ordinary app switching. If foreground/active work
                // arrives during the delay, collectLatest cancels before close().
                delay(BACKGROUND_SOCKET_GRACE_MS)
                if (foreground.value) return
                lifecycleSeam?.invoke("idle:after-ownership-check")
                closeIfCurrent(generation, "app idle in the background")
            }
        }
    }

    private suspend fun pollUntilModeChanges(
        prefs: NotificationPrefs,
        intervalMs: Long,
        appInForeground: Boolean,
    ) {
        while (currentCoroutineContext().isActive) {
            val moreAvailable = runCatching {
                val result = events.sync { batch -> dispatcher.dispatch(batch) }
                result.moreAvailable
            }.onFailure { DebugLog.log("lifecycle", "event sync failed: ${it.message}") }
                .getOrDefault(false)
            if (!moreAvailable) delay(intervalMs)
        }
    }

    private companion object {
        const val FOREGROUND_POLL_MS = 2_000L
        const val BACKGROUND_SOCKET_GRACE_MS = 45_000L

        /**
         * How long to keep a backgrounded run's socket when the foreground service was refused.
         * Long enough to cover a real answer finishing, short enough that a process the system
         * never promised to keep does not hold a socket open for the rest of the day.
         */
        const val UNPROTECTED_ACTIVE_GRACE_MS = 5 * 60_000L
    }
}
