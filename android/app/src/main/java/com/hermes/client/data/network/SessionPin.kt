package com.hermes.client.data.network

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun pinFence(id: String, row: JsonObject): Pair<Long, Long> {
    require(row["exists"] == JsonPrimitive(true) && row["session_id"] == JsonPrimitive(id))
    fun counter(name: String): Long {
        val value = row[name] as? JsonPrimitive
        return requireNotNull(value?.longOrNull?.takeIf { !value.isString && it >= 0 })
    }
    return counter("runtime_revision") to counter("runtime_generation")
}

internal fun checkPinReceipt(id: String, pinned: Boolean, row: JsonObject) {
    check(row["ok"] == JsonPrimitive(true) && row["session_id"] == JsonPrimitive(id) &&
        row["pinned"] == JsonPrimitive(pinned))
}
