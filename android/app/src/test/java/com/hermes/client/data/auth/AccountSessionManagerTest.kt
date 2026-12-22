package com.hermes.client.data.auth

import com.hermes.client.data.network.AccountApi
import com.hermes.client.data.network.AccountDeviceDto
import com.hermes.client.data.network.AccountEndToEndHealthDto
import com.hermes.client.data.network.AccountExchangeResponseDto
import com.hermes.client.data.network.AccountDto
import com.hermes.client.data.network.AccountInstallationDto
import com.hermes.client.data.network.AccountTokensDto
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.Instant

class AccountSessionManagerTest {
    private lateinit var server: MockWebServer
    private lateinit var store: MemoryAccountStore

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        store = MemoryAccountStore()
    }

    @After fun tearDown() = server.close()

    @Test fun selected_device_connection_uses_unexpired_access_without_refresh() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        val manager = manager()

        val connection = manager.connection()

        assertEquals("mac-1", connection?.deviceId)
        assertEquals("hga_old", connection?.bearer)
        assertEquals(0, server.requestCount)
    }

    @Test fun account_control_connection_and_cursor_scope_do_not_requireASelectedMac() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = null)
        val manager = manager()

        assertNull(manager.connection())
        assertEquals("hga_old", manager.accountControlConnection()?.bearer)
        val firstScope = manager.lifecycleCursorScope()

        store.account = store.account?.copy(installationId = "installation-2")
        val secondManager = manager()
        assertNotEquals(firstScope, secondManager.lifecycleCursorScope())
    }

    @Test fun expired_access_rotates_with_persisted_idempotency_key() = runTest {
        store.account = session(accessExpiresAt = "2026-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body("""{
          "session":{"accessToken":"hga_new","accessExpiresAt":"2099-01-01T00:00:00Z",
          "refreshToken":"hgr_new","refreshExpiresAt":"2099-02-01T00:00:00Z"}
        }""").build())
        val manager = manager()

        assertEquals("hga_new", manager.accessToken())
        val request = server.takeRequest()

        assertEquals("/v2/auth/refresh", request.target)
        assertEquals(store.lastSavedPendingKey, request.headers["Idempotency-Key"])
        assertEquals(null, store.account?.pendingRefreshIdempotencyKey)
        assertEquals("hgr_new", store.account?.refreshToken)
    }

    @Test fun concurrentRejectionsOfTheSameBearerShareOneRotation() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().body("""{
          "session":{"accessToken":"hga_new","accessExpiresAt":"2099-01-01T00:00:00Z",
          "refreshToken":"hgr_new","refreshExpiresAt":"2099-02-01T00:00:00Z"}
        }""").build())
        val manager = manager()
        val login = checkNotNull(manager.requestLogin("hga_old"))

        val first = async { manager.recoverAccessToken(login, "hga_old", "HR-AUTH-003") }
        val second = async { manager.recoverAccessToken(login, "hga_old", "HR-AUTH-003") }

        assertEquals("hga_new", first.await())
        assertEquals("hga_new", second.await())
        assertEquals("hga_new", manager.recoverAccessToken(login, "hga_old", "HR-AUTH-004"))
        assertEquals(1, server.requestCount)
        assertEquals("mac-1", manager.session.value?.selectedDeviceId)
    }

    @Test fun concurrentFailedRejectionsWaitForTheSameRefreshResult() = runTest {
        val requested = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                requested.complete(Unit)
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                return MockResponse.Builder().code(503).build()
            }
        }
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        val manager = manager()
        val login = checkNotNull(manager.requestLogin("hga_old"))

        val first = async { runCatching { manager.recoverAccessToken(login, "hga_old", null) } }
        requested.await()
        val second = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runCatching { manager.recoverAccessToken(login, "hga_old", null) }
        }
        release.countDown()

        assertEquals(first.await().exceptionOrNull(), second.await().exceptionOrNull())
        assertEquals(1, server.requestCount)
        assertEquals("hga_old", manager.session.value?.accessToken)
    }

    @Test fun transientRefreshReusesItsPersistedKeyAfterRestart() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(503).build())
        val manager = manager()
        val login = checkNotNull(manager.requestLogin("hga_old"))

        runCatching { manager.recoverAccessToken(login, "hga_old", "HR-AUTH-003") }

        val key = checkNotNull(store.account?.pendingRefreshIdempotencyKey)
        assertEquals(key, server.takeRequest().headers["Idempotency-Key"])
        assertEquals("hga_old", store.account?.accessToken)
        server.enqueue(MockResponse.Builder().body("""{
          "session":{"accessToken":"hga_new","accessExpiresAt":"2099-01-01T00:00:00Z",
          "refreshToken":"hgr_new","refreshExpiresAt":"2099-02-01T00:00:00Z"}
        }""").build())
        assertEquals("hga_new", manager().accessToken())
        assertEquals(key, server.takeRequest().headers["Idempotency-Key"])
    }

    @Test fun unusableRefreshReplayRequiresLoginInsteadOfRotatingWithANewKey() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(409).body("""{
          "error":{"code":"HR-ACCOUNT-005","message":"conflict","retryable":false,"recoveryAction":"none"}
        }""").build())
        val manager = manager()

        runCatching { manager.recoverAccessToken(checkNotNull(manager.requestLogin("hga_old")), "hga_old", "HR-AUTH-003") }

        assertEquals("HR-AUTH-003", manager.accountReauthenticationReason())
        assertNull(manager.accessToken())
        assertEquals(1, server.requestCount)
    }

    @Test fun lateRefreshSuccessAndFailureCannotChangeTheReplacementLogin() = runTest {
        val success = MockResponse.Builder().body("""{
          "session":{"accessToken":"hga_late","accessExpiresAt":"2099-01-01T00:00:00Z",
          "refreshToken":"hgr_late","refreshExpiresAt":"2099-02-01T00:00:00Z"}
        }""").build()
        val revoked = MockResponse.Builder().code(401).build()
        for (response in listOf(success, revoked)) {
            val requested = kotlinx.coroutines.CompletableDeferred<Unit>()
            val release = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    requested.complete(Unit)
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    return response
                }
            }
            store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
            val manager = manager()
            val oldLogin = checkNotNull(manager.requestLogin("hga_old"))
            val refreshing = async { manager.recoverAccessToken(oldLogin, "hga_old", null) }
            try {
                requested.await()
                manager.activate(baseUrl(), AccountExchangeResponseDto(
                    AccountDto("account-2"),
                    AccountInstallationDto("installation-2", "phone", "android", "Pixel"),
                    AccountTokensDto("hga_other", "2099-01-01T00:00:00Z", "hgr_other", "2099-02-01T00:00:00Z"),
                ))
            } finally {
                release.countDown()
            }
            assertNull(refreshing.await())
            assertNull(manager.recoverAccessToken(oldLogin, "hga_old", "HR-AUTH-004"))
            assertEquals("account-2", manager.session.value?.accountId)
            assertEquals("hga_other", manager.accessToken())
        }
    }

    @Test fun revoked_refresh_clears_only_account_record_but_keeps_installation_id() = runTest {
        store.account = session(accessExpiresAt = "2026-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(401).addHeader("Content-Type", "application/json").body("""{
          "error":{"code":"HR-AUTH-004","message":"revoked","retryable":false,"recoveryAction":"sign_in"}
        }""").build())
        val manager = manager()

        runCatching { manager.accessToken() }

        assertNull(store.account)
        assertEquals(true, store.reauthenticationRequired)
        assertEquals("00000000-0000-0000-0000-000000000099", store.clientInstallationId())
    }

    @Test fun recentReauthenticationRequirementDoesNotDestroyTheAccountSession() = runTest {
        store.account = session(accessExpiresAt = "2026-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(403).addHeader("Content-Type", "application/json").body("""{
          "error":{"code":"HR-AUTH-006","message":"recent authentication required","retryable":false,"recoveryAction":"reauthenticate"}
        }""").build())
        val manager = manager()

        val failure = runCatching { manager.accessToken() }.exceptionOrNull()

        assertEquals("HR-AUTH-006", (failure as com.hermes.client.data.network.AccountApiException).errorCode)
        assertEquals("mac-1", manager.session.value?.selectedDeviceId)
        assertEquals(false, manager.requiresAccountReauthentication())
    }

    @Test fun retiredLegacySelectionCannotBypassReauthenticationOrDeletion() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        store.explicitLegacy = true
        val manager = manager()
        assertEquals(AccountTransportMode.ACCOUNT, manager.transportMode())
        store.reauthenticationRequired = true
        assertEquals(AccountTransportMode.REAUTHENTICATION_REQUIRED, manager.transportMode())
        assertNull(manager.connection())
        store.deletionCommitted = true
        assertEquals(AccountTransportMode.ACCOUNT_DELETION_COMMITTED, manager.transportMode())
        assertNull(manager.connection())
    }

    @Test fun completingAccountDeletionAtomicallyClearsSecretsAndEntersTerminalGate() {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        store.pendingDeletion = PendingAccountDeletion(
            baseUrl = baseUrl(),
            accountId = "account-1",
            email = "person@example.com",
            challengeId = "challenge-1",
            expiresAt = "2099-01-01T00:10:00Z",
            resendAfter = "2099-01-01T00:01:00Z",
            reauthenticationIdempotencyKey = "reauth-1",
            grant = "hgg_delete",
            deletionIdempotencyKey = "delete-1",
        )
        val manager = manager()

        manager.completeAccountDeletion()

        assertNull(manager.session.value)
        assertNull(store.pendingDeletion)
        assertEquals(true, store.deletionCommitted)
        assertEquals(AccountTransportMode.ACCOUNT_DELETION_COMMITTED, manager.transportMode())
    }

    @Test fun terminalTransportRejectionsChooseAccountOrDeviceRecoveryWithoutCrossDamage() {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        val deviceRevoked = manager()
        deviceRevoked.routeToDevice("mac-shared-history")

        // Account-owned REST endpoints have no Mac tag. Even a malformed binding response from
        // that surface must not guess that the current/default route was rejected.
        deviceRevoked.handleRestRejection(404, "HR-BIND-011", rejectedDeviceId = null)

        assertEquals("mac-1", deviceRevoked.session.value?.selectedDeviceId)
        assertEquals("mac-shared-history", deviceRevoked.transportRoutingContext()?.deviceId)

        deviceRevoked.handleTransportHandshakeRejection(404, "mac-shared-history")

        assertEquals("account-1", deviceRevoked.session.value?.accountId)
        assertEquals("mac-1", deviceRevoked.session.value?.selectedDeviceId)
        assertEquals("mac-1", deviceRevoked.transportRoutingContext()?.deviceId)
        assertEquals(false, deviceRevoked.requiresAccountReauthentication())

        deviceRevoked.handleTransportHandshakeRejection(404, "mac-1")

        assertEquals("account-1", deviceRevoked.session.value?.accountId)
        assertNull(deviceRevoked.session.value?.selectedDeviceId)

        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-2")
        val sessionRevoked = manager()

        sessionRevoked.handleTransportHandshakeRejection(401, "mac-2")

        assertNull(sessionRevoked.session.value)
        assertEquals(true, sessionRevoked.requiresAccountReauthentication())
    }

    @Test fun activation_and_device_selection_are_separate_commits() {
        store.reauthenticationRequired = true
        val manager = manager()
        manager.activate(
            baseUrl(),
            AccountExchangeResponseDto(
                AccountDto("account-1", email = "person@example.com"),
                AccountInstallationDto("installation-1", "phone", "android", "Pixel"),
                AccountTokensDto("hga", "2099-01-01T00:00:00Z", "hgr", "2099-02-01T00:00:00Z"),
            ),
        )

        assertNull(manager.session.value?.selectedDeviceId)
        assertEquals(false, manager.requiresAccountReauthentication())
        assertEquals(normalizeGatewayBaseUrl(baseUrl()), store.lastAccountBaseUrl())
        manager.selectDevice(
            AccountDeviceDto(
                id = "binding-1",
                generation = 1,
                deviceId = "mac-1",
                desktopDisplayName = "Office Mac",
                endToEnd = AccountEndToEndHealthDto(healthy = true),
                access = "operator",
            ),
        )
        assertEquals("mac-1", manager.session.value?.selectedDeviceId)
        assertEquals("Office Mac", manager.session.value?.selectedDeviceName)
    }

    @Test fun optInActivationKeepsLegacyUntilASingularRouteIsSelected() = runTest {
        val manager = manager()

        manager.activate(
            baseUrl(),
            AccountExchangeResponseDto(
                AccountDto("account-1", email = "person@example.com"),
                AccountInstallationDto("installation-1", "phone", "android", "Pixel"),
                AccountTokensDto("hga", "2099-01-01T00:00:00Z", "hgr", "2099-02-01T00:00:00Z"),
            ),
        )

        assertEquals(AccountTransportMode.DEVICE_SELECTION_REQUIRED, manager.transportMode())
        assertNull(manager.connection())
        manager.selectDevice(
            AccountDeviceDto(
                id = "binding-1",
                generation = 1,
                deviceId = "mac-1",
                desktopDisplayName = "Office Mac",
                access = "owner",
            ),
            AccountDeviceRouteMode.SINGLE_BINDING,
        )

        assertEquals(AccountTransportMode.ACCOUNT, manager.transportMode())
        assertEquals(false, manager.session.value?.activationPending)
        assertEquals(AccountDeviceRouteMode.SINGLE_BINDING, manager.connection()?.deviceRouteMode)
    }

    @Test fun anOldPendingAccountSessionNowRequiresReauthentication() {
        store.account = session(
            accessExpiresAt = "2099-01-01T00:00:00Z",
            selectedDeviceId = null,
        ).copy(activationPending = true)
        val manager = manager()

        manager.handleRestRejection(401, "HR-AUTH-004", rejectedDeviceId = null)

        assertNull(manager.session.value)
        assertEquals(true, manager.requiresAccountReauthentication())
        assertEquals(AccountTransportMode.REAUTHENTICATION_REQUIRED, manager.transportMode())
    }

    @Test fun conversation_route_does_not_change_selected_mac_and_can_be_restored() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-default")
        val manager = manager()

        assertEquals(true, manager.routeToDevice("mac-history"))
        assertEquals("mac-history", manager.transportConnection()?.deviceId)
        assertEquals("mac-history", manager.transportRoutingContext()?.deviceId)
        assertEquals("mac-default", manager.routingContext()?.deviceId)
        assertEquals("mac-default", manager.connection()?.deviceId)
        assertEquals("mac-default", manager.session.value?.selectedDeviceId)

        assertEquals(true, manager.restoreSelectedDeviceRoute())
        assertEquals("mac-default", manager.transportConnection()?.deviceId)
        assertEquals("mac-default", manager.transportRoutingContext()?.deviceId)
        assertEquals("mac-default", manager.session.value?.selectedDeviceId)
    }


    @Test fun aRevokedSessionRecordsWhyItEndedSoTheSignInPageCanSayIt() = runTest {
        store.account = session(accessExpiresAt = "2026-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(401).addHeader("Content-Type", "application/json").body("""{
          "error":{"code":"HR-AUTH-004","message":"revoked","retryable":false,"recoveryAction":"sign_in"}
        }""").build())
        val manager = manager()

        runCatching { manager.accessToken() }

        assertEquals("HR-AUTH-004", manager.accountReauthenticationReason())
    }

    @Test fun restAndHandshakeRejectionsKeepTheirOwnCodesApart() {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        val reused = manager()

        reused.handleRestRejection(401, "HR-AUTH-005", rejectedDeviceId = null)

        assertEquals("HR-AUTH-005", reused.accountReauthenticationReason())

        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        val handshake = manager()

        // A WebSocket handshake carries a status and no error body, so it can only claim the floor.
        handshake.handleTransportHandshakeRejection(401, "mac-1")

        assertEquals("HR-AUTH-003", handshake.accountReauthenticationReason())
    }

    @Test fun anUnrecognisedCodeCollapsesToTheExpiryFloorRatherThanLeakingThrough() {
        assertEquals("HR-AUTH-003", normalizeReauthenticationReason(null))
        assertEquals("HR-AUTH-003", normalizeReauthenticationReason("HR-SOMETHING-NEW"))
        assertEquals("HR-AUTH-003", normalizeReauthenticationReason("HR-AUTH-006"))
        assertEquals("HR-AUTH-005", normalizeReauthenticationReason("HR-AUTH-005"))
        assertEquals("HR-BIND-004", normalizeReauthenticationReason("HR-BIND-004"))
    }

    @Test fun anExplicitSignOutLeavesNoReasonToExplain() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(204).build())
        val manager = manager()

        manager.signOut()

        assertEquals(false, manager.requiresAccountReauthentication())
        assertNull(manager.accountReauthenticationReason())
    }

    @Test fun signOutHandsTheLiveBearerToTheHookBeforeRevoking() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(204).build())
        val seen = mutableListOf<String>()
        val manager = AccountSessionManager(
            store,
            AccountApi(OkHttpClient(), Json { ignoreUnknownKeys = true }),
            now = { Instant.parse("2026-09-08T00:00:00Z") },
            beforeSignOut = { connection ->
                seen += connection.bearer
                assertEquals("revocation has not happened yet", 0, server.requestCount)
            },
        )

        manager.signOut()

        assertEquals(listOf("hga_old"), seen)
        assertEquals("/v2/installations/current", server.takeRequest().target)
        assertNull(manager.session.value)
    }

    @Test fun aFailingSignOutHookNeverBlocksSignOut() = runTest {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        server.enqueue(MockResponse.Builder().code(204).build())
        val manager = AccountSessionManager(
            store,
            AccountApi(OkHttpClient(), Json { ignoreUnknownKeys = true }),
            now = { Instant.parse("2026-09-08T00:00:00Z") },
            beforeSignOut = { throw IllegalStateException("push cleanup failed") },
        )

        manager.signOut()

        assertEquals("/v2/installations/current", server.takeRequest().target)
        assertNull(manager.session.value)
    }

    @Test fun unexpectedInvalidationRetainsItsReasonUntilAccountRecovery() {
        store.account = session(accessExpiresAt = "2099-01-01T00:00:00Z", selectedDeviceId = "mac-1")
        val manager = manager()
        manager.handleRestRejection(401, "HR-AUTH-004", rejectedDeviceId = null)
        assertEquals("HR-AUTH-004", manager.accountReauthenticationReason())
    }

    @Test fun profileSyncConsumesExactRevisionAndPersistsCloudNameWithoutChangingTheMac() = runTest {
        store.account = session("2099-01-01T00:00:00Z", "mac-1")
        val manager = manager()
        manager.session.value
        server.enqueue(MockResponse.Builder().body("""{"accountAuth":{"accountDataSync":{"version":1,"entities":["accountProfile"]}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"version":1,"revision":"18446744073709551615","cursor":"opaque","profile":{
          "nameRevision":"18446744073709551615","avatarRevision":"0","account":{"id":"account-1","displayName":"云端名字","email":"person@example.com"}}}""").build())
        manager.refreshAccountProfile()
        assertEquals("云端名字", manager.session.value?.accountDisplayName)
        assertEquals("18446744073709551615", store.account?.accountProfileRevision)
        assertEquals("mac-1", store.account?.selectedDeviceId)
        assertEquals("/v2/capabilities", server.takeRequest().target)
        val request = server.takeRequest()
        assertEquals("/v2/account-data/snapshot", request.target)
        assertEquals("Bearer hga_old", request.headers["Authorization"])
    }

    @Test fun missingCapabilityKeepsTheCachedAccountAndNeverCallsSyncRoutes() = runTest {
        store.account = session("2099-01-01T00:00:00Z", null).copy(accountDisplayName = "Cached")
        val manager = manager(); manager.session.value
        server.enqueue(MockResponse.Builder().body("""{"accountAuth":{"enabled":true}}""").build())
        manager.refreshAccountProfile()
        assertEquals("Cached", manager.session.value?.accountDisplayName)
        assertEquals(1, server.requestCount)
    }

    @Test fun aProfileReplyAfterSignOutCannotRestoreTheAccountOrItsAvatar() = runTest {
        store.account = session("2099-01-01T00:00:00Z", "mac-1")
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val api = io.mockk.mockk<AccountApi>()
        io.mockk.coEvery { api.capabilities(any()) } returns com.hermes.client.data.network.AccountCapabilitiesDto(
            accountAuth = com.hermes.client.data.network.AccountAuthCapabilityDto(accountDataSync =
                com.hermes.client.data.network.AccountDataSyncCapabilityDto(1, listOf("accountProfile"))))
        io.mockk.coEvery { api.accountProfile(any(), any()) } coAnswers {
            entered.complete(Unit); release.await()
            com.hermes.client.data.network.AccountProfileSyncDto(1, "2", "opaque", profile =
                com.hermes.client.data.network.AccountProfileSyncEntityDto("2", "0", AccountDto("account-1", "Late name")))
        }
        val manager = AccountSessionManager(store, api, now = { Instant.parse("2026-09-08T00:00:00Z") })
        manager.session.value
        val job = async { manager.refreshAccountProfile() }
        entered.await(); manager.clearLocal(false); release.complete(Unit); job.await()
        assertNull(manager.session.value)
        assertNull(store.account)
    }

    private fun manager() = AccountSessionManager(
        store,
        AccountApi(OkHttpClient(), Json { ignoreUnknownKeys = true }),
        now = { Instant.parse("2026-09-08T00:00:00Z") },
    )

    private fun session(accessExpiresAt: String, selectedDeviceId: String?) = AccountSession(
        baseUrl = baseUrl(),
        accountId = "account-1",
        accountEmail = "person@example.com",
        installationId = "installation-1",
        installationDisplayName = "Pixel",
        accessToken = "hga_old",
        accessExpiresAt = accessExpiresAt,
        refreshToken = "hgr_old",
        refreshExpiresAt = "2099-02-01T00:00:00Z",
        selectedDeviceId = selectedDeviceId,
    )

    private fun baseUrl() = server.url("/").toString()

    private class MemoryAccountStore : AccountSessionStore {
        var account: AccountSession? = null
        var challenge: PendingEmailChallenge? = null
        var lastSavedPendingKey: String? = null
        var reauthenticationRequired = false
        var explicitLegacy = false
        var pendingDeletion: PendingAccountDeletion? = null
        var deletionCommitted = false
        var reauthenticationReason: String? = null
        override fun clientInstallationId() = "00000000-0000-0000-0000-000000000099"
        override fun loadAccountSession() = account
        override fun saveAccountSession(session: AccountSession) {
            account = session
            lastBaseUrl = session.baseUrl
            reauthenticationRequired = false
            reauthenticationReason = null
            deletionCommitted = false
            if (session.pendingRefreshIdempotencyKey != null) lastSavedPendingKey = session.pendingRefreshIdempotencyKey
        }
        override fun clearAccountSession() { account = null }
        override fun clearAccountSession(requireReauthentication: Boolean, reason: String?) {
            account = null
            reauthenticationRequired = requireReauthentication
            reauthenticationReason = reason.takeIf { requireReauthentication }
            explicitLegacy = false
            pendingDeletion = null
            deletionCommitted = false
        }
        override fun accountReauthenticationRequired() = reauthenticationRequired
        override fun accountReauthenticationReason() = reauthenticationReason
        override fun lastAccountBaseUrl() = lastBaseUrl
        override fun setAccountReauthenticationRequired(required: Boolean, reason: String?) {
            reauthenticationRequired = required
            reauthenticationReason = reason.takeIf { required }
        }
        override fun explicitLegacyConnectionSelected() = explicitLegacy
        override fun setExplicitLegacyConnectionSelected(selected: Boolean) {
            explicitLegacy = selected
        }
        override fun loadPendingAccountDeletion() = pendingDeletion
        override fun savePendingAccountDeletion(pending: PendingAccountDeletion) {
            pendingDeletion = pending
        }
        override fun clearPendingAccountDeletion() { pendingDeletion = null }
        override fun accountDeletionCommitted() = deletionCommitted
        override fun setAccountDeletionCommitted(committed: Boolean) {
            deletionCommitted = committed
        }
        override fun completeAccountDeletion() {
            account = null
            pendingDeletion = null
            reauthenticationRequired = false
            explicitLegacy = false
            deletionCommitted = true
        }
        override fun loadPendingEmailChallenge() = challenge
        override fun savePendingEmailChallenge(challenge: PendingEmailChallenge) { this.challenge = challenge }
        override fun clearPendingEmailChallenge() { challenge = null }
        private var lastBaseUrl: String? = null
    }
}
