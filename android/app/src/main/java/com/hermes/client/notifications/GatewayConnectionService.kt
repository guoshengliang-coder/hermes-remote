package com.hermes.client.notifications

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import com.hermes.client.data.diagnostics.DebugLog
import com.hermes.client.data.network.HermesGatewayClient
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that keeps the gateway WebSocket connected while a phone-started run is in
 * flight (or the Real-time strategy is selected) and polls the Relay inbox. It posts no session
 * cards itself: events fold into [com.hermes.client.data.progress.SessionRuntimeStore] and the
 * [SessionNotificationCoordinator] projects the shade from there, so cards outlive this service.
 */
@AndroidEntryPoint
class GatewayConnectionService : Service() {
    @Inject lateinit var client: HermesGatewayClient
    @Inject lateinit var notifier: HermesNotifier
    @Inject lateinit var profiles: com.hermes.client.data.repository.ProfileManager
    @Inject lateinit var lifecycleEvents: com.hermes.client.data.repository.LifecycleEventRepository
    @Inject lateinit var lifecycleDispatcher: LifecycleNotificationDispatcher
    @Inject lateinit var runtimes: com.hermes.client.data.progress.SessionRuntimeStore

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job)
    private var budgetPeriod: Long? = null

    private var deadline: GatewayDeadlineReceiver? = null

    override fun onCreate() {
        super.onCreate()
        notifier.ensureChannels()
        val period = if (budgetApplies) backgroundBudget.begin() else null
        budgetPeriod = period
        val notification = notifier.serviceNotification(activeCount())
        try {
            startForeground(HermesNotifier.SERVICE_NOTIFICATION_ID, notification)
        } catch (error: RuntimeException) {
            if (!budgetApplies || error !is ForegroundServiceStartNotAllowedException) throw error
            // The system can reject promotion here even after accepting the start request.
            gate.onStartFailed()
            stopForTimeout("foreground promotion refused")
            return
        }
        // A stop that arrived while the system was still waiting for the startForeground() above
        // was deferred by the gate (see ForegroundStartGate). Honour it now that the foreground
        // promise is kept; stopping any earlier would crash the process.
        if (gate.onForegroundEntered()) {
            DebugLog.log("service", "stop deferred past startForeground; stopping now")
            stopSelf()
            return
        }
        if (period != null) {
            // Main delay counts uptime, so it cannot enforce the elapsed deadline in deep sleep.
            backgroundBudget.remainingMillis(period)?.takeIf { it > 0 }?.let { remaining ->
                deadline = GatewayDeadlineReceiver(this) {
                    if (backgroundBudget.remainingMillis(period) == 0L) stopForTimeout("background alarm")
                }.also { it.schedule(remaining) }
            }
            scope.launch(Dispatchers.Main.immediate) {
                while (true) {
                    val remaining = backgroundBudget.remainingMillis(period) ?: return@launch
                    if (remaining == 0L) {
                        stopForTimeout("background limit")
                        return@launch
                    }
                    // Delay uses uptime on Main. Recheck elapsed time after a device sleep.
                    delay(minOf(remaining, BUDGET_RECHECK_MS))
                }
            }
            if (!job.isActive) return
        }
        client.connect()
        // START_STICKY means Android can recreate this service headlessly (no UI ever launched),
        // in which case ProfileManager's list is still empty — nothing but UI code ever calls
        // refresh(). Seed it here so a bare-restart run's cards still know whether to show the
        // identity name. Non-blocking and runCatching-wrapped: a gateway unreachable at boot must
        // not crash the service.
        if (profiles.active.value == null) {
            scope.launch { runCatching { profiles.refresh() } }
        }
        // Keep the ongoing service card honest about how many sessions it is watching.
        scope.launch(Dispatchers.Main.immediate) {
            runtimes.runtimes.map { map -> map.values.count { it.hasActiveWork } }
                .distinctUntilChanged()
                .collect { count ->
                    runCatching {
                        val notificationManager = NotificationManagerCompat.from(this@GatewayConnectionService)
                        if (notificationManager.areNotificationsEnabled()) {
                            notificationManager.notify(
                                HermesNotifier.SERVICE_NOTIFICATION_ID,
                                notifier.serviceNotification(count),
                            )
                        }
                    }
                }
        }
        scope.launch {
            while (currentCoroutineContext().isActive) {
                // The inbox folds cross-device run state into SessionRuntimeStore BEFORE any card is
                // considered: gating the fetch itself on the notification switch left a user who
                // turned notifications off with a session list that never learned another device
                // had started or finished a run (HG-142). The shade is projected inside the
                // dispatcher, and SessionNotificationProjector already yields nothing when the
                // switch is off — so a disabled user gets the state, not the cards.
                val moreAvailable = runCatching {
                    lifecycleEvents.sync { batch -> lifecycleDispatcher.dispatch(batch) }.moreAvailable
                }.getOrDefault(false)
                if (!moreAvailable) delay(LIFECYCLE_POLL_MS)
            }
        }
    }

    private fun activeCount(): Int = runtimes.runtimes.value.values.count { it.hasActiveWork }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!stoppingForTimeout) return START_STICKY
        stopSelf()
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int) = stopForTimeout("system timeout")

    override fun onTimeout(startId: Int, fgsType: Int) = stopForTimeout("system timeout")

    private var stoppingForTimeout = false

    private fun stopForTimeout(reason: String) {
        // Android's timeout can follow our local cutoff. Acknowledge every stop, clean up once.
        stopSelf()
        if (stoppingForTimeout) return
        stoppingForTimeout = true
        // Do not perform I/O or schedule fallback until Android has received both stop requests.
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: RuntimeException) {
            // Already requested a stop.
        }
        deadline?.cancel()
        scope.cancel()
        budgetPeriod?.let(backgroundBudget::exhaust)
        DebugLog.log("service", "gateway foreground service stopped: $reason")
    }

    override fun onDestroy() {
        // Session cards belong to the coordinator and must survive the service: a completed card
        // posted seconds before the service stops is exactly what the user comes back to.
        deadline?.cancel()
        scope.cancel()
        gate.onDestroyed()
        // LifecycleMonitoringCoordinator owns socket suspension. Do not close here: Service
        // destruction can be delivered after ON_START, and an old service closing the singleton
        // client would race and kill the newly restored foreground connection.
        super.onDestroy()
    }

    companion object {
        private const val BUDGET_RECHECK_MS = 30_000L
        internal val budgetApplies: Boolean get() = Build.VERSION.SDK_INT >= 35
        internal val backgroundBudget = GatewayBackgroundBudget(SystemClock::elapsedRealtime)

        private const val LIFECYCLE_POLL_MS = 3_000L

        // One gate per process: every start/stop for this service class goes through it so a
        // stop can never reach the system while a startForeground() promise is outstanding.
        private val gate = ForegroundStartGate()

        /**
         * Best-effort start. Android 12+ refuses a foreground-service start from the background
         * (ForegroundServiceStartNotAllowedException) and the process lifecycle's ON_STOP lands
         * ~700ms after the activity stops, so this call can legitimately be refused. Rethrowing
         * killed the caller's coroutine — and with it all background connection management for
         * the rest of the process — so the refusal is recorded and reported instead.
         *
         * @return true when the system accepted the start request.
         */
        fun start(context: Context): Boolean {
            if (budgetApplies && backgroundBudget.exhausted.value) return false
            val i = Intent(context, GatewayConnectionService::class.java)
            gate.onStartRequested()
            return try {
                androidx.core.content.ContextCompat.startForegroundService(context, i)
                true
            } catch (e: RuntimeException) {
                gate.onStartFailed()
                DebugLog.log("service", "foreground start refused: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
        }

        fun stop(context: Context) {
            if (gate.onStopRequested()) {
                context.stopService(Intent(context, GatewayConnectionService::class.java))
            } else {
                DebugLog.log("service", "stop deferred: startForeground still pending")
            }
        }
    }
}
