package com.hermes.client.data.error

import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localizedMessage
import com.hermes.client.ui.localization.localizedSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppErrorTest {
    @Test fun firstModelVerificationFailureHasStableBilingualRetryableRedactedContract() {
        val error = AppError(AppErrorCode.FIRST_MODEL_UNVERIFIED, retryable = true,
            technicalCause = "token=private Authorization: Bearer secret", stage = "prompt_submit")
        assertEquals("HR-MODEL-005", error.code.value)
        assertEquals(error.code, AppErrorCode.fromValue(error.code.value))
        assertEquals("未能确认所选模型，消息未发送。请核对模型后重试。", error.localizedSummary(AppLanguage.ZH))
        assertEquals("Selected model not verified. Message not sent. Check the model and retry.", error.localizedSummary(AppLanguage.EN))
        for (language in AppLanguage.entries) assertTrue(error.localizedMessage(language).contains(error.code.value))
        assertTrue(error.retryable)
        assertFalse(error.sanitizedDiagnostic().contains("private"))
        assertFalse(error.sanitizedDiagnostic().contains("secret"))
    }
    @Test fun defaultModelReadFailureHasStableBilingualRetryableRedactedContract() {
        val error = AppError(AppErrorCode.MODEL_DEFAULT_READ_FAILED, retryable = true,
            technicalCause = "token=private Authorization: Bearer secret", stage = "new_chat_default_model")
        assertEquals("HR-MODEL-004", error.code.value)
        assertEquals(error.code, AppErrorCode.fromValue(error.code.value))
        assertEquals("无法读取当前角色的默认模型，请重试。", error.localizedSummary(AppLanguage.ZH))
        assertEquals("Couldn't read this role's default model. Retry.", error.localizedSummary(AppLanguage.EN))
        for (language in AppLanguage.entries) assertTrue(error.localizedMessage(language).contains(error.code.value))
        assertTrue(error.retryable)
        assertFalse(error.sanitizedDiagnostic().contains("private"))
        assertFalse(error.sanitizedDiagnostic().contains("secret"))
    }
    @Test fun unknownNoticeRemovalFailureHasStableBilingualRetryableRedactedContract() {
        val error = AppError(AppErrorCode.UNKNOWN_NOTICE_REMOVE_FAILED, retryable = true,
            technicalCause = "token=private Authorization: Bearer secret", stage = "unknown_notice_remove")
        assertEquals("HR-STORE-003", error.code.value)
        assertEquals(error.code, AppErrorCode.fromValue(error.code.value))
        assertEquals("无法移除本机提示，原提示已保留，请重试。", error.localizedSummary(AppLanguage.ZH))
        assertEquals("Couldn't remove the local notice. It has been kept; retry.", error.localizedSummary(AppLanguage.EN))
        for (language in AppLanguage.entries) assertTrue(error.localizedMessage(language).contains(error.code.value))
        assertTrue(error.retryable)
        assertFalse(error.sanitizedDiagnostic().contains("private"))
        assertFalse(error.sanitizedDiagnostic().contains("secret"))
    }

    @Test fun unsentComposerRefusalsHaveStableBilingualNonRetryableRedactedContracts() {
        val cases = listOf(
            AppErrorCode.MESSAGE_DELIVERY_UNCONFIRMED to "HR-SESS-020",
            AppErrorCode.UNSENT_COMPOSER_OCCUPIED to "HR-SESS-021",
            AppErrorCode.MESSAGE_OUTCOME_UNKNOWN to "HR-SESS-022",
        )
        for ((code, value) in cases) {
            val error = AppError(code, retryable = false, technicalCause = "token=secret Authorization: Bearer private")
            assertEquals(value, code.value)
            assertEquals(code, AppErrorCode.fromValue(value))
            assertFalse(error.retryable)
            for (language in AppLanguage.entries) assertTrue(error.localizedMessage(language).contains(value))
            assertTrue(error.localizedSummary(AppLanguage.ZH) != error.localizedSummary(AppLanguage.EN))
            assertFalse(error.sanitizedDiagnostic().contains("secret"))
            assertFalse(error.sanitizedDiagnostic().contains("private"))
        }
    }
    @Test fun modelSyncErrorsHaveBilingualRedactedContracts() {
        for (code in listOf(AppErrorCode.MODEL_SYNC_CONFLICT, AppErrorCode.MODEL_SYNC_RESET,
            AppErrorCode.MODEL_SYNC_INVALID, AppErrorCode.MODEL_SYNC_QUOTA, AppErrorCode.MODEL_SYNC_PENDING, AppErrorCode.MODEL_SYNC_STORAGE)) {
            val error=AppError(code, retryable=code==AppErrorCode.MODEL_SYNC_STORAGE, technicalCause="Authorization: Bearer private")
            assertEquals(code,AppErrorCode.fromValue(code.value))
            assertTrue(error.localizedSummary(AppLanguage.ZH)!=error.localizedSummary(AppLanguage.EN))
            assertTrue(error.localizedMessage(AppLanguage.ZH).contains(code.value))
            assertFalse(error.sanitizedDiagnostic().contains("private"))
            assertEquals(code==AppErrorCode.MODEL_SYNC_STORAGE,error.retryable)
        }
    }

    @Test fun accountProfileSyncCodesHaveDistinctBilingualNonRetryableRedactedMessages() {
        val codes = listOf(AppErrorCode.ACCOUNT_PROFILE_CONFLICT, AppErrorCode.ACCOUNT_PROFILE_SYNC_RESET,
            AppErrorCode.ACCOUNT_PROFILE_NAME_INVALID, AppErrorCode.ACCOUNT_PROFILE_AVATAR_INVALID)
        for (code in codes) {
            val error = AppError(code, retryable = false, technicalCause = "Authorization: Bearer private")
            assertEquals(code, AppErrorCode.fromValue(code.value))
            assertFalse(error.retryable)
            assertFalse(error.sanitizedDiagnostic().contains("private"))
            assertFalse(error.localizedSummary(AppLanguage.ZH) == error.localizedSummary(AppLanguage.EN))
        }
    }

    @Test fun sendPreparationAndMissingConversationKeepDistinctBilingualRetryContracts() {
        val unsent = AppError(AppErrorCode.MESSAGE_SEND_FAILED, retryable = true,
            technicalCause = "cancelled before submission token=secret", stage = "prompt_prepare")
        val gone = AppError(AppErrorCode.SESSION_NOT_FOUND, retryable = false,
            technicalCause = "4007 token=secret", stage = "prompt_submit")
        assertEquals("HR-SESS-007", unsent.code.value)
        assertEquals("消息未发送，点按气泡重试。", unsent.localizedSummary(AppLanguage.ZH))
        assertEquals("The message was not sent. Tap the bubble to retry.", unsent.localizedSummary(AppLanguage.EN))
        assertTrue(unsent.retryable)
        assertEquals("HR-SESS-001", gone.code.value)
        assertEquals("会话不存在或已被删除。", gone.localizedSummary(AppLanguage.ZH))
        assertEquals("The conversation no longer exists or was deleted.", gone.localizedSummary(AppLanguage.EN))
        assertFalse(gone.retryable)
        for (error in listOf(unsent, gone)) {
            assertEquals(error.code, AppErrorCode.fromValue(error.code.value))
            assertFalse(error.sanitizedDiagnostic().contains("secret"))
        }
    }

    @Test fun inlinePreviewFailuresHaveStableBilingualRedactedContracts() {
        val render = AppError(AppErrorCode.PREVIEW_RENDER_FAILED, retryable = true,
            technicalCause = "renderer crashed token=secret", stage = "inline_preview_render")
        val tooLarge = AppError(AppErrorCode.PREVIEW_TOO_LARGE, retryable = false,
            technicalCause = "Authorization: Bearer private", stage = "inline_preview")
        assertEquals("HR-PREVIEW-001", render.code.value)
        assertEquals("网页预览暂时无法显示，请重试，或分享文件后用其他应用打开。", render.localizedSummary(AppLanguage.ZH))
        assertEquals("The preview couldn't be displayed. Retry, or share the file to open it in another app.", render.localizedSummary(AppLanguage.EN))
        assertTrue(render.retryable)
        assertEquals("HR-PREVIEW-002", tooLarge.code.value)
        assertEquals("网页文件超过 16 MB，无法在聊天中预览。可以分享文件后用其他应用打开。", tooLarge.localizedSummary(AppLanguage.ZH))
        assertEquals("The page is larger than 16 MB, so it can't be previewed in the chat. Share the file to open it in another app.", tooLarge.localizedSummary(AppLanguage.EN))
        assertFalse(tooLarge.retryable)
        for (error in listOf(render, tooLarge)) {
            assertEquals(error.code, AppErrorCode.fromValue(error.code.value))
            for (language in AppLanguage.entries) assertTrue(error.localizedMessage(language).contains(error.code.value))
            assertFalse(error.sanitizedDiagnostic().contains("secret"))
            assertFalse(error.sanitizedDiagnostic().contains("private"))
        }
    }

    @Test fun hapticPreviewFailureHasStableLocalizedRecoverableRedactedContract() {
        val error = AppError(AppErrorCode.OUTPUT_HAPTIC_PREVIEW_FAILED, true, "token=secret password=hidden", "output_haptic_preview")
        assertEquals(error.code, AppErrorCode.fromValue("HR-HAPTIC-001"))
        assertEquals("无法播放触觉试听，请检查系统触觉设置或更换反馈类型。", error.localizedSummary(AppLanguage.ZH))
        assertEquals("Couldn't play the haptics preview. Check system haptics settings or choose another effect.", error.localizedSummary(AppLanguage.EN))
        assertTrue(error.retryable)
        assertFalse(error.sanitizedDiagnostic().contains("secret"))
        assertFalse(error.sanitizedDiagnostic().contains("hidden"))
    }

    @Test fun outgoing_upload_errors_are_bilingual_distinct_and_redact_diagnostics() {
        val cases = listOf(
            AppError(AppErrorCode.UPLOAD_TOO_LARGE, retryable = false, technicalCause = "token=secret"),
            AppError(AppErrorCode.UPLOAD_BUSY, retryable = true, technicalCause = "token=secret"),
            AppError(AppErrorCode.UPLOAD_SERVER_LIMIT, retryable = false, technicalCause = "token=secret"),
        )
        for (error in cases) {
            assertTrue(error.localizedMessage(AppLanguage.ZH).contains(error.code.value))
            assertTrue(error.localizedMessage(AppLanguage.EN).contains(error.code.value))
            assertTrue(error.localizedSummary(AppLanguage.ZH) != error.localizedSummary(AppLanguage.EN))
            assertFalse(error.sanitizedDiagnostic().contains("secret"))
            assertEquals(error.code, AppErrorCode.fromValue(error.code.value))
        }
        assertFalse(cases[0].retryable)
        assertTrue(cases[1].retryable)
        assertFalse(cases[2].retryable)
    }
    @Test fun voiceFailuresHaveBilingualCodesAndRedactedDiagnostics() {
        listOf(
            AppErrorCode.MICROPHONE_PERMISSION_REQUIRED,
            AppErrorCode.VOICE_UNAVAILABLE,
            AppErrorCode.VOICE_RECOGNITION_FAILED,
            AppErrorCode.VOICE_DISCONNECTED,
            AppErrorCode.VOICE_FINAL_TIMEOUT,
            AppErrorCode.VOICE_EMPTY,
        ).forEach { code ->
            val error = AppError(code, retryable = true, technicalCause = "token=secret")
            assertTrue(error.localizedMessage(AppLanguage.ZH).contains(code.value))
            assertTrue(error.localizedMessage(AppLanguage.EN).contains(code.value))
            assertTrue(error.localizedSummary(AppLanguage.ZH) != error.localizedSummary(AppLanguage.EN))
            assertTrue(error.retryable)
            assertFalse(error.sanitizedDiagnostic().contains("secret"))
            assertEquals(code, AppErrorCode.fromValue(code.value))
        }
    }
    @Test fun connectionDiagnosisCodesHaveDistinctBilingualRetryableCopyAndRedactedDetails() {
        val codes = listOf(
            AppErrorCode.ADDRESS_NOT_FOUND to "HR-CONN-008",
            AppErrorCode.CONNECTION_TIMEOUT to "HR-CONN-009",
            AppErrorCode.SERVICE_UNAVAILABLE to "HR-CONN-010",
            AppErrorCode.SECURE_CONNECTION_FAILED to "HR-CONN-012",
            AppErrorCode.CONNECTION_FLAPPING to "HR-CONN-011",
        )
        for ((code, value) in codes) {
            val error = AppError(code, retryable = true, technicalCause = "token=secret password=hidden")
            assertEquals(code, AppErrorCode.fromValue(value))
            assertTrue(error.localizedMessage(AppLanguage.ZH).endsWith("($value)"))
            assertTrue(error.localizedMessage(AppLanguage.EN).endsWith("($value)"))
            assertTrue(error.localizedSummary(AppLanguage.ZH) != error.localizedSummary(AppLanguage.EN))
            assertTrue(error.retryable)
            assertFalse(error.sanitizedDiagnostic().contains("secret"))
            assertFalse(error.sanitizedDiagnostic().contains("hidden"))
        }
    }

    @Test fun localizedSummaryDoesNotRepeatTheStableCode() {
        val error = AppError(AppErrorCode.CRON_ACTION_FAILED, retryable = true)
        assertFalse(error.localizedSummary(AppLanguage.ZH).contains("HR-CRON-003"))
        assertEquals(1, Regex("HR-CRON-003").findAll(error.localizedMessage(AppLanguage.ZH)).count())
    }

    @Test fun gallery_failures_have_bilingual_codes_and_retryability() {
        val cases = listOf(
            AppError(AppErrorCode.GALLERY_READ_FAILED, retryable = true),
            AppError(AppErrorCode.GALLERY_PERMISSION_REQUIRED, retryable = true),
        )
        cases.forEach { error ->
            val zh = error.localizedMessage(AppLanguage.ZH)
            val en = error.localizedMessage(AppLanguage.EN)
            assertTrue(zh.contains(error.code.value))
            assertTrue(en.contains(error.code.value))
            assertTrue(zh != en)
            assertTrue(error.retryable)
            assertFalse(error.sanitizedDiagnostic().contains("/Users/"))
        }
    }
    @Test fun identityCodesHaveBilingualCopyAndKeepTheirCode() {
        val photo = AppError(AppErrorCode.AVATAR_PHOTO_FAILED, retryable = true)
        val save = AppError(AppErrorCode.PROFILE_IDENTITY_SAVE_FAILED, retryable = true)
        assertTrue(photo.localizedMessage(AppLanguage.ZH).let { it.contains("照片") && it.endsWith("(HR-MEDIA-002)") })
        assertTrue(photo.localizedMessage(AppLanguage.EN).let { it.contains("photo") && it.endsWith("(HR-MEDIA-002)") })
        assertTrue(save.localizedMessage(AppLanguage.ZH).let { it.contains("身份设置") && it.endsWith("(HR-STORE-001)") })
        assertTrue(save.localizedMessage(AppLanguage.EN).let { it.contains("profile settings") && it.endsWith("(HR-STORE-001)") })
        assertTrue(photo.retryable && save.retryable)
        assertTrue(photo.sanitizedDiagnostic().contains("HR-MEDIA-002"))
    }

    // HR-NOTIF-002: FCM registration failed (HG-94). Retryable, bilingual, and the token never
    // reaches diagnostics even if a cause quoted it.
    @Test fun pushRegistrationFailureHasBilingualCopyIsRetryableAndHidesTheToken() {
        val error = AppError(
            AppErrorCode.PUSH_REGISTRATION_FAILED,
            retryable = true,
            technicalCause = "stage=register token=fcm-secret-token HTTP 500",
            stage = "push_registration",
        )
        assertEquals("HR-NOTIF-002", error.code.value)
        assertEquals(AppErrorCode.PUSH_REGISTRATION_FAILED, AppErrorCode.fromValue("HR-NOTIF-002"))
        assertEquals("实时推送注册失败，暂用定时同步，请重试。", error.localizedSummary(AppLanguage.ZH))
        assertEquals(
            "Real-time push registration failed; using periodic sync for now. Retry.",
            error.localizedSummary(AppLanguage.EN),
        )
        assertTrue(error.localizedMessage(AppLanguage.ZH).endsWith("(HR-NOTIF-002)"))
        assertTrue(error.localizedMessage(AppLanguage.EN).endsWith("(HR-NOTIF-002)"))
        assertTrue(error.retryable)
        val diagnostic = error.sanitizedDiagnostic()
        assertTrue(diagnostic.contains("HR-NOTIF-002"))
        assertFalse(diagnostic.contains("fcm-secret-token"))
    }

    // HR-SEARCH-001: gateway message search failed. Retryable, bilingual, code kept.
    @Test fun searchFailureHasBilingualCopyAndIsRetryable() {
        val error = AppError(AppErrorCode.SEARCH_FAILED, retryable = true, technicalCause = "HTTP 502 token=abc")
        assertTrue(error.localizedMessage(AppLanguage.ZH).let { it.contains("消息搜索失败") && it.endsWith("(HR-SEARCH-001)") })
        assertTrue(error.localizedMessage(AppLanguage.EN).let { it.contains("Message search failed") && it.endsWith("(HR-SEARCH-001)") })
        assertTrue(error.retryable)
        assertEquals("SEARCH-001", AppErrorCode.SEARCH_FAILED.compact)
        val diagnostic = error.sanitizedDiagnostic()
        assertTrue(diagnostic.contains("HR-SEARCH-001"))
        assertFalse(diagnostic.contains("abc"))
    }

    /**
     * HR-CONN-003 has been registered in docs/ERROR_HANDLING.md the whole time and had no producer
     * in the client. HG-42 is what that cost: every RPC blocked on the readiness gate surfaced as
     * a generic "message send failed", pointing the user at their message when the thing that had
     * failed was the connection.
     */
    @Test fun aHandshakeTimeoutHasItsOwnBilingualCopyAndIsRetryable() {
        val error = AppError(
            AppErrorCode.HANDSHAKE_TIMEOUT,
            retryable = true,
            stage = "prompt_submit",
            technicalCause = "gateway readiness timeout token=xyz",
        )
        assertEquals("HR-CONN-003", AppErrorCode.HANDSHAKE_TIMEOUT.value)
        assertTrue(error.localizedMessage(AppLanguage.ZH).let { it.contains("握手超时") && it.endsWith("(HR-CONN-003)") })
        assertTrue(
            error.localizedMessage(AppLanguage.EN)
                .let { it.contains("handshake timed out") && it.endsWith("(HR-CONN-003)") },
        )
        assertTrue(error.retryable)
        val diagnostic = error.sanitizedDiagnostic()
        assertTrue(diagnostic.contains("HR-CONN-003"))
        assertFalse(diagnostic.contains("xyz"))
    }

    /**
     * HR-COMPAT-001..003: the Connector's contract check against the Mac's own Hermes. Bilingual,
     * each with its own copy, and never retryable — only updating Hermes or the app changes them.
     */
    @Test fun hermesContractCodesAreBilingualDistinctAndNotRetryable() {
        val cases = mapOf(
            AppErrorCode.HERMES_INCOMPATIBLE to ("HR-COMPAT-001" to "不兼容"),
            AppErrorCode.HERMES_FEATURES_MISSING to ("HR-COMPAT-002" to "缺少部分接口"),
            AppErrorCode.HERMES_BELOW_MINIMUM to ("HR-COMPAT-003" to "最低版本"),
        )
        val english = mutableSetOf<String>()
        cases.forEach { (code, expected) ->
            val (value, zhFragment) = expected
            assertEquals(value, code.value)
            val error = AppError(code, retryable = false, technicalCause = "missing=GET /api/x token=abc")
            val zh = error.localizedMessage(AppLanguage.ZH)
            val en = error.localizedMessage(AppLanguage.EN)
            assertTrue(zh, zh.contains(zhFragment) && zh.endsWith("($value)"))
            assertTrue(en, en.contains("Hermes") && en.endsWith("($value)"))
            english += en
            assertEquals(code, AppErrorCode.fromValue(value))
            assertFalse(error.sanitizedDiagnostic().contains("abc"))
        }
        assertEquals(3, english.size)
        assertEquals("COMPAT-001", AppErrorCode.HERMES_INCOMPATIBLE.compact)
    }

    @Test fun diagnosticsKeepTheCodeAndRedactSecrets() {
        val diagnostic = AppError(
            code = AppErrorCode.CONNECTION_FAILED,
            retryable = true,
            stage = "gateway_ready",
            technicalCause = "token=secret cookie:abc ticket=xyz url?signature=hidden&safe=1",
        ).sanitizedDiagnostic()

        assertTrue(diagnostic.contains("HR-CONN-002"))
        assertTrue(diagnostic.contains("gateway_ready"))
        assertTrue(diagnostic.contains("<redacted>"))
        assertFalse(diagnostic.contains("secret"))
        assertFalse(diagnostic.contains("abc"))
        assertFalse(diagnostic.contains("hidden"))
    }
}
