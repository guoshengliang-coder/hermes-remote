package com.hermes.client.data.network

import app.cash.turbine.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class HermesGatewayClientTest {
    @get:Rule val serverRule = MockWebServerRule()
    private val json = Json { ignoreUnknownKeys = true }
    // A long-lived scope shared by all tests in this class; real Dispatchers.IO threads
    // are fine here because OkHttp itself runs on real threads.
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test fun voiceEndpoint_usesVoiceRouteAndKeepsAccountBearer() = runTest {
        val http = OkHttpClient()
        val client = HermesGatewayClient(http, json, testScope) {
            GatewayWebSocketEndpoint(
                "wss://gateway.example/v2/devices/mac-1/ws",
                bearerToken = "test-account-bearer",
                accountDeviceId = "mac-1",
            )
        }
        try {
            assertEquals(
                GatewayWebSocketEndpoint(
                    "wss://gateway.example/v2/devices/mac-1/voice",
                    bearerToken = "test-account-bearer",
                    accountDeviceId = "mac-1",
                ),
                client.voiceEndpoint(),
            )
        } finally {
            tearDownClient(client, http)
        }
    }

    /**
     * Creates an OkHttpClient and HermesGatewayClient for one test.
     * Call [drainOkHttp] on the returned OkHttpClient before the test ends
     * so MockWebServer's taskRunner queue is empty when the rule's @after fires.
     */
    /** Waits on the real clock for [target] websocket upgrades; runTest's clock is virtual. */
    private suspend fun awaitUpgrades(
        upgrades: java.util.concurrent.atomic.AtomicInteger,
        target: Int,
        timeoutMs: Long = 10_000,
    ) = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (upgrades.get() < target && System.currentTimeMillis() < deadline) Thread.sleep(25)
    }

    private fun makeClientAndHttp(
        server: MockWebServer,
        handshakeTimeoutMs: Long = 20_000L,
    ): Pair<HermesGatewayClient, OkHttpClient> {
        val base = server.url("/api/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder()
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        return HermesGatewayClient(
            okHttp, json, testScope,
            handshakeTimeoutMs = handshakeTimeoutMs,
            wsEndpointProvider = { GatewayWebSocketEndpoint(base) },
        ) to okHttp
    }

    /**
     * Forcibly terminate the OkHttp client so MockWebServer's internal task queues drain.
     * We use cancel() on the WebSocket (immediate TCP close) rather than close() (graceful
     * close handshake) because the MockWebServer rule's after() fires before we can wait for
     * the handshake to complete.
     */
    private fun tearDownClient(client: HermesGatewayClient, okHttp: OkHttpClient) {
        // Cancel (force-close) rather than graceful close so TCP sockets shut immediately.
        client.cancelNow()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        okHttp.connectionPool.evictAll()
    }


    @Test fun workspace_move_refuses_a_socket_ready_for_another_mac() = runTest {
        withContext(Dispatchers.IO) {
            val writes = java.util.concurrent.atomic.AtomicInteger()
            serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("session.workspace.move")) writes.incrementAndGet()
                }
            }).build())
            val http = OkHttpClient()
            val client = HermesGatewayClient(http, json, testScope) {
                GatewayWebSocketEndpoint(
                    serverRule.server.url("/api/ws").toString().replace("http", "ws"),
                    accountDeviceId = "mac-new",
                )
            }
            try {
                client.connect()
                client.archiveBackend()
                try {
                    client.callWorkspaceMove(kotlinx.serialization.json.buildJsonObject {}, "mac-old")
                    org.junit.Assert.fail("wrong Mac must not receive the move")
                } catch (_: GatewayRequestNotSentException) { }
                assertEquals(0, writes.get())
            } finally { tearDownClient(client, http) }
        }
    }

    @Test fun a_detached_send_cannot_write_to_another_account_or_mac() = runTest {
        withContext(Dispatchers.IO) {
            val writes = java.util.concurrent.atomic.AtomicInteger()
            serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("prompt.submit")) writes.incrementAndGet()
                }
            }).build())
            val http = OkHttpClient()
            val client = HermesGatewayClient(http, json, testScope) {
                GatewayWebSocketEndpoint(
                    serverRule.server.url("/api/ws").toString().replace("http", "ws"),
                    accountDeviceId = "mac-current",
                    accountId = "account-current",
                )
            }
            try {
                client.connect()
                client.archiveBackend()
                for (route in listOf(
                    com.hermes.client.data.auth.AccountRoutingContext("account-other", "mac-current"),
                    com.hermes.client.data.auth.AccountRoutingContext("account-current", "mac-other"),
                )) {
                    try {
                        withContext(SendTransportOwner(route) { route }) {
                            client.call("prompt.submit", kotlinx.serialization.json.buildJsonObject {})
                        }
                        org.junit.Assert.fail("wrong route must not receive the prompt")
                    } catch (_: GatewayRequestNotSentException) { }
                }
                assertEquals(0, writes.get())
            } finally { tearDownClient(client, http) }
        }
    }

    @Test fun archive_mode_is_bound_to_the_handshake_and_old_generations_cannot_write() = runTest {
        withContext(Dispatchers.IO) {
            val mutations = java.util.concurrent.atomic.AtomicInteger()
            val upgrades = java.util.concurrent.atomic.AtomicInteger()
            for (authority in listOf(false, true)) {
                serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        upgrades.incrementAndGet()
                        webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":$authority}}}""")
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("session.archive")) mutations.incrementAndGet()
                    }
                }).build())
            }
            val (client, http) = makeClientAndHttp(serverRule.server)
            try {
                client.connect()
                val before = client.archiveBackend()
                assertEquals(SessionArchiveMode.LEGACY, before.mode)
                client.reconnectNow()
                awaitUpgrades(upgrades, 2)
                val after = client.archiveBackend()
                assertEquals(SessionArchiveMode.AUTHORITY, after.mode)
                assertTrue(after.generation > before.generation)
                try {
                    client.callArchive(before, kotlinx.serialization.json.buildJsonObject {
                        put("session_id", kotlinx.serialization.json.JsonPrimitive("s"))
                        put("archived", kotlinx.serialization.json.JsonPrimitive(true))
                    })
                    org.junit.Assert.fail("stale connection must not write")
                } catch (_: GatewayRequestNotSentException) { }
                assertEquals(0, mutations.get())
            } finally { tearDownClient(client, http) }
        }
    }

    private companion object {
        const val GATEWAY_READY_FRAME =
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}"""
    }

    @Test fun localAccountRepairGateStopsEndpointBackoffUntilExplicitReconnect() = runTest {
        val okHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        var resolutions = 0
        val firstResolution = CompletableDeferred<Unit>()
        val client = HermesGatewayClient(
            okHttp = okHttp,
            json = json,
            scope = testScope,
            backoff = BackoffPolicy(baseMs = 10, maxMs = 10),
        ) {
            resolutions += 1
            firstResolution.complete(Unit)
            throw GatewayEndpointException("account device selection required", retryable = false)
        }
        try {
            client.connect()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { firstResolution.await() }
                kotlinx.coroutines.delay(100)
            }

            assertEquals(1, resolutions)
            assertTrue(client.connectionState.value is ConnectionState.Disconnected)

            client.reconnectNow()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (resolutions < 2) kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(2, resolutions)
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    @Test fun pagedStatusUsesOnlyAdvertisedSocketAndBoundedParameters() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(GATEWAY_READY_FRAME)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val req = json.parseToJsonElement(text).jsonObject
                val id = req["id"]
                val reply = when (req["method"]!!.jsonPrimitive.content) {
                    "client.capabilities" -> """{"project_sessions_paging":true}"""
                    "projects.tree" -> {
                        if (req["params"]!!.jsonObject["profile"]!!.jsonPrimitive.content == "slow") return
                        req["params"].toString()
                    }
                    else -> "{}"
                }
                webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":$reply}""")
            }
        }).build())
        val (client, http) = makeClientAndHttp(serverRule.server)
        try {
            client.connect()
            withContext(Dispatchers.Default) {
                client.call("ping", buildJsonObject {})
                val gen = client.connectionGeneration
                assertEquals(null, client.projectRunSnapshot("p", null, gen - 1))
                val params = client.projectRunSnapshot("p", null, gen)!!.jsonObject
                assertEquals(json.parseToJsonElement("""{"profile":"p","per_project_limit":1,"session_limit":500}"""), params)
                assertEquals(null, kotlinx.coroutines.withTimeoutOrNull(250L) {
                    client.projectRunSnapshot("slow", null, gen)
                })
                assertEquals(gen, client.connectionGeneration)
                client.call("ping", buildJsonObject {})
            }
        } finally {
            tearDownClient(client, http)
        }
    }

    @Test fun call_resolves_with_matching_reply() = runTest {
        // Server sends gateway.ready on open, then echoes a result for whatever id the client sent.
        serverRule.server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        // Send gateway.ready so the client's readyGate is lifted before call().
                        webSocket.send(GATEWAY_READY_FRAME)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val id = json.parseToJsonElement(text).jsonObject["id"]!!.jsonPrimitive.content
                        webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":{"pong":true}}""")
                    }
                }
            ).build()
        )

        val (client, okHttp) = makeClientAndHttp(serverRule.server)
        try {
            client.connect()
            // OkHttp WebSocket runs on real threads — use real time via Dispatchers.Default
            val result = withContext(Dispatchers.Default) {
                withTimeout(5_000) { client.call("ping", buildJsonObject {}) }
            }
            assertEquals("true", result.jsonObject["pong"]!!.jsonPrimitive.content)
            val upgrade = serverRule.server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/api/ws", upgrade.target)
            assertEquals(null, upgrade.headers["X-Hermes-Session-Token"])
            assertTrue(upgrade.headers["X-Hermes-Connection-Id"].orEmpty().matches(
                Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"),
            ))
            assertFalse(upgrade.target.contains("token="))
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    @Test fun oldCloseCannotPoisonNewReadyGateOrRpc() = runTest {
        repeat(2) {
            serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(GATEWAY_READY_FRAME)
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val id = json.parseToJsonElement(text).jsonObject["id"]!!.jsonPrimitive.content
                    webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":{"pong":true}}""")
                }
            }).build())
        }
        val base = serverRule.server.url("/api/ws").toString().replace("http", "ws")
        val http = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val client = object : HermesGatewayClient(http, json, testScope,
            wsEndpointProvider = { GatewayWebSocketEndpoint(base) }) {
            fun deliverOldClose() = super.onSocketClosed(1, "old account authorization changed", retry = false,
                closeCode = 4403)
        }
        val checked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val pauseOnce = AtomicBoolean(true)
        client.lifecycleSeam = { name ->
            if (name == "close:after-generation-check" && pauseOnce.compareAndSet(true, false)) {
                checked.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            }
        }
        try {
            client.connect()
            withContext(Dispatchers.IO) {
                withTimeout(5_000) {
                    while (client.connectionState.value != ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            val closeFailure = AtomicReference<Throwable?>(null)
            val oldClose = Thread {
                try { client.deliverOldClose() } catch (error: Throwable) { closeFailure.set(error) }
            }
            oldClose.start()
            assertTrue(checked.await(5, TimeUnit.SECONDS))
            client.reconnectNow()
            withContext(Dispatchers.IO) {
                withTimeout(5_000) {
                    while (!client.connectionSnapshot().contains("gen=2") ||
                        client.connectionState.value != ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            resume.countDown()
            oldClose.join(5_000)
            assertFalse(oldClose.isAlive)
            assertEquals(null, closeFailure.get())
            val result = withContext(Dispatchers.Default) {
                withTimeout(5_000) { client.call("ping", buildJsonObject {}) }
            }
            assertEquals("true", result.jsonObject["pong"]!!.jsonPrimitive.content)
            assertEquals(ConnectionState.Connected, client.connectionState.value)
        } finally {
            resume.countDown()
            tearDownClient(client, http)
        }
    }

    @Test fun account_websocket_sends_bearer_without_legacy_header_or_query_token() = runTest {
        serverRule.server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(GATEWAY_READY_FRAME)
                    }
                },
            ).build(),
        )
        val base = serverRule.server.url("/v2/devices/mac-1/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder()
            .readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("Cookie", "legacy-dashboard=session")
                        .header("X-Test-Client", "legacy")
                        .build(),
                )
            }
            .build()
        val accountOkHttp = OkHttpClient.Builder()
            .readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("X-Test-Client", "account")
                        .build(),
                )
            }
            .build()
        val client = HermesGatewayClient(okHttp, json, testScope, accountOkHttp = accountOkHttp) {
            GatewayWebSocketEndpoint(base, bearerToken = "hga_secret")
        }
        try {
            client.connect()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (client.connectionState.value !is ConnectionState.Connected) {
                        kotlinx.coroutines.delay(10)
                    }
                }
            }
            val upgrade = serverRule.server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("Bearer hga_secret", upgrade.headers["Authorization"])
            assertEquals(null, upgrade.headers["X-Hermes-Session-Token"])
            assertEquals(null, upgrade.headers["Cookie"])
            assertEquals("account", upgrade.headers["X-Test-Client"])
            assertFalse(upgrade.target.contains("token="))
        } finally {
            tearDownClient(client, okHttp)
            accountOkHttp.dispatcher.executorService.shutdown()
            accountOkHttp.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
            accountOkHttp.connectionPool.evictAll()
        }
    }

    @Test fun terminalAccountHandshakeRejectionStopsBackoffAndReportsTheStatus() = runTest {
        assertTrue(isTerminalAccountHandshakeStatus(401))
        assertTrue(isTerminalAccountHandshakeStatus(404))
        assertFalse(isTerminalAccountHandshakeStatus(403))
        assertFalse(isTerminalAccountHandshakeStatus(null))

        serverRule.server.enqueue(MockResponse.Builder().code(401).build())
        val base = serverRule.server.url("/v2/devices/mac-1/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val accountOkHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val rejected = CompletableDeferred<Pair<Int, String?>>()
        val client = HermesGatewayClient(
            okHttp = okHttp,
            json = json,
            scope = testScope,
            backoff = BackoffPolicy(baseMs = 10, maxMs = 10),
            accountOkHttp = accountOkHttp,
            onAccountHandshakeRejected = { status, deviceId -> rejected.complete(status to deviceId) },
        ) {
            GatewayWebSocketEndpoint(
                base,
                bearerToken = "hga_revoked",
                accountDeviceId = "mac-1",
            )
        }
        try {
            client.connect()
            val status = withContext(Dispatchers.Default) {
                withTimeout(5_000) { rejected.await() }
            }
            assertEquals(401 to "mac-1", status)
            withContext(Dispatchers.Default) { kotlinx.coroutines.delay(100) }
            assertEquals(ConnectionState.Disconnected, client.connectionState.value)
            assertEquals(1, serverRule.server.requestCount)
        } finally {
            tearDownClient(client, okHttp)
            accountOkHttp.dispatcher.executorService.shutdown()
            accountOkHttp.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
            accountOkHttp.connectionPool.evictAll()
        }
    }

    @Test fun accountHandshakeRetriesOnlyOnceWithRecoveredBearer() = runTest {
        val server = serverRule.server
        repeat(2) { server.enqueue(MockResponse.Builder().code(401).build()) }
        val base = server.url("/v2/devices/mac-1/ws").toString().replace("http", "ws")
        val transport = OkHttpClient()
        val recovered = java.util.concurrent.atomic.AtomicBoolean()
        val client = HermesGatewayClient(
            okHttp = transport,
            json = json,
            scope = testScope,
            accountOkHttp = transport,
            recoverAccountHandshake = { status, endpoint ->
                assertEquals(401, status)
                assertEquals("hga_old", endpoint.bearerToken)
                assertTrue(recovered.compareAndSet(false, true))
                true
            },
        ) {
            GatewayWebSocketEndpoint(base, if (recovered.get()) "hga_new" else "hga_old", "mac-1")
        }
        try {
            client.connect()
            withContext(Dispatchers.Default) {
                assertEquals("Bearer hga_old", server.takeRequest(5, TimeUnit.SECONDS)?.headers?.get("Authorization"))
                assertEquals("Bearer hga_new", server.takeRequest(5, TimeUnit.SECONDS)?.headers?.get("Authorization"))
                withTimeout(5_000) {
                    client.connectionState.first { it == ConnectionState.Disconnected }
                }
                kotlinx.coroutines.delay(100)
            }
            assertEquals(2, server.requestCount)
        } finally {
            tearDownClient(client, transport)
        }
    }

    @Test fun oldBackoffCannotSupersedeAManualRecoveryAfterPassingItsFirstGuard() = runTest {
        serverRule.server.enqueue(MockResponse.Builder().code(503).build())
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(GATEWAY_READY_FRAME) }
        }).build())
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val paused = AtomicBoolean()
        val http = OkHttpClient.Builder().readTimeout(2, TimeUnit.SECONDS).build()
        val endpoint = serverRule.server.url("/api/ws").toString().replace("http", "ws")
        val client = HermesGatewayClient(http, json, testScope, backoff = BackoffPolicy(baseMs = 10, maxMs = 10)) {
            GatewayWebSocketEndpoint(endpoint)
        }
        client.lifecycleSeam = { name ->
            if (name == "reconnect:after-guard" && paused.compareAndSet(false, true)) {
                reached.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        try {
            client.connect()
            withContext(Dispatchers.IO) { assertTrue(reached.await(5, TimeUnit.SECONDS)) }
            assertTrue(client.recoverIfNeeded(ConnectionRecoveryTrigger.MANUAL))
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (client.connectionState.value !is ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            release.countDown()
            withContext(Dispatchers.IO) { Thread.sleep(150) }
            assertEquals("the stale callback must not open a third socket", 2, serverRule.server.requestCount)
            assertTrue(client.connectionSnapshot(), client.connectionState.value is ConnectionState.Connected)
        } finally { release.countDown(); tearDownClient(client, http) }
    }

    @Test fun ordinary503RetriesReResolveTheEndpointAndRecoverWithoutRestart() = runTest {
        repeat(3) { serverRule.server.enqueue(MockResponse.Builder().code(503).build()) }
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(GATEWAY_READY_FRAME) }
        }).build())
        val http = OkHttpClient.Builder().readTimeout(2, TimeUnit.SECONDS).build()
        val resolutions = java.util.concurrent.atomic.AtomicInteger()
        val endpoint = serverRule.server.url("/v2/devices/mac-1/ws").toString().replace("http", "ws")
        val client = HermesGatewayClient(http, json, testScope,
            backoff = BackoffPolicy(baseMs = 10, maxMs = 20), accountOkHttp = http) {
            resolutions.incrementAndGet()
            GatewayWebSocketEndpoint(endpoint, "fixture-bearer", "mac-1")
        }
        try {
            client.connect()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (client.connectionState.value !is ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(4, resolutions.get())
            assertEquals(4, serverRule.server.requestCount)
            val ids = (1..4).map { serverRule.server.takeRequest().headers["X-Hermes-Connection-Id"] }
            assertEquals(4, ids.toSet().size)
        } finally { tearDownClient(client, http) }
    }

    @Test fun accountAuthorizationCloseGetsOnlyOneClassificationReconnect() = runTest {
        serverRule.server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(GATEWAY_READY_FRAME)
                        webSocket.close(4403, "account authorization changed")
                    }
                },
            ).build(),
        )
        // A transiently failed classification handshake must stop here rather than starting an
        // unbounded authorization-retry loop. Foreground/manual recovery can initiate a new cycle.
        serverRule.server.enqueue(MockResponse.Builder().code(503).build())
        val base = serverRule.server.url("/v2/devices/mac-1/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val accountOkHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val rejected = java.util.concurrent.CopyOnWriteArrayList<Pair<Int, String?>>()
        val client = HermesGatewayClient(
            okHttp = okHttp,
            json = json,
            scope = testScope,
            backoff = BackoffPolicy(baseMs = 10, maxMs = 10),
            accountOkHttp = accountOkHttp,
            onAccountHandshakeRejected = { status, deviceId -> rejected += status to deviceId },
        ) {
            GatewayWebSocketEndpoint(
                base,
                bearerToken = "hga_access",
                accountDeviceId = "mac-1",
            )
        }
        try {
            client.connect()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (serverRule.server.requestCount < 2 ||
                        client.connectionState.value != ConnectionState.Disconnected
                    ) {
                        kotlinx.coroutines.delay(10)
                    }
                }
                kotlinx.coroutines.delay(100)
            }

            assertEquals(2, serverRule.server.requestCount)
            assertTrue(rejected.isEmpty())
            // A later, verified foreground health success owns a NEW recovery cycle.
            serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(GATEWAY_READY_FRAME) }
            }).build())
            assertTrue(client.recoverIfNeeded(ConnectionRecoveryTrigger.HEALTH_RECOVERED))
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    while (client.connectionState.value !is ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(3, serverRule.server.requestCount)
            assertFalse("a healthy socket must not be replaced", client.recoverIfNeeded(ConnectionRecoveryTrigger.MANUAL))
            assertEquals(3, serverRule.server.requestCount)
        } finally {
            tearDownClient(client, okHttp)
            accountOkHttp.dispatcher.executorService.shutdown()
            accountOkHttp.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
            accountOkHttp.connectionPool.evictAll()
        }
    }

    @Test fun staleAuthorizationCloseCannotStopOrdinaryFailureOnNewGeneration() = runTest {
        val firstServerSocket = AtomicReference<WebSocket>()
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                firstServerSocket.set(webSocket)
                webSocket.send(GATEWAY_READY_FRAME)
            }
        }).build())
        serverRule.server.enqueue(MockResponse.Builder().code(503).build())
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(GATEWAY_READY_FRAME)
            }
        }).build())
        val base = serverRule.server.url("/v2/devices/mac-1/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val secondRequest = CountDownLatch(1)
        val releaseSecondRequest = CountDownLatch(1)
        val accountRequests = java.util.concurrent.atomic.AtomicInteger()
        val accountOkHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).addInterceptor { chain ->
            if (accountRequests.incrementAndGet() == 2) {
                secondRequest.countDown()
                check(releaseSecondRequest.await(5, TimeUnit.SECONDS))
            }
            chain.proceed(chain.request())
        }.build()
        val checked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val decided = CountDownLatch(1)
        val client = HermesGatewayClient(okHttp, json, testScope,
            backoff = BackoffPolicy(baseMs = 10, maxMs = 10), accountOkHttp = accountOkHttp) {
            GatewayWebSocketEndpoint(base, bearerToken = "hga_access", accountDeviceId = "mac-1")
        }
        client.lifecycleSeam = { name ->
            when (name) {
                "closed:after-generation-check" -> {
                    checked.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                }
                "closed:after-classification-decision" -> decided.countDown()
            }
        }
        try {
            client.connect()
            withContext(Dispatchers.IO) {
                withTimeout(5_000) {
                    while (client.connectionState.value != ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            firstServerSocket.get().close(4403, "account authorization changed")
            assertTrue(checked.await(5, TimeUnit.SECONDS))
            client.reconnectNow()
            assertTrue(secondRequest.await(5, TimeUnit.SECONDS))
            resume.countDown()
            assertTrue(decided.await(5, TimeUnit.SECONDS))
            releaseSecondRequest.countDown()
            withContext(Dispatchers.IO) {
                withTimeout(5_000) {
                    while (serverRule.server.requestCount < 3 ||
                        client.connectionState.value != ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(3, serverRule.server.requestCount)
        } finally {
            resume.countDown()
            releaseSecondRequest.countDown()
            tearDownClient(client, okHttp)
            accountOkHttp.dispatcher.executorService.shutdown()
            accountOkHttp.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
            accountOkHttp.connectionPool.evictAll()
        }
    }

    @Test fun call_times_out_when_gateway_never_replies() = runTest {
        serverRule.server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(GATEWAY_READY_FRAME)
                    }
                },
            ).build(),
        )
        val base = serverRule.server.url("/api/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val client = HermesGatewayClient(
            okHttp = okHttp,
            json = json,
            scope = testScope,
            rpcTimeoutMs = 100,
        ) { GatewayWebSocketEndpoint(base) }
        try {
            client.connect()
            val error = withContext(Dispatchers.Default) {
                runCatching { withTimeout(5_000) { client.call("never-replies", buildJsonObject {}) } }
                    .exceptionOrNull()
            }
            assertTrue(error is GatewayResponseTimeoutException)
            assertEquals("gateway response timeout", error?.message)
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    @Test fun timed_out_rpc_replaces_a_silent_socket_without_replaying_the_request() = runTest {
        val sentCreates = java.util.concurrent.atomic.AtomicInteger(0)
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(GATEWAY_READY_FRAME)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (json.parseToJsonElement(text).jsonObject["method"]?.jsonPrimitive?.content == "session.create") {
                    sentCreates.incrementAndGet()
                }
            }
        }).build())
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(GATEWAY_READY_FRAME)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val request = json.parseToJsonElement(text).jsonObject
                if (request["method"]?.jsonPrimitive?.content == "session.create") sentCreates.incrementAndGet()
                val id = request["id"]?.jsonPrimitive?.content ?: return
                webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":{"pong":true}}""")
            }
        }).build())
        val base = serverRule.server.url("/api/ws").toString().replace("http", "ws")
        val okHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val client = HermesGatewayClient(okHttp, json, testScope, rpcTimeoutMs = 100) {
            GatewayWebSocketEndpoint(base)
        }
        try {
            client.connect()
            val failure = withContext(Dispatchers.Default) {
                runCatching { client.call("session.create", buildJsonObject {}) }.exceptionOrNull()
            }
            assertTrue(failure is GatewayResponseTimeoutException)
            val next = withContext(Dispatchers.Default) {
                withTimeout(5_000) { client.call("ping", buildJsonObject {}) }
            }
            assertTrue(next.jsonObject["pong"]!!.jsonPrimitive.content.toBoolean())
            assertEquals("a timed-out create must never be sent again", 1, sentCreates.get())
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    @Test fun emits_gateway_ready_and_flips_connected() = runTest {
        serverRule.server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(GATEWAY_READY_FRAME)
                    }
                }
            ).build()
        )

        val (client, okHttp) = makeClientAndHttp(serverRule.server)
        try {
            withContext(Dispatchers.Default) {
                client.events.test {
                    client.connect()
                    val event = withTimeout(5_000) { awaitItem() }
                    assertEquals("gateway.ready", event.type)
                    assertEquals(ConnectionState.Connected, client.connectionState.value)
                    cancelAndIgnoreRemainingEvents()
                }
            }
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    /**
     * Asserts that connectionState is Connecting after the socket opens but BEFORE
     * gateway.ready is delivered, and Connected only after gateway.ready arrives.
     */
    @Test fun state_is_connecting_until_gateway_ready_received() = runTest {
        // Gate that signals the test once the socket has opened server-side.
        val socketOpened = CompletableDeferred<WebSocket>()

        serverRule.server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        socketOpened.complete(webSocket)
                        // Do NOT send gateway.ready yet — wait for the test to release.
                    }
                }
            ).build()
        )

        val (client, okHttp) = makeClientAndHttp(serverRule.server)
        try {
            withContext(Dispatchers.Default) {
                client.connect()

                // Wait until the server-side socket is open.
                val serverWs = withTimeout(5_000) { socketOpened.await() }

                // State must be Connecting (not Connected) before gateway.ready.
                assertEquals(ConnectionState.Connecting, client.connectionState.value)

                // Now deliver gateway.ready from the server.
                serverWs.send(GATEWAY_READY_FRAME)

                // Poll until Connected (the message is dispatched on OkHttp's IO thread).
                withTimeout(5_000) {
                    while (client.connectionState.value != ConnectionState.Connected) {
                        kotlinx.coroutines.delay(10)
                    }
                }
                assertEquals(ConnectionState.Connected, client.connectionState.value)
            }
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    @Test fun lateReadyCannotReopenAWatchdogClosedGeneration() = runTest {
        val opened = CountDownLatch(1)
        val serverSocket = AtomicReference<WebSocket>()
        val readyProcessed = CountDownLatch(1)
        serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                serverSocket.set(webSocket)
                opened.countDown()
            }
        }).build())
        val base = serverRule.server.url("/api/ws").toString().replace("http", "ws")
        val http = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val client = object : HermesGatewayClient(http, json, testScope,
            backoff = BackoffPolicy(baseMs = 10_000, maxMs = 10_000),
            wsEndpointProvider = { GatewayWebSocketEndpoint(base) }) {
            fun failCurrentGeneration() = super.onSocketClosed(1, "gateway handshake timeout", true, null)
        }
        client.lifecycleSeam = { name ->
            if (name == "ready:after-closed-guard") readyProcessed.countDown()
        }
        try {
            client.connect()
            assertTrue(opened.await(5, TimeUnit.SECONDS))
            client.failCurrentGeneration()
            assertEquals(ConnectionState.Reconnecting, client.connectionState.value)
            serverSocket.get().send(GATEWAY_READY_FRAME)
            assertTrue(readyProcessed.await(5, TimeUnit.SECONDS))
            val failure = withContext(Dispatchers.IO) {
                runCatching { client.call("ping", buildJsonObject {}) }.exceptionOrNull()
            }
            assertTrue(failure is GatewayRpcException)
            assertEquals(ConnectionState.Reconnecting, client.connectionState.value)
        } finally {
            tearDownClient(client, http)
        }
    }

    @Test fun connect_after_an_idle_close_opens_a_fresh_socket_without_manual_retry() = runTest {
        repeat(2) {
            serverRule.server.enqueue(
                MockResponse.Builder().webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(GATEWAY_READY_FRAME)
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }
                    },
                ).build(),
            )
        }
        val (client, okHttp) = makeClientAndHttp(serverRule.server)
        try {
            withContext(Dispatchers.Default) {
                client.connect()
                withTimeout(5_000) {
                    while (client.connectionState.value != ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
                client.close()
                assertEquals(ConnectionState.Disconnected, client.connectionState.value)

                // This is the foreground coordinator path. connect(), not reconnectNow(), must
                // clear the intentional-close latch and establish a new socket.
                client.connect()
                withTimeout(5_000) {
                    while (client.connectionState.value != ConnectionState.Connected) kotlinx.coroutines.delay(10)
                }
                assertEquals(2, serverRule.server.requestCount)
            }
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    /**
     * Regression for HG-19. A socket that upgrades but never sends `gateway.ready` used to leave
     * the client on Connecting forever: the only exits were the ready frame and the socket dying,
     * and this socket did neither. On a real device that meant 「正在连接 Relay…」 until the app was
     * force-stopped, while every RPC failed on its own 15s timeout and REST health stayed green.
     */
    @Test fun a_socket_that_never_says_ready_is_torn_down_and_retried() = runTest {
        val upgrades = java.util.concurrent.atomic.AtomicInteger(0)
        val silent = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // Upgrade and then say nothing at all — no gateway.ready, no close.
                upgrades.incrementAndGet()
            }
        }
        repeat(2) {
            serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(silent).build())
        }
        val (client, okHttp) = makeClientAndHttp(serverRule.server, handshakeTimeoutMs = 300)
        try {
            client.connect()
            // The watchdog must fire and the backoff must open a SECOND socket without help.
            // Real clock, not runTest's virtual one: the work being waited on is OkHttp's.
            awaitUpgrades(upgrades, 2)
            assertTrue("a stalled handshake must be retried, not waited on forever", upgrades.get() >= 2)
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    /**
     * The watchdog cancels the socket AND reports it closed, so OkHttp's onFailure for that
     * cancellation arrives second. Without the per-generation guard that second report would
     * schedule another backoff reconnect, leaving two live sockets that the generation check only
     * shadows and never closes.
     */
    @Test fun one_stalled_socket_produces_exactly_one_retry() = runTest {
        val upgrades = java.util.concurrent.atomic.AtomicInteger(0)
        val silent = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { upgrades.incrementAndGet() }
        }
        repeat(4) {
            serverRule.server.enqueue(MockResponse.Builder().webSocketUpgrade(silent).build())
        }
        val (client, okHttp) = makeClientAndHttp(serverRule.server, handshakeTimeoutMs = 300)
        try {
            client.connect()
            awaitUpgrades(upgrades, 2)
            // Give any duplicate reconnect the same window the legitimate one had.
            withContext(Dispatchers.IO) { Thread.sleep(400) }
            assertTrue(
                "one stalled socket must yield one retry, not a pair (got ${upgrades.get()} upgrades)",
                upgrades.get() <= 3,
            )
        } finally {
            tearDownClient(client, okHttp)
        }
    }

    @Test fun a_closed_readiness_gate_proves_the_prompt_was_not_sent() = runTest {
        val (client, http) = makeClientAndHttp(serverRule.server)
        try {
            client.cancelNow()
            val failure = runCatching { client.call("prompt.submit", buildJsonObject {}) }.exceptionOrNull()
            assertTrue(failure is GatewayRequestNotSentException)
            assertEquals(0, serverRule.server.requestCount)
        } finally {
            tearDownClient(client, http)
        }
    }

}
