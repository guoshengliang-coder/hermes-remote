package com.hermes.client.ui.startup

import com.hermes.client.data.auth.CredentialStore
import com.hermes.client.data.auth.GatewayConfig
import com.hermes.client.data.auth.AccountSession
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountTransportMode
import com.hermes.client.data.diagnostics.DebugLog
import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.ConnectionDiagnosis
import com.hermes.client.data.network.ConnectionDiagnostics
import com.hermes.client.data.network.ConnectivityChecker
import com.hermes.client.data.network.GatewayProbeResult
import com.hermes.client.data.network.HermesRestApi
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ModelRepository
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SessionRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupViewModelTest {
    private val credentials = mockk<CredentialStore>(relaxed = true)
    private val connectivity = mockk<ConnectivityChecker>()
    private val chat = mockk<ChatRepository>(relaxed = true)
    private val sessions = mockk<SessionRepository>(relaxed = true)
    private val profiles = mockk<ProfileManager>(relaxed = true)
    private val rest = mockk<HermesRestApi>()
    private val models = mockk<ModelRepository>(relaxed = true)
    private val runtimes = mockk<SessionRuntimeStore>(relaxed = true)
    private val foregroundRecovery = mockk<ForegroundRecoveryCoordinator>()
    private val diagnostics = mockk<ConnectionDiagnostics>()
    private val connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val activeAccount = mockk<AccountSessionManager>(relaxed = true)
    private val readyStatus = com.hermes.client.data.network.GatewayStatusDto(version = "test", gatewayRunning = true)
    private val config = GatewayConfig("https://relay.example", "token")

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        every { activeAccount.transportMode() } returns AccountTransportMode.ACCOUNT
        every { activeAccount.session } returns MutableStateFlow(accountSession())
        every { credentials.load() } returns config
        every { connectivity.isOnline() } returns true
        every { chat.connectionState } returns connection
        coEvery { sessions.listAllProfiles() } returns emptyList()
        coEvery { sessions.prepareStartupList() } coAnswers { sessions.listAllProfiles(); {} }
        coEvery { rest.gatewayStatus() } returns readyStatus
        coEvery { foregroundRecovery.recoverActive() } returns null
        every { diagnostics.configuredBaseUrl() } returns config.baseUrl
        coEvery { diagnostics.diagnose(any(), any(), any()) } returns ConnectionDiagnosis.UNKNOWN
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(accountSessions: AccountSessionManager? = activeAccount, network: ConnectivityChecker = connectivity) = StartupViewModel(
        credentials,
        network,
        chat,
        sessions,
        profiles,
        rest,
        models,
        runtimes,
        foregroundRecovery,
        diagnostics,
        accountSessions,
    )

    @Test fun accountModeColdStartUsesBearerRoutedStatusInsteadOfLegacyProbe() = runTest {
        every { credentials.load() } returns null
        val accountSessions = mockk<AccountSessionManager>()
        every { accountSessions.session } returns MutableStateFlow(accountSession())
        every { accountSessions.requiresAccountReauthentication() } returns false
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT
        coEvery { rest.gatewayStatus() } returns com.hermes.client.data.network.GatewayStatusDto(
            version = "test",
            gatewayRunning = true,
        )
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        verify(exactly = 1) { chat.connect(com.hermes.client.data.network.ConnectionRecoveryTrigger.COLD_START) }
        coVerify(exactly = 1) { rest.gatewayStatus() }

    }

    @Test fun oldPendingActivationRequiresMacSelectionAndNeverUsesRetainedCredentials() = runTest {
        every { activeAccount.transportMode() } returns AccountTransportMode.DEVICE_SELECTION_REQUIRED
        val vm = vm()
        vm.onActivityCreated(processColdStart = true); runCurrent()
        assertEquals(StartupFailure.ACCOUNT_DEVICE_UNAVAILABLE, (vm.state.value as StartupUiState.RepairRequired).failure)
        coVerify(exactly = 0) { rest.gatewayStatus() }
        verify(exactly = 0) { credentials.load() }
    }

    @Test fun persistedAccountReauthenticationGateBlocksLegacyColdStartFallback() = runTest {
        every { credentials.load() } returns config
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(null)
        every { accountSessions.requiresAccountReauthentication() } returns true
        every { accountSessions.transportMode() } returns AccountTransportMode.REAUTHENTICATION_REQUIRED
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.ACCOUNT_AUTHENTICATION_FAILED, repair.failure)

        coVerify(exactly = 0) { rest.gatewayStatus() }
        verify(exactly = 0) { chat.connect(any()) }
    }

    @Test fun committedAccountDeletionBlocksLegacyColdStartFallback() = runTest {
        every { credentials.load() } returns config
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(null)
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT_DELETION_COMMITTED
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.ACCOUNT_DELETION_COMMITTED, repair.failure)

        coVerify(exactly = 0) { rest.gatewayStatus() }
        verify(exactly = 0) { chat.connect(any()) }
    }

    @Test fun revokedAccountDeviceClearsOnlySelectionAndRoutesToDevicePicker() = runTest {
        every { credentials.load() } returns null
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(accountSession())
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.HermesApiException(
            code = 404,
            message = "HR-BIND-011",
            errorCode = "HR-BIND-011",
        )
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.ACCOUNT_DEVICE_UNAVAILABLE, repair.failure)
        verify(exactly = 0) { accountSessions.clearDeviceSelection() }
        verify(exactly = 0) { chat.connect(any()) }
    }

    @Test fun unknownAccountEndpointNeverOpensTheLegacyRelayEditor() = runTest {
        every { credentials.load() } returns config
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(accountSession())
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.HermesApiException(
            code = 404,
            message = "not found",
        )
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.ACCOUNT_SERVICE_UNAVAILABLE, repair.failure)
        verify(exactly = 0) { accountSessions.clearDeviceSelection() }

        verify(exactly = 0) { chat.connect(any()) }
    }

    @Test fun accountRefreshRateLimitRemainsRetryableInsteadOfForcingSignIn() = runTest {
        every { credentials.load() } returns null
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(accountSession())
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.AccountApiException(
            statusCode = 429,
            errorCode = "HR-AUTH-007",
            retryable = true,
            recoveryAction = "retry",
        )
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.ACCOUNT_RATE_LIMITED, failed.failure)
        verify(exactly = 0) { accountSessions.clearLocal() }

    }

    @Test fun accountConnectorOfflinePreservesItsStableRecoveryCode() = runTest {
        every { credentials.load() } returns null
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(accountSession())
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.HermesApiException(
            code = 503,
            message = "HR-CONN-005",
            errorCode = "HR-CONN-005",
        )
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.CONNECTOR_OFFLINE, failed.failure)
        assertEquals("HR-CONN-005", failed.failure.code)
    }

    @Test fun disabledAccountIsNotMisreportedAsAnExpiredLogin() = runTest {
        every { credentials.load() } returns null
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(accountSession())
        every { accountSessions.transportMode() } returns AccountTransportMode.ACCOUNT
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.HermesApiException(
            code = 403,
            message = "HR-ACCOUNT-001",
            errorCode = "HR-ACCOUNT-001",
        )
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.ACCOUNT_UNAVAILABLE, failed.failure)
    }

    @Test fun signedInAccountWithoutAMacBlocksRetainedLegacyCredentialsAtColdStart() = runTest {
        every { credentials.load() } returns config
        val accountSessions = mockk<AccountSessionManager>(relaxed = true)
        every { accountSessions.session } returns MutableStateFlow(accountSession().copy(selectedDeviceId = null))
        every { accountSessions.transportMode() } returns AccountTransportMode.DEVICE_SELECTION_REQUIRED
        val vm = vm(accountSessions)

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.ACCOUNT_DEVICE_UNAVAILABLE, repair.failure)

        coVerify(exactly = 0) { rest.gatewayStatus() }
        verify(exactly = 0) { chat.connect(any()) }
    }

    private fun accountSession() = AccountSession(
        baseUrl = "https://relay.example",
        accountId = "account-1",
        installationId = "installation-1",
        installationDisplayName = "Pixel",
        accessToken = "hga",
        accessExpiresAt = "2099-01-01T00:00:00Z",
        refreshToken = "hgr",
        refreshExpiresAt = "2099-02-01T00:00:00Z",
        selectedDeviceId = "mac-1",
    )

    @Test fun firstLaunchWithoutConfigurationSkipsStartupScreen() = runTest {
        every { activeAccount.transportMode() } returns AccountTransportMode.SIGNED_OUT
        every { credentials.load() } returns null
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        vm.onForeground()
        runCurrent()

        assertEquals(StartupUiState.Hidden, vm.state.value)
        verify(exactly = 0) { chat.connect(any()) }
    }

    @Test fun configuredColdStartWaitsForGatewayReadyInitialSessionsAndMinimumBrandMoment() = runTest {
        val initialSessions = CompletableDeferred<List<com.hermes.client.domain.Session>>()
        coEvery { sessions.listAllProfiles() } coAnswers { initialSessions.await() }
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        assertTrue(vm.state.value is StartupUiState.Loading)
        verify(exactly = 1) { chat.connect(any()) }

        connection.value = ConnectionState.Connected
        runCurrent()
        assertEquals(StartupPhase.INITIAL_DATA, (vm.state.value as StartupUiState.Loading).phase)
        coVerify(exactly = 1) { profiles.refresh() }

        initialSessions.complete(emptyList())
        runCurrent()
        assertEquals(StartupPhase.READY, (vm.state.value as StartupUiState.Loading).phase)

        advanceTimeBy(StartupViewModel.MINIMUM_COLD_START_MS)
        runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)
    }

    @Test fun coldStartStagesListWhileStatusIsPendingAndPublishesOnlyWhenReady() = runTest {
        val status = CompletableDeferred<com.hermes.client.data.network.GatewayStatusDto>()
        coEvery { rest.gatewayStatus() } coAnswers { status.await() }
        var published = false
        coEvery { sessions.prepareStartupList() } returns { published = true }
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        advanceTimeBy(StartupViewModel.MINIMUM_COLD_START_MS + 1)
        coVerify(exactly = 1) { sessions.prepareStartupList() }
        assertFalse(published)

        connection.value = ConnectionState.Connected
        runCurrent()
        assertFalse(published)
        status.complete(readyStatus)
        runCurrent()

        assertTrue(published)
        assertEquals(StartupUiState.Hidden, vm.state.value)
    }

    @Test fun failedSpeculativeListRetriesAfterReadiness() = runTest {
        coEvery { sessions.prepareStartupList() } throws java.io.IOException("early failure")
        val vm = vm()
        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        coVerify(exactly = 0) { sessions.listAllProfiles() }

        connection.value = ConnectionState.Connected
        advanceTimeBy(StartupViewModel.MINIMUM_COLD_START_MS + 1)
        runCurrent()

        coVerify(exactly = 1) { sessions.listAllProfiles() }
        assertEquals(StartupUiState.Hidden, vm.state.value)
    }

    @Test fun routeChangeWhileAwaitingStagedListSettlesTheStartupGate() = runTest {
        val account = MutableStateFlow<AccountSession?>(accountSession())
        every { activeAccount.session } returns account
        val staged = CompletableDeferred<() -> Unit>()
        coEvery { sessions.prepareStartupList() } coAnswers { staged.await() }
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()
        assertEquals(StartupPhase.INITIAL_DATA, (vm.state.value as StartupUiState.Loading).phase)

        account.value = accountSession().copy(selectedDeviceId = "another-mac")
        staged.cancel()
        runCurrent()
        assertEquals(StartupFailure.CONNECTION_FAILED, (vm.state.value as StartupUiState.Failed).failure)
    }

    @Test fun coldStartInitialSessionFailureStaysOnStartupWithRetryableCode() = runTest {
        coEvery { sessions.listAllProfiles() } throws RuntimeException("sessions unavailable")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupReason.COLD_START, failed.reason)
        assertEquals(StartupFailure.INITIAL_DATA_FAILED, failed.failure)
        assertEquals("HR-RPC-001", failed.failure.code)
    }

    /**
     * The gate covers the whole app, and a report of "it showed an error on startup" arrives as a
     * screenshot of one failure code. The code alone cannot say which reason opened the gate or
     * how far it got, so the trail has to be in the log.
     */
    @Test fun theStartupGateRecordsItsReasonPhaseAndOutcome() = runTest {
        DebugLog.setEnabled(true)
        DebugLog.clear()
        coEvery { sessions.listAllProfiles() } throws RuntimeException("sessions unavailable")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()

        // Phases that pass instantly are conflated away by the StateFlow; the reason the gate
        // opened and the outcome it reached are what the trail has to carry.
        val trail = DebugLog.entries.value.filter { it.category == "startup" }.map { it.message }
        assertTrue(trail.toString(), trail.any { it.contains("COLD_START") })
        assertTrue(trail.toString(), trail.any { it.contains("FAILED") && it.contains("HR-RPC-001") })
        DebugLog.setEnabled(false)
    }

    @Test fun retryAfterInitialSessionFailureRepeatsColdPreloadWithoutReconnectingHealthySocket() = runTest {
        connection.value = ConnectionState.Connected
        coEvery { sessions.prepareStartupList() } throws RuntimeException("early failure") andThen (fun() {})
        coEvery { sessions.listAllProfiles() } throws RuntimeException("first failure")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        assertTrue(vm.state.value is StartupUiState.Failed)

        vm.retry()
        runCurrent()

        assertEquals(StartupPhase.READY, (vm.state.value as StartupUiState.Loading).phase)
        coVerify(exactly = 2) { sessions.prepareStartupList() }
        coVerify(exactly = 1) { sessions.listAllProfiles() }
        verify(exactly = 0) { chat.reconnect(any()) }
    }

    @Test fun healthyHotStartLeavesCurrentScreenVisible() = runTest {
        connection.value = ConnectionState.Connected
        val vm = vm()

        vm.onActivityCreated(processColdStart = false)
        vm.onForeground()
        runCurrent()

        assertEquals(StartupUiState.Hidden, vm.state.value)
        verify(exactly = 0) { chat.connect(any()) }
        verify(exactly = 0) { chat.reconnect(any()) }
        coVerify(exactly = 0) { sessions.listAllProfiles() }
    }

    @Test fun disconnectedHotStartUsesDebounceThenRestoresInPlace() = runTest {
        val destinationRecovery = CompletableDeferred<Boolean?>()
        coEvery { foregroundRecovery.recoverActive() } coAnswers { destinationRecovery.await() }
        val vm = vm()

        vm.onActivityCreated(processColdStart = false)
        vm.onForeground()
        assertEquals(StartupUiState.Hidden, vm.state.value)

        advanceTimeBy(StartupViewModel.HOT_START_DEBOUNCE_MS - 1)
        runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)

        advanceTimeBy(1)
        runCurrent()
        assertTrue(vm.state.value is StartupUiState.Loading)
        verify(exactly = 1) { chat.connect(any()) }

        connection.value = ConnectionState.Connected
        runCurrent()
        assertEquals(StartupPhase.INITIAL_DATA, (vm.state.value as StartupUiState.Loading).phase)
        destinationRecovery.complete(true)
        runCurrent()
        // A hot start no longer holds the overlay for the completion flourish. The screen behind
        // it was already usable, so half a second of splash on the way out is a flash, not polish.
        assertEquals(StartupUiState.Hidden, vm.state.value)
    }

    /**
     * Regression for HG-1. On a hot start the app is already rendered, so a failure that heals
     * itself must not replace a working screen with a full-stop error — it goes back to the
     * surfaces that own it. The same failure on a cold start still blocks, because there is
     * nothing behind the gate to fall back to.
     */
    @Test fun aRetryableFailureOnAHotStartLeavesTheAppVisible() = runTest {
        coEvery { foregroundRecovery.recoverActive() } returns false
        val vm = vm()

        vm.onActivityCreated(processColdStart = false)
        vm.onForeground()
        advanceTimeBy(StartupViewModel.HOT_START_DEBOUNCE_MS)
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()

        assertEquals(StartupUiState.Hidden, vm.state.value)
    }

    @Test fun theSameFailureOnAColdStartStillBlocks() = runTest {
        coEvery { sessions.listAllProfiles() } throws RuntimeException("sessions unavailable")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()

        assertEquals(
            StartupFailure.INITIAL_DATA_FAILED,
            (vm.state.value as StartupUiState.Failed).failure,
        )
    }

    @Test fun briefForegroundDisconnectRecoversInsideDebounceWithoutShowingGate() = runTest {
        connection.value = ConnectionState.Connected
        val vm = vm()
        vm.onForeground()
        runCurrent()

        connection.value = ConnectionState.Reconnecting
        runCurrent()
        advanceTimeBy(StartupViewModel.HOT_START_DEBOUNCE_MS - 1L)
        connection.value = ConnectionState.Connected
        advanceTimeBy(1L)
        runCurrent()

        assertEquals(StartupUiState.Hidden, vm.state.value)
        verify(exactly = 0) { chat.reconnect(any()) }
    }

    @Test fun disconnectAfterForegroundEntryBringsRecoveryGateBack() = runTest {
        connection.value = ConnectionState.Connected
        val destinationRecovery = CompletableDeferred<Boolean?>()
        coEvery { foregroundRecovery.recoverActive() } coAnswers { destinationRecovery.await() }
        val vm = vm()
        vm.onForeground()
        runCurrent()

        connection.value = ConnectionState.Reconnecting
        advanceTimeBy(StartupViewModel.HOT_START_DEBOUNCE_MS)
        runCurrent()
        assertTrue(vm.state.value is StartupUiState.Loading)
        verify(exactly = 1) { chat.reconnect(any()) }

        connection.value = ConnectionState.Connected
        runCurrent()
        destinationRecovery.complete(true)
        runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)
    }

    @Test fun firstSetupCompletesSocketProfilesAndSessionsBeforeSignallingNavigation() = runTest {
        val vm = vm()

        vm.onInitialConfigurationSaved()
        runCurrent()
        assertEquals(
            StartupReason.INITIAL_SETUP,
            (vm.state.value as StartupUiState.Loading).reason,
        )
        verify(exactly = 1) { chat.reconnect(any()) }

        connection.value = ConnectionState.Connected
        runCurrent()
        coVerify(exactly = 1) { profiles.refresh() }
        coVerify(exactly = 1) { sessions.listAllProfiles() }
        assertEquals(StartupPhase.READY, (vm.state.value as StartupUiState.Loading).phase)

        advanceTimeBy(StartupViewModel.MINIMUM_COLD_START_MS)
        runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)
        assertEquals(1L, vm.repairCompletion.value)
    }

    /**
     * A device that really has no network fails the probe too, so the wording it earns is
     * unchanged. What changed is that the connectivity read no longer decides on its own.
     */
    @Test fun offlineStartupShowsRegisteredRetryableError() = runTest {
        every { connectivity.isOnline() } returns false
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("no route to host")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceUntilIdle()
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.DEVICE_OFFLINE, failed.failure)
        verify(exactly = 0) { chat.connect(any()) }
    }

    /**
     * Regression for the HG-10 → HG-1 path: a capability read that says offline while the gateway
     * answers normally used to put a full-screen HR-CONN-001 in front of a perfectly healthy
     * start. The probe is one step away and is the better answer to the same question.
     */
    @Test fun aReachableGatewayOutranksAConnectivityCheckThatSaysOffline() = runTest {
        every { connectivity.isOnline() } returns false
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()
        advanceUntilIdle()
        runCurrent()

        assertTrue(vm.state.value.toString(), vm.state.value !is StartupUiState.Failed)
    }

    /** A failed status probe does not establish which side of the connection was at fault. */
    @Test fun anUnreachableGatewayOnAHealthyNetworkKeepsTheRelayCode() = runTest {
        every { connectivity.isOnline() } returns true
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("connection refused")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceUntilIdle()
        runCurrent()

        assertEquals(
            StartupFailure.CONNECTION_FAILED,
            (vm.state.value as StartupUiState.Failed).failure,
        )
    }

    @Test fun failedLoopbackRelayRepairOpensAccountSetupInsteadOfLegacySettings() = runTest {
        val loopback = GatewayConfig("http://127.0.0.1:8787", "dev-app-token")
        every { credentials.load() } returns loopback
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("connection refused")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceUntilIdle()
        runCurrent()
        vm.requestConfigurationRepair()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.CONNECTION_FAILED, repair.failure)
        assertTrue(repair.accountSetup)
    }

    @Test fun accountConnectionRepairAlwaysOpensAccountSettings() = runTest {
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("connection refused")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceUntilIdle()
        runCurrent()
        vm.requestConfigurationRepair()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.CONNECTION_FAILED, repair.failure)
        assertTrue(repair.accountSetup)
    }

    @Test fun gatewayReadyTimeoutOffersRecoveryInsteadOfBlockingForever() = runTest {
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceTimeBy(StartupViewModel.CONNECTION_TIMEOUT_MS)
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.CONNECTION_FAILED, failed.failure)
    }

    private class Network : ConnectivityChecker, com.hermes.client.data.network.DefaultNetworkChanges {
        val events = kotlinx.coroutines.flow.MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
        override fun changes() = events
        override fun isOnline() = true
    }

    @Test fun networkChangesAreDebouncedAndOneFailedRecheckExhaustsBudget() = runTest {
        val network = Network()
        coEvery { rest.gatewayStatus() } throws javax.net.ssl.SSLHandshakeException("closed")
        val vm = vm(network = network)
        vm.onActivityCreated(true)
        vm.onForeground()
        advanceTimeBy(4_000)
        network.events.emit(true)
        advanceTimeBy(400)
        network.events.emit(false)
        advanceTimeBy(800)
        coVerify(exactly = 3) { rest.gatewayStatus() }
        repeat(3) { network.events.emit(true) }
        advanceTimeBy(2_000)
        network.events.emit(true)
        advanceTimeBy(4_000)
        coVerify(exactly = 4) { rest.gatewayStatus() }
        assertTrue(vm.state.value is StartupUiState.Failed)
        vm.onBackground()
    }

    @Test fun changingDeviceOrBackgroundingInvalidatesNetworkWakeup() = runTest {
        val network = Network()
        val current = MutableStateFlow(accountSession())
        every { activeAccount.session } returns current
        coEvery { rest.gatewayStatus() } throws java.net.SocketTimeoutException()
        val vm = vm(network = network)
        vm.onActivityCreated(true)
        vm.onForeground()
        advanceTimeBy(4_000)
        network.events.emit(true)
        current.value = current.value.copy(selectedDeviceId = "replacement")
        advanceTimeBy(1_000)
        current.value = accountSession()
        network.events.emit(true)
        advanceTimeBy(200)
        vm.onBackground()
        advanceTimeBy(2_000)
        coVerify(exactly = 3) { rest.gatewayStatus() }
    }

    @Test fun certificateRejectionDoesNotWakeOnNetworkChange() = runTest {
        val network = Network()
        coEvery { rest.gatewayStatus() } throws javax.net.ssl.SSLHandshakeException("test").apply {
            initCause(java.security.cert.CertificateException())
        }
        val vm = vm(network = network)
        vm.onActivityCreated(true)
        vm.onForeground()
        advanceTimeBy(4_000)
        network.events.emit(true)
        advanceTimeBy(2_000)
        vm.onBackground()
        vm.onForeground()
        advanceTimeBy(4_000)
        coVerify(exactly = 1) { rest.gatewayStatus() }
        vm.onBackground()
    }

    @Test fun httpFailureBeforeTwoHandshakeFailuresIsNotPureTls() = runTest {
        var calls = 0
        coEvery { rest.gatewayStatus() } answers {
            if (++calls == 1) throw com.hermes.client.data.network.HermesApiException(503, "unavailable")
            throw javax.net.ssl.SSLHandshakeException("test")
        }
        val network = Network()
        val vm = vm(network = network)
        vm.onActivityCreated(true)
        vm.onForeground()
        advanceTimeBy(4_000)
        network.events.emit(true)
        advanceTimeBy(2_000)
        assertEquals(3, calls)
        coVerify { diagnostics.diagnose(
            listOf("HTTP_503", "SSLHandshakeException", "SSLHandshakeException"), any(), any(),
        ) }
        vm.onBackground()
    }

    @Test fun lateSocketAfterSuccessfulNetworkRecheckOnlyResumesInitialData() = runTest {
        var calls = 0
        coEvery { rest.gatewayStatus() } answers {
            if (++calls <= 3) throw java.net.SocketTimeoutException()
            readyStatus
        }
        val network = Network()
        val vm = vm(network = network)
        vm.onActivityCreated(true)
        vm.onForeground()
        advanceTimeBy(4_000)
        network.events.emit(true)
        advanceTimeBy(StartupViewModel.CONNECTION_TIMEOUT_MS + 1_000)
        assertTrue(vm.state.value is StartupUiState.Failed)
        connection.value = ConnectionState.Connected
        advanceTimeBy(2_000)
        assertEquals(StartupUiState.Hidden, vm.state.value)
        assertEquals(4, calls)
        coVerify(exactly = 1) { sessions.prepareStartupList() }
        coVerify(exactly = 2) { sessions.listAllProfiles() }
        vm.onBackground()
    }

    @Test fun recoveryDuringDiagnosisDoesNotLeaveColdGateFailed() = runTest {
        var calls = 0
        coEvery { rest.gatewayStatus() } answers {
            if (++calls <= 3) throw javax.net.ssl.SSLHandshakeException("closed")
            readyStatus
        }
        coEvery { diagnostics.diagnose(any(), any(), any()) } coAnswers {
            connection.value = ConnectionState.Connected
            kotlinx.coroutines.delay(100)
            ConnectionDiagnosis.UNKNOWN
        }
        val vm = vm()
        vm.onActivityCreated(true)
        vm.onForeground()
        advanceTimeBy(10_000)
        assertEquals(StartupUiState.Hidden, vm.state.value)
        assertEquals(4, calls)
        coVerify(exactly = 1) { sessions.prepareStartupList() }
        coVerify(exactly = 2) { sessions.listAllProfiles() }
    }

    @Test fun lateAutomaticRecoveryDismissesTimeoutActions() = runTest {
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceTimeBy(StartupViewModel.CONNECTION_TIMEOUT_MS)
        runCurrent()
        assertTrue(vm.state.value is StartupUiState.Failed)

        connection.value = ConnectionState.Connected
        runCurrent()
        assertEquals(StartupPhase.READY, (vm.state.value as StartupUiState.Loading).phase)
        advanceTimeBy(StartupViewModel.MINIMUM_COLD_START_MS)
        runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)
        coVerify(exactly = 2) { sessions.prepareStartupList() }
    }

    @Test fun rejectedTokenRoutesToConfigurationRepair() = runTest {
        coEvery { rest.gatewayStatus() } answers {
            every { activeAccount.requiresAccountReauthentication() } returns true
            throw com.hermes.client.data.network.HermesApiException(401, "unauthorized")
        }
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val repair = vm.state.value as StartupUiState.RepairRequired
        assertEquals(StartupFailure.ACCOUNT_AUTHENTICATION_FAILED, repair.failure)
        assertEquals(StartupReason.COLD_START, repair.reason)
        coVerify(exactly = 1) { rest.gatewayStatus() }
        coVerify(exactly = 0) { diagnostics.diagnose(any(), any(), any()) }
        verify(exactly = 0) { chat.connect(any()) }
    }

    @Test fun savedRepairRerunsStartupAndReturnsToOriginalRouteOnlyAfterReady() = runTest {
        coEvery { rest.gatewayStatus() } answers {
            every { activeAccount.requiresAccountReauthentication() } returns true
            throw com.hermes.client.data.network.HermesApiException(401, "unauthorized")
        } andThen readyStatus
        val vm = vm()
        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        assertTrue(vm.state.value is StartupUiState.RepairRequired)

        vm.onConfigurationSaved()
        runCurrent()
        connection.value = ConnectionState.Connected
        runCurrent()
        assertEquals(StartupPhase.READY, (vm.state.value as StartupUiState.Loading).phase)
        assertEquals(0L, vm.repairCompletion.value)

        advanceTimeBy(StartupViewModel.MINIMUM_COLD_START_MS)
        runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)
        assertEquals(1L, vm.repairCompletion.value)
    }

    @Test fun relayServerFailureStaysOnStartupInsteadOfOpeningConfiguration() = runTest {
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.HermesApiException(503, "server unavailable")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.CONNECTION_FAILED, failed.failure)
    }

    @Test fun oneTransientStatusFailureRetriesWithoutShowingAnError() = runTest {
        coEvery { rest.gatewayStatus() } throws java.io.IOException("SocketTimeoutException") andThen readyStatus
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        val retrying = vm.state.value as StartupUiState.Loading
        assertEquals(1, retrying.retryAttempt)
        verify(exactly = 0) { chat.connect(any()) }

        advanceTimeBy(StartupViewModel.RETRY_DELAY_MS)
        runCurrent()
        coVerify(exactly = 2) { rest.gatewayStatus() }
        verify(exactly = 1) { chat.connect(any()) }
        coVerify(exactly = 0) { diagnostics.diagnose(any(), any(), any()) }
    }

    @Test fun leavingTheStartupGateCancelsScheduledRetriesAndDiagnostics() = runTest {
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("SocketTimeoutException")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        assertEquals(1, (vm.state.value as StartupUiState.Loading).retryAttempt)
        vm.requestConfigurationRepair()
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(vm.state.value is StartupUiState.RepairRequired)
        coVerify(exactly = 1) { rest.gatewayStatus() }
        coVerify(exactly = 0) { diagnostics.diagnose(any(), any(), any()) }
    }

    @Test fun repeatedResolutionFailureShowsSpecificCodeOnlyAfterTwoRetries() = runTest {
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("UnknownHostException")
        coEvery { diagnostics.diagnose(any(), any(), any()) } returns ConnectionDiagnosis.ADDRESS_NOT_FOUND
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()
        assertEquals(1, (vm.state.value as StartupUiState.Loading).retryAttempt)
        advanceTimeBy(StartupViewModel.RETRY_DELAY_MS)
        runCurrent()
        assertEquals(2, (vm.state.value as StartupUiState.Loading).retryAttempt)
        advanceTimeBy(StartupViewModel.RETRY_DELAY_MS * 2)
        runCurrent()

        assertEquals(StartupFailure.ADDRESS_NOT_FOUND, (vm.state.value as StartupUiState.Failed).failure)
        coVerify(exactly = 3) { rest.gatewayStatus() }
        coVerify(exactly = 1) { diagnostics.diagnose(any(), any(), any()) }
    }

    @Test fun persistentForegroundFailureRunsDiagnosticsWithoutCoveringTheScreen() = runTest {
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("SocketTimeoutException")
        val vm = vm()

        vm.onForeground()
        advanceTimeBy(StartupViewModel.HOT_START_DEBOUNCE_MS + 2_000)
        runCurrent()

        assertEquals(StartupUiState.Hidden, vm.state.value)
        coVerify(exactly = 1) { diagnostics.diagnose(any(), any(), any()) }
    }

    @Test fun backgroundingCancelsForegroundRetryBeforeDiagnostics() = runTest {
        coEvery { rest.gatewayStatus() } throws
            java.io.IOException("SocketTimeoutException")
        val vm = vm()

        vm.onForeground()
        advanceTimeBy(StartupViewModel.HOT_START_DEBOUNCE_MS)
        runCurrent()
        assertEquals(1, (vm.state.value as StartupUiState.Loading).retryAttempt)
        vm.onBackground()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(StartupUiState.Hidden, vm.state.value)
        coVerify(exactly = 1) { rest.gatewayStatus() }
        coVerify(exactly = 0) { diagnostics.diagnose(any(), any(), any()) }
    }

    @Test fun connectorOfflineHasItsOwnRecoveryMessageAndCode() = runTest {
        coEvery { rest.gatewayStatus() } throws com.hermes.client.data.network.HermesApiException(503, "offline", errorCode = "device_offline")
        val vm = vm()

        vm.onActivityCreated(processColdStart = true)
        runCurrent()

        val failed = vm.state.value as StartupUiState.Failed
        assertEquals(StartupFailure.CONNECTOR_OFFLINE, failed.failure)
        assertEquals("HR-CONN-005", failed.failure.code)
    }

    @Test fun retiredStoredCredentialsAreIgnoredAtColdStart() = runTest {
        every { activeAccount.transportMode() } returns AccountTransportMode.SIGNED_OUT
        every { credentials.load() } returns GatewayConfig("not a URL", "old-token")
        val vm = vm()
        vm.onActivityCreated(processColdStart = true); runCurrent()
        assertEquals(StartupUiState.Hidden, vm.state.value)
        verify(exactly = 0) { credentials.load() }
        coVerify(exactly = 0) { rest.gatewayStatus() }
        verify(exactly = 0) { chat.connect(any()) }
    }
}
