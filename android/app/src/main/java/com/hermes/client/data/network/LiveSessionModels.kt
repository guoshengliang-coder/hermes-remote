package com.hermes.client.data.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** A built runtime, never the profile placeholder from lazy resume or active_list. */
internal data class LiveModel(val model: String, val provider: String?, val running: Boolean) {
    fun matches(name: String, source: String) =
        !running && model == name && provider == source
}

internal data class ModelTarget(val generation: Int, val stored: String, val handle: String, val profile: String?)

/** Record on the socket reader before waking RPC callers. Creation can precede the chat screen. */
internal class LiveSessionModels {
    // Busy info can name a queued switch. It revokes send readiness but does not erase
    // the last confirmed display value when a new screen resumes during generation.
    private data class Snapshot(val latest: LiveModel, val display: LiveModel?)
    private val snapshots = MutableStateFlow<Map<ModelTarget, Snapshot>>(emptyMap())

    fun accept(generation: Int, handle: String?, info: JsonObject) {
        fun string(name: String) = (info[name] as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.trim()?.takeIf { it.isNotEmpty() }
        if (handle.isNullOrBlank() || "lazy" in info && (info["lazy"] as? JsonPrimitive)?.booleanOrNull != false) return
        val stored = string("stored_session_id") ?: return
        val running = (info["running"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return
        val target = ModelTarget(generation, stored, handle, string("profile_name") ?: return)
        val value = LiveModel(string("model") ?: return, string("provider"), running)
        snapshots.update { previous ->
            val display = if (running) previous[target]?.display else value
            val next = (previous - target) + (target to Snapshot(value, display))
            if (next.size > 128) next - next.keys.first() else next
        }
    }

    private fun Map<ModelTarget, Snapshot>.lookup(target: ModelTarget): Snapshot? =
        get(target.copy(profile = target.profile ?: "default"))

    fun current(target: ModelTarget) = snapshots.value.lookup(target)?.latest
    fun display(target: ModelTarget) = snapshots.value.lookup(target)?.display

    suspend fun awaitIdle(target: ModelTarget, model: String?, provider: String?): LiveModel {
        val result = snapshots.first { state ->
            val live = state.lookup(target)?.latest
            live != null && !live.running && (model == null || provider != null && live.matches(model, provider))
        }
        return checkNotNull(result.lookup(target)).latest
    }
}
