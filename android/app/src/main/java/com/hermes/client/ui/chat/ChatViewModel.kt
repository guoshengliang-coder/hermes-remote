package com.hermes.client.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.connectionBanner
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.data.network.GatewayRpcException
import com.hermes.client.data.network.ProfileDto
import com.hermes.client.data.network.str
import com.hermes.client.data.network.ModelTarget
import com.hermes.client.data.network.downloadOwnerKey
import com.hermes.client.data.progress.SessionRunPhase
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.progress.ManualHistoryResult
import com.hermes.client.data.progress.isActive
import com.hermes.client.data.repository.ActiveSessionStatus
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ModelChoice
import com.hermes.client.data.repository.ModelSwitchResult
import com.hermes.client.data.repository.ModelSwitchUnconfirmedException
import com.hermes.client.data.repository.ChatMediaRepository
import com.hermes.client.data.repository.ChatFileRepository
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.ProfileRepository
import com.hermes.client.data.repository.SessionReadStore
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.data.repository.SessionAccessState
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.di.DefaultDispatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.hermes.client.ui.localization.LocalizedText
import com.hermes.client.ui.localization.localizedText
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localizedMessage
import com.hermes.client.ui.localization.LanguagePreference
import com.hermes.client.ui.localization.resolve
import com.hermes.client.ui.localization.localized
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.ConversationDeviceStore

private class UploadHttpFailure(val response: HermesApiException) : RuntimeException(response)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chat: ChatRepository,
    private val sessions: SessionRepository,
    private val catalogStore: com.hermes.client.data.repository.ModelCatalogStore,
    private val reasoningPresets: com.hermes.client.data.repository.ReasoningPresetStore,
    private val profileRepo: ProfileRepository,
    private val profileManager: ProfileManager,
    private val favoritesStore: com.hermes.client.data.repository.ModelFavoritesStore,
    private val recentsStore: com.hermes.client.data.repository.ModelRecentsStore,
    private val pendingShareStore: com.hermes.client.share.PendingShareStore,
    private val tts: com.hermes.client.data.tts.TextToSpeechController,
    private val promptStore: com.hermes.client.data.repository.PromptStore,
    private val configRepo: com.hermes.client.data.repository.ConfigRepository,
    private val runtimeStore: SessionRuntimeStore,
    private val mediaRepository: ChatMediaRepository,
    private val fileRepository: ChatFileRepository,
    @param:DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
    private val projectPrefs: com.hermes.client.data.repository.ProjectPrefsStore,
    private val projectCatalog: com.hermes.client.data.repository.ProjectCatalog,
    private val botSendNotice: com.hermes.client.data.repository.BotSendNoticeStore,
    private val draftStore: com.hermes.client.data.repository.DraftSnapshot,
    /**
     * Messages that were submitted and refused (HG-49). Distinct from [draftStore]: a draft was
     * never sent, this one was and upstream said no, so it carries the code that says why and
     * whether trying again can work.
     */
    private val unsentStore: com.hermes.client.data.repository.UnsentSnapshot,
    /**
     * Application scope, for the draft write only (HG-41). It MUST NOT be `viewModelScope`: the
     * draft has to be saved precisely when the user leaves, and leaving pops the chat destination,
     * which clears this ViewModel and cancels that scope — the debounced write would be cancelled
     * exactly in the case it exists for. Nothing else here may use it.
     */
    private val draftScope: kotlinx.coroutines.CoroutineScope,
    private val accountSessions: AccountSessionManager? = null,
    private val conversationDevices: ConversationDeviceStore? = null,
    private val tableCredentials: com.hermes.client.data.auth.CredentialStore? = null,
    private val gatewayForVoice: com.hermes.client.data.network.HermesGatewayClient? = null,
    private val artifactDownloads: com.hermes.client.data.downloads.ArtifactDownloadManager? = null,
    private val draftDefaults: com.hermes.client.data.repository.DraftDefaultModelStore? = null,
) : ViewModel() {

    fun chartNamespace(): List<String> {
        val account = accountSessions?.session?.value
        return listOf(account?.baseUrl.orEmpty(), account?.accountId ?: "signed-out", currentDeviceId.orEmpty(), currentProfile.orEmpty(), storedSessionId)
    }

    fun workspaceUiKey(id: String, profile: String?, device: String?): String {
        val account = accountSessions?.session?.value
        val resolvedProfile = profile ?: profileManager.active.value
        val resolvedDevice = device ?: account?.let { conversationDevices?.resolve(it.accountId, resolvedProfile, id) } ?: account?.selectedDeviceId
        return com.hermes.client.ui.workspace.workspaceSessionKey(listOf(account?.baseUrl.orEmpty(), account?.accountId ?: "signed-out", resolvedDevice, resolvedProfile, id))
    }

    suspend fun voiceEndpoint(): com.hermes.client.data.network.GatewayWebSocketEndpoint =
        checkNotNull(gatewayForVoice) { "voice connection unavailable" }.voiceEndpoint()

    /**
     * RUN_ENDED: the store believed the run active, Hermes said it is not — the stale state was
     * corrected (the HG-8 exit). STILL_RUNNING: Hermes confirmed the run is live; the elapsed time
     * is in [lastConfirmedRunElapsedMs]. The other three are the idle-transcript outcomes.
     */
    enum class ConversationRefreshEvent { SUCCEEDED_CHANGED, SUCCEEDED_UNCHANGED, FAILED, RUN_ENDED, STILL_RUNNING }

    private companion object {
        /** How long a manual refresh waits for Hermes' session.info after probing an active run. */
        const val MANUAL_REFRESH_PROBE_SETTLE_MS = 1_500L

        /**
         * Debounce for the draft write (HG-41). Long enough that ordinary typing coalesces into
         * one whole-file rewrite, short enough that it has landed by the time a back press can
         * follow the keystroke that triggered it.
         */
        const val DRAFT_SAVE_DEBOUNCE_MS = 400L
        const val LIVE_HANDLE_TIMEOUT_MS = 25_000L
        const val STALE_SESSION_CODE = 4001

        /**
         * Upstream's durable lookup missed: `session.resume` cannot find this conversation in the
         * profile's state.db at all. Unlike [STALE_SESSION_CODE] — a live handle that merely went
         * stale and resumes into a fresh one — this one is terminal: resuming again can only fail.
         */
        const val SESSION_NOT_FOUND_CODE = 4007

        /**
         * Another surface already owns this conversation, so upstream refuses our `prompt.submit`:
         * only one client at a time may run a session. Not the same as 4009 "busy" — that is the
         * session running a turn of its own — and not terminal either: the moment the other side
         * lets go, the very same send succeeds. So this one keeps its retry, and only has to say
         * why (see [AppErrorCode.SESSION_OWNED_ELSEWHERE]).
         *
         * We classify on the number alone. The message upstream attaches names the owning surface
         * and its pid, but that text is not a contract — see docs/HERMES_CONTRACT.md.
         */
        const val SESSION_OWNED_ELSEWHERE_CODE = 4090

        /**
         * `pdf.attach` could not rasterise the PDF: the Mac's Hermes cannot reach `pdftoppm`
         * (poppler-utils). Upstream words it "pdftoppm not installed", but that is its view of its
         * own PATH, not of the disk — the managed Hermes runs as a launchd agent whose PATH is the
         * bare /usr/bin:/bin:/usr/sbin:/sbin, so a Homebrew poppler sitting in /opt/homebrew/bin is
         * invisible to it (HG-58: the binary had been installed four and a half hours earlier).
         *
         * Terminal for the phone either way: nothing it can do makes the next attempt land, so the
         * bubble names this instead of the generic send failure and withholds the tap.
         *
         * Classified on the number alone, like 4001/4007/4090 — see docs/HERMES_CONTRACT.md.
         */
        const val PDF_RENDER_DEPENDENCY_MISSING_CODE = 5028
        /**
         * The Connector dropped an answer that was too large to relay and said so in its place.
         * Declared in `data/network/HermesGatewayClient.kt`; minted by
         * `connector/src/oversized-frame.ts`.
         */
        const val RELAY_RESPONSE_TOO_LARGE_CODE =
            com.hermes.client.data.network.RELAY_RESPONSE_TOO_LARGE_CODE
    }

    /**
     * Upstream no longer has this conversation: it broadcast `session.reclaimed`, or `session.resume`
     * answered [SESSION_NOT_FOUND_CODE]. Distinct from an ordinary send failure because retrying can
     * never succeed — see [AppErrorCode.SESSION_NOT_FOUND].
     */
    private class SessionGoneException(reason: String) : Exception(reason)

    private val _state = MutableStateFlow(ChatUiState.empty())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val _deliveryRecovery = MutableStateFlow<Map<String, MessageDeliveryRecovery>>(emptyMap())
    val deliveryRecovery: StateFlow<Map<String, MessageDeliveryRecovery>> = _deliveryRecovery.asStateFlow()
    private val deliveryCheckJobs = mutableMapOf<String, Job>()
    // A slow restore may already hold a stale disk snapshot when removal commits.
    private val removedUnknownNotices = mutableSetOf<Pair<String, String>>()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    /**
     * How many conversations are still being turned into Markdown attachments (HG-38); 0 when
     * idle. The composer shows a line while it runs — the chips all land at once when it finishes,
     * rather than appearing one at a time in a "generating" state that `PendingAttachment` has no
     * notion of.
     */
    private val _attachingSessions = MutableStateFlow(0)
    val attachingSessions: StateFlow<Int> = _attachingSessions.asStateFlow()

    private var historyGeneration = 0L
    private val _historyChanged = MutableStateFlow(false)
    val historyChanged = _historyChanged.asStateFlow()

    /**
     * The older-page load at the top of the transcript (HG-104): the chat opens on the newest page
     * only, and scrolling to the top asks for the one before it. [OlderHistoryUiState.error] holds
     * the classified failure until the reader retries; an automatic retry on every scroll would
     * repeat a failing request as fast as the list can be flung.
     */
    private val _olderHistory = MutableStateFlow(OlderHistoryUiState())
    val olderHistory: StateFlow<OlderHistoryUiState> = _olderHistory.asStateFlow()
    private var olderHistoryJob: Job? = null

    /** Emits the number of picked conversations that could not be read; see [attachSessions]. */
    private val _sessionAttachFailures = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val sessionAttachFailures: kotlinx.coroutines.flow.SharedFlow<Int> = _sessionAttachFailures

    private val _refreshEvents = MutableSharedFlow<ConversationRefreshEvent>(extraBufferCapacity = 4)
    val refreshEvents: SharedFlow<ConversationRefreshEvent> = _refreshEvents
    private val _lastConfirmedRunElapsedMs = MutableStateFlow<Long?>(null)
    /** Set right before a STILL_RUNNING refresh event: how long the confirmed run has been going. */
    val lastConfirmedRunElapsedMs: StateFlow<Long?> = _lastConfirmedRunElapsedMs.asStateFlow()

    private val _sessionTitle = MutableStateFlow("新会话")
    val sessionTitle: StateFlow<String> = _sessionTitle.asStateFlow()
    // A real name can equal the localized toolbar placeholder. Keep its provenance.
    private var usingTitlePlaceholder = true

    private fun setSessionTitle(raw: String?, placeholder: String) {
        val name = displaySessionTitle(raw, fallback = "")
        usingTitlePlaceholder = name.isEmpty()
        _sessionTitle.value = name.ifEmpty { placeholder }
    }

    internal fun transcriptLinkTitle(fallback: String): String =
        if (usingTitlePlaceholder) fallback else _sessionTitle.value

    /** The folder this chat's tools run in; [projectLabel] null = the default project. */
    data class SessionWorkspace(
        val cwd: String?,
        val branch: String?,
        val gitRepoRoot: String?,
        val projectLabel: String?,
    )

    // Workspace facts: seeded from cached/list metadata on open, then kept live by the gateway's
    // `session.info` events (cwd/branch) and by a successful move from the subtitle picker.
    private val _workspace = MutableStateFlow<SessionWorkspace?>(null)
    val workspace: StateFlow<SessionWorkspace?> = _workspace.asStateFlow()

    /** Derived projects of the current profile — the picker's rows; empty ⇒ no subtitle at all. */
    private val _workspaceProjects = MutableStateFlow<List<com.hermes.client.domain.Project>>(emptyList())
    val workspaceProjects: StateFlow<List<com.hermes.client.domain.Project>> = _workspaceProjects.asStateFlow()


    private var defaultProjectPath: String? = null

    private fun applyWorkspace(cwd: String?, branch: String?, gitRepoRoot: String?) {
        if (cwd.isNullOrBlank() && gitRepoRoot.isNullOrBlank()) return
        _workspace.value = SessionWorkspace(
            cwd = cwd?.ifBlank { null },
            branch = branch?.ifBlank { null },
            gitRepoRoot = gitRepoRoot?.ifBlank { null },
            // The project's real name when the catalog knows it; the folder basename otherwise.
            projectLabel = projectCatalog.nameForPath(cwd, gitRepoRoot, defaultProjectPath),
        )
    }

    /**
     * The list behind「移动到项目」. Same source as the Projects page — before this it derived its
     * own from the session cache, which is why the two disagreed once the page started reading the
     * gateway. The warm cache is shown first so the sheet is never empty, then the authoritative
     * list replaces it; a failed fetch keeps the warm one rather than emptying the sheet.
     */
    private suspend fun rebuildWorkspaceProjects(profile: String?) {
        _workspaceProjects.value = projectCatalog.derivedFromCache(profile)
        runCatching { projectCatalog.refresh() }.onSuccess { _workspaceProjects.value = it }
    }

    /** Moves the current conversation, or updates the local project for an unsent draft. */
    suspend fun moveToProject(project: com.hermes.client.domain.Project): com.hermes.client.data.error.AppError? {
        if (localDraft) {
            _workspace.value = SessionWorkspace(project.path, null, null,
                project.label.takeUnless { project.id == com.hermes.client.ui.sessions.DEFAULT_PROJECT_ID })
            return null
        }
        val id = storedSessionId
        val profile = currentProfile
        val device = currentDeviceId
        val route = accountSessions?.transportRoutingContext()
        fun requireOwner() {
            if (storedSessionId != id || currentProfile != profile || currentDeviceId != device ||
                accountSessions?.transportRoutingContext() != route || (device != null && route?.deviceId != device)
            ) throw CancellationException("Conversation route changed")
        }
        val path = project.path
        if (id.isBlank() || _state.value.isGenerating || path == null) {
            val code = when {
                id.isBlank() -> com.hermes.client.data.error.AppErrorCode.SESSION_NOT_FOUND
                _state.value.isGenerating -> com.hermes.client.data.error.AppErrorCode.SESSION_BUSY
                else -> com.hermes.client.data.error.AppErrorCode.PROJECT_FOLDER_MISSING
            }
            return com.hermes.client.data.error.AppError(code, retryable = code == com.hermes.client.data.error.AppErrorCode.SESSION_BUSY, stage = "workspace_move")
        }
        requireOwner()
        val info = try {
            chat.moveWorkspace(id, path, profile, device)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            requireOwner()
            return com.hermes.client.ui.sessions.workspaceMoveError(failure)
        }
        requireOwner()
        applyWorkspace(info.cwd ?: path, info.branch, info.gitRepoRoot)
        return null
    }

    private var appLanguage: AppLanguage =
        LanguagePreference.SYSTEM.resolve()

    fun setAppLanguage(language: AppLanguage) {
        val oldNew = localized(appLanguage, "新会话", "New session")
        val oldChat = localized(appLanguage, "会话", "Chat")
        appLanguage = language
        if (!usingTitlePlaceholder) return
        _sessionTitle.value = when (_sessionTitle.value) {
            oldNew -> localized(language, "新会话", "New session")
            oldChat -> localized(language, "会话", "Chat")
            else -> _sessionTitle.value
        }
    }

    val connectionState: StateFlow<ConnectionState> = chat.connectionState

    private val _sessionAccessState = MutableStateFlow(SessionAccessState.UNKNOWN)
    val sessionAccessState: StateFlow<SessionAccessState> = _sessionAccessState.asStateFlow()

    /**
     * What the chat banner should say, or null for "say nothing". An outage shorter than the grace
     * never reaches the UI: switching away and back is not news, and flashing a banner for it made
     * a run that never stopped look broken. [connectionState] stays raw for send-enablement.
     */
    val connectionBanner: StateFlow<ConnectionState?> = chat.connectionState
        .connectionBanner()
        // WhileSubscribed, not Eagerly, and the difference is the whole point: the screen stops
        // collecting at ON_STOP, so the grace only ever runs while the chat is actually on screen.
        // Shared eagerly, an outage that began in the background — the socket is closed on purpose
        // once a backgrounded app goes idle — burned its grace where nobody could see it, and the
        // first frame back was already "interrupted", which then announced a recovery for a
        // disconnection the user was never shown. Time the user could not see is not disruption.
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0), null)

    // I1: expose 401 unauthorized so the nav layer can route back to Setup
    private val _unauthorized = MutableStateFlow(false)
    val unauthorized: StateFlow<Boolean> = _unauthorized.asStateFlow()

    // The model this session is confirmed to be using. Null until a switch succeeds (the gateway
    // doesn't report the session's current model up-front), so the picker shows "Model" until the
    // user changes it, then the chosen model as confirmation the switch took.
    private val _currentModel = MutableStateFlow<String?>(null)
    val currentModel: StateFlow<String?> = _currentModel.asStateFlow()

    // Provider list for the model sheet — served from the process-wide catalog store, which is
    // refreshed in the background on app start/foreground so the sheet opens instantly.
    val providers: kotlinx.coroutines.flow.StateFlow<List<com.hermes.client.data.network.ModelProviderDto>> =
        catalogStore.state.map { it.providers }
            .stateIn(
                viewModelScope,
                kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000),
                catalogStore.state.value.providers,
            )

    // Provider of the confirmed session model (set together with _currentModel on a successful switch).
    private val _currentProvider = MutableStateFlow<String?>(null)
    val currentProvider: kotlinx.coroutines.flow.StateFlow<String?> = _currentProvider.asStateFlow()

    // The profile's configured default model/provider (from config + the provider marked current).
    // Read on open so the UI can distinguish "following the default" from a session override.
    private val _defaultModel = MutableStateFlow<String?>(null)
    val defaultModel: StateFlow<String?> = _defaultModel.asStateFlow()

    /**
     * Set when this conversation came from a messaging channel rather than from this phone.
     * Drives the peer labels, the model chip's third state, hiding handoff, and the one-time
     * send notice. Null for an ordinary chat, which is every existing behaviour unchanged.
     */
    private val _botOrigin = MutableStateFlow<com.hermes.client.ui.sessions.BotOrigin?>(null)
    val botOrigin: StateFlow<com.hermes.client.ui.sessions.BotOrigin?> = _botOrigin.asStateFlow()

    /**
     * Set once when a conversation upstream reclaimed was silently replaced by a fresh one. The
     * screen re-navigates to this id: the runtime (and the message in flight) already moved, but
     * the navigation entry still names the dead conversation, and going back and forward would
     * otherwise reopen it.
     */
    private val _recreatedSessionId = MutableStateFlow<String?>(null)
    val recreatedSessionId: StateFlow<String?> = _recreatedSessionId.asStateFlow()

    /** Ids of turns sent from this device this session; see [com.hermes.client.ui.chat.userTurnLabel]. */
    private val _locallySentIds = MutableStateFlow<Set<String>>(emptySet())
    val locallySentIds: StateFlow<Set<String>> = _locallySentIds.asStateFlow()

    private val acknowledgedBotChannels = botSendNotice.acknowledged
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptySet())

    /**
     * True when the next message into this conversation should be preceded by the one-time notice:
     * a bot conversation on a channel this device has not been told about yet. The composer stays
     * clean the rest of the time — the price of saying it once is that it has to be said clearly.
     */
    val botNoticeNeeded: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(_botOrigin, acknowledgedBotChannels) { origin, acknowledged ->
            origin != null && origin.source !in acknowledged
        }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, false)

    /** The person has read the notice for this channel; never show it for that channel again. */
    fun acknowledgeBotNotice() {
        val source = _botOrigin.value?.source ?: return
        viewModelScope.launch { runCatching { botSendNotice.acknowledge(source) } }
    }

    /**
     * True while a bot conversation is open and has not been resumed yet. Opening one deliberately
     * does NOT resume: `bindLiveHandle` starts process polling, and browsing a log should not
     * materialise an agent runtime — nor poll it — for a conversation another process owns. The
     * first send resumes instead.
     */
    private var resumeDeferred: Boolean = false
    private var restoreOwner: com.hermes.client.data.repository.ModelOwner? = null
    private val _defaultProvider = MutableStateFlow<String?>(null)
    val defaultProvider: StateFlow<String?> = _defaultProvider.asStateFlow()

    // Set the moment a SESSION-scope switch succeeds; comparison alone can't tell an override
    // to the same model as the default apart from following it.
    private val _explicitSessionOverride = MutableStateFlow(false)

    /** True when this chat runs a session override instead of the profile default. */
    val sessionModelOverridden: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            _currentModel, _defaultModel, _explicitSessionOverride, _currentProvider, _defaultProvider,
        ) { cur, def, explicit, provider, defaultProvider ->
            val otherProvider = restoreOwner != null && !provider.isNullOrBlank() &&
                !defaultProvider.isNullOrBlank() && provider != defaultProvider
            explicit || (cur != null && def != null && (cur != def || otherProvider))
        }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)

    // The composer's opening text: this conversation's saved draft (HG-41), or text handed off
    // from a share (Share-to-Hermes). ChatScreen pre-fills the composer with it once.
    // The editor survives recreation of this ViewModel's UI, but is restored from the draft
    // store on navigation. A late send handoff cannot resurrect a saveable navigation snapshot.
    internal val composerDraft = androidx.compose.runtime.mutableStateOf("")
    private val _initialDraft = MutableStateFlow<String?>(null)
    val initialDraft: StateFlow<String?> = _initialDraft.asStateFlow()
    private var initialSharedText: String? = null
    fun initialDraftForComposer(current: String): String = when {
        current.isEmpty() -> _initialDraft.value.orEmpty()
        !initialSharedText.isNullOrBlank() -> composerSeed(current, initialSharedText) ?: current
        else -> current // A live/restored draft is newer than an asynchronous disk snapshot.
    }
    fun clearInitialDraft() { _initialDraft.value = null; initialSharedText = null }

    /** [SessionReadStore.token] for the open conversation; null until [open] resolves the profile. */
    private var draftToken: String? = null
    private var conversationDrafts: com.hermes.client.data.repository.DraftSnapshot = draftStore
    private var draftSaveJob: kotlinx.coroutines.Job? = null
    private var draftClearJob: Job? = null
    /**
     * Guards the composer-versus-disk race at open. The composer starts empty and only fills in
     * once the stored draft has been read, so until that read lands a blank composer means "not
     * filled in yet", not "the user cleared it" — writing it through would delete the very draft
     * being restored. [draftTouched] is the other side: if the user typed while the read was in
     * flight, their words win and the stored text is not pushed over them.
     */
    private var draftSeeded = false
    private var draftTouched = false

    /**
     * Remember the composer's unsent text (HG-41), debounced so typing is not a write storm —
     * Preferences DataStore rewrites the whole file on every edit.
     *
     * Blank text deletes the record rather than storing an empty one, so the session list never
     * marks a row 「草稿」 for a composer the user emptied.
     */
    fun rememberDraft(text: String) {
        val token = draftToken ?: return
        if (!draftSeeded && text.isBlank()) return
        draftTouched = true
        val drafts = conversationDrafts
        val editor = unsentComposer
        val attachments = _state.value.pendingAttachments
        draftSaveJob?.cancel()
        draftSaveJob = draftScope.launch {
            kotlinx.coroutines.delay(DRAFT_SAVE_DEBOUNCE_MS)
            if (editor != null && unsentComposer === editor && _composerRecoveryError.value == null) {
                saveUnsentComposer(editor, text, attachments).join()
            }
            drafts.save(token, text)
        }
    }

    suspend fun persistVoiceDraft(text: String) {
        val token = checkNotNull(draftToken)
        val drafts = conversationDrafts
        draftSaveJob?.cancel()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            drafts.save(token, text)
            check(drafts.read(token).orEmpty() == text) { "voice draft handoff incomplete" }
        }
    }

    /** Drop the draft now, ahead of the debounce — the message went out, or was thrown away. */
    fun clearDraft() {
        val token = draftToken ?: return
        draftSaveJob?.cancel()
        val drafts = conversationDrafts
        draftClearJob = draftScope.launch { drafts.clear(token) }
    }

    val instanceModels get() = favoritesStore.instance
    val modelSync get() = favoritesStore.sync
    suspend fun legacyModels(): com.hermes.client.data.sync.LegacyModelImport =
        com.hermes.client.data.sync.legacyModelImport(favoritesStore.legacyFavorites.first(), reasoningPresets.legacyPresets.first())

    val favorites: kotlinx.coroutines.flow.StateFlow<Set<String>> =
        favoritesStore.favorites.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptySet())

    /**
     * The 快捷切换 chips (docs/DESIGN.md §5.17): models this device recently switched to, newest
     * first. Stored as favKeys, split back into (provider, model) here rather than in the store,
     * so the store stays a plain ordered list of keys like the favourites set beside it.
     */
    val recentModels: kotlinx.coroutines.flow.StateFlow<List<com.hermes.client.ui.models.ModelRecent>> =
        recentsStore.recents
            .map { keys ->
                keys.mapNotNull { key ->
                    val parts = key.split('\u0000')
                    if (parts.size == 2) {
                        com.hermes.client.ui.models.ModelRecent(parts[0], parts[1])
                    } else null
                }
            }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())

    /** True while a response is being read aloud. */
    val speaking: kotlinx.coroutines.flow.StateFlow<Boolean> = tts.speaking

    /** Read [text] aloud (markdown stripped for cleaner speech). */
    fun readAloud(text: String) = tts.speak(speechText(text))

    /** Stop any current read-aloud. */
    fun stopReading() = tts.stop()

    fun fetchFile(file: com.hermes.client.domain.ChatFile, onResult: (Result<java.io.File>) -> Unit) {
        val device = currentDeviceId
        viewModelScope.launch {
            val result = runCatching {
                file.localPath?.let { java.io.File(it) }?.takeIf { it.isFile }?.let { return@runCatching it }
                // A conversation rebuilt from server history has no `localPath`, but the copy this
                // phone sent (or downloaded earlier) still sits in its deterministic cache slot.
                fileRepository.cachedCopy(file, device)?.let { return@runCatching it }
                val downloads = artifactDownloads
                if (downloads != null && file.remotePath != null) {
                    downloads.owner(device)?.let { owner ->
                        downloads.awaitTask(com.hermes.client.data.downloads.ArtifactDownloadManager.taskId(owner, file.remotePath))
                            ?.let(downloads::completedFile)?.let { return@runCatching it }
                    }
                }
                val metadata = fileRepository.metadata(file, device)
                if (downloads == null || metadata?.independentDownloads != true) {
                    if ((metadata?.sizeBytes ?: file.sizeBytes ?: 0) > com.hermes.client.domain.ARTIFACT_DOWNLOAD_LIMIT_BYTES) {
                        throw HermesApiException(501, "channel unavailable", errorCode = "HR-FILE-012")
                    }
                    return@runCatching fileRepository.download(file, device)
                }
                val task = downloads.enqueue(file, device)
                downloads.completedFile(task)?.let { return@runCatching it }
                downloads.schedule(task)
                val final = downloads.tasks.first { list -> list.any { it.id == task.id && it.status in setOf(
                    com.hermes.client.data.downloads.ArtifactDownloadStatus.COMPLETE,
                    com.hermes.client.data.downloads.ArtifactDownloadStatus.FAILED,
                    com.hermes.client.data.downloads.ArtifactDownloadStatus.PAUSED,
                    com.hermes.client.data.downloads.ArtifactDownloadStatus.CANCELLED,
                ) } }.first { it.id == task.id }
                if (final.status in setOf(com.hermes.client.data.downloads.ArtifactDownloadStatus.PAUSED,
                    com.hermes.client.data.downloads.ArtifactDownloadStatus.CANCELLED)) throw kotlinx.coroutines.CancellationException()
                downloads.completedFile(final) ?: throw HermesApiException(500, "download failed", errorCode = final.errorCode)
            }
            if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@launch
            onResult(result)
        }
    }

    /** The current HTML behind an inline `::preview` card (docs/DESIGN.md §5.23). */
    suspend fun previewDocument(path: String): String =
        fileRepository.previewDocument(path, currentDeviceId, INLINE_PREVIEW_MAX_BYTES)

    val fileDownloads get() = artifactDownloads?.tasks ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.hermes.client.data.downloads.ArtifactDownloadTask>())
    // This runs on chat mount, even without files. A bearer refresh here used to throw
    // shared connection failures into Compose. Real transfers still authenticate separately.
    fun fileDownloadOwner(): String? {
        val account = accountSessions?.session?.value ?: return null
        val device = currentDeviceId?.takeIf { it.isNotBlank() } ?: return null
        if (account.accountId != boundSendAccountId || account.modelSyncGeneration != boundLogin ||
            accountSessions.transportMode() != com.hermes.client.data.auth.AccountTransportMode.ACCOUNT) return null
        return account.downloadOwnerKey(device)
    }

    suspend fun observeDownloadOwner(update: (String?) -> Unit) {
        accountSessions?.session?.collect { update(fileDownloadOwner()) }
    }
    fun completedDownload(task: com.hermes.client.data.downloads.ArtifactDownloadTask) = artifactDownloads?.completedFile(task)
    fun pauseFileDownload(id: String) { artifactDownloads?.pause(id) }
    fun cancelFileDownload(id: String) { artifactDownloads?.cancel(id) }
    fun downloadFile(file: com.hermes.client.domain.ChatFile, onFailure: (Throwable) -> Unit) {
        val device = currentDeviceId
        viewModelScope.launch {
            try {
                val downloads = artifactDownloads ?: throw HermesApiException(501, "channel unavailable", errorCode = "HR-FILE-012")
                downloads.schedule(downloads.enqueue(file, device))
            } catch (error: Exception) { if (error !is kotlinx.coroutines.CancellationException) onFailure(error) }
        }
    }

    private val videoPositions = object : LinkedHashMap<String, Long>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 64
    }

    suspend fun prepareVideo(file: com.hermes.client.domain.ChatFile): com.hermes.client.data.video.VideoPlayback {
        val device = currentDeviceId
        fun local(video: java.io.File, owner: String): com.hermes.client.data.video.VideoPlayback {
            val key = "$owner#${video.path}#${video.length()}#${video.lastModified()}"
            return com.hermes.client.data.video.VideoPlayback(localFile = video,
                initialPosition = videoPositions[key] ?: 0, rememberPosition = { videoPositions[key] = it })
        }
        val downloads = artifactDownloads ?: throw HermesApiException(501, "channel unavailable", errorCode = "HR-FILE-012")
        val owner = downloads.owner(device) ?: throw HermesApiException(401, "video owner unavailable")
        file.localPath?.let { java.io.File(it) }?.takeIf { it.isFile }?.let { return local(it, owner) }
        fileRepository.cachedCopy(file, device)?.let { return local(it, owner) }
        if (file.remotePath != null) {
            downloads.awaitTask(com.hermes.client.data.downloads.ArtifactDownloadManager.taskId(owner, file.remotePath))
                ?.let(downloads::completedFile)?.let { return local(it, owner) }
        }
        val remote = try { downloads.videoRanges.prepare(file, device) }
        catch (error: HermesApiException) {
            // Older peers cannot serve Range video; retain their small-file full-download path.
            if (error.errorCode != "HR-FILE-012") throw error
            val metadata = fileRepository.metadata(file, device) ?: throw error
            if (metadata.independentDownloads || metadata.sizeBytes > com.hermes.client.domain.ARTIFACT_DOWNLOAD_LIMIT_BYTES) throw error
            return local(fileRepository.download(file, device), owner)
        }
        return com.hermes.client.data.video.VideoPlayback(repository = downloads.videoRanges, source = remote,
            initialPosition = videoPositions[remote.key] ?: 0, rememberPosition = { videoPositions[remote.key] = it })
    }

    suspend fun fileMetadata(file: com.hermes.client.domain.ChatFile) = fileRepository.metadata(file, currentDeviceId)

    /**
     * Fetch the files behind whatever images the transcript currently references (HG-44).
     *
     * Always hydrates the COMMITTED messages — the ones on screen — rather than a list some caller
     * happens to be holding. Every route into the transcript needs this: history parsed out of REST
     * carries a remote path and no local file, and the bubble draws that as a waiting mark. Two of
     * the four routes never called it at all, so a cold open showed waiting marks that only the
     * network could clear, and the network's own attempt was being discarded on the way back in.
     *
     * Never blocks the text. The transcript is authoritative as soon as it lands; the pictures
     * catch up, and `acceptHydratedImages` merges them by image id without disturbing live rows.
     */
    private fun hydrateImages(key: SessionRuntimeKey) {
        viewModelScope.launch {
            val committed = runtimeStore.messagesFor(key)
            if (committed.none { message -> message.images.any { it.localPath.isNullOrBlank() } }) return@launch
            runCatching { mediaRepository.hydrateMessages(committed, key.profile) }
                .onSuccess { runtimeStore.acceptHydratedImages(key, it) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "media", "hydrate s=${key.sessionId} failed: ${error.message}",
                    )
                }
        }
    }

    fun saveImageToGallery(
        image: com.hermes.client.domain.ChatImage,
        onResult: (Result<com.hermes.client.data.repository.SavedChatImage>) -> Unit,
    ) {
        viewModelScope.launch { onResult(runCatching { mediaRepository.saveToGallery(image) }) }
    }

    fun saveImageToUri(
        image: com.hermes.client.domain.ChatImage,
        destination: android.net.Uri,
        onResult: (Result<Unit>) -> Unit,
    ) {
        viewModelScope.launch { onResult(runCatching { mediaRepository.copyToUri(image, destination) }) }
    }

    fun prepareImageForShare(
        image: com.hermes.client.domain.ChatImage,
        onResult: (Result<java.io.File>) -> Unit,
    ) {
        // Sharing the preview would send a downscaled copy under the original's name (HG-115).
        viewModelScope.launch {
            onResult(runCatching { mediaRepository.requireLocalImage(mediaRepository.requiredOriginal(image)) })
        }
    }

    /**
     * Fetch the full-size copy of an image the bubble is showing a preview of, and merge it back
     * into the transcript so the fullscreen viewer sharpens in place (HG-115).
     *
     * Called when the viewer opens and on every page change. A no-op for an image that is already
     * the original, and silent on failure: the viewer keeps showing the preview, which is a softer
     * picture rather than no picture.
     */
    fun ensureFullSizeImage(imageId: String) {
        val key = runtimeKey ?: return
        val image = runtimeStore.messagesFor(key)
            .flatMap { it.images }
            .firstOrNull { it.id == imageId }
            ?: return
        if (image.originalPath == null) return
        viewModelScope.launch {
            val full = mediaRepository.original(image)
            // acceptHydratedImages merges by image id across every message, so the carrier message
            // it is handed only has to hold the image.
            if (full.originalPath == null) {
                runtimeStore.acceptHydratedImages(
                    key,
                    listOf(com.hermes.client.domain.ChatMessage(imageId, com.hermes.client.domain.Role.ASSISTANT, "", images = listOf(full))),
                )
            }
        }
    }

    fun imageExportName(image: com.hermes.client.domain.ChatImage): String =
        mediaRepository.exportDisplayName(image)

    fun imageExportMimeType(image: com.hermes.client.domain.ChatImage): String =
        mediaRepository.exportMimeType(image)

    /** Device-local saved prompts, for the composer's prompt picker. */
    val savedPrompts: kotlinx.coroutines.flow.StateFlow<List<com.hermes.client.data.repository.SavedPrompt>> =
        promptStore.prompts.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())

    data class ModelSheetUi(
        // favKey of the row whose selection is in flight; non-null disables the list (no double
        // submits) and shows the spinner on that row.
        val pendingKey: String? = null,
        val error: com.hermes.client.data.error.AppError? = null,
        val notice: ModelSheetNotice? = null,
        val confirmation: ModelConfirmation? = null,
    )
    data class ModelConfirmation(val provider: String, val model: String, val restoreDefault: Boolean)
    enum class ModelSheetNotice { DEFERRED, WARNING }
    // Model-LIST loading/error states (the sheet's pending/error covers selection, not the
    // list). Loading shows only while the cache is genuinely empty; a background refresh that
    // fails with a cached list stays silent. "Loaded but empty" still counts as an error so a
    // gateway that returns no providers doesn't render a silent empty shell.
    val providersLoading: kotlinx.coroutines.flow.StateFlow<Boolean> =
        catalogStore.state.map { it.refreshing && it.providers.isEmpty() }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)
    val providersError: kotlinx.coroutines.flow.StateFlow<Boolean> =
        catalogStore.state.map { it.providers.isEmpty() && !it.refreshing && (it.failed || it.loaded) }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Ask the process-wide catalog store for the provider list. Normally the store is already
     * warm (app-start background refresh); this remains as the sheet-open safety net and the
     * explicit-retry path.
     */
    fun ensureProviders(force: Boolean = false) {
        catalogStore.refresh(force = force)
        if (localDraft && (force || _defaultModel.value == null)) refreshDraftModel(force)
    }

    /**
     * Old session metadata can carry a model without its provider, and the default provider is
     * only knowable from the catalog — recompute both whenever the catalog lands so the sheet
     * can mark the current row (P0: unreliable "current" highlight).
     */
    private fun backfillProvidersFromCatalog() {
        if ((localDraft && draftDefaults != null) || restoreOwner != null) return
        val catalog = catalogStore.state.value.providers
        if (_defaultProvider.value.isNullOrBlank()) {
            _defaultProvider.value = com.hermes.client.ui.models.resolveModelProvider(
                catalog, null, _defaultModel.value,
            ) ?: catalog.firstOrNull { it.isCurrent }?.slug
        }
        if (_currentProvider.value.isNullOrBlank()) {
            _currentProvider.value = com.hermes.client.ui.models.resolveModelProvider(
                catalog, null, _currentModel.value,
            )
        }
    }

    init {
        // The catalog can land after open() (background refresh) — re-run the provider backfill
        // whenever it updates so the sheet can mark the current row/group.
        viewModelScope.launch {
            catalogStore.state.map { it.providers }.distinctUntilChanged()
                .collect { if (it.isNotEmpty()) backfillProvidersFromCatalog() }
        }
        // Re-check when the socket comes back. A lease can have moved to or from another client
        // while this phone was disconnected, and the composer must reflect that before the next
        // prompt rather than learning through a refused send.
        viewModelScope.launch {
            chat.connectionState
                // open() performs the initial inspection. Only later emissions represent a
                // reconnect, and skipping the eager StateFlow value also keeps construction from
                // observing conversation fields before their property initializers have run.
                .drop(1)
                .filter { it is ConnectionState.Connected }
                .collect {
                    val id = storedSessionId.takeIf { it.isNotBlank() } ?: return@collect
                    if (localDraft) {
                        if (draftDefaults == null) refreshDraftModel(force = true)
                        return@collect
                    }
                    refreshSessionAccess(id, currentProfile, runtimeKey?.let { key ->
                        runtimeStore.runtimes.value[key]?.liveHandle
                    })
                }
        }
        // A manual refresh requested mid-stream waits for the authoritative reply to finish. This
        // collector owns that one deferred request so repeated taps cannot start competing REST
        // swaps or overwrite deltas that have not reached history yet.
    }

    private val _modelSheet = MutableStateFlow(ModelSheetUi())
    val modelSheet: kotlinx.coroutines.flow.StateFlow<ModelSheetUi> = _modelSheet.asStateFlow()

    private val _profiles = MutableStateFlow<List<ProfileDto>>(emptyList())
    val profiles: StateFlow<List<ProfileDto>> = _profiles.asStateFlow()

    /** Active profile name — shown in the chat top bar so the user knows which tenant they're in. */
    val activeProfile: StateFlow<String?> = profileManager.active

    /** Slash-command catalog (name to description) for the composer palette. */
    private val _commands = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val commands: StateFlow<List<Pair<String, String>>> = _commands.asStateFlow()

    /** "@" mention completions for the current @-word in the composer. */
    private val _pathItems = MutableStateFlow<List<com.hermes.client.data.repository.PathItem>>(emptyList())
    val pathItems: StateFlow<List<com.hermes.client.data.repository.PathItem>> = _pathItems.asStateFlow()

    private var sessionId: String = ""
    private var storedSessionId: String = ""
    private var collectJob: Job? = null
    private var titleJob: Job? = null
    private var resumeJob: Job? = null
    private var sendJob: Job? = null
    private var refreshJob: Job? = null
    private var cachedHistoryJob: Job? = null
    private var runtimeKey: SessionRuntimeKey? = null
    /** Set when [open] finds a restored approval wait; emitted once the transcript is on screen. */
    private var approvalLostNoticePending = false

    /**
     * Upstream told us it reclaimed this conversation (`session.reclaimed`, broadcast when its
     * idle/LRU/WS-orphan reaper collects a session). The next `prompt.submit` would answer
     * "session not found", so the send path skips straight to recovery instead of spending a
     * doomed round trip first. Cleared when [open] binds a conversation.
     */
    private var sessionReclaimed = false

    /**
     * Positive evidence that this conversation has nothing to lose: it was opened as a brand-new
     * session and no server-persisted turn has been seen since. Only such a conversation may be
     * silently re-created when upstream reaps it. Anything else — including a history fetch that
     * never completed — counts as "might have history" and stays terminal, because re-creating it
     * would cut the transcript loose from everything said before.
     */
    private var sessionKnownEmpty = false

    /** A re-created conversation's id, held back until the turn that caused it has finished. */
    private var pendingRecreatedId: String? = null
    private var currentProfile: String? = null
    private var currentDeviceId: String? = null
    private var boundLogin: String? = null
    private var boundSendAccountId: String? = null
    private var liveHandleGate = CompletableDeferred<String>()
    private val resumeMutex = Mutex()

    /** Reconciles this visible transcript and live handle before the warm-start overlay exits. */
    suspend fun recoverForForeground(): Boolean {
        val id = storedSessionId.takeIf { it.isNotBlank() } ?: return false
        val key = runtimeKey ?: SessionRuntimeKey(currentProfile, id, currentDeviceId)
        val recovered = runtimeStore.recoverVisibleSession(key)
        refreshSessionAccess(id, currentProfile, runtimeStore.runtimes.value[key]?.liveHandle)
        return recovered
    }

    // Local new-chat state uses the real chat UI, without a resume/history request for a fake id.
    private var localDraft = false
    private var draftLoadJob: Job? = null
    private var modelScopeRevision = 0L
    private var displayedRuntime: ModelTarget? = null

    // A background recovery can bind a new handle independently of this screen's resume.
    // That handle can refresh the label, but never grants permission to send.
    private fun applyLiveModel(key: SessionRuntimeKey) {
        if (runtimeKey != key || localDraft || _botOrigin.value != null) return
        val handle = runtimeStore.runtimes.value[key]?.liveHandle ?: return
        val target = ModelTarget(chat.connectionGeneration, key.sessionId, handle, key.profile)
        if (displayedRuntime != target) displayedRuntime = null
        val live = chat.liveModels.display(target) ?: return
        displayedRuntime = target
        _currentModel.value = live.model
        _currentProvider.value = live.provider
    }

    private var modelHandleBinding: Pair<String, Int>? = null
    private var draftObservation: Job? = null
    private var draftModelJob: Job? = null

    // Compose renders before the open effect runs. Never paint the previous role in that frame.
    internal fun initialModel(id: String, profile: String, device: String?, draft: Boolean, current: String?): String? {
        if (storedSessionId == id && currentProfile == profile && (device == null || device == currentDeviceId) &&
            (if (draft) localDraft && localDraftOwner == draftModelOwner() else !localDraft)) return current ?: _currentModel.value
        return if (draft) draftDefaults?.peek(profile, device)?.model
        else draftDefaults?.transition(profile, id, device, consume = false)?.model
    }

    private fun applyDraftChoice(choice: ModelChoice) {
        _defaultModel.value = choice.model
        _defaultProvider.value = choice.provider
        if (!_explicitSessionOverride.value) {
            _currentModel.value = choice.model
            _currentProvider.value = choice.provider
        }
        _draftModelRead.value = DraftModelReadState(loading = false)
    }

    private var draftModelRevision = 0L
    private var localDraftOwner: List<String?>? = null
    private val _draftModelRead = MutableStateFlow(DraftModelReadState())
    val draftModelRead: StateFlow<DraftModelReadState> = _draftModelRead.asStateFlow()

    internal fun newChatDevice(): String? = currentDeviceId

    fun openLocalDraft(id: String, profile: String, cwd: String?, destinationDevice: String? = null) {
        val device = destinationDevice ?: accountSessions?.session?.value?.selectedDeviceId
        val owner = draftModelOwner()
        if (localDraft && storedSessionId == id && currentProfile == profile && currentDeviceId == device && localDraftOwner == owner) return
        draftObservation?.cancel()
        draftModelJob?.cancel()
        draftModelRevision++
        modelScopeRevision++
        manualRetryModel = null
        _modelSheet.value = ModelSheetUi()
        modelHandleBinding = null
        bindChatQueue(null)
        localDraft = true
        restoreOwner = null
        localDraftOwner = owner
        storedSessionId = id
        sessionId = id
        currentProfile = profile
        currentDeviceId = device
        val account = accountSessions?.session?.value
        boundLogin = account?.modelSyncGeneration
        boundSendAccountId = account?.accountId ?: accountSessions?.transportRoutingContext()?.accountId
        conversationDrafts = draftStore.forOwner(com.hermes.client.ui.workspace.workspaceSessionKey(listOf(
            account?.baseUrl.orEmpty(), account?.accountId ?: "signed-out")))
        draftToken = com.hermes.client.data.repository.SessionReadStore.token(profile, id, currentDeviceId)
        draftSeeded = true
        _state.value = ChatUiState(historyLoaded = true, pendingAttachments = _state.value.pendingAttachments)
        setSessionTitle(null, localized(appLanguage, "新会话", "New chat"))
        val cached = draftDefaults?.peek(profile, device)
        _currentModel.value = cached?.model
        _currentProvider.value = cached?.provider
        _defaultModel.value = cached?.model
        _defaultProvider.value = cached?.provider
        _explicitSessionOverride.value = false
        _reasoningEffort.value = null
        _draftModelRead.value = DraftModelReadState(loading = cached == null)
        draftObservation = viewModelScope.launch {
            draftDefaults?.observe(profile, device)?.collect { choice ->
                if (localDraft && storedSessionId == id && currentProfile == profile && draftModelOwner() == owner) {
                    applyDraftChoice(choice)
                }
            }
        }
        _workspace.value = SessionWorkspace(cwd, null, null, cwd?.substringAfterLast('/'))
        _workspaceProjects.value = emptyList()
        draftLoadJob?.cancel()
        draftLoadJob = viewModelScope.launch {
            defaultProjectPath = runCatching { projectPrefs.defaultProjectPath.first() }.getOrNull()
            val projects = runCatching { projectCatalog.forProfile(profile) }.getOrElse { projectCatalog.derivedFromCache(profile) }
            currentCoroutineContext().ensureActive()
            if (!localDraft || currentProfile != profile || storedSessionId != id) return@launch
            _workspaceProjects.value = projects
        }
        catalogStore.refresh(force = false)
        refreshDraftModel(force = false)
    }

    /** Projects and the catalogue must never delay the new-chat model read (HG-263). */
    fun refreshDraftModel(force: Boolean = true) {
        if (!localDraft || draftModelOwner() != localDraftOwner || (!force && draftModelJob?.isActive == true)) return
        val id = storedSessionId
        val profile = currentProfile ?: return
        val owner = draftModelOwner()
        val device = currentDeviceId
        val revision = ++draftModelRevision
        draftModelJob?.cancel()
        _draftModelRead.value = DraftModelReadState(loading = _defaultModel.value == null)
        draftModelJob = viewModelScope.launch {
            val result = runCatching {
                draftDefaults?.read(profile, force, device) ?: withTimeoutOrNull(10_000) {
                    val value = configRepo.get(profile)["model"] as? kotlinx.serialization.json.JsonPrimitive
                    value?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                } ?: error("Default model unavailable")
            }
            currentCoroutineContext().ensureActive()
            if (!localDraft || storedSessionId != id || currentProfile != profile ||
                draftModelRevision != revision || draftModelOwner() != owner) return@launch
            result.onSuccess { model ->
                applyDraftChoice(draftDefaults?.peek(profile, device) ?: ModelChoice(model))
                if (draftDefaults == null) backfillProvidersFromCatalog()
            }.onFailure {
                if (_defaultModel.value != null) {
                    _draftModelRead.value = DraftModelReadState(loading = false)
                    return@onFailure
                }
                // Full config and HTTP bodies may contain secrets; keep only the failed stage.
                _draftModelRead.value = DraftModelReadState(loading = false,
                    error = com.hermes.client.data.error.AppError(
                        com.hermes.client.data.error.AppErrorCode.MODEL_DEFAULT_READ_FAILED,
                        retryable = true, stage = "new_chat_default_model",
                    ))
            }
        }
    }

    private fun draftModelOwner(): List<String?> = accountSessions?.session?.value.let {
        listOf(it?.baseUrl, it?.accountId, it?.selectedDeviceId, it?.modelSyncGeneration)
    }

    fun firstTurn(text: String) = FirstTurn(text, _state.value.pendingAttachments,
        cwd = _workspace.value?.cwd,
        model = _currentModel.value.takeIf { _explicitSessionOverride.value },
        provider = _currentProvider.value.takeIf { _explicitSessionOverride.value },
        reasoning = _reasoningEffort.value, startInCreatedSession = ::startCreatedTurn,
        prepareCreation = accountSessions?.transportRoutingContext()?.let { route ->
            val localId = storedSessionId
            val profile = currentProfile
            val prepare: suspend (FirstTurn) -> FirstTurnCreation = { turn ->
                prepareFirstTurnCreation(turn, localId, profile, route)
            }
            prepare
        },
    )

    private suspend fun prepareFirstTurnCreation(
        turn: FirstTurn,
        localId: String,
        profile: String?,
        route: com.hermes.client.data.auth.AccountRoutingContext,
    ): FirstTurnCreation {
        if (accountSessions?.transportRoutingContext() != route) throw CancellationException("Conversation route changed")
        var id = "u-${java.util.UUID.randomUUID()}"
        val conversation = com.hermes.client.data.repository.PendingSendConversation(
            route.accountId, route.deviceId, profile, localId, turn.cwd, localCreation = true,
            model = turn.model, provider = turn.provider, reasoning = turn.reasoning,
        )
        val started = System.currentTimeMillis()
        runtimeStore.publishSendListFeedback(com.hermes.client.data.progress.SendListFeedback(
            id, conversation, turn.text.lineSequence().firstOrNull().orEmpty().ifBlank { turn.files.firstOrNull()?.name.orEmpty() }.take(80), started,
        ))
        val token = SessionReadStore.token(profile, localId, route.deviceId)
        val attachments = try {
            val saved = stageUnsentAttachments(turn.files)
            if (saved.size != turn.files.size) throw com.hermes.client.data.error.MessageJournalWriteFailed()
            if (accountSessions?.transportRoutingContext() != route) throw CancellationException("Conversation route changed")
            val previous = unsentStore.readAll(token).firstOrNull {
                it.conversation?.accountId == route.accountId && it.conversation.localCreation
            }
            if (previous?.deliveryUnconfirmed == true) throw com.hermes.client.data.error.FirstTurnCreationUnconfirmed()
            if (previous != null && previous.messageId != id) {
                runtimeStore.rekeySendListFeedback(id, previous.messageId)
                id = previous.messageId
            }
            saved
        } catch (error: Exception) {
            runtimeStore.updateSendListFeedback(id) { null }
            throw error
        }
        val awaiting = com.hermes.client.data.repository.UnsentRecord(
            token = token, messageId = id, text = turn.text,
            code = com.hermes.client.data.error.AppErrorCode.MESSAGE_OUTCOME_UNKNOWN.value,
            retryable = false, attachments = turn.files.size, attachmentMeta = attachments, updatedAt = System.currentTimeMillis(),
            deliveryUnconfirmed = true, conversation = conversation,
        )
        try {
            unsentStore.saveForDelivery(awaiting)
        } catch (error: Exception) {
            runtimeStore.updateSendListFeedback(id) { null }
            if (error is CancellationException) throw error
            throw com.hermes.client.data.error.MessageJournalWriteFailed()
        }
        val unsent = awaiting.copy(
            code = com.hermes.client.data.error.AppErrorCode.MESSAGE_SEND_FAILED.value,
            retryable = true, deliveryUnconfirmed = false,
        )
        return FirstTurnCreation(id, bind = { storedId ->
            unsentStore.bindCreation(token, unsent.copy(
                token = SessionReadStore.token(profile, storedId, route.deviceId),
                conversation = conversation.copy(sessionId = storedId, localCreation = false),
            ))
            runtimeStore.updateSendListFeedback(id) { it.copy(owner = conversation.copy(sessionId = storedId, localCreation = false)) }
        }, failBeforeCreate = {
            unsentStore.restoreCreation(unsent)
        }, finishCreationFailure = { runtimeStore.updateSendListFeedback(id) { null } })
    }

    private fun startCreatedTurn(turn: FirstTurn, id: String, profile: String, device: String?): Boolean {
        val route = accountSessions?.transportRoutingContext() ?: return false
        if (route.accountId != boundSendAccountId || route.deviceId != device || !localDraft) return false
        draftLoadJob?.cancel()
        draftObservation?.cancel()
        draftModelJob?.cancel()
        if (profile == currentProfile && draftModelOwner() == localDraftOwner) {
            _currentModel.value?.let { draftDefaults?.handoff(profile, id, device, ModelChoice(it, _currentProvider.value)) }
        }
        storedSessionId = id
        sessionId = id
        currentProfile = profile
        currentDeviceId = device
        runtimeKey = runtimeStore.register(id, profile, device)
        unsentToken = SessionReadStore.token(profile, id, device)
        sessionKnownEmpty = true
        // The application task owns its own resume; it does not wait for a new navigation entry.
        liveHandleGate = CompletableDeferred<String>().also {
            it.completeExceptionally(IllegalStateException("created conversation needs a live handle"))
        }
        dispatch(turn.text, turn.files, turn.onDelivered, recoveryMessageId = turn.recoveryMessageId, firstSettings = turn)
        return true
    }

    fun open(
        id: String,
        requestedProfile: String? = null,
        initialTitle: String? = null,
        isNewSession: Boolean = false,
        language: AppLanguage = LanguagePreference.SYSTEM.resolve(),
        requestedDeviceId: String? = null,
    ) {
        localDraft = false
        draftObservation?.cancel()
        localDraftOwner = null
        draftLoadJob?.cancel()
        draftModelRevision++
        draftModelJob?.cancel()
        setAppLanguage(language)
        // Configuration changes recreate the composition and re-run its LaunchedEffect, while the
        // navigation-scoped ViewModel and runtime remain alive. Reopening the same key used to mark
        // history loading, restart REST/resume, and show the skeleton for a layout-only change.
        // Treat open as idempotent for the already active stored session; an explicit profile or
        // session change still follows the complete path below.
        val requested = requestedProfile?.ifBlank { null }
        val profile = requested ?: if (storedSessionId == id) currentProfile else profileManager.active.value
        val account = accountSessions?.session?.value
        val resolvedDevice = requestedDeviceId?.takeIf { it.isNotBlank() }
            ?: account?.let { conversationDevices?.resolve(it.accountId, profile, id) }
            ?: account?.selectedDeviceId
        val owner = com.hermes.client.ui.workspace.workspaceSessionKey(listOf(
            account?.baseUrl.orEmpty(), account?.accountId ?: "signed-out",
        ))
        runtimeStore.bindPendingAttachmentOwner(owner)
        if (account != null && resolvedDevice != null) {
            conversationDevices?.bind(account.accountId, profile, id, resolvedDevice)
            if (accountSessions.routeToDevice(resolvedDevice)) chat.reconnect()
        }
        val existingKey = runtimeKey
        if (storedSessionId == id && existingKey == SessionRuntimeKey(profile, id, resolvedDevice) && collectJob?.isActive == true) {
            if (!initialTitle.isNullOrBlank()) {
                val fallback = if (isNewSession) localized(language, "新会话", "New session")
                else localized(language, "会话", "Chat")
                setSessionTitle(initialTitle, fallback)
            }
            com.hermes.client.data.diagnostics.DebugLog.log("session", "reuse($id)")
            // HG-124: reuse is not a licence to serve a stale transcript forever; one throttled
            // reconcile catches up behind the coverage gate without re-running the full open path.
            existingKey?.let { runtimeStore.requestReuseReconcile(it) }
            return
        }
        modelScopeRevision++
        manualRetryModel = null
        _modelSheet.value = ModelSheetUi()
        modelHandleBinding = null
        deliveryCheckJobs.values.forEach { it.cancel() }
        deliveryCheckJobs.clear()
        _deliveryRecovery.value = emptyMap()
        refreshJob?.cancel()
        _refreshing.value = false
        cachedHistoryJob?.cancel()
        olderHistoryJob?.cancel()
        _olderHistory.value = OlderHistoryUiState()
        sendJob?.cancel()
        unsentComposer = null
        _editingUnsentId.value = null
        _composerRecoveryError.value = null
        composerDraft.value = ""
        resumeJob?.cancel()
        liveHandleGate.completeExceptionally(CancellationException("session changed"))
        liveHandleGate = CompletableDeferred()
        runtimeKey?.let { runtimeStore.setVisible(it, false) }
        sessionId = id
        storedSessionId = id
        currentProfile = profile
        currentDeviceId = resolvedDevice
        boundLogin = account?.modelSyncGeneration
        boundSendAccountId = account?.accountId ?: accountSessions?.transportRoutingContext()?.accountId
        _sessionAccessState.value = SessionAccessState.UNKNOWN
        val key = runtimeStore.register(id, profile, resolvedDevice)
        runtimeKey = key
        // A conversation restored from disk as "waiting for approval" has no card to show: the
        // request carries no id and approval.respond returns nothing, so rebuilding one locally
        // could approve a command the user never saw. Say that instead of showing nothing
        // (HR-APPROVAL-002). Only for restored runtimes — live WAITING_APPROVAL with no card is
        // the ordinary gap between answering from the shade and the next gateway event.
        // Assigned outright, not only set: a previous open whose history never arrived must not
        // leave the flag armed for whatever conversation is opened next.
        approvalLostNoticePending = key in runtimeStore.restoredKeys.value &&
            runtimeStore.runtimes.value[key]?.phase == SessionRunPhase.WAITING_APPROVAL
        val cachedMeta = sessions.cachedSession(id, profile, currentDeviceId)
        val fallbackTitle = if (isNewSession) localized(language, "新会话", "New session") else localized(language, "会话", "Chat")
        val initialName = initialTitle?.takeIf { it.isNotBlank() } ?: cachedMeta?.title
        setSessionTitle(initialName, fallbackTitle)
        // Notifications name the task by this title; keep the runtime store in step.
        runtimeStore.setTitle(key, initialName)
        displayedRuntime = null
        _botOrigin.value = com.hermes.client.ui.sessions.botOriginOf(cachedMeta)
        val handoff = if (isNewSession && profile != null && _botOrigin.value == null)
            draftDefaults?.transition(profile, id, resolvedDevice, consume = true) else null
        // A fast first send can beat all model reads. Route it just like a warm handoff.
        val scopedOpen = isNewSession && draftDefaults != null && _botOrigin.value == null
        val target = if (scopedOpen && resolvedDevice != null) draftDefaults?.owner(resolvedDevice) else null
        restoreOwner = target
        val knownModel = cachedMeta?.model?.ifBlank { null }
        _currentModel.value = knownModel ?: handoff?.model
        _currentProvider.value = if (knownModel == null) handoff?.provider else cachedMeta.provider?.ifBlank { null }
        _defaultModel.value = null
        _defaultProvider.value = null
        _locallySentIds.value = emptySet()
        _workspace.value = null
        viewModelScope.launch {
            defaultProjectPath = runCatching { projectPrefs.defaultProjectPath.first() }.getOrNull()
            if (storedSessionId != id) return@launch
            rebuildWorkspaceProjects(profile)
            cachedMeta?.let { applyWorkspace(it.cwd, it.gitBranch, it.gitRepoRoot) }
        }
        _explicitSessionOverride.value = false
        _reasoningEffort.value = null
        val cachedHistory = sessions.cachedHistory(id, profile, currentDeviceId)
        sessionReclaimed = false
        sessionKnownEmpty = isNewSession && cachedHistory.isNullOrEmpty()
        val generation = ++historyGeneration
        _historyChanged.value = false
        runtimeStore.markHistoryLoading(key, null)
        // Cached transcripts carry image REFERENCES, not files: a row parsed out of history has a
        // remote path and no local one, which the bubble draws as a waiting mark. Neither cache
        // path used to hydrate, so a cold open showed waiting marks until the network answered —
        // and until HG-44 the network path's own hydration was being discarded, so they stayed
        // (docs/IMAGE_ATTACHMENT_REQUIREMENTS.md §5: waiting is a state, not a resting place).
        if (!cachedHistory.isNullOrEmpty()) {
            cachedHistoryJob = viewModelScope.launch {
                val organized = withContext(defaultDispatcher) {
                    cachedHistory.map { it.organizedForDisplay() }
                }
                if (runtimeKey != key) return@launch
                // Like disk preparation, a late memory snapshot yields to network/live content.
                runtimeStore.acceptCachedHistory(key, organized)
                hydrateImages(key)
            }
        }
        // The memory cache holds ten transcripts and dies with the process, so with ~200 sessions
        // a cold open is the normal case, not the exception. Ask the disk in parallel with the
        // network: whichever answers first ends the skeleton, and acceptCachedHistory stands down
        // if the network won (docs/DESIGN.md §5.4 rule 4).
        if (cachedHistory.isNullOrEmpty()) {
            viewModelScope.launch {
                // Keyed like history(): account mode writes under the device, so a read without
                // it never found what the network path had stored.
                val stored = runCatching { sessions.diskHistory(id, profile, currentDeviceId) }.getOrNull()
                if (storedSessionId != id || stored.isNullOrEmpty()) return@launch
                val organized = kotlinx.coroutines.withContext(defaultDispatcher) {
                    stored.map { it.organizedForDisplay() }
                }
                if (storedSessionId == id) {
                    if (organized.isNotEmpty()) sessionKnownEmpty = false
                    runtimeStore.acceptCachedHistory(key, organized)
                    hydrateImages(key)
                }
            }
        }
        collectRuntime(key)
        // What the composer opens with. A draft the user typed here themselves outranks a share
        // handoff — in practice they never compete, since a share only ever lands on the session
        // it just created, but if they ever did, the user's own unsent words are the ones to keep.
        val token = SessionReadStore.token(profile, id, currentDeviceId)
        val drafts = draftStore.forOwner(owner)
        conversationDrafts = drafts
        draftToken = token
        draftSeeded = false
        draftTouched = false
        draftSaveJob?.cancel()
        // A refused send is not a draft and does not go in the composer — it goes back on the
        // transcript as the failed bubble it was, with the code that explains it (HG-49).
        unsentToken = token
        bindChatQueue(key, owner, token)
        failedSends.clear()
        seedUnsent(token, id, key)
        val ps = pendingShareStore.take(id)
        initialSharedText = ps?.text
        viewModelScope.launch {
            runtimeStore.activeSend(key)?.join()
            val saved = drafts.read(token)
            if (storedSessionId != id) return@launch
            if (unsentComposer == null && (!draftTouched || !ps?.text.isNullOrBlank())) {
                composerSeed(saved, ps?.text)?.let { _initialDraft.value = it }
            }
            draftSeeded = true
        }
        com.hermes.client.data.diagnostics.DebugLog.log("session", "open($id)")
        // Load the server-authoritative title/model separately from history so neither request
        // blocks the other. A new zero-message session may not have metadata yet; it stays
        // "新会话" until Hermes emits session.title after the first prompt.
        viewModelScope.launch {
            val meta = runCatching {
                sessions.sessionMeta(id, profile, currentDeviceId)
            }.getOrNull()
            if (runtimeKey == key && meta != null) {
                setSessionTitle(meta.title, fallbackTitle)
                runtimeStore.setTitle(key, meta.title)
                if (displayedRuntime == null && (handoff == null || !meta.model.isNullOrBlank() ||
                        com.hermes.client.ui.sessions.botOriginOf(meta) != null)) {
                    _currentModel.value = meta.model?.ifBlank { null }
                    _currentProvider.value = meta.provider?.ifBlank { null }
                }
                com.hermes.client.ui.sessions.botOriginOf(meta)?.let { late ->
                    if (_botOrigin.value == null) {
                        // Classified only now — a deep link or a notification opened this before
                        // any list had been read. The resume it already fired is left alone rather
                        // than unwound; the next open reads the cache and defers properly.
                        com.hermes.client.data.diagnostics.DebugLog.log(
                            "session", "late bot classification for ${'$'}id",
                        )
                    }
                    _botOrigin.value = late
                }
                applyWorkspace(meta.cwd, meta.gitBranch, meta.gitRepoRoot)
            }
        }
        viewModelScope.launch {
            val requestStartedAt = System.currentTimeMillis()
            try {
                val observer = com.hermes.client.data.repository.SessionChangeObserver {
                    if (generation == historyGeneration && runtimeKey == key) _historyChanged.value = true
                }
                val rawHistory = kotlinx.coroutines.withContext(observer) {
                    sessions.history(id, profile, currentDeviceId)
                }
                val organizedHistory = kotlinx.coroutines.withContext(defaultDispatcher) {
                    rawHistory.map { it.organizedForDisplay() }
                }
                com.hermes.client.data.diagnostics.DebugLog.log("session", "history($id) → ${organizedHistory.size} messages")
                if (organizedHistory.isNotEmpty()) sessionKnownEmpty = false
                runtimeStore.acceptHistory(key, organizedHistory, requestStartedAt)
                // A newer Hermes hands the open approval back on resume (`open_requests`), and then
                // the card is on screen and nothing was lost.
                if (approvalLostNoticePending) {
                    approvalLostNoticePending = false
                    if (runtimeStore.runtimes.value[key]?.chat?.pendingApproval == null) {
                        appendSystem(approvalLostNotice(appLanguage))
                    }
                }
                // Do not hold the transcript behind image downloads. Show text and placeholders
                // immediately, then merge the thumbnails in as they land.
                //
                // Hydrate what the store COMMITTED, not `organizedHistory` (HG-44). `acceptHistory`
                // runs `alignMessageIds` over these rows, so the list fetched here and the list on
                // screen no longer share message ids. `acceptHydratedImages` now matches on image
                // ids, which survive the rewrite — but hydrating the committed list keeps the two
                // sides describing the same transcript, and costs nothing.
                hydrateImages(key)
            } catch (e: HermesApiException) {
                // A session with no persisted turn yet has no REST row either: upstream answers 404
                // {"detail":"Session not found"} until the first message lands, then 200. That is
                // the normal opening second of every new conversation, not a failure — reporting it
                // as one puts "无法加载历史消息" under a chat that is working fine, and buries the
                // real 404s (a conversation upstream actually reaped) in the noise.
                if (e.code == 404 && e.errorCode == null && sessionKnownEmpty) {
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "history", "history($id) 404 — new session has no stored turn yet",
                    )
                } else {
                    com.hermes.client.data.diagnostics.DebugLog.log("error", "history($id) failed: ${e.code} ${e.message}")
                    if (e.code == 401) { _unauthorized.value = true; return@launch }
                    val message = if (e.errorCode == "HR-BIND-011") {
                        localized(
                            appLanguage,
                            "此 Mac 已无法由当前账号使用，请选择其他设备。（HR-BIND-011）",
                            "That Mac is no longer available to this account. Choose another device. (HR-BIND-011)",
                        )
                    } else {
                        // Classified rather than lumped: a 5xx from the Mac, a dropped connection
                        // and an unreadable response ask for three different things from the person
                        // reading it (HG-72).
                        com.hermes.client.data.error.historyFailure(e).localizedMessage(appLanguage)
                    }
                    runtimeStore.historyFailed(
                        key,
                        message,
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                // Keep a cached/live transcript visible if history refresh fails.
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "error", "history($id) failed: ${e::class.simpleName}: ${e.message}",
                )
                runtimeStore.historyFailed(
                    key,
                    com.hermes.client.data.error.historyFailure(e).localizedMessage(appLanguage),
                )
            } finally {
                if (generation == historyGeneration) _historyChanged.value = false
            }
            // A share may have handed off an image; stage it so it shows as a chip and is
            // flushed to the gateway on the next send (rather than attaching immediately).
            ps?.let { share ->
                share.stagedFilePath?.let { path ->
                    val file = java.io.File(path)
                    runCatching { stageAttachment(file, share.imageMime ?: "application/octet-stream", share.attachmentName ?: "attachment") }
                        .onFailure { error ->
                            file.delete()
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            appendError(localizedText("附件处理失败（HR-FILE-001）", "Attachment failed (HR-FILE-001)"))
                        }
                }
                val imgB64 = share.imageBase64
                val imgMime = share.imageMime
                if (imgB64 != null && imgMime != null) {
                    // java.util.Base64 (not android.util.Base64): the latter is stubbed to a
                    // no-op returning null in the JVM unit-test environment (no Robolectric),
                    // which would silently drop every shared image under test. java.util.Base64
                    // is a real JDK class (available since API 26, our minSdk) so it decodes
                    // correctly both on-device and under test.
                    runCatching { java.util.Base64.getDecoder().decode(imgB64) }
                        .onSuccess { bytes -> stageAttachment(bytes, imgMime, share.attachmentName ?: "attachment") }
                        .onFailure { e ->
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            appendError(localizedText("附件处理失败（HR-FILE-001）", "Attachment failed (HR-FILE-001)"))
                        }
                }
                // HG-40: a 分享到会话 handed this conversation ready-made bytes — a transcript as
                // Markdown, or as an image. Staged as chips rather than attached immediately, so
                // the user can still say what they are for, and can drop one if they misfired.
                share.attachments.forEach { a ->
                    runCatching { stageAttachment(a.bytes, a.mimeType, a.name) }
                        .onFailure { e ->
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            appendError(localizedText("附件处理失败（HR-FILE-001）", "Attachment failed (HR-FILE-001)"))
                        }
                }
            }
            // Reuse this open's roster request, pinned to the destination for a new-chat handoff.
            val roster = async {
                runCatching {
                    if (!scopedOpen) profileRepo.list() else {
                        if (target == null) return@async null
                        val route = com.hermes.client.data.auth.AccountRoutingContext(target.account, target.device)
                        profileRepo.listFor(com.hermes.client.data.network.SendTransportOwner(route) {
                            route.takeIf { draftDefaults?.owner(target.device) == target }
                        })
                    }
                }.getOrNull()?.also { if (runtimeKey == key && !localDraft) _profiles.value = it }
            }
            launch {
                // Safety net only: the catalog store is normally warm from the app-start refresh.
                catalogStore.refresh(force = false)
                // Handoff is only for display. A restore action needs its own verified target.
                runCatching {
                    val defaultModel = if (scopedOpen) {
                        if (target == null || profile == null || draftDefaults?.owner(target.device) != target) return@runCatching
                        draftDefaults.read(profile, force = true, device = target.device)
                    } else (configRepo.get(profile)["model"] as?
                        kotlinx.serialization.json.JsonPrimitive)?.content?.ifBlank { null }
                    if (runtimeKey == key && !localDraft &&
                        (target == null || draftDefaults?.owner(target.device) == target)) {
                        _defaultModel.value = defaultModel
                        _defaultProvider.value = null
                        // Never for a bot conversation: the profile default is this phone's
                        // setting, not the model that answered on the other app, and writing it
                        // here made the chip name a model that had never touched that session.
                        if (_botOrigin.value == null &&
                            _currentModel.value.isNullOrBlank() &&
                            defaultModel != null
                        ) {
                            _currentModel.value = defaultModel
                        }
                        if (target == null) {
                            backfillProvidersFromCatalog()
                        } else {
                            val row = roster.await()?.singleOrNull {
                                (if (it.isDefault) "default" else it.name) == profile && it.model == defaultModel
                            }
                            if (runtimeKey == key && restoreOwner == target && draftDefaults?.owner(target.device) == target) {
                                _defaultProvider.value = row?.provider?.takeIf { it.isNotBlank() }
                            }
                        }
                    }
                }
            }
            launch { runCatching { _commands.value = chat.commandsCatalog() } }
            launch { refreshReasoning() }
        }
        // Resume is independent from REST history. The composer can be used immediately, but any
        // send awaits this gate so a stored database id is never submitted as a live runtime id.
        val gateForOpen = liveHandleGate
        resumeDeferred = com.hermes.client.ui.sessions.isBotSession(cachedMeta?.source)
        if (!resumeDeferred) {
            resumeJob = viewModelScope.launch {
                try {
                    runtimeStore.activeSend(key)?.join()
                    withTimeoutOrNull(3_000L) { refreshSessionAccess(id, profile, null) }
                    val handle = withTimeout(LIVE_HANDLE_TIMEOUT_MS) { recoverLiveHandle(id, profile, key) }
                    if (storedSessionId == id && liveHandleGate === gateForOpen) {
                        gateForOpen.complete(handle)
                    }
                } catch (cancelled: CancellationException) {
                    gateForOpen.cancel(cancelled)
                    throw cancelled
                } catch (error: Exception) {
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "session", "resume($id) failed: ${error.message}",
                    )
                    gateForOpen.completeExceptionally(error)
                }
            }
        }
        pendingShareStore.takeTurn(account?.accountId, resolvedDevice, profile, id)?.let { turn ->
            dispatch(turn.text, turn.files, turn.onDelivered, recoveryMessageId = turn.recoveryMessageId, firstSettings = turn)
        }
        titleJob?.cancel()
        titleJob = viewModelScope.launch {
            chat.events.filter {
                it.sessionId == null || it.sessionId == sessionId || it.sessionId == storedSessionId
            }
                .onEach { event ->
                    // Reclaim tears down a live runtime; the durable conversation can still resume.
                    if (event.type == "session.reclaimed" &&
                        (event.sessionId == sessionId || event.sessionId == storedSessionId) &&
                        (event.str("session_id") == null || event.str("session_id") == sessionId ||
                            event.str("session_id") == storedSessionId)
                    ) {
                        sessionReclaimed = true
                        com.hermes.client.data.diagnostics.DebugLog.log(
                            "session", "upstream reclaimed $storedSessionId; next send will recover",
                        )
                    }
                    if (event.type == "session.info" && (event.sessionId == sessionId || event.sessionId == storedSessionId)) {
                        applyLiveModel(key)
                        // Live workspace: cwd/branch straight from the gateway. Keep the repo root
                        // we already know when the folder did not change (session.info omits it).
                        val cwd = event.str("cwd")?.ifBlank { null }
                        if (cwd != null) {
                            val keepRoot = _workspace.value?.takeIf { it.cwd == cwd }?.gitRepoRoot
                            applyWorkspace(cwd, event.str("branch"), keepRoot)
                        }
                    }
                    if (event.type == "session.title") {
                        val eventBelongsHere = event.sessionId == sessionId || event.sessionId == storedSessionId
                        if (eventBelongsHere) {
                            event.str("title")?.let { setSessionTitle(it, fallbackTitle) }
                        } else if (event.sessionId == null) {
                            // Some gateway versions omit session_id on title events. Never apply that
                            // unscoped title directly: re-read this session's own metadata instead.
                            val meta = runCatching {
                                sessions.sessionMeta(storedSessionId, profile, currentDeviceId)
                            }.getOrNull()
                            if (this@ChatViewModel.storedSessionId == id && meta != null) {
                                setSessionTitle(meta.title, fallbackTitle)
                            }
                        }
                    }
                }
                .collect {}
        }
    }

    /** Force-sync only the current conversation without reopening its runtime or clearing UI. */
    /**
     * The user's "something looks wrong" button. It never queues behind a run the store believes
     * active: that belief is exactly what may be stale. It asks Hermes first, then refreshes the
     * transcript, then says which of the two things it found.
     */
    fun refreshCurrentConversation() {
        if (_refreshing.value) return
        startManualRefresh()
    }

    private fun startManualRefresh() {
        if (_refreshing.value || refreshJob?.isActive == true) return
        val key = runtimeKey
        val id = storedSessionId
        val profile = currentProfile
        if (key == null || id.isBlank()) {
            _refreshEvents.tryEmit(ConversationRefreshEvent.FAILED)
            return
        }
        refreshJob = viewModelScope.launch {
            _refreshing.value = true
            try {
                val wasActive = runtimeStore.runtimes.value[key]?.let { it.phase.isActive || it.chat.isGenerating } == true
                // Ask Hermes whichever way the belief runs. This used to be gated on `wasActive`,
                // which made the button one-directional: it could correct "I think it is running"
                // and never "I think it has finished" — and the second is the state the user is
                // staring at when they press it (HG-57: upstream ran for minutes, the screen showed
                // nothing, and the refresh they reached for never sent a single resume).
                runtimeStore.probe(key, force = true, includeIdle = true)
                runtimeStore.checkVisibleRun(key, snapshotRead = true)
                // Hermes answers session.resume with session.info{running}; give it a beat to land
                // so the outcome reported below is the confirmed one, not the stale one. Waiting
                // for the belief to *change* rather than for it to become false, because either
                // direction is now a possible answer.
                withTimeoutOrNull(MANUAL_REFRESH_PROBE_SETTLE_MS) {
                    runtimeStore.runtimes
                        .map { it[key]?.let { r -> r.phase.isActive || r.chat.isGenerating } == true }
                        .first { it != wasActive }
                }
                // The ownership lease can change without changing the transcript or the runtime
                // phase. Refreshing only resume/history left an occupied composer stuck read-only
                // until the app foregrounded or the socket reconnected (HG-82/HG-88).
                refreshSessionAccess(
                    id,
                    profile,
                    runtimeStore.runtimes.value[key]?.liveHandle,
                )
                val rawHistory = sessions.history(id, profile, currentDeviceId)
                val organizedHistory = withContext(defaultDispatcher) {
                    rawHistory.map { it.organizedForDisplay() }
                }
                // Navigation may have moved to another session while the request was in flight.
                if (runtimeKey != key || storedSessionId != id) return@launch
                val result = runtimeStore.acceptManualHistory(key, organizedHistory)
                val after = runtimeStore.runtimes.value[key]
                val stillActive = after?.let { it.phase.isActive || it.chat.isGenerating || it.chat.remoteRunning } == true
                runtimeStore.markRead(key)
                // Publish the committed runtime before the success event. The normal runtime
                // collector will observe the same value, but relying on collector scheduling here
                // could start viewport restoration against the pre-refresh composition.
                runtimeStore.runtimes.value[key]?.chat?.let { _state.value = it }
                // Stable-id rows update in place. Only changed geometry needs a viewport restore;
                // byte-for-byte identical history must not remount/reparse the transcript.
                _refreshEvents.emit(
                    when {
                        after?.chat?.replySync != null -> ConversationRefreshEvent.FAILED
                        wasActive && !stillActive -> ConversationRefreshEvent.RUN_ENDED
                        stillActive -> {
                            _lastConfirmedRunElapsedMs.value = after?.runStartedAt?.let { System.currentTimeMillis() - it }
                            ConversationRefreshEvent.STILL_RUNNING
                        }
                        result == ManualHistoryResult.CHANGED -> ConversationRefreshEvent.SUCCEEDED_CHANGED
                        else -> ConversationRefreshEvent.SUCCEEDED_UNCHANGED
                    },
                )
                launch {
                    val metadata = runCatching {
                        sessions.sessionMeta(id, profile, currentDeviceId)
                    }.getOrNull()
                    if (runtimeKey == key && metadata != null) {
                        val fallback = localized(appLanguage, "会话", "Chat")
                        setSessionTitle(metadata.title, fallback)
                        applyLiveModel(key)
                        if (displayedRuntime == null) {
                            _currentModel.value = metadata.model?.ifBlank { null }
                            _currentProvider.value = metadata.provider?.ifBlank { null }
                        }
                    }
                }
                // Text is authoritative immediately; media hydration may finish just after the
                // success affordance and merges by stable image identity without blanking rows.
                if (runtimeKey == key) hydrateImages(key)
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "session", "manual-refresh($id) → ${organizedHistory.size} messages",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: HermesApiException) {
                if (error.code == 401) _unauthorized.value = true
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "error", "manual-refresh($id) failed: ${error.code} ${error.message}",
                )
                _refreshEvents.emit(ConversationRefreshEvent.FAILED)
            } catch (error: Exception) {
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "error", "manual-refresh($id) failed: ${error.message}",
                )
                _refreshEvents.emit(ConversationRefreshEvent.FAILED)
            } finally {
                _refreshing.value = false
            }
        }
    }

    /**
     * The reader reached the top of the transcript: load the page before it (HG-104). A no-op
     * while a load runs, once the first row is held, and while a failure waits for [retryOlderHistory].
     */
    fun loadOlderHistory() {
        if (olderHistoryJob?.isActive == true || _olderHistory.value.error != null) return
        olderHistoryJob = viewModelScope.launch { loadOlderPages(untilStart = false) }
    }

    fun retryOlderHistory() {
        if (olderHistoryJob?.isActive == true) return
        val resync = _olderHistory.value.error?.code == com.hermes.client.data.error.AppErrorCode.HISTORY_INCOMPLETE
        _olderHistory.value = OlderHistoryUiState()
        olderHistoryJob = viewModelScope.launch {
            if (resync) {
                startManualRefresh()
                refreshJob?.join()
            }
            loadOlderPages(untilStart = false)
        }
    }

    suspend fun fullHistoryRow(locator: com.hermes.client.domain.HistoryLocator): com.hermes.client.data.network.MessageDto? {
        if (locator.sessionId != storedSessionId || locator.profile != currentProfile) return null
        return sessions.fullHistoryRow(locator, currentDeviceId)
    }

    /**
     * Page the open conversation back to its first row, for the actions that mean the whole
     * conversation rather than what has been scrolled into view: in-chat search, 我的提问 and
     * sharing (HG-104). Before paging they all read the transcript on screen, which was then
     * upstream's latest 500 rows. Returns false when a page failed; the failure is also left in
     * [olderHistory] so the top of the list offers the retry.
     */
    suspend fun loadEntireHistory(): Boolean {
        olderHistoryJob?.let { running -> if (running.isActive) running.join() }
        val resync = _olderHistory.value.error?.code == com.hermes.client.data.error.AppErrorCode.HISTORY_INCOMPLETE
        if (_olderHistory.value.error != null) _olderHistory.value = OlderHistoryUiState()
        val job = viewModelScope.launch {
            if (resync) {
                startManualRefresh()
                refreshJob?.join()
            }
            loadOlderPages(untilStart = true)
        }
        olderHistoryJob = job
        job.join()
        return _olderHistory.value.error == null
    }

    /** Fire-and-forget [loadEntireHistory] for surfaces that fill in as rows arrive. */
    fun loadEntireHistoryInBackground() {
        viewModelScope.launch { loadEntireHistory() }
    }

    private suspend fun loadOlderPages(untilStart: Boolean) {
        val key = runtimeKey ?: return
        val id = storedSessionId
        val profile = currentProfile
        val device = currentDeviceId
        val hasOlder = sessions.hasOlderHistory(id, profile, device)
        // HG-218: a locally created conversation has no REST transcript before its first
        // persisted turn. The first local bubble must not trigger a pointless 404 prefetch.
        // A real cached window overrides this hint, so later persisted history can still page.
        if (id.isBlank() || hasOlder == false || (sessionKnownEmpty && hasOlder == null)) return
        _olderHistory.value = OlderHistoryUiState(loading = true)
        try {
            var pages = 0
            while (pages < SessionRepository.FULL_HISTORY_MAX_PAGES) {
                val page = sessions.olderHistory(id, profile, device)
                if (runtimeKey != key) return
                val organized = withContext(defaultDispatcher) { page.messages.map { it.organizedForDisplay() } }
                val added = runtimeStore.prependOlderHistory(key, organized)
                pages++
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "history", "older($id) +${page.added} rows, +$added turns, start=${page.reachedStart}",
                )
                // added == 0 after the repository's bounded skips: nothing more will come.
                if (page.reachedStart || !untilStart || page.added == 0) break
            }
            if (untilStart && sessions.hasOlderHistory(id, profile, device) == true) {
                throw com.hermes.client.data.error.HistoryPageChangedException()
            }
            _olderHistory.value = OlderHistoryUiState()
            hydrateImages(key)
        } catch (cancelled: CancellationException) {
            _olderHistory.value = OlderHistoryUiState()
            throw cancelled
        } catch (error: Exception) {
            if (error is HermesApiException && error.code == 401) _unauthorized.value = true
            com.hermes.client.data.diagnostics.DebugLog.log(
                "error", "older($id) failed: ${error::class.simpleName}: ${error.message}",
            )
            if (runtimeKey == key) {
                _olderHistory.value = OlderHistoryUiState(
                    error = com.hermes.client.data.error.historyFailure(error),
                )
            }
        }
    }

    private fun mutateState(block: (ChatUiState) -> ChatUiState) {
        val next = block(_state.value)
        _state.value = next
        runtimeKey?.let { key -> runtimeStore.updateChat(key) { next } }
    }

    /**
     * HG-38: turn each picked conversation into its own Markdown attachment on this message.
     *
     * One document per conversation, never merged — that is what the requirement asks for, and a
     * merged file would also lose which turn came from where. The transcript is fetched from the
     * network rather than the cache: referencing a record that is missing its last three turns is
     * worse than waiting a moment for it.
     *
     * A conversation that cannot be read does not take the others down with it; the ones that
     * loaded still become chips and the count of failures is reported once.
     */
    fun attachSessions(picked: List<com.hermes.client.domain.Session>) {
        if (picked.isEmpty()) return
        _attachingSessions.value = picked.size
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val docs = mutableListOf<Pair<String, ByteArray>>()
            var failures = 0
            picked.forEach { source ->
                val markdown = runCatching {
                    // The whole conversation, not the newest page the chat screen opens on
                    // (HG-104): a referenced record missing its beginning is not that record.
                    val history = sessions.fullHistory(source.id, source.profile, source.deviceId)
                    transcriptMarkdownForAttachment(
                        title = source.title,
                        messages = history,
                        language = appLanguage,
                        exportedAtMillis = now,
                        maxBytes = MAX_DIRECT_ATTACHMENT_BYTES,
                        model = source.model,
                    )
                }.getOrElse { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "error", "attachSession(${source.id}) failed: ${e.message}",
                    )
                    null
                }
                if (markdown.isNullOrBlank()) {
                    failures++
                } else {
                    docs += transcriptAttachmentName(source.title, now) to markdown.toByteArray(Charsets.UTF_8)
                }
            }
            _attachingSessions.value = 0
            val names = uniqueAttachmentNames(docs.map { it.first })
            docs.forEachIndexed { index, (_, bytes) ->
                stageAttachment(bytes, "text/markdown", names[index])
            }
            if (failures > 0) _sessionAttachFailures.emit(failures)
        }
    }

    /**
     * HG-40: hand [text] and [attachments] to another conversation on this device.
     *
     * Parks them in the one-shot [com.hermes.client.share.PendingShareStore] keyed by the target,
     * exactly as an inbound share from another app does; the target's own `open()` picks them up
     * and turns them into a draft and chips. Nothing is sent — the user says what the content is
     * for, and then presses send (docs/SESSION_EXCHANGE_REQUIREMENTS.md §2).
     */
    fun deliverToSession(
        targetSessionId: String,
        text: String? = null,
        attachments: List<com.hermes.client.share.PendingShareAttachment> = emptyList(),
    ) {
        pendingShareStore.put(
            targetSessionId,
            com.hermes.client.share.PendingShare(text = text, attachments = attachments),
        )
    }

    fun stageAttachment(bytes: ByteArray, mimeType: String, name: String = "attachment") {
        // Generate the id outside update{}: staging is called from background (IO) threads, and the
        // update lambda can re-run under CAS contention — a shared counter would race/collide. UUID
        // is collision-free across threads.
        val id = "att-${java.util.UUID.randomUUID()}"
        require(bytes.size <= MAX_DIRECT_ATTACHMENT_BYTES) { "Attachment exceeds 6 MB" }
        mutateState { it.withAttachment(PendingAttachment(id, bytes, mimeType, name)) }
    }
    fun stageAttachment(file: java.io.File, mimeType: String, name: String = "attachment") {
        require(file.isFile && file.length() in 1L..MAX_FILE_ATTACHMENT_BYTES) { "Invalid staged attachment" }
        if (_state.value.pendingAttachments.size >= ATTACH_CAP) {
            file.delete()
            return
        }
        val id = "att-${java.util.UUID.randomUUID()}"
        mutateState { it.withAttachment(PendingAttachment(id, ByteArray(0), mimeType, name, stagedFile = file)) }
    }

    /** A viewer export must return to the same live workspace, without replacing its composer. */
    fun stageVideoFeedback(file: java.io.File, expectedScope: String): com.hermes.client.data.error.AppError? {
        val stage = "video_notes_attach"
        if (expectedScope != workspaceUiKey(storedSessionId, currentProfile, currentDeviceId)) {
            return com.hermes.client.data.error.AppError(com.hermes.client.data.error.AppErrorCode.VIDEO_NOTES_EXPORT, true, stage = stage)
        }
        if (_state.value.pendingAttachments.size >= ATTACH_CAP) {
            return com.hermes.client.data.error.AppError(com.hermes.client.data.error.AppErrorCode.VIDEO_NOTES_ATTACHMENTS_FULL, false, stage = stage)
        }
        return try {
            stageAttachment(file, "text/markdown", file.name)
            null
        } catch (failure: Exception) { com.hermes.client.data.error.videoFeedbackError(failure, export = true) }
    }
    fun removeAttachment(id: String) {
        if (queuePersistence.isLocked) return
        if (unsentComposer?.source?.attachments?.none { it.id == id } != false) {
            _state.value.pendingAttachments.firstOrNull { it.id == id }?.stagedFile?.delete()
        }
        mutateState { it.withoutAttachment(id) }
    }

    /** Put an edited image back where it came from, under the same id. See [withReplacedAttachment]. */
    fun replaceAttachment(id: String, bytes: ByteArray, mimeType: String, name: String) {
        if (queuePersistence.isLocked) return
        require(bytes.size <= MAX_DIRECT_ATTACHMENT_BYTES) { "Attachment exceeds 6 MB" }
        mutateState { it.withReplacedAttachment(id, bytes, mimeType, name) }
    }

    /** The staged bytes for [id], or null if it is gone — the editor's input. */
    fun pendingAttachment(id: String): PendingAttachment? =
        _state.value.pendingAttachments.firstOrNull { it.id == id }

    /** Create a fresh chat in the currently active profile for the top-bar + action. */
    suspend fun resolveLegacyOwner(id: String, device: String?): String? {
        val route = accountSessions?.routingContext()
        if (device != null && route?.deviceId != device) return null
        val rows = sessions.listAllProfiles() + sessions.archivedAllProfiles()
        if (route != accountSessions?.routingContext()) return null
        return rows.filter { it.id == id }.map { it.profile }.distinct().singleOrNull()
    }

    internal fun launchSessionCreation(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): Job =
        runtimeStore.launchSessionCreation(viewModelScope.coroutineContext.minusKey(Job), block)

    suspend fun createNewSession(profile: String, turn: FirstTurn? = null): String {
        val route = accountSessions?.transportRoutingContext()
        val device = currentDeviceId
        if (route != null && (route.deviceId != device || route.accountId != boundSendAccountId)) {
            throw com.hermes.client.data.error.SessionOwnerUnconfirmed()
        }
        val creation = turn?.prepareCreation?.invoke(turn)
        val id = try {
            if (route != null) kotlinx.coroutines.withContext(
            com.hermes.client.data.network.SendTransportOwner(route) { accountSessions?.transportRoutingContext() },
            ) { chat.createSession(profile, turn?.cwd).id } else chat.createSession(profile, turn?.cwd).id
        } catch (error: Exception) {
            try {
                if (error is com.hermes.client.data.network.GatewayRequestNotSentException ||
                    error is com.hermes.client.data.network.GatewayReadinessTimeoutException
                ) {
                    creation?.failBeforeCreate?.invoke()
                } else if (creation != null && error !is CancellationException) {
                    throw com.hermes.client.data.error.FirstTurnCreationUnconfirmed()
                }
            } finally {
                creation?.finishCreationFailure?.invoke()
            }
            throw error
        }
        try {
            if (accountSessions?.transportRoutingContext() != route || currentDeviceId != device) throw CancellationException("Conversation route changed")
            creation?.bind?.invoke(id)
        } catch (error: Exception) {
            creation?.finishCreationFailure?.invoke()
            throw error
        }
        turn?.copy(recoveryMessageId = creation?.messageId)?.let {
            if (it.startInCreatedSession?.invoke(it, id, profile, device) != true) {
                pendingShareStore.putTurn(route?.accountId, device, profile, id, it)
            }
        }
        return id
    }

    /**
     * Archives the open conversation. Returns null on success, or the error to show. Carries the
     * session's OWN profile: the gateway keeps a database per profile and 404s without it, which
     * would look like "archive silently did nothing" (the same trap the sessions list hit).
     */
    suspend fun archiveCurrentSession(): com.hermes.client.data.error.AppError? {
        val id = storedSessionId.takeIf { it.isNotBlank() }
            ?: return com.hermes.client.data.error.AppError(
                com.hermes.client.data.error.AppErrorCode.SESSION_NOT_FOUND,
                retryable = false, stage = "session_archive",
            )
        val profile = runtimeKey?.profile
        val device = currentDeviceId
        val route = accountSessions?.transportRoutingContext()
        fun requireOwner() {
            if (storedSessionId != id || runtimeKey?.profile != profile || currentDeviceId != device ||
                accountSessions?.transportRoutingContext() != route
            ) throw CancellationException("Conversation route changed")
        }
        val failure = try {
            sessions.archive(id, archived = true, profile, device)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            com.hermes.client.data.repository.archiveFailure(failure)
        }
        requireOwner()
        return failure
    }

    /** A send that raised, kept so the bubble's tap-to-retry can replay it with its attachments. */
    private data class FailedSend(
        val text: String, val attachments: List<PendingAttachment>,
        val error: com.hermes.client.data.error.AppError, val settings: FirstTurn? = null,
    )

    // Only an explicit, successfully applied switch can supersede the saved first-turn intent.
    // In particular, late defaults and session metadata must never silently retarget a retry.
    private var manualRetryModel: Pair<String, String>? = null

    private fun retrySettings(settings: FirstTurn?): FirstTurn? {
        val (provider, model) = manualRetryModel ?: return settings
        if (settings?.model == null || settings.model == model && settings.provider == provider) return settings
        return settings.copy(model = model, provider = provider, reasoning = null)
    }

    /**
     * This map used to be the ONLY record of why a send failed, and it dies with the ViewModel —
     * which the nav graph clears the moment the user presses back. The bubble outlived it in the
     * runtime store, so coming back showed a failure whose code had degraded to the generic
     * `HR-SESS-007` and whose "点按重试" tap fell straight through [retrySend]'s first line (HG-49).
     * It is now a cache in front of [unsentStore], seeded by [seedUnsent] when a conversation opens.
     */
    private val failedSends = LinkedHashMap<String, FailedSend>()

    private class PendingSend {
        var job: Job? = null
        var submitted = false
        var remoteAttachmentStarted = false
    }
    private val pendingSends = LinkedHashMap<String, PendingSend>()
    private data class UnsentComposerState(val messageId: String, val source: FailedSend, val withdrawn: Boolean)
    private var unsentComposer: UnsentComposerState? = null
    private val _editingUnsentId = MutableStateFlow<String?>(null)
    val editingUnsentId: StateFlow<String?> = _editingUnsentId.asStateFlow()
    private val _composerRecoveryError = MutableStateFlow<com.hermes.client.data.error.AppError?>(null)
    val composerRecoveryError = _composerRecoveryError.asStateFlow()
    private val composerActionMutex = Mutex()
    private var unsentWriteJob: Job? = null

    // A slow attachment cache write must not resurrect a record after its replacement cleared it.
    private fun writeUnsent(block: suspend () -> Unit): Job {
        val previous = unsentWriteJob
        return draftScope.launch { previous?.join(); block() }.also { unsentWriteJob = it }
    }

    private fun saveUnsentComposer(editor: UnsentComposerState, text: String, attachments: List<PendingAttachment>): Job {
        val token = unsentToken
        return writeUnsent {
            if (token == null) return@writeUnsent
            val original = unsentStore.readAll(token).firstOrNull { it.messageId == editor.messageId }
                ?: return@writeUnsent
            if (editor.withdrawn && text.isBlank() && attachments.isEmpty()) {
                unsentStore.clearMessage(token, editor.messageId)
                if (unsentComposer === editor) unsentComposer = null
                return@writeUnsent
            }
            unsentStore.save(original.copy(updatedAt = System.currentTimeMillis(), composer = com.hermes.client.data.repository.UnsentComposer(
                withdrawn = editor.withdrawn, text = text, attachments = attachments.size,
                attachmentMeta = stageUnsentAttachments(attachments),
            )))
        }
    }

    data class ComposerMessageResult(val text: String? = null, val error: com.hermes.client.data.error.AppError? = null)

    /** Move only a provably unsent turn into the composer. No server history is modified. */
    suspend fun prepareUnsentComposer(messageId: String, currentDraft: String, withdraw: Boolean = false): ComposerMessageResult =
        composerActionMutex.withLock {
            fun refusal(code: com.hermes.client.data.error.AppErrorCode) = ComposerMessageResult(
                error = com.hermes.client.data.error.AppError(code, retryable = false, stage = "unsent_composer"),
            )
            val message = _state.value.messages.firstOrNull { it.id == messageId } ?: return@withLock ComposerMessageResult()
            val expectedKey = runtimeKey
            if (message.delivery == com.hermes.client.domain.DeliveryState.SENT) {
                if (unsentComposer != null) return@withLock refusal(com.hermes.client.data.error.AppErrorCode.UNSENT_COMPOSER_OCCUPIED)
                return@withLock if (withdraw) ComposerMessageResult() else ComposerMessageResult(text = message.text)
            }
            if (currentDraft.isNotBlank() || !_initialDraft.value.isNullOrBlank() ||
                _state.value.pendingAttachments.isNotEmpty() || unsentComposer != null) {
                return@withLock refusal(com.hermes.client.data.error.AppErrorCode.UNSENT_COMPOSER_OCCUPIED)
            }
            if (message.delivery == com.hermes.client.domain.DeliveryState.UNCONFIRMED) {
                return@withLock refusal(com.hermes.client.data.error.AppErrorCode.MESSAGE_DELIVERY_UNCONFIRMED)
            }
            val pending = pendingSends[messageId]
            if (pending != null && !pending.submitted && !pending.remoteAttachmentStarted) {
                pending.job?.cancel()
                pending.job?.join()
                if (runtimeKey != expectedKey) return@withLock ComposerMessageResult()
            } else if (messageId !in failedSends) {
                runtimeKey?.let(runtimeStore::requestReuseReconcile)
                return@withLock refusal(com.hermes.client.data.error.AppErrorCode.MESSAGE_DELIVERY_UNCONFIRMED)
            }
            val source = failedSends[messageId] ?: return@withLock ComposerMessageResult()
            if (source.error.code == com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST) {
                return@withLock refusal(com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST)
            }
            val editor = UnsentComposerState(messageId, source, withdraw)
            unsentComposer = editor
            saveUnsentComposer(editor, source.text, source.attachments).join()
            if (runtimeKey != expectedKey || unsentComposer !== editor) return@withLock ComposerMessageResult()
            _editingUnsentId.value = if (withdraw) null else messageId
            mutateState { it.copy(pendingAttachments = source.attachments) }
            if (withdraw) {
                failedSends.remove(messageId)
                runtimeKey?.let { runtimeStore.removeMessage(it, messageId) }
                    ?: mutateState { it.withoutMessage(messageId) }
            }
            ComposerMessageResult(text = source.text)
        }

    fun cancelUnsentEdit() {
        val editor = unsentComposer ?: return
        unsentComposer = null
        _editingUnsentId.value = null
        _composerRecoveryError.value = null
        draftSaveJob?.cancel()
        mutateState { it.copy(pendingAttachments = emptyList()) }
        val token = unsentToken
        writeUnsent {
            token?.let { unsentStore.readAll(it) }?.firstOrNull { it.messageId == editor.messageId }?.let {
                if (editor.withdrawn) unsentStore.clearMessage(it.token, editor.messageId) else unsentStore.save(it.copy(composer = null))
            }
        }
        clearDraft()
    }

    /** Which conversation the entries in [failedSends] belong to, so the store write is addressed. */
    private var unsentToken: String? = null

    private fun rememberUnsent(messageId: String, failed: FailedSend, token: String? = unsentToken): Job? {
        if (token == unsentToken) failedSends[messageId] = failed
        if (token == null) return null
        return writeUnsent {
            unsentStore.save(
                com.hermes.client.data.repository.UnsentRecord(
                    token = token,
                    messageId = messageId,
                    text = failed.text,
                    code = failed.error.code.value,
                    retryable = failed.error.retryable,
                    attachments = failed.attachments.size,
                    attachmentMeta = stageUnsentAttachments(failed.attachments),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    /** Persist before submission: process death must never turn ambiguity into a retry. */
    private fun rememberUnconfirmed(messageId: String, text: String, atts: List<PendingAttachment>, token: String?) =
        writeUnsent {
            if (token != null) unsentStore.save(com.hermes.client.data.repository.UnsentRecord(
                token = token, messageId = messageId, text = text,
                code = com.hermes.client.data.error.AppErrorCode.MESSAGE_OUTCOME_UNKNOWN.value,
                retryable = false, attachments = atts.size, attachmentMeta = stageUnsentAttachments(atts),
                updatedAt = System.currentTimeMillis(), deliveryUnconfirmed = true,
            ))
        }

    /**
     * Give each refused attachment a disk copy and describe it for the record (HG-208).
     *
     * Images live only in memory until now; they are written through the media cache under the
     * same id-keyed name the outgoing bubble used, so there is exactly one copy. Ordinary files
     * were staged to disk when they were picked and are pointed at where they lie. An attachment
     * that cannot be given a readable copy is left out — the restore then sees meta and count
     * disagree and degrades to `HR-SESS-015`, which never sends half a message.
     */
    private suspend fun stageUnsentAttachments(
        atts: List<PendingAttachment>,
    ): List<com.hermes.client.data.repository.UnsentAttachment> = atts.mapNotNull { a ->
        runCatching {
            val path = if (a.kind == AttachmentKind.IMAGE) {
                mediaRepository.cacheOutgoing(a.id, a.bytes, a.mimeType).localPath
                    ?: error("media cache returned no path for ${a.id}")
            } else {
                a.stagedFile?.takeIf { it.isFile && it.length() > 0 }?.absolutePath
                    ?: error("staged attachment is not on disk")
            }
            com.hermes.client.data.repository.UnsentAttachment(
                id = a.id, name = a.name, mimeType = a.mimeType,
                path = path, sizeBytes = a.sizeBytes,
            )
        }.getOrNull()
    }

    /**
     * The turn stopped being unsent — it went out, it was replaced by a retry, or the user got rid
     * of it. Uses [draftScope] for the same reason the draft write does: leaving the screen is one
     * of the moments this has to survive.
     */
    private fun forgetUnsent(messageId: String) {
        failedSends.remove(messageId)
        val token = unsentToken ?: return
        writeUnsent {
            // A later successful turn must not erase an earlier unsent turn (HG-214).
            unsentStore.clearMessage(token, messageId)
        }
    }

    /**
     * Put a refused send back on screen after the ViewModel — or the whole process — went away.
     *
     * The bubble cannot come from history: upstream never accepted this turn, so no REST transcript
     * will ever contain it. It is re-inserted under its stored id, which is what lets a later retry
     * remove the same turn it replaces.
     *
     * Attachments come back from the disk copies the record points at (HG-208). When every listed
     * file is still readable the turn is replayable with them; when any is gone — or the record is
     * a v1 one that never listed any — the restored turn takes `HR-SESS-015` and is not retryable.
     * Either way the text alone is never quietly sent, per docs/ERROR_HANDLING.md.
     */
    private fun seedUnsent(token: String, sessionId: String, key: SessionRuntimeKey?) {
        viewModelScope.launch {
            key?.let(runtimeStore::activeSend)?.join()
            unsentWriteJob?.join()
            unsentStore.readAll(token).filter { it.queueOwner == null }.forEach { record ->
                if (record.conversation != null && record.conversation.accountId != accountSessions?.session?.value?.accountId) {
                    return@forEach
                }
                if (storedSessionId != sessionId || unsentToken != token) return@launch
                if ((token to record.messageId) in removedUnknownNotices) return@forEach
                if (failedSends.containsKey(record.messageId)) return@forEach
                if (record.deliveryUnconfirmed) {
                    if (runtimeStore.hasDeliveryReceipt(token, record.messageId)) return@forEach
                    val restore: (ChatUiState) -> ChatUiState = { state ->
                        state.withRestoredUserMessage(
                            record.text, record.messageId, com.hermes.client.domain.DeliveryState.UNCONFIRMED,
                        )
                    }
                    key?.let { runtimeStore.updateChat(it, restore) } ?: mutateState(restore)
                    return@forEach
                }
                val restored = withContext(defaultDispatcher) { restoreUnsentAttachments(record) }
                if (storedSessionId != sessionId || unsentToken != token) return@launch
                val currentMessages = key?.let { runtimeStore.runtimes.value[it]?.chat?.messages }
                    ?: _state.value.messages
                if (currentMessages.any {
                    it.id == record.messageId && it.delivery != com.hermes.client.domain.DeliveryState.FAILED
                }) return@forEach
                val lost = record.attachments > 0 && restored == null
                val code = if (lost) {
                    com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST
                } else {
                    com.hermes.client.data.error.AppErrorCode.entries.firstOrNull { it.value == record.code }
                        ?: com.hermes.client.data.error.AppErrorCode.MESSAGE_SEND_FAILED
                }
                failedSends[record.messageId] = FailedSend(
                    record.text,
                    restored ?: emptyList(),
                    com.hermes.client.data.error.AppError(
                        code,
                        retryable = record.retryable && !lost,
                        stage = "prompt_submit",
                    ),
                    record.conversation?.takeIf { it.model != null || it.reasoning != null }?.let {
                        FirstTurn(record.text, restored.orEmpty(), it.cwd, it.model, it.provider, it.reasoning)
                    },
                )
                val intent = record.conversation
                if (!lost && code == com.hermes.client.data.error.AppErrorCode.FIRST_MODEL_UNVERIFIED &&
                    intent?.model != null && intent.provider != null && intent.sessionId == sessionId &&
                    intent.deviceId == currentDeviceId && intent.profile == currentProfile &&
                    _modelSheet.value.confirmation == null && runtimeStore.takeModelQuestion(record.messageId)
                ) {
                    _modelSheet.value = ModelSheetUi(confirmation = ModelConfirmation(intent.provider, intent.model, false))
                }
                record.composer?.let { composer ->
                    val attachments = withContext(defaultDispatcher) {
                        restoreUnsentAttachments(record.copy(attachments = composer.attachments, attachmentMeta = composer.attachmentMeta))
                    }
                    if (storedSessionId != sessionId || unsentToken != token) return@launch
                    val source = failedSends[record.messageId] ?: return@forEach
                    // An evicted cache never turns an attachment message into a text-only send.
                    if (!lost && attachments != null) {
                        unsentComposer = UnsentComposerState(record.messageId, source, composer.withdrawn)
                        _editingUnsentId.value = if (composer.withdrawn) null else record.messageId
                        mutateState { it.copy(pendingAttachments = attachments) }
                        _initialDraft.value = composer.text
                        if (composer.withdrawn) {
                            failedSends.remove(record.messageId)
                            key?.let { runtimeStore.removeMessage(it, record.messageId) }
                            return@forEach
                        }
                    } else {
                        unsentComposer = UnsentComposerState(record.messageId, source, composer.withdrawn)
                        _editingUnsentId.value = record.messageId
                        _composerRecoveryError.value = com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.UNSENT_ATTACHMENTS_LOST, retryable = false,
                        )
                        _initialDraft.value = composer.text
                        if (composer.withdrawn) return@forEach
                    }
                }
                val restore: (ChatUiState) -> ChatUiState = { state ->
                    state.withRestoredUserMessage(record.text, record.messageId, com.hermes.client.domain.DeliveryState.FAILED)
                }
                key?.let { runtimeStore.updateChat(it, restore) } ?: mutateState(restore)
            }
        }
    }

    /**
     * The attachments a record can still put on screen, or null when it cannot put back all of
     * them — the caller treats that one answer as "the attachments are gone", never as "send the
     * text". A v1 record lists no paths, so it lands on null whenever it says it had attachments.
     */
    private fun restoreUnsentAttachments(
        record: com.hermes.client.data.repository.UnsentRecord,
    ): List<PendingAttachment>? {
        if (record.attachments == 0) return emptyList()
        if (record.attachmentMeta.size != record.attachments) return null
        return record.attachmentMeta.map { meta ->
            val file = java.io.File(meta.path)
            val kind = attachmentKind(meta.mimeType, meta.name)
            val limit = if (kind == AttachmentKind.IMAGE) {
                MAX_DIRECT_ATTACHMENT_BYTES.toLong()
            } else {
                MAX_FILE_ATTACHMENT_BYTES
            }
            if (!file.isFile || file.length() !in 1L..limit) return null
            if (kind == AttachmentKind.IMAGE) {
                PendingAttachment(meta.id, file.readBytes(), meta.mimeType, meta.name)
            } else {
                PendingAttachment(meta.id, ByteArray(0), meta.mimeType, meta.name, stagedFile = file)
            }
        }
    }

    /** Redacted diagnostic for a failed user turn (long-press → copy), null when it did not fail. */
    fun sendDiagnostic(messageId: String): String? = failedSends[messageId]?.error?.sanitizedDiagnostic()
        ?: if (_state.value.messages.any { it.id == messageId && it.delivery == com.hermes.client.domain.DeliveryState.UNCONFIRMED })
            com.hermes.client.data.error.AppError(com.hermes.client.data.error.AppErrorCode.MESSAGE_OUTCOME_UNKNOWN,
                retryable = false, stage = "prompt_submit").sanitizedDiagnostic() else null

    /**
     * Which failure a failed user turn actually was, so the bubble can say it. Null when the turn
     * did not fail. The bubble reads its copy and its compact code from this rather than guessing
     * from the delivery state — several failures share one state and must not share one sentence.
     */
    fun sendErrorCode(messageId: String): com.hermes.client.data.error.AppErrorCode? =
        if (_state.value.messages.any { it.id == messageId && it.delivery == com.hermes.client.domain.DeliveryState.UNCONFIRMED })
            com.hermes.client.data.error.AppErrorCode.MESSAGE_OUTCOME_UNKNOWN else failedSends[messageId]?.error?.code

    private fun hasUnknownNotice(messageId: String): Boolean = _state.value.messages.any {
        it.id == messageId && it.serverId == null && it.delivery == com.hermes.client.domain.DeliveryState.UNCONFIRMED
    }

    /** A bounded read, with its own result. Equal text never proves submission identity. */
    fun checkMessageDelivery(messageId: String) {
        if (!hasUnknownNotice(messageId) || _deliveryRecovery.value[messageId]?.let { it.checking || it.removing } == true) return
        val key = runtimeKey ?: return
        val id = storedSessionId
        val profile = currentProfile
        val device = currentDeviceId
        _deliveryRecovery.update { it + (messageId to MessageDeliveryRecovery(checking = true)) }
        deliveryCheckJobs[messageId] = viewModelScope.launch {
            fun stillCurrent() = runtimeKey == key && hasUnknownNotice(messageId) &&
                _deliveryRecovery.value[messageId]?.removing != true
            try {
                withTimeout(30_000L) {
                    runtimeStore.probe(key, force = true, includeIdle = true)
                    val raw = sessions.history(id, profile, device)
                    val history = withContext(defaultDispatcher) { raw.map { it.organizedForDisplay() } }
                    if (!stillCurrent()) return@withTimeout
                    val result = runtimeStore.acceptManualHistory(key, history)
                    runtimeStore.runtimes.value[key]?.chat?.let { _state.value = it }
                    if (result == ManualHistoryResult.BUSY) {
                        deliveryCheckFailed(messageId, com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.HISTORY_INCOMPLETE, retryable = true,
                            stage = "delivery_check", technicalCause = "history does not cover the live conversation",
                        ))
                    } else _deliveryRecovery.update { it + (messageId to MessageDeliveryRecovery(checked = true)) }
                }
            } catch (timeout: TimeoutCancellationException) {
                if (stillCurrent()) deliveryCheckFailed(messageId, com.hermes.client.data.error.AppError(
                    com.hermes.client.data.error.AppErrorCode.HISTORY_INCOMPLETE, retryable = true,
                    stage = "delivery_check", technicalCause = "status query deadline exceeded",
                ))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillCurrent()) deliveryCheckFailed(messageId, com.hermes.client.data.error.historyFailure(error))
            }
        }
    }

    private fun deliveryCheckFailed(messageId: String, error: com.hermes.client.data.error.AppError) {
        _deliveryRecovery.update { it + (messageId to MessageDeliveryRecovery(error = error)) }
    }

    /** Called only after the UI explains and confirms local removal. Never contacts the Mac. */
    fun removeUnknownNotice(messageId: String) {
        if (!hasUnknownNotice(messageId) || _deliveryRecovery.value[messageId]?.removing == true) return
        val token = unsentToken ?: return
        val key = runtimeKey ?: return
        deliveryCheckJobs.remove(messageId)?.cancel()
        _deliveryRecovery.update { it + (messageId to MessageDeliveryRecovery(removing = true)) }
        // Use the same application-scope write queue as pre-submit persistence. Navigation cannot
        // cancel the durable commit, or let an earlier queued save put the record back afterwards.
        writeUnsent {
            try {
                unsentStore.removeUnknownNotice(token, messageId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    if (runtimeKey == key && unsentToken == token) {
                        deliveryCheckFailed(messageId, com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.UNKNOWN_NOTICE_REMOVE_FAILED,
                            retryable = true, stage = "unknown_notice_remove",
                            technicalCause = error::class.simpleName,
                        ))
                    }
                }
                return@writeUnsent
            }
            // The application write scope is IO; runtime/UI state and restore fences live on Main.
            withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                removedUnknownNotices += token to messageId
                runtimeStore.updateChat(key) { state -> state.copy(messages = state.messages.filterNot {
                    it.id == messageId && it.serverId == null &&
                        it.delivery == com.hermes.client.domain.DeliveryState.UNCONFIRMED
                }) }
                if (runtimeKey == key && unsentToken == token) {
                    runtimeStore.runtimes.value[key]?.chat?.let { _state.value = it }
                    _deliveryRecovery.update { it - messageId }
                }
            }
        }
    }

    /** Replays a failed turn as a fresh message: the failed bubble is removed, then sent again. */
    fun retrySend(messageId: String) {
        if (unsentComposer?.messageId == messageId) return
        val failed = failedSends[messageId] ?: return
        // A terminal failure (the conversation is gone upstream) keeps its bubble and its code.
        // Re-dispatching would only repeat the same 4001/4007 and replace one dead error with
        // another; the UI does not offer the tap either, this is the belt to that braces.
        if (!failed.error.retryable || sendJob?.isActive == true || runtimeKey?.let(runtimeStore::activeSend) != null) return
        if (accountSessions != null) {
            val route = accountSessions.transportRoutingContext() ?: return
            if (route.deviceId != currentDeviceId || route.accountId != boundSendAccountId) return
            failedSends.remove(messageId)
            runtimeKey?.let { runtimeStore.removeMessage(it, messageId) }
                ?: mutateState { it.withoutMessage(messageId) }
            dispatch(failed.text, failed.attachments, recoveryMessageId = messageId, firstSettings = retrySettings(failed.settings))
        } else {
            forgetUnsent(messageId)
            runtimeKey?.let { runtimeStore.removeMessage(it, messageId) }
                ?: mutateState { it.withoutMessage(messageId) }
            dispatch(failed.text, failed.attachments, firstSettings = retrySettings(failed.settings))
        }
    }

    /**
     * Drop a failed turn the user does not want to send after all.
     *
     * The bubble goes, and so does the record `UnsentStore` keeps: withdrawing is only real if the
     * next cold start does not put the same bubble back on screen (HG-162). Nothing is told to the
     * Mac — an unsent turn never reached it — and a turn that *was* sent is not reachable here,
     * because the withdraw affordance only exists on a failed bubble.
     */
    fun discardFailedSend(messageId: String) {
        if (!failedSends.containsKey(messageId)) return
        forgetUnsent(messageId)
        runtimeKey?.let { runtimeStore.removeMessage(it, messageId) }
            ?: mutateState { it.withoutMessage(messageId) }
    }

    private fun updateDelivery(messageId: String, delivery: com.hermes.client.domain.DeliveryState) {
        runtimeKey?.let { runtimeStore.updateUserDelivery(it, messageId, delivery) }
            ?: mutateState { it.withDelivery(messageId, delivery) }
    }

    // Navigation-entry local. Restored queues and background recovery aren't user sends on this visit.
    internal var visitSendIds: List<String> = emptyList()
        private set
    private val visitQueueIds = mutableSetOf<String>()

    private var chatQueue: MutableStateFlow<QueuedChatMessages>? = null
    private var chatQueueJob: Job? = null
    private var chatQueueOwner: String? = null
    private val queuePersistence = Mutex()
    private var forceQueueJob: Job? = null
    private val _queuedMessages = MutableStateFlow(QueuedChatMessages())
    internal val queuedMessages = _queuedMessages.asStateFlow()

    private fun bindChatQueue(key: SessionRuntimeKey?, owner: String? = null, token: String? = null) {
        chatQueueJob?.cancel()
        forceQueueJob?.cancel()
        val queue = key?.let { runtimeStore.chatQueue(owner, it) }
        chatQueue = queue
        chatQueueOwner = owner
        _queuedMessages.value = queue?.value ?: QueuedChatMessages()
        if (key == null || queue == null || token == null) return
        chatQueueJob = viewModelScope.launch {
            launch { queue.collect { _queuedMessages.value = it } }
            if (!queue.value.restored) {
                val restored = unsentStore.readAll(token).asReversed().filter { it.queueOwner == owner }.map { record ->
                    val attachments = withContext(defaultDispatcher) {
                        try { restoreUnsentAttachments(record) }
                        catch (_: java.io.IOException) { null }
                    }
                    QueuedChatMessage(record.messageId, record.text, attachments.orEmpty(), record.attachments)
                }
                queue.update { current ->
                    if (current.restored) current
                    else current.copy(messages = restored, paused = restored.isNotEmpty(), restored = true)
                }
            }
            var unavailableChecks = 0
            while (chatQueue === queue) {
                val queued = queue.first { it.next != null }
                if (chatQueue !== queue) break
                val candidate = queued.next ?: continue
                if (candidate.attachmentCount != candidate.attachments.size) {
                    queue.value = queued.copy(paused = true, forceId = null)
                    appendQueueAttachmentsLost()
                } else if (canDeliverQueue(key)) {
                    val status = runtimeStore.readQueueRunStatus(key)
                    if (chatQueue !== queue) break
                    if (queue.value === queued && canDeliverQueue(key)) {
                        if (status == ActiveSessionStatus.IDLE) {
                            unavailableChecks = 0
                            queue.value = queued.copy(dispatchingId = candidate.id)
                            val delivered = java.util.concurrent.atomic.AtomicBoolean()
                            try {
                                dispatch(
                                    candidate.text, candidate.attachments,
                                    onDelivered = { delivered.set(true) },
                                    queuedMessageId = candidate.id,
                                    fromVisit = candidate.id in visitQueueIds,
                                    onPrepared = { failure ->
                                        if (failure == null) {
                                            visitQueueIds.remove(candidate.id)
                                            queue.update { it.remove(candidate.id) }
                                        } else if (chatQueue === queue) {
                                            appendQueueNotice(failure.localizedMessage(appLanguage))
                                        }
                                    },
                                )
                                sendJob?.join()
                            } finally {
                                queue.update {
                                    if (delivered.get()) it.copy(dispatchingId = null)
                                    else it.copy(dispatchingId = null, paused = it.messages.isNotEmpty(), forceId = null)
                                }
                            }
                        } else {
                            unavailableChecks = if (status == null) unavailableChecks + 1 else 0
                            if (unavailableChecks >= 3) {
                                unavailableChecks = 0
                                queue.value = queued.copy(paused = true, forceId = null)
                                appendQueueUnconfirmed()
                            }
                        }
                    }
                }
                delay(1250)
            }
        }
    }

    private fun queueRouteIsCurrent(key: SessionRuntimeKey): Boolean {
        if (localDraft || runtimeKey != key || _sessionAccessState.value == SessionAccessState.OWNED_ELSEWHERE ||
            connectionState.value !is ConnectionState.Connected
        ) return false
        val manager = accountSessions ?: return true
        val route = manager.transportRoutingContext() ?: return false
        val session = manager.session.value ?: return false
        val owner = com.hermes.client.ui.workspace.workspaceSessionKey(listOf(session.baseUrl, session.accountId))
        return owner == chatQueueOwner && route.deviceId == key.deviceId && route.accountId == boundSendAccountId
    }

    private fun canDeliverQueue(key: SessionRuntimeKey): Boolean =
        queueRouteIsCurrent(key) && liveHandleGate.isCompleted &&
            sendJob?.isActive != true && runtimeStore.activeSend(key) == null

    private fun appendQueueNotice(text: String) = mutateState { state ->
        state.copy(messages = state.messages + ChatMessage(
            id = "queue-${java.util.UUID.randomUUID()}", role = Role.SYSTEM, text = text, isError = true,
        ))
    }

    private fun appendQueueUnconfirmed() = appendQueueNotice(localized(
        appLanguage,
        "无法确认上一回合已结束，待发送消息仍在队列（HR-SYNC-002）。",
        "The previous turn could not be confirmed as finished. Your message is still queued (HR-SYNC-002).",
    ))

    private fun appendQueueAttachmentsLost() = appendQueueNotice(localized(
        appLanguage,
        "队列中的附件已不可用，请移除该条并重新添加附件（HR-SESS-015）。",
        "Queued attachments are unavailable. Remove this entry and add the files again (HR-SESS-015).",
    ))

    internal val queueAvailable: Boolean
        get() = accountSessions == null || currentDeviceId != null

    internal suspend fun enqueueMessage(text: String): Boolean = queuePersistence.withLock {
        val key = runtimeKey ?: return@withLock false
        val queue = chatQueue ?: return@withLock false
        val owner = chatQueueOwner ?: return@withLock false
        val token = unsentToken ?: return@withLock false
        val attachments = _state.value.pendingAttachments
        if (!queueRouteIsCurrent(key) || unsentComposer != null ||
            queue.value.stopping || (text.isBlank() && attachments.isEmpty())
        ) return@withLock false
        queue.first { it.restored }
        if (chatQueue !== queue || !queueRouteIsCurrent(key)) return@withLock false
        val message = QueuedChatMessage("u-${java.util.UUID.randomUUID()}", text, attachments)
        try {
            val savedAttachments = stageUnsentAttachments(attachments)
            check(savedAttachments.size == attachments.size)
            if (chatQueue !== queue || !queueRouteIsCurrent(key)) return@withLock false
            unsentStore.saveForDelivery(com.hermes.client.data.repository.UnsentRecord(
                token = token, messageId = message.id, text = text, attachments = attachments.size,
                attachmentMeta = savedAttachments, updatedAt = System.currentTimeMillis(), queueOwner = owner,
            ))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (chatQueue === queue) appendQueueNotice(com.hermes.client.data.error.AppError(
                com.hermes.client.data.error.AppErrorCode.MESSAGE_JOURNAL_FAILED, retryable = true,
            ).localizedMessage(appLanguage))
            return@withLock false
        }
        visitQueueIds.add(message.id)
        queue.update { it.copy(messages = it.messages + message) }
        if (chatQueue === queue) {
            val moved = attachments.mapTo(mutableSetOf()) { it.contentKey }
            mutateState { it.copy(pendingAttachments = it.pendingAttachments.filterNot { item -> item.contentKey in moved }) }
        }
        true
    }

    internal fun removeQueuedMessage(id: String) {
        val queue = chatQueue ?: return
        val token = unsentToken ?: return
        if (queue.value.stopping || queue.value.dispatchingId == id) return
        val message = queue.value.messages.firstOrNull { it.id == id } ?: return
        queue.update { it.copy(stopping = true) }
        viewModelScope.launch {
            try {
                unsentStore.clearAcknowledged(token, id)
                visitQueueIds.remove(id)
                queue.update { it.remove(id) }
                message.attachments.forEach { it.stagedFile?.delete() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (chatQueue === queue) appendQueueNotice(com.hermes.client.data.error.AppError(
                    com.hermes.client.data.error.AppErrorCode.MESSAGE_JOURNAL_FAILED, retryable = true,
                ).localizedMessage(appLanguage))
            } finally {
                queue.update { it.copy(stopping = false) }
            }
        }
    }

    internal fun resumeQueuedMessages() {
        chatQueue?.update { if (it.stopping) it else it.copy(paused = false) }
    }

    private enum class StopQueueResult { READY, REJECTED, UNCONFIRMED }

    internal fun forceQueuedMessage(id: String) {
        val key = runtimeKey ?: return
        val queue = chatQueue ?: return
        if (!queueRouteIsCurrent(key) || queue.value.stopping || queue.value.dispatchingId != null) return
        val selected = queue.value.messages.firstOrNull { it.id == id } ?: return
        if (selected.attachmentCount != selected.attachments.size) {
            appendQueueAttachmentsLost()
            return
        }
        val observedRun = runtimeStore.runtimes.value[key]?.runStartedAt
        val handle = sessionId
        queue.update { it.copy(stopping = true, paused = true, forceId = null) }
        forceQueueJob = viewModelScope.launch {
            try {
                val ready = withTimeoutOrNull(15_000) {
                    while (!canDeliverQueue(key)) {
                        if (!queueRouteIsCurrent(key) || chatQueue !== queue) return@withTimeoutOrNull StopQueueResult.UNCONFIRMED
                        delay(150)
                    }
                    val status = runtimeStore.readQueueRunStatus(key)
                    if (!queueRouteIsCurrent(key) || chatQueue !== queue || sessionId != handle) return@withTimeoutOrNull StopQueueResult.UNCONFIRMED
                    if (status == ActiveSessionStatus.IDLE) return@withTimeoutOrNull StopQueueResult.READY
                    if (status == null || observedRun == null || runtimeStore.runtimes.value[key]?.runStartedAt != observedRun) {
                        return@withTimeoutOrNull StopQueueResult.UNCONFIRMED
                    }
                    if (!requestStop(key, handle, observedRun)) return@withTimeoutOrNull StopQueueResult.REJECTED
                    while (queueRouteIsCurrent(key) && chatQueue === queue) {
                        val currentStatus = runtimeStore.readQueueRunStatus(key)
                        if (!queueRouteIsCurrent(key) || chatQueue !== queue || sessionId != handle) break
                        val currentRun = runtimeStore.runtimes.value[key]?.runStartedAt
                        if (currentRun != null && currentRun != observedRun) break
                        if (currentStatus == ActiveSessionStatus.IDLE) return@withTimeoutOrNull StopQueueResult.READY
                        delay(350)
                    }
                    StopQueueResult.UNCONFIRMED
                }
                if (ready == StopQueueResult.READY && chatQueue === queue && queueRouteIsCurrent(key)) {
                    queue.update { it.copy(paused = false, forceId = id) }
                } else if (ready != StopQueueResult.REJECTED && chatQueue === queue) {
                    appendQueueUnconfirmed()
                }
            } finally {
                queue.update { it.copy(stopping = false) }
            }
        }
    }

    fun send(
        text: String,
        onPrepared: ((com.hermes.client.data.error.AppError?) -> Unit)? = null,
    ): Boolean = sendWithReceipt(text, null, onPrepared)

    private fun sendWithReceipt(
        text: String,
        onDelivered: (() -> Unit)?,
        onPrepared: ((com.hermes.client.data.error.AppError?) -> Unit)? = null,
    ): Boolean {
        if (localDraft || _sessionAccessState.value == SessionAccessState.OWNED_ELSEWHERE || _composerRecoveryError.value != null) return false
        val atts = _state.value.pendingAttachments
        if ((text.isBlank() && atts.isEmpty()) || (onPrepared != null &&
                (sendJob?.isActive == true || runtimeKey?.let(runtimeStore::activeSend) != null))
        ) return false
        val editor = unsentComposer
        fun clearRecoveryEditor() {
            if (editor == null || unsentComposer !== editor) return
            unsentComposer = null
            _editingUnsentId.value = null
            draftSaveJob?.cancel()
            forgetUnsent(editor.messageId)
            if (!editor.withdrawn) {
                runtimeKey?.let { runtimeStore.removeMessage(it, editor.messageId) }
                    ?: mutateState { it.withoutMessage(editor.messageId) }
            }
        }
        val prepared = onPrepared?.let { notify ->
            { error: com.hermes.client.data.error.AppError? ->
                if (error == null) clearRecoveryEditor()
                notify(error)
            }
        }
        if (prepared == null) {
            clearRecoveryEditor()
            mutateState { it.copy(pendingAttachments = emptyList()) }
        }
        dispatch(text, atts, onDelivered, prepared, firstSettings = retrySettings(editor?.source?.settings), fromVisit = true)
        return true
    }

    /** HG-196: final speech completes the composer; rejected auto-sends leave its contents intact. */
    fun sendVoiceText(
        text: String,
        draft: String = "",
        onDelivered: (() -> Unit)? = null,
        onPrepared: ((com.hermes.client.data.error.AppError?) -> Unit)? = null,
    ): Boolean {
        if (text.isBlank() || _sessionAccessState.value == SessionAccessState.OWNED_ELSEWHERE ||
            connectionState.value !is ConnectionState.Connected || _state.value.isGenerating ||
            _attachingSessions.value > 0) return false
        val combined = if (draft.isBlank()) text.trim() else draft.trimEnd() + "\n" + text.trim()
        return sendWithReceipt(combined, onDelivered, onPrepared)
    }

    private fun dispatch(
        text: String,
        atts: List<PendingAttachment>,
        onDelivered: (() -> Unit)? = null,
        onPrepared: ((com.hermes.client.data.error.AppError?) -> Unit)? = null,
        recoveryMessageId: String? = null,
        queuedMessageId: String? = null,
        fromVisit: Boolean = false,
        firstSettings: FirstTurn? = null,
    ) {
        val messageId = queuedMessageId ?: recoveryMessageId ?: "u-${java.util.UUID.randomUUID()}"
        val manager = accountSessions
        val route = manager?.transportRoutingContext()?.takeIf {
            it.deviceId == currentDeviceId && it.accountId == boundSendAccountId
        }
        var firstGeneration: Int? = null
        val owner = route?.let {
            com.hermes.client.data.network.SendTransportOwner(it) {
                manager?.transportRoutingContext()?.takeIf {
                    firstGeneration == null || firstGeneration == chat.connectionGeneration
                }
            }
        }
        if (manager != null && owner == null) {
            val failure = com.hermes.client.data.error.AppError(
                com.hermes.client.data.error.AppErrorCode.SESSION_PROFILE_UNCONFIRMED, retryable = false,
            )
            if (onPrepared != null) onPrepared(failure)
            else if (recoveryMessageId == null) rememberUnsent(messageId, FailedSend(text, atts, failure, firstSettings))
            return
        }
        if (route != null && recoveryMessageId == null) {
            if (fromVisit) {
                visitSendIds = com.hermes.client.data.progress.visitSendIdsAfterDispatch(
                    messageId, visitSendIds, runtimeStore.sendListFeedback.value,
                )
            }
            runtimeStore.publishSendListFeedback(com.hermes.client.data.progress.SendListFeedback(
                messageId, com.hermes.client.data.repository.PendingSendConversation(
                    route.accountId, route.deviceId, currentProfile, storedSessionId, _workspace.value?.cwd,
                ), text.lineSequence().firstOrNull().orEmpty().ifBlank { atts.firstOrNull()?.name.orEmpty() }.take(80),
                System.currentTimeMillis(),
                baselineCount = sessions.cachedSession(storedSessionId, currentProfile, route.deviceId)?.messageCount,
            ))
        }
        val pending = PendingSend()
        pendingSends[messageId] = pending
        val expectedStoredId = storedSessionId
        val expectedProfile = currentProfile
        val expectedKey = runtimeKey
        val expectedToken = unsentToken
        val gateForSend = liveHandleGate
        // This turn is ours, not the channel peer's. Recorded before the send so the bubble is
        // signed correctly the moment it appears, whatever the send goes on to do.
        if (_botOrigin.value != null) _locallySentIds.value = _locallySentIds.value + messageId
        // A bot conversation opened without resuming (see [resumeDeferred]). Resume now rather
        // than letting the gate run out its 25-second timeout on the very first message.
        if (resumeDeferred && !gateForSend.isCompleted) {
            resumeDeferred = false
            if (owner != null) {
                gateForSend.completeExceptionally(IllegalStateException("send owns the deferred resume"))
            } else resumeJob = viewModelScope.launch {
                try {
                    val key = runtimeKey ?: return@launch
                    val handle = recoverLiveHandle(expectedStoredId, expectedProfile, key)
                    if (storedSessionId == expectedStoredId && liveHandleGate === gateForSend) {
                        gateForSend.complete(handle)
                    }
                } catch (cancelled: CancellationException) {
                    gateForSend.cancel(cancelled)
                    throw cancelled
                } catch (error: Exception) {
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "session", "deferred resume($expectedStoredId) failed: ${error.message}",
                    )
                    gateForSend.completeExceptionally(error)
                }
            }
        }
        fun requireSendOwner() {
            if (owner?.isCurrent() == false) throw CancellationException("Send route changed")
        }
        val sendTurn: suspend kotlinx.coroutines.CoroutineScope.() -> Unit = sendTurn@{
            var submitStarted = false
            var acknowledged = false
            var durablePreparation: com.hermes.client.data.repository.UnsentRecord? = null
            try {
                requireSendOwner()
                if (owner != null || onPrepared != null) {
                    try {
                        val token = checkNotNull(expectedToken)
                        val attachments = stageUnsentAttachments(atts)
                        check(attachments.size == atts.size) { "message attachments were not saved" }
                        requireSendOwner()
                        val preparation = com.hermes.client.data.repository.UnsentRecord(
                            token = token, messageId = messageId, text = text,
                            code = com.hermes.client.data.error.AppErrorCode.MESSAGE_SEND_FAILED.value,
                            attachments = atts.size, attachmentMeta = attachments, updatedAt = System.currentTimeMillis(),
                            conversation = route?.let { com.hermes.client.data.repository.PendingSendConversation(
                                accountId = it.accountId, deviceId = it.deviceId, profile = expectedProfile,
                                sessionId = expectedStoredId, cwd = firstSettings?.cwd ?: _workspace.value?.cwd,
                                model = firstSettings?.model, provider = firstSettings?.provider, reasoning = firstSettings?.reasoning,
                            ) },
                        )
                        unsentStore.saveForDelivery(preparation)
                        durablePreparation = preparation
                        requireSendOwner()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        val failure = com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.MESSAGE_JOURNAL_FAILED, retryable = true,
                        )
                        if (onPrepared != null) onPrepared(failure)
                        else {
                            rememberUnsent(messageId, FailedSend(text, atts, failure, firstSettings), expectedToken)?.join()
                            runtimeKey?.let { key -> runtimeStore.updateChat(key) {
                                it.withUserMessage(text, messageId = messageId).withDelivery(
                                    messageId, com.hermes.client.domain.DeliveryState.FAILED,
                                )
                            } }
                        }
                        return@sendTurn
                    }
                    val admitted = atts.mapTo(mutableSetOf()) { it.id }
                    mutateState { state -> state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id in admitted }) }
                    if (fromVisit) runtimeStore.updateSendListFeedback(messageId) { it.copy(prepared = true) }
                    onPrepared?.invoke(null)
                    draftClearJob?.join()
                }
                val outgoingImages = atts.filter { it.kind == AttachmentKind.IMAGE }.map { a ->
                    com.hermes.client.domain.ChatImage(
                        id = a.id, mimeType = a.mimeType,
                        state = com.hermes.client.domain.ImageTransferState.UPLOADING,
                    )
                }
                val outgoingFiles = atts.filter { it.kind != AttachmentKind.IMAGE }.map { a ->
                    com.hermes.client.domain.ChatFile(
                        id = a.id,
                        name = a.name,
                        mimeType = a.mimeType,
                        sizeBytes = a.sizeBytes,
                        state = com.hermes.client.domain.FileTransferState.UPLOADING,
                    )
                }
                runtimeKey?.let {
                    runtimeStore.beginPrompt(
                        it, text, outgoingImages, outgoingFiles, messageId,
                        clearPendingAttachments = queuedMessageId == null,
                    )
                }
                    ?: mutateState { it.withUserMessage(text, outgoingImages, outgoingFiles, messageId) }
                if (outgoingImages.isNotEmpty()) {
                    val cached = atts.filter { it.kind == AttachmentKind.IMAGE }.map { a ->
                        mediaRepository.cacheOutgoing(a.id, a.bytes, a.mimeType)
                    }
                    expectedKey?.let { runtimeStore.updateUserImages(it, messageId) { cached } }
                        ?: mutateState { state -> state.copy(messages = state.messages.map { message ->
                            if (message.id == messageId) message.copy(images = cached) else message
                        }) }
                }
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "session", "send($expectedStoredId) waiting for live handle",
                )
                val openedHandle = try {
                    // Includes time waiting for the resume mutex and the recovery RPC. A hung
                    // open/resume used to turn the nominal 25-second deadline into an endless wait.
                    withTimeout(LIVE_HANDLE_TIMEOUT_MS) {
                        try {
                            withTimeoutOrNull(LIVE_HANDLE_TIMEOUT_MS / 2) { gateForSend.await() }
                                ?: resumeForSend(expectedStoredId, expectedProfile)
                        } catch (cancelled: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            // The open job's gate was cancelled, but this send is still active.
                            resumeForSend(expectedStoredId, expectedProfile)
                        } catch (_: Exception) {
                            resumeForSend(expectedStoredId, expectedProfile)
                        }
                    }
                } catch (timeout: TimeoutCancellationException) {
                    throw IllegalStateException("live handle preparation timed out", timeout)
                }
                requireSendOwner()
                check(storedSessionId == expectedStoredId || storedSessionId == pendingRecreatedId) {
                    "conversation changed before send"
                }
                val selected = firstSettings?.model
                val source = firstSettings?.provider
                // The one-shot open gate can still hold the old handle after a reconnect or
                // an explicit model switch. Bind a retry to the current socket before verifying.
                val initialHandle = if (selected == null) openedHandle else {
                    expectedKey?.let { runtimeStore.runtimes.value[it]?.liveHandle }
                        ?.takeIf { !sessionReclaimed && modelHandleBinding == (it to chat.connectionGeneration) }
                        ?: resumeForSendWithDeadline(expectedStoredId, expectedProfile)
                }
                val generation = chat.connectionGeneration
                val target = ModelTarget(generation, storedSessionId, initialHandle, expectedProfile)
                fun sameRuntime() = chat.connectionGeneration == generation && owner?.isCurrent() != false &&
                    runtimeKey == expectedKey && storedSessionId == target.stored &&
                    modelHandleBinding == (initialHandle to generation) &&
                    expectedKey?.let { runtimeStore.runtimes.value[it]?.liveHandle } == initialHandle
                if (selected != null) {
                    firstGeneration = generation
                    if (source.isNullOrBlank() || !sameRuntime()) throw UnverifiedModel()
                    verifyFirstModel(chat.liveModels, target, source, selected, ::sameRuntime,
                        switch = { chat.switchSessionModel(target.handle, source, selected, false) },
                        confirm = {
                            if (localDraft) runtimeStore.deferModelQuestion(messageId)
                            else _modelSheet.value = ModelSheetUi(confirmation = ModelConfirmation(source, selected, false))
                        },
                    )
                    displayedRuntime = target
                    _currentModel.value = selected
                    _currentProvider.value = source
                    _explicitSessionOverride.value = true
                }
                firstSettings?.reasoning?.let { chat.reasoningSet(initialHandle, it); _reasoningEffort.value = it }
                val currentHandle = runtimeKey
                    ?.let { runtimeStore.runtimes.value[it]?.liveHandle }
                    ?.takeIf { it.isNotBlank() }
                    ?: initialHandle
                val isSlash = isKnownSlashCommand(text, commandsForSend(text))
                val sendContext = currentCoroutineContext()
                submitTurnWithRecovery(
                    initialHandle = currentHandle,
                    verifyHandle = { handle ->
                        if (selected != null && (handle != initialHandle || !sameRuntime() ||
                                chat.liveModels.current(target)?.matches(selected, source.orEmpty()) != true)) {
                            throw UnverifiedModel()
                        }
                    },
                    storedId = storedSessionId,
                    profile = expectedProfile,
                    text = text,
                    isSlash = isSlash,
                    queueOnly = queuedMessageId != null,
                    attachments = atts,
                    messageId = messageId,
                    onSubmitStarted = {
                        sendContext.ensureActive()
                        requireSendOwner()
                        val preparation = durablePreparation
                        if (preparation != null) {
                            unsentStore.saveForDelivery(preparation.copy(
                                code = com.hermes.client.data.error.AppErrorCode.MESSAGE_OUTCOME_UNKNOWN.value,
                                retryable = false, deliveryUnconfirmed = true,
                            ))
                        } else {
                            rememberUnconfirmed(messageId, text, atts, expectedToken).join()
                        }
                        submitStarted = true; pending.submitted = true
                        requireSendOwner()
                    },
                    onSubmitRejected = { submitStarted = false; pending.submitted = false },
                    onAcknowledged = {
                        acknowledged = true
                        runtimeStore.updateSendListFeedback(messageId) { it.copy(accepted = true) }
                        val deliveredKey = runtimeKey?.takeIf { it.sessionId == pendingRecreatedId } ?: expectedKey
                        deliveredKey?.let {
                            runtimeStore.updateUserDelivery(it, messageId, com.hermes.client.domain.DeliveryState.SENT)
                        } ?: updateDelivery(messageId, com.hermes.client.domain.DeliveryState.SENT)
                        if (expectedToken != null) {
                            runtimeStore.recordDeliveryReceipt(expectedToken, messageId)
                            withContext(kotlinx.coroutines.NonCancellable) {
                                try {
                                    unsentWriteJob?.join()
                                    unsentStore.clearAcknowledged(expectedToken, messageId)
                                } catch (error: Exception) {
                                    com.hermes.client.data.diagnostics.DebugLog.log(
                                        "session", "acknowledged message journal cleanup failed: ${error.javaClass.simpleName}",
                                    )
                                }
                            }
                        }
                    },
                    onRemoteAttachmentStarted = { sendContext.ensureActive(); pending.remoteAttachmentStarted = true },
                )
                atts.forEach { it.stagedFile?.delete() }
                if (onDelivered != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { onDelivered() } }
                failedSends.remove(messageId)
            } catch (cancelled: CancellationException) {
                if (acknowledged) throw cancelled
                if (!submitStarted) {
                    // Cancellation runs after open() may already have rebound this ViewModel.
                    // Address the original runtime and disk token, never the new conversation.
                    val error = com.hermes.client.data.error.AppError(
                        com.hermes.client.data.error.AppErrorCode.MESSAGE_SEND_FAILED,
                        retryable = true, technicalCause = "cancelled before prompt submission",
                        stage = "prompt_prepare",
                    )
                    if (route == null || manager?.session?.value?.accountId == route.accountId) {
                        withContext(kotlinx.coroutines.NonCancellable) {
                            rememberUnsent(messageId, FailedSend(text, atts, error, firstSettings), expectedToken)?.join()
                        }
                    }
                    val cancelledKey = runtimeStore.runtimes.value.entries
                        .firstOrNull { (_, runtime) -> runtime.chat.messages.any { it.id == messageId } }?.key
                        ?: expectedKey
                    cancelledKey?.let { key ->
                        runtimeStore.updateChat(key) { state ->
                            val shown = if (state.messages.any { it.id == messageId }) state
                                else state.withUserMessage(text, messageId = messageId)
                            shown.copy(messages = shown.messages.map { message ->
                                if (message.id != messageId) message else message.copy(
                                    delivery = com.hermes.client.domain.DeliveryState.FAILED,
                                    images = message.images.map { image ->
                                        image.copy(state = com.hermes.client.domain.ImageTransferState.FAILED)
                                    },
                                    files = message.files.map { file ->
                                        file.copy(state = com.hermes.client.domain.FileTransferState.FAILED)
                                    },
                                )
                            })
                        }
                        val runtime = runtimeStore.runtimes.value[key]
                        if (runtime?.phase == SessionRunPhase.SUBMITTING ||
                            (runtime?.phase == SessionRunPhase.RECONNECTING &&
                                runtime.phaseBeforeReconnect == SessionRunPhase.SUBMITTING)
                        ) runtimeStore.finishLocal(key)
                    }
                } else {
                    // A lost acknowledgement cannot prove non-delivery. Preserve the unknown turn
                    // separately and query history instead of offering a duplicate send.
                    expectedKey?.let { runtimeStore.updateUserDelivery(it, messageId, com.hermes.client.domain.DeliveryState.UNCONFIRMED) }
                        ?: mutateState { it.withDelivery(messageId, com.hermes.client.domain.DeliveryState.UNCONFIRMED) }
                    expectedKey?.let(runtimeStore::requestReuseReconcile)
                }
                throw cancelled
            } catch (e: Exception) {
                if (acknowledged) return@sendTurn
                // A gateway error or the live-handle timeout must surface ON THE BUBBLE (未发送 +
                // tap-to-retry, HR-SESS-007), never crash and never as a detached error row. The
                // session goes back to idle — a send that never left the phone is not a failed run.
                //
                // One failure is NOT retryable: upstream no longer has the conversation and we were
                // not able to replace it. Offering "点按重试" there is a lie — every tap repeats the
                // same 4001/4007 — so it gets its own terminal code instead (HR-SESS-001).
                //
                // A second one is retryable but not for the reason the generic copy implies: another
                // client owns the session (4090). The tap stays — the conflict ends by itself — but
                // the bubble has to name the cause, or the user just taps into the same refusal.
                if (submitStarted) {
                    // The transport confirms the request was written, not whether Hermes accepted
                    // it. Keep the unknown bubble separate from history; never replay it.
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "session", "send($expectedStoredId) outcome unknown; reconciling delivery",
                    )
                    expectedKey?.let { runtimeStore.updateUserDelivery(it, messageId, com.hermes.client.domain.DeliveryState.UNCONFIRMED) }
                        ?: mutateState { it.withDelivery(messageId, com.hermes.client.domain.DeliveryState.UNCONFIRMED) }
                    expectedKey?.let(runtimeStore::requestReuseReconcile)
                    return@sendTurn
                }
                val rpcCode = (e as? GatewayRpcException)?.code
                val gone = e is SessionGoneException
                val ownedElsewhere = rpcCode == SESSION_OWNED_ELSEWHERE_CODE
                if (ownedElsewhere) _sessionAccessState.value = SessionAccessState.OWNED_ELSEWHERE
                // A third failure that is not a failed send: the prompt never left the phone
                // because the socket never finished its handshake. Calling that 「消息发送失败」
                // points the user at their message; the thing to fix is the connection (HG-42).
                val handshakeStalled = e is com.hermes.client.data.network.GatewayReadinessTimeoutException
                // A fourth: the attachment could not be rasterised because the Mac's Hermes cannot
                // reach `pdftoppm` (5028). Retryable only in the sense that someone has to go fix
                // the Mac first — from the phone every tap repeats the same refusal, which is the
                // offer HG-29 ruled out. So it is terminal here, with copy that names the cause.
                val pdfDependencyMissing = rpcCode == PDF_RENDER_DEPENDENCY_MISSING_CODE
                // A fifth: the Mac answered, but its answer did not fit through the relay. What is
                // oversized is the conversation — Hermes re-inlines every attachment as base64 on
                // each read — so it is the same bytes on every attempt and grows from here. The tap
                // is withheld for the same reason as 5028, and the copy names the conversation.
                val responseTooLarge = rpcCode == RELAY_RESPONSE_TOO_LARGE_CODE
                val serverUploadLimit = (e as? UploadHttpFailure)?.response?.code == 413
                val uploadBusy = (e as? UploadHttpFailure)?.response?.let {
                    it.code == 503 && it.message?.contains("HR-FILE-009") == true
                } == true
                val error = com.hermes.client.data.error.AppError(
                    when {
                        e is UnverifiedModel -> com.hermes.client.data.error.AppErrorCode.FIRST_MODEL_UNVERIFIED
                        serverUploadLimit -> com.hermes.client.data.error.AppErrorCode.UPLOAD_SERVER_LIMIT
                        uploadBusy -> com.hermes.client.data.error.AppErrorCode.UPLOAD_BUSY
                        gone -> com.hermes.client.data.error.AppErrorCode.SESSION_NOT_FOUND
                        ownedElsewhere -> com.hermes.client.data.error.AppErrorCode.SESSION_OWNED_ELSEWHERE
                        handshakeStalled -> com.hermes.client.data.error.AppErrorCode.HANDSHAKE_TIMEOUT
                        pdfDependencyMissing ->
                            com.hermes.client.data.error.AppErrorCode.PDF_RENDER_DEPENDENCY_MISSING
                        responseTooLarge -> com.hermes.client.data.error.AppErrorCode.SESSION_TOO_LARGE
                        else -> com.hermes.client.data.error.AppErrorCode.MESSAGE_SEND_FAILED
                    },
                    // Decided per code, not by one predicate: every new terminal failure that gets
                    // folded in here has to say so itself, or it inherits a tap it cannot honour.
                    retryable = !gone && !pdfDependencyMissing && !responseTooLarge && !serverUploadLimit,
                    // Keep the numeric code in the copyable diagnostic, not only in DebugLog below:
                    // upstream's prose is the part that can change under us, the number is the part
                    // we classify on, and the user pasting a diagnostic should be handing us both.
                    technicalCause = rpcCode?.let { "$it ${e.message}" } ?: e.message,
                    stage = "prompt_submit",
                )
                // Carry the numeric code into the log. Without it a diagnostic export shows only
                // upstream's prose, and the code that would have classified the failure is lost.
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "session",
                    "send($expectedStoredId) failed: ${rpcCode?.let { "$it " } ?: ""}${e.message}",
                )
                // The next screen waits for activeSend, not this detached writer's private job.
                rememberUnsent(messageId, FailedSend(text, atts, error, firstSettings), expectedToken)?.join()
                updateSentImages(messageId) { images ->
                    images.map { image ->
                        if (image.state == com.hermes.client.domain.ImageTransferState.UPLOADING) {
                            image.copy(state = com.hermes.client.domain.ImageTransferState.FAILED)
                        } else image
                    }
                }
                updateSentFiles(messageId) { files ->
                    files.map { file ->
                        if (file.state == com.hermes.client.domain.FileTransferState.UPLOADING ||
                            file.state == com.hermes.client.domain.FileTransferState.READY) {
                            file.copy(state = com.hermes.client.domain.FileTransferState.FAILED)
                        } else file
                    }
                }
                updateDelivery(
                    messageId,
                    if (gone) com.hermes.client.domain.DeliveryState.UNDELIVERABLE
                    else com.hermes.client.domain.DeliveryState.FAILED,
                )
                runtimeKey?.let(runtimeStore::finishLocal) ?: mutateState { it.copy(isGenerating = false) }
            } finally {
                pendingSends.remove(messageId)
                runtimeStore.updateSendListFeedback(messageId) { it.takeIf { feedback -> feedback.accepted } }
                // The bubble has reached its final state (sent, failed or undeliverable), so it is
                // safe to hand the screen the new id and let it re-navigate.
                pendingRecreatedId?.let { recreated ->
                    pendingRecreatedId = null
                    _recreatedSessionId.value = recreated
                }
            }
        }
        sendJob = if (owner != null && expectedKey != null) {
            runtimeStore.launchSend(expectedKey, viewModelScope.coroutineContext.minusKey(kotlinx.coroutines.Job) + owner, sendTurn)
        } else {
            viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED, block = sendTurn)
        }
        pending.job = sendJob
    }

    private suspend fun commandsForSend(text: String): List<Pair<String, String>> {
        val token = text.trimStart().takeWhile { !it.isWhitespace() }
        // A Mac path such as /Users/me/file.md is never a slash command. Do not delay its send
        // behind a catalog request that might itself be waiting for the interrupted run.
        if (!token.startsWith('/') || '/' in token.drop(1)) return emptyList()
        _commands.value.takeIf { it.isNotEmpty() }?.let { return it }
        return try {
            withTimeoutOrNull(3_000L) { chat.commandsCatalog() }?.also { _commands.value = it }
                ?: emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun submitTurnWithRecovery(
        initialHandle: String,
        verifyHandle: (String) -> Unit,
        storedId: String,
        profile: String?,
        text: String,
        isSlash: Boolean,
        queueOnly: Boolean = false,
        attachments: List<PendingAttachment>,
        messageId: String,
        onSubmitStarted: suspend () -> Unit,
        onSubmitRejected: () -> Unit,
        onRemoteAttachmentStarted: () -> Unit,
        onAcknowledged: suspend () -> Unit,
    ) {
        fun recordRefusal(error: GatewayRpcException) {
            if ((error.code != 0 && error.code != RELAY_RESPONSE_TOO_LARGE_CODE) ||
                error is com.hermes.client.data.network.GatewayRequestNotSentException ||
                error is com.hermes.client.data.network.GatewayReadinessTimeoutException) onSubmitRejected()
        }
        suspend fun submitAttempt(handle: String, action: suspend () -> Unit) {
            verifyHandle(handle)
            onSubmitStarted()
            try {
                verifyHandle(handle)
            } catch (error: UnverifiedModel) {
                onSubmitRejected()
                throw error
            }
            try { action() } catch (error: GatewayRpcException) {
                recordRefusal(error)
                throw error
            }
        }
        suspend fun submitOn(handle: String) {
            verifyHandle(handle)
            com.hermes.client.data.diagnostics.DebugLog.log(
                "session",
                "submit stored=$storedId handle=$handle chars=${text.length} attachments=${attachments.size}",
            )
            val fileRefs = mutableListOf<String>()
            val retainAcknowledgedFiles = mutableListOf<suspend () -> Unit>()
            attachments.forEach { attachment ->
                val uploaded = try {
                    attachment.stagedFile?.let { fileRepository.uploadStagedFile(it, attachment.name, attachment.mimeType) }
                        ?: fileRepository.upload(attachment.bytes, attachment.name, attachment.mimeType)
                } catch (error: HermesApiException) {
                    throw UploadHttpFailure(error)
                }
                currentCoroutineContext().ensureActive()
                onRemoteAttachmentStarted()
                when (attachment.kind) {
                    AttachmentKind.IMAGE -> {
                        val attached = chat.attachImagePath(handle, uploaded.path)
                        updateSentImage(messageId, attachment.id) { image ->
                            image.mergedWithUpstream(attached.path, attached.width, attached.height)
                        }
                    }
                    // A PDF goes to Hermes as a file, not as pictures of its pages.
                    //
                    // `pdf.attach` rasterises every page unconditionally, and Hermes stores the
                    // result as `@image:` references but re-inlines them as base64 on every read.
                    // Measured on a 37-page report: 7.5 s to rasterise, 9.44 MiB of PNG, 12.59 MiB
                    // once inlined — one document, already past the relay's 12 MiB frame ceiling,
                    // and it is re-sent in full on every `session.resume` thereafter. That is what
                    // made one conversation kill the tunnel 197 times in 24 minutes (HG-65).
                    //
                    // `file.attach` hands over a 125-character `@file:` reference instead — about
                    // 1,092× smaller — and Hermes tells the model the file is on disk and to use
                    // its tools on it. Measured on the same document, the model called `read_file`,
                    // hit `NeedsOcrError` on the one page with no text layer, fell back to the
                    // terminal, and answered correctly. It costs a few extra tool round-trips and
                    // loses page geometry (stamps, handwriting, complex table layout); it buys a
                    // conversation that does not become undeliverable.
                    AttachmentKind.PDF, AttachmentKind.FILE -> {
                        val attached = chat.attachFilePath(handle, uploaded.path, attachment.name)
                        fileRefs += attached.refText
                        // The phone already holds this file — it uploaded it. Keep the staged copy
                        // in the download cache and point the message at it, so opening it never
                        // depends on the file still existing on the Mac (HG-249).
                        retainAcknowledgedFiles += {
                            val localPath = fileRepository.adoptSent(
                                attachment.stagedFile, attached.path ?: uploaded.path, attachment.name, currentDeviceId,
                            )
                            val sent = fileRepository.rememberSent(
                                com.hermes.client.domain.ChatFile(attachment.id, attachment.name, attachment.mimeType,
                                    attachment.sizeBytes, remotePath = attached.path ?: uploaded.path, localPath = localPath),
                                attached.refText, storedId, profile, currentDeviceId,
                            )
                            updateSentFile(messageId, attachment.id) { sent }
                        }
                    }
                }
            }
            if (isSlash) {
                submitAttempt(handle) {
                    val output = chat.slashExec(handle, text.trim())
                    output?.takeIf { it.isNotBlank() }?.let(::appendSystem)
                }
                runtimeKey?.let(runtimeStore::finishLocal)
            } else {
                val submittedText = buildString {
                    append(text.trimEnd())
                    fileRefs.forEach { ref ->
                        if (isNotEmpty()) append('\n')
                        append(ref)
                    }
                }
                submitAttempt(handle) { chat.submit(handle, submittedText, queueOnly = queueOnly) }
            }
            onAcknowledged()
            // A refusal or lost acknowledgement must leave the journal's original files intact.
            retainAcknowledgedFiles.forEach { retain -> runCatching { retain() } }
        }

        try {
            if (sessionReclaimed) {
                com.hermes.client.data.diagnostics.DebugLog.log(
                    "session", "send($storedId) skipping submit: upstream reclaimed this session",
                )
                submitOn(resumeForSendWithDeadline(storedId, profile))
                return
            }
            submitOn(initialHandle)
        } catch (error: GatewayRpcException) {
            recordRefusal(error)
            if (error.code == SESSION_NOT_FOUND_CODE) {
                submitOn(resumeForSendWithDeadline(storedId, profile))
                return
            }
            if (error.code != STALE_SESSION_CODE) throw error
            com.hermes.client.data.diagnostics.DebugLog.log(
                "session", "submit rejected as stale; resuming $storedId and retrying once",
            )
            val recovered = resumeForSendWithDeadline(storedId, profile)
            submitOn(recovered)
        }
    }

    private suspend fun resumeForSendWithDeadline(storedId: String, profile: String?): String = try {
        withTimeout(LIVE_HANDLE_TIMEOUT_MS) { resumeForSend(storedId, profile) }
    } catch (timeout: TimeoutCancellationException) {
        throw IllegalStateException("live handle recovery timed out", timeout)
    }

    private suspend fun resumeForSend(storedId: String, profile: String?): String = try {
        recoverLiveHandle(storedId, profile, runtimeKey ?: error("no runtime bound"))
    } catch (gone: GatewayRpcException) {
        if (gone.code != SESSION_NOT_FOUND_CODE) throw gone
        if (!sessionKnownEmpty || currentCoroutineContext()[com.hermes.client.data.network.SendTransportOwner] != null) {
            throw SessionGoneException(gone.message ?: "session not found")
        }
        recreateConversation(storedId, profile)
    }

    /**
     * Replace a conversation upstream reclaimed with a fresh one and carry the pending turn across.
     * The runtime moves to the new key so the bubble the user is looking at — the message they just
     * typed — survives the swap, and [recreatedSessionId] tells the screen to re-navigate to the
     * canonical id so back-navigation and deep links do not resurrect the dead one.
     */
    private suspend fun recreateConversation(oldStoredId: String, profile: String?): String {
        val oldKey = runtimeKey ?: throw SessionGoneException("no runtime bound for $oldStoredId")
        val created = chat.createSession(profile, _workspace.value?.cwd)
        val newKey = runtimeStore.rekey(oldKey, created.id)
        storedSessionId = created.id
        runtimeKey = newKey
        sessionReclaimed = false
        sessionKnownEmpty = true
        collectRuntime(newKey)
        val handle = chat.resume(created.id, profile)?.takeIf { it.isNotBlank() }
            ?: throw SessionGoneException("resume of recreated ${created.id} returned no live handle")
        sessionId = handle
        runtimeStore.bindLiveHandle(newKey, handle)
        liveHandleGate = CompletableDeferred<String>().also { it.complete(handle) }
        com.hermes.client.data.diagnostics.DebugLog.log(
            "session", "recreated $oldStoredId as ${created.id} → handle=$handle",
        )
        // Parked, not published: publishing navigates, navigating tears this ViewModel down, and
        // that would cancel the very send we are in the middle of recovering. [dispatch] releases
        // it once the turn has landed one way or the other.
        pendingRecreatedId = created.id
        return handle
    }

    /**
     * Mirror one runtime into the screen state. Split out of [open] because a conversation upstream
     * reclaimed is re-created under a NEW key, and the collector has to follow it there.
     */
    private fun collectRuntime(key: SessionRuntimeKey) {
        collectJob?.cancel()
        collectJob = viewModelScope.launch {
            runtimeStore.runtimes
                .map { it[key] }
                .filterNotNull()
                .collect { runtime ->
                    _state.value = runtime.chat
                    runtime.liveHandle?.takeIf { it.isNotBlank() }?.let {
                        if (sessionId != it || displayedRuntime?.generation != chat.connectionGeneration) {
                            sessionId = it
                            applyLiveModel(key)
                        }
                    }
                }
        }
    }

    private suspend fun recoverLiveHandle(
        storedId: String,
        profile: String?,
        key: SessionRuntimeKey,
    ): String = resumeMutex.withLock {
        check(runtimeKey == key && this.storedSessionId == storedId) { "conversation changed during resume" }
        val generation = chat.connectionGeneration
        val handle = chat.resume(storedId, profile)
            ?.takeIf { it.isNotBlank() }
            ?: throw GatewayRpcException(STALE_SESSION_CODE, "session resume returned no live handle")
        check(runtimeKey == key && this.storedSessionId == storedId) { "conversation changed during resume" }
        modelHandleBinding = if (chat.connectionGeneration == generation) handle to generation else null
        sessionId = handle
        sessionReclaimed = false
        runtimeStore.bindLiveHandle(key, handle)
        applyLiveModel(key)
        // Optional lease inspection must not hold the live-handle gate or resume mutex hostage.
        viewModelScope.launch { refreshSessionAccess(storedId, profile, handle) }
        com.hermes.client.data.diagnostics.DebugLog.log(
            "session", "resume($storedId) → handle=$handle",
        )
        handle
    }

    private suspend fun refreshSessionAccess(
        storedId: String,
        profile: String?,
        liveHandle: String?,
    ) {
        try {
            val access = chat.sessionAccess(storedId, profile, liveHandle)
            if (this.storedSessionId != storedId) return
            _sessionAccessState.value = access.state
            // UNKNOWN is the fail-open compatibility answer, not evidence that an active run
            // stopped. Applying it to the runtime would let an old/partial Hermes erase a live
            // streaming state during a manual refresh.
            if (access.state != SessionAccessState.UNKNOWN) {
                runtimeKey?.takeIf { it.sessionId == storedId }?.let { key ->
                    runtimeStore.applyAuthoritativeAccess(key, access, cause = "chat:session.access")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Older managed Hermes versions do not expose this method. UNKNOWN deliberately
            // leaves the composer writable; prompt.submit 4090 remains the safety boundary.
            com.hermes.client.data.diagnostics.DebugLog.log(
                "session", "access($storedId) unavailable: ${error.message}",
            )
        }
    }

    private fun updateSentImage(
        messageId: String,
        imageId: String,
        transform: (com.hermes.client.domain.ChatImage) -> com.hermes.client.domain.ChatImage,
    ) = updateSentImages(messageId) { images ->
        images.map { if (it.id == imageId) transform(it) else it }
    }

    private fun updateSentImages(
        messageId: String,
        transform: (List<com.hermes.client.domain.ChatImage>) -> List<com.hermes.client.domain.ChatImage>,
    ) {
        runtimeKey?.let { runtimeStore.updateUserImages(it, messageId, transform) }
            ?: mutateState { current ->
                current.copy(messages = current.messages.map { message ->
                    if (message.id == messageId) message.copy(images = transform(message.images)) else message
                })
            }
    }

    private fun updateSentFile(
        messageId: String,
        fileId: String,
        transform: (com.hermes.client.domain.ChatFile) -> com.hermes.client.domain.ChatFile,
    ) = updateSentFiles(messageId) { files ->
        files.map { if (it.id == fileId) transform(it) else it }
    }

    private fun updateSentFiles(
        messageId: String,
        transform: (List<com.hermes.client.domain.ChatFile>) -> List<com.hermes.client.domain.ChatFile>,
    ) {
        runtimeKey?.let { runtimeStore.updateUserFiles(it, messageId, transform) }
            ?: mutateState { current ->
                current.copy(messages = current.messages.map { message ->
                    if (message.id == messageId) message.copy(files = transform(message.files)) else message
                })
            }
    }

    /** Re-ask: re-submit the last user prompt (appends a new answer; the gateway can't replace). */
    fun regenerate() {
        if (_state.value.isGenerating) return
        val prompt = lastUserMessageText(_state.value.messages) ?: return
        send(prompt)
    }

    /**
     * Stop the run.
     *
     * A refusal used to be swallowed whole: `runCatching { … }.onSuccess { … }` with no other
     * branch, so a stop that upstream rejected left the button, the spinner and the phase exactly
     * where they were. In HG-64 the person tapped it eighteen times in six seconds; every answer
     * that arrived was `session.interrupt ← error 4001: session not found`, and the screen kept
     * saying 正在运行中 with nothing anywhere admitting the taps had been refused.
     *
     * 4001 means upstream has no such live run. Whatever is on screen, this conversation is not
     * running there, so the phase settles locally and the transcript says the stop was not confirmed
     * (HR-SYNC-002) rather than claiming a clean interruption we did not observe.
     */
    fun stop() {
        val key = runtimeKey
        val handle = sessionId
        val queue = chatQueue
        if (forceQueueJob?.isActive == true || queue?.value?.stopping == true) return
        queue?.update { it.copy(paused = it.messages.isNotEmpty(), forceId = null, stopping = true) }
        forceQueueJob = viewModelScope.launch {
            try {
                requestStop(key, handle)
            } finally {
                queue?.update { it.copy(stopping = false) }
            }
        }
    }

    private suspend fun requestStop(key: SessionRuntimeKey?, handle: String, expectedRun: Long? = null): Boolean =
        runCatching { chat.interrupt(handle) }.fold(
            onSuccess = {
                val sameRun = expectedRun == null || key?.let { runtimeStore.runtimes.value[it]?.runStartedAt } == expectedRun
                if (runtimeKey == key && sessionId == handle && sameRun) key?.let(runtimeStore::markInterrupted)
                true
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                if (runtimeKey != key || sessionId != handle) return@fold false
                val upstreamHasNoSuchRun = (error as? GatewayRpcException)?.code == STALE_SESSION_CODE
                if (upstreamHasNoSuchRun) {
                    key?.let(runtimeStore::markInterrupted)
                    appendSystem(localizedText(
                        "这个任务在 Mac 上已经不在运行了，界面状态已同步（HR-SYNC-002）。",
                        "This task is no longer running on the Mac; the screen has caught up (HR-SYNC-002).",
                    ).resolve(appLanguage))
                } else {
                    appendQueueNotice(localized(
                        appLanguage,
                        "停止没有送达，请检查连接后重试（HR-CONN-004）。",
                        "The stop didn't go through. Check the connection and retry (HR-CONN-004).",
                    ))
                }
                upstreamHasNoSuchRun
            },
        )

    private fun appendSystem(text: String) {
        mutateState { current ->
            current.copy(
                messages = current.messages + ChatMessage(
                    id = "s-${current.messages.size}", role = Role.SYSTEM, text = text,
                ),
            )
        }
    }

    /** User tapped "Retry" on the offline banner — force an immediate reconnect. */
    fun reconnect() { runCatching { chat.reconnect() } }

    /** Fetch "@" completions for [word] (empty word clears them). */
    fun completePath(word: String) = viewModelScope.launch {
        if (!word.startsWith("@")) { _pathItems.value = emptyList(); return@launch }
        runCatching { chat.completePath(sessionId, word) }
            .onSuccess { _pathItems.value = it }
            .onFailure { _pathItems.value = emptyList() }
    }

    fun clearPathItems() { _pathItems.value = emptyList() }

    fun respondApproval(choice: ApprovalChoice) {
        val request = _state.value.pendingApproval
        mutateState { it.withApprovalAnswered() }
        viewModelScope.launch {
            val respondedAt = System.currentTimeMillis()
            runCatching { chat.respondApproval(sessionId, choice, request?.serverRequestId) }
                .onSuccess { status ->
                    val key = runtimeKey ?: return@onSuccess
                    // A server-request approval is answered through request.answer, which says for
                    // itself whether anything was still waiting (HR-APPROVAL-003).
                    if (status == "expired") {
                        appendSystem(approvalNoLongerOpenNotice(appLanguage))
                        runtimeStore.probe(key, force = true)
                        return@onSuccess
                    }
                    // approval.respond answers nothing, so "did it land" has to be inferred from
                    // whether the run was still waiting afterwards (HR-APPROVAL-001). An approval
                    // whose command then finished the turn ends with a terminal AFTER the answer,
                    // which is why confirmInputAccepted compares against respondedAt.
                    if (!runtimeStore.confirmInputAccepted(key, respondedAt)) {
                        appendSystem(approvalExpiredNotice(appLanguage))
                    }
                }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    // The sheet is already gone; surface the failure so a lost approve/deny is visible.
                    appendError(localizedText("审批结果发送失败，请检查连接后重试（HR-RPC-001）。", "Couldn't send your approval. Check the connection and retry (HR-RPC-001)."))
                }
        }
    }

    /**
     * Answer the CURRENT clarify question. Batch requests lock one answer at a time (keyed by
     * qid) and advance locally; the request clears when the last question is answered. A failed
     * respond (expired request) also clears the card — the turn has moved on without us.
     */
    fun clarify(answer: String) {
        val request = _state.value.pendingClarify ?: return
        val current = request.currentQuestion
        com.hermes.client.data.diagnostics.DebugLog.log(
            "clarify",
            "respond req=${request.requestId.ifBlank { "<EMPTY>" }} qid=${current?.qid ?: "-"} answerLen=${answer.length}",
        )
        // ROOT CAUSE of "agent didn't receive my answer" (verified live against the
        // production Hermes on 2026-09-01): newer Hermes emits EVERY clarify as a
        // questions[] batch — a single question arrives as a one-element batch. A
        // respond without question_id on a batch request releases the tool's wait,
        // but the batch answer parser can't attribute the raw string to a qid, so
        // the agent reads an EMPTY user_response. Route by "the wire gave us a real
        // qid", never by batch size.
        if (current != null && current.qid.isNotEmpty()) {
            val advanced = request.copy(lockedAnswers = request.lockedAnswers + (current.qid to answer))
            val finished = advanced.currentQuestion == null
            mutateState { it.copy(pendingClarify = if (finished) null else advanced) }
            viewModelScope.launch {
                runCatching {
                    chat.respondClarify(sessionId, request.requestId, answer, current.qid, request.serverRequest)
                }
                    .onSuccess { status ->
                        com.hermes.client.data.diagnostics.DebugLog.log("clarify", "respond status=$status")
                        if (status == "expired") {
                            onClarifyExpired()
                        } else if (finished) {
                            runtimeKey?.let(runtimeStore::continueAfterInput)
                        }
                    }
                    .onFailure { error ->
                        // Transport failure: put the question back so the user can retry —
                        // a swallowed error looked exactly like a successful submit.
                        com.hermes.client.data.diagnostics.DebugLog.log("clarify", "respond FAILED: ${error.message}")
                        mutateState { it.copy(pendingClarify = request) }
                    }
            }
        } else {
            mutateState { it.copy(pendingClarify = null) }
            viewModelScope.launch {
                runCatching { chat.respondClarify(sessionId, request.requestId, answer, serverRequest = request.serverRequest) }
                    .onSuccess { status ->
                        com.hermes.client.data.diagnostics.DebugLog.log("clarify", "respond status=$status")
                        if (status == "expired") onClarifyExpired()
                        else runtimeKey?.let(runtimeStore::continueAfterInput)
                    }
                    .onFailure { error ->
                        com.hermes.client.data.diagnostics.DebugLog.log("clarify", "respond FAILED: ${error.message}")
                        mutateState { it.copy(pendingClarify = request) }
                    }
            }
        }
    }

    /**
     * The server reported the clarify request was already gone ("expired"): the agent was
     * released earlier — by its timeout, an interrupt, or another client — and never sees an
     * answer delivered now. Silence here made a lost answer look identical to a delivered one.
     */
    private fun onClarifyExpired() {
        mutateState { it.copy(pendingClarify = null) }
        appendSystem(clarifyExpiredNotice(appLanguage))
        // The run is no longer waiting on this question; ask what it is doing instead of leaving
        // the phase on "waiting for your answer" with no card.
        runtimeKey?.let { key -> viewModelScope.launch { runtimeStore.probe(key, force = true) } }
    }

    /** Explicit skip of the WHOLE request (empty answer = upstream Skip semantics). */
    fun skipClarify() {
        val request = _state.value.pendingClarify ?: return
        mutateState { it.copy(pendingClarify = null) }
        viewModelScope.launch {
            runCatching { chat.respondClarify(sessionId, request.requestId, "", serverRequest = request.serverRequest) }
                .onSuccess { status ->
                    if (status == "expired") onClarifyExpired()
                    else runtimeKey?.let(runtimeStore::continueAfterInput)
                }
        }
    }

    /** Appends a non-fatal error as a system message and stops the generating spinner. */
    private fun appendError(text: LocalizedText) {
        val failed = _state.value.copy(
            messages = _state.value.messages + ChatMessage(
                id = "e-${_state.value.messages.size}", role = Role.SYSTEM, text = text.resolve(appLanguage), isError = true,
            ),
            isGenerating = false,
        )
        _state.value = failed
        runtimeKey?.let { runtimeStore.markFailed(it, failed) }
    }

    override fun onCleared() {
        runtimeKey?.let { runtimeStore.setVisible(it, false) }
        // Pending files belong to the application-scoped runtime, not this navigation entry.
        // Switching A → B must leave A's unsent attachments available when returning.
        // Failed attachments are referenced by UnsentStore across navigation and cold starts.
    }

    /** Called by the composable lifecycle; opening/refreshing history is not itself a read receipt. */
    fun setScreenVisible(openedSessionId: String, visible: Boolean) {
        if (localDraft || storedSessionId != openedSessionId) return
        runtimeKey?.let { runtimeStore.setVisible(it, visible) }
    }

    fun toggleFavorite(provider: String, model: String): kotlinx.coroutines.Job {
        val preferenceOwner = modelSync?.currentOwnerKey()
        val instanceOwner = instanceModels?.state?.value?.owner
        return viewModelScope.launch { favoritesStore.toggle(provider, model, preferenceOwner, instanceOwner) }
    }

    /** A lost reply cannot establish whether a session switch took effect. */
    private fun modelSwitchError(e: Throwable, stage: String): com.hermes.client.data.error.AppError {
        val unconfirmed = e is com.hermes.client.data.network.GatewayResponseTimeoutException ||
            e is ModelSwitchUnconfirmedException
        return com.hermes.client.data.error.AppError(
            if (unconfirmed) com.hermes.client.data.error.AppErrorCode.MODEL_SWITCH_UNCONFIRMED
            else com.hermes.client.data.error.AppErrorCode.MODEL_SWITCH_FAILED,
            retryable = !unconfirmed, technicalCause = e.message, stage = stage,
        )
    }

    fun onSelectFromSheet(provider: String, model: String, onDone: () -> Unit) =
        switchModel(provider, model, restoreDefault = false, confirmed = false, onDone = onDone)

    fun dismissModelConfirmation() {
        _modelSheet.value = _modelSheet.value.copy(confirmation = null)
    }

    fun confirmModelSelection(onDone: () -> Unit) {
        val selection = _modelSheet.value.confirmation ?: return
        _modelSheet.value = _modelSheet.value.copy(confirmation = null)
        switchModel(selection.provider, selection.model, selection.restoreDefault, confirmed = true, onDone)
    }

    private fun switchModel(
        provider: String, model: String, restoreDefault: Boolean, confirmed: Boolean, onDone: () -> Unit,
    ) {
        if (localDraft) {
            _currentModel.value = model
            _currentProvider.value = provider
            _explicitSessionOverride.value = !restoreDefault
            _reasoningEffort.value = null
            onDone()
            return
        }
        if (_modelSheet.value.pendingKey != null || _modelSheet.value.confirmation != null) return
        val key = com.hermes.client.data.repository.favKey(provider, model)
        val startedAt = System.nanoTime()
        _modelSheet.value = _modelSheet.value.copy(pendingKey = key, error = null, notice = null)
        val target = runtimeKey
        val account = accountSessions
        val route = account?.transportRoutingContext()
        val routeEpoch = account?.transportRouteEpoch?.value
        val modelRevision = modelScopeRevision
        fun stillCurrent() = modelScopeRevision == modelRevision && runtimeKey == target && !localDraft &&
            account?.transportRoutingContext() == route && account?.transportRouteEpoch?.value == routeEpoch
        viewModelScope.launch {
            runCatching {
                check(stillCurrent())
                if (account == null) return@runCatching chat.switchSessionModel(sessionId, provider, model, confirmed)
                check(target != null && route != null && target.deviceId == route.deviceId &&
                    route.accountId == boundSendAccountId)
                runtimeStore.activeSend(target)?.join()
                val generation = chat.connectionGeneration
                val owner = com.hermes.client.data.network.SendTransportOwner(route) {
                    route.takeIf { stillCurrent() && chat.connectionGeneration == generation }
                }
                withContext(owner) {
                    suspend fun resumeTarget(): String = withTimeoutOrNull(LIVE_HANDLE_TIMEOUT_MS) {
                        recoverLiveHandle(target.sessionId, target.profile, target)
                    } ?: error("model switch session recovery timed out")
                    val handle = runtimeStore.runtimes.value[target]?.liveHandle
                        ?.takeIf { modelHandleBinding == (it to generation) } ?: resumeTarget()
                    try {
                        chat.switchSessionModel(handle, provider, model, confirmed)
                    } catch (error: GatewayRpcException) {
                        if (error.code != STALE_SESSION_CODE || !stillCurrent()) throw error
                        chat.switchSessionModel(resumeTarget(), provider, model, confirmed)
                    }
                }
            }
                .onSuccess { result ->
                    if (!stillCurrent()) {
                        if (modelScopeRevision == modelRevision && _modelSheet.value.pendingKey == key) {
                            _modelSheet.value = ModelSheetUi()
                        }
                        return@onSuccess
                    }
                    when (result) {
                        ModelSwitchResult.ConfirmationRequired -> {
                            com.hermes.client.data.diagnostics.DebugLog.log(
                                "model", "switch confirmation required after ${(System.nanoTime() - startedAt) / 1_000_000}ms",
                            )
                            _modelSheet.value = ModelSheetUi(
                                confirmation = ModelConfirmation(provider, model, restoreDefault),
                            )
                        }
                        ModelSwitchResult.Deferred -> {
                            com.hermes.client.data.diagnostics.DebugLog.log(
                                "model", "switch deferred after ${(System.nanoTime() - startedAt) / 1_000_000}ms",
                            )
                            _modelSheet.value = ModelSheetUi(notice = ModelSheetNotice.DEFERRED)
                        }
                        is ModelSwitchResult.Applied -> {
                            displayedRuntime = ModelTarget(chat.connectionGeneration, storedSessionId, sessionId, currentProfile)
                            manualRetryModel = provider to result.model
                            val token = unsentToken
                            var journalError: com.hermes.client.data.error.AppError? = null
                            if (token != null && route != null) {
                                // Withdrawn turns live in the editor, not failedSends. Order this
                                // write with editor snapshots even while disk restoration is pending.
                                writeUnsent {
                                    try {
                                        unsentStore.updateFirstModel(token, route.accountId, provider, result.model)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        journalError = com.hermes.client.data.error.AppError(
                                            com.hermes.client.data.error.AppErrorCode.MESSAGE_JOURNAL_FAILED, retryable = true,
                                        )
                                    }
                                }.join()
                                if (!stillCurrent()) return@onSuccess
                            }
                            _currentModel.value = result.model
                            _currentProvider.value = provider
                            _explicitSessionOverride.value = !restoreDefault
                            _modelSheet.value = ModelSheetUi(
                                error = journalError,
                                notice = if (result.warning != null) ModelSheetNotice.WARNING else null,
                            )
                            applyReasoningPresetFor(provider, result.model)
                            if (result.warning == null && journalError == null) onDone()
                            com.hermes.client.data.diagnostics.DebugLog.log(
                                "model", "switch applied in UI after ${(System.nanoTime() - startedAt) / 1_000_000}ms",
                            )
                            // Dismissal must not wait for DataStore's disk write.
                            runCatching { recentsStore.record(provider, result.model) }
                        }
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (!stillCurrent()) {
                        if (modelScopeRevision == modelRevision && _modelSheet.value.pendingKey == key) {
                            _modelSheet.value = ModelSheetUi()
                        }
                        return@onFailure
                    }
                    com.hermes.client.data.diagnostics.DebugLog.log(
                        "model", "switch failed after ${(System.nanoTime() - startedAt) / 1_000_000}ms",
                    )
                    _modelSheet.value = _modelSheet.value.copy(
                        pendingKey = null,
                        error = modelSwitchError(e, "model_session_switch"),
                    )
                }
        }
    }

    internal fun hasRestoreProvider(provider: String?): Boolean = restoreOwner == null || provider != null

    /** Pin this session to the configured default; the profile default remains untouched. */
    fun restoreDefaultModel(onDone: () -> Unit) {
        val model = _defaultModel.value ?: return
        if (localDraft && draftDefaults != null) {
            _explicitSessionOverride.value = false
            applyDraftChoice(ModelChoice(model, _defaultProvider.value))
            _reasoningEffort.value = null
            onDone()
            return
        }
        restoreOwner?.let { owner ->
            if (draftDefaults?.owner(owner.device) != owner || _defaultProvider.value == null) return
        }
        val provider = _defaultProvider.value ?: com.hermes.client.ui.models.resolveModelProvider(
            catalogStore.state.value.providers, null, model,
        ) ?: return
        switchModel(provider, model, restoreDefault = true, confirmed = false, onDone = onDone)
    }

    // ---- Session reasoning effort (config.get/set {key:"reasoning"} — same RPC as desktop) ----

    private val _reasoningEffort = MutableStateFlow<String?>(null)
    /** Wire value ("medium", "none", …) or null while unknown / provider default. */
    val reasoningEffort: StateFlow<String?> = _reasoningEffort.asStateFlow()
    private val _reasoningPending = MutableStateFlow(false)
    val reasoningPending: StateFlow<Boolean> = _reasoningPending.asStateFlow()

    /** Per-model remembered efforts (account or Legacy), for the sheet's row suffixes. */
    val reasoningPresetMap: StateFlow<Map<String, String>> =
        reasoningPresets.presets.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** True while any catalog fetch for the active profile is in flight (refresh-button spinner). */
    val catalogRefreshing: StateFlow<Boolean> =
        catalogStore.state.map { it.refreshing }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)

    /** Re-read this session's effective reasoning effort (sheet open / after session changes). */
    fun refreshReasoning() {
        if (localDraft) return
        val id = sessionId
        if (id.isBlank()) return
        viewModelScope.launch {
            runCatching { chat.reasoningGet(id) }
                .onSuccess { _reasoningEffort.value = it?.ifBlank { null } }
            // Failure is silent: the sheet just shows "默认" until a read succeeds.
        }
    }

    /**
     * Session-scoped effort change from the sheet, with optimistic update + rollback. On success
     * the choice is remembered as this model's preset (what makes effort FEEL global while every
     * write stays on this session — desktop-client behavior).
     */
    fun setReasoning(level: String) {
        if (localDraft) { _reasoningEffort.value = level; return }
        if (_reasoningPending.value) return
        val provider = _currentProvider.value
        val model = _currentModel.value
        modelSync?.state?.value?.let { s ->
            if (s.useCloud && provider != null && model != null && s.blocked(provider, model, "reasoningPreset")) return
        }
        val preferenceOwner = modelSync?.currentOwnerKey()
        val targetSession = sessionId
        val previous = _reasoningEffort.value
        _reasoningPending.value = true
        _reasoningEffort.value = level
        _modelSheet.value = _modelSheet.value.copy(error = null)
        viewModelScope.launch {
            runCatching { chat.reasoningSet(targetSession, level) }
                .onSuccess {
                    if (!provider.isNullOrBlank() && !model.isNullOrBlank()) {
                        runCatching { reasoningPresets.set(provider, model, level, preferenceOwner) }
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _reasoningEffort.value = previous
                    _modelSheet.value = _modelSheet.value.copy(
                        error = com.hermes.client.data.error.AppError(
                            com.hermes.client.data.error.AppErrorCode.MODEL_REASONING_FAILED,
                            retryable = true, technicalCause = e.message, stage = "reasoning_set",
                        ),
                    )
                }
            _reasoningPending.value = false
        }
    }

    /**
     * After a successful model switch, re-apply that model's remembered effort to the session
     * (mirrors the desktop client's applyModelPreset); without a memory, re-read the effective
     * value so the sheet and chip stay truthful.
     */
    private fun applyReasoningPresetFor(provider: String, model: String) {
        val targetSession = sessionId
        val preferenceOwner = modelSync?.currentOwnerKey()
        viewModelScope.launch {
            val preset = runCatching { reasoningPresets.presets.first() }.getOrNull()
                ?.get(com.hermes.client.data.repository.favKey(provider, model))
            if (sessionId != targetSession || modelSync?.currentOwnerKey() != preferenceOwner) return@launch
            if (preset != null && preset != _reasoningEffort.value) {
                runCatching { chat.reasoningSet(targetSession, preset) }
                    .onSuccess { if (sessionId == targetSession && modelSync?.currentOwnerKey() == preferenceOwner) _reasoningEffort.value = preset }
                // Failure is silent — the model switch itself succeeded.
            } else if (preset == null) {
                refreshReasoning()
            }
        }
    }

    fun selectProfile(name: String) {
        viewModelScope.launch { runCatching { profileRepo.setActive(name) } }
    }
}

/** A leading slash is only a command when its first token names a catalogued command. */
internal fun isKnownSlashCommand(text: String, commands: List<Pair<String, String>>): Boolean {
    val token = text.trimStart().takeWhile { !it.isWhitespace() }
    if (!token.startsWith('/') || '/' in token.drop(1)) return false
    return commands.any { (name, _) ->
        val catalogName = if (name.startsWith('/')) name else "/$name"
        token == catalogName
    }
}

internal fun displaySessionTitle(raw: String?, fallback: String = "新会话"): String {
    val title = raw?.trim().orEmpty()
    return title.takeIf {
        it.isNotEmpty() && !it.equals("Untitled", ignoreCase = true) &&
            !it.equals("New chat", ignoreCase = true)
    } ?: fallback
}

/** State of the older-page load at the top of the transcript (HG-104). */
data class OlderHistoryUiState(
    val loading: Boolean = false,
    val error: com.hermes.client.data.error.AppError? = null,
)
