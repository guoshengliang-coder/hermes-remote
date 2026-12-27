package com.hermes.client.data.repository

import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.HermesGatewayClient
import com.hermes.client.data.network.ServerEvent
import com.hermes.client.data.network.ServerRequests
import com.hermes.client.ui.chat.ApprovalChoice
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull

data class AttachedImage(
    val path: String,
    val width: Int? = null,
    val height: Int? = null,
)

data class AttachedFile(
    val name: String,
    val path: String?,
    val refText: String,
)

data class BackgroundProcess(
    val id: String,
    val command: String,
    val running: Boolean,
    val exitCode: Int? = null,
    val outputTail: String = "",
)

/** Result of `session.create`: the durable id plus the working directory the gateway resolved. */
data class CreatedSession(val id: String, val cwd: String?)

/** Workspace facts the gateway reports for a session (from `session.workspace.move` / `session.info`). */
data class WorkspaceInfo(val cwd: String?, val branch: String?, val gitRepoRoot: String?)

/** A "@" completion item: [text] is inserted, [display] shown, [meta] is a hint. */
data class PathItem(val text: String, val display: String, val meta: String)

/** `config.set model` can accept a pick without applying it yet. */
sealed interface ModelSwitchResult {
    data class Applied(val model: String, val warning: String?) : ModelSwitchResult
    data object ConfirmationRequired : ModelSwitchResult
    data object Deferred : ModelSwitchResult
}

class ModelSwitchUnconfirmedException(message: String) : IllegalStateException(message)

/** Hermes joins unrecognized whitespace-separated tokens back into the model name. */
internal fun modelSwitchValue(provider: String, model: String): String {
    require(provider.isNotBlank() && provider.none(Char::isWhitespace)) {
        "Hermes config.set cannot parse a provider slug containing whitespace"
    }
    require(model.isNotBlank() && model.split(Regex("\\s+")).none {
        it in setOf("--provider", "--reasoning", "--global", "--session", "--refresh", "--once")
    }) { "Hermes config.set cannot parse a model name containing switch flags" }
    return "$model --provider $provider --session"
}

enum class SessionAccessState {
    AVAILABLE,
    OWNED_BY_REQUESTER,
    OWNED_ELSEWHERE,
    UNKNOWN,
}

data class SessionAccess(
    val state: SessionAccessState,
    val running: Boolean?,
    val writable: Boolean?,
    val ownerSurface: String?,
)

/** The read-only in-memory state that Hermes Desktop and the Connector observer also query. */
enum class ActiveSessionStatus { STARTING, WORKING, WAITING, IDLE }

data class ActiveSession(
    val runtimeId: String,
    val storedId: String,
    val status: ActiveSessionStatus,
)

data class ActiveSessionsSnapshot(val sessions: List<ActiveSession>)

internal fun parseActiveSessions(result: JsonElement): ActiveSessionsSnapshot {
    val rows = ((result as? JsonObject)?.get("sessions") as? JsonArray)
        ?: throw IllegalArgumentException("session.active_list has no sessions array")
    return ActiveSessionsSnapshot(rows.map { row ->
        val item = row as? JsonObject ?: throw IllegalArgumentException("invalid active session")
        val runtimeId = (item["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("active session has no runtime id")
        val storedId = (item["session_key"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("active session has no stored id")
        val status = when ((item["status"] as? JsonPrimitive)?.contentOrNull) {
            "starting" -> ActiveSessionStatus.STARTING
            "working" -> ActiveSessionStatus.WORKING
            "waiting" -> ActiveSessionStatus.WAITING
            "idle" -> ActiveSessionStatus.IDLE
            else -> throw IllegalArgumentException("invalid active session status")
        }
        ActiveSession(runtimeId, storedId, status)
    })
}

// Only opt-in paged project rows use turn leases. The similarly named REST
// field is a five-minute recency heuristic and must never feed this parser.
internal fun projectRunFlags(result: JsonElement, profile: String): Map<String, Boolean> {
    val projects = (result as? JsonObject)?.get("projects") as? JsonArray ?: return emptyMap()
    val flags = mutableMapOf<String, Boolean>()
    val seen = mutableSetOf<String>()
    for (item in projects) {
        val project = item as? JsonObject ?: return emptyMap()
        for (field in listOf("previewSessions", "shelfSessions")) {
            val rows = project[field] as? JsonArray ?: return emptyMap()
            for (element in rows) {
                val row = element as? JsonObject ?: return emptyMap()
                if (row["profile"] != JsonPrimitive(profile)) continue
                val id = (row["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                if (!seen.add(id)) {
                    flags.remove(id)
                    continue
                }
                val flag = row["is_active"] as? JsonPrimitive ?: continue
                if (!flag.isString) flag.booleanOrNull?.let { flags[id] = it }
            }
        }
    }
    return flags
}

class ChatRepository(private val client: HermesGatewayClient) {
    /**
     * Identifies this client to Hermes on `session.create` and `session.resume`.
     *
     * Hermes stores whatever the caller passes (`_resolve_session_source` returns an explicit value
     * unchanged) and derives the agent's platform — and therefore its system-prompt capability
     * block — from it. Sending nothing made Hermes fall back to its environment guess, `tui`, which
     * is indistinguishable from a real terminal and whose prompt block states there is no
     * attachment channel and that `MEDIA:` tags are not intercepted. Both claims are false here:
     * the app renders `MEDIA:` as a downloadable file card. The agent was faithfully obeying a
     * prompt that did not describe this client.
     *
     * The matching capability text lives in the Mac's `~/.hermes/config.yaml` under
     * `platform_hints.hermes_remote` — Hermes' supported config override, so no Hermes source is
     * patched and an upgrade cannot clobber it. See docs/HERMES_CONTRACT.md.
     *
     * Sent on resume as well, so sessions stored before this shipped also get the right platform.
     */
    private val clientSource = "hermes_remote"

    internal val liveModels get() = client.liveModels
    internal val connectionGeneration: Int get() = client.connectionGeneration

    val events: SharedFlow<ServerEvent> get() = client.events
    val connectionState: StateFlow<ConnectionState> get() = client.connectionState

    /** See [com.hermes.client.data.network.HermesGatewayClient.consecutiveDroppedConnections]. */
    val consecutiveDroppedConnections: Int get() = client.consecutiveDroppedConnections

    fun connect(trigger: com.hermes.client.data.network.ConnectionRecoveryTrigger = com.hermes.client.data.network.ConnectionRecoveryTrigger.AUTOMATIC) = client.connect(trigger)
    fun disconnect() = client.close("chat repository disconnect")

    /** Force an immediate reconnect, skipping the backoff wait (user tapped "Retry"). */
    fun reconnect(trigger: com.hermes.client.data.network.ConnectionRecoveryTrigger = com.hermes.client.data.network.ConnectionRecoveryTrigger.MANUAL) = client.reconnectNow(trigger)

    /**
     * Creates a new session. [profile] MUST be the active profile: the gateway binds the session to
     * a per-profile state.db at creation time, and with no profile it defaults to the gateway's
     * launch profile. Messages then persist under that default profile, but the session list is
     * scoped to the active profile — so a chat created (and messaged) under the wrong profile is
     * invisible in both the app and the desktop. Same per-profile rule as [resume].
     *
     * [cwd] is the project folder the session should work in. Only an explicit cwd is persisted as
     * the session's workspace; omitted, the session lands in the gateway's launch directory (the
     * default project). The returned [CreatedSession.cwd] is the folder the gateway actually
     * resolved, so a caller can detect a requested folder that no longer exists on the Mac.
     */
    private fun confirmProfile(expected: String?, result: JsonObject?) {
        if (expected.isNullOrBlank()) return
        val info = result?.get("info") as? JsonObject
        if (info?.get("profile_name")?.jsonPrimitive?.contentOrNull != expected) {
            throw com.hermes.client.data.error.SessionOwnerUnconfirmed()
        }
    }

    suspend fun createSession(profile: String? = null, cwd: String? = null): CreatedSession {
        val result = client.call("session.create", buildJsonObject {
            put("source", clientSource)
            if (!profile.isNullOrBlank()) put("profile", profile)
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        })
        val obj = result.jsonObject
        // session.create returns an ephemeral in-memory `session_id` plus the durable
        // `stored_session_id`. Navigation must use the durable id: ChatViewModel.open()
        // resumes it into a fresh live handle before the first prompt. Passing the live
        // id back to session.resume fails for a zero-message session because no DB row
        // exists yet (`session not found`). Older gateways may omit stored_session_id.
        val id = obj["stored_session_id"]?.jsonPrimitive?.contentOrNull
            ?: obj["session_id"]?.jsonPrimitive?.contentOrNull
            ?: error("session.create returned no id")
        confirmProfile(profile, obj)
        val resolvedCwd = (obj["info"] as? JsonObject)?.get("cwd")?.jsonPrimitive?.contentOrNull?.ifBlank { null }
        return CreatedSession(id = id, cwd = resolvedCwd)
    }

    /**
     * Re-homes a stored session into another project folder (`session.workspace.move`). Targets
     * the durable session key, so it works for sessions with no live agent; a live agent follows
     * through the runtime path. The gateway refuses while the session is mid-turn (4009) and when
     * the folder does not exist on the Mac (4017) — see [com.hermes.client.ui.sessions.workspaceMoveError].
     */
    suspend fun moveWorkspace(
        sessionKey: String,
        cwd: String,
        profile: String? = null,
        deviceId: String? = null,
    ): WorkspaceInfo {
        val result = client.callWorkspaceMove(buildJsonObject {
            put("session_key", sessionKey)
            put("cwd", cwd)
            if (!profile.isNullOrBlank()) put("profile", profile)
        }, expectedDeviceId = deviceId)
        val obj = result.jsonObject
        return WorkspaceInfo(
            cwd = obj["cwd"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: cwd,
            branch = obj["branch"]?.jsonPrimitive?.contentOrNull?.ifBlank { null },
            gitRepoRoot = obj["git_repo_root"]?.jsonPrimitive?.contentOrNull?.ifBlank { null },
        )
    }

    /**
     * Resumes a session. The gateway accepts the stored (REST) id but returns a NEW short
     * live handle in `session_id` — callers MUST use that returned id for subsequent
     * submit/interrupt and for filtering streamed events. Returns null if not present.
     *
     * [profile] MUST be the active profile: the gateway resolves session.resume against a
     * per-profile state.db, and without it a session that lives in a non-default profile is
     * reported "session not found" (4007) — which then fails the next prompt.submit too. Once
     * resume succeeds, the live handle it returns is profile-independent (resolved in-memory),
     * so only resume needs the profile.
     */
    suspend fun resume(sessionId: String, profile: String? = null): String? {
        val result = client.call("session.resume", buildJsonObject {
            put("session_id", sessionId)
            put("source", clientSource)
            // The app reads history through the chunked REST endpoint and reads the live
            // handle, optional model information and `open_requests` from this answer, so it asks for no transcript at all.
            // A transcript here repeats every historical base64 image and can exceed the relay
            // frame before the handle reaches us (HG-65/HG-69). `omit_messages` is upstream's own
            // flag for exactly this (Desktop sends it) and means the same in f159e581 and 17b5df02;
            // the earlier `inline_images=false` came from managed patch 020 and 17b5df02 rejects it
            // with 4000. It also makes upstream's runaway-transcript guard count the tip segment
            // only, as for Desktop. See docs/HERMES_CONTRACT.md section 3.
            put("omit_messages", true)
            if (!profile.isNullOrBlank()) put("profile", profile)
        })
        // `open_requests` in this answer is handled by the socket itself, in frame order
        // (HermesGatewayClient.onResumeAnswered).
        confirmProfile(profile, result as? JsonObject)
        return (result as? JsonObject)?.get("session_id")?.jsonPrimitive?.content
    }

    /**
     * Read-only cross-process ownership and run-state inspection. This does not resume, activate,
     * or acquire the session. Callers must fail open when an older Hermes does not implement it;
     * `prompt.submit`'s 4090 remains the compatibility backstop.
     */
    suspend fun sessionAccess(
        sessionId: String,
        profile: String? = null,
        liveSessionId: String? = null,
    ): SessionAccess {
        val result = client.call("session.access", buildJsonObject {
            put("session_id", sessionId)
            if (!profile.isNullOrBlank()) put("profile", profile)
            if (!liveSessionId.isNullOrBlank()) put("live_session_id", liveSessionId)
        }).jsonObject
        val state = when (result["state"]?.jsonPrimitive?.contentOrNull) {
            "available" -> SessionAccessState.AVAILABLE
            "owned_by_requester" -> SessionAccessState.OWNED_BY_REQUESTER
            "owned_elsewhere" -> SessionAccessState.OWNED_ELSEWHERE
            else -> SessionAccessState.UNKNOWN
        }
        return SessionAccess(
            state = state,
            running = result["running"]?.jsonPrimitive?.booleanOrNull,
            writable = result["writable"]?.jsonPrimitive?.booleanOrNull,
            ownerSurface = result["owner_surface"]?.jsonPrimitive?.contentOrNull,
        )
    }

    /** A current-status query only: unlike session.resume, it cannot attach to a PC-owned run. */
    suspend fun activeSessions(profile: String? = null): ActiveSessionsSnapshot =
        parseActiveSessions(client.call("session.active_list", buildJsonObject {
            if (!profile.isNullOrBlank()) put("profile", profile)
        }))

    internal suspend fun projectRuns(profile: String, device: String?, generation: Int): Map<String, Boolean> =
        client.projectRunSnapshot(profile, device, generation)?.let { projectRunFlags(it, profile) }.orEmpty()

    suspend fun submit(sessionId: String, text: String, queueOnly: Boolean = false) {
        client.call("prompt.submit", buildJsonObject {
            put("session_id", sessionId)
            put("text", text)
            if (queueOnly) put("queued", true)
        })
    }

    /**
     * Execute a slash command (e.g. "/help", "/model …"). Returns the command's text output
     * (the gateway's `output` field) so callers can surface the result — a `/model` switch, for
     * instance, reports success or an error like "Could not resolve credentials for …" here. A
     * transport/worker failure (e.g. "slash worker closed pipe") throws instead.
     */
    suspend fun slashExec(sessionId: String, command: String): String? {
        val result = client.call("slash.exec", buildJsonObject {
            put("session_id", sessionId)
            put("command", command)
        })
        return result.jsonObject["output"]?.jsonPrimitive?.content
    }

    /** "@" path/mention completions (complete.path → {items:[{text,display,meta}]}). */
    suspend fun completePath(sessionId: String, word: String): List<PathItem> {
        val result = client.call("complete.path", buildJsonObject {
            put("session_id", sessionId)
            put("word", word)
        })
        val items = result.jsonObject["items"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return items.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val text = o["text"]?.jsonPrimitive?.content ?: return@mapNotNull null
            PathItem(
                text = text,
                display = o["display"]?.jsonPrimitive?.content ?: text,
                meta = o["meta"]?.jsonPrimitive?.content ?: "",
            )
        }
    }

    /**
     * Current reasoning effort for [sessionId] (`config.get {key:"reasoning"}` — the same RPC
     * the Hermes desktop client uses). Returns e.g. "medium", "none" (thinking off), or "" when
     * the provider default applies.
     */
    suspend fun reasoningGet(sessionId: String): String? {
        val result = client.call("config.get", buildJsonObject {
            put("key", "reasoning")
            put("session_id", sessionId)
        })
        return result.jsonObject["value"]?.jsonPrimitive?.content
    }

    /**
     * Session-scoped reasoning-effort override (`config.set {key:"reasoning"}` without a scope —
     * deliberately never `scope:"global"`, mirroring the desktop picker which never rewrites the
     * profile default).
     */
    suspend fun reasoningSet(sessionId: String, value: String) {
        client.call("config.set", buildJsonObject {
            put("key", "reasoning")
            put("session_id", sessionId)
            put("value", value)
        })
    }

    /** Direct session switch, without starting Hermes' slash-command worker. */
    suspend fun switchSessionModel(
        sessionId: String, provider: String, model: String, confirmed: Boolean = false,
    ): ModelSwitchResult {
        val result = client.call("config.set", buildJsonObject {
            put("key", "model")
            put("session_id", sessionId)
            put("value", modelSwitchValue(provider, model))
            if (confirmed) put("confirm_expensive_model", true)
        }) as? JsonObject ?: throw ModelSwitchUnconfirmedException("config.set model returned no object")
        if (result["confirm_required"]?.jsonPrimitive?.booleanOrNull == true) {
            return ModelSwitchResult.ConfirmationRequired
        }
        if (result["deferred"]?.jsonPrimitive?.booleanOrNull == true) {
            return ModelSwitchResult.Deferred
        }
        val applied = (result["value"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw ModelSwitchUnconfirmedException("config.set model returned no applied value")
        val scope = (result["scope"] as? JsonPrimitive)?.contentOrNull
        if (result.containsKey("scope") && scope != "session") {
            throw ModelSwitchUnconfirmedException("config.set model returned unexpected scope: $scope")
        }
        return ModelSwitchResult.Applied(
            applied, result["warning"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        )
    }

    /** Fetch the slash-command catalog for the composer palette ("pairs" = [[name, desc], …]). */
    suspend fun commandsCatalog(): List<Pair<String, String>> {
        val result = client.call("commands.catalog", buildJsonObject {})
        val arr = result.jsonObject["pairs"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return arr.mapNotNull { el ->
            val pair = runCatching { el.jsonArray }.getOrNull() ?: return@mapNotNull null
            val name = pair.getOrNull(0)?.jsonPrimitive?.content ?: return@mapNotNull null
            val desc = pair.getOrNull(1)?.jsonPrimitive?.content ?: ""
            name to desc
        }
    }

    suspend fun interrupt(sessionId: String) {
        client.call("session.interrupt", buildJsonObject { put("session_id", sessionId) })
    }

    /** Attach an image (base64 data) to the session; included with the next prompt. */
    suspend fun attachImageBytes(sessionId: String, dataBase64: String, mimeType: String): AttachedImage {
        val result = client.call("image.attach_bytes", buildJsonObject {
            put("session_id", sessionId)
            // Current Hermes uses content_base64; `data` was a legacy alias.
            put("content_base64", dataBase64)
            // `ext` WINS over upstream's own magic-byte sniff (`_sniff_image_ext` checks the hint
            // first, in both versions), so it is only sent when it names what the bytes actually
            // are. It replaced `mime_type`, which no version declares and 17b5df02 answers with 4000.
            imageExtensionOf(dataBase64)?.let { put("ext", it) }
        })
        val obj = result.jsonObject
        return AttachedImage(
            path = obj["path"]?.jsonPrimitive?.content
                ?: error("image.attach_bytes returned no path"),
            width = obj["width"]?.jsonPrimitive?.intOrNull,
            height = obj["height"]?.jsonPrimitive?.intOrNull,
        )
    }

    suspend fun attachImagePath(sessionId: String, path: String): AttachedImage {
        val obj = client.call("image.attach", buildJsonObject {
            put("session_id", sessionId)
            put("path", path)
        }).jsonObject
        return AttachedImage(
            path = obj["path"]?.jsonPrimitive?.content ?: path,
            width = obj["width"]?.jsonPrimitive?.intOrNull,
            height = obj["height"]?.jsonPrimitive?.intOrNull,
        )
    }

    /** Render a remotely-selected PDF into Hermes vision pages for the next prompt. */
    suspend fun attachPdfBytes(sessionId: String, dataBase64: String, filename: String) {
        client.call("pdf.attach", buildJsonObject {
            put("session_id", sessionId)
            put("content_base64", dataBase64)
            put("filename", filename)
        })
    }

    suspend fun attachPdfPath(sessionId: String, path: String) {
        client.call("pdf.attach", buildJsonObject {
            put("session_id", sessionId)
            put("path", path)
        })
    }

    /** Stage a non-image client file and return the @file reference required by prompt.submit. */
    suspend fun attachFileBytes(
        sessionId: String,
        dataBase64: String,
        mimeType: String,
        filename: String,
    ): AttachedFile {
        val result = client.call("file.attach", buildJsonObject {
            put("session_id", sessionId)
            put("name", filename)
            put("data_url", "data:$mimeType;base64,$dataBase64")
        }).jsonObject
        return AttachedFile(
            name = result["name"]?.jsonPrimitive?.contentOrNull ?: filename,
            path = result["path"]?.jsonPrimitive?.contentOrNull,
            refText = result["ref_text"]?.jsonPrimitive?.contentOrNull
                ?: error("file.attach returned no ref_text"),
        )
    }

    suspend fun attachFilePath(sessionId: String, path: String, filename: String): AttachedFile {
        val result = client.call("file.attach", buildJsonObject {
            put("session_id", sessionId)
            put("path", path)
            put("name", filename)
        }).jsonObject
        return AttachedFile(
            name = result["name"]?.jsonPrimitive?.contentOrNull ?: filename,
            path = result["path"]?.jsonPrimitive?.contentOrNull ?: path,
            refText = result["ref_text"]?.jsonPrimitive?.contentOrNull
                ?: error("file.attach returned no ref_text"),
        )
    }

    /** Session-scoped background processes, matching Hermes Desktop's process status source. */
    suspend fun listProcesses(sessionId: String): List<BackgroundProcess> {
        val result = client.call("process.list", buildJsonObject { put("session_id", sessionId) })
        val items = result.jsonObject["processes"]?.let { runCatching { it.jsonArray }.getOrNull() }
            ?: return emptyList()
        return items.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = listOf("session_id", "process_id", "id")
                .firstNotNullOfOrNull { key -> obj[key]?.jsonPrimitive?.contentOrNull }
                ?: return@mapNotNull null
            val status = obj["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val exitCode = obj["exit_code"]?.jsonPrimitive?.intOrNull
            BackgroundProcess(
                id = id,
                command = obj["command"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                running = status.equals("running", true) || (status.isBlank() && exitCode == null),
                exitCode = exitCode,
                outputTail = obj["output_tail"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }
    }

    /** Hermes' parent-session roster of currently live delegated children. */
    suspend fun listSubagents(sessionId: String): List<SubagentStatus> {
        val result = client.call("subagent.list", buildJsonObject { put("session_id", sessionId) })
        return parseSubagentSnapshot(result.jsonObject, System.currentTimeMillis())
    }

    /**
     * Answer an approval. [serverRequestId] is set when the card came from a server→client request
     * (newer Hermes): the answer then goes to exactly that request through `request.answer`, which
     * cannot land on a different approval and says `expired` when the request is gone — timed out,
     * the run stopped, or answered on another surface. Otherwise it is the older `approval.respond`
     * RPC, which answers nothing checkable, and this returns "".
     */
    suspend fun respondApproval(sessionId: String, choice: ApprovalChoice, serverRequestId: String? = null): String {
        if (!serverRequestId.isNullOrBlank()) {
            return answerServerRequest(serverRequestId, buildJsonObject { put("choice", choice.wire) })
        }
        client.call("approval.respond", buildJsonObject {
            put("session_id", sessionId)
            // Only `choice`: upstream never read an `approved` flag (f159e581 included), and newer
            // Hermes rejects any key its contract does not declare with 4000.
            put("choice", choice.wire)
        })
        return ""
    }

    /** `request.answer {id, result}` → `"ok"` or `"expired"`. */
    private suspend fun answerServerRequest(id: String, result: JsonObject): String {
        val answered = client.call(ServerRequests.ANSWER_METHOD, buildJsonObject {
            put("id", id)
            put("result", result)
        })
        return (answered as? JsonObject)?.get("status")?.let { (it as? JsonPrimitive)?.content }.orEmpty()
    }

    /**
     * Returns the server's status string: "ok" when the pending request was released with this
     * answer, "expired" when the request was already gone server-side (timeout, interrupt, or a
     * concurrent release) — the agent never sees an answer delivered onto an expired request.
     *
     * [serverRequest] marks a card raised by a server→client `clarify` request (newer Hermes), for
     * which `clarify.respond` no longer exists: one batch answer is locked with `clarify.lock`
     * (which says `ok`/`expired`, and whose last lock resolves the request), while a single answer,
     * a skip or a cancel-all is `request.answer {id, result:{answer}}`, which says the same.
     */
    suspend fun respondClarify(
        sessionId: String,
        requestId: String,
        answer: String,
        questionId: String? = null,
        serverRequest: Boolean = false,
    ): String {
        if (serverRequest) {
            if (!questionId.isNullOrEmpty()) {
                val locked = client.call(ServerRequests.CLARIFY_LOCK_METHOD, buildJsonObject {
                    put("request_id", requestId)
                    put("question_id", questionId)
                    put("answer", answer)
                })
                return (locked as? JsonObject)?.get("status")?.let { (it as? JsonPrimitive)?.content }.orEmpty()
            }
            return answerServerRequest(requestId, buildJsonObject { put("answer", answer) })
        }
        val result = client.call("clarify.respond", buildJsonObject {
            put("session_id", sessionId)
            put("request_id", requestId)
            put("answer", answer)
            // Batch clarifies lock one answer at a time; the server keys them by qid.
            if (!questionId.isNullOrEmpty()) put("question_id", questionId)
        })
        return (result as? JsonObject)?.get("status")?.let { (it as? JsonPrimitive)?.content }.orEmpty()
    }
}

/**
 * The `image.attach_bytes` `ext` for what these base64 bytes actually are, or null to leave it to
 * upstream. Only types upstream accepts (`cli._IMAGE_EXTENSIONS`, identical in f159e581 and 17b5df02)
 * and that upstream's own sniff would not get wrong: a HEIC is not in that set at all, so naming it
 * would only turn a fallback into a 4016.
 */
internal fun imageExtensionOf(dataBase64: String): String? {
    val head = runCatching {
        java.util.Base64.getMimeDecoder().decode(dataBase64.take(32).let { it.take(it.length / 4 * 4) })
    }.getOrNull() ?: return null
    fun startsWith(vararg bytes: Int) =
        head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
    return when {
        startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "png"
        startsWith(0xFF, 0xD8, 0xFF) -> "jpg"
        startsWith(0x47, 0x49, 0x46, 0x38) -> "gif"
        head.size >= 12 && startsWith(0x52, 0x49, 0x46, 0x46) &&
            head[8] == 'W'.code.toByte() && head[9] == 'E'.code.toByte() &&
            head[10] == 'B'.code.toByte() && head[11] == 'P'.code.toByte() -> "webp"
        startsWith(0x42, 0x4D) -> "bmp"
        startsWith(0x49, 0x49, 0x2A, 0x00) || startsWith(0x4D, 0x4D, 0x00, 0x2A) -> "tiff"
        else -> null
    }
}
