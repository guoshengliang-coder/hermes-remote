package com.hermes.client.data.network

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LiveSessionModelsTest {
    @Test fun separates_runtime_identity_and_rejects_placeholders() {
        val models = LiveSessionModels()
        val key = ModelTarget(5, "stored", "live", "work")
        val payload = buildJsonObject {
            put("stored_session_id", "stored")
            put("profile_name", "work")
            put("model", "chosen")
            put("provider", "source")
            put("running", false)
        }
        val event = ServerEvent.from(buildJsonObject {
            put("type", "session.info")
            put("session_id", "live")
            put("payload", payload)
        })
        assertEquals("stored", event.sessionId)
        assertEquals("live", event.runtimeHandle)
        models.accept(5, "live", JsonObject(payload + ("lazy" to JsonPrimitive(true))))
        models.accept(5, "live", JsonObject(payload - "running"))
        models.accept(5, "live", JsonObject(payload - "profile_name"))
        models.accept(5, "live", JsonObject(payload + ("running" to JsonPrimitive("false"))))
        assertNull(models.current(key))
        models.accept(5, event.runtimeHandle, event.payload)
        assertNull(models.current(key.copy(generation = 6)))
        assertNull(models.current(key.copy(profile = "other")))
        assertNull(models.current(key.copy(stored = "other")))
        assertNull(models.current(key.copy(handle = "other")))
        assertTrue(models.current(key)!!.matches("chosen", "source"))
        assertFalse(models.current(key)!!.matches("chosen", "wrong"))
        models.accept(5, "live", JsonObject(payload - "provider"))
        assertFalse(models.current(key)!!.matches("chosen", "source"))
        models.accept(5, "live", JsonObject(payload + ("running" to JsonPrimitive(true))))
        assertFalse(models.current(key)!!.matches("chosen", "source"))
    }
}
