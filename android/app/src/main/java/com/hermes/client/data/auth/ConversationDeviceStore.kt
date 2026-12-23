package com.hermes.client.data.auth

/**
 * Account-scoped affinity between one durable Hermes conversation and the Mac that owns it.
 * Device IDs are opaque routing identifiers; callers must never infer ownership from them.
 */
interface ConversationDeviceStore {
    data class SessionRef(val profile: String?, val id: String)

    fun bindAll(accountId: String, deviceId: String, sessions: List<SessionRef>) {
        sessions.forEach { bind(accountId, it.profile, it.id, deviceId) }
    }

    fun bind(accountId: String, profile: String?, sessionId: String, deviceId: String)
    fun resolve(accountId: String, profile: String?, sessionId: String): String?
    fun remove(accountId: String, profile: String?, sessionId: String)
}
