package com.hermes.client.data.network

import com.hermes.client.data.auth.normalizeGatewayBaseUrl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

class AccountApiException(
    val statusCode: Int,
    val errorCode: String,
    val retryable: Boolean,
    val recoveryAction: String,
    val correlationId: String? = null,
) : Exception(errorCode)

/** Account control-plane client. It never carries the legacy App Token or dashboard cookies. */
open class AccountApi(
    private val okHttp: OkHttpClient,
    private val json: Json,
) {
    open suspend fun capabilities(baseUrl: String): AccountCapabilitiesDto =
        get(baseUrl, "/v2/capabilities", bearer = null)

    suspend fun transcriptLinks(base: String, bearer: String): TranscriptLinksDto =
        get(base, "/v2/transcript-links", bearer)

    suspend fun publishTranscript(base: String, bearer: String, body: JsonObject, operation: String): TranscriptLinkDto =
        post(base, "/v2/transcript-links", body, bearer, operation)

    suspend fun revokeTranscript(base: String, bearer: String, id: String) =
        deleteNoContent(base, "/v2/transcript-links/${encodePathSegment(id)}", bearer, UUID.randomUUID().toString())

    suspend fun accountProfile(baseUrl: String, bearer: String): AccountProfileSyncDto =
        get(baseUrl, "/v2/account-data/snapshot", bearer)

    open suspend fun modelPreferences(baseUrl: String, bearer: String, cursor: String? = null): ModelPreferencesSnapshotDto =
        get(baseUrl, if (cursor == null) "/v2/account-data/models/snapshot" else
            "/v2/account-data/models/changes?cursor=${URLEncoder.encode(cursor, "UTF-8")}", bearer)

    open suspend fun resolveModelPreference(baseUrl: String, bearer: String, provider: String, model: String): ModelPreferenceResolveDto =
        post(baseUrl, "/v2/account-data/models/resolve", buildJsonObject { put("provider", provider); put("model", model) }, bearer)

    open suspend fun setModelPreference(baseUrl: String, bearer: String, operation: ModelPreferenceOperationDto): ModelPreferenceResultDto =
        post(baseUrl, "/v2/account-data/models/mutations", json.encodeToJsonElement(ModelPreferenceOperationDto.serializer(), operation) as JsonObject, bearer)

    /** Fixed account route only. Neither external avatar URLs nor legacy credentials are used. */
    suspend fun accountProfileAvatar(baseUrl: String, bearer: String, revision: String): ByteArray = withContext(Dispatchers.IO) {
        require(revision.matches(Regex("[0-9]{1,20}")))
        call(Request.Builder().url(url(baseUrl, "/v2/account-data/avatar?rev=$revision"))
            .header("Authorization", "Bearer $bearer").get().build()).execute().use { response ->
            if (!response.isSuccessful) throw accountError(response.code, response.peekBody(32768).string())
            if (response.body.contentLength() > 4 * 1024 * 1024) throw AccountApiException(502, "HR-SYNC-009", false, "none")
            val output = java.io.ByteArrayOutputStream()
            response.body.byteStream().use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 4 * 1024 * 1024) throw AccountApiException(502, "HR-SYNC-009", false, "none")
                    output.write(buffer, 0, count)
                }
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) throw AccountApiException(502, "HR-SYNC-009", false, "none")
            bytes
        }
    }

    suspend fun requestEmailChallenge(
        baseUrl: String,
        email: String,
        clientInstallationId: String,
    ): EmailChallengeDto {
        val payload = buildJsonObject {
            put("email", email)
            put("platform", "android")
            put("clientInstallationId", clientInstallationId)
        }
        return post<EmailChallengeResponseDto>(baseUrl, "/v2/auth/email/challenges", payload).challenge
    }

    suspend fun exchangeEmailCode(
        baseUrl: String,
        challengeId: String,
        email: String,
        code: String,
        clientInstallationId: String,
        displayName: String,
        appVersion: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): AccountExchangeResponseDto {
        val payload = buildJsonObject {
            put("challengeId", challengeId)
            put("email", email)
            put("code", code)
            put("platform", "android")
            put("clientInstallationId", clientInstallationId)
            put("displayName", displayName)
            put("appVersion", appVersion)
        }
        return post(baseUrl, "/v2/auth/email/exchange", payload, idempotencyKey = idempotencyKey)
    }

    suspend fun refresh(
        baseUrl: String,
        refreshToken: String,
        clientInstallationId: String,
        idempotencyKey: String,
    ): AccountTokensDto {
        val payload = buildJsonObject {
            put("refreshToken", refreshToken)
            put("clientInstallationId", clientInstallationId)
        }
        return post<AccountRefreshResponseDto>(
            baseUrl,
            "/v2/auth/refresh",
            payload,
            idempotencyKey = idempotencyKey,
            dispatcher = refreshDispatcher,
        ).session
    }

    suspend fun devices(baseUrl: String, bearer: String): AccountDevicesResponseDto =
        get(baseUrl, "/v2/devices", bearer)

    /** Compatibility view used while an account can own exactly one Mac binding. */
    suspend fun binding(baseUrl: String, bearer: String): AccountBindingSnapshotDto =
        get(baseUrl, "/v2/connector-binding", bearer)

    suspend fun selectDefaultDevice(
        baseUrl: String,
        bearer: String,
        deviceId: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): AccountDeviceDto = post<AccountDeviceResponseDto>(
        baseUrl,
        "/v2/devices/${encodePathSegment(deviceId)}/select-default",
        buildJsonObject {},
        bearer,
        idempotencyKey,
    ).device

    /**
     * Probe the explicit device route without collapsing authorization/revocation failures into
     * an “offline” result. The caller needs the stable server error code to choose the right
     * recovery action (for example, sign in again versus start the Mac).
     */
    suspend fun probeDevice(baseUrl: String, bearer: String, deviceId: String) {
        get<GatewayStatusDto>(
            baseUrl,
            "/v2/devices/${encodePathSegment(deviceId)}/api/status",
            bearer,
        )
    }

    /** Probe the singular account route before replacing a known-working Legacy transport. */
    suspend fun probeSingleBinding(baseUrl: String, bearer: String) {
        get<GatewayStatusDto>(baseUrl, "/api/status", bearer)
    }

    suspend fun signOut(
        baseUrl: String,
        bearer: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ) {
        deleteNoContent(baseUrl, "/v2/installations/current", bearer, idempotencyKey)
    }

    /**
     * Upserts this phone installation's push token (HG-94). The token is a wake-up address only —
     * the server sends a data-only hint and the phone still reads the durable Relay inbox.
     * Idempotent server-side; the key is sent for parity with every other `/v2` mutation.
     */
    suspend fun putPushRegistration(
        baseUrl: String,
        bearer: String,
        provider: String,
        token: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ) = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("provider", provider)
            put("token", token)
        }
        val request = Request.Builder().url(url(baseUrl, PUSH_REGISTRATION_PATH))
            .header("Authorization", "Bearer $bearer")
            .header("Idempotency-Key", idempotencyKey)
            .put(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA))
            .build()
        call(request).execute().use { response ->
            val responseBody = response.body.string()
            if (!response.isSuccessful) throw accountError(response.code, responseBody)
        }
    }

    /** Removes this installation's push registration. Idempotent: an absent one is still 204. */
    suspend fun deletePushRegistration(
        baseUrl: String,
        bearer: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ) {
        deleteNoContent(baseUrl, PUSH_REGISTRATION_PATH, bearer, idempotencyKey)
    }

    suspend fun requestEmailReauthenticationChallenge(
        baseUrl: String,
        email: String,
        bearer: String,
    ): EmailChallengeDto = post<EmailChallengeResponseDto>(
        baseUrl,
        "/v2/auth/reauth/email/challenges",
        buildJsonObject { put("email", email) },
        bearer,
    ).challenge

    suspend fun reauthenticateEmail(
        baseUrl: String,
        challengeId: String,
        email: String,
        code: String,
        scope: String,
        bearer: String,
        idempotencyKey: String,
    ): AccountReauthenticationGrantDto = post(
        baseUrl,
        "/v2/auth/reauth/email",
        buildJsonObject {
            put("challengeId", challengeId)
            put("email", email)
            put("code", code)
            put("scope", scope)
        },
        bearer,
        idempotencyKey,
    )

    suspend fun deleteAccount(
        baseUrl: String,
        bearer: String,
        grant: String,
        idempotencyKey: String,
    ) {
        deleteNoContent(
            baseUrl,
            "/v2/account",
            bearer,
            idempotencyKey,
            buildJsonObject {
                put("grant", grant)
                put("acknowledgedPermanentCloudDeletion", true)
            },
        )
    }

    private suspend inline fun <reified T> get(
        baseUrl: String,
        path: String,
        bearer: String?,
    ): T = execute(Request.Builder().url(url(baseUrl, path)).get().apply {
        bearer?.let { header("Authorization", "Bearer $it") }
    }.build())

    private suspend inline fun <reified T> post(
        baseUrl: String,
        path: String,
        body: JsonObject,
        bearer: String? = null,
        idempotencyKey: String? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): T {
        val request = Request.Builder().url(url(baseUrl, path)).apply {
            bearer?.let { header("Authorization", "Bearer $it") }
            idempotencyKey?.let { header("Idempotency-Key", it) }
        }.post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA)).build()
        return execute(request, dispatcher)
    }

    private suspend fun deleteNoContent(
        baseUrl: String,
        path: String,
        bearer: String,
        idempotencyKey: String,
        body: JsonObject? = null,
    ) = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url(baseUrl, path))
            .header("Authorization", "Bearer $bearer")
            .header("Idempotency-Key", idempotencyKey)
        val request = if (body == null) {
            builder.delete().build()
        } else {
            builder.delete(
                json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA),
            ).build()
        }
        call(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw accountError(response.code, body)
        }
    }

    private suspend inline fun <reified T> execute(
        request: Request,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): T = withContext(dispatcher) {
        call(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw accountError(response.code, body)
            json.decodeFromString<T>(body)
        }
    }

    // Authenticated synchronous calls may all be waiting in the recovery interceptor.
    // An elastic IO view gives refresh its own concurrency slot.
    private val refreshDispatcher = Dispatchers.IO.limitedParallelism(1)

    private fun call(request: Request) = okHttp.newCall(request).apply {
        timeout().timeout(ACCOUNT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun accountError(statusCode: Int, body: String): AccountApiException {
        val error = runCatching { json.decodeFromString<AccountErrorEnvelopeDto>(body).error }.getOrNull()
        return AccountApiException(
            statusCode = statusCode,
            errorCode = error?.code ?: "HR-ACCOUNT-001",
            retryable = error?.retryable ?: (statusCode >= 500),
            recoveryAction = error?.recoveryAction ?: "retry",
            correlationId = error?.correlationId,
        )
    }

    private fun url(baseUrl: String, path: String): String =
        "${normalizeGatewayBaseUrl(baseUrl).trimEnd('/')}$path"

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private companion object {
        val JSON_MEDIA = "application/json".toMediaType()
        const val ACCOUNT_TIMEOUT_SECONDS = 20L
        const val PUSH_REGISTRATION_PATH = "/v2/installations/current/push-registration"
    }
}
