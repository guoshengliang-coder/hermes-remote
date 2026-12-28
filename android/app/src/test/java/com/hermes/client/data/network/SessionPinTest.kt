package com.hermes.client.data.network

import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localizedMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class SessionPinTest {
    private fun row(fields: String) = Json.parseToJsonElement("""{"session_id":"root",$fields}""").jsonObject

    @Test fun requiresExactLiveSnapshotWithBothCounters() {
        val snap = row(""""exists":true,"runtime_revision":3,"runtime_generation":0""")
        assertEquals(3L to 0L, pinFence("root", snap))
        assertThrows(IllegalArgumentException::class.java) { pinFence("tip", snap) }
        for (fields in listOf(
            """"exists":false,"runtime_revision":3,"runtime_generation":1""",
            """"exists":true,"runtime_revision":"3","runtime_generation":1""",
            """"exists":true,"runtime_revision":3,"runtime_generation":-1""",
            """"exists":true,"runtime_revision":3""",
        )) assertThrows(IllegalArgumentException::class.java) { pinFence("root", row(fields)) }
    }

    @Test fun pinErrorIsBilingualAndReadOnly() {
        val error = AppError(AppErrorCode.SESSION_PIN_UNCONFIRMED, false, stage = "session_pin")
        assertFalse(error.retryable)
        val storage = AppError(AppErrorCode.SESSION_PIN_IMPORT_STORAGE, false, stage = "session_pin")
        assertFalse(storage.retryable)
        assertTrue(storage.localizedMessage(AppLanguage.ZH).contains("无法保存导入进度"))
        assertTrue(storage.localizedMessage(AppLanguage.EN).contains("Could not save import progress"))
        assertTrue(storage.localizedMessage(AppLanguage.EN).contains("HR-SESS-033"))
        assertTrue(error.localizedMessage(AppLanguage.ZH).contains("无法确认置顶状态"))
        assertTrue(error.localizedMessage(AppLanguage.EN).contains("Could not confirm pin status"))
        assertTrue(error.localizedMessage(AppLanguage.EN).contains("HR-SESS-032"))
    }

    @Test fun refusesWrongOrAmbiguousReceipts() {
        val ack = row(""""ok":true,"pinned":false""")
        checkPinReceipt("root", false, ack)
        assertThrows(IllegalStateException::class.java) { checkPinReceipt("tip", false, ack) }
        assertThrows(IllegalStateException::class.java) { checkPinReceipt("root", true, ack) }
        assertThrows(IllegalStateException::class.java) { checkPinReceipt("root", false, row(""""ok":true""")) }
    }
}
