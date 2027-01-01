package com.hermes.client.domain

enum class Role { USER, ASSISTANT, SYSTEM }
enum class ToolStatus { RUNNING, DONE }
enum class ImageTransferState { READY, UPLOADING, FAILED }
enum class FileTransferState { READY, UPLOADING, FAILED }

data class Session(
    val id: String,
    val title: String,
    val model: String?,
    val provider: String?,
    val messageCount: Int,
    // The profile this session belongs to. From the cross-profile list this is always set;
    // the default profile is normalized to "default" so grouping, pin tokens, and profile
    // switching share one stable key. Used as the top grouping tier.
    val profile: String?,
    // Workspace = basename of the session's cwd ("No workspace" when none), used for grouping.
    val workspace: String = "No workspace",
    val archived: Boolean = false,
    val source: String? = null,
    // Epoch millis of last activity (from the gateway's last_active seconds), for recency sorting
    // and the Mission Control feed. Null when the gateway omits it.
    val lastActive: Long? = null,
    // Full working directory (not just the basename in [workspace]); null when the session has none.
    val cwd: String? = null,
    // Git context resolved server-side, present on project-tree session rows; null otherwise.
    val gitBranch: String? = null,
    val gitRepoRoot: String? = null,
    /** Account-mode Mac that owns this conversation; null for legacy/unresolved history. */
    val deviceId: String? = null,
    /** On a messaging-platform session, the peer or group the conversation is with. */
    val displayName: String? = null,
    /** `dm` or `group` on a messaging-platform session. */
    val chatType: String? = null,
    /** Upstream's mutation fence; echo it as `expected_revision` on archive/rename/delete. */
    val runtimeRevision: Int? = null,
    val pinned: Boolean? = null,
    /** Display hint only when a subsequent response omits pinned. Never a write source. */
    val previouslyPinned: Boolean = false,
    val lineageRootId: String? = null,
    val pendingLocalCreation: Boolean = false,
    val pendingCreationUnconfirmed: Boolean = false,
    val localSendInProgress: Boolean = false,
    val localListKey: String? = null,
)

data class ToolCall(
    val id: String,
    val name: String,
    val status: ToolStatus,
    val output: String = "",
    // Semantic metadata parsed from the RAW payload before display normalization unwraps it:
    // command-shaped tools render `$ command`, exit codes drive the failure state, and the
    // duration feeds the card header. Null for tools without the command shape.
    val command: String? = null,
    val exitCode: Int? = null,
    val durationMs: Long? = null,
    // A task-list payload (the gateway sends the full list on tool.complete) renders as a
    // checklist card with progress instead of a generic tool card.
    val todos: List<TodoItem> = emptyList(),
    val historySource: HistoryLocator? = null,
)

/** Connector preview locator; the full row is resolved only when a folded card opens. */
data class HistoryLocator(val sessionId: String, val profile: String?, val rowId: Int, val offset: Int)
data class HistoryThinkingPart(val text: String, val source: HistoryLocator? = null)

/** One entry of an agent task list; status is completed / in_progress / pending / cancelled. */
data class TodoItem(
    val content: String,
    val status: String,
)

/** A chat image is stored as a small reference; full image bytes live in the app cache. */
data class ChatImage(
    val id: String,
    val mimeType: String? = null,
    val localPath: String? = null,
    val remotePath: String? = null,
    val sourceUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val state: ImageTransferState = ImageTransferState.READY,
    /**
     * Where the full-size copy lives, or would live once fetched — set only while [localPath] holds
     * a downscaled preview (HG-115). So the invariant is short: **non-null means [localPath] is a
     * preview**, and everything that owes the user the real picture — the viewer, save, save-as,
     * share — resolves this first. It is computed during hydration, while the profile the cache is
     * keyed by is still in hand, so none of those callers has to know about profiles.
     */
    val originalPath: String? = null,
)

/** A non-image artifact. Bytes are fetched only when the user opens or downloads it. */
data class ChatFile(
    val id: String,
    val name: String,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val localPath: String? = null,
    val remotePath: String? = null,
    val state: FileTransferState = FileTransferState.READY,
)

/**
 * Delivery state of a user turn: SENDING from the optimistic insert until the gateway acknowledges
 * `prompt.submit`, then SENT; FAILED when the send raised (or the live-handle wait timed out).
 * History rows and assistant turns are SENT by definition (the default).
 */
/**
 * A user turn's fate on its way to the Mac. [FAILED] is worth retrying — a dropped socket, a
 * timeout, a stale live handle. [UNDELIVERABLE] is not: the conversation no longer exists upstream
 * and could not be replaced, so every retry would repeat the same refusal (see HR-SESS-001).
 */
enum class DeliveryState { SENDING, SENT, FAILED, UNDELIVERABLE, UNCONFIRMED }

data class ChatMessage(
    val id: String,
    val role: Role,
    val text: String,
    val delivery: DeliveryState = DeliveryState.SENT,
    // Epoch millis. Live messages are stamped locally; REST history maps created_at when the
    // gateway provides it and inherits the live stamp during reconciliation otherwise.
    val timestamp: Long? = null,
    val images: List<ChatImage> = emptyList(),
    val files: List<ChatFile> = emptyList(),
    val tools: List<ToolCall> = emptyList(),
    val thinking: String = "",
    val thinkingSource: HistoryLocator? = null,
    val thinkingParts: List<HistoryThinkingPart> = emptyList(),
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val interrupted: Boolean = false,
    val finishReason: String? = null,
    // Server timeline marker (display_kind) for injected turns; null for real conversation turns.
    val displayKind: String? = null,
    // From display_metadata of async_delegation_complete: how many subtasks ran / failed.
    val displayTaskCount: Int? = null,
    val displayFailedCount: Int? = null,
    /**
     * The Hermes row id this turn was read from (`messages.id`), null for a turn that exists only
     * locally so far. Unlike [id] it is never rewritten by id alignment, which is what lets a
     * transcript held in pages (HG-104) tell which of two windows is older and where they overlap.
     */
    val serverId: Long? = null,
    /** Direct deliveries before tool/process media join the displayed answer. Null = unorganized. */
    val deliveredImageIds: Set<String>? = null,
    val deliveredFileIds: Set<String>? = null,
    /** A removed context block may have contributed media before the text was projected. */
    val omitExcerptMedia: Boolean = false,
)

/** A server-authoritative project (explicit user project or an auto git-repo/discovered project). */
data class Project(
    val id: String,
    val label: String,
    val path: String?,
    // A CSS color string for explicit projects; null for auto/discovered (render with accent).
    val color: String?,
    // A codicon name from upstream's palette; null or unknown renders the plain folder glyph.
    val icon: String?,
    // False = an explicit row in the gateway's projects.db, which is the ONLY kind that can be
    // renamed, recoloured or removed. True = derived from a folder that happens to hold sessions.
    val isAuto: Boolean,
    // The "no project" Home bucket. Never a management target.
    val isNoProject: Boolean = false,
    val sessionCount: Int,
    val lastActive: Long?,
    val repos: List<ProjectRepo>,
    // Newest sessions for the overview card; empty after drill-in (lanes carry the full set then).
    val previewSessions: List<Session>,
)

data class ProjectRepo(
    val id: String,
    val label: String,
    val path: String?,
    val sessionCount: Int,
    val lanes: List<ProjectLane>,
)

data class ProjectLane(
    val id: String,
    val label: String,
    val path: String?,
    val isMain: Boolean,
    val sessions: List<Session>,
)

data class ProjectTree(
    val projects: List<Project>,
    val activeId: String?,
)

/** One folder of a multi-folder project (upstream `project_folders`). */
data class ProjectFolder(
    val path: String,
    val label: String?,
    val isPrimary: Boolean,
)

/** A row of the gateway's projects table — what the CRUD methods return, not the tree shape. */
data class ProjectRecord(
    val id: String,
    val name: String,
    val slug: String,
    val description: String?,
    val icon: String?,
    val color: String?,
    val primaryPath: String?,
    val folders: List<ProjectFolder>,
)
