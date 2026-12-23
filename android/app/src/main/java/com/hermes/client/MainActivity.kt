package com.hermes.client

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountTransportMode
import com.hermes.client.ui.chat.ChatLaunch
import com.hermes.client.ui.nav.chatRoute
import com.hermes.client.data.diagnostics.CrashReporter
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SettingsStore
import com.hermes.client.data.repository.ThemeMode
import com.hermes.client.ui.diagnostics.CrashReportScreen
import com.hermes.client.ui.nav.HermesNav
import com.hermes.client.ui.nav.deepLinkRouteFor
import com.hermes.client.ui.nav.isNewChatLink
import com.hermes.client.ui.theme.HermesTheme
import com.hermes.client.ui.theme.Motion
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.AppLanguageProvider
import com.hermes.client.ui.localization.LanguagePreference
import com.hermes.client.ui.localization.resolve
import com.hermes.client.ui.localization.localized
import com.hermes.client.ui.localization.localizedMessage
import com.hermes.client.ui.startup.StartupScreen
import com.hermes.client.ui.startup.StartupReason
import com.hermes.client.ui.startup.StartupUiState
import com.hermes.client.ui.startup.StartupViewModel
import com.hermes.client.ui.startup.ForegroundRecoveryCoordinator
import dagger.hilt.android.AndroidEntryPoint
import androidx.lifecycle.lifecycleScope
import javax.inject.Inject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var accountSessions: AccountSessionManager
    @Inject lateinit var settingsStore: SettingsStore
    @Inject lateinit var profileManager: ProfileManager
    @Inject lateinit var profileIdentityStore: com.hermes.client.data.repository.ProfileIdentityStore
    @Inject lateinit var chat: com.hermes.client.data.repository.ChatRepository
    @Inject lateinit var pendingShare: com.hermes.client.share.PendingShareStore
    @Inject lateinit var languages: AppLanguageProvider
    @Inject lateinit var foregroundRecovery: ForegroundRecoveryCoordinator
    @Inject lateinit var feedbackReporter: com.hermes.client.data.feedback.FeedbackReporter
    @Inject lateinit var chatMedia: com.hermes.client.data.repository.ChatMediaRepository
    private val startupViewModel: StartupViewModel by viewModels()
    private val processColdStart = PROCESS_UI_LAUNCH_CLAIMED.compareAndSet(false, true)

    /**
     * Route requested by a tapped notification (see `HermesNotifier.openIntent`'s
     * `extra_route`). Read on create and on every `onNewIntent` so a tap while the app is
     * already running still navigates; consumed by `HermesNav`'s `deepLinkRoute` param.
     */
    private var pendingRoute = mutableStateOf<String?>(null)
    private val newChatInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15+ already enforces edge-to-edge for targetSdk 35+; declaring it
        // makes pre-15 devices behave identically (screens already handle insets).
        enableEdgeToEdge()
        startupViewModel.onActivityCreated(processColdStart)
        val dlData = intent?.data
        if (dlData != null && isNewChatLink(dlData.toString())) {
            openNewChat()
            intent?.data = null
        } else {
            pendingRoute.value = intent?.getStringExtra("extra_route")
                ?: dlData?.let { deepLinkRouteFor(it.toString()) }
            intent?.removeExtra("extra_route")
            intent?.data = null
        }
        handleShare(intent)
        val initiallyHasConfig = hasConnectionConfiguration()
        val crashReport = CrashReporter.read(this)
        setContent {
            val mode by settingsStore.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val language by settingsStore.appLanguage.collectAsState(
                initial = LanguagePreference.SYSTEM.resolve(),
            )
            val dark = when (mode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // System-bar icons must follow the APP's theme, not the OS DayNight default:
            // with the OS in dark mode but the app in light mode, the default leaves
            // white icons over our white edge-to-edge background — an invisible clock
            // and signal cluster (reported 2026-09-01).
            val view = androidx.compose.ui.platform.LocalView.current
            if (!view.isInEditMode) {
                androidx.compose.runtime.LaunchedEffect(dark) {
                    val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
            }
            val allIdentities by profileIdentityStore.identities.collectAsState(initial = emptyMap())
            val startupState by startupViewModel.state.collectAsState()
            val repairCompletion by startupViewModel.repairCompletion.collectAsState()
            val accountSession by accountSessions.session.collectAsState()
            val prefix = accountSession?.let { session ->
                session.selectedDeviceId?.let { mac -> com.hermes.client.data.repository.ProfileIdentityStore.scopePrefix(session.accountId, mac) }
            }
            val catalog by profileManager.catalog.collectAsState()
            val route = accountSession?.let { account -> account.selectedDeviceId?.let { mac ->
                com.hermes.client.data.auth.AccountRoutingContext(account.accountId, mac)
            } }
            var previousRoute by remember { mutableStateOf(route) }
            androidx.compose.runtime.LaunchedEffect(route) {
                val shouldRefresh = route != null && (!processColdStart || route != previousRoute)
                previousRoute = route
                if (shouldRefresh) profileManager.refresh()
            }
            val roleLabels = remember(route, catalog) {
                if (catalog.route == route) catalog.profiles.associate { role ->
                    (if (role.isDefault) "default" else role.name) to
                        (role.displayName?.trim()?.takeIf(String::isNotEmpty) ?: role.botTitle?.trim()?.takeIf(String::isNotEmpty) ?: role.name)
                } else emptyMap()
            }
            val storedHiddenKeys by profileIdentityStore.hiddenKeys.collectAsState(initial = null)
            val hiddenKeys = storedHiddenKeys ?: return@setContent
            val identities = if (prefix == null) emptyMap() else allIdentities.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (processColdStart) {
                    androidx.compose.runtime.withFrameNanos { }
                    startupViewModel.recordColdFrame("first-ui", coldProcessElapsedMs())
                }
            }
            val hidden = if (prefix == null) emptySet() else hiddenKeys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
            // Provided here rather than per screen: assistant Markdown is rendered by the chat,
            // by the bot transcript and by the share/export paths, and an icon that appears in a
            // table cell in one of them has to appear in all of them.
            val markdownImages = remember {
                object : com.hermes.client.ui.chat.MarkdownImageLoader {
                    override fun cached(url: String) = chatMedia.cachedInlineImage(url)
                    override suspend fun load(url: String) = chatMedia.loadInlineImage(url)
                }
            }
            CompositionLocalProvider(
                LocalAppLanguage provides language,
                com.hermes.client.ui.components.LocalHiddenProfiles provides hidden,
                com.hermes.client.ui.components.LocalDeviceProfileHidden provides { device, name ->
                    val owner = accountSession
                    val mac = device ?: owner?.selectedDeviceId
                    owner != null && mac != null &&
                        (com.hermes.client.data.repository.ProfileIdentityStore.scopePrefix(owner.accountId, mac) + name) in hiddenKeys
                },
                com.hermes.client.ui.components.LocalSetProfileHidden provides { name, value ->
                    if (prefix != null) lifecycleScope.launch { profileIdentityStore.setHidden(prefix + name, value) }
                },
                com.hermes.client.ui.components.LocalProfileIdentities provides identities,
                com.hermes.client.ui.components.LocalRoleLabels provides roleLabels,
                com.hermes.client.ui.components.LocalAvatarDir provides profileIdentityStore.avatarDir,
                com.hermes.client.ui.chat.LocalMarkdownImageLoader provides markdownImages,
            ) {
                HermesTheme(darkTheme = dark) {
                    // TUNING-TEMP: the session-list tuning panel's values, read live so the list
                    // restyles while the panel is open. Its defaults equal what the theme ships,
                    // so an untouched panel changes nothing. Remove with ui/tuning/.
                    val tuningStore = remember { com.hermes.client.ui.tuning.SessionListTuningStore(this@MainActivity) }
                    val tuning by tuningStore.tuning.collectAsState(
                        initial = com.hermes.client.ui.tuning.SessionListTuning(),
                    )
                    CompositionLocalProvider(
                        com.hermes.client.ui.tuning.LocalSessionListTuning provides tuning, // TUNING-TEMP
                    ) {
                        Surface {
                            // If the previous run crashed, show the saved trace first so it can be
                            // shared, then continue into the app once dismissed.
                            val crashScope = androidx.compose.runtime.rememberCoroutineScope()
                            var report by remember { mutableStateOf(crashReport) }
                            val current = report
                            if (current != null) {
                                CrashReportScreen(
                                    report = current,
                                    onShare = { shareCrash(current) },
                                    onDismiss = { CrashReporter.clear(this@MainActivity); report = null },
                                    onReport = if (feedbackReporter.isAvailable) {
                                        {
                                            // The queue survives this process, so the report is
                                            // filed even with no network right now; the user is
                                            // told that and let back into the app immediately
                                            // rather than being held on a crash screen.
                                            crashScope.launch {
                                                val queued = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    // The trace goes up twice on purpose. The
                                                    // description is trimmed to fit the server's
                                                    // limit and survives even if the upload that
                                                    // follows the report is refused; the
                                                    // attachment is the whole file, untrimmed.
                                                    val whole = com.hermes.client.data.feedback.FeedbackAttachments.snapshot(
                                                        java.io.File(filesDir, com.hermes.client.data.feedback.FeedbackAttachments.DIRECTORY),
                                                        "crash",
                                                        current,
                                                    )
                                                    feedbackReporter.enqueue(
                                                        feedbackReporter.prepare(
                                                            com.hermes.client.data.feedback.FeedbackPrefill(
                                                                title = localized(languages.current, "崩溃", "Crash"),
                                                                description = com.hermes.client.data.feedback.trimCrashReport(current),
                                                                context = mapOf("entry" to "crash_screen"),
                                                                attachments = listOfNotNull(whole),
                                                            ),
                                                        ),
                                                    )
                                                }
                                                android.widget.Toast.makeText(
                                                    this@MainActivity,
                                                    if (queued) {
                                                        localized(languages.current, "已加入上报队列，联网后自动提交。", "Queued. It will be sent once there's a network.")
                                                    } else {
                                                        localized(languages.current, "上报失败，可改用分享。", "Couldn't queue the report. Share it instead.")
                                                    },
                                                    android.widget.Toast.LENGTH_LONG,
                                                ).show()
                                                if (queued) {
                                                    CrashReporter.clear(this@MainActivity)
                                                    report = null
                                                }
                                            }
                                            Unit
                                        }
                                    } else {
                                        null
                                    },
                                )
                            } else {
                                androidx.compose.foundation.layout.Box {
                                    var hasConfig by remember { mutableStateOf(initiallyHasConfig) }
                                    androidx.compose.runtime.LaunchedEffect(accountSession) {
                                        hasConfig = hasConnectionConfiguration()
                                        when (accountSessions.transportMode()) {
                                            AccountTransportMode.DEVICE_SELECTION_REQUIRED,
                                            AccountTransportMode.REAUTHENTICATION_REQUIRED,
                                            AccountTransportMode.ACCOUNT_DELETION_COMMITTED,
                                            AccountTransportMode.SIGNED_OUT -> chat.disconnect()
                                            AccountTransportMode.ACCOUNT -> Unit
                                        }
                                    }
                                    val deepLinkRoute by pendingRoute
                                    val coldGateVisible = when (val currentStartup = startupState) {
                                        is StartupUiState.Loading -> currentStartup.reason == StartupReason.COLD_START
                                        is StartupUiState.Failed -> currentStartup.reason == StartupReason.COLD_START
                                        is StartupUiState.RepairRequired -> false
                                        StartupUiState.Hidden -> false
                                    }
                                    // Do not construct the cold-start destination behind the gate.
                                    // The startup coordinator preloads its first snapshot; creating
                                    // SessionsViewModel afterward lets it render the cache immediately.
                                    // Warm recovery keeps the existing navigation tree alive in place.
                                    // The gate fades out over the first screen (StartupScreen's
                                    // exit), and the first screen rises 16dp in underneath it. A
                                    // launch that never showed the gate starts settled: no motion.
                                    val navVisibility = remember { MutableTransitionState(!coldGateVisible) }
                                    navVisibility.targetState = !coldGateVisible
                                    val riseIn = with(LocalDensity.current) { 16.dp.roundToPx() }
                                    AnimatedVisibility(
                                        visibleState = navVisibility,
                                        enter = fadeIn(tween(Motion.DurationMedium)) +
                                            slideInVertically(tween(Motion.DurationMedium, easing = Motion.Standard)) { riseIn },
                                        exit = ExitTransition.None,
                                    ) {
                                        HermesNav(
                                            hasConfig = hasConfig,
                                            deepLinkRoute = deepLinkRoute,
                                            onDeepLinkConsumed = { pendingRoute.value = null },
                                            configurationRepair = (startupState as? StartupUiState.RepairRequired)?.failure,
                                            accountSetupRepairRequired =
                                                (startupState as? StartupUiState.RepairRequired)?.accountSetup == true ||
                                                accountSessions.transportMode() ==
                                                    AccountTransportMode.REAUTHENTICATION_REQUIRED ||
                                                    accountSessions.transportMode() ==
                                                    AccountTransportMode.DEVICE_SELECTION_REQUIRED ||
                                                    accountSessions.transportMode() ==
                                                    AccountTransportMode.ACCOUNT_DELETION_COMMITTED,
                                            // Null unless the SERVER ended the last session, so a
                                            // user who tapped "sign out" is not told why they are
                                            // signed out. Recomposed with the block above whenever
                                            // the session flow emits.
                                            signInReasonCode =
                                                accountSessions.accountReauthenticationReason(),
                                            repairCompletion = repairCompletion,
                                            onConnectionConfigurationSaved = startupViewModel::onConfigurationSaved,
                                            onInitialConfigurationSaved = {
                                                hasConfig = true
                                                startupViewModel.onInitialConfigurationSaved()
                                            },
                                            onAccountSignedOut = {
                                                hasConfig = false
                                                hasConfig
                                            },
                                            onDestinationChanged = startupViewModel::onActiveDestinationChanged,
                                            foregroundRecovery = foregroundRecovery,
                                        )
                                    }
                                    var reportedReady by remember { mutableStateOf(false) }
                                    androidx.compose.runtime.LaunchedEffect(navVisibility.isIdle, startupState) {
                                        if (processColdStart && !reportedReady && navVisibility.isIdle && navVisibility.currentState &&
                                            startupState is StartupUiState.Hidden && hasConfig
                                        ) {
                                            androidx.compose.runtime.withFrameNanos { }
                                            startupViewModel.recordColdFrame("first-usable", coldProcessElapsedMs())
                                            reportedReady = true
                                            reportFullyDrawn()
                                        }
                                    }
                                    StartupScreen(
                                        state = startupState,
                                        onRetry = startupViewModel::retry,
                                        onOpenConnectionSettings = startupViewModel::requestConfigurationRepair,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun coldProcessElapsedMs() =
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()

    override fun onStart() {
        super.onStart()
        startupViewModel.onForeground()
    }

    override fun onStop() {
        startupViewModel.onBackground()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val dlData = intent.data
        if (dlData != null && isNewChatLink(dlData.toString())) {
            openNewChat()
            intent.data = null
        } else {
            pendingRoute.value = intent.getStringExtra("extra_route")
                ?: dlData?.let { deepLinkRouteFor(it.toString()) }
            intent.removeExtra("extra_route")
            intent.data = null
        }
        handleShare(intent)
    }

    /** Share the saved crash trace via the system share sheet. */
    private fun shareCrash(report: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(
                Intent.EXTRA_SUBJECT,
                localized(languages.current, "Hermes GO 崩溃报告", "Hermes GO crash report"),
            )
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(intent, localized(languages.current, "分享崩溃报告", "Share crash report")))
    }

    /** Create a fresh chat and navigate to it (widget "New chat" / hermes://new). No-op if unconfigured. */
    private fun openNewChat() {
        if (!hasConnectionConfiguration()) return
        if (!newChatInFlight.compareAndSet(false, true)) return // a create is already running — ignore repeat taps
        lifecycleScope.launch {
            try {
                runCatching {
                    prepareNewConversationTransport()
                    profileManager.refresh() // load active profile so the session isn't orphaned to default
                    chat.createSession(profileManager.active.value).id
                }.onSuccess { id ->
                    pendingRoute.value = chatRoute(
                        ChatLaunch.new(id, profileManager.active.value, accountSessions.routingContext()?.deviceId),
                    )
                }
                    .onFailure { e ->
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        reportNewChatFailure(e)
                    }
            } finally {
                newChatInFlight.set(false)
            }
        }
    }

    /**
     * Handle an incoming ACTION_SEND share (text or a single attachment): open a new chat with
     * the text pre-filled and/or the attachment staged. Reuses the notification deep-link rail.
     */
    private fun handleShare(intent: Intent?) {
        val text = com.hermes.client.share.sharedText(
            intent?.action, intent?.type,
            intent?.getStringExtra(Intent.EXTRA_SUBJECT), intent?.getStringExtra(Intent.EXTRA_TEXT),
        )
        val isImage = com.hermes.client.share.isImageShare(intent?.action, intent?.type)
        val hasStream = intent?.action == Intent.ACTION_SEND && intent.hasExtra(Intent.EXTRA_STREAM)
        val attachmentUri: android.net.Uri? = if (hasStream) {
            if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
            } else {
                @Suppress("DEPRECATION") intent?.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        } else null

        if (text == null && attachmentUri == null) return

        // For an image share the caption (if any) is EXTRA_TEXT; a text share's caption is `text`.
        val caption = if (isImage) {
            intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
        } else text

        // Consume the extras so a config-change recreation doesn't re-fire the share.
        intent?.removeExtra(Intent.EXTRA_TEXT)
        intent?.removeExtra(Intent.EXTRA_SUBJECT)
        intent?.removeExtra(Intent.EXTRA_STREAM)

        if (!hasConnectionConfiguration()) return

        lifecycleScope.launch {
            var b64: String? = null
            var mime: String? = null
            var attachmentName: String? = null
            var stagedFilePath: String? = null
            if (attachmentUri != null) {
                val result = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        com.hermes.client.ui.chat.prepareAttachment(
                            this@MainActivity,
                            attachmentUri,
                            if (isImage) "shared-image.jpg" else "shared-file",
                        )
                    }
                }
                result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                val read = result.getOrNull()
                if (read == null) {
                    val code = if (result.exceptionOrNull() is com.hermes.client.ui.chat.AttachmentTooLargeException)
                        com.hermes.client.data.error.AppErrorCode.UPLOAD_TOO_LARGE
                    else com.hermes.client.data.error.AppErrorCode.FILE_READ_FAILED
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        com.hermes.client.data.error.AppError(code, retryable = code != com.hermes.client.data.error.AppErrorCode.UPLOAD_TOO_LARGE)
                            .localizedMessage(languages.current),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                    if (caption == null) return@launch  // nothing left to share
                } else {
                    if (read.stagedFile != null) stagedFilePath = read.stagedFile.absolutePath
                    else b64 = android.util.Base64.encodeToString(read.bytes, android.util.Base64.NO_WRAP)
                    mime = read.mimeType
                    attachmentName = read.name
                }
            }
            // connect() first — a cold-start share has no open socket yet, and createSession()
            // would otherwise fail after the ready-gate timeout. connect() is idempotent.
            prepareNewConversationTransport()
            runCatching {
                // Load the active profile before creating: on a cold-start share nothing has called
                // refresh() yet (that normally happens when SessionsViewModel inits), so active would
                // be null and the new session would orphan to the gateway's default profile. refresh()
                // hits the gateway, so keep it inside runCatching — an offline cold-start share must
                // surface the error toast, not crash.
                profileManager.refresh()
                chat.createSession(profileManager.active.value).id
            }
                .onSuccess { id ->
                    pendingShare.put(
                        id,
                        com.hermes.client.share.PendingShare(
                            text = caption,
                            imageBase64 = b64,
                            imageMime = mime,
                            attachmentName = attachmentName,
                            stagedFilePath = stagedFilePath,
                        ),
                    )
                    pendingRoute.value = chatRoute(
                        ChatLaunch.new(id, profileManager.active.value, accountSessions.routingContext()?.deviceId),
                    )
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    stagedFilePath?.let { java.io.File(it).delete() }
                    reportNewChatFailure(e)
                }
        }
    }

    /**
     * Say why a new conversation could not be started, in terms the user can act on.
     *
     * Both call sites used to print `HR-RPC-001` for every throwable. That code says the request
     * failed and nothing about why, and in HG-65 it was actively misleading: nothing was wrong with
     * the request — the connection was being accepted and dropped every five seconds, and every
     * retry landed on the next doomed socket. See [com.hermes.client.data.error.newChatFailure].
     */
    private fun reportNewChatFailure(error: Throwable) {
        val appError = com.hermes.client.data.error.newChatFailure(
            error,
            droppedConnections = chat.consecutiveDroppedConnections,
        )
        com.hermes.client.data.diagnostics.DebugLog.log("error") {
            "new chat failed: " + appError.sanitizedDiagnostic().replace("\n", " ")
        }
        android.widget.Toast.makeText(
            this@MainActivity,
            appError.localizedMessage(languages.current) + "（" + appError.code.value + "）",
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }

    private companion object {
        val PROCESS_UI_LAUNCH_CLAIMED = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private fun hasConnectionConfiguration(): Boolean =
        when (accountSessions.transportMode()) {
            AccountTransportMode.ACCOUNT -> true
            AccountTransportMode.SIGNED_OUT ->
                false
            AccountTransportMode.DEVICE_SELECTION_REQUIRED,
            AccountTransportMode.REAUTHENTICATION_REQUIRED,
            AccountTransportMode.ACCOUNT_DELETION_COMMITTED -> false
        }

    /** New navigation always starts on the selected/default Mac, never a chat's transient route. */
    private fun prepareNewConversationTransport() {
        if (accountSessions.restoreSelectedDeviceRoute()) chat.reconnect() else chat.connect()
    }
}
