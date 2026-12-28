package com.hermes.client.data.network

import com.hermes.client.data.auth.AccountConnection
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountTransportMode
import com.hermes.client.data.auth.AccountDeviceRouteMode
import com.hermes.client.data.auth.normalizeGatewayBaseUrl
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import java.util.concurrent.TimeUnit
import java.io.File

class HermesApiException(
    val code: Int,
    message: String,
    /** Stable structured account error, when the response follows the shared error envelope. */
    val errorCode: String? = null,
    val correlationId: String? = null,
) : Exception(message)
data class UploadedArtifact(val path: String, val name: String, val sizeBytes: Long)

/** Result of the lightweight startup/settings status probe. */
sealed interface GatewayProbeResult {
    data object Reachable : GatewayProbeResult
    data class Unauthorized(val statusCode: Int) : GatewayProbeResult
    data class AccountDeviceUnavailable(val errorCode: String) : GatewayProbeResult
    data class ServerFailure(val statusCode: Int, val errorCode: String? = null) : GatewayProbeResult
    data class InvalidEndpoint(val statusCode: Int) : GatewayProbeResult
    data class Unreachable(val cause: String?) : GatewayProbeResult
}

/** Same key for local task filtering and authenticated transfers. Never resolves credentials. */
internal fun com.hermes.client.data.auth.AccountSession.downloadOwnerKey(device: String): String =
    "account:${baseUrl.trimEnd('/')}#$accountId#$installationId#$device"

class HermesRestApi(
    private val okHttp: OkHttpClient,
    private val json: Json,
    private val accountSessionManager: AccountSessionManager? = null,
    private val accountOkHttp: OkHttpClient? = null,
    private val routedRestRecoverySignal: RoutedRestRecoverySignal = RoutedRestRecoverySignal(),
    private val connectionProvider: suspend () -> AccountConnection? = { null },
) {
    private data class RestRequestContext(
        val deviceId: String?,
        val originalPath: String,
        val connectorRouted: Boolean,
    )

    private val sessionPages = SessionPages()

    internal fun clearSessionPages() = sessionPages.reset()

    private val accountRestOkHttp = (accountOkHttp ?: okHttp).newBuilder()
        .addInterceptor { chain ->
            interceptRest(chain)
        }
        .addInterceptor(AccountAccessInterceptor({ accountSessionManager }, json))
        .build()

    private fun interceptRest(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        val bearer = request.header("Authorization")?.removePrefix("Bearer ")
        val requestLogin = request.tag(AccountRequestLogin::class.java)?.value ?: bearer?.let { accountSessionManager?.requestLogin(it) }
        val response = chain.proceed(request)
        val context = request.tag(RestRequestContext::class.java)
        val accountRequest = request.header("Authorization")?.startsWith("Bearer ") == true
        val validated = response.code == 304 && request.header("If-None-Match")?.let { it == response.header("ETag") } == true
        if (accountRequest && context != null && !response.isSuccessful && !validated) {
            val stableCode = runCatching {
                json.decodeFromString<AccountErrorEnvelopeDto>(
                    response.peekBody(16L * 1_024L).string(),
                ).error.code
            }.getOrNull()
            if (stableCode == "HR-BIND-011" && requestLogin != null) {
                accountSessionManager?.handleDeviceRejection(requestLogin, context.deviceId)
            }
        }
        if ((response.isSuccessful || validated) && context?.connectorRouted == true && context.originalPath != "/api/status") {
            routedRestRecoverySignal.reportSuccess()
        }
        return response
    }

    private companion object {
        const val REST_TIMEOUT_SECONDS = 20L
        /** A quiet poll is only worth a line once it stops being quick. */
        const val SLOW_REQUEST_MS = 1_000L

        /**
         * Refreshes whose quick, successful outcome says nothing the rest of the log does not.
         * They were 70 of the 500 buffered entries in the HG-27 report, competing for a byte
         * budget with the lines that explain a failure.
         *
         * `/api/status` is deliberately NOT here. "REST kept answering 200 while the socket was
         * wedged" is the contrast that made HG-27 diagnosable, and once the health monitor stops
         * re-reporting an unchanged state it is the only line still carrying it.
         */
        val QUIET_PATH_PREFIXES = listOf(
            "/api/mobile/events",
            "/api/profiles/sessions",
            "/api/messaging/platforms",
        )
        /**
         * Attachment-upload budgets, stated in the order they must bind: connect < write = read < call.
         *
         * [restCall] gives every REST GET a 20s whole-call deadline, but the shared client leaves
         * OkHttp's 10s connect and 10s write defaults in place. An upload that declared a
         * 10-minute budget while a 10-second default killed the body write is how the HG-161
         * attachment send died 10.0s after `submit …` without an outcome line anywhere: the two
         * bounds disagreed by two orders of magnitude, and the tighter one was accidental. State
         * all four, so whatever fires is the bound we chose. A stalled VPN write then costs two
         * minutes and says so, instead of ten seconds and silence.
         *
         * Read is stated too because the shared client's `readTimeout(0)` — there for the
         * long-lived WebSocket — is inherited here otherwise. An upload that had stated connect,
         * write and call still died of `SocketTimeoutException: timeout` at 10040ms on 0.1.170
         * over wifi+vpn (HG-208), so the read budget is no longer left to inheritance: waiting for
         * the gateway's answer gets the same two minutes the body write gets, and the call budget
         * above it stays the backstop.
         */
        const val UPLOAD_CONNECT_TIMEOUT_SECONDS = 30L
        const val UPLOAD_WRITE_TIMEOUT_SECONDS = 120L
        const val UPLOAD_READ_TIMEOUT_SECONDS = 120L
        const val UPLOAD_CALL_TIMEOUT_MINUTES = 10L
        /** Covers the Connector's 45s congestion grace plus reconnection/transport margin. */
        const val ARTIFACT_READ_IDLE_TIMEOUT_SECONDS = 75L
        const val CONNECTION_TEST_TIMEOUT_SECONDS = 12L
        /** The contract report is a cached, tiny JSON body; anything slower is a stalled tunnel. */
        const val CONTRACT_TIMEOUT_SECONDS = 5L
    }

    private suspend fun accountConnection(deviceId: String? = null): AccountConnection? =
        if (accountSessionManager != null) accountSessionManager.connection(deviceId) else connectionProvider()

    private suspend fun builder(path: String, deviceIdOverride: String? = null, sendOwner: SendTransportOwner? = null): Request.Builder {
        if (path.startsWith("/api/mobile/events")) {
            val control = accountSessionManager?.accountControlConnection()
            val direct = if (accountSessionManager == null) connectionProvider() else null
            val base = control?.baseUrl ?: direct?.baseUrl
            val bearer = control?.bearer ?: direct?.bearer
            if (base != null && bearer != null) return Request.Builder()
                .url("${base.trimEnd('/')}$path").header("Authorization", "Bearer $bearer")
                .tag(RestRequestContext::class.java, RestRequestContext(null, path, false))
                .tag(AccountRequestLogin::class.java, control?.login?.let(::AccountRequestLogin))
        } else {
            accountConnection(deviceIdOverride)?.let { account ->
                if (sendOwner != null && (!sendOwner.isCurrent() || account.accountId != sendOwner.route.accountId ||
                    account.deviceId != sendOwner.route.deviceId)
                ) throw GatewayRequestNotSentException("send route changed")
                com.hermes.client.data.diagnostics.DebugLog.setTokenToRedact(account.bearer)
                val routedPath = if (path.startsWith("/api/") && account.deviceRouteMode == AccountDeviceRouteMode.EXPLICIT_DEVICE) {
                    val device = java.net.URLEncoder.encode(account.deviceId, Charsets.UTF_8.name()).replace("+", "%20")
                    "/v2/devices/$device/api/${path.removePrefix("/api/")}"
                } else path
                return Request.Builder().url("${account.baseUrl.trimEnd('/')}$routedPath")
                    .tag(SessionPages.Owner::class.java, SessionPages.Owner(
                        account.baseUrl, account.accountId, account.login, account.deviceId, account.deviceRouteMode.name,
                    ))
                    .header("Authorization", "Bearer ${account.bearer}")
                    .tag(RestRequestContext::class.java, RestRequestContext(account.deviceId, path, path.startsWith("/api/")))
                    .tag(AccountRequestLogin::class.java, account.login?.let(::AccountRequestLogin))
            }
        }
        if (accountSessionManager?.transportMode() == AccountTransportMode.DEVICE_SELECTION_REQUIRED) {
            throw HermesApiException(409, "HR-BIND-009", errorCode = "HR-BIND-009")
        }
        throw HermesApiException(401, "HR-AUTH-003", errorCode = "HR-AUTH-003")
    }

    private fun clientFor(request: Request): OkHttpClient = accountRestOkHttp

    /** The shared clients have no REST-wide deadline; every REST call gets one here. */
    private fun restCall(request: Request): Call = clientFor(request).newCall(request).apply {
        timeout().timeout(REST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    /** High-frequency polls whose successful, fast outcome carries no information. */
    private fun isQuietPath(path: String): Boolean =
        QUIET_PATH_PREFIXES.any { path.startsWith(it) }

    /**
     * One log line per call instead of two, and none at all for a quiet poll.
     *
     * The inbox poll runs every two seconds while the app is foregrounded, so the old
     * request-then-response pair was writing roughly a line a second of "nothing happened" — which
     * pushed a 500-entry buffer out in about eight minutes and made the shared log cover less time
     * than it takes a user to reach Settings after hitting a bug. A poll that returns quickly and
     * successfully says nothing the lifecycle channel does not already say when it dispatches what
     * the poll found, so it is dropped; a slow or failing one is still recorded.
     *
     * Transport failures are now logged too. Previously a timed-out call left only the opening
     * line and no outcome at all, which reads exactly like a request that never returned.
     */
    private suspend fun getRaw(
        path: String,
        deviceIdOverride: String? = null,
        timeoutSeconds: Long = REST_TIMEOUT_SECONDS,
        owner: SendTransportOwner? = null,
        validation: SessionValidation? = null,
    ): String = withContext(Dispatchers.IO) {
        val timing = kotlin.coroutines.coroutineContext[com.hermes.client.data.diagnostics.StartupTiming]
        val request = builder(path, deviceIdOverride, owner).get()
            .tag(com.hermes.client.data.diagnostics.StartupTiming::class.java, timing).build()
        val scope = request.tag(SessionPages.Owner::class.java)
        val read = if (validation != null && scope != null) sessionPages.begin(scope, path, validation) else null
        val tag = read?.previous?.tag
        val conditional = if (tag == null) request else request.newBuilder().header("If-None-Match", tag).build()
        try {
            readRaw(conditional, path, timeoutSeconds, read)
        } catch (failure: HermesApiException) {
            if (failure.code != 304 || validation == null) throw failure
            readRaw(request, path, timeoutSeconds, null)
        }
    }

    private suspend fun readRaw(
        request: Request, path: String, timeoutSeconds: Long, read: SessionPages.Read?,
    ): String {
        val call = restCall(request)
        // The shared client deliberately has no read timeout because WebSockets are long-lived.
        // A per-call deadline is essential for REST, otherwise a stalled Relay/Connector request
        // leaves a Compose loading screen spinning forever.
        call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
        val startedAt = System.currentTimeMillis()
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    val elapsed = System.currentTimeMillis() - startedAt
                    com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                        "GET $path failed=${error.javaClass.simpleName} (${elapsed}ms) net=${NetworkTransports.current()}"
                    }
                    if (continuation.isActive) continuation.resumeWithException(error)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use { resp ->
                            val elapsed = System.currentTimeMillis() - startedAt
                            val login = request.tag(AccountRequestLogin::class.java)?.value
                            fun checkOwner() {
                                if (login != null && accountSessionManager?.isRequestLoginCurrent(login) == false) {
                                    throw kotlinx.coroutines.CancellationException("Session owner changed")
                                }
                            }
                            val validator = resp.header("ETag")
                            val cached = read?.previous
                            if (resp.code == 304 && cached?.tag != null && cached.tag == validator) {
                                com.hermes.client.data.diagnostics.DebugLog.log("sync") { "304 headersMs=$elapsed bytes=0" }
                                checkOwner()
                                return@use cached.body
                            }
                            val tag = if (resp.code == 200) read?.headers(validator) else null
                            val body = resp.body?.string().orEmpty()
                            if (resp.code == 200 && read != null) {
                                checkOwner()
                                read.accept(body, tag)
                                com.hermes.client.data.diagnostics.DebugLog.log("sync") {
                                    "200 headersMs=$elapsed totalMs=${System.currentTimeMillis() - startedAt} chars=${body.length}"
                                }
                            }
                            if (!resp.isSuccessful) {
                                val structuredError = runCatching {
                                    json.decodeFromString<AccountErrorEnvelopeDto>(body).error
                                }.getOrNull()
                                val legacyConnectorFailure = resp.code == 502 && body == "{\"error\":\"hermes_unreachable\"}"
                                val correlationId = structuredError?.correlationId?.takeIf {
                                    it.matches(Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))
                                }
                                val stableCode = structuredError?.code
                                    ?: if (legacyConnectorFailure) "HR-CONN-006" else null
                                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                                    "GET $path ← ${resp.code} (${elapsed}ms) code=${stableCode ?: "unknown"} " +
                                        "requestId=${correlationId ?: "none"} · net=${NetworkTransports.current()}"
                                }
                                throw HermesApiException(
                                    code = resp.code,
                                    message = stableCode ?: body.ifBlank { "HTTP ${resp.code}" },
                                    errorCode = stableCode,
                                    correlationId = correlationId,
                                )
                            }
                            if (!isQuietPath(path) || elapsed >= SLOW_REQUEST_MS) {
                                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                                    "GET $path ← ${resp.code} (${elapsed}ms)"
                                }
                            }
                            body
                        }
                        if (continuation.isActive) continuation.resume(text)
                    } catch (failure: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(failure)
                    }
                }
            })
        }
    }

    /**
     * The transcript cache stores the payload rather than the mapped domain objects, so the body
     * has to survive the trip out of [getRaw] — decoding is split off here so that a cached
     * payload and a fresh one go through exactly the same parser (see [TranscriptStore]).
     */
    private suspend inline fun <reified T> get(
        path: String,
        deviceIdOverride: String? = null,
    ): T = json.decodeFromString(getRaw(path, deviceIdOverride))

    suspend fun status(): Boolean = runCatching { gatewayStatus(); true }.getOrDefault(false)

    /** Public /api/status — gateway version + running state. */
    suspend fun gatewayStatus(): GatewayStatusDto = get("/api/status")

    internal fun hasRecoverableAccountAccess(): Boolean =
        accountSessionManager?.transportMode() == AccountTransportMode.ACCOUNT

    /**
     * The Connector's upstream-contract report (docs/HERMES_CONTRACT.md §2). Served by the
     * Connector itself, never by Hermes; an older Connector forwards it and Hermes answers 401/404,
     * which the caller reads as "no report".
     */
    suspend fun hermesContract(
        timeoutSeconds: Long = CONTRACT_TIMEOUT_SECONDS,
    ): HermesContractReportDto =
        // Its own short deadline: `withTimeout` cannot interrupt OkHttp's blocking execute(), so
        // without this a stalled report would hold the health monitor for the full REST timeout.
        json.decodeFromString(getRaw(HERMES_CONTRACT_REPORT_PATH, timeoutSeconds = timeoutSeconds))

    /**
     * Which Mac a contract report would describe — account, base URL and device, or the legacy
     * gateway and a short digest of its token — with no credential in it. Null when there is no
     * target at all (signed out, no configuration). The health monitor keys its cached verdict on
     * this, so switching Macs, accounts or gateways never shows the previous Mac's verdict.
     */
    suspend fun contractTargetKey(): String? {
        accountSessionManager?.connection()?.let { account ->
            val accountId = accountSessionManager.session.value?.accountId.orEmpty()
            return "account:${account.baseUrl.trimEnd('/')}#$accountId#${account.deviceId}"
        }
        val account = accountConnection() ?: return null
        return "account:${account.baseUrl.trimEnd('/')}#${account.deviceId}"
    }

    /** Relay health — which Mac connectors are currently attached (deviceId + online).
     *  The production edge maps the gateway's /health to /relay-health (bare /health belongs to
     *  the release server there); a direct gateway connection only has /health. Try the edge
     *  path first, then fall back. */
    suspend fun relayHealth(): RelayHealthDto {
        accountSessionManager?.session?.value?.let { account ->
            account.selectedDeviceId?.let { deviceId ->
                return RelayHealthDto(
                    ok = true,
                    connectors = 1,
                    devices = listOf(RelayDeviceDto(account.selectedDeviceName ?: deviceId, online = true)),
                )
            }
        }
        return runCatching { get<RelayHealthDto>("/relay-health") }.getOrNull()
            ?.takeIf { it.ok }
            ?: get("/health")
    }

    /** Durable Relay-owned lifecycle inbox; available even while the Mac Connector is offline. */
    suspend fun lifecycleEvents(after: Long, limit: Int = 100): LifecycleEventPageDto {
        require(after >= 0) { "after must be non-negative" }
        require(limit in 1..500) { "limit must be between 1 and 500" }
        return get("/api/mobile/events?after=$after&limit=$limit")
    }

    suspend fun markLifecycleEventsDelivered(eventIds: List<String>) =
        postLifecycleEventIds("/api/mobile/events/ack", eventIds)

    suspend fun markLifecycleEventsRead(eventIds: List<String>) =
        postLifecycleEventIds("/api/mobile/events/read", eventIds)

    private suspend fun postLifecycleEventIds(path: String, eventIds: List<String>) =
        withContext(Dispatchers.IO) {
            require(eventIds.size <= 500) { "too many lifecycle event ids" }
            val payload = buildJsonObject {
                put("event_ids", kotlinx.serialization.json.JsonArray(
                    eventIds.distinct().map { JsonPrimitive(it) },
                ))
            }
            val requestBody = json.encodeToString(JsonObject.serializer(), payload)
                .toRequestBody("application/json".toMediaType())
            restCall(builder(path).post(requestBody).build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw HermesApiException(
                        response.code,
                        response.body.string().ifBlank { "HTTP ${response.code}" },
                    )
                }
            }
        }

    suspend fun sessions(
        limit: Int,
        offset: Int,
        profile: String? = null,
        deviceId: String? = null,
    ): List<SessionDto> =
        get<SessionListDto>(
            "/api/sessions?limit=$limit&offset=$offset&order=recent${profileParam(profile)}",
            deviceId,
        ).sessions

    /**
     * Cross-profile session list — every session tagged with its true `profile`, plus
     * `profile_totals` for group headers. The active list excludes archived by default;
     * pass [archivedOnly] to fetch only archived sessions (`?archived=only`). Filters are
     * applied upstream BEFORE its cross-profile LIMIT/OFFSET (HG-251).
     */
    suspend fun profileSessions(
        limit: Int = 500,
        archivedOnly: Boolean = false,
        deviceId: String? = null,
        offset: Int = 0,
        excludeSources: Set<String> = emptySet(),
        minMessages: Int = 0,
    ): ProfileSessionsDto {
        require(limit in 1..500 && offset >= 0 && minMessages >= 0)
        val exclude = java.net.URLEncoder.encode(excludeSources.sorted().joinToString(","), "UTF-8")
        return json.decodeFromString(getRaw(buildString {
            append("/api/profiles/sessions?limit=$limit&offset=$offset&order=recent")
            if (archivedOnly) append("&archived=only")
            if (exclude.isNotEmpty()) append("&exclude_sources=$exclude")
            if (minMessages > 0) append("&min_messages=$minMessages")
        }, deviceId, validation = kotlin.coroutines.coroutineContext[SessionValidation]))
    }

    suspend fun messages(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
    ): List<MessageDto> = parseMessages(messagesRaw(sessionId, profile, deviceId))

    /**
     * The transcript payload as it came off the wire, for [TranscriptStore] to keep.
     *
     * Without [limit] upstream answers with its own cap, the latest 500 rows — every chat open and
     * every reconciliation used to move all of them (HG-104). With `order=latest`, [limit] and
     * [offset] page BACKWARD from the newest row (offset 0 is the newest page); the rows inside a
     * page still come back oldest-first.
     */
    suspend fun messagesRaw(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
        limit: Int? = null,
        offset: Int? = null,
        order: MessageOrder? = null,
        preview: Boolean = false,
    ): String = getRaw(
        // Stored rows remain unchanged. This read projection replaces only inline data-image
        // payloads, keeping old image-heavy conversations below the relay response ceiling.
        buildString {
            append("/api/sessions/$sessionId/messages?inline_images=false&include_compacted=true")
            limit?.let { append("&limit=$it") }
            offset?.let { append("&offset=$it") }
            order?.let { append("&order=${it.wire}") }
            if (preview) append("&hr_preview=1")
            append(profileParam(profile))
        },
        deviceId, validation = kotlin.coroutines.coroutineContext[SessionValidation],
    )

    suspend fun fullHistoryRow(
        sessionId: String,
        profile: String?,
        deviceId: String?,
        rowId: Int,
        sourceOffset: Int,
    ): MessageDto? {
        val raw = getRaw(buildString {
            append("/api/sessions/$sessionId/messages?inline_images=false&include_compacted=true")
            append("&hr_full_message_id=$rowId&hr_full_offset=$sourceOffset")
            append(profileParam(profile))
        }, deviceId)
        return parseMessages(raw).singleOrNull { it.id == rowId }
    }

    /** Parses a transcript payload, whether it arrived just now or came back off the disk. */
    fun parseMessages(raw: String): List<MessageDto> =
        json.decodeFromString<MessagesDto>(raw).messages

    /** HEAD only: an old Connector returns 405. Never fall back to GET to discover the size. */
    suspend fun artifactMetadata(path: String, deviceId: String? = null): com.hermes.client.domain.ArtifactMetadata? =
        withContext(Dispatchers.IO) {
            val encoded = java.net.URLEncoder.encode(path, "UTF-8")
            val request = builder("/api/files?path=$encoded", deviceId).head().build()
            val call = restCall(request)
            try {
                call.execute().use { response ->
                    if (response.code == 405 || response.code == 501) return@withContext null
                    if (!response.isSuccessful) throw HermesApiException(response.code, "artifact metadata unavailable")
                    val size = response.header("content-length")?.toLongOrNull()?.takeIf { it >= 0 }
                        ?: return@withContext null
                    val remoteLimit = response.header("x-hermes-max-file-bytes")?.toLongOrNull()?.takeIf { it > 0 }
                        ?: com.hermes.client.domain.ARTIFACT_DOWNLOAD_LIMIT_BYTES
                    val independent = response.header("x-hermes-file-channel") == "1"
                    val downloadLimit = response.header("x-hermes-max-download-bytes")?.toLongOrNull()?.takeIf { it > 0 }
                    com.hermes.client.domain.ArtifactMetadata(size,
                        if (independent && downloadLimit != null) downloadLimit else minOf(remoteLimit, com.hermes.client.domain.ARTIFACT_DOWNLOAD_LIMIT_BYTES),
                        independent && downloadLimit != null)
                }
            } finally {
                call.cancel()
            }
        }

    /** Stable task owner. Credentials are never persisted, and selecting another default Mac
     * must not change the explicit originating device of an existing task. */
    suspend fun instanceModelPreferences(deviceId: String): com.hermes.client.data.repository.InstanceModelSnapshot =
        get("/api/model/preferences", deviceId)

    suspend fun setInstanceModelPreference(value: com.hermes.client.data.repository.InstanceModelMutation, deviceId: String): com.hermes.client.data.repository.InstanceModelSnapshot = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(com.hermes.client.data.repository.InstanceModelMutation.serializer(), value)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/model/preferences", deviceId).post(payload).build()).execute().use { response ->
            if (!response.isSuccessful) throw HermesApiException(response.code, "Model preference mutation failed")
            json.decodeFromString<com.hermes.client.data.repository.InstanceModelSnapshot>(response.body.string())
        }
    }

    suspend fun artifactOwnerKey(deviceId: String?): String? {
        accountSessionManager?.connection(deviceId)?.let { account ->
            val owner = accountSessionManager.session.value ?: return null
            if (account.accountId != owner.accountId || account.login != owner.modelSyncGeneration ||
                account.baseUrl != owner.baseUrl) return null
            return owner.downloadOwnerKey(account.deviceId)
        }
        val account = accountConnection(deviceId) ?: return null
        return "account:${normalizeGatewayBaseUrl(account.baseUrl).trimEnd('/')}#${deviceId ?: account.deviceId}"
    }

    suspend fun prepareArtifactDownload(path: String, deviceId: String?, owner: String): com.hermes.client.domain.ArtifactDownloadDescriptor =
        withContext(Dispatchers.IO) {
            requireArtifactOwner(owner, deviceId)
            val payload = buildJsonObject { put("path", path) }.toString().toRequestBody("application/json".toMediaType())
            val request = builder("/api/files/downloads", deviceId).post(payload).build()
            requireArtifactOwner(owner, deviceId)
            val call = restCall(request)
            val cancellation = kotlinx.coroutines.Job(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
            cancellation.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { response ->
                    val failure = if (!response.isSuccessful) artifactResponseError(response) else null
                    if ((response.code in listOf(404, 405, 501) && failure?.errorCode == null) ||
                        (response.isSuccessful && response.header("x-hermes-file-channel") != "1")) {
                        throw HermesApiException(501, "independent channel unavailable", errorCode = "HR-FILE-012")
                    }
                    if (failure != null) throw failure
                    val descriptor = json.decodeFromString<com.hermes.client.domain.ArtifactDownloadDescriptor>(response.body.string())
                    if (!descriptor.artifactId.matches(Regex("[a-f0-9]{64}")) ||
                        !descriptor.etag.matches(Regex("\"[a-f0-9]{64}\"")) || descriptor.sizeBytes < 0 ||
                        descriptor.maxBytes < descriptor.sizeBytes || descriptor.contentType.length > 128 ||
                        descriptor.maxConcurrentRanges <= 0 || descriptor.maxRangeBytes < 256 * 1024) {
                        throw HermesApiException(502, "invalid download descriptor")
                    }
                    // Both peers must agree: a new Connector behind an old Gateway remains serial.
                    descriptor.copy(maxConcurrentRanges = minOf(descriptor.maxConcurrentRanges,
                        response.header("x-hermes-file-concurrency")?.toIntOrNull()?.coerceIn(1, 4) ?: 1),
                        maxRangeBytes = descriptor.maxRangeBytes.coerceAtMost(1024 * 1024))
                }
            } finally { cancellation.complete(); call.cancel() }
        }

    /** A bounded Range goes over the independent data channel. Never append a 200 response. */
    suspend fun downloadArtifactRange(
        descriptor: com.hermes.client.domain.ArtifactDownloadDescriptor,
        destination: File, deviceId: String?, owner: String,
        onProgress: (Long) -> Unit = {},
    ): Unit = withContext(Dispatchers.IO) {
        requireArtifactOwner(owner, deviceId)
        val start = destination.length()
        require(start in 0 until descriptor.sizeBytes)
        val end = minOf(descriptor.sizeBytes - 1, start + descriptor.maxRangeBytes.coerceIn(256 * 1024, 1024 * 1024) - 1)
        val request = builder("/api/files/downloads/${descriptor.artifactId}", deviceId)
            .header("If-Match", descriptor.etag).header("Range", "bytes=$start-$end").get().build()
        requireArtifactOwner(owner, deviceId)
        val call = clientFor(request).newBuilder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(ARTIFACT_READ_IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            // A progressing slow mobile transfer must not repeatedly lose the same range.
            // Read-idle timeout, bounded ranges and OS/job cancellation own its lifetime.
            .callTimeout(0, TimeUnit.MILLISECONDS).build().newCall(request)
        val cancellation = kotlinx.coroutines.Job(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
        cancellation.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (response.code == 200) throw HermesApiException(501, "range not supported", errorCode = "HR-FILE-012")
                if (response.code != 206) throw artifactResponseError(response)
                val expected = end - start + 1
                if (response.header("etag") != descriptor.etag ||
                    response.header("content-range") != "bytes $start-$end/${descriptor.sizeBytes}" ||
                    response.body.contentLength() != expected) throw HermesApiException(502, "invalid range response")
                var received = 0L
                java.io.FileOutputStream(destination, true).use { output ->
                    response.body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (received + read > expected) throw HermesApiException(502, "range exceeded")
                            output.write(buffer, 0, read)
                            received += read
                            onProgress(start + received)
                        }
                    }
                    output.fd.sync()
                }
                if (received != expected) throw HermesApiException(502, "incomplete range")
            }
        } finally { cancellation.complete(); call.cancel() }
    }

    /** Authenticated bounded random access for the player; never expose an authenticated URL. */
    suspend fun readArtifactRange(
        descriptor: com.hermes.client.domain.ArtifactDownloadDescriptor,
        start: Long, count: Int, deviceId: String?, owner: String,
    ): ByteArray = readArtifactRangeWithProgress(descriptor, start, count, deviceId, owner) {}

    suspend fun readArtifactRangeWithProgress(
        descriptor: com.hermes.client.domain.ArtifactDownloadDescriptor,
        start: Long, count: Int, deviceId: String?, owner: String, onProgress: (Long) -> Unit,
    ): ByteArray = withContext(Dispatchers.IO) {
        require(count in 1..descriptor.maxRangeBytes.coerceIn(256 * 1024, 1024 * 1024) &&
            start >= 0 && start <= descriptor.sizeBytes - count)
        requireArtifactOwner(owner, deviceId)
        val end = start + count - 1
        val request = builder("/api/files/downloads/${descriptor.artifactId}", deviceId)
            .header("If-Match", descriptor.etag).header("Range", "bytes=$start-$end").get().build()
        requireArtifactOwner(owner, deviceId)
        val call = clientFor(request).newBuilder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(ARTIFACT_READ_IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS).build().newCall(request)
        val cancellation = kotlinx.coroutines.Job(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
        cancellation.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (response.code == 200) throw HermesApiException(501, "range not supported", errorCode = "HR-FILE-012")
                if (response.code != 206) throw artifactResponseError(response)
                if (response.header("etag") != descriptor.etag ||
                    response.header("content-range") != "bytes $start-$end/${descriptor.sizeBytes}" ||
                    response.body.contentLength() != count.toLong()) throw HermesApiException(502, "invalid video range")
                val bytes = ByteArray(count)
                response.body.byteStream().use { input ->
                    var received = 0
                    while (received < count) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val read = input.read(bytes, received, count - received)
                        if (read < 0) throw HermesApiException(502, "incomplete video range")
                        received += read
                        onProgress(received.toLong())
                    }
                    if (input.read() != -1) throw HermesApiException(502, "video range exceeded")
                }
                requireArtifactOwner(owner, deviceId)
                bytes
            }
        } finally { cancellation.complete(); call.cancel() }
    }

    private suspend fun requireArtifactOwner(owner: String, deviceId: String?) {
        if (artifactOwnerKey(deviceId) != owner) throw HermesApiException(401, "download owner changed", errorCode = "HR-AUTH-001")
    }

    private fun artifactResponseError(response: okhttp3.Response): HermesApiException {
        val code = runCatching { json.parseToJsonElement(response.peekBody(4096).string())
            .jsonObject["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content }.getOrNull()
        return HermesApiException(response.code, "artifact request failed", errorCode = code)
    }

    /**
     * Stream a Connector-authorized artifact to disk; large files never become strings/ByteArrays.
     *
     * [thumbWidth] asks for a downscaled preview instead of the original (HG-115). The Connector
     * ignores it for anything that is not a raster image and falls back to the original whenever a
     * preview cannot be made or would not be smaller, so it never changes WHAT arrives — only how
     * much of it.
     */
    suspend fun downloadArtifact(
        path: String,
        destination: File,
        maxBytes: Long = com.hermes.client.domain.ARTIFACT_DOWNLOAD_LIMIT_BYTES,
        thumbWidth: Int? = null,
        deviceId: String? = null,
        onProgress: (downloaded: Long, total: Long?) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(path, "UTF-8")
        val thumb = thumbWidth?.let { "&thumb=$it" }.orEmpty()
        val target = "/api/files?path=$encoded$thumb"
        val request = builder(target, deviceId).get().build()
        val call = clientFor(request).newCall(request).apply {
            timeout().timeout(10, TimeUnit.MINUTES)
        }
        val startedAt = System.currentTimeMillis()
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val elapsed = System.currentTimeMillis() - startedAt
                    val detail = runCatching { response.body.string() }.getOrDefault("").ifBlank { "HTTP ${response.code}" }
                    com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                        "GET /api/files ← ${response.code} (${elapsed}ms)"
                    }
                    throw HermesApiException(response.code, detail)
                }
                val body = response.body
                val total = body.contentLength().takeIf { it >= 0 }
                if (total != null && total > maxBytes) throw HermesApiException(413, "file is too large")
                destination.parentFile?.mkdirs()
                var downloaded = 0L
                body.byteStream().use { input ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            downloaded += read
                            if (downloaded > maxBytes) throw HermesApiException(413, "file is too large")
                            output.write(buffer, 0, read)
                            onProgress(downloaded, total)
                        }
                    }
                }
                val elapsed = System.currentTimeMillis() - startedAt
                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                    "GET /api/files ← ${response.code} (${elapsed}ms) ${downloaded}b"
                }
            }
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
        destination
    }

    /** Upload raw bytes over HTTPS; only the tunnel layer Base64-encodes them once. */
    suspend fun uploadArtifact(bytes: ByteArray, name: String, mimeType: String): UploadedArtifact =
        uploadArtifactBody(bytes.toRequestBody(mimeType.toMediaTypeOrNull()), bytes.size.toLong(), name)

    /** OkHttp streams this private file to the Gateway instead of copying it into a ByteArray. */
    suspend fun uploadArtifact(file: java.io.File, name: String, mimeType: String): UploadedArtifact {
        require(file.isFile && file.length() in 1L..50L * 1024 * 1024) { "Invalid staged attachment" }
        return uploadArtifactBody(file.asRequestBody(mimeType.toMediaTypeOrNull()), file.length(), name)
    }

    /**
     * Upload one attachment and return its remote path.
     *
     * Every other REST call in this file writes a `[rest]` outcome line; this one used to write
     * nothing at all, so a stalled upload left the diagnostics with a single `send(…) failed`
     * line and no way to tell an upload apart from a submit, a connect failure or a server
     * refusal (HG-161). Success, HTTP refusal and transport failure all speak now, and the three
     * timeouts are stated rather than inherited from the client's defaults.
     */
    private suspend fun uploadArtifactBody(body: okhttp3.RequestBody, expectedSize: Long, name: String): UploadedArtifact =
        withContext(Dispatchers.IO) {
            val encodedName = java.net.URLEncoder.encode(name, "UTF-8")
            val target = "/api/files/upload?name=$encodedName"
            val owner = kotlinx.coroutines.currentCoroutineContext()[SendTransportOwner]
            if (owner?.isCurrent() == false) throw GatewayRequestNotSentException("send route changed")
            val request = builder(target, owner?.route?.deviceId, owner)
                .post(body)
                .build()
            val call = clientFor(request).newBuilder()
                // OkHttp 5 dropped the per-call connect/write overrides, so the budget has to be
                // stated on a derived client. It shares the pool, dispatcher and thread pools with
                // the shared one, and uploads are one-per-attachment, so this is cheap.
                .connectTimeout(UPLOAD_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(UPLOAD_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(UPLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
                .newCall(request)
                .apply { timeout().timeout(UPLOAD_CALL_TIMEOUT_MINUTES, TimeUnit.MINUTES) }
            if (owner?.isCurrent() == false) throw GatewayRequestNotSentException("send route changed")
            val startedAt = System.currentTimeMillis()
            val response = try {
                call.execute()
            } catch (error: Throwable) {
                val elapsed = System.currentTimeMillis() - startedAt
                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                    "POST $target ✗ ${error.javaClass.simpleName}: ${error.message} (${elapsed}ms) " +
                        "${expectedSize}b · net=${NetworkTransports.current()}"
                }
                throw error
            }
            response.use { resp ->
                val elapsed = System.currentTimeMillis() - startedAt
                val text = resp.body.string()
                if (!resp.isSuccessful) {
                    com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                        "POST $target ← ${resp.code} (${elapsed}ms) ${expectedSize}b ${text.take(200)}"
                    }
                    throw HermesApiException(resp.code, text.ifBlank { "HTTP ${resp.code}" })
                }
                val obj = json.parseToJsonElement(text).jsonObject
                val path = obj["path"]?.jsonPrimitive?.content
                if (path == null) {
                    com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                        "POST $target ← ${resp.code} (${elapsed}ms) ${expectedSize}b upload response contained no path"
                    }
                    throw HermesApiException(0, "upload response contained no path")
                }
                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                    "POST $target ← ${resp.code} (${elapsed}ms) ${expectedSize}b → ${File(path).name}"
                }
                UploadedArtifact(
                    path = path,
                    name = obj["name"]?.jsonPrimitive?.content ?: name,
                    sizeBytes = obj["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: expectedSize,
                )
            }
        }

    /** "&profile=x" (or "?profile=x" when [first]) — empty when profile is null/blank. */
    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private fun profileParam(profile: String?, first: Boolean = false): String {
        if (profile.isNullOrBlank()) return ""
        val sep = if (first) "?" else "&"
        return "${sep}profile=${java.net.URLEncoder.encode(profile, "UTF-8")}"
    }

    // ── Filesystem, for picking a project folder ────────────────────────────────────────────
    // The phone has no file browser of its own, so the folder picker walks the Mac through these.
    // Upstream never throws on a bad path: `/api/fs/list` answers with an empty list plus an
    // `error` string (ENOENT/EACCES/...), which the picker surfaces as HR-SESS-012.

    /** One directory level, directories first. [path] must be absolute on the Mac. */
    suspend fun fsList(path: String): FsListDto = get("/api/fs/list?path=" + encode(path))

    /** The git repo root containing [path], or null when it is not inside a repo. */
    suspend fun fsGitRoot(path: String): String? = get<FsGitRootDto>("/api/fs/git-root?path=" + encode(path)).root

    /** Where the folder picker opens before the user has navigated anywhere. */
    suspend fun fsDefaultCwd(): String? = get<FsDefaultCwdDto>("/api/fs/default-cwd").cwd

    suspend fun profiles(): List<ProfileDto> = get<ProfilesDto>("/api/profiles").profiles

    internal suspend fun profilesFor(owner: SendTransportOwner): List<ProfileDto> =
        json.decodeFromString<ProfilesDto>(getRaw("/api/profiles", owner.route.deviceId, owner = owner)).profiles

    /** The gateway's currently-active profile name (current takes precedence over active). */
    suspend fun activeProfile(): String? =
        get<ActiveProfileDto>("/api/profiles/active").let { it.current ?: it.active }

    /** Raw provider list (each provider carries its model strings + an is_current flag).
     *  [profile] scopes the picker to that profile's config — upstream reads the SAME profile
     *  /api/model/set writes, so options and set must carry the same value. */
    suspend fun modelProviders(profile: String? = null): List<ModelProviderDto> =
        get<ModelOptionsDto>("/api/model/options${profileParam(profile, first = true)}").providers

    suspend fun modelOptions(profile: String? = null): List<ModelOptionDto> =
        get<ModelOptionsDto>("/api/model/options${profileParam(profile, first = true)}").providers.flatMap { p ->
            p.models.map { m -> ModelOptionDto(provider = p.slug, model = m, label = m) }
        }

    /** Writes model.provider + model.default into [profile]'s config; affects NEW sessions only. */
    suspend fun setModel(provider: String, model: String, profile: String? = null) = withContext(Dispatchers.IO) {
        val obj: JsonObject = buildJsonObject {
            put("scope", "main")   // required by /api/model/set (the primary model slot)
            put("provider", provider)
            put("model", model)
        }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/model/set${profileParam(profile, first = true)}").post(payload).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "set model failed")
        }
    }

    /** Pin the durable root, never a compression tip. Both calls must use the same login. */
    suspend fun writePin(id: String, profile: String, device: String, pinned: Boolean,
        stillNeeded: suspend () -> Boolean = { true }, current: () -> Boolean) =
        withContext(Dispatchers.IO) {
            require(id.matches(Regex("[A-Za-z0-9_.:-]{1,128}")) && id !in setOf(".", ".."))
            require(profile.isNotBlank() && profile == profile.trim() && '/' !in profile)
            val path = "/api/sessions/$id"
            val read = builder("$path/mutation-snapshot?profile=${encode(profile)}", device).get().build()
            val owner = checkNotNull(read.tag(SessionPages.Owner::class.java))
            check(owner.device == device && current())
            fun execute(request: Request) = restCall(request).execute().use { response ->
                if (!response.isSuccessful) throw HermesApiException(response.code, "session pin")
                json.parseToJsonElement(response.body.string()).jsonObject
            }
            val fence = pinFence(id, execute(read))
            if (!stillNeeded()) return@withContext
            val body = buildJsonObject {
                put("profile", profile)
                put("pinned", pinned)
                put("request_id", java.util.UUID.randomUUID().toString())
                put("expected_revision", fence.first)
                put("expected_generation", fence.second)
            }
            val write = builder(path, device).patch(body.toString().toRequestBody("application/json".toMediaType())).build()
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            check(write.tag(SessionPages.Owner::class.java) == owner && current())
            checkPinReceipt(id, pinned, execute(write))
        }

    /**
     * Rename and/or archive a session via PATCH /api/sessions/{id}. [profile] MUST identify the
     * session's profile (sent in the body): the gateway resolves the session against a per-profile
     * DB, and without it a session in a non-default profile returns 404 — so the archive/rename
     * silently no-ops and the session never leaves the list.
     *
     * Hermes ≥ 0.22.5 (upstream change 2026-10-16) also fences the write: [requestId] +
     * [expectedRevision] must ride along or the call is refused with 409 `client_upgrade_required`
     * and nothing changes — the silent archive no-op of HG-250. A concurrent edit answers 409
     * `revision_conflict` instead; the fresh fence is NOT in the response body, so the caller
     * re-reads the list row and retries once.
     */
    suspend fun patchSession(
        sessionId: String,
        title: String? = null,
        archived: Boolean? = null,
        profile: String? = null,
        deviceId: String? = null,
        requestId: String,
        expectedRevision: Int,
    ) = withContext(Dispatchers.IO) {
        val obj: JsonObject = buildJsonObject {
            if (title != null) put("title", title)
            if (archived != null) put("archived", archived)
            if (!profile.isNullOrBlank()) put("profile", profile)
            put("request_id", requestId)
            put("expected_revision", expectedRevision)
        }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/sessions/$sessionId", deviceId).patch(payload).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw sessionMutationException(resp, "update session failed")
            if (archived != null) {
                val ack = runCatching { json.parseToJsonElement(resp.body.string()).jsonObject }.getOrNull()
                val flag = ack?.get("archived") as? kotlinx.serialization.json.JsonPrimitive
                val target = (ack?.get("session_id") as? kotlinx.serialization.json.JsonPrimitive)?.content
                if (flag == null || flag.isString || flag.content != archived.toString() ||
                    (target != null && target != sessionId)) {
                    throw java.io.IOException("archive acknowledgement mismatch")
                }
            }
        }
    }

    /** Delete a session. [profile] (query param) scopes it to the right per-profile DB; the fence
     *  parameters ride as query params (upstream's DELETE takes them there, not in a body). */
    suspend fun deleteSession(
        sessionId: String,
        profile: String? = null,
        deviceId: String? = null,
        requestId: String,
        expectedRevision: Int,
    ) = withContext(Dispatchers.IO) {
        val path = "/api/sessions/$sessionId?request_id=${encode(requestId)}&expected_revision=$expectedRevision" +
            profileParam(profile)
        restCall(builder(path, deviceId).delete().build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val remoteCode = runCatching {
                    json.decodeFromString<AccountErrorEnvelopeDto>(resp.peekBody(16L * 1024).string()).error.code
                }.getOrNull()
                val code = remoteCode?.takeIf { it in setOf("HR-SESS-027", "HR-SESS-028", "HR-SESS-031") }
                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                    "session delete status=${resp.code} code=${code ?: "unknown"}"
                }
                throw HermesApiException(resp.code, code ?: "HTTP ${resp.code}", errorCode = code)
            }
        }
    }

    /**
     * Upstream answers a refused session write with `{"detail": "<reason>"}`; the reason is what
     * separates a retryable fence conflict from a permanent refusal, so it becomes the message.
     */
    private fun sessionMutationException(resp: okhttp3.Response, fallback: String): HermesApiException {
        val detail = resp.body?.string()?.let { body ->
            runCatching { json.parseToJsonElement(body).jsonObject["detail"]?.jsonPrimitive?.content }
                .getOrNull()
        }
        return HermesApiException(resp.code, detail ?: fallback)
    }

    suspend fun sessionStats(profile: String? = null): SessionStatsDto =
        get("/api/sessions/stats${profileParam(profile, first = true)}")

    /**
     * Gateway full-text search. [query] is the user's raw text; [buildSearchQuery] quotes CJK
     * tokens so the gateway's prefix wildcard does not break them (see SearchQuery.kt).
     * [excludeSources] mirrors the list's source filter so cron/subagent/platform sessions do
     * not surface as hits the list cannot show.
     */
    suspend fun searchSessions(
        query: String,
        profile: String? = null,
        excludeSources: Collection<String> = emptyList(),
        deviceId: String? = null,
    ): List<SearchResultDto> {
        val q = java.net.URLEncoder.encode(buildSearchQuery(query), "UTF-8")
        val exclude = excludeSources.filter { it.isNotBlank() }.joinToString(",")
        val excludeParam = if (exclude.isEmpty()) "" else "&exclude_sources=${java.net.URLEncoder.encode(exclude, "UTF-8")}"
        return get<SearchResultsDto>(
            "/api/sessions/search?q=$q&limit=30$excludeParam${profileParam(profile)}",
            deviceId,
        ).results
    }

    suspend fun archivedSessions(profile: String? = null, deviceId: String? = null): List<SessionDto> =
        get<SessionListDto>(
            "/api/sessions?archived=only&limit=50&order=recent${profileParam(profile)}",
            deviceId,
        ).sessions

    suspend fun cronJobs(profile: String? = null): List<CronJobDto> =
        get("/api/cron/jobs${profileParam(profile, first = true)}")

    suspend fun cronJob(jobId: String, profile: String? = null): CronJobDto =
        get("/api/cron/jobs/$jobId${profileParam(profile, first = true)}")

    suspend fun cronRuns(jobId: String, profile: String? = null): List<CronRunDto> =
        get<CronRunsDto>("/api/cron/jobs/$jobId/runs${profileParam(profile, first = true)}").runs

    /**
     * Run a write (POST / PUT / DELETE) and treat its failure the way [getRaw] treats a read's.
     *
     * **The writes used to leave no trace of their own failures** (HG-51). Each threw a hand-built
     * `HermesApiException(code, "<verb> failed")` — no stable code, sometimes no body — and none of
     * them logged anything. `getRaw` is the only thing in this file that writes a `rest` line, and
     * it only covers GET. So a user reporting that 「立即运行」 fails arrived with two diagnostic
     * bundles totalling 562 KB in which the tap did not appear at all: 1097 REST lines, every one
     * of them a GET.
     *
     * One executor rather than the same block copied into each caller — the copies are how they
     * came to differ in the first place, `createCron` reading the body while `cronAction` did not.
     *
     * This makes the failure legible. It does not explain it: what the server was answering could
     * not be learned from evidence nobody ever wrote down.
     */
    private suspend fun writeCall(method: String, path: String, request: Request): Unit =
        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val response = try {
                restCall(request).execute()
            } catch (error: Throwable) {
                val elapsed = System.currentTimeMillis() - startedAt
                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                    "$method $path ✗ ${error.javaClass.simpleName}: ${error.message} (${elapsed}ms) · net=${NetworkTransports.current()}"
                }
                throw error
            }
            response.use { resp ->
                val elapsed = System.currentTimeMillis() - startedAt
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                        "$method $path ← ${resp.code} (${elapsed}ms) ${body.take(200)} · net=${NetworkTransports.current()}"
                    }
                    val stableCode = runCatching {
                        json.decodeFromString<AccountErrorEnvelopeDto>(body).error.code
                    }.getOrNull()
                    throw HermesApiException(
                        code = resp.code,
                        message = stableCode ?: body.ifBlank { "HTTP ${resp.code}" },
                        errorCode = stableCode,
                    )
                }
                com.hermes.client.data.diagnostics.DebugLog.log("rest") {
                    "$method $path ← ${resp.code} (${elapsed}ms)"
                }
            }
        }

    /** POST a cron action (pause | resume | trigger); empty body. */
    private suspend fun cronAction(jobId: String, action: String, profile: String?) {
        val body = "{}".toRequestBody("application/json".toMediaType())
        val path = "/api/cron/jobs/$jobId/$action${profileParam(profile, first = true)}"
        writeCall("POST", path, builder(path).post(body).build())
    }

    suspend fun pauseCron(jobId: String, profile: String? = null) = cronAction(jobId, "pause", profile)
    suspend fun resumeCron(jobId: String, profile: String? = null) = cronAction(jobId, "resume", profile)
    suspend fun triggerCron(jobId: String, profile: String? = null) = cronAction(jobId, "trigger", profile)

    /** Delivery options for a scheduled job — Hermes' own list, never one we assemble. */
    suspend fun cronDeliveryTargets(): List<CronDeliveryTargetDto> =
        get<CronDeliveryTargetsDto>("/api/cron/delivery-targets").targets

    suspend fun createCron(
        prompt: String,
        schedule: String,
        name: String,
        deliver: String? = null,
        profile: String? = null,
    ) =
        withContext(Dispatchers.IO) {
            val obj = buildJsonObject {
                put("prompt", prompt); put("schedule", schedule)
                if (name.isNotBlank()) put("name", name)
                // Omitted entirely when unset: the server's own default is "local", and sending a
                // blank would be normalized to the same thing while looking like an intent.
                if (!deliver.isNullOrBlank()) put("deliver", deliver)
            }
            val payload = json.encodeToString(JsonObject.serializer(), obj)
                .toRequestBody("application/json".toMediaType())
            val path = "/api/cron/jobs${profileParam(profile, first = true)}"
            writeCall("POST", path, builder(path).post(payload).build())
        }

    /**
     * PUT /api/cron/jobs/{id} takes the fields nested under one required `updates` key
     * (`CronJobUpdate`); the flat body this method used to send answers 422
     * `Field required: body.updates` and the edit silently never saved (found in the 0.22.5
     * contract audit, right after HG-250). Create (`POST`) is a different model and stays flat.
     */
    suspend fun updateCron(
        jobId: String,
        prompt: String,
        schedule: String,
        name: String,
        deliver: String? = null,
        profile: String? = null,
    ) =
        withContext(Dispatchers.IO) {
            val obj = buildJsonObject {
                put("updates", buildJsonObject {
                    put("prompt", prompt); put("schedule", schedule); put("name", name)
                    if (!deliver.isNullOrBlank()) put("deliver", deliver)
                })
            }
            val payload = json.encodeToString(JsonObject.serializer(), obj)
                .toRequestBody("application/json".toMediaType())
            val path = "/api/cron/jobs/$jobId${profileParam(profile, first = true)}"
            writeCall("PUT", path, builder(path).put(payload).build())
        }

    suspend fun deleteCron(jobId: String, profile: String? = null) {
        val path = "/api/cron/jobs/$jobId${profileParam(profile, first = true)}"
        writeCall("DELETE", path, builder(path).delete().build())
    }

    /** [days] is clamped upstream to 1-365; the UI only ever offers 7 / 30 / 90. */
    suspend fun analyticsUsage(profile: String? = null, days: Int = 30): UsageDto =
        get("/api/analytics/usage?days=${days.coerceIn(1, 365)}${profileParam(profile)}")


    // ---- Config (whole-object GET-modify-PUT so no fields are ever dropped) ----

    suspend fun getConfig(profile: String? = null): JsonObject =
        get("/api/config${profileParam(profile, first = true)}")

    internal suspend fun getDraftConfig(profile: String, owner: SendTransportOwner): JsonObject =
        json.decodeFromString(getRaw("/api/config${profileParam(profile, first = true)}",
            deviceIdOverride = owner.route.deviceId, owner = owner))

    suspend fun putConfig(config: JsonObject, profile: String? = null) = withContext(Dispatchers.IO) {
        // PUT /api/config expects the config wrapped as {"config": {...}} (422 otherwise).
        val wrapped = JsonObject(mapOf("config" to config))
        val payload = json.encodeToString(JsonObject.serializer(), wrapped)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/config${profileParam(profile, first = true)}").put(payload).build())
            .execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty().take(180)
                    throw HermesApiException(resp.code, "HTTP ${resp.code}: $body")
                }
            }
    }

    suspend fun setProfileModel(name: String, provider: String, model: String) = withContext(Dispatchers.IO) {
        val obj = buildJsonObject { put("provider", provider); put("model", model) }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/profiles/$name/model").put(payload).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "set profile model failed")
        }
    }

    // ---- Env / API keys (per-key endpoints — safe by design) ----

    suspend fun envVars(profile: String? = null): Map<String, EnvVarDto> =
        get("/api/env${profileParam(profile, first = true)}")

    suspend fun setEnv(key: String, value: String, profile: String? = null) = withContext(Dispatchers.IO) {
        val obj = buildJsonObject {
            put("key", key); put("value", value); if (profile != null) put("profile", profile)
        }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/env").put(payload).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "set env failed")
        }
    }

    suspend fun revealEnv(key: String, profile: String? = null): String = withContext(Dispatchers.IO) {
        val obj = buildJsonObject { put("key", key); if (profile != null) put("profile", profile) }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/env/reveal").post(payload).build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "reveal env failed")
            json.decodeFromString<JsonObject>(body)["value"]?.jsonPrimitive?.content ?: ""
        }
    }

    /**
     * Transcribe a recorded voice note. [dataUrl] is a base64 data URL (data:<mime>;base64,<b64>)
     * the gateway's POST /api/audio/transcribe accepts; returns the trimmed transcript ("" if the
     * STT backend returned nothing). Throws HermesApiException on a non-2xx (e.g. no STT configured).
     */
    suspend fun transcribe(dataUrl: String, mimeType: String): String = withContext(Dispatchers.IO) {
        val obj = buildJsonObject { put("data_url", dataUrl); put("mime_type", mimeType) }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/audio/transcribe").post(payload).build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "transcription failed")
            // Treat an explicit JSON null (out-of-contract, but guards against a phantom "null"
            // transcript) the same as a missing field → "".
            val el = json.decodeFromString<JsonObject>(body)["transcript"]
            if (el == null || el is JsonNull) "" else el.jsonPrimitive.content.trim()
        }
    }

    suspend fun skills(profile: String? = null): List<SkillDto> =
        get("/api/skills${profileParam(profile, first = true)}")

    suspend fun toggleSkill(name: String, enabled: Boolean, profile: String? = null) = withContext(Dispatchers.IO) {
        val obj: JsonObject = buildJsonObject { put("name", name); put("enabled", enabled) }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/skills/toggle${profileParam(profile, first = true)}").put(payload).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "toggle skill failed")
        }
    }

    suspend fun toolsets(profile: String? = null): List<ToolsetDto> =
        get("/api/tools/toolsets${profileParam(profile, first = true)}")

    suspend fun messagingPlatforms(profile: String? = null): List<MessagingPlatformDto> =
        get<MessagingPlatformsDto>("/api/messaging/platforms${profileParam(profile, first = true)}").platforms

    suspend fun setMessagingEnabled(platformId: String, enabled: Boolean, profile: String? = null) =
        configureMessaging(platformId, emptyMap(), enabled, profile)

    /** Configure a messaging platform: set env vars and/or enable/disable it. */
    suspend fun configureMessaging(
        platformId: String,
        env: Map<String, String>,
        enabled: Boolean?,
        profile: String? = null,
    ) = withContext(Dispatchers.IO) {
        val obj = buildJsonObject {
            if (enabled != null) put("enabled", enabled)
            if (env.isNotEmpty()) put("env", buildJsonObject { env.forEach { (k, v) -> put(k, v) } })
        }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/messaging/platforms/$platformId${profileParam(profile, first = true)}").put(payload).build())
            .execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty().take(180)
                    throw HermesApiException(resp.code, "configure platform failed: $body")
                }
            }
    }

    /**
     * Restarts the Hermes gateway. Enabling or configuring a platform only writes config — the
     * running adapters are untouched until the gateway comes back, which is why `state` reports
     * `pending_restart`. Interrupts every channel's live conversation, so callers must confirm.
     */
    suspend fun restartGateway(profile: String? = null) = withContext(Dispatchers.IO) {
        val payload = "{}".toRequestBody("application/json".toMediaType())
        restCall(builder("/api/gateway/restart${profileParam(profile, first = true)}").post(payload).build())
            .execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty().take(180)
                    throw HermesApiException(resp.code, "gateway restart failed: $body")
                }
            }
    }

    /** Asks Hermes to check one platform. The reply's `message` is a diagnosis, not just a verdict. */
    suspend fun testMessagingPlatform(platformId: String, profile: String? = null): MessagingTestDto =
        withContext(Dispatchers.IO) {
            val payload = "{}".toRequestBody("application/json".toMediaType())
            restCall(
                builder("/api/messaging/platforms/$platformId/test${profileParam(profile, first = true)}")
                    .post(payload).build(),
            ).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw HermesApiException(resp.code, "platform test failed: ${body.take(180)}")
                }
                json.decodeFromString(MessagingTestDto.serializer(), body)
            }
        }

    suspend fun setActiveProfile(name: String) = withContext(Dispatchers.IO) {
        val obj: JsonObject = buildJsonObject { put("name", name) }
        val payload = json.encodeToString(JsonObject.serializer(), obj)
            .toRequestBody("application/json".toMediaType())
        restCall(builder("/api/profiles/active").post(payload).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HermesApiException(resp.code, "set active profile failed")
        }
    }
}
