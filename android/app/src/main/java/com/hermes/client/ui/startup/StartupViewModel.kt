package com.hermes.client.ui.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.client.data.auth.CredentialStore
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountTransportMode
import com.hermes.client.data.auth.isLoopbackGatewayBaseUrl
import com.hermes.client.data.auth.normalizeGatewayBaseUrl
import com.hermes.client.data.diagnostics.DebugLog
import com.hermes.client.data.diagnostics.StartupTiming
import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.ConnectionDiagnosis
import com.hermes.client.data.network.ConnectionDiagnostics
import com.hermes.client.data.network.ConnectivityChecker
import com.hermes.client.data.network.GatewayProbeResult
import com.hermes.client.data.network.HermesRestApi
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ModelRepository
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SessionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class StartupReason { COLD_START, INITIAL_SETUP, CONNECTION_RECOVERY }

enum class StartupFailure(val code: String) {
    DEVICE_OFFLINE("HR-CONN-001"),
    CONNECTION_FAILED("HR-CONN-002"),
    CONNECTOR_OFFLINE("HR-CONN-005"),
    ADDRESS_NOT_FOUND("HR-CONN-008"),
    CONNECTION_TIMEOUT("HR-CONN-009"),
    SERVICE_UNAVAILABLE("HR-CONN-010"),
    SECURE_CONNECTION_FAILED("HR-CONN-012"),
    CONNECTION_FLAPPING("HR-CONN-011"),
    INITIAL_DATA_FAILED("HR-RPC-001"),
    CONFIGURATION_FAILED("HR-CONFIG-001"),
    INVALID_URL("HR-CONFIG-003"),
    AUTHENTICATION_FAILED("HR-AUTH-001"),
    ACCOUNT_AUTHENTICATION_FAILED("HR-AUTH-003"),
    ACCOUNT_RATE_LIMITED("HR-AUTH-007"),
    ACCOUNT_UNAVAILABLE("HR-ACCOUNT-001"),
    ACCOUNT_SERVICE_UNAVAILABLE("HR-ACCOUNT-002"),
    ACCOUNT_DELETION_COMMITTED("HR-ACCOUNT-012"),
    ACCOUNT_DEVICE_UNAVAILABLE("HR-BIND-011"),
}

enum class StartupPhase(val progress: Float) {
    CONFIGURATION(0.12f),
    NETWORK(0.28f),
    AUTHENTICATION(0.52f),
    DIAGNOSTICS(0.6f),
    CONNECTION(0.74f),
    INITIAL_DATA(0.9f),
    READY(1f),
}

sealed interface StartupDestination {
    data object Sessions : StartupDestination
    data object Search : StartupDestination
    data object Models : StartupDestination
    data class Chat(val sessionId: String, val profile: String?, val deviceId: String? = null) : StartupDestination
    data object Static : StartupDestination
}

sealed interface StartupUiState {
    data object Hidden : StartupUiState

    data class Loading(
        val reason: StartupReason,
        val phase: StartupPhase,
        val retryAttempt: Int = 0,
    ) : StartupUiState

    data class Failed(
        val reason: StartupReason,
        val failure: StartupFailure,
    ) : StartupUiState

    /** The startup gate yields to the editable connection screen for non-retryable config faults. */
    data class RepairRequired(
        val reason: StartupReason,
        val failure: StartupFailure,
        val accountSetup: Boolean = false,
    ) : StartupUiState
}

/**
 * Coordinates the work required for the first usable screen: configuration, network,
 * authentication, the WebSocket `gateway.ready` handshake, active-profile metadata and the first
 * critical snapshot for the destination that will be revealed.
 */
@HiltViewModel
class StartupViewModel @Inject constructor(
    private val credentials: CredentialStore,
    private val connectivity: ConnectivityChecker,
    private val chat: ChatRepository,
    private val sessions: SessionRepository,
    private val profiles: ProfileManager,
    private val rest: HermesRestApi,
    private val models: ModelRepository,
    private val runtimes: SessionRuntimeStore,
    private val foregroundRecovery: ForegroundRecoveryCoordinator,
    private val diagnostics: ConnectionDiagnostics,
    private val accountSessions: AccountSessionManager? = null,
) : ViewModel() {
    private val _state = MutableStateFlow<StartupUiState>(StartupUiState.Hidden)
    val state: StateFlow<StartupUiState> = _state.asStateFlow()
    private val _repairCompletion = MutableStateFlow(0L)
    val repairCompletion: StateFlow<Long> = _repairCompletion.asStateFlow()

    private var attemptJob: Job? = null
    private var coldTiming: StartupTiming? = null

    internal fun recordColdFrame(stage: String, processElapsedMs: Long) {
        coldTiming?.mark(stage, "frame processElapsedMs=$processElapsedMs")
    }
    private var repairReason: StartupReason? = null
    private var activeDestination: StartupDestination = StartupDestination.Sessions
    @Volatile private var appForeground = false

    // One budget per user-initiated gate. A new login or selected Mac cannot inherit it.
    private class Recovery(val owner: Pair<String, String?>?) {
        var networkReady = false
        var eligible = false
        var consumed = false
        var statusConfirmed = false
        var blocked = false
        var priorFailure = StartupFailure.CONNECTION_FAILED
    }

    private fun owner() = accountSessions?.session?.value?.let { it.modelSyncGeneration to it.selectedDeviceId }
    private var recovery = Recovery(null)
    private var networkJob: Job? = null

    private fun watchNetwork() {
        if (!appForeground || recovery.owner == null || recovery.consumed ||
            _state.value !is StartupUiState.Loading && _state.value !is StartupUiState.Failed
        ) {
            networkJob?.cancel()
            networkJob = null
            return
        }
        val source = connectivity as? com.hermes.client.data.network.DefaultNetworkChanges ?: return
        if (networkJob?.isActive == true) return
        networkJob = viewModelScope.launch {
            source.changes().collectLatest { available ->
                val gate = recovery
                gate.networkReady = false
                if (!available || gate.consumed || gate.owner == null) return@collectLatest
                delay(600)
                if (gate !== recovery || !appForeground || !connectivity.isOnline()) return@collectLatest
                DebugLog.log("net", "default network changed net=${com.hermes.client.data.network.NetworkTransports.current()}")
                gate.networkReady = true
                val failed = _state.value as? StartupUiState.Failed ?: return@collectLatest
                if (gate.eligible) recheck(failed.reason, gate)
            }
        }
    }

    private fun recheck(reason: StartupReason, gate: Recovery) {
        if (!appForeground || gate !== recovery || gate.consumed || gate.blocked ||
            gate.owner == null || gate.owner != owner() || !hasAccountConnection()
        ) return
        gate.consumed = true
        startAttempt(reason, debounceMs = 0L, recheck = gate)
    }

    // A successful status check can outlive the wait for gateway.ready. Resume only
    // the readiness/data gates, never spend another probe or replace the new socket.
    private fun resumeConfirmedConnection(failed: StartupUiState.Failed) {
        if (appForeground && recovery.statusConfirmed && recovery.owner == owner() &&
            failed.failure == StartupFailure.CONNECTION_FAILED &&
            chat.connectionState.value is ConnectionState.Connected && hasAccountConnection()
        ) startAttempt(failed.reason, debounceMs = 0L, recheck = recovery)
    }

    init {
        // The gate covers the whole app, so when it appears — and how far it got before giving up
        // — is the first thing anyone diagnosing a "the app showed an error on startup" report
        // needs. Nothing else records it: the failure code alone cannot say which reason opened
        // the gate or which phase it died in.
        //
        // Collecting the StateFlow conflates phases that pass before this collector resumes, which
        // is the right trade rather than a gap: a phase worth seeing is one the attempt sat in, and
        // that one is never superseded in time to be dropped. The alternative — logging at every
        // assignment — would scatter the same statement across a dozen sites.
        viewModelScope.launch {
            _state.collect { current ->
                DebugLog.log("startup", describe(current))
                watchNetwork()
            }
        }
        // Automatic backoff may recover after the 15-second UI timeout. If that happens while the
        // failure actions are visible, dismiss the gate without requiring an unnecessary tap.
        viewModelScope.launch {
            chat.connectionState.collect { connection ->
                val failed = _state.value as? StartupUiState.Failed
                if (connection is ConnectionState.Connected && failed != null) {
                    if (failed.failure != StartupFailure.INITIAL_DATA_FAILED && !recovery.blocked &&
                        recovery.owner == owner() && hasAccountConnection()
                    ) {
                        when {
                            recovery.consumed -> resumeConfirmedConnection(failed)
                            recovery.eligible -> recheck(failed.reason, recovery)
                            else -> startAttempt(failed.reason, debounceMs = 0L)
                        }
                    }
                } else if (
                    appForeground &&
                    connection !is ConnectionState.Connected &&
                    _state.value is StartupUiState.Hidden &&
                    attemptJob?.isActive != true &&
                    hasConnectionConfiguration()
                ) {
                    startAttempt(StartupReason.CONNECTION_RECOVERY, HOT_START_DEBOUNCE_MS)
                }
            }
        }
    }

    private fun describe(state: StartupUiState): String = when (state) {
        StartupUiState.Hidden -> "hidden"
        is StartupUiState.Loading -> "${state.reason} · ${state.phase} retry=${state.retryAttempt}"
        is StartupUiState.Failed -> "${state.reason} · FAILED ${state.failure} (${state.failure.code})"
        is StartupUiState.RepairRequired ->
            "${state.reason} · REPAIR ${state.failure} (${state.failure.code})"
    }

    /** Called once from Activity.onCreate. Configuration changes are not process-cold starts. */
    fun onActivityCreated(processColdStart: Boolean) {
        if (!processColdStart) return
        if (requireAccountRepair(StartupReason.COLD_START)) return
        if (hasAccountConnection()) {
            startAttempt(StartupReason.COLD_START, debounceMs = 0L)
            return
        }

    }

    /** Re-evaluates connection readiness whenever the process returns to the foreground. */
    fun onForeground() {
        appForeground = true
        watchNetwork()
        if (attemptJob?.isActive == true) return
        if (_state.value is StartupUiState.RepairRequired) return
        if (requireAccountRepair(StartupReason.CONNECTION_RECOVERY)) return
        if (!hasAccountConnection()) { _state.value = StartupUiState.Hidden; return }
        val failed = _state.value as? StartupUiState.Failed
        if (failed != null) {
            when {
                recovery.blocked || failed.failure == StartupFailure.INITIAL_DATA_FAILED -> return
                recovery.consumed -> resumeConfirmedConnection(failed)
                recovery.eligible -> recheck(failed.reason, recovery)
                else -> startAttempt(failed.reason, debounceMs = 0L)
            }
            return
        }
        if (chat.connectionState.value is ConnectionState.Connected && connectivity.isOnline()) {
            _state.value = StartupUiState.Hidden
            return
        }
        startAttempt(StartupReason.CONNECTION_RECOVERY, debounceMs = HOT_START_DEBOUNCE_MS)
    }

    fun onBackground() {
        appForeground = false
        networkJob?.cancel()
        networkJob = null
        recovery.networkReady = false
        val loading = _state.value as? StartupUiState.Loading
        if (recovery.consumed && loading != null) {
            attemptJob?.cancel()
            attemptJob = null
            _state.value = StartupUiState.Failed(loading.reason, StartupFailure.CONNECTION_FAILED)
        }
        if (loading?.reason == StartupReason.CONNECTION_RECOVERY) {
            attemptJob?.cancel()
            attemptJob = null
            _state.value = StartupUiState.Hidden
        }
    }

    fun onActiveDestinationChanged(destination: StartupDestination) {
        activeDestination = destination
    }

    fun retry() {
        if (_state.value is StartupUiState.RepairRequired) return
        val failed = _state.value as? StartupUiState.Failed
        val reason = failed?.reason ?: StartupReason.CONNECTION_RECOVERY
        if (requireAccountRepair(reason)) return
        if (!hasAccountConnection()) { _state.value = StartupUiState.Hidden; return }
        startAttempt(
            reason = reason,
            debounceMs = 0L,
            forceReconnect = chat.connectionState.value !is ConnectionState.Connected,
        )
    }

    /** Opens the editable connection screen without treating the app as usable offline. */
    fun requestConfigurationRepair() {
        val current = _state.value
        val reason = when (current) {
            is StartupUiState.Loading -> current.reason
            is StartupUiState.Failed -> current.reason
            is StartupUiState.RepairRequired -> current.reason
            StartupUiState.Hidden -> StartupReason.CONNECTION_RECOVERY
        }
        val failure = (current as? StartupUiState.Failed)?.failure
            ?: StartupFailure.CONNECTION_FAILED
        attemptJob?.cancel()
        attemptJob = null
        repairReason = reason
        val accountSetup = true
        _state.value = StartupUiState.RepairRequired(reason, failure, accountSetup)
    }

    /** Called after the repair screen has persisted edited values. */
    fun onConfigurationSaved() {
        val reason = repairReason ?: StartupReason.CONNECTION_RECOVERY
        startAttempt(reason, debounceMs = 0L, forceReconnect = true)
    }

    /** First-time setup also completes WebSocket, profile and first-screen readiness before entry. */
    fun onInitialConfigurationSaved() {
        repairReason = StartupReason.INITIAL_SETUP
        startAttempt(StartupReason.INITIAL_SETUP, debounceMs = 0L, forceReconnect = true)
    }

    private fun startAttempt(
        reason: StartupReason,
        debounceMs: Long,
        forceReconnect: Boolean = false,
        recheck: Recovery? = null,
    ) {
        attemptJob?.cancel()
        val gate = recheck ?: Recovery(if (reason == StartupReason.CONNECTION_RECOVERY) null else owner())
        recovery = gate
        if (debounceMs == 0L) {
            _state.value = StartupUiState.Loading(reason, StartupPhase.CONFIGURATION)
        }
        attemptJob = viewModelScope.launch {
            com.hermes.client.data.network.ConnectionRecoveryTrace.start(
                if (reason == StartupReason.COLD_START) com.hermes.client.data.network.ConnectionRecoveryTrigger.COLD_START
                else com.hermes.client.data.network.ConnectionRecoveryTrigger.FOREGROUND,
            )
            if (debounceMs > 0) {
                delay(debounceMs)
                if (
                    chat.connectionState.value is ConnectionState.Connected &&
                    connectivity.isOnline()
                ) {
                    _state.value = StartupUiState.Hidden
                    return@launch
                }
                _state.value = StartupUiState.Loading(reason, StartupPhase.CONFIGURATION)
            }

            val attemptTiming = StartupTiming()
            if (reason == StartupReason.COLD_START) coldTiming = attemptTiming
            kotlinx.coroutines.withContext(attemptTiming) {
                val timing = attemptTiming
                timing.mark("attempt", reason.name)
                val minimumDisplay = if (
                    reason == StartupReason.COLD_START || reason == StartupReason.INITIAL_SETUP
                ) {
                    async { delay(MINIMUM_COLD_START_MS) }
                } else null

                val accountMode = hasAccountConnection()
                if (!accountMode) {
                    minimumDisplay?.cancel()
                    _state.value = StartupUiState.Hidden
                    return@withContext
                }

                _state.value = StartupUiState.Loading(reason, StartupPhase.NETWORK)
                // Read connectivity, but do not decide on it. The probe that follows is a better
                // answer to the same question and is one step away; short-circuiting here on a
                // single capability read put a full-screen "your device has no network" in front
                // of users whose traffic was flowing. It still chooses between the two codes
                // below, so "check your network" and "can't reach the Relay" stay distinct.
                val connectivitySaysOffline = !connectivity.isOnline()

                _state.value = StartupUiState.Loading(reason, StartupPhase.AUTHENTICATION)
                val causes = mutableListOf<String?>()
                suspend fun statusProbe(): GatewayProbeResult = probeAccountConnection().also {
                    when (it) {
                        is GatewayProbeResult.Unreachable -> causes += it.cause
                        is GatewayProbeResult.ServerFailure -> causes += "HTTP_${it.statusCode}"
                        else -> Unit
                    }
                }
                val preload: kotlinx.coroutines.Deferred<Result<() -> Unit>>? = if (
                    reason == StartupReason.COLD_START && gate.owner != null && recheck == null
                ) {
                    async {
                        try {
                            Result.success(sessions.prepareStartupList())
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                    }
                } else null
                try {
                    val resumeOnly = recheck?.statusConfirmed == true
                    var probe = if (resumeOnly) GatewayProbeResult.Reachable else statusProbe()
                    for (retryNumber in 1..(if (recheck == null) MAX_AUTO_RETRIES else 0)) {
                        if (!probe.isTransientConnectionFailure() || "CertificateRejected" in causes) break
                        _state.value = StartupUiState.Loading(
                            reason, StartupPhase.AUTHENTICATION, retryAttempt = retryNumber,
                        )
                        delay(RETRY_DELAY_MS * retryNumber)
                        probe = statusProbe()
                    }
                    if (gate.owner != null && (gate.owner != owner() || !hasAccountConnection()) &&
                        (recheck != null || probe == GatewayProbeResult.Reachable)
                    ) {
                        minimumDisplay?.cancel()
                        if (!requireAccountRepair(reason)) fail(reason, StartupFailure.CONNECTION_FAILED)
                        return@withContext
                    }
                    timing.mark("status", probe.javaClass.simpleName)
                    when (probe) {
                        GatewayProbeResult.Reachable -> gate.statusConfirmed = true
                        is GatewayProbeResult.Unauthorized -> {
                            minimumDisplay?.cancel()
                            requireConfigurationRepair(
                                reason,
                                if (accountMode) StartupFailure.ACCOUNT_AUTHENTICATION_FAILED
                                else StartupFailure.AUTHENTICATION_FAILED,
                            )
                            return@withContext
                        }
                        is GatewayProbeResult.AccountDeviceUnavailable -> {
                            minimumDisplay?.cancel()
                            requireConfigurationRepair(reason, StartupFailure.ACCOUNT_DEVICE_UNAVAILABLE)
                            return@withContext
                        }
                        is GatewayProbeResult.InvalidEndpoint -> {
                            minimumDisplay?.cancel()
                            // An account-mode request is already pinned to the signed-in account's
                            // Gateway URL. A 404 or another unexpected response therefore cannot be
                            // repaired by editing the retained legacy Relay/App-Token configuration.
                            // Keep both local stores intact and send the user to Account & Devices.
                            requireConfigurationRepair(
                                reason,
                                if (accountMode) {
                                    StartupFailure.ACCOUNT_SERVICE_UNAVAILABLE
                                } else {
                                    StartupFailure.INVALID_URL
                                },
                            )
                            return@withContext
                        }
                        is GatewayProbeResult.ServerFailure -> {
                            minimumDisplay?.cancel()
                            val genericFailure = probe.errorCode !in setOf(
                                "device_offline", "HR-CONN-005", "HR-AUTH-007", "HR-ACCOUNT-001", "HR-ACCOUNT-002",
                            )
                            val diagnosed = if (genericFailure && recheck == null) diagnoseConnection(
                                reason, causes,
                            ) else null
                            fail(
                                reason,
                                diagnosed ?: when (probe.errorCode) {
                                    "device_offline", "HR-CONN-005" -> StartupFailure.CONNECTOR_OFFLINE
                                    "HR-AUTH-007" -> StartupFailure.ACCOUNT_RATE_LIMITED
                                    "HR-ACCOUNT-001" -> StartupFailure.ACCOUNT_UNAVAILABLE
                                    "HR-ACCOUNT-002" -> StartupFailure.ACCOUNT_SERVICE_UNAVAILABLE
                                    else -> StartupFailure.CONNECTION_FAILED
                                },
                            )
                            return@withContext
                        }
                        is GatewayProbeResult.Unreachable -> {
                            minimumDisplay?.cancel()
                            val disconnected = chat.connectionState.value !is ConnectionState.Connected
                            gate.blocked = causes.any { it == "CertificateRejected" }
                            gate.eligible = gate.owner != null && !gate.blocked && causes.isNotEmpty() &&
                                causes.all { it in TRANSPORT_FAILURES }
                            val diagnosed = when {
                                recheck == null -> diagnoseConnection(reason, causes)
                                probe.cause == "SSLHandshakeException" &&
                                    gate.priorFailure == StartupFailure.SECURE_CONNECTION_FAILED -> gate.priorFailure
                                else -> StartupFailure.CONNECTION_FAILED
                            }
                            gate.priorFailure = diagnosed
                            if (gate !== recovery) return@withContext
                            val restored = disconnected && chat.connectionState.value is ConnectionState.Connected
                            if (gate.eligible && !gate.consumed && appForeground && gate.owner == owner() &&
                                hasAccountConnection() && (restored || gate.networkReady)
                            ) {
                                this@StartupViewModel.recheck(reason, gate)
                                return@withContext
                            }
                            fail(
                                reason,
                                if (connectivitySaysOffline && diagnosed in setOf(
                                        StartupFailure.CONNECTION_FAILED,
                                        StartupFailure.ADDRESS_NOT_FOUND,
                                        StartupFailure.CONNECTION_TIMEOUT,
                                    )) StartupFailure.DEVICE_OFFLINE
                                else diagnosed,
                            )
                            return@withContext
                        }
                    }
                    val current = chat.connectionState.value
                    val trigger = if (reason == StartupReason.COLD_START) com.hermes.client.data.network.ConnectionRecoveryTrigger.COLD_START
                        else com.hermes.client.data.network.ConnectionRecoveryTrigger.FOREGROUND
                    when {
                        resumeOnly -> Unit
                        forceReconnect -> chat.reconnect(trigger)
                        current is ConnectionState.Disconnected -> chat.connect(trigger)
                        current is ConnectionState.Reconnecting || current is ConnectionState.Error -> chat.reconnect(trigger)
                        else -> Unit
                    }
                    _state.value = StartupUiState.Loading(reason, StartupPhase.CONNECTION)

                    val connected = withTimeoutOrNull(CONNECTION_TIMEOUT_MS) {
                        chat.connectionState
                            .onEach { connection ->
                                _state.value = StartupUiState.Loading(
                                    reason,
                                    when (connection) {
                                        is ConnectionState.Connected -> StartupPhase.INITIAL_DATA
                                        else -> StartupPhase.CONNECTION
                                    },
                                )
                            }
                            .first { it is ConnectionState.Connected }
                    } != null

                    if (gate.owner != null && gate.owner != owner()) {
                        minimumDisplay?.cancel()
                        if (!requireAccountRepair(reason)) fail(reason, StartupFailure.CONNECTION_FAILED)
                        return@withContext
                    }
                    timing.mark("socket", if (connected) "ready" else "timeout")
                    if (connected) {
                        _state.value = StartupUiState.Loading(reason, StartupPhase.INITIAL_DATA)
                        val initialized = try {
                            withTimeoutOrNull(INITIAL_DATA_TIMEOUT_MS) {
                                profiles.refresh()
                                if (reason == StartupReason.COLD_START || reason == StartupReason.INITIAL_SETUP) {
                                    val prepared = preload?.await()?.getOrElse {
                                        timing.mark("list", "retry-after-readiness")
                                        null
                                    }
                                    if (gate.owner != null && gate.owner != owner()) false
                                    else {
                                        if (prepared != null) prepared() else sessions.listAllProfiles()
                                        true
                                    }
                                } else {
                                    recoverActiveDestination()
                                }
                            } == true
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            ensureActive()
                            if (gate.owner == null || gate.owner == owner() || gate !== recovery) throw cancelled
                            minimumDisplay?.cancel()
                            if (!requireAccountRepair(reason)) fail(reason, StartupFailure.CONNECTION_FAILED)
                            return@withContext
                        } catch (_: Exception) {
                            false
                        }
                        if (!initialized) {
                            minimumDisplay?.cancel()
                            fail(reason, StartupFailure.INITIAL_DATA_FAILED)
                            return@withContext
                        }
                        _state.value = StartupUiState.Loading(reason, StartupPhase.READY)
                        minimumDisplay?.await()
                        if (gate.owner != null && gate.owner != owner()) {
                            if (!requireAccountRepair(reason)) fail(reason, StartupFailure.CONNECTION_FAILED)
                            return@withContext
                        }
                        timing.mark("gate", "reveal")
                        _state.value = StartupUiState.Hidden
                        if (repairReason != null) {
                            repairReason = null
                            _repairCompletion.value += 1
                        }
                    } else {
                        minimumDisplay?.cancel()
                        fail(reason, StartupFailure.CONNECTION_FAILED)
                    }
                } finally {
                    preload?.cancel()
                }
            }
        }
    }

    private fun GatewayProbeResult.isTransientConnectionFailure(): Boolean =
        this is GatewayProbeResult.Unreachable ||
            (this is GatewayProbeResult.ServerFailure && errorCode == null)

    private suspend fun diagnoseConnection(reason: StartupReason, causes: List<String?>): StartupFailure {
        _state.value = StartupUiState.Loading(reason, StartupPhase.DIAGNOSTICS)
        val result = try {
            diagnostics.diagnose(causes)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ConnectionDiagnosis.UNKNOWN
        }
        return when (result) {
            ConnectionDiagnosis.UNKNOWN -> StartupFailure.CONNECTION_FAILED
            ConnectionDiagnosis.ADDRESS_NOT_FOUND -> StartupFailure.ADDRESS_NOT_FOUND
            ConnectionDiagnosis.CONNECTION_TIMEOUT -> StartupFailure.CONNECTION_TIMEOUT
            ConnectionDiagnosis.SERVICE_UNAVAILABLE -> StartupFailure.SERVICE_UNAVAILABLE
            ConnectionDiagnosis.SECURE_CONNECTION_FAILED -> StartupFailure.SECURE_CONNECTION_FAILED
            ConnectionDiagnosis.FLAPPING -> StartupFailure.CONNECTION_FLAPPING
        }
    }

    /**
     * Terminal failure, blocking only when there is nothing behind the gate to fall back to.
     *
     * On a cold start the overlay is the whole screen and a full-stop error is the only honest
     * thing to show. On a hot start the app is already rendered and the user was looking at it a
     * second ago, so covering it for a failure that heals itself trades a working screen for a
     * dead one. Those failures go back to the surfaces that own them — the health strip for
     * reachability, the chat banner for the socket, the screen's own refresh for data — all of
     * which report without taking the app away.
     *
     * Configuration and authentication faults do not come through here: they route to
     * [requireConfigurationRepair], and they still take over on a hot start because the app
     * genuinely cannot work until the user fixes them.
     */
    private fun fail(reason: StartupReason, failure: StartupFailure) {
        if (reason == StartupReason.CONNECTION_RECOVERY) {
            DebugLog.log("startup", "hot start ${failure.code} — leaving the app visible")
            _state.value = StartupUiState.Hidden
            return
        }
        _state.value = StartupUiState.Failed(reason, failure)
    }

    private fun hasAccountConnection(): Boolean =
        accountSessions?.transportMode() == AccountTransportMode.ACCOUNT

    private fun requireAccountRepair(reason: StartupReason): Boolean {
        val failure = when (accountSessions?.transportMode()) {
            AccountTransportMode.REAUTHENTICATION_REQUIRED -> StartupFailure.ACCOUNT_AUTHENTICATION_FAILED
            AccountTransportMode.DEVICE_SELECTION_REQUIRED -> StartupFailure.ACCOUNT_DEVICE_UNAVAILABLE
            AccountTransportMode.ACCOUNT_DELETION_COMMITTED -> StartupFailure.ACCOUNT_DELETION_COMMITTED
            else -> return false
        }
        requireConfigurationRepair(reason, failure)
        return true
    }

    private fun hasConnectionConfiguration(): Boolean = when (accountSessions?.transportMode()) {
        AccountTransportMode.ACCOUNT,
        AccountTransportMode.DEVICE_SELECTION_REQUIRED,
        AccountTransportMode.REAUTHENTICATION_REQUIRED,
        AccountTransportMode.ACCOUNT_DELETION_COMMITTED -> true
        AccountTransportMode.SIGNED_OUT,
        null -> false
    }

    private suspend fun probeAccountConnection(): GatewayProbeResult = try {
        rest.gatewayStatus()
        GatewayProbeResult.Reachable
    } catch (error: com.hermes.client.data.network.AccountApiException) {
        if (accountSessions?.requiresAccountReauthentication() == true) {
            GatewayProbeResult.Unauthorized(error.statusCode)
        } else {
            GatewayProbeResult.ServerFailure(error.statusCode, error.errorCode)
        }
    } catch (error: com.hermes.client.data.network.HermesApiException) {
        when (error.code) {
            401, 403 -> if (error.errorCode == "HR-ACCOUNT-001") {
                GatewayProbeResult.ServerFailure(error.code, error.errorCode)
            } else if (accountSessions?.requiresAccountReauthentication() == true) {
                GatewayProbeResult.Unauthorized(error.code)
            } else {
                GatewayProbeResult.Unreachable("Account access recovery unavailable")
            }
            404 -> if (error.errorCode == "HR-BIND-011") {
                GatewayProbeResult.AccountDeviceUnavailable(error.errorCode)
            } else {
                GatewayProbeResult.InvalidEndpoint(error.code)
            }
            in 500..599 -> GatewayProbeResult.ServerFailure(error.code, error.errorCode)
            else -> GatewayProbeResult.InvalidEndpoint(error.code)
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        val rejected = generateSequence<Throwable>(error) { it.cause }.take(8).any {
            it is java.security.cert.CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException ||
                it is java.security.cert.CertPathValidatorException
        }
        GatewayProbeResult.Unreachable(if (rejected) "CertificateRejected" else error.javaClass.simpleName)
    }

    private fun requireConfigurationRepair(reason: StartupReason, failure: StartupFailure) {
        repairReason = reason
        _state.value = StartupUiState.RepairRequired(reason, failure)
    }

    private suspend fun recoverActiveDestination(): Boolean =
        foregroundRecovery.recoverActive() ?: recoverActiveDestinationFallback()

    private suspend fun recoverActiveDestinationFallback(): Boolean = when (val destination = activeDestination) {
        // Both segments read the same cross-profile list; Bots filters by source client-side.
        StartupDestination.Sessions -> {
            sessions.listAllProfiles()
            true
        }
        StartupDestination.Search -> {
            sessions.listAllProfiles()
            sessions.archivedAllProfiles()
            true
        }
        StartupDestination.Models -> {
            models.providers(profiles.active.value)
            true
        }
        is StartupDestination.Chat -> runtimes.recoverVisibleSession(
            SessionRuntimeKey(
                destination.profile ?: profiles.active.value,
                destination.sessionId,
                destination.deviceId,
            ),
        )
        StartupDestination.Static -> true
    }

    internal companion object {
        // A dropped socket is normally self-healing: HermesGatewayClient reconnects on its own
        // 500ms→10s backoff. Waiting out that first window before running a recovery pass means a
        // routine blip costs nothing at all — no /api/status probe, no destination recovery, no
        // full transcript re-fetch. At 200ms every one of the 55 reconnects observed in a single
        // day (2026-09-03) paid for a complete recovery.
        const val HOT_START_DEBOUNCE_MS = 3_000L
        const val MAX_AUTO_RETRIES = 2
        const val RETRY_DELAY_MS = 600L
        const val MINIMUM_COLD_START_MS = 450L
        private val TRANSPORT_FAILURES = setOf(
            "SSLHandshakeException", "SocketTimeoutException", "ConnectException", "UnknownHostException",
            "NoRouteToHostException", "SocketException", "InterruptedIOException", "IOException",
        )
        const val CONNECTION_TIMEOUT_MS = 15_000L
        const val INITIAL_DATA_TIMEOUT_MS = 15_000L
    }
}
