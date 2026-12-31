package com.hermes.client.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first

private val Context.sessionReadDataStore by preferencesDataStore(name = "session_read_state")

/**
 * What [com.hermes.client.data.progress.SessionRuntimeStore] needs from the read markers.
 *
 * Narrow on purpose: the unread set is the authoritative "not yet seen" flag a restored terminal
 * verdict is checked against, and an interface lets a test supply one without an Android `Context`
 * and a DataStore (HG-138).
 */
interface SessionReadMarkers {
    val unread: Flow<Set<String>>
    suspend fun markUnread(token: String)
    suspend fun markRead(token: String)
    suspend fun markSeen(token: String, receipt: SeenTurn) = markRead(token)
    suspend fun enrichReceipt(receipt: SeenTurn) = Unit
    suspend fun seenTurns(): Map<String, SeenTurn> = emptyMap()
}

/** One receipt per conversation. Keep Mac timestamps separate from the local viewing time. */
data class SeenTurn(val id: String, val viewedAt: Long, val connectorAt: Long, val eventId: String,
    val socketOnly: Boolean = connectorAt == 0L,
) {
    fun covers(event: String, occurred: Long, received: Long?, waiting: Boolean): Boolean =
        (event.isNotEmpty() && event == eventId) || occurred < connectorAt ||
            // A socket-only answer has no Connector id. Compare the inbox stamp with
            // viewing time, not the difference between completion and the later sync.
            // Looking at the previous answer while offline cannot acknowledge a later request.
            (socketOnly && (!waiting || connectorAt == 0L) && (received ?: occurred) < viewedAt)

    fun encode() = (if (socketOnly) "socket:" else "") + "$viewedAt|$connectorAt|$eventId|$id"

    companion object {
        fun decode(raw: String): SeenTurn? {
            val parts = raw.removePrefix("socket:").split('|', limit = 4)
            if (parts.size != 4) return null
            val connectorAt = parts[1].toLongOrNull() ?: return null
            return SeenTurn(parts[3], parts[0].toLongOrNull() ?: return null,
                connectorAt, parts[2], raw.startsWith("socket:") || connectorAt == 0L)
        }
    }
}

/** Device-local unread markers, keyed by Mac/profile/session so they survive process restarts. */
class SessionReadStore(private val context: Context) : SessionReadMarkers {
    private val seenKey = stringSetPreferencesKey("seen_turns_v1")

    override suspend fun seenTurns() = context.sessionReadDataStore.data.first()[seenKey].orEmpty()
        .mapNotNull(SeenTurn::decode).associateBy { it.id }

    override suspend fun enrichReceipt(receipt: SeenTurn) {
        context.sessionReadDataStore.edit { prefs ->
            val saved = prefs[seenKey].orEmpty()
            val previous = saved.firstOrNull { raw ->
                val existing = SeenTurn.decode(raw)
                existing?.id == receipt.id && existing.viewedAt == receipt.viewedAt &&
                    existing.connectorAt < receipt.connectorAt
            } ?: return@edit
            prefs[seenKey] = saved - previous + receipt.encode()
        }
    }

    override suspend fun markSeen(token: String, receipt: SeenTurn) {
        context.sessionReadDataStore.edit { prefs ->
            prefs[unreadKey] = prefs[unreadKey].orEmpty() - token
            val prior = prefs[seenKey].orEmpty().mapNotNull(SeenTurn::decode)
            val old = prior.find { it.id == receipt.id }
            val next = if (old != null && receipt.eventId.isEmpty()) old.copy(viewedAt = receipt.viewedAt, socketOnly = receipt.socketOnly) else receipt
            prefs[seenKey] = (prior.filterNot { it.id == receipt.id } + next)
                .sortedByDescending { it.viewedAt }.take(2048).mapTo(mutableSetOf()) { it.encode() }
        }
    }

    private val unreadKey = stringSetPreferencesKey("unread_sessions")
    private val knownKey = stringSetPreferencesKey("known_sessions")

    override val unread: Flow<Set<String>> = context.sessionReadDataStore.data.map { prefs ->
        prefs[unreadKey].orEmpty()
    }

    /**
     * Read tokens of every session the last successful list load returned, or null before any
     * list has ever loaded on this install. A push-woken process never loads the list, so without
     * this the launcher badge could not be counted there at all (HG-103); see [badgeCount].
     */
    val knownSessions: Flow<Set<String>?> = context.sessionReadDataStore.data.map { prefs ->
        prefs[knownKey]
    }

    suspend fun saveKnownSessions(tokens: Set<String>) {
        context.sessionReadDataStore.edit { prefs ->
            if (prefs[knownKey] != tokens) prefs[knownKey] = tokens
        }
    }

    override suspend fun markUnread(token: String) {
        context.sessionReadDataStore.edit { prefs ->
            prefs[unreadKey] = prefs[unreadKey].orEmpty() + token
        }
    }

    override suspend fun markRead(token: String) {
        context.sessionReadDataStore.edit { prefs ->
            prefs[unreadKey] = prefs[unreadKey].orEmpty() - token
        }
    }

    companion object {
        fun token(profile: String?, sessionId: String, deviceId: String? = null): String {
            val legacy = "${profile?.ifBlank { "default" } ?: "default"}/$sessionId"
            return deviceId?.takeIf { it.isNotBlank() }?.let { "device:${it.length}:$it/$legacy" } ?: legacy
        }
    }
}
