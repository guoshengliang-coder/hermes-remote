package com.hermes.client.data.network

import com.hermes.client.data.network.testAccountConnection
import com.hermes.client.data.auth.AccountSession
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountSessionStore
import com.hermes.client.data.auth.AccountDeviceRouteMode
import com.hermes.client.data.auth.PendingEmailChallenge
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import io.mockk.mockk
import io.mockk.verify
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HermesRestApiTest {
    @get:Rule val serverRule = MockWebServerRule()
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun pinUsesExplicitProfileAndVerifiedSnapshot() = runTest {
        val server = serverRule.server
        val snap = """{"session_id":"root","exists":true,"runtime_revision":9,"runtime_generation":2}"""
        server.enqueue(MockResponse.Builder().body(snap).build())
        server.enqueue(MockResponse.Builder().body("""{"ok":true,"session_id":"root","pinned":false}""").build())
        api(server).writePin("root", "工作", "test-mac", false) { true }
        val read = server.takeRequest()
        assertEquals("/api/sessions/root/mutation-snapshot", read.url.encodedPath)
        assertEquals("工作", read.url.queryParameter("profile"))
        val write = server.takeRequest()
        assertEquals("PATCH", write.method)
        val body = json.decodeFromString<kotlinx.serialization.json.JsonObject>(write.body!!.utf8())
        assertEquals("9", body["expected_revision"].toString())
        assertEquals("2", body["expected_generation"].toString())
        assertEquals("false", body["pinned"].toString())
        assertTrue("request_id" in body)
        server.enqueue(MockResponse.Builder().body(snap).build())
        var checks = 0
        assertTrue(runCatching { api(server).writePin("root", "工作", "test-mac", true) { ++checks == 1 } }.isFailure)
        assertEquals(3, server.requestCount)
    }

    @Test fun archive_requires_an_explicit_matching_http_acknowledgement() = runTest {
        for (body in listOf("{}", "{\"archived\":false}", "{\"archived\":\"true\"}", "{\"archived\":true,\"session_id\":\"other\"}")) {
            serverRule.server.enqueue(MockResponse.Builder().code(200).body(body).build())
            try {
                api(serverRule.server).patchSession("s", archived = true, requestId = "r", expectedRevision = 0)
                org.junit.Assert.fail("must not claim success: $body")
            } catch (_: java.io.IOException) { }
        }
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("{\"ok\":true,\"archived\":true}").build())
        api(serverRule.server).patchSession("s", archived = true, requestId = "r2", expectedRevision = 0)
    }

    @Test fun delete_keeps_fences_in_query_and_only_surfaces_known_structured_reasons() = runTest {
        val api = api(serverRule.server)
        for (profile in listOf(null, "default", "研发 角色")) {
            serverRule.server.enqueue(MockResponse.Builder().code(409).body(
                """{"error":{"code":"HR-SESS-031","message":"secret remote detail","retryable":false}}""",
            ).build())
            val failure = runCatching {
                api.deleteSession("s1", profile, requestId = "x+y", expectedRevision = 7)
            }.exceptionOrNull() as HermesApiException
            val request = serverRule.server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("/api/sessions/s1", request.url.encodedPath)
            assertEquals("x+y", request.url.queryParameter("request_id"))
            assertEquals("7", request.url.queryParameter("expected_revision"))
            assertEquals(profile, request.url.queryParameter("profile"))
            assertEquals("HR-SESS-031", failure.errorCode)
            val error = com.hermes.client.data.repository.sessionMutationFailure(failure)
            assertFalse(error.retryable)
            assertFalse(error.sanitizedDiagnostic().contains("secret remote detail"))
        }
    }

    private fun api(server: MockWebServer) = HermesRestApi(testHttpClient(), json) {
        testAccountConnection(baseUrl = server.url("/").toString().trimEnd('/'), token = "secret")
    }

    @Test fun cancellingAStatusProbeCancelsTheCallEvenDuringBodyRead() = kotlinx.coroutines.runBlocking {
        val cancelled = java.util.concurrent.CountDownLatch(1)
        val http = testHttpClient().newBuilder().eventListener(object : okhttp3.EventListener() {
            override fun canceled(call: okhttp3.Call) { cancelled.countDown() }
        }).build()
        serverRule.server.enqueue(MockResponse.Builder().code(200)
            .body("{\"gateway_running\":true}").bodyDelay(4, java.util.concurrent.TimeUnit.SECONDS).build())
        val api = HermesRestApi(http, json) {
            testAccountConnection(serverRule.server.url("/").toString().trimEnd('/'), "secret")
        }
        val probe = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.currentCoroutineContext()).async(kotlinx.coroutines.Dispatchers.IO) { api.gatewayStatus() }
        assertTrue(serverRule.server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS) != null)
        // Let headers arrive; cancellation must still cover the blocked body read.
        kotlinx.coroutines.delay(100)
        val start = System.nanoTime()
        probe.cancelAndJoin()
        assertTrue("underlying Call.cancel must run", cancelled.await(1, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue("cancellation must not wait for the body", (System.nanoTime() - start) / 1_000_000 < 1_500)
        http.connectionPool.evictAll()
    }

    @Test fun history_preserves_connector_error_code_and_correlation() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(502).body(
            """{"error":{"code":"HR-CONN-006","message":"Hermes service unavailable","retryable":true,"recoveryAction":"retry","correlationId":"12345678-1234-1234-1234-123456789abc"}}""",
        ).build())
        val failure = runCatching { api(serverRule.server).messagesRaw("s1") }.exceptionOrNull() as HermesApiException
        assertEquals("HR-CONN-006", failure.errorCode)
        assertEquals("12345678-1234-1234-1234-123456789abc", failure.correlationId)
    }

    @Test fun history_recognizes_the_exact_legacy_connector_response() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(502).body(
            """{"error":"hermes_unreachable"}""",
        ).build())
        val failure = runCatching { api(serverRule.server).messagesRaw("s1") }.exceptionOrNull() as HermesApiException
        assertEquals("HR-CONN-006", failure.errorCode)
    }

    @Test fun messages_requests_the_bounded_read_projection() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"messages":[]}""").build())

        api(serverRule.server).messagesRaw("session-1", "personal")

        val recorded = serverRule.server.takeRequest()
        assertTrue(recorded.target.contains("inline_images=false"))
        assertEquals("true", recorded.url.queryParameter("include_compacted"))
        assertTrue(recorded.target.contains("profile=personal"))
    }

    // HG-104: the chat opens on the newest page and pages backward; without these parameters
    // upstream answers with its latest 500 rows every time.
    @Test fun messages_pages_backward_from_the_newest_row() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"messages":[]}""").build())

        api(serverRule.server).messagesRaw(
            "session-1", "personal", limit = 100, offset = 200, order = MessageOrder.LATEST,
        )

        val url = serverRule.server.takeRequest().url
        assertEquals("/api/sessions/session-1/messages", url.encodedPath)
        assertEquals("false", url.queryParameter("inline_images"))
        assertEquals("100", url.queryParameter("limit"))
        assertEquals("200", url.queryParameter("offset"))
        assertEquals("latest", url.queryParameter("order"))
        assertEquals("personal", url.queryParameter("profile"))
    }

    @Test fun messages_without_paging_sends_no_paging_parameters() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"messages":[]}""").build())

        api(serverRule.server).messagesRaw("session-1")

        val url = serverRule.server.takeRequest().url
        assertEquals(null, url.queryParameter("limit"))
        assertEquals(null, url.queryParameter("offset"))
        assertEquals(null, url.queryParameter("order"))
    }

    @Test fun preview_and_full_row_queries_are_explicit_and_keep_profile() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"messages":[]}""").build())
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"messages":[{"id":42,"role":"tool","content":"full"}]}""").build())
        val api = api(serverRule.server)
        api.messagesRaw("s1", "work", limit = 100, order = MessageOrder.LATEST, preview = true)
        assertEquals("1", serverRule.server.takeRequest().url.queryParameter("hr_preview"))
        assertEquals("full", api.fullHistoryRow("s1", "work", null, 42, 100)?.content)
        val url = serverRule.server.takeRequest().url
        assertEquals("true", url.queryParameter("include_compacted"))
        assertEquals("42", url.queryParameter("hr_full_message_id"))
        assertEquals("100", url.queryParameter("hr_full_offset"))
        assertEquals("work", url.queryParameter("profile"))
    }

    @Test fun sessions_parses_list_and_sends_token() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body(
            """{"sessions":[{"id":"s1","title":"First","model":"opus","provider":"anthropic","message_count":3}]}"""
        ).build())

        val list = api(serverRule.server).sessions(limit = 20, offset = 0)
        assertEquals(1, list.size)
        assertEquals("First", list[0].title)

        val recorded = serverRule.server.takeRequest()
        assertTrue(recorded.target.startsWith("/api/sessions"))
        assertEquals("Bearer secret", recorded.headers["Authorization"])
    }

    @Test fun successful_routed_rest_emits_recovery_but_status_does_not_recurse() = runTest {
        val signal = mockk<RoutedRestRecoverySignal>(relaxed = true)
        val api = HermesRestApi(
            okHttp = testHttpClient(),
            json = json,
            routedRestRecoverySignal = signal,
            connectionProvider = {
                testAccountConnection(serverRule.server.url("/").toString().trimEnd('/'), "secret")
            },
        )
        serverRule.server.enqueue(MockResponse.Builder().code(200).body(
            """{"version":"1.2.3","gateway_running":true,"gateway_state":"running"}""",
        ).build())
        api.gatewayStatus()
        verify(exactly = 0) { signal.reportSuccess() }

        serverRule.server.enqueue(MockResponse.Builder().code(200).body(
            """{"ok":true,"connectors":1,"devices":[]}""",
        ).build())
        api.relayHealth()
        verify(exactly = 0) { signal.reportSuccess() }

        serverRule.server.enqueue(MockResponse.Builder().code(200).body(
            """{"events":[],"nextCursor":0,"hasMore":false}""",
        ).build())
        api.lifecycleEvents(after = 0)
        verify(exactly = 0) { signal.reportSuccess() }

        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"sessions":[]}""").build())
        api.sessions(limit = 20, offset = 0)

        verify(exactly = 1) { signal.reportSuccess() }
    }

    @Test fun account_mode_uses_explicit_device_path_and_never_sends_legacy_token() = runTest {
        val server = serverRule.server
        server.enqueue(MockResponse.Builder().code(200).body("""{"sessions":[]}""").build())
        val accountStore = MemoryAccountStore(
            AccountSession(
                baseUrl = server.url("/").toString().trimEnd('/'),
                accountId = "account-1",
                installationId = "installation-1",
                installationDisplayName = "Pixel",
                accessToken = "hga_secret",
                accessExpiresAt = "2099-01-01T00:00:00Z",
                refreshToken = "hgr_secret",
                refreshExpiresAt = "2099-02-01T00:00:00Z",
                selectedDeviceId = "office/mac 1",
            ),
        )
        val manager = AccountSessionManager(accountStore, AccountApi(testHttpClient(), json))
        val legacyClient = testHttpClient().newBuilder()
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("Cookie", "legacy-dashboard=session")
                        .header("X-Test-Client", "legacy")
                        .build(),
                )
            }
            .build()
        val isolatedAccountClient = testHttpClient().newBuilder()
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("X-Test-Client", "account")
                        .build(),
                )
            }
            .build()
        val accountApi = HermesRestApi(legacyClient, json, manager, isolatedAccountClient) {
            testAccountConnection(baseUrl = server.url("/").toString().trimEnd('/'), token = "legacy-secret")
        }

        accountApi.sessions(limit = 20, offset = 0)
        val recorded = server.takeRequest()

        assertTrue(recorded.target.startsWith("/v2/devices/office%2Fmac%201/api/sessions"))
        assertEquals("Bearer hga_secret", recorded.headers["Authorization"])
        assertEquals(null, recorded.headers["X-Hermes-Session-Token"])
        assertEquals(null, recorded.headers["Cookie"])
        assertEquals("account", recorded.headers["X-Test-Client"])

        // A foreground chat may temporarily route the WebSocket elsewhere. Ordinary REST remains
        // on the selected Mac unless the conversation supplies its explicit affinity.
        manager.routeToDevice("home/mac 2")
        server.enqueue(MockResponse.Builder().code(200).body("""{"sessions":[]}""").build())
        accountApi.sessions(limit = 20, offset = 0)
        val selectedDefault = server.takeRequest()
        assertTrue(selectedDefault.target.startsWith("/v2/devices/office%2Fmac%201/api/sessions"))

        server.enqueue(MockResponse.Builder().code(200).body("""{"messages":[]}""").build())
        accountApi.messages("session-1", "personal", deviceId = "home/mac 2")
        val historical = server.takeRequest()
        assertTrue(historical.target.startsWith("/v2/devices/home%2Fmac%202/api/sessions/session-1/messages?"))
        assertTrue(historical.target.contains("inline_images=false"))
        assertTrue(historical.target.contains("profile=personal"))
        assertEquals("Bearer hga_secret", historical.headers["Authorization"])
        assertEquals("office/mac 1", manager.session.value?.selectedDeviceId)
    }

    @Test fun singular_account_mode_uses_compatibility_path_with_isolated_bearer_client() = runTest {
        val server = serverRule.server
        server.enqueue(MockResponse.Builder().code(200).body("""{"sessions":[]}""").build())
        val accountStore = MemoryAccountStore(
            AccountSession(
                baseUrl = server.url("/").toString().trimEnd('/'),
                accountId = "account-1",
                installationId = "installation-1",
                installationDisplayName = "Pixel",
                accessToken = "hga_secret",
                accessExpiresAt = "2099-01-01T00:00:00Z",
                refreshToken = "hgr_secret",
                refreshExpiresAt = "2099-02-01T00:00:00Z",
                selectedDeviceId = "mac-1",
                deviceRouteMode = AccountDeviceRouteMode.SINGLE_BINDING,
            ),
        )
        val manager = AccountSessionManager(accountStore, AccountApi(testHttpClient(), json))
        val accountApi = HermesRestApi(testHttpClient(), json, manager, testHttpClient()) {
            testAccountConnection(baseUrl = server.url("/").toString().trimEnd('/'), token = "legacy-secret")
        }

        accountApi.sessions(limit = 20, offset = 0)
        val recorded = server.takeRequest()

        assertTrue(recorded.target.startsWith("/api/sessions"))
        assertFalse(recorded.target.startsWith("/v2/devices/"))
        assertEquals("Bearer hga_secret", recorded.headers["Authorization"])
        assertEquals(null, recorded.headers["X-Hermes-Session-Token"])
    }

    @Test fun revokedAccountSessionCannotSilentlyFallBackToStoredLegacyCredentials() = runTest {
        val server = serverRule.server
        val accountStore = MemoryAccountStore(
            AccountSession(
                baseUrl = server.url("/").toString().trimEnd('/'),
                accountId = "account-1",
                installationId = "installation-1",
                installationDisplayName = "Pixel",
                accessToken = "hga_expired",
                accessExpiresAt = "2026-01-01T00:00:00Z",
                refreshToken = "hgr_revoked",
                refreshExpiresAt = "2099-02-01T00:00:00Z",
                selectedDeviceId = "mac-1",
            ),
        )
        server.enqueue(MockResponse.Builder().code(401).addHeader("Content-Type", "application/json").body(
            """{"error":{"code":"HR-AUTH-004","message":"revoked","retryable":false,"recoveryAction":"sign_in"}}""",
        ).build())
        val manager = AccountSessionManager(
            accountStore,
            AccountApi(testHttpClient(), json),
            now = { java.time.Instant.parse("2026-09-08T00:00:00Z") },
        )
        val api = HermesRestApi(testHttpClient(), json, manager, testHttpClient()) {
            testAccountConnection(server.url("/").toString().trimEnd('/'), "legacy-secret")
        }

        val refreshFailure = runCatching { api.sessions(limit = 20, offset = 0) }.exceptionOrNull()
        val retryFailure = runCatching { api.sessions(limit = 20, offset = 0) }.exceptionOrNull()

        assertTrue(refreshFailure is AccountApiException)
        assertEquals("HR-AUTH-003", (retryFailure as HermesApiException).errorCode)
        assertTrue(manager.requiresAccountReauthentication())
        assertEquals(1, server.requestCount)
    }

    @Test fun expiredResourceBearerRefreshesAndRetriesTheRead() = runTest {
        val server = serverRule.server
        val store = MemoryAccountStore(AccountSession(
            baseUrl = server.url("/").toString().trimEnd('/'),
            accountId = "account-1",
            installationId = "installation-1",
            installationDisplayName = "Pixel",
            accessToken = "hga_old",
            accessExpiresAt = "2099-01-01T00:00:00Z",
            refreshToken = "hgr_old",
            refreshExpiresAt = "2099-02-01T00:00:00Z",
            selectedDeviceId = "mac-1",
        ))
        val manager = AccountSessionManager(store, AccountApi(testHttpClient(), json))
        val api = HermesRestApi(testHttpClient(), json, manager, testHttpClient())
        server.enqueue(MockResponse.Builder().code(401).body(
            """{"error":{"code":"HR-AUTH-003","message":"expired","retryable":false,"recoveryAction":"sign_in"}}""",
        ).build())
        server.enqueue(MockResponse.Builder().body("""{
            "session":{"accessToken":"hga_new","accessExpiresAt":"2099-01-01T00:00:00Z",
            "refreshToken":"hgr_new","refreshExpiresAt":"2099-02-01T00:00:00Z"}
        }""").build())
        server.enqueue(MockResponse.Builder().body("""{"sessions":[],"total":0}""").build())

        api.sessions(limit = 20, offset = 0)

        assertEquals("Bearer hga_old", server.takeRequest().headers["Authorization"])
        assertEquals("/v2/auth/refresh", server.takeRequest().target)
        assertEquals("Bearer hga_new", server.takeRequest().headers["Authorization"])
        assertFalse(manager.requiresAccountReauthentication())
    }

    @Test fun rejectedWriteMayRefreshButIsNeverReplayed() {
        val server = serverRule.server
        val store = MemoryAccountStore(AccountSession(
            baseUrl = server.url("/").toString().trimEnd('/'),
            accountId = "account-1",
            installationId = "installation-1",
            installationDisplayName = "Pixel",
            accessToken = "hga_old",
            accessExpiresAt = "2099-01-01T00:00:00Z",
            refreshToken = "hgr_old",
            refreshExpiresAt = "2099-02-01T00:00:00Z",
            selectedDeviceId = "mac-1",
        ))
        val manager = AccountSessionManager(store, AccountApi(testHttpClient(), json))
        val client = testHttpClient().newBuilder()
            .addInterceptor(AccountAccessInterceptor({ manager }, json)).build()
        server.enqueue(MockResponse.Builder().code(401).build())
        server.enqueue(MockResponse.Builder().body("""{
            "session":{"accessToken":"hga_new","accessExpiresAt":"2099-01-01T00:00:00Z",
            "refreshToken":"hgr_new","refreshExpiresAt":"2099-02-01T00:00:00Z"}
        }""").build())
        val request = okhttp3.Request.Builder().url(server.url("/write"))
            .header("Authorization", "Bearer hga_old")
            .post(okhttp3.RequestBody.EMPTY).build()

        client.newCall(request).execute().use { assertEquals(401, it.code) }

        assertEquals(2, server.requestCount)
        assertEquals("/write", server.takeRequest().target)
        assertEquals("/v2/auth/refresh", server.takeRequest().target)
        assertEquals("hga_new", manager.session.value?.accessToken)
    }

    @Test fun accountRestInvalidSessionClearsLocalSessionButRecentAuthFailureDoesNot() = runTest {
        val server = serverRule.server
        val accountStore = MemoryAccountStore(
            AccountSession(
                baseUrl = server.url("/").toString().trimEnd('/'),
                accountId = "account-1",
                installationId = "installation-1",
                installationDisplayName = "Pixel",
                accessToken = "hga_current",
                accessExpiresAt = "2099-01-01T00:00:00Z",
                refreshToken = "hgr_current",
                refreshExpiresAt = "2099-02-01T00:00:00Z",
                selectedDeviceId = "mac-1",
            ),
        )
        val manager = AccountSessionManager(accountStore, AccountApi(testHttpClient(), json))
        val accountApi = HermesRestApi(testHttpClient(), json, manager, testHttpClient()) {
            testAccountConnection(server.url("/").toString().trimEnd('/'), "legacy-secret")
        }

        server.enqueue(MockResponse.Builder().code(403).addHeader("Content-Type", "application/json").body(
            """{"error":{"code":"HR-AUTH-006","message":"recent auth required","retryable":false,"recoveryAction":"reauthenticate"}}""",
        ).build())
        val recentAuthFailure = runCatching {
            accountApi.sessions(limit = 20, offset = 0)
        }.exceptionOrNull() as HermesApiException

        assertEquals("HR-AUTH-006", recentAuthFailure.errorCode)
        assertEquals("mac-1", manager.session.value?.selectedDeviceId)
        assertFalse(manager.requiresAccountReauthentication())

        server.enqueue(MockResponse.Builder().code(401).addHeader("Content-Type", "application/json").body(
            """{"error":{"code":"HR-AUTH-004","message":"revoked","retryable":false,"recoveryAction":"sign_in"}}""",
        ).build())
        val revokedFailure = runCatching {
            accountApi.sessions(limit = 20, offset = 0)
        }.exceptionOrNull() as HermesApiException

        assertEquals("HR-AUTH-004", revokedFailure.errorCode)
        assertEquals(null, manager.session.value)
        assertTrue(manager.requiresAccountReauthentication())
        assertEquals(2, server.requestCount)
    }

    @Test fun accountRestDeviceRevocationOnlyRepairsTheRejectedDeviceRoute() = runTest {
        val server = serverRule.server
        val accountStore = MemoryAccountStore(
            AccountSession(
                baseUrl = server.url("/").toString().trimEnd('/'),
                accountId = "account-1",
                installationId = "installation-1",
                installationDisplayName = "Pixel",
                accessToken = "hga_current",
                accessExpiresAt = "2099-01-01T00:00:00Z",
                refreshToken = "hgr_current",
                refreshExpiresAt = "2099-02-01T00:00:00Z",
                selectedDeviceId = "mac-default",
            ),
        )
        val manager = AccountSessionManager(accountStore, AccountApi(testHttpClient(), json))
        val accountApi = HermesRestApi(testHttpClient(), json, manager, testHttpClient()) {
            testAccountConnection(server.url("/").toString().trimEnd('/'), "legacy-secret")
        }
        manager.routeToDevice("mac-history")

        server.enqueue(MockResponse.Builder().code(404).body("not found").build())
        runCatching {
            accountApi.messages("session-1", deviceId = "mac-history")
        }
        assertEquals("mac-default", manager.session.value?.selectedDeviceId)
        assertEquals("mac-history", manager.transportRoutingContext()?.deviceId)

        server.enqueue(MockResponse.Builder().code(404).addHeader("Content-Type", "application/json").body(
            """{"error":{"code":"HR-BIND-011","message":"access revoked","retryable":false,"recoveryAction":"select_device"}}""",
        ).build())
        val historicalFailure = runCatching {
            accountApi.messages("session-1", deviceId = "mac-history")
        }.exceptionOrNull() as HermesApiException

        assertEquals("HR-BIND-011", historicalFailure.errorCode)
        assertEquals("mac-default", manager.session.value?.selectedDeviceId)
        assertEquals("mac-default", manager.transportRoutingContext()?.deviceId)

        server.enqueue(MockResponse.Builder().code(404).addHeader("Content-Type", "application/json").body(
            """{"error":{"code":"HR-BIND-011","message":"access revoked","retryable":false,"recoveryAction":"select_device"}}""",
        ).build())
        val defaultFailure = runCatching {
            accountApi.sessions(limit = 20, offset = 0)
        }.exceptionOrNull() as HermesApiException

        assertEquals("HR-BIND-011", defaultFailure.errorCode)
        assertEquals(null, manager.session.value?.selectedDeviceId)
        assertFalse(manager.requiresAccountReauthentication())
        assertEquals(3, server.requestCount)
    }

    @Test fun signedInAccountWithoutASelectedMacNeverFallsBackUnlessLegacyWasExplicitlyChosen() = runTest {
        val server = serverRule.server
        val accountStore = MemoryAccountStore(
            AccountSession(
                baseUrl = server.url("/").toString().trimEnd('/'),
                accountId = "account-1",
                installationId = "installation-1",
                installationDisplayName = "Pixel",
                accessToken = "hga_current",
                accessExpiresAt = "2099-01-01T00:00:00Z",
                refreshToken = "hgr_current",
                refreshExpiresAt = "2099-02-01T00:00:00Z",
                selectedDeviceId = null,
            ),
        )
        val manager = AccountSessionManager(accountStore, AccountApi(testHttpClient(), json))
        val accountApi = HermesRestApi(testHttpClient(), json, manager, testHttpClient()) {
            testAccountConnection(server.url("/").toString().trimEnd('/'), "legacy-secret")
        }

        val blocked = runCatching {
            accountApi.sessions(limit = 20, offset = 0)
        }.exceptionOrNull() as HermesApiException

        assertEquals("HR-BIND-009", blocked.errorCode)
        assertEquals(0, server.requestCount)

        assertEquals(0, server.requestCount)

    }

    // T1: the cross-profile list tags each session with its true profile and carries
    // profile_totals for group headers. A default-profile session reports is_default_profile.
    @Test fun profileSessions_parses_per_session_profile_and_totals() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body(
            """{"sessions":[
                {"id":"s1","title":"Mine","profile":"personal","cwd":"/home/me/app","archived":false},
                {"id":"s2","title":"Default","is_default_profile":true,"archived":false}
            ],"total":2,"profile_totals":{"personal":1,"default":1},"errors":[]}"""
        ).build())

        val res = api(serverRule.server).profileSessions()
        assertEquals(2, res.sessions.size)
        assertEquals("personal", res.sessions[0].profile)
        // is_default_profile with no explicit profile name still surfaces (normalized downstream).
        assertTrue(res.sessions[1].isDefaultProfile)
        assertEquals(1, res.profileTotals["personal"])

        val recorded = serverRule.server.takeRequest()
        assertTrue(recorded.target.startsWith("/api/profiles/sessions"))
    }

    // T4: the archived cross-profile view requests archived=only on the same endpoint.
    @Test fun profileSessions_archivedOnly_appends_param() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body(
            """{"sessions":[],"total":0,"profile_totals":{},"errors":[]}"""
        ).build())

        api(serverRule.server).profileSessions(archivedOnly = true)

        val recorded = serverRule.server.takeRequest()
        assertTrue(recorded.target.startsWith("/api/profiles/sessions"))
        assertTrue("must request only archived sessions", recorded.target.contains("archived=only"))
    }

    @Test fun status_returns_true_on_200() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("""{"ok":true}""").build())
        assertTrue(api(serverRule.server).status())
    }

    @Test fun setActiveProfile_posts_to_correct_endpoint_with_token_and_name() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("{}").build())

        api(serverRule.server).setActiveProfile("personal")

        val recorded = serverRule.server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.target.startsWith("/api/profiles/active"))
        assertEquals("Bearer secret", recorded.headers["Authorization"])
        val body = recorded.body?.utf8().orEmpty()
        assertTrue("body should contain profile name", body.contains("\"personal\""))
    }

    /**
     * A cron action that fails carries the server's own code out (HG-51).
     *
     * It used to throw `HermesApiException(code, "trigger failed")` with `errorCode` null and the
     * body unread, so the screen had nothing to show but a hardcoded `HR-RPC-001` and the user had
     * nothing to report.
     */
    @Test fun a_refused_cron_trigger_carries_the_servers_stable_code() = runTest {
        serverRule.server.enqueue(
            MockResponse.Builder().code(409).body(
                """{"error":{"code":"HR-BIND-009","message":"Choose which Mac to use before opening this content.","retryable":false,"recoveryAction":"select_device"}}"""
            ).build(),
        )

        val failure = runCatching { api(serverRule.server).triggerCron("job-1") }.exceptionOrNull()

        val error = failure as HermesApiException
        assertEquals(409, error.code)
        assertEquals("HR-BIND-009", error.errorCode)

        val recorded = serverRule.server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.target.startsWith("/api/cron/jobs/job-1/trigger"))
    }

    /**
     * No envelope is the ordinary case for a plain Hermes error page, and it must not be mistaken
     * for a code. `errorCode` stays null so the caller falls back to its own registered code rather
     * than showing the user a scrap of HTML.
     */
    @Test fun a_cron_trigger_failure_without_an_envelope_reports_no_stable_code() = runTest {
        serverRule.server.enqueue(
            MockResponse.Builder().code(404).body("<html>Not Found</html>").build(),
        )

        val failure = runCatching { api(serverRule.server).triggerCron("job-1") }.exceptionOrNull()

        val error = failure as HermesApiException
        assertEquals(404, error.code)
        assertNull(error.errorCode)
    }

    @Test fun a_successful_cron_trigger_raises_nothing() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(200).body("{}").build())

        api(serverRule.server).triggerCron("job-1", profile = "default")

        val recorded = serverRule.server.takeRequest()
        assertTrue(recorded.target.contains("profile=default"))
    }

    private class MemoryAccountStore(private var account: AccountSession?) : AccountSessionStore {
        private var reauthenticationRequired = false
        private var explicitLegacy = false
        override fun clientInstallationId() = "00000000-0000-0000-0000-000000000099"
        override fun loadAccountSession() = account
        override fun saveAccountSession(session: AccountSession) {
            account = session
            reauthenticationRequired = false
        }
        override fun clearAccountSession() { account = null }
        override fun clearAccountSession(requireReauthentication: Boolean, reason: String?) {
            account = null
            reauthenticationRequired = requireReauthentication
            explicitLegacy = false
        }
        override fun accountReauthenticationRequired() = reauthenticationRequired
        override fun setAccountReauthenticationRequired(required: Boolean, reason: String?) {
            reauthenticationRequired = required
        }
        override fun explicitLegacyConnectionSelected() = explicitLegacy
        override fun setExplicitLegacyConnectionSelected(selected: Boolean) {
            explicitLegacy = selected
        }
        override fun loadPendingEmailChallenge(): PendingEmailChallenge? = null
        override fun savePendingEmailChallenge(challenge: PendingEmailChallenge) = Unit
        override fun clearPendingEmailChallenge() = Unit
    }
}
