package com.hermes.client.data.network

import kotlinx.serialization.Serializable

@Serializable
data class TranscriptLinkDto(val id: String, val url: String, val title: String, val count: Int, val created: Long)

@Serializable
data class TranscriptLinksDto(val items: List<TranscriptLinkDto>)

@Serializable
data class AccountCapabilitiesDto(
    val version: Int = 0,
    val accountAuth: AccountAuthCapabilityDto = AccountAuthCapabilityDto(),
    val binding: AccountBindingCapabilityDto = AccountBindingCapabilityDto(),
    val legacy: AccountLegacyCapabilityDto = AccountLegacyCapabilityDto(),
    /** Absent when the Gateway has no push provider configured; the phone then never registers. */
    val push: AccountPushCapabilityDto? = null,
    val transcriptLinks: String? = null,
    val transcriptCharts: Boolean = false,
)

@Serializable
data class AccountPushCapabilityDto(
    val providers: List<String> = emptyList(),
)

@Serializable
data class AccountAuthCapabilityDto(
    val enabled: Boolean = false,
    val providers: List<String> = emptyList(),
    val android: Boolean = false,
    val accountDeletion: Boolean = false,
    val accountDataSync: AccountDataSyncCapabilityDto? = null,
    val modelPreferencesSync: ModelPreferencesCapabilityDto? = null,
)

@Serializable
data class AccountBindingCapabilityDto(
    val enabled: Boolean = false,
    val maxActiveConnectorsPerAccount: Int = 1,
    val supportsDeviceSelection: Boolean = false,
    val supportsDeviceSharing: Boolean = false,
)

@Serializable
data class ModelPreferencesCapabilityDto(val version: Int = 0, val maxModels: Int = 0, val retentionDays: Int = 0)

@Serializable
data class ModelPreferenceDto(
    val key: String, val provider: String, val model: String, val favorite: Boolean,
    val reasoningPreset: String? = null, val revision: String, val favoriteRevision: String, val reasoningRevision: String,
)

@Serializable
data class ModelPreferencesSnapshotDto(
    val version: Int, val revision: String, val cursor: String, val lease: String,
    val rows: List<ModelPreferenceDto>, val hasMore: Boolean,
)

@Serializable
data class ModelPreferenceOperationDto(
    val opId: String, val lease: String, val provider: String, val model: String,
    val field: String, val baseRevision: String, val value: kotlinx.serialization.json.JsonElement,
)

@Serializable
data class ModelPreferenceResultDto(val status: String, val row: ModelPreferenceDto)

@Serializable
data class ModelPreferenceResolveDto(val row: ModelPreferenceDto)

@Serializable
data class AccountLegacyCapabilityDto(
    val appTokenAccepted: Boolean = true,
)

@Serializable
data class EmailChallengeDto(
    val challengeId: String,
    val expiresAt: String,
    val resendAfter: String,
)

@Serializable
data class EmailChallengeResponseDto(val challenge: EmailChallengeDto)

@Serializable
data class AccountReauthenticationGrantDto(
    val grant: String,
    val scope: String,
    val expiresAt: String,
)

@Serializable
data class AccountDto(
    val id: String,
    val displayName: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
)

@Serializable
data class AccountInstallationDto(
    val id: String,
    val kind: String,
    val platform: String,
    val displayName: String,
)

@Serializable
data class AccountTokensDto(
    val accessToken: String,
    val accessExpiresAt: String,
    val refreshToken: String,
    val refreshExpiresAt: String,
)

@Serializable
data class AccountExchangeResponseDto(
    val account: AccountDto,
    val installation: AccountInstallationDto,
    val session: AccountTokensDto,
)

@Serializable
data class AccountRefreshResponseDto(val session: AccountTokensDto)

@Serializable
data class AccountConnectorHealthDto(
    val online: Boolean = false,
    val lastSeenAt: String? = null,
)

@Serializable
data class AccountHermesHealthDto(
    val reachable: Boolean? = null,
    val version: String? = null,
)

@Serializable
data class AccountGatewayHealthDto(val latencyMs: Long? = null)

@Serializable
data class AccountEndToEndHealthDto(
    val healthy: Boolean? = null,
    val checkedAt: String? = null,
)

@Serializable
data class AccountDeviceDto(
    val id: String,
    val generation: Int,
    val deviceId: String,
    val desktopDisplayName: String,
    val connector: AccountConnectorHealthDto = AccountConnectorHealthDto(),
    val hermes: AccountHermesHealthDto = AccountHermesHealthDto(),
    val gateway: AccountGatewayHealthDto = AccountGatewayHealthDto(),
    val endToEnd: AccountEndToEndHealthDto = AccountEndToEndHealthDto(),
    val access: String,
    val isDefault: Boolean = false,
    val connection: AccountConnectionHealthDto? = null,
)

@Serializable
data class AccountActiveBindingDto(
    val id: String,
    val generation: Int,
    val deviceId: String,
    val desktopDisplayName: String,
    val connector: AccountConnectorHealthDto = AccountConnectorHealthDto(),
    val hermes: AccountHermesHealthDto = AccountHermesHealthDto(),
    val gateway: AccountGatewayHealthDto = AccountGatewayHealthDto(),
    val endToEnd: AccountEndToEndHealthDto = AccountEndToEndHealthDto(),
    val connection: AccountConnectionHealthDto? = null,
)

@Serializable
data class AccountConnectionHealthDto(
    val version: Int = 1,
    val business: String = "lost",
    val control: String = "lost",
    val local: String = "unknown",
    val localReason: String = "unavailable",
    val healthAgeMs: Long = 60_000,
)

@Serializable
data class AccountBindingSnapshotDto(
    val state: String,
    val binding: AccountActiveBindingDto? = null,
)

fun AccountActiveBindingDto.asOwnedDevice(): AccountDeviceDto = AccountDeviceDto(
    id = id,
    generation = generation,
    deviceId = deviceId,
    desktopDisplayName = desktopDisplayName,
    connector = connector,
    hermes = hermes,
    gateway = gateway,
    endToEnd = endToEnd,
    connection = connection,
    access = "owner",
    isDefault = true,
)

@Serializable
data class AccountDevicesResponseDto(
    val items: List<AccountDeviceDto> = emptyList(),
    val maxOwnedDevices: Int = 3,
)

@Serializable
data class AccountDeviceResponseDto(val device: AccountDeviceDto)

@Serializable
internal data class AccountErrorEnvelopeDto(val error: AccountErrorDto)

@Serializable
internal data class AccountErrorDto(
    val code: String = "HR-ACCOUNT-001",
    val message: String = "Account request failed.",
    val retryable: Boolean = false,
    val recoveryAction: String = "none",
    val correlationId: String? = null,
)

@Serializable
data class AccountDataSyncCapabilityDto(val version: Int = 0, val entities: List<String> = emptyList())

@Serializable
data class AccountProfileSyncDto(
    val version: Int,
    val revision: String,
    val cursor: String,
    val hasMore: Boolean = false,
    val profile: AccountProfileSyncEntityDto? = null,
)

@Serializable
data class AccountProfileSyncEntityDto(
    val nameRevision: String,
    val avatarRevision: String,
    val account: AccountDto,
)
