package com.hermes.client.data.auth

import com.hermes.client.data.network.AccountApi
import com.hermes.client.data.network.AccountApiException
import com.hermes.client.data.network.AccountDeviceDto
import com.hermes.client.data.network.AccountExchangeResponseDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.UUID

data class AccountConnection(
    val baseUrl: String,
    val bearer: String,
    val deviceId: String,
    val deviceRouteMode: AccountDeviceRouteMode,
    val accountId: String? = null,
    val login: String? = null,
)

data class AccountControlConnection(
    val baseUrl: String,
    val bearer: String,
    val login: String? = null,
)

data class AccountRoutingContext(
    val accountId: String,
    val deviceId: String,
)

enum class AccountTransportMode {
    ACCOUNT,
    DEVICE_SELECTION_REQUIRED,
    REAUTHENTICATION_REQUIRED,
    ACCOUNT_DELETION_COMMITTED,
    SIGNED_OUT,
}

/**
 * The only `HR-*` codes a re-login banner is allowed to quote. Every one of them has a registered
 * bilingual explanation and is non-retryable, which is what lets the banner carry no action.
 */
internal val REAUTHENTICATION_REASON_CODES =
    setOf("HR-AUTH-003", "HR-AUTH-004", "HR-AUTH-005", "HR-BIND-004")

/**
 * Collapses anything else to `HR-AUTH-003`: a WebSocket handshake rejection carries a status code
 * and no body, and a newer Gateway may send a code this build has never heard of. `HR-AUTH-003` is
 * the honest floor — the server itself merges "expired" and "unrecognised token" into it rather
 * than handing out a token-probing oracle.
 */
internal fun normalizeReauthenticationReason(code: String?): String =
    code?.takeIf { it in REAUTHENTICATION_REASON_CODES } ?: "HR-AUTH-003"

/** Owns refresh rotation and the single active account-mode routing decision. */
class AccountSessionManager(
    private val store: AccountSessionStore,
    private val api: AccountApi,
    private val now: () -> Instant = { Instant.now() },
    /**
     * Runs with the still-valid bearer just before the installation is revoked, so owners of
     * installation-scoped server state (the push registration, HG-94) can remove it while the
     * credential still works. Best effort and bounded: a failure here never blocks sign-out.
     */
    private val beforeSignOut: suspend (AccountControlConnection) -> Unit = {},
    private val profileAvatars: AccountProfileAvatarCache? = null,
    private val modelCache: com.hermes.client.data.sync.ModelPreferenceCacheStore? = null,
    private val clearVoiceRecordings: () -> Unit = {},
) {
    private val refreshMutex = Mutex()
    private val profileSyncMutex = Mutex()
    private val profileOwnerLock = Any()
    private val profileOwnerEpoch = java.util.concurrent.atomic.AtomicLong()
    // Hilt creates networking singletons while HermesApp starts, including in pure Robolectric UI
    // tests where AndroidKeyStore is intentionally unavailable. Defer opening encrypted storage
    // until account state is actually observed or used.
    private val sessionDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MutableStateFlow(store.loadAccountSession())
    }
    private val _session: MutableStateFlow<AccountSession?> get() = sessionDelegate.value
    val session: StateFlow<AccountSession?> get() = _session.asStateFlow()
    fun accountDataEpoch(): Long = profileOwnerEpoch.get()
    private val _transportRouteEpoch = MutableStateFlow(0L)
    val transportRouteEpoch = _transportRouteEpoch.asStateFlow()
    @Volatile private var transportDeviceId: String? = null
        set(value) { field = value; _transportRouteEpoch.value = _transportRouteEpoch.value + 1 }

    /** App-start background services must not force AndroidKeyStore open before an Activity exists. */
    fun hasLoadedConnection(): Boolean = sessionDelegate.isInitialized() &&
        transportMode() == AccountTransportMode.ACCOUNT

    /** Single source of truth for account transport and terminal login/device gates. */
    fun transportMode(): AccountTransportMode {
        if (store.accountDeletionCommitted()) return AccountTransportMode.ACCOUNT_DELETION_COMMITTED
        if (store.accountReauthenticationRequired()) return AccountTransportMode.REAUTHENTICATION_REQUIRED
        val current = _session.value ?: return AccountTransportMode.SIGNED_OUT
        return if (current.selectedDeviceId == null) {
            AccountTransportMode.DEVICE_SELECTION_REQUIRED
        } else {
            AccountTransportMode.ACCOUNT
        }
    }

    fun activate(
        baseUrl: String,
        response: AccountExchangeResponseDto,
    ) {
        synchronized(profileOwnerLock) {
            profileOwnerEpoch.incrementAndGet()
            rejectedAccessToken = null
            previousAccessToken = null
            clearVoiceRecordings()
            profileAvatars?.clear()
            runCatching { modelCache?.clear() }
            val value = AccountSession(
                baseUrl = normalizeGatewayBaseUrl(baseUrl),
                modelSyncGeneration = java.util.UUID.randomUUID().toString(),
                accountId = response.account.id,
                accountDisplayName = response.account.displayName,
                accountEmail = response.account.email,
                installationId = response.installation.id,
                installationDisplayName = response.installation.displayName,
                accessToken = response.session.accessToken,
                accessExpiresAt = response.session.accessExpiresAt,
                refreshToken = response.session.refreshToken,
                refreshExpiresAt = response.session.refreshExpiresAt,
                activationPending = false,
            )
            store.saveAccountSession(value)
            // Fail closed across a process crash: commit the new account first, then activate it.
            // If the second write is interrupted the app remains in explicit Legacy mode.
            store.setExplicitLegacyConnectionSelected(false)
            store.setAccountDeletionCommitted(false)
            store.clearPendingEmailChallenge()
            store.clearPendingAccountDeletion()
            _session.value = value
        }
    }

    fun selectDevice(
        device: AccountDeviceDto,
        routeMode: AccountDeviceRouteMode = AccountDeviceRouteMode.EXPLICIT_DEVICE,
        expectedLogin: String? = null,
    ): Boolean = synchronized(profileOwnerLock) {
        val current = _session.value ?: return@synchronized false
        if (expectedLogin != null && current.modelSyncGeneration != expectedLogin) return@synchronized false
        val updated = current.copy(
            selectedDeviceId = device.deviceId,
            selectedDeviceName = device.desktopDisplayName,
            activationPending = false,
            deviceRouteMode = routeMode,
        )
        store.saveAccountSession(updated)
        store.setExplicitLegacyConnectionSelected(false)
        _session.value = updated
        transportDeviceId = device.deviceId
        true
    }

    fun clearDeviceSelection(expectedLogin: String? = null) {
        synchronized(profileOwnerLock) {
            val current = _session.value ?: return
            if (expectedLogin != null && current.modelSyncGeneration != expectedLogin) return
            update(current.copy(selectedDeviceId = null, selectedDeviceName = null))
            transportDeviceId = null
        }
    }

    /** Route foreground transport to an existing conversation without changing the user's default Mac. */
    fun routeToDevice(deviceId: String): Boolean {
        if (_session.value == null || deviceId.isBlank()) return false
        if (transportMode() != AccountTransportMode.ACCOUNT) return false
        val changed = transportDeviceId != deviceId
        transportDeviceId = deviceId
        return changed
    }

    /** Restore list/new-conversation traffic to the selected/default Mac. */
    fun restoreSelectedDeviceRoute(): Boolean {
        // ViewModels are created by Compose previews/Robolectric before account mode is observed.
        // A passive restore must not be the operation that opens AndroidKeyStore; startup/account
        // discovery loads it explicitly when account state is actually needed.
        val selected = loadedSession()?.selectedDeviceId ?: return false
        if (transportMode() != AccountTransportMode.ACCOUNT) return false
        val changed = transportDeviceId != null && transportDeviceId != selected
        transportDeviceId = selected
        return changed
    }

    /** Stable account/default route used by lists, search, settings, and new conversations. */
    fun routingContext(): AccountRoutingContext? {
        val current = loadedSession() ?: return null
        if (transportMode() != AccountTransportMode.ACCOUNT) return null
        val device = current.selectedDeviceId ?: return null
        return AccountRoutingContext(current.accountId, device)
    }

    /** Foreground WebSocket route, which may temporarily follow an older conversation's Mac. */
    fun transportRoutingContext(): AccountRoutingContext? {
        val current = loadedSession() ?: return null
        if (transportMode() != AccountTransportMode.ACCOUNT) return null
        val device = transportDeviceId ?: current.selectedDeviceId ?: return null
        return AccountRoutingContext(current.accountId, device)
    }

    private fun loadedSession(): AccountSession? =
        if (sessionDelegate.isInitialized()) sessionDelegate.value.value else null

    /** Quiet foreground refresh: cached values survive offline; no task/profile identity is changed. */
    suspend fun refreshAccountProfile() = profileSyncMutex.withLock {
        val before = loadedSession() ?: return@withLock
        if (transportMode() == AccountTransportMode.SIGNED_OUT) return@withLock
        val epoch = profileOwnerEpoch.get()
        fun stillOwner(): Boolean = epoch == profileOwnerEpoch.get() && _session.value?.let {
            it.baseUrl == before.baseUrl && it.accountId == before.accountId && it.installationId == before.installationId
        } == true
        try {
            val capability = api.capabilities(before.baseUrl).accountAuth.accountDataSync
            if (capability?.version != 1 || "accountProfile" !in capability.entities || !stillOwner()) return@withLock
            val bearer = accessToken() ?: return@withLock
            if (!stillOwner()) return@withLock
            val snapshot = api.accountProfile(before.baseUrl, bearer)
            val profile = snapshot.profile ?: return@withLock
            val revision = syncRevision(snapshot.revision) ?: return@withLock
            if (snapshot.version != 1 || snapshot.hasMore || profile.account.id != before.accountId ||
                syncRevision(profile.nameRevision)?.let { it > revision } != false ||
                syncRevision(profile.avatarRevision)?.let { it > revision } != false ||
                profile.account.displayName.isNullOrBlank() || profile.account.displayName.length > 40) return@withLock
            if (!stillOwner()) return@withLock
            val latest = _session.value ?: return@withLock
            if ((latest.accountProfileRevision?.let(::syncRevision) ?: java.math.BigInteger.ZERO) > revision) return@withLock
            val needsAvatar = profile.avatarRevision != "0" && profileAvatars != null &&
                (latest.accountAvatarRevision != profile.avatarRevision || latest.accountAvatarFile?.let { java.io.File(it).isFile } != true)
            val bytes = if (needsAvatar) api.accountProfileAvatar(before.baseUrl, bearer, profile.avatarRevision) else null
            // No suspension between this ownership check, committing private bytes, and publishing state.
            synchronized(profileOwnerLock) {
                if (!stillOwner()) return@synchronized
                val current = _session.value ?: return@synchronized
                val file = when {
                    profile.avatarRevision == "0" -> { profileAvatars?.clear(); null }
                    bytes != null -> profileAvatars?.write(before.baseUrl, before.accountId, profile.avatarRevision, bytes)
                    else -> current.accountAvatarFile
                }
                update(current.copy(accountDisplayName = profile.account.displayName, accountEmail = profile.account.email,
                    accountProfileRevision = snapshot.revision, accountAvatarRevision = profile.avatarRevision, accountAvatarFile = file))
            }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { /* The next foreground poll retries; never delete a valid offline cache. */ }
    }

    private fun syncRevision(value: String): java.math.BigInteger? = value.takeIf {
        it.matches(Regex("0|[1-9][0-9]{0,19}"))
    }?.toBigIntegerOrNull()?.takeIf { it <= java.math.BigInteger("18446744073709551615") }

    private var rejectedAccessToken: String? = null
    private var previousAccessToken: String? = null
    private var refreshFailureVersion = 0L
    private var lastRefreshFailure: Exception? = null

    /** Scope a response to the login that supplied its bearer. */
    fun requestLogin(bearer: String): String? = synchronized(profileOwnerLock) {
        _session.value?.takeIf { it.accessToken == bearer || previousAccessToken == bearer }?.modelSyncGeneration
    }

    fun isRequestLoginCurrent(login: String): Boolean =
        _session.value?.modelSyncGeneration == login

    suspend fun recoverAccessToken(login: String, bearer: String, code: String?): String? {
        synchronized(profileOwnerLock) {
            val current = _session.value ?: return null
            if (current.modelSyncGeneration != login) return null
            if (current.accessToken != bearer) return current.accessToken
            if (code in TERMINAL_ACCESS_CODES) {
                invalidateAccountSession(code)
                return null
            }
            rejectedAccessToken = bearer
        }
        return accessToken(login)
    }

    suspend fun accessToken(): String? {
        return accessToken(_session.value?.modelSyncGeneration ?: return null)
    }

    suspend fun accessToken(login: String): String? {
        val failureVersionAtEntry = synchronized(profileOwnerLock) {
            val current = _session.value ?: return null
            if (current.modelSyncGeneration != login) return null
            if (current.pendingRefreshIdempotencyKey == null && !needsRefresh(current) && rejectedAccessToken != current.accessToken) return current.accessToken
            refreshFailureVersion
        }
        return refreshMutex.withLock {
            val latest = synchronized(profileOwnerLock) {
                val current = _session.value ?: return@withLock null
                if (current.modelSyncGeneration != login) return@withLock null
                if (current.pendingRefreshIdempotencyKey == null && !needsRefresh(current) && rejectedAccessToken != current.accessToken) return@withLock current.accessToken
                // Requests already waiting on the failed rotation share its result. A later
                // request may retry independently using the same persisted key.
                if (refreshFailureVersion != failureVersionAtEntry) {
                    lastRefreshFailure?.let { throw it }
                }
                if (current.pendingRefreshIdempotencyKey != null) current else
                    current.copy(pendingRefreshIdempotencyKey = UUID.randomUUID().toString()).also(::update)
            }
            try {
                val tokens = api.refresh(
                    latest.baseUrl,
                    latest.refreshToken,
                    store.clientInstallationId(),
                    checkNotNull(latest.pendingRefreshIdempotencyKey),
                )
                synchronized(profileOwnerLock) {
                    val current = _session.value?.takeIf { it.modelSyncGeneration == login } ?: return@withLock null
                    update(current.copy(
                        accessToken = tokens.accessToken,
                        accessExpiresAt = tokens.accessExpiresAt,
                        refreshToken = tokens.refreshToken,
                        refreshExpiresAt = tokens.refreshExpiresAt,
                        pendingRefreshIdempotencyKey = null,
                    ))
                    rejectedAccessToken = null
                    previousAccessToken = latest.accessToken
                    tokens.accessToken
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                synchronized(profileOwnerLock) {
                    if (!isRequestLoginCurrent(login)) return@withLock null
                    if (error is AccountApiException &&
                        (error.statusCode == 401 || error.errorCode in INVALID_SESSION_CODES ||
                            (error.statusCode == 409 && error.errorCode == "HR-ACCOUNT-005"))
                    ) {
                        invalidateAccountSession(error.errorCode)
                    } else {
                        refreshFailureVersion++
                        lastRefreshFailure = error
                    }
                }
                throw error
            }
        }
    }

    suspend fun connection(deviceIdOverride: String? = null): AccountConnection? {
        if (transportMode() != AccountTransportMode.ACCOUNT) return null
        val before = _session.value ?: return null
        val selected = deviceIdOverride?.takeIf { it.isNotBlank() } ?: before.selectedDeviceId ?: return null
        val bearer = accessToken(before.modelSyncGeneration) ?: return null
        val current = _session.value ?: return null
        if (current.accountId != before.accountId || current.installationId != before.installationId ||
            current.baseUrl != before.baseUrl || current.modelSyncGeneration != before.modelSyncGeneration || transportMode() != AccountTransportMode.ACCOUNT
        ) return null
        return AccountConnection(current.baseUrl, bearer, selected, current.deviceRouteMode, current.accountId, current.modelSyncGeneration)
    }

    /** Account-owned endpoints such as the phone lifecycle inbox do not belong to one Mac. */
    suspend fun accountControlConnection(): AccountControlConnection? {
        val mode = transportMode()
        if (mode != AccountTransportMode.ACCOUNT && mode != AccountTransportMode.DEVICE_SELECTION_REQUIRED) {
            return null
        }
        val current = _session.value ?: return null
        val bearer = accessToken(current.modelSyncGeneration) ?: return null
        return AccountControlConnection(current.baseUrl, bearer, current.modelSyncGeneration)
    }

    /** Stable, non-secret scope used to isolate the local inbox cursor between phone sessions. */
    fun lifecycleCursorScope(): String? {
        val mode = transportMode()
        if (mode != AccountTransportMode.ACCOUNT && mode != AccountTransportMode.DEVICE_SELECTION_REQUIRED) {
            return null
        }
        val current = _session.value ?: return null
        return listOf(
            normalizeGatewayBaseUrl(current.baseUrl),
            current.accountId,
            current.installationId,
        ).joinToString("\u0000")
    }

    fun requiresAccountReauthentication(): Boolean = store.accountReauthenticationRequired()

    /**
     * Why the session ended, when the server ended it. Null after an explicit sign-out, so the
     * sign-in page can stay silent about a logout the user performed themselves.
     */
    fun accountReauthenticationReason(): String? =
        store.accountReauthenticationReason()?.takeIf { store.accountReauthenticationRequired() }

    /** Called only after the server committed permanent account deletion (or confirmed it did). */
    fun completeAccountDeletion() {
        synchronized(profileOwnerLock) {
            profileOwnerEpoch.incrementAndGet()
            rejectedAccessToken = null
            previousAccessToken = null
            clearVoiceRecordings()
            profileAvatars?.clear()
            runCatching { modelCache?.clear() }
            store.completeAccountDeletion()
            store.clearPendingEmailChallenge()
            _session.value = null
            transportDeviceId = null
        }
    }

    fun handleDeviceRejection(login: String, deviceId: String?) {
        synchronized(profileOwnerLock) {
            if (isRequestLoginCurrent(login) && deviceId != null) handleTransportHandshakeRejection(404, deviceId)
        }
    }

    /** Terminal account WebSocket handshake failures map to the narrowest durable recovery. */
    fun handleTransportHandshakeRejection(statusCode: Int, rejectedDeviceId: String?) {
        when (statusCode) {
            401 -> clearLocal(reason = "HR-AUTH-003")
            404 -> {
                val current = _session.value ?: return
                if (rejectedDeviceId == null || rejectedDeviceId == current.selectedDeviceId) {
                    clearDeviceSelection()
                } else if (transportDeviceId == rejectedDeviceId) {
                    transportDeviceId = current.selectedDeviceId
                }
            }
        }
    }

    /** Applies the same recovery to account REST responses without treating ordinary 404s as revocation. */
    fun handleRestRejection(
        statusCode: Int,
        errorCode: String?,
        rejectedDeviceId: String?,
        login: String? = null,
        bearer: String? = null,
    ) {
        synchronized(profileOwnerLock) {
            if (login != null && !isRequestLoginCurrent(login)) return
            when {
                statusCode in 400..499 && errorCode in TERMINAL_ACCESS_CODES &&
                    (bearer == null || _session.value?.accessToken == bearer) -> invalidateAccountSession(errorCode)
                errorCode == "HR-BIND-011" && !rejectedDeviceId.isNullOrBlank() ->
                    handleTransportHandshakeRejection(404, rejectedDeviceId)
            }
        }
    }

    /** WebSocket follows the foreground conversation route; ordinary REST defaults to selected. */
    suspend fun transportConnection(): AccountConnection? {
        val selected = transportDeviceId ?: _session.value?.selectedDeviceId ?: return null
        return connection(selected)
    }

    suspend fun signOut() {
        val (current, signOutEpoch) = synchronized(profileOwnerLock) {
            val active = _session.value ?: return
            active to profileOwnerEpoch.get()
        }
        try {
            val bearer = accessToken(current.modelSyncGeneration) ?: return
            try {
                withTimeoutOrNull(BEFORE_SIGN_OUT_TIMEOUT_MS) {
                    beforeSignOut(AccountControlConnection(current.baseUrl, bearer))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Best effort by contract; the revocation below matters more.
            }
            api.signOut(current.baseUrl, bearer)
        } finally {
            synchronized(profileOwnerLock) {
                val sameLoginWasInvalidated = _session.value == null &&
                    profileOwnerEpoch.get() == signOutEpoch + 1 && store.accountReauthenticationRequired()
                if (isRequestLoginCurrent(current.modelSyncGeneration) || sameLoginWasInvalidated) {
                    clearLocal(requireReauthentication = false)
                }
            }
        }
    }

    /**
     * [reason] is recorded only when [requireReauthentication] is true, and deliberately stays null
     * on the explicit sign-out path — see [AccountSessionStore.clearAccountSession].
     */
    fun clearLocal(requireReauthentication: Boolean = true, reason: String? = null) {
        synchronized(profileOwnerLock) {
            profileOwnerEpoch.incrementAndGet()
            rejectedAccessToken = null
            clearVoiceRecordings()
            profileAvatars?.clear()
            runCatching { modelCache?.clear() }
            previousAccessToken = null
            store.clearAccountSession(
                requireReauthentication,
                reason.takeIf { requireReauthentication }?.let(::normalizeReauthenticationReason),
            )
            store.setExplicitLegacyConnectionSelected(false)
            store.clearPendingEmailChallenge()
            store.clearPendingAccountDeletion()
            store.setAccountDeletionCommitted(false)
            _session.value = null
            transportDeviceId = null
        }
    }

    /** Any invalidated account fails closed; retired migration flags cannot select a transport. */
    private fun invalidateAccountSession(reason: String? = null) {
        clearLocal(
            requireReauthentication = true,
            reason = normalizeReauthenticationReason(reason),
        )
    }

    private fun update(value: AccountSession) {
        store.saveAccountSession(value)
        _session.value = value
    }

    private fun needsRefresh(value: AccountSession): Boolean {
        val expiry = runCatching { Instant.parse(value.accessExpiresAt) }.getOrNull() ?: return true
        return !expiry.isAfter(now().plusSeconds(REFRESH_SKEW_SECONDS))
    }

    private companion object {
        const val REFRESH_SKEW_SECONDS = 60L
        const val BEFORE_SIGN_OUT_TIMEOUT_MS = 5_000L
        val TERMINAL_ACCESS_CODES = setOf("HR-AUTH-004", "HR-AUTH-005")
        val INVALID_SESSION_CODES = setOf("HR-AUTH-003", "HR-AUTH-004", "HR-AUTH-005")
    }
}
