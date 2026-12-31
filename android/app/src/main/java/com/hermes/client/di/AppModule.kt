package com.hermes.client.di

import android.content.Context
import com.hermes.client.data.auth.CredentialStore
import com.hermes.client.data.auth.EncryptedCredentialStore
import com.hermes.client.data.auth.AccountSessionStore
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.auth.AccountConnection
import com.hermes.client.data.auth.AccountDeviceRouteMode
import com.hermes.client.data.auth.AccountTransportMode
import com.hermes.client.data.auth.AccountClock
import com.hermes.client.data.auth.ConversationDeviceStore
import com.hermes.client.data.feedback.FeedbackReporter
import com.hermes.client.data.feedback.MissionGoFeedbackReporter
import com.hermes.client.data.network.AccountApi
import com.hermes.client.data.network.HermesGatewayClient
import com.hermes.client.data.network.GatewayWebSocketEndpoint
import com.hermes.client.data.network.GatewayEndpointException
import com.hermes.client.data.network.HermesRestApi
import com.hermes.client.data.network.RelayDns
import com.hermes.client.data.network.RoutedRestRecoverySignal
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ModelRepository
import com.hermes.client.data.repository.ProfileRepository
import com.hermes.client.data.repository.ProjectsRepository
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.data.repository.ToolsRepository
import com.hermes.client.update.UpdateDownloadEngine
import com.hermes.client.update.UpdateRepository
import com.hermes.client.update.UpdateRepositoryContract
import com.hermes.client.update.createUpdateHttpClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.net.URLEncoder
import javax.inject.Singleton
import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class UpdateHttpClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AccountHttpClient

internal fun accountWebSocketEndpoint(account: AccountConnection): GatewayWebSocketEndpoint {
    val path = when (account.deviceRouteMode) {
        AccountDeviceRouteMode.SINGLE_BINDING -> "/api/ws"
        AccountDeviceRouteMode.EXPLICIT_DEVICE ->
            "/v2/devices/${URLEncoder.encode(account.deviceId, Charsets.UTF_8.name()).replace("+", "%20")}/ws"
    }
    return GatewayWebSocketEndpoint(
        url = "${account.baseUrl.trimEnd('/')}$path",
        bearerToken = account.bearer,
        accountDeviceId = account.deviceId,
        accountId = account.accountId,
        accountLogin = account.login,
    )
}

/**
 * WebSocket ping cadence, which OkHttp also uses as the pong deadline: no pong within one interval
 * and the client declares the connection lost.
 *
 * It is bounded on both sides. Too long and the edge proxy hangs up first — nginx closes an idle
 * upstream at `proxy_read_timeout 75s` (deploy/hermes-edge.nginx.conf.template), so the ping has to
 * be comfortably under that. Too short and a sleeping device kills its own healthy socket: the app
 * holds no wake lock, so with the screen off the timer is batched and a pong can easily arrive late.
 * 20s was doing exactly that. Whether 45s is enough tolerance in practice is the open question that
 * needs a real device (docs/SMOKE_TEST.md, background connection, case 11).
 *
 * The cost of the larger value is slower detection of a silently dead socket in the foreground —
 * still well inside the 60s RPC timeout, so a send fails with a connection error either way.
 */
const val GATEWAY_PING_INTERVAL_SECONDS = 45L

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @DefaultDispatcher
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    /**
     * Initializes the MissionGo SDK when this build was configured for it, or hands back the
     * unavailable stand-in. Held as a singleton because the SDK is a process-wide object and its
     * background worker may wake in a process that never showed any UI.
     */
    @Provides
    @Singleton
    fun provideFeedbackReporter(@ApplicationContext context: Context): FeedbackReporter =
        MissionGoFeedbackReporter.createFor(context as android.app.Application)

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // Hermes analytics rows come straight from SQLite aggregates, and SUM() over an empty
        // group returns NULL rather than 0. Without coercion a brand-new profile makes the whole
        // usage response fail to parse. Only non-nullable fields that declare a default are
        // coerced, so genuinely optional fields keep their null meaning.
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder().dns(RelayDns()).build()

    @Provides
    @Singleton
    @UpdateHttpClient
    fun provideUpdateHttpClient(): OkHttpClient = createUpdateHttpClient()

    /** No legacy authenticator/cookies: account requests must never inherit dashboard credentials. */
    @Provides
    @Singleton
    @AccountHttpClient
    fun provideAccountHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .eventListenerFactory(com.hermes.client.data.network.ConnectionTrace)
        .dns(RelayDns())
        .pingInterval(GATEWAY_PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideAccountApi(
        @AccountHttpClient client: OkHttpClient,
        json: Json,
        sessions: dagger.Lazy<AccountSessionManager>,
    ): AccountApi = AccountApi(
        client.newBuilder()
            .addInterceptor(com.hermes.client.data.network.AccountAccessInterceptor({ sessions.get() }, json))
            .build(),
        json,
    )

    @Provides
    @Singleton
    fun provideAccountClock(): AccountClock = AccountClock.SYSTEM

    @Provides
    @Singleton
    fun provideUpdateRepository(
        @ApplicationContext context: Context,
        json: Json,
        @UpdateHttpClient client: OkHttpClient,
        engine: UpdateDownloadEngine,
    ): UpdateRepositoryContract = UpdateRepository(context, json, client, engine)

    @Provides
    @Singleton
    fun provideEncryptedCredentialStore(@ApplicationContext context: Context): EncryptedCredentialStore =
        EncryptedCredentialStore(context)

    @Provides
    @Singleton
    fun provideCredentialStore(store: EncryptedCredentialStore): CredentialStore = store

    @Provides
    @Singleton
    fun provideAccountSessionStore(store: EncryptedCredentialStore): AccountSessionStore = store

    @Provides
    @Singleton
    fun provideConversationDeviceStore(store: EncryptedCredentialStore): ConversationDeviceStore = store

    @Provides
    @Singleton
    fun provideAccountSessionManager(
        @ApplicationContext context: Context,
        store: AccountSessionStore,
        api: AccountApi,
        // Lazy breaks the cycle: the push manager reads account state, and sign-out calls back
        // into it with the bearer that is about to be revoked (HG-94).
        push: dagger.Lazy<com.hermes.client.notifications.push.PushRegistrationManager>,
        modelCache: com.hermes.client.data.sync.ModelPreferenceCacheStore,
    ): AccountSessionManager = AccountSessionManager(
        store,
        api,
        beforeSignOut = { connection -> push.get().unregisterForSignOut(connection) },
        modelCache = modelCache,
        clearVoiceRecordings = { com.hermes.client.data.voice.VoiceRecordingStore(context).clear() },
        profileAvatars = com.hermes.client.data.auth.AccountProfileAvatarCache(java.io.File(context.filesDir, "account-profile-cache")),
    )

    @Provides
    @Singleton
    fun provideAppScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun provideOutputHapticsSettings(
        settings: com.hermes.client.data.repository.SettingsStore,
        scope: CoroutineScope,
    ): com.hermes.client.ui.settings.OutputHapticsSettings =
        com.hermes.client.ui.settings.OutputHapticsSettings(settings.outputHaptics, settings::setOutputHaptics, scope, settings.outputHapticConfig, settings::setOutputHapticConfig)


    @Provides
    @Singleton
    fun provideHermesGatewayClient(
        okHttp: OkHttpClient,
        @AccountHttpClient accountOkHttp: OkHttpClient,
        json: Json,
        scope: CoroutineScope,
        accountSessions: AccountSessionManager,
    ): HermesGatewayClient = HermesGatewayClient(
        okHttp = okHttp,
        accountOkHttp = accountOkHttp,
        json = json,
        scope = scope,
        onAccountHandshakeRejected = accountSessions::handleTransportHandshakeRejection,
        recoverAccountHandshake = { status, endpoint ->
            val login = endpoint.accountLogin
            val bearer = endpoint.bearerToken
            if (login == null || bearer == null) false
            else if (status == 404) {
                accountSessions.handleDeviceRejection(login, endpoint.accountDeviceId)
                false
            } else accountSessions.recoverAccessToken(login, bearer, null) != null
        },
        // Every socket uses the current account bearer and selected Mac; local gates stop reconnect.
        wsEndpointProvider = {
            when (accountSessions.transportMode()) {
                AccountTransportMode.ACCOUNT -> {
                    val account = accountSessions.transportConnection()
                        ?: throw GatewayEndpointException("account connection unavailable", retryable = false)
                    com.hermes.client.data.diagnostics.DebugLog.setTokenToRedact(account.bearer)
                    accountWebSocketEndpoint(account)
                }
                AccountTransportMode.DEVICE_SELECTION_REQUIRED ->
                    throw GatewayEndpointException("account device selection required", retryable = false)
                AccountTransportMode.REAUTHENTICATION_REQUIRED ->
                    throw GatewayEndpointException("account sign-in required", retryable = false)
                AccountTransportMode.ACCOUNT_DELETION_COMMITTED ->
                    throw GatewayEndpointException("account deletion committed", retryable = false)
                AccountTransportMode.SIGNED_OUT ->
                    throw GatewayEndpointException("account sign-in required", retryable = false)
            }
        },
    )

    @Provides
    @Singleton
    fun provideHermesRestApi(
        okHttp: OkHttpClient,
        @AccountHttpClient accountOkHttp: OkHttpClient,
        json: Json,
        accountSessions: AccountSessionManager,
        routedRestRecoverySignal: RoutedRestRecoverySignal,
        scope: CoroutineScope,
    ): HermesRestApi = HermesRestApi(
        okHttp = okHttp,
        accountOkHttp = accountOkHttp,
        json = json,
        accountSessionManager = accountSessions,
        routedRestRecoverySignal = routedRestRecoverySignal,
    ).also { api ->
        // Do not open encrypted storage just to observe logout during application startup.
        accountSessions.transportRouteEpoch.map {
            accountSessions.accountDataEpoch() to accountSessions.routingContext()
        }
            .distinctUntilChanged().drop(1).onEach { api.clearSessionPages() }.launchIn(scope)
    }

    @Provides
    @Singleton
    fun provideRoutedRestRecoverySignal(): RoutedRestRecoverySignal = RoutedRestRecoverySignal()

    private fun encodePathSegment(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    @Provides
    @Singleton
    fun provideConnectivityChecker(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.network.ConnectivityChecker =
        com.hermes.client.data.network.AndroidConnectivityChecker(context)

    @Provides
    @Singleton
    fun provideGatewayHealthMonitor(
        api: HermesRestApi,
        connectivity: com.hermes.client.data.network.ConnectivityChecker,
        client: HermesGatewayClient,
        scope: CoroutineScope,
        routedRestRecoverySignal: RoutedRestRecoverySignal,
        diagnostics: com.hermes.client.data.network.ConnectionDiagnostics,
        accountSessions: AccountSessionManager,
    ): com.hermes.client.data.network.GatewayHealthMonitor =
        com.hermes.client.data.network.GatewayHealthMonitor(
            api = api,
            connectivity = connectivity,
            connectionState = client.connectionState,
            scope = scope,
            routedRestRecoverySignal = routedRestRecoverySignal,
            diagnostics = diagnostics,
            recoverConnection = { trigger ->
                // Every resumed socket re-resolves its bearer/device. Durable repair gates win.
                com.hermes.client.data.network.recoverAccountConnection(accountSessions, client, trigger)
                Unit
            },
        )

    @Provides
    @Singleton
    fun provideChatRepository(client: HermesGatewayClient): ChatRepository =
        ChatRepository(client)

    @Provides
    @Singleton
    fun provideSessionRuntimeStore(
        chat: ChatRepository,
        scope: CoroutineScope,
        profiles: com.hermes.client.data.repository.ProfileManager,
        readStore: com.hermes.client.data.repository.SessionReadStore,
        phaseStore: com.hermes.client.data.repository.SessionPhaseStore,
        lifecycleSource: javax.inject.Provider<com.hermes.client.data.network.RelayLifecycleEventsSource>,
        sessions: SessionRepository,
        media: com.hermes.client.data.repository.ChatMediaRepository,
        accountSessions: AccountSessionManager,
    ): com.hermes.client.data.progress.SessionRuntimeStore =
        com.hermes.client.data.progress.SessionRuntimeStore(
            chat,
            scope,
            profiles,
            readStore,
            phaseStore,
            sessions,
            media,
            accountSessions = accountSessions,
            watchdogEnabled = true,
            sendReadReceipt = { eventId -> lifecycleSource.get().markRead(listOf(eventId)) },
        )

    @Provides
    @Singleton
    fun provideSessionPhaseStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.SessionPhaseStore =
        com.hermes.client.data.repository.SessionPhaseStore(context)

    @Provides
    @Singleton
    fun provideSessionReadStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.SessionReadStore =
        com.hermes.client.data.repository.SessionReadStore(context)

    @Provides
    @Singleton
    fun provideDraftStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.DraftStore =
        com.hermes.client.data.repository.DraftStore(context)

    @Provides
    fun provideDraftSnapshot(
        store: com.hermes.client.data.repository.DraftStore,
    ): com.hermes.client.data.repository.DraftSnapshot = store

    @Provides
    @Singleton
    fun provideUnsentStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.UnsentStore =
        com.hermes.client.data.repository.UnsentStore(context)

    @Provides
    fun provideUnsentSnapshot(
        store: com.hermes.client.data.repository.UnsentStore,
    ): com.hermes.client.data.repository.UnsentSnapshot = store

    @Provides
    @Singleton
    fun provideProjectsRepository(
        client: HermesGatewayClient,
        json: Json,
    ): ProjectsRepository =
        ProjectsRepository(client, json)

    @Provides
    @Singleton
    fun provideProjectCatalog(
        projects: ProjectsRepository,
        sessions: com.hermes.client.data.repository.SessionRepository,
        profileManager: com.hermes.client.data.repository.ProfileManager,
        projectPrefs: com.hermes.client.data.repository.ProjectPrefsStore,
    ): com.hermes.client.data.repository.ProjectCatalog =
        com.hermes.client.data.repository.ProjectCatalog(projects, sessions, profileManager, projectPrefs)

    @Provides
    @Singleton
    fun provideTranscriptStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.TranscriptStore =
        com.hermes.client.data.repository.TranscriptStore(context)

    @Provides
    @Singleton
    fun provideSessionRepository(
        rest: HermesRestApi,
        archiveClient: HermesGatewayClient,
        scope: CoroutineScope,
        accountSessions: AccountSessionManager,
        conversationDevices: ConversationDeviceStore,
        transcripts: com.hermes.client.data.repository.TranscriptStore,
        files: com.hermes.client.data.repository.ChatFileRepository,
    ): SessionRepository =
        SessionRepository(
            rest = rest,
            scope = scope,
            accountSessions = accountSessions,
            conversationDevices = conversationDevices,
            transcripts = transcripts,
            files = files,
            archiveClient = archiveClient,
        )

    @Provides
    @Singleton
    fun provideModelRepository(rest: HermesRestApi): ModelRepository =
        ModelRepository(rest)

    @Provides
    @Singleton
    fun provideProfileRepository(rest: HermesRestApi): ProfileRepository =
        ProfileRepository(rest)

    @Provides
    @Singleton
    fun provideToolsRepository(rest: HermesRestApi): ToolsRepository =
        ToolsRepository(rest)

    @Provides
    @Singleton
    fun providePinStore(@ApplicationContext context: Context): com.hermes.client.data.repository.PinStore =
        com.hermes.client.data.repository.PinStore(context)

    @Provides
    @Singleton
    fun provideBotSendNoticeStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.BotSendNoticeStore =
        com.hermes.client.data.repository.BotSendNoticeStore(context)

    @Provides
    @Singleton
    fun provideViewModeStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.ViewModeStore =
        com.hermes.client.data.repository.ViewModeStore(context)


    @Provides
    @Singleton
    fun provideProjectPrefsStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.ProjectPrefsStore =
        com.hermes.client.data.repository.ProjectPrefsStore(context)

    @Provides
    @Singleton
    fun provideRecentSearchesStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.RecentSearchesStore =
        com.hermes.client.data.repository.RecentSearchesStore(context)

    @Provides
    @Singleton
    fun provideModelPreferenceCache(@ApplicationContext context: Context): com.hermes.client.data.sync.ModelPreferenceCacheStore =
        com.hermes.client.data.sync.SqliteModelPreferenceCacheStore(context)

    @Provides
    @Singleton
    fun provideAccountModelPreferences(sessions: AccountSessionManager, api: AccountApi,
        cache: com.hermes.client.data.sync.ModelPreferenceCacheStore, scope: CoroutineScope): com.hermes.client.data.sync.AccountModelPreferences =
        com.hermes.client.data.sync.AccountModelPreferences(sessions, api, cache, scope)

    @Provides
    @Singleton
    fun provideModelFavoritesStore(
        @ApplicationContext context: Context,
        sync: com.hermes.client.data.sync.AccountModelPreferences,
        instance: com.hermes.client.data.repository.InstanceModelPreferences,
    ): com.hermes.client.data.repository.ModelFavoritesStore =
        com.hermes.client.data.repository.ModelFavoritesStore(context, sync, instance)

    @Provides
    @Singleton
    fun provideModelRecentsStore(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.ModelRecentsStore =
        com.hermes.client.data.repository.ModelRecentsStore(context)

    @Provides
    @Singleton
    fun provideReasoningPresetStore(
        @ApplicationContext context: Context,
        sync: com.hermes.client.data.sync.AccountModelPreferences,
    ): com.hermes.client.data.repository.ReasoningPresetStore =
        com.hermes.client.data.repository.ReasoningPresetStore(context, sync)

    @Provides
    @Singleton
    fun provideNotificationSettings(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.repository.NotificationSettings =
        com.hermes.client.data.repository.NotificationSettings(context)

    @Provides
    @Singleton
    fun provideHermesNotifier(
        @ApplicationContext context: Context,
        languageProvider: com.hermes.client.ui.localization.AppLanguageProvider,
        identities: com.hermes.client.data.repository.ProfileIdentityStore,
        appScope: CoroutineScope,
    ): com.hermes.client.notifications.HermesNotifier =
        com.hermes.client.notifications.HermesNotifier(context, languageProvider).also {
            // Keep the accent snapshot current so a custom avatar colour reaches the shade; a
            // plain collect, never a blocking read on the notification path.
            appScope.launch {
                identities.identities.collect { com.hermes.client.ui.theme.ProfileIdentitySnapshot.identities = it }
            }
        }

    @Provides
    @Singleton
    fun provideLauncherBadge(
        @ApplicationContext context: Context,
        appScope: CoroutineScope,
    ): com.hermes.client.notifications.LauncherBadge =
        // The launcher provider is a binder call; keep it off whichever thread refresh() ran on.
        com.hermes.client.notifications.LauncherBadge(context, appScope, Dispatchers.IO)

    @Provides
    @Singleton
    fun provideAnalyticsRepository(rest: HermesRestApi): com.hermes.client.data.repository.AnalyticsRepository =
        com.hermes.client.data.repository.AnalyticsRepository(rest)

    @Provides
    @Singleton
    fun provideSettingsStore(@ApplicationContext context: Context): com.hermes.client.data.repository.SettingsStore =
        com.hermes.client.data.repository.SettingsStore(context)

    @Provides
    @Singleton
    fun provideConfigRepository(rest: HermesRestApi): com.hermes.client.data.repository.ConfigRepository =
        com.hermes.client.data.repository.ConfigRepository(rest)

    @Provides
    @Singleton
    fun provideProfileIdentityStore(@ApplicationContext context: Context): com.hermes.client.data.repository.ProfileIdentityStore =
        com.hermes.client.data.repository.ProfileIdentityStore.create(context)

    @Provides
    @Singleton
    fun provideAvatarPhotoImporter(
        @ApplicationContext context: Context,
        store: com.hermes.client.data.repository.ProfileIdentityStore,
    ): com.hermes.client.data.media.AvatarPhotoImporter =
        com.hermes.client.data.media.AvatarPhotoImporter(context, store.avatarDir)

    @Provides
    @Singleton
    fun provideEnvRepository(rest: HermesRestApi): com.hermes.client.data.repository.EnvRepository =
        com.hermes.client.data.repository.EnvRepository(rest)

    @Provides
    @Singleton
    fun provideTextToSpeechController(
        @ApplicationContext context: Context,
    ): com.hermes.client.data.tts.TextToSpeechController =
        com.hermes.client.data.tts.AndroidTtsManager(context)

    @Provides
    @Singleton
    fun providePromptStore(@ApplicationContext context: Context): com.hermes.client.data.repository.PromptStore =
        com.hermes.client.data.repository.PromptStore(context)

}
