package com.hermes.client.data.network

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable data class StatusDto(val ok: Boolean = true)

@Serializable data class GatewayStatusDto(
    val version: String? = null,
    @SerialName("gateway_running") val gatewayRunning: Boolean = false,
    @SerialName("gateway_state") val gatewayState: String? = null,
)

@Serializable data class SessionDto(
    // The gateway returns the session id under "id" (not "session_id").
    @SerialName("id") val sessionId: String,
    val title: String? = null,
    val model: String? = null,
    val provider: String? = null,
    @SerialName("last_active") val lastActive: Double? = null,
    @SerialName("message_count") val messageCount: Int = 0,
    val profile: String? = null,
    @SerialName("is_default_profile") val isDefaultProfile: Boolean = false,
    val archived: Boolean = false,
    val cwd: String? = null,
    val source: String? = null,
    @SerialName("git_branch") val gitBranch: String? = null,
    @SerialName("git_repo_root") val gitRepoRoot: String? = null,
    /**
     * Who the gateway is talking to on a messaging platform. Upstream fills this for a group and
     * leaves it EMPTY for a direct message — measured on a live Hermes, where every `dm` row had
     * a blank one — so it cannot carry the whole label on its own; see [chatType].
     */
    @SerialName("display_name") val displayName: String? = null,
    /** `dm` or `group` on a messaging-platform session; absent on local ones. */
    @SerialName("chat_type") val chatType: String? = null,
    /**
     * Upstream's mutation fence (Hermes ≥ 0.22.5, enforced 2026-10-16): PATCH/DELETE must echo it
     * as `expected_revision` or the write is refused with 409 `client_upgrade_required` — the
     * silent no-op behind HG-250. Null when an older Hermes omits it; callers then send 0.
     */
    @SerialName("runtime_revision") val runtimeRevision: Int? = null,
    val pinned: Boolean? = null,
    @SerialName("_lineage_root_id") val lineageRootId: String? = null,
)
@Serializable data class SessionListDto(val sessions: List<SessionDto> = emptyList())

/**
 * Cross-profile session list (`/api/profiles/sessions`). Unlike `/api/sessions?profile=`,
 * every session here carries its true `profile`, so the list can show all tenants at once
 * with each session under the profile it actually belongs to. [profileTotals] maps profile
 * name → session count (used for group headers); [errors] lists any profiles that failed to load.
 */
@Serializable data class ProfileSessionsDto(
    val sessions: List<SessionDto> = emptyList(),
    val total: Int = 0,
    @SerialName("profile_totals") val profileTotals: Map<String, Int> = emptyMap(),
    // Older Hermes omits the cursor echo; modern Hermes also reports structured profile errors.
    val errors: List<JsonElement> = emptyList(),
    val offset: Int? = null,
    val limit: Int? = null,
)

@Serializable data class MessageDto(
    // The gateway returns a numeric message id, and content may be null (e.g. tool-only turns).
    val id: Int? = null,
    val role: String,
    /**
     * Usually a plain string. A turn that carried attachments comes back as an ARRAY of content
     * blocks instead, which is why this goes through [MessageContentSerializer] — see its comment
     * for what one such row used to cost.
     */
    @Serializable(with = MessageContentSerializer::class) val content: String? = null,
    /**
     * Hermes' own column name for the message time: `timestamp REAL NOT NULL`, Unix **seconds** as
     * a float (docs/HERMES_CONTRACT.md §1b). Every message has one — the column is NOT NULL.
     *
     * The client used to model only [createdAt] below, a field upstream never emits, so every
     * message loaded from history came back timeless and only live-streamed ones carried a stamp.
     * The 我的提问 list showed times on recent prompts and none on older ones (HG-4).
     */
    val timestamp: Double? = null,
    // Kept as a fallback: no upstream Hermes emits this, but a future gateway or a recorded
    // fixture might, and an ISO string costs nothing to accept.
    @SerialName("created_at") val createdAt: String? = null,
    /** Upstream display-only projection of a compaction carrier; raw content stays for audit. */
    @SerialName("display_content")
    @Serializable(with = MessageContentSerializer::class) val displayContent: String? = null,
    // Server-injected timeline markers (async_delegation_complete, model_switch, hidden, …).
    // Optional: older gateways and plain user turns simply omit them.
    @SerialName("finish_reason") val finishReason: String? = null,
    @SerialName("message_uid") val messageUid: String? = null,
    @SerialName("absorbed_message_uids") val absorbedMessageUids: kotlinx.serialization.json.JsonElement? = null,
    @SerialName("display_kind") val displayKind: String? = null,
    @SerialName("display_metadata") val displayMetadata: kotlinx.serialization.json.JsonObject? = null,
    // Reasoning as Hermes persists it. Both columns carry the same text; reasoning_content is the
    // one populated more often, so it is preferred. Absent on user turns and older gateways.
    val reasoning: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    // The assistant turn's tool calls in OpenAI shape ({id, function: {name, arguments}}). Hermes
    // returns a parsed array; kept as a JsonElement so a stringified array still maps.
    @SerialName("tool_calls") val toolCalls: kotlinx.serialization.json.JsonElement? = null,
    // On a role="tool" result row: which call this answers, and the tool that produced it.
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("tool_name") val toolName: String? = null,
    @SerialName("hr_preview") val historyPreview: HistoryPreviewDto? = null,
)

@Serializable data class HistoryPreviewDto(
    val fields: List<String> = emptyList(),
    val offset: Int = 0,
    val sessionId: String = "",
    val profile: String? = null,
)
@Serializable data class MessagesDto(val messages: List<MessageDto> = emptyList())

/** Which end of a transcript `GET /api/sessions/{id}/messages` pages from (upstream `order`). */
enum class MessageOrder(val wire: String) {
    /** Page backward from the newest row; rows within a page stay chronological. */
    LATEST("latest"),
    OLDEST("oldest"),
}

/**
 * Reads a message's `content` whether upstream wrote a string or a list of content blocks.
 *
 * Hermes stores most turns as a plain string, but a turn carrying attachments comes back as
 * `[{"type":"text","text":"…"}, {"type":"image_url", …}]`. The client modelled only the string, so
 * a single such row did not lose that row -- it made the WHOLE `/api/sessions/{id}/messages`
 * response unparseable, and the chat screen showed 无法加载历史消息 for a conversation whose other
 * fifty turns were perfectly readable (HG-64). It also silently disabled the finished-run self-heal
 * (HG-59), which has to read the transcript before it can retire a stale phase, so those
 * conversations kept spinning too (HG-61).
 *
 * Flattening here rather than at every call site keeps `content` a String for
 * [com.hermes.client.domain] and keeps the tolerance in one place. The shape is upstream's and we
 * can neither own it nor version-negotiate it (docs/HERMES_CONTRACT.md §1b), so this is deliberately
 * wide: an unknown block type is skipped, never thrown on.
 */
object MessageContentSerializer : KSerializer<String?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.hermes.client.data.network.MessageContent", PrimitiveKind.STRING).nullable

    override fun deserialize(decoder: Decoder): String? {
        // A non-JSON decoder (a test fixture, a future format) still gets the old behaviour.
        val json = decoder as? JsonDecoder ?: return decoder.decodeString()
        return flatten(json.decodeJsonElement())
    }

    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }

    private fun flatten(element: JsonElement): String? = when (element) {
        // JsonNull is a JsonPrimitive, and contentOrNull already answers null for it.
        is JsonPrimitive -> element.contentOrNull
        is JsonArray -> element.mapNotNull(::blockText).joinToString("\n").ifBlank { null }
        is JsonObject -> blockText(element)
    }

    private fun blockText(element: JsonElement): String? {
        if (element is JsonPrimitive) return element.contentOrNull?.takeIf { it.isNotBlank() }
        val block = element as? JsonObject ?: return null
        (block["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        return attachmentReference(block)
    }

    /**
     * A non-text block is only worth keeping when it names something the app can actually show, and
     * the one grammar the renderer already understands is `@image:` (docs/HERMES_CONTRACT.md §4).
     * Anything else -- an inline base64 payload, a block type we have never seen -- is dropped
     * rather than turned into a placeholder the user would have to read.
     */
    private fun attachmentReference(block: JsonObject): String? {
        val direct = ATTACHMENT_REFERENCE_KEYS.firstNotNullOfOrNull {
            (block[it] as? JsonPrimitive)?.contentOrNull?.takeIf { value -> value.isNotBlank() }
        }
        val nested = (block["image_url"] as? JsonObject)
            ?.let { (it["url"] as? JsonPrimitive)?.contentOrNull }
            ?.takeIf { it.isNotBlank() }
        val reference = (direct ?: nested)?.trim() ?: return null
        val renderable = reference.startsWith("/") ||
            reference.startsWith("http://") ||
            reference.startsWith("https://")
        return if (renderable) "@image:" + reference else null
    }

    private val ATTACHMENT_REFERENCE_KEYS = listOf("url", "path", "file_path", "source")
}

/** Optional roster hints must never make a whole role list undecodable. */
object ProfileHintSerializer : KSerializer<String?> {
    override val descriptor = PrimitiveSerialDescriptor("ProfileHint", PrimitiveKind.STRING).nullable
    override fun deserialize(decoder: Decoder): String? {
        val raw = (decoder as JsonDecoder).decodeJsonElement() as? JsonPrimitive ?: return null
        return raw.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
    }

    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }
}

@Serializable data class ProfileDto(
    val name: String,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("bot_title") val botTitle: String? = null,
    @Serializable(with = ProfileHintSerializer::class) val model: String? = null,
    @Serializable(with = ProfileHintSerializer::class) val provider: String? = null,
)
@Serializable data class ProfilesDto(val profiles: List<ProfileDto> = emptyList())
@Serializable data class ActiveProfileDto(val active: String? = null, val current: String? = null)

/** Flattened, UI-facing option (provider slug + fully-qualified model string). */
data class ModelOptionDto(
    val provider: String,
    val model: String,
    val label: String? = null,
)

/** Real /api/model/options shape: providers each carry a list of model-name strings. */
@Serializable data class ModelProviderDto(
    val slug: String,
    val name: String? = null,
    @SerialName("is_current") val isCurrent: Boolean = false,
    val models: List<String> = emptyList(),
)
@Serializable data class ModelOptionsDto(val providers: List<ModelProviderDto> = emptyList())

@Serializable data class RelayDeviceDto(
    @SerialName("deviceId") val deviceId: String,
    val online: Boolean = false,
)

/** Relay /health — connector count plus the per-device list (additive, gateway ≥ this change). */
@Serializable data class RelayHealthDto(
    val ok: Boolean = false,
    val connectors: Int = 0,
    val devices: List<RelayDeviceDto> = emptyList(),
)

@Serializable data class SessionStatsDto(
    val total: Int = 0,
    @SerialName("active_store") val activeStore: Int = 0,
    val archived: Int = 0,
    val messages: Int = 0,
)

/**
 * One gateway search hit. The gateway (upstream `/api/sessions/search`) collapses hits by
 * conversation and enriches each with the session row, so a hit carries enough to render a
 * list row without a second lookup. Every enrichment field is optional: an older gateway that
 * returns only `session_id` + `snippet` still parses.
 */
@Serializable data class SearchResultDto(
    @SerialName("session_id") val sessionId: String,
    val snippet: String? = null,
    val model: String? = null,
    val role: String? = null,
    val title: String? = null,
    val archived: Boolean = false,
    /** Epoch seconds (float), same unit as [SessionDto.lastActive]. */
    @SerialName("last_active") val lastActive: Double? = null,
    val source: String? = null,
    @SerialName("message_count") val messageCount: Int = 0,
)
@Serializable data class SearchResultsDto(val results: List<SearchResultDto> = emptyList())

@Serializable data class SkillDto(
    val name: String,
    val description: String? = null,
    val category: String? = null,
    val enabled: Boolean = false,
)

@Serializable data class CronScheduleDto(
    val kind: String? = null,
    val expr: String? = null,
    val display: String? = null,
)

/**
 * Hermes' own durable claim on a job that is being fired right now (`cron/jobs.py`'s
 * `claim_job_for_fire`). Its presence is the only live "this job is running" signal the job record
 * carries: `state` stays `scheduled` and `last_run_at` is only stamped when the run ENDS. Consumed
 * because `POST .../trigger` runs the job synchronously and a long job outlives the REST timeout —
 * see docs/HERMES_CONTRACT.md.
 */
@Serializable data class CronFireClaimDto(
    val at: String? = null,
    val by: String? = null,
)
@Serializable data class CronJobDto(
    val id: String,
    val name: String? = null,
    val schedule: CronScheduleDto? = null,
    @SerialName("schedule_display") val scheduleDisplay: String? = null,
    val enabled: Boolean = true,
    val state: String? = null,
    // These arrive as ISO-8601 strings (e.g. "2026-06-20T09:00:00-05:00"), not epoch numbers.
    @SerialName("paused_at") val pausedAt: String? = null,
    @SerialName("next_run_at") val nextRunAt: String? = null,
    @SerialName("last_run_at") val lastRunAt: String? = null,
    @SerialName("last_status") val lastStatus: String? = null,
    @SerialName("last_error") val lastError: String? = null,
    // `delivery_failed` 是一个独立于 error/failed 的终态：agent 跑成功了，但输出没送到
    // 目标渠道，详情在 lastDeliveryError（此时 lastError 为 null）。
    @SerialName("last_delivery_error") val lastDeliveryError: String? = null,
    /** 投递落点：`local`（只存不发，服务端缺省）/ `origin` / 任意已连接渠道名。 */
    val deliver: String? = null,
    val profile: String? = null,
    val model: String? = null,
    val prompt: String? = null,
    @SerialName("fire_claim") val fireClaim: CronFireClaimDto? = null,
) {
    val scheduleText: String get() = scheduleDisplay ?: schedule?.display ?: schedule?.expr ?: "—"
    val isPaused: Boolean get() = pausedAt != null || state == "paused"
    /** A fire claim is held, i.e. some scheduler is executing this job at this moment. */
    val isRunning: Boolean get() = fireClaim != null
}

@Serializable data class CronRunDto(
    val id: String,
    @SerialName("started_at") val startedAt: Double? = null,
    @SerialName("ended_at") val endedAt: Double? = null,
    @SerialName("end_reason") val endReason: String? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null,
)
@Serializable data class CronRunsDto(val runs: List<CronRunDto> = emptyList())

@Serializable data class MessagingEnvVarDto(
    val key: String,
    val required: Boolean = false,
    @SerialName("is_set") val isSet: Boolean = false,
    val description: String? = null,
    val prompt: String? = null,
    val url: String? = null,
    @SerialName("is_password") val isPassword: Boolean = false,
)
@Serializable data class MessagingPlatformDto(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val enabled: Boolean = false,
    val configured: Boolean = false,
    @SerialName("gateway_running") val gatewayRunning: Boolean = false,
    /**
     * 服务端算好的平台状态：`connected` / `pending_restart` / `startup_failed` /
     * `gateway_stopped` / `not_configured` / `disabled`。这是唯一可信的来源——
     * `enabled && gatewayRunning` 只说明网关进程活着，不代表这个平台连上了。
     */
    val state: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("needs_attention") val needsAttention: Boolean = false,
    @SerialName("home_channel") val homeChannel: String? = null,
    @SerialName("docs_url") val docsUrl: String? = null,
    @SerialName("env_vars") val envVars: List<MessagingEnvVarDto> = emptyList(),
)
@Serializable data class MessagingPlatformsDto(val platforms: List<MessagingPlatformDto> = emptyList())

/**
 * Reply from `POST /api/messaging/platforms/{id}/test`. [message] is Hermes' own diagnosis —
 * which required field is missing, or that the gateway still needs a restart — so it is worth
 * showing verbatim as detail behind our own localized summary.
 */
@Serializable data class MessagingTestDto(
    val ok: Boolean = false,
    val state: String? = null,
    val message: String? = null,
)

/**
 * One day of MAIN-AGENT usage. Hermes groups these with SQLite `date(started_at,'unixepoch')`, so
 * [day] is a UTC date and the tokens are attributed to the day a session STARTED, not the day they
 * were spent. Auxiliary calls never reach this table — see [AuxTaskUsageDto].
 */
@Serializable data class UsageDayDto(
    val day: String,
    @SerialName("input_tokens") val inputTokens: Long = 0,
    @SerialName("output_tokens") val outputTokens: Long = 0,
    @SerialName("cache_read_tokens") val cacheReadTokens: Long = 0,
    @SerialName("reasoning_tokens") val reasoningTokens: Long = 0,
    @SerialName("estimated_cost") val estimatedCost: Double = 0.0,
    @SerialName("actual_cost") val actualCost: Double = 0.0,
    val sessions: Int = 0,
    @SerialName("api_calls") val apiCalls: Int = 0,
) {
    val totalTokens: Long get() = inputTokens + outputTokens + cacheReadTokens
}

/** Window totals as Hermes computes them. Same scope as [UsageDayDto]: main agent only. */
@Serializable data class UsageTotalsDto(
    @SerialName("total_input") val inputTokens: Long = 0,
    @SerialName("total_output") val outputTokens: Long = 0,
    @SerialName("total_cache_read") val cacheReadTokens: Long = 0,
    @SerialName("total_reasoning") val reasoningTokens: Long = 0,
    @SerialName("total_estimated_cost") val estimatedCost: Double = 0.0,
    @SerialName("total_actual_cost") val actualCost: Double = 0.0,
    @SerialName("total_sessions") val sessions: Int = 0,
    @SerialName("total_api_calls") val apiCalls: Int = 0,
) {
    val totalTokens: Long get() = inputTokens + outputTokens + cacheReadTokens
}

/**
 * Auxiliary model usage grouped by task (context compression, title generation, vision, ...).
 * These calls are recorded per (model, task) with NO day dimension, which is why the daily chart
 * can only ever show main-agent traffic.
 */
@Serializable data class AuxTaskUsageDto(
    val task: String,
    @SerialName("input_tokens") val inputTokens: Long = 0,
    @SerialName("output_tokens") val outputTokens: Long = 0,
    @SerialName("estimated_cost") val estimatedCost: Double = 0.0,
    @SerialName("api_calls") val apiCalls: Int = 0,
    val models: List<String> = emptyList(),
) {
    val totalTokens: Long get() = inputTokens + outputTokens
}

/**
 * `daily`/`totals` cover the main agent only; `by_model` already has auxiliary usage folded in.
 * Summing `daily` and reading `by_model` therefore disagree — always reconcile through
 * `com.hermes.client.ui.usage.UsageSummary` rather than adding these up ad hoc.
 */
@Serializable data class UsageDto(
    val daily: List<UsageDayDto> = emptyList(),
    @SerialName("by_model") val byModel: List<ModelUsageDto> = emptyList(),
    @SerialName("by_task") val byTask: List<AuxTaskUsageDto> = emptyList(),
    val totals: UsageTotalsDto = UsageTotalsDto(),
    @SerialName("period_days") val periodDays: Int = 30,
)

@Serializable data class ModelUsageDto(
    val model: String,
    val provider: String? = null,
    @SerialName("input_tokens") val inputTokens: Long = 0,
    @SerialName("output_tokens") val outputTokens: Long = 0,
    @SerialName("estimated_cost") val estimatedCost: Double = 0.0,
    val sessions: Int = 0,
    @SerialName("api_calls") val apiCalls: Int = 0,
)

@Serializable data class EnvVarDto(
    @SerialName("is_set") val isSet: Boolean = false,
    @SerialName("redacted_value") val redactedValue: String? = null,
    val description: String? = null,
    val category: String? = null,
    @SerialName("is_password") val isPassword: Boolean = false,
    val advanced: Boolean = false,
)

@Serializable data class ToolsetDto(
    val name: String,
    val label: String? = null,
    val description: String? = null,
    val enabled: Boolean = false,
    val available: Boolean = true,
    val tools: List<String> = emptyList(),
)

/**
 * Gateway `projects.tree` result. Single-profile (the gateway's LAUNCH profile — `projects.*`
 * takes no profile param upstream), so the Projects page only reads it while the active profile
 * is that one. `scoped_session_ids` is parsed but unused.
 *
 * Keys are camelCase on the wire (upstream `_project_node` in tui_gateway/project_tree.py), which
 * is why these fields carry no @SerialName.
 */
@Serializable data class ProjectTreeDto(
    val projects: List<ProjectNodeDto> = emptyList(),
    @SerialName("active_id") val activeId: String? = null,
)

@Serializable data class ProjectNodeDto(
    val id: String,
    val label: String = "",
    val path: String? = null,
    val color: String? = null,
    // A codicon name (upstream's curated palette), not an emoji or a drawable. Unknown names fall
    // back to the folder glyph rather than rendering nothing.
    val icon: String? = null,
    val isAuto: Boolean = false,
    // The "Home" bucket for sessions that belong to no project. It is not a real project row and
    // must never be offered for rename/delete.
    val isNoProject: Boolean = false,
    val sessionCount: Int = 0,
    val lastActive: Double? = null,
    val repos: List<RepoDto> = emptyList(),
    // On projects.tree these are up to preview_limit newest rows; on project_sessions it's empty.
    val previewSessions: List<SessionDto> = emptyList(),
)

@Serializable data class RepoDto(
    val id: String,
    val label: String = "",
    val path: String? = null,
    val sessionCount: Int = 0,
    // Gateway calls the branch lanes "groups".
    val groups: List<LaneDto> = emptyList(),
)

@Serializable data class LaneDto(
    val id: String,
    val label: String = "",
    val path: String? = null,
    val isMain: Boolean = false,
    // Lane sessions are empty on projects.tree (counts only) and hydrated on project_sessions.
    val sessions: List<SessionDto> = emptyList(),
)

/** Gateway `projects.project_sessions` result — a single hydrated node (or null). */
@Serializable data class ProjectSessionsResultDto(
    val project: ProjectNodeDto? = null,
)

/** Gateway `projects.{create,get,update}` result — the single project row that was written. */
@Serializable data class ProjectMutationResultDto(
    val project: ProjectRowDto? = null,
)

/**
 * A row of upstream's `projects` table, as returned by the CRUD methods (NOT the tree shape).
 * These keys are snake_case — the row is `Project.to_dict()` in hermes_cli/projects_db.py, a
 * different serializer from the tree's `_project_node`.
 */
@Serializable data class ProjectRowDto(
    val id: String,
    val name: String = "",
    val slug: String = "",
    val description: String? = null,
    val icon: String? = null,
    val color: String? = null,
    @SerialName("primary_path") val primaryPath: String? = null,
    val folders: List<ProjectFolderDto> = emptyList(),
    val archived: Boolean = false,
)

@Serializable data class ProjectFolderDto(
    val path: String,
    val label: String? = null,
    @SerialName("is_primary") val isPrimary: Boolean = false,
)

/** `GET /api/fs/list` — one directory level. Never throws upstream; failure arrives as [error]. */
@Serializable data class FsListDto(
    val entries: List<FsEntryDto> = emptyList(),
    val error: String? = null,
)

@Serializable data class FsEntryDto(
    val name: String = "",
    val path: String = "",
    val isDirectory: Boolean = false,
)

/** `GET /api/fs/git-root` — the repo root containing a path, or null when it is not in a repo. */
@Serializable data class FsGitRootDto(val root: String? = null)

/** `GET /api/fs/default-cwd` — where the folder picker opens. */
@Serializable data class FsDefaultCwdDto(val cwd: String? = null, val branch: String? = null)

/**
 * One option in the cron delivery picker. Hermes calls `GET /api/cron/delivery-targets` the
 * "single source of truth for UIs": the implicit `local` plus every configured, connected
 * platform. [homeTargetSet] is false when the platform has no home channel yet — delivery there
 * would fail, so the option is shown but not selectable, with the reason said out loud.
 */
@Serializable data class CronDeliveryTargetDto(
    val id: String,
    val name: String? = null,
    @SerialName("home_target_set") val homeTargetSet: Boolean = true,
    @SerialName("home_env_var") val homeEnvVar: String? = null,
)

@Serializable data class CronDeliveryTargetsDto(val targets: List<CronDeliveryTargetDto> = emptyList())
