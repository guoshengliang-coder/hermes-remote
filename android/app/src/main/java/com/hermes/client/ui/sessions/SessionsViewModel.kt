package com.hermes.client.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.data.network.bool
import com.hermes.client.data.progress.SessionRuntime
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.progress.mergeSendListFeedback
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.PinStore
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.ProjectPrefsStore
import com.hermes.client.data.repository.ProjectsRepository
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.data.repository.ViewModeStore
import com.hermes.client.domain.Project
import com.hermes.client.domain.Session
import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.data.auth.AccountSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import com.hermes.client.ui.cron.CronSnapshots
import kotlinx.coroutines.flow.Flow
import com.hermes.client.data.progress.ListRunHint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Quiet period after the last list-affecting event before the single burst fetch (HG-104). */
internal const val EVENT_REFRESH_DEBOUNCE_MS = 700L

/** When a burst finished a turn, one more fetch this long after its last event picks up a late AI title. */
internal const val EVENT_SETTLE_REFRESH_MS = 4_500L

/**
 * Upstream's broadcasts for the two inputs behind this screen's alert strip (HG-149).
 *
 * They are deliberately NOT in the list-refresh table below: a cron job or a channel changing does
 * not touch a single session row, and the list fetch is a full `limit=500` page (HG-104). They
 * only re-read the strip's own two sources.
 */
internal const val CRON_CHANGED_EVENT = "cron.changed"
internal const val PLATFORMS_CHANGED_EVENT = "platforms.changed"
internal val ALERT_STRIP_EVENT_TYPES = setOf(CRON_CHANGED_EVENT, PLATFORMS_CHANGED_EVENT)

data class SessionsUiState(
    val sessions: List<Session> = emptyList(),
    val loading: Boolean = false,
    val error: AppError? = null,
    // I1: true when the server returned 401 — nav should route to Setup
    val unauthorized: Boolean = false,
    /** Conversations Hermes had on messaging platforms; only fetched while the Bots segment is on. */
    val botSessions: List<Session> = emptyList(),
    val botsLoading: Boolean = false,
    val botError: AppError? = null,
    /** Channels configured on this Hermes. Zero AND no history means the Bots segment is hidden. */
    val configuredChannels: Int = 0,
)

/** Projects-mode state: [tree] is the overview; [scope] is the drilled-in hydrated project (null = overview). */
data class ProjectsUiState(
    val tree: List<Project> = emptyList(),
    val loading: Boolean = false,
    val error: AppError? = null,
    val scope: Project? = null,
    /**
     * Whether this list came from the gateway's projects.db (so projects can be created, renamed
     * and removed) or from the client-side derivation (read-only). See [SessionsViewModel.loadProjectTree].
     */
    val managed: Boolean = false,
    /** Set by a failed edit; cleared once shown. Separate from [error], which owns the whole list. */
    val editError: AppError? = null,
)

@HiltViewModel
class SessionsViewModel @Inject constructor(
    private val sessions: SessionRepository,
    private val chat: ChatRepository,
    private val profileManager: ProfileManager,
    private val pinStore: PinStore,
    private val viewModeStore: ViewModeStore,
    private val runtimeStore: SessionRuntimeStore,
    private val tools: com.hermes.client.data.repository.ToolsRepository,
    private val projectPrefs: ProjectPrefsStore,
    private val projectsRepo: ProjectsRepository,
    private val projectCatalog: com.hermes.client.data.repository.ProjectCatalog,
    private val draftStore: com.hermes.client.data.repository.DraftSnapshot,
    private val unsentStore: com.hermes.client.data.repository.UnsentSnapshot,
    private val accountSessions: AccountSessionManager? = null,
    private val pendingShares: com.hermes.client.share.PendingShareStore = com.hermes.client.share.PendingShareStore(),
    private val cron: CronSnapshots = CronSnapshots(tools, profileManager, accountSessions),
) : ViewModel() {
    private val _state = MutableStateFlow(
        SessionsUiState(
            sessions = sessions.cachedAllProfiles().let { cached ->
                val active = profileManager.active.value
                if (active.isNullOrBlank()) cached else cached.filter { it.profile == active }
            },
        ),
    )
    val state: StateFlow<SessionsUiState> = _state.asStateFlow()
    val runtimes: StateFlow<Map<SessionRuntimeKey, SessionRuntime>> = runtimeStore.runtimes
    val unreadTokens: StateFlow<Set<String>> = runtimeStore.unreadTokens
    val connectionState get() = chat.connectionState
    val consecutiveDroppedConnections: Int get() = chat.consecutiveDroppedConnections

    internal suspend fun observeListRuns(
        rows: Flow<Set<SessionRuntimeKey>>,
        publish: (Map<SessionRuntimeKey, ListRunHint>) -> Unit,
    ) = runtimeStore.observeListRuns(rows, publish)

    fun runtimeFor(
        session: Session,
        values: Map<SessionRuntimeKey, SessionRuntime> = runtimes.value,
    ): SessionRuntime? {
        val key = SessionRuntimeKey(session.profile?.ifBlank { null }, session.id, session.deviceId)
        // A bare stored id is not unique across profiles or Macs.
        return values[key] ?: when (key.profile) {
            null -> values[key.copy(profile = "default")]
            "default" -> values[key.copy(profile = null)]
            else -> null
        }
    }

    /** The active profile, shown as a subtitle so the tenant context is always visible. */
    val activeProfile: StateFlow<String?> = profileManager.active

    /** All profiles, for the in-place profile switcher on the Chats top bar. */
    val profiles: StateFlow<List<com.hermes.client.data.network.ProfileDto>> = profileManager.list

    /** Name of the profile a switch just failed for (gateway write refused); null otherwise. */
    private val _switchFailed = MutableStateFlow<String?>(null)
    val switchFailed: StateFlow<String?> = _switchFailed.asStateFlow()

    fun clearSwitchFailed() { _switchFailed.value = null }

    /** Switch the active profile; the list re-fetches automatically (init collects active).
     *  On failure the active profile is left untouched and [switchFailed] carries the name. */
    fun switchProfile(name: String) = viewModelScope.launch {
        if (!profileManager.switchTo(name)) _switchFailed.value = name
    }

    private val retiredPins = MutableStateFlow(emptySet<String>())
    val legacyPins = kotlinx.coroutines.flow.combine(pinStore.pinned.catch { emit(emptySet()) }, retiredPins) {
        tokens, retired -> tokens - retired
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    val pinDeviceId get() = accountSessions?.session?.value?.selectedDeviceId
    val pinDeviceName get() = accountSessions?.session?.value?.selectedDeviceName
    private val updatingPins = MutableStateFlow(false)
    val pinBusy = updatingPins.asStateFlow()

    val draftTokens: StateFlow<Set<String>?> =
        draftStore.tokens
            .catch { emit(emptySet()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** True if [session] has an unsent draft, keyed by the session's own profile. */
    fun hasDraft(session: Session, tokens: Set<String>? = draftTokens.value): Boolean =
        com.hermes.client.data.repository.SessionReadStore.token(
            session.profile, session.id, session.deviceId,
        ) in tokens.orEmpty()

    /**
     * Conversations holding a message that was submitted and REFUSED (HG-49). Same shape and the
     * same `null` gate as [draftTokens], and it is deliberately a separate set: a draft was never
     * sent and is the user's own business, a refused send is something that went wrong and has to
     * be said out loud on the row.
     */
    val unsentTokens: StateFlow<Set<String>?> =
        unsentStore.tokens
            .catch { emit(emptySet()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal val sendFeedback = runtimeStore.sendListFeedback.asStateFlow()

    internal fun ownsSend(entry: com.hermes.client.data.progress.SendListFeedback): Boolean {
        val account = accountSessions?.session?.value ?: return false
        return entry.owner.accountId == account.accountId && entry.owner.deviceId == account.selectedDeviceId
    }

    val sessionsWithPendingSends: StateFlow<List<Session>> = combine(
        state,
        unsentStore.pendingConversations.catch { emit(emptyList()) },
        accountSessions?.session ?: flowOf(null),
        runtimeStore.sendListFeedback,
    ) { current, pending, account, feedback ->
        val rows = pending.mapNotNull { record ->
            val conversation = record.conversation ?: return@mapNotNull null
            if (account == null || conversation.accountId != account.accountId ||
                conversation.deviceId != account.selectedDeviceId
            ) return@mapNotNull null
            val profile = conversation.profile ?: "default"
            if (current.sessions.any { it.id == conversation.sessionId && (it.profile ?: "default") == profile &&
                it.deviceId == conversation.deviceId
            }) return@mapNotNull null
            Session(
                id = conversation.sessionId,
                title = record.text.lineSequence().firstOrNull().orEmpty().ifBlank {
                    record.attachmentMeta.firstOrNull()?.name.orEmpty()
                }.take(80),
                model = null, provider = null, messageCount = 0, profile = profile,
                cwd = conversation.cwd, deviceId = conversation.deviceId, lastActive = record.updatedAt,
                pendingLocalCreation = conversation.localCreation,
                pendingCreationUnconfirmed = conversation.localCreation && record.deliveryUnconfirmed,
            )
        }.distinctBy { Triple(it.id, it.profile, it.deviceId) }
        val scoped = feedback.values.filter { it.owner.accountId == account?.accountId && it.owner.deviceId == account?.selectedDeviceId }
        mergeSendListFeedback(current.sessions, scoped).let { projected ->
            rows.filterNot { pendingRow -> projected.any { it.id == pendingRow.id && it.profile == pendingRow.profile && it.deviceId == pendingRow.deviceId } } + projected
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), state.value.sessions)

    suspend fun pendingCreation(session: Session): com.hermes.client.data.repository.UnsentRecord? {
        val route = accountSessions?.routingContext() ?: return null
        if (session.deviceId != route.deviceId || !session.pendingLocalCreation) return null
        val token = com.hermes.client.data.repository.SessionReadStore.token(session.profile, session.id, session.deviceId)
        return unsentStore.readAll(token).firstOrNull {
            it.conversation?.accountId == route.accountId && it.conversation.localCreation
        }?.takeIf { accountSessions.routingContext() == route }
    }

    suspend fun awaitPendingCreation(session: Session): com.hermes.client.data.repository.UnsentRecord? =
        pendingCreation(session) ?: kotlinx.coroutines.withTimeoutOrNull(10_000L) {
            unsentStore.pendingConversations.first { records ->
                records.any { it.conversation?.sessionId == session.id && it.conversation.localCreation }
            }
            pendingCreation(session)
        }

    suspend fun retryPendingCreation(session: Session): CreateResult {
        val record = pendingCreation(session)
            ?: throw com.hermes.client.data.error.SessionOwnerUnconfirmed()
        val conversation = checkNotNull(record.conversation)
        val profile = conversation.profile ?: "default"
        val attachments = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (record.attachmentMeta.size != record.attachments) throw com.hermes.client.data.error.FirstTurnAttachmentsMissing()
            record.attachmentMeta.map { meta ->
                val file = java.io.File(meta.path)
                if (!file.isFile || file.length() <= 0 || (meta.sizeBytes > 0 && meta.sizeBytes != file.length())) {
                    throw com.hermes.client.data.error.FirstTurnAttachmentsMissing()
                }
                val kind = com.hermes.client.ui.chat.attachmentKind(meta.mimeType, meta.name)
                com.hermes.client.ui.chat.PendingAttachment(
                    meta.id,
                    if (kind == com.hermes.client.ui.chat.AttachmentKind.IMAGE) file.readBytes() else ByteArray(0),
                    meta.mimeType, meta.name,
                    stagedFile = file.takeUnless { kind == com.hermes.client.ui.chat.AttachmentKind.IMAGE },
                )
            }
        }
        val turn = com.hermes.client.ui.chat.FirstTurn(record.text, attachments, cwd = conversation.cwd,
            model = conversation.model, provider = conversation.provider, reasoning = conversation.reasoning,
            prepareCreation = {
                val route = accountSessions?.routingContext()
                if (route == null || route.accountId != conversation.accountId || route.deviceId != conversation.deviceId
                ) throw com.hermes.client.data.error.SessionOwnerUnconfirmed()
                val feedback = com.hermes.client.data.progress.SendListFeedback(
                    record.messageId, conversation, session.title, System.currentTimeMillis(),
                )
                if (!runtimeStore.reserveSendListFeedback(feedback)) throw com.hermes.client.data.error.SessionOwnerUnconfirmed()
                try {
                    if (!unsentStore.claimCreation(record)) throw com.hermes.client.data.error.SessionOwnerUnconfirmed()
                } catch (error: Exception) {
                    runtimeStore.updateSendListFeedback(record.messageId) { null }
                    throw error
                }
                com.hermes.client.ui.chat.FirstTurnCreation(record.messageId, bind = { id ->
                    unsentStore.bindCreation(record.token, record.copy(
                        token = com.hermes.client.data.repository.SessionReadStore.token(profile, id, conversation.deviceId),
                        conversation = conversation.copy(sessionId = id, localCreation = false),
                        deliveryUnconfirmed = false,
                        retryable = true,
                        code = AppErrorCode.MESSAGE_SEND_FAILED.value,
                    ))
                    // Until a chat opens, the bound journal owns this unsent turn.
                    runtimeStore.updateSendListFeedback(record.messageId) { null }
                }, failBeforeCreate = { unsentStore.restoreCreation(record) },
                    finishCreationFailure = { runtimeStore.updateSendListFeedback(record.messageId) { null } })
            })
        return createSession(conversation.cwd, profile, turn)
    }

    /** True if [session] holds a message that was sent and refused. */
    fun hasUnsent(session: Session, tokens: Set<String>? = unsentTokens.value): Boolean =
        com.hermes.client.data.repository.SessionReadStore.token(
            session.profile, session.id, session.deviceId,
        ) in tokens.orEmpty()

    /**
     * Bumped when the user pins a session, so the list can bring the 已置顶 section into view.
     * A counter rather than a flag: pinning twice in a row must reveal twice.
     */
    private val _pinRevealRequests = MutableStateFlow(0L)
    var pinRevealTarget: Session? = null
        private set
    val pinRevealRequests: StateFlow<Long> = _pinRevealRequests.asStateFlow()

    /** Persisted view mode (Sessions flat list vs the gateway project tree). */
    val viewMode: StateFlow<ViewMode> =
        viewModeStore.mode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ViewMode.SESSIONS)

    private val _projects = MutableStateFlow(ProjectsUiState())
    val projectsState: StateFlow<ProjectsUiState> = _projects.asStateFlow()

    /**
     * The gateway's launch directory (the default project), learned from a top-level
     * `session.create`. Null until one has been made on this device; derivation then folds any
     * session living in that folder into the default project instead of a same-named project.
     */
    val defaultProjectPath: StateFlow<String?> =
        projectPrefs.defaultProjectPath.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Projects whose one-time "sessions created here join <project>" notice was shown; null until loaded. */
    val introSeen: StateFlow<Set<String>?> =
        projectPrefs.introSeen.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun markIntroSeen(projectId: String) {
        viewModelScope.launch { projectPrefs.markIntroSeen(projectId) }
    }

    /** Archived sessions for the Archived page (scoped to the active profile). */
    data class ArchivedUiState(
        val sessions: List<Session> = emptyList(),
        val loading: Boolean = false,
        val error: AppError? = null,
    )
    private val _archived = MutableStateFlow(ArchivedUiState())
    val archivedState: StateFlow<ArchivedUiState> = _archived.asStateFlow()

    private var archivedLoadVersion = 0L

    fun loadArchived(afterMutation: Boolean = false) = viewModelScope.launch {
        readArchived("archived_load", afterMutation)
    }

    private suspend fun readArchived(stage: String, afterMutation: Boolean = false): Boolean {
        val version = ++archivedLoadVersion
        val route = accountSessions?.routingContext()
        _archived.value = _archived.value.copy(loading = true, error = null)
        fun current() = archivedLoadVersion == version && accountSessions?.routingContext() == route
        return try {
            val all = sessions.archivedAllProfiles(afterMutation)
            if (current()) _archived.value = ArchivedUiState(sessions = all)
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (current()) {
                _archived.value = _archived.value.copy(
                    loading = false,
                    error = AppError(AppErrorCode.RPC_FAILED, true, failure.message, stage),
                )
            }
            false
        }
    }

    fun unarchive(session: Session) = viewModelScope.launch {
        _rowMutationFailed.value = performArchive(session, archived = false)
    }

    /**
     * The last row action (archive / unarchive / rename / delete) the gateway refused, for a
     * one-shot toast. Before HG-250 these failures were swallowed entirely: upstream Hermes
     * ≥ 0.22.5 (2026-10-16) fences every session write, and the unfenced call being refused with
     * 409 read on the phone as "confirm did nothing" — the exact report behind HG-250.
     */
    private val _rowMutationFailed = MutableStateFlow<AppError?>(null)
    val rowMutationFailed: StateFlow<AppError?> = _rowMutationFailed.asStateFlow()

    fun clearRowMutationFailed() { _rowMutationFailed.value = null }

    /**
     * What the one alert slot on this screen should say. Cron trouble and channel trouble share
     * it, merged root-cause-first: a channel that is down absorbs the deliveries it swallowed,
     * so one outage reads as one problem instead of one per report it stopped.
     */
    private val _health = MutableStateFlow(com.hermes.client.ui.activity.MergedHealth())
    val health: StateFlow<com.hermes.client.ui.activity.MergedHealth> = _health.asStateFlow()

    private var cronAlertRefresh: Job? = null

    private var channelScope: CronSnapshots.Scope? = null
    private var channels = emptyList<com.hermes.client.data.network.MessagingPlatformDto>()

    private fun updateHealth() {
        val scope = cron.scope()
        val sample = cron.snapshots.value
        _health.value = if (sample == null || sample.scope !== scope) {
            com.hermes.client.ui.activity.MergedHealth()
        } else {
            com.hermes.client.ui.activity.mergeHealth(
                sample.jobs, if (channelScope === scope) channels else emptyList(), sample.sampledAt,
            )
        }
    }

    private fun refreshCronAlerts(deferForStartup: Boolean = false) {
        cronAlertRefresh?.cancel()
        val scope = cron.scope()
        cronAlertRefresh = viewModelScope.launch {
            if (deferForStartup) delay(350)
            runCatching { cron.refresh(scope) }.getOrElse { return@launch }
            if (scope !== cron.scope()) return@launch
            val platforms = runCatching { tools.messagingPlatforms(scope.owner.profile) }.getOrNull() ?: return@launch
            kotlin.coroutines.coroutineContext.ensureActive()
            if (scope !== cron.scope()) return@launch
            channelScope = scope
            channels = platforms
            updateHealth()
            _state.value = _state.value.copy(configuredChannels = platforms.count { it.configured })
        }
    }

    /** Persist the chosen view mode; the [viewMode] observer in init fetches the tree when needed. */
    fun setViewMode(mode: ViewMode) {
        viewModelScope.launch { viewModeStore.set(mode) }
    }

    private var projectTreeJob: Job? = null

    /**
     * Whether the gateway's own project list is the one we may read and write.
     *
     * Upstream resolves `projects.db` from the gateway process's HERMES_HOME and no `projects.*`
     * method takes a profile, so those calls always land on the DEFAULT profile's database
     * (`is_default` marks exactly the profile whose home is that root). Reading it while the app
     * is scoped to another tenant would show one profile's folders around another's chats, so the
     * other profiles keep the client-side derivation and stay read-only.
     */
    private fun projectsAreManaged(): Boolean = projectCatalog.isManaged()

    /**
     * The list behind「移动到项目」and every row's project name. Shared with the Projects page
     * through [com.hermes.client.data.repository.ProjectCatalog] so the two cannot disagree.
     */
    val pickerProjects: StateFlow<List<Project>> = projectCatalog.projects

    /** Warm the shared list without disturbing the Projects page's own loading/error state. */
    fun refreshPickerProjects() {
        viewModelScope.launch { runCatching { projectCatalog.refresh() } }
    }

    /** Build the project overview (also the retry entry point). Latest-wins like [refresh]. */
    fun loadProjectTree() {
        projectTreeJob?.cancel()
        projectTreeJob = viewModelScope.launch {
            _projects.value = _projects.value.copy(loading = true, error = null)
            try {
                val managed = projectsAreManaged()
                val list = if (managed) serverProjects() else derivedProjects()
                // Keep the drilled-in project by id so a rebuild never kicks the user back to
                // the overview. Within a run only: Projects is a pushed page now, so a cold launch
                // deliberately opens on the overview (docs/DESIGN.md §5.3, 2026-09-09).
                val open = _projects.value.scope
                _projects.value = _projects.value.copy(
                    loading = false,
                    tree = list,
                    managed = managed,
                    // A rebuilt node carries fresh counts but only preview sessions, so a hydrated
                    // scope keeps its sessions rather than blanking the drill-in mid-refresh.
                    scope = open?.let { s -> list.firstOrNull { it.id == s.id }?.let { fresh -> mergeScope(fresh, s) } },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _projects.value = _projects.value.copy(
                    loading = false,
                    error = AppError(AppErrorCode.RPC_FAILED, retryable = true, technicalCause = e.message, stage = "projects_load"),
                )
            }
        }
    }

    private suspend fun serverProjects(): List<Project> = projectCatalog.server()

    private suspend fun derivedProjects(): List<Project> = projectCatalog.derived()

    /** Carry a hydrated drill-in's sessions across a tree rebuild that only returns previews. */
    private fun mergeScope(fresh: Project, open: Project): Project =
        if (fresh.repos.sumOf { r -> r.lanes.sumOf { it.sessions.size } } == 0 && open.repos.isNotEmpty()) {
            fresh.copy(repos = open.repos)
        } else {
            fresh
        }

    /**
     * Drill into a project. Derived projects already carry all their sessions; server nodes carry
     * only preview rows, so those are hydrated with `projects.project_sessions`. The scope is set
     * first either way, so the page opens immediately and fills in.
     */
    fun enterProject(project: Project) {
        _projects.value = _projects.value.copy(scope = project)
        if (!_projects.value.managed || project.id == DEFAULT_PROJECT_ID) return
        viewModelScope.launch {
            runCatching { projectsRepo.projectSessions(project.id) }
                .onSuccess { hydrated ->
                    // Ignore a late arrival for a project the user already left.
                    if (hydrated != null && _projects.value.scope?.id == project.id) {
                        // Hydration returns the same node shape as the tree, so it needs the
                        // same __no_project__ → default-project rename.
                        _projects.value = _projects.value.copy(
                            scope = if (hydrated.isNoProject) hydrated.copy(id = DEFAULT_PROJECT_ID) else hydrated,
                        )
                    }
                }
        }
    }

    /** Return to the project overview. */
    fun exitProject() {
        _projects.value = _projects.value.copy(scope = null)
    }

    // ── Project management ──────────────────────────────────────────────────────────────────
    // Only reachable while [ProjectsUiState.managed]; every call writes the gateway's projects.db
    // and then rebuilds the tree, because upstream re-derives membership by path on every read.

    /** Create a project owning [folder]. Rebuilds the tree so the new row appears with its counts. */
    fun createProject(name: String, folder: String?, icon: String?, color: String?) =
        editProject("project_create") { projectsRepo.create(name.trim(), folder, icon, color) }

    /** Rename and/or restyle. Upstream patches only the fields it receives, so nulls are safe. */
    fun updateProject(id: String, name: String? = null, icon: String? = null, color: String? = null) =
        editProject("project_update") { projectsRepo.update(id, name?.trim(), icon, color) }

    fun addProjectFolder(id: String, path: String) =
        editProject("project_add_folder") { projectsRepo.addFolder(id, path) }

    fun removeProjectFolder(id: String, path: String) =
        editProject("project_remove_folder") { projectsRepo.removeFolder(id, path) }

    fun setProjectPrimaryFolder(id: String, path: String) =
        editProject("project_set_primary") { projectsRepo.setPrimary(id, path) }

    /**
     * Remove the grouping. Upstream deletes the row and its folder rows only — chats are untouched
     * and nothing on disk moves, so the folder reappears immediately as an auto project. Leaving
     * the drill-in is part of the action: the project the user was inside no longer exists.
     */
    fun deleteProject(id: String) =
        editProject("project_delete") {
            projectsRepo.delete(id)
            if (_projects.value.scope?.id == id) _projects.value = _projects.value.copy(scope = null)
        }

    private fun editProject(stage: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                loadProjectTree()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _projects.value = _projects.value.copy(editError = projectEditError(e, stage))
            }
        }
    }

    /** One-shot: the edit failure has been shown. */
    fun clearProjectEditError() {
        _projects.value = _projects.value.copy(editError = null)
    }

    /** One directory level on the Mac, for the folder picker. Throws so the caller can show HR-SESS-012. */
    suspend fun browseFolder(path: String): List<com.hermes.client.data.network.FsEntryDto> {
        val page = sessions.browseFolder(path)
        if (page.error != null) throw IllegalStateException(page.error)
        return page.entries.filter { it.isDirectory }
    }

    /** Where the folder picker opens: the gateway's own working directory. */
    suspend fun defaultBrowseFolder(): String? = sessions.defaultBrowseFolder()

    /** The repo root containing [path], for the picker's "this is a git repo" hint. */
    suspend fun gitRootOf(path: String): String? = runCatching { sessions.gitRootOf(path) }.getOrNull()

    // Coalesce refresh storms without cancelling an already-running HTTP request. Cancellation used
    // to make a title/completion event race the ON_RESUME refresh, occasionally leaving neither
    // result committed. If another request arrives while loading, one final pass runs afterward.
    private var refreshJob: Job? = null
    private var refreshVersion = 0L
    private var eventRefreshJob: Job? = null

    private var displayedScope = roleFilterScope()
    private val _refreshingScopes = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _changedScope = MutableStateFlow<String?>(null)
    val changedScope = _changedScope.asStateFlow()
    val refreshingScopes = _refreshingScopes.asStateFlow()

    private suspend fun trackListRefresh(block: suspend () -> Unit) {
        val scope = roleFilterScope()
        if (displayedSessions(scope).isEmpty() && !sessions.hasLoadedAllProfiles()) {
            block()
            return
        }
        val active = _refreshingScopes.value
        _refreshingScopes.value = active + (scope to ((active[scope] ?: 0) + 1))
        try {
            block()
        } finally {
            val current = _refreshingScopes.value
            val remaining = current.getValue(scope) - 1
            _refreshingScopes.value = if (remaining == 0) current - scope else current + (scope to remaining)
        }
    }

    private val feedback = SessionRefreshFeedback()
    private data class Notice(val owner: ListOwner, val read: Any, val error: AppError)
    private val notices = kotlinx.coroutines.flow.MutableSharedFlow<Notice>(
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    internal val refreshNotices = notices.mapNotNull { notice ->
        if (notice.owner == listOwner() && _state.value.error == notice.error && feedback.consume(notice.read)) {
            notice.owner to notice.error
        } else null
    }
    private var pendingExplicit: ListOwner? = null

    private var startupVisibilityOwner: Pair<String, String?>? = null

    internal fun listOwner() = roleFilterScope() to accountSessions?.session?.value?.modelSyncGeneration

    init {
        restoreSelectedRoute()
        val preloaded = sessions.consumeStartupList()
        viewModelScope.launch { cron.snapshots.collect { updateHealth() } }
        val startupScope = cron.scope()
        viewModelScope.launch {
            var skipStartup = preloaded
            cron.scopes.collect { current ->
                if (!skipStartup || current !== startupScope) {
                    if (channelScope !== current) channels = emptyList()
                    updateHealth()
                    refreshCronAlerts()
                }
                skipStartup = false
            }
        }
        if (preloaded) {
            val rows = sessions.cachedAllProfiles()
            _state.value = _state.value.copy(sessions = rows, loading = false)
            accountSessions?.routingContext()?.let { runtimeStore.reconcileSendListFeedback(it, rows) }
            startupVisibilityOwner = listOwner()
        }
        if (!preloaded) viewModelScope.launch { profileManager.refresh() }
        // The list is scoped to the active profile (like the desktop, one tenant at a time), so it
        // reloads whenever the selected profile changes — including the first value once it loads.
        // The derived project tree is scoped the same way, so rebuild it too when it was loaded.
        viewModelScope.launch {
            var initial = true
            profileManager.active.collect {
                if (!initial || !preloaded) enqueueRefresh(automatic = initial)
                initial = false
                if (_projects.value.tree.isNotEmpty()) loadProjectTree()
                if (_archived.value.sessions.isNotEmpty()) loadArchived()
            }
        }
        // The gateway auto-titles a new chat after its first message and pushes a `session.title`
        // event; re-fetch so the AI title replaces "Untitled" (and the now-non-empty chat appears).
        // This VM stays in the back stack while a chat is open, so it catches the event live.
        viewModelScope.launch {
            chat.events.collect { event ->
                // The alert strip's inputs are not the session list. A cron job or a channel
                // changing moves no session row, so this must not pay for a `limit=500` page —
                // and before this table existed the strip kept the count it was built with, so
                // fixing a job on the 定时任务 page and coming back still read as "2" (HG-149).
                if (event.type in ALERT_STRIP_EVENT_TYPES) {
                    scheduleAlertStripRefresh()
                    return@collect
                }
                val shouldRefresh = when (event.type) {
                    "session.updated", "session.title", "message.complete", "error", "gateway.ready" -> true
                    // Upstream's list-level broadcast: the list is what it is about, so this screen
                    // is exactly who should listen. It was absent from this table and carries no
                    // session id, so nothing anywhere acted on it — the list went stale while
                    // upstream said so hundreds of times (HG-57). Coalesced by scheduleEventRefresh.
                    com.hermes.client.data.progress.SESSIONS_CHANGED_EVENT -> true
                    "session.info" -> event.bool("running") == false
                    else -> false
                }
                if (shouldRefresh) scheduleEventRefresh(settle = event.type == "message.complete")
            }
        }
    }

    fun refresh() = enqueueRefresh(automatic = false)

    private fun enqueueRefresh(automatic: Boolean) {
        if (!automatic) pendingExplicit = listOwner()
        // A row saying 思考中 is the store's belief, not the server's; a user-driven refresh asks.
        runtimeStore.probeActiveRuntimes(reason = "list-refresh", staleOnly = false)
        refreshVersion++
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            do {
                val scope = roleFilterScope()
                trackListRefresh {
                    do {
                        val handlingVersion = refreshVersion
                        val automatic = pendingExplicit != listOwner()
                        pendingExplicit = null
                        refreshOnce(automatic)
                    } while (handlingVersion != refreshVersion && roleFilterScope() == scope)
                }
            } while (roleFilterScope() != scope)
        }
    }

    /** A return to the list waits for an in-flight send before relinquishing its WebSocket route. */
    fun onVisible() {
        cron.invalidatePendingReads()
        val reuseStartupList = startupVisibilityOwner == listOwner()
        startupVisibilityOwner = null
        val selected = accountSessions?.routingContext()
        val transport = accountSessions?.transportRoutingContext()
        if (selected != null && transport != null && selected.accountId == transport.accountId &&
            selected.deviceId != transport.deviceId
        ) {
            val sending = runtimeStore.activeSendsOnDevice(transport.deviceId)
            if (sending.isNotEmpty()) {
                // The list's REST request already carries the selected Mac and can proceed.
                enqueueRefresh(automatic = true)
                viewModelScope.launch {
                    sending.forEach { it.join() }
                    if (accountSessions.transportRoutingContext() == transport &&
                        accountSessions.routingContext() == selected && runtimeStore.visibleSessions.value.isEmpty()
                    ) {
                        restoreSelectedRoute()
                        refreshCronAlerts()
                    }
                }
                return
            }
        }
        restoreSelectedRoute()
        if (!reuseStartupList) enqueueRefresh(automatic = true)
        // Refreshing only re-reads the session list. The strip above it is built from the cron
        // jobs and channels, so it has to be re-read here too: handling a job on the 定时任务
        // page and coming back used to leave the strip announcing the count from app start
        // (HG-149). CronScreen already reloads on every resume for the same reason.
        refreshCronAlerts(deferForStartup = reuseStartupList)
    }

    private fun displayedSessions(scope: String): List<Session> =
        if (displayedScope == scope) _state.value.sessions else sessions.cachedAllProfiles()

    private suspend fun refreshOnce(automatic: Boolean = true) {
        val owner = listOwner()
        val scope = owner.first
        val rows = displayedSessions(scope)
        displayedScope = scope
        // The blocking skeleton is only for the first load in this scope.
        _state.value = _state.value.copy(
            sessions = rows,
            loading = rows.isEmpty() && !sessions.hasLoadedAllProfiles(),
            error = null,
            unauthorized = false,
        )
        val observer = com.hermes.client.data.repository.SessionChangeObserver { _changedScope.value = scope }
        try {
            val list = kotlinx.coroutines.withContext(observer) { sessions.listAllProfiles() }
            if (listOwner() != owner) return
            feedback.reset()
            _state.value = _state.value.copy(sessions = list, loading = false, error = null, unauthorized = false)
            accountSessions?.routingContext()?.let { runtimeStore.reconcileSendListFeedback(it, list) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (listOwner() != owner) return
            if (e is HermesApiException && e.code == 401) {
                feedback.reset()
                _state.value = SessionsUiState(unauthorized = true)
                return
            }
            val error = sessionListFailure(e)
            _state.value = _state.value.copy(loading = false, error = error)
            if (_state.value.sessions.isEmpty()) {
                feedback.reset()
            } else if (feedback.shouldNotify(owner, observer.readId, error.code, automatic)) {
                notices.tryEmit(Notice(owner, observer.readId, error))
            }
        } finally {
            if (_changedScope.value == scope) _changedScope.value = null
        }
    }

    /**
     * Loads the Bots segment. Kept off the Chats path deliberately: the cross-profile list the
     * Chats view uses filters messaging sources out, so this is a second read of the same
     * endpoint rather than a filter over cached rows.
     */
    fun loadBots() = viewModelScope.launch {
        _state.value = _state.value.copy(botsLoading = true, botError = null)
        runCatching { sessions.botSessions() }
            .onSuccess { _state.value = _state.value.copy(botSessions = it, botsLoading = false) }
            .onFailure {
                _state.value = _state.value.copy(
                    botsLoading = false,
                    botError = AppError(
                        AppErrorCode.RPC_FAILED,
                        retryable = true,
                        technicalCause = it.message,
                        stage = "bot_sessions_load",
                    ),
                )
            }
    }

    /** How many channels this Hermes has configured — the Bots segment's visibility depends on it. */
    fun refreshChannelCount() = viewModelScope.launch {
        runCatching { tools.messagingPlatforms(profileManager.active.value) }
            .onSuccess { platforms ->
                _state.value = _state.value.copy(configuredChannels = platforms.count { it.configured })
            }
        // A failure leaves the count alone: the segment should not blink out because one poll
        // failed, and the session history alone can still justify showing it.
    }

    /** Refreshes the Chats list while the warm-start gate is up. Both segments read it. */
    suspend fun recoverForForeground(): Boolean {
        restoreSelectedRoute()
        val owner = listOwner()
        trackListRefresh { refreshOnce() }
        return listOwner() == owner && !_state.value.unauthorized && _state.value.error == null
    }

    /** Warm-start recovery for the Projects page. */
    suspend fun recoverProjectsForForeground(): Boolean {
        restoreSelectedRoute()
        return try {
            // A launch/profile refresh may still be rebuilding the same tree. Cancel it before
            // the gate performs its authoritative refresh, otherwise the older response can land
            // last and reveal stale project contents after recovery completes.
            projectTreeJob?.cancel()
            val active = profileManager.active.value
            val all = sessions.listAllProfiles()
            val scoped = if (active.isNullOrBlank()) all else all.filter { it.profile == active }
            val tree = deriveProjectsFromSessions(scoped, defaultProjectPath.value)
            val openProjectId = _projects.value.scope?.id
            _projects.value = ProjectsUiState(
                tree = tree,
                scope = openProjectId?.let { id -> tree.firstOrNull { it.id == id } },
            )
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _projects.value = ProjectsUiState(
                error = AppError(AppErrorCode.RPC_FAILED, true, error.message, "projects_recovery"),
            )
            false
        }
    }

    /** Warm-start recovery for the Archived page. */
    suspend fun recoverArchivedForForeground(): Boolean {
        restoreSelectedRoute()
        return readArchived("archived_recovery")
    }

    // True while the current event burst has seen a `message.complete`; cleared by its settle pass.
    private var burstNeedsSettle = false

    private var alertStripRefreshJob: Job? = null

    /**
     * One trailing-debounced strip read per burst of [ALERT_STRIP_EVENT_TYPES]. A cron run's state
     * changes arrive as a wave, and each read is two REST calls, so the wave costs one pass.
     */
    private fun scheduleAlertStripRefresh() {
        alertStripRefreshJob?.cancel()
        alertStripRefreshJob = viewModelScope.launch {
            delay(EVENT_REFRESH_DEBOUNCE_MS)
            refreshCronAlerts()
        }
    }

    /**
     * One trailing-debounced list fetch per burst of events, plus one late settle fetch only when
     * the burst finished a turn (HG-104). Each list fetch is a full `limit=500` page, and the old
     * schedule fired three of them (+250 ms, +1.5 s, +4.5 s) for every event — a streaming turn
     * restarted it constantly and a burst's tail still cost three pages. The terminal event can
     * precede SQLite visibility by a fraction of a second, which the debounce already covers; the
     * settle pass is for the title Hermes generates a few seconds after the first reply.
     * In-flight fetches stay coalesced by [refresh].
     */
    private fun scheduleEventRefresh(settle: Boolean) {
        if (settle) burstNeedsSettle = true
        eventRefreshJob?.cancel()
        eventRefreshJob = viewModelScope.launch {
            delay(EVENT_REFRESH_DEBOUNCE_MS)
            enqueueRefresh(automatic = true)
            if (!burstNeedsSettle) return@launch
            delay(EVENT_SETTLE_REFRESH_MS - EVENT_REFRESH_DEBOUNCE_MS)
            burstNeedsSettle = false
            enqueueRefresh(automatic = true)
        }
    }

    fun roleFilterScope(): String = accountSessions?.session?.value?.let {
        it.accountId + ":" + it.selectedDeviceId
    }.orEmpty()

    /** Outcome of [createSession]: the durable id, and whether a requested project folder was refused. */
    data class CreateResult(
        val id: String,
        val fellBackToDefault: Boolean,
        val deviceId: String? = null,
    )

    /**
     * Creates a session in [cwd] (a project folder) or, when null, in the gateway's launch
     * directory — the default project. A top-level create teaches [defaultProjectPath]. When the
     * gateway silently falls back because [cwd] no longer exists on the Mac, the session still
     * opens but [CreateResult.fellBackToDefault] is set so the UI can say so (HR-SESS-006).
     * Throws on failure so the shared FAB can explain it instead of silently dismissing its spinner.
     */
    internal fun launchSessionCreation(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): Job =
        runtimeStore.launchSessionCreation(viewModelScope.coroutineContext.minusKey(Job), block)

    suspend fun createSession(cwd: String? = null, profile: String = "default", firstTurn: com.hermes.client.ui.chat.FirstTurn? = null): CreateResult {
        restoreSelectedRoute()
        val route = accountSessions?.routingContext()
        val device = sessions.currentDeviceId()
        val transport = accountSessions?.transportRoutingContext()
        val creation = firstTurn?.prepareCreation?.invoke(firstTurn)
        val created = try {
            if (transport != null) kotlinx.coroutines.withContext(
                com.hermes.client.data.network.SendTransportOwner(transport) { accountSessions?.transportRoutingContext() },
            ) { chat.createSession(profile, cwd) } else chat.createSession(profile, cwd)
        } catch (error: Exception) {
            try {
                if (error is com.hermes.client.data.network.GatewayRequestNotSentException ||
                    error is com.hermes.client.data.network.GatewayReadinessTimeoutException
                ) {
                    creation?.failBeforeCreate?.invoke()
                } else if (creation != null && error !is kotlinx.coroutines.CancellationException) {
                    throw com.hermes.client.data.error.FirstTurnCreationUnconfirmed()
                }
            } finally {
                creation?.finishCreationFailure?.invoke()
            }
            throw error
        }
        try {
            if (accountSessions?.routingContext() != route) throw kotlinx.coroutines.CancellationException("Conversation route changed")
            creation?.bind?.invoke(created.id)
            if (accountSessions?.routingContext() != route) throw kotlinx.coroutines.CancellationException("Conversation route changed")
        } catch (error: Exception) {
            creation?.finishCreationFailure?.invoke()
            throw error
        }
        firstTurn?.copy(recoveryMessageId = creation?.messageId)?.let {
            if (it.startInCreatedSession?.invoke(it, created.id, profile, device) != true) {
                pendingShares.putTurn(route?.accountId, device, profile, created.id, it)
            }
        }
        if (cwd.isNullOrBlank()) {
            created.cwd?.let { projectPrefs.setDefaultProjectPath(it) }
            sessions.bindConversation(profile, created.id, device)
            return CreateResult(created.id, fellBackToDefault = false, deviceId = device)
        }
        val fellBack = created.cwd != null && !isDefaultProjectPath(created.cwd, cwd)
        sessions.bindConversation(profile, created.id, device)
        return CreateResult(created.id, fellBackToDefault = fellBack, deviceId = device)
    }

    private fun restoreSelectedRoute() {
        if (accountSessions?.restoreSelectedDeviceRoute() == true) chat.reconnect() else chat.connect()
    }

    /**
     * Re-homes [session] into [project] via `session.workspace.move`. Returns the product error on
     * failure (busy session, missing folder, …) or null on success; the list and tree refresh.
     */
    suspend fun moveToProject(session: Session, project: Project): AppError? {
        val route = accountSessions?.routingContext()
        fun requireRoute() {
            if (route != accountSessions?.routingContext() || route != accountSessions?.transportRoutingContext() ||
                (session.deviceId != null && session.deviceId != route?.deviceId)) {
                throw kotlinx.coroutines.CancellationException("Conversation route changed")
            }
        }
        requireRoute()
        val path = project.path
            ?: return AppError(AppErrorCode.PROJECT_FOLDER_MISSING, retryable = false, stage = "workspace_move")
        return runCatching { chat.moveWorkspace(session.id, path, session.profile, route?.deviceId) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .fold(
                onSuccess = {
                    requireRoute()
                    // The gateway answers a move with a `session.info` (running=false) for a live
                    // session; for a row that is not on screen the runtime store reads that as a
                    // completed-unread run. The user just acted on this session, so clear it —
                    // once now and once after the event has had time to land.
                    val key = SessionRuntimeKey(session.profile, session.id, session.deviceId)
                    runtimeStore.markRead(key)
                    viewModelScope.launch {
                        delay(750L)
                        requireRoute()
                        runtimeStore.markRead(key)
                    }
                    refresh()
                    if (_projects.value.tree.isNotEmpty()) loadProjectTree()
                    null
                },
                onFailure = {
                    requireRoute()
                    workspaceMoveError(it)
                },
            )
    }

    /**
     * Re-reads every list the changed session could be sitting in.
     *
     * [refresh] only refills `sessions`, which the Bots segment does not render — it reads the same
     * endpoint separately (see [loadBots]). Archiving a bot row therefore used to succeed upstream
     * while the row stayed on screen until the next resume. The row actions are shared with the
     * Chats segment (HG-54), so their refresh has to be too.
     *
     * Gated on the SESSION, not on [viewMode]: that flow is `WhileSubscribed`, so its `.value`
     * falls back to SESSIONS whenever nothing is collecting it — which is exactly the window a
     * background write can land in. What the session IS does not have that problem.
     */
    private fun refreshListsHolding(session: Session) {
        refresh()
        if (isBotSession(session.source)) loadBots()
    }

    fun rename(session: Session, title: String) = viewModelScope.launch {
        _rowMutationFailed.value = performRename(session, title)
    }

    fun archive(session: Session) = viewModelScope.launch {
        _rowMutationFailed.value = performArchive(session, archived = true)
    }

    fun delete(session: Session) = viewModelScope.launch {
        _rowMutationFailed.value = performDelete(session, archived = false)
    }

    suspend fun performRename(session: Session, title: String): AppError? =
        performRowMutation(session) { sessions.rename(session.id, title, session.profile, session.deviceId) }

    suspend fun performArchive(session: Session, archived: Boolean): AppError? =
        performRowMutation(session, reloadArchived = !archived, archiveAction = true) {
            sessions.archive(session.id, archived, session.profile, session.deviceId)
        }

    suspend fun performDelete(session: Session, archived: Boolean): AppError? =
        performRowMutation(session, reloadArchived = archived) {
            sessions.delete(session.id, session.profile, session.deviceId, session.runtimeRevision)
        }

    private suspend fun performRowMutation(
        session: Session,
        reloadArchived: Boolean = false,
        archiveAction: Boolean = false,
        write: suspend () -> Unit,
    ): AppError? {
        val route = accountSessions?.routingContext()
        fun requireRoute() {
            if (route != accountSessions?.routingContext()) {
                throw kotlinx.coroutines.CancellationException("Conversation route changed")
            }
        }
        try {
            write()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            requireRoute()
            return if (archiveAction) com.hermes.client.data.repository.archiveFailure(failure)
            else com.hermes.client.data.repository.sessionMutationFailure(failure)
        }
        requireRoute()
        if (reloadArchived) loadArchived(afterMutation = true)
        refreshListsHolding(session)
        return null
    }

    /** Background checks do not trigger runtime probes or replace a warm list with a spinner. */
    suspend fun checkPins(bots: Boolean): Boolean {
        val owner = listOwner()
        return try {
            val rows = if (bots) sessions.botSessions() else sessions.listAllProfiles()
            if (owner != listOwner()) return false
            if (!bots) feedback.reset()
            val state = _state.value
            _state.value = if (bots) state.copy(botSessions = rows, botError = null)
                else state.copy(sessions = rows, error = null)
            true
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            false
        } catch (_: Exception) {
            false
        }
    }

    fun togglePin(session: Session) = applyPins(listOf(session), null)

    fun importPins(rows: List<Session>, selected: Set<String>) = applyPins(rows, selected)

    private fun applyPins(rows: List<Session>, selected: Set<String>?) = viewModelScope.launch {
        if (!updatingPins.compareAndSet(false, true)) return@launch
        val scope = roleFilterScope()
        val login = accountSessions?.session?.value?.modelSyncGeneration
        fun currentOwner() = scope == roleFilterScope() && login == accountSessions?.session?.value?.modelSyncGeneration
        var failed = false
        var storageFailed = false
        var reveal = false
        val confirmations = mutableListOf<Pair<Session, Boolean>>()
        try {
            for (row in rows) {
                if (!currentOwner()) return@launch
                val key = PinStore.token(row.profile, row.id, row.deviceId)
                try {
                    val write = selected == null || (key in selected && row.pinned == false)
                    if (write) {
                        val target = if (selected != null) true else !checkNotNull(row.pinned)
                        sessions.setPinned(row, target)
                        if (!currentOwner()) return@launch
                        confirmations += row to target
                        reveal = reveal || target
                    }
                    if (selected != null || key in legacyPins.value) {
                        retiredPins.value = retiredPins.value + key
                        try {
                            pinStore.retire(setOf(key))
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            storageFailed = true
                        }
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failed = true
                }
            }
            if (!currentOwner()) return@launch
            if (selected == null || selected.isNotEmpty()) {
                val refreshed = checkPins(false)
                if (rows.any { isBotSession(it.source) } && !checkPins(true)) failed = true
                if (!refreshed) failed = true
                for ((row, target) in confirmations) {
                    val current = if (isBotSession(row.source)) state.value.botSessions else state.value.sessions
                    if (current.none { it.profile == row.profile && it.deviceId == row.deviceId &&
                            (it.lineageRootId ?: it.id) == (row.lineageRootId ?: row.id) && it.pinned == target }) failed = true
                }
                if (!currentOwner()) return@launch
                if (!failed && reveal) {
                    pinRevealTarget = confirmations.firstOrNull { it.second }?.first
                    _pinRevealRequests.value++
                }
            }
            if ((failed || storageFailed) && currentOwner()) {
                val code = if (failed) AppErrorCode.SESSION_PIN_UNCONFIRMED else AppErrorCode.SESSION_PIN_IMPORT_STORAGE
                _rowMutationFailed.value = AppError(code, false, stage = "session_pin")
            }
        } finally {
            updatingPins.value = false
        }
    }
}
