package com.hermes.client.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.pinDataStore by preferencesDataStore(name = "pinned_sessions")

/** Read and retire pre-HG-296 migration candidates. Never used for live display. */
class PinStore(private val context: Context) {
    private val key = stringSetPreferencesKey("pinned")

    val pinned: Flow<Set<String>> = context.pinDataStore.data.map { it[key] ?: emptySet() }

    suspend fun retire(tokens: Set<String>) {
        context.pinDataStore.edit { prefs -> prefs[key] = prefs[key].orEmpty() - tokens }
    }

    companion object {
        fun token(profile: String?, sessionId: String, deviceId: String? = null): String {
            val legacy = "${profile ?: "default"}/$sessionId"
            return deviceId?.takeIf { it.isNotBlank() }?.let { "device:${it.length}:$it/$legacy" } ?: legacy
        }
    }
}
