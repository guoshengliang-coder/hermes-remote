package com.hermes.client.ui.chat

import android.content.Intent
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hermes.client.ui.InChinese
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.domain.*
import com.hermes.client.ui.localization.*
import com.hermes.client.ui.theme.HermesTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h820dp-420dpi")
class TranscriptLinksTest {
    @get:Rule val compose = createComposeRule()

    @Test fun titleRedactionPrecedesTruncationAndKeepsEmojiIntact() {
        val prefix = "a".repeat(299)
        assertEquals(prefix, publicLinkTitle(prefix + "📊"))
        assertEquals("起风近期经营情况", publicLinkTitle("起风近期经营情况"))
        assertFalse(publicLinkTitle("报告 token=hidden").contains("hidden"))
    }

    @Test fun onlyPublicContentIsSerialized() {
        val row = ChatMessage("internal", Role.ASSISTANT, "demo token=example123", thinking = "hidden")
        assertNull(publicTurn(row.copy(role = Role.SYSTEM)))
        assertNull(publicTurn(row.copy(isStreaming = true)))
        assertNull(publicTurn(row.copy(delivery = DeliveryState.FAILED)))
        val safe = requireNotNull(publicTurn(row))
        val draft = LinkDraft("title", "mac", listOf(PublicTurn("assistant", safe.text, emptyList())))
        val body = draft.payload().toString()
        assertTrue(body.contains("demo"))
        for (part in listOf("example123", "internal", "hidden", "thinking")) assertFalse(body.contains(part))
        assertEquals(draft.payload(), draft.payload())
    }

    @Test fun excludeImagesFreezesTextAndNeverLeaksOriginalUrl() {
        val raw = ChatMessage("1", Role.ASSISTANT, "见 ![图](https://example.org/image.jpg) 的说明")
        val m = requireNotNull(publicTurn(raw))
        assertEquals("https://example.org/image.jpg", m.images.single().sourceUrl)
        assertFalse(m.text.contains("https:"))
        val draft = LinkDraft("title", "mac", listOf(PublicTurn("assistant", m.text, listOf("sensitive-photo"))))
        val excluded = draft.withoutImages("[omitted]")
        assertNotEquals(draft.operation, excluded.operation)
        assertEquals(m.text + "\n\n[omitted]", excluded.messages.single().text)
        assertFalse(excluded.payload().toString().contains("sensitive-photo"))
    }

    @Test fun localizedErrorsAndDirectHandoff() {
        for (code in AppErrorCode.entries.filter { it.value.startsWith("HR-SNAPSHOT-") }) {
            val error = linkError(code)
            assertTrue(error.localizedMessage(AppLanguage.ZH).contains(code.value))
            assertNotEquals(error.localizedMessage(AppLanguage.ZH), error.localizedMessage(AppLanguage.EN))
            assertEquals(code.value.last() <= '3', error.retryable)
        }
        val url = "https://example.org/s/demo"
        val intent = transcriptSendIntent(url)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals(url, intent.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(intent.hasExtra(Intent.EXTRA_STREAM))
    }

    @Test fun hiddenBlocksCannotTriggerChartOrImageExport() {
        val hidden = "internal\n\n::preview{file=\"hidden.html\"}\n\n![photo](https://example.org/secret.png)\n\nconfidential"
        for (block in listOf("<think>$hidden</think>", "<think>$hidden",
            "-----BEGIN PRIVATE KEY-----\n$hidden\n-----END PRIVATE KEY-----")) {
            val row = ChatMessage("test", Role.ASSISTANT, "visible\n\n$block")
            assertNull(segmentPreviewDirectives(publicSource(row).text))
            val safe = requireNotNull(publicTurn(row))
            assertTrue(safe.images.isEmpty())
            assertFalse(safe.text.contains("confidential"))
            assertTrue(safe.text.contains("visible"))
        }
    }

    @Test fun previewUsesPublishedFieldsAndStableImageIndicesAcrossPages() {
        val chart = PublicTurn("assistant", "前后", listOf("chart"), listOf(1))
        val draft = LinkDraft("分析", "private-device", List(51) { chart }, "小雪")
        val snapshot = LocalTranscript(draft)
        val second = snapshot.page(1).toString()
        assertTrue(second.contains("\"agent\":\"小雪\""))
        assertTrue(second.contains("\"images\":[50]"))
        assertTrue(second.contains("\"chartOffsets\":[1]"))
        assertFalse(second.contains("private-device"))
        assertFalse(second.contains("\"chart\""))
        assertTrue(runCatching { snapshot.page(2) }.isFailure)
        val excluded = draft.withoutImages("[图片]")
        assertEquals("小雪", excluded.agent)
        assertTrue(excluded.messages.all { it.images.isEmpty() && it.chartOffsets.isEmpty() })
    }

    @Test fun publicTimeIsOptionalAndIdenticalAcrossPreviewAndPayload() {
        val turn = PublicTurn("user", "q", emptyList(), timestampMs = publicMinute(1735689659999L))
        val draft = LinkDraft("报告", "mac", listOf(turn, turn.copy(timestampMs = publicMinute(null))))
        for (json in listOf(draft.payload().toString(), LocalTranscript(draft).page(0).toString())) {
            assertEquals(1, json.split("timestampMs").size - 1)
            assertTrue(json.contains("1735689600000"))
        }
        assertNull(publicMinute(-1L))
    }

    @Test fun chartSourceRequiresConsentAndNeverAppearsInPageJson() {
        val chart = PublicTurn("assistant", "图", listOf("jpeg"), listOf(1), listOf("<svg/>"))
        val draft = LinkDraft("报告", "private", List(51) { chart })
        val safe = draft.forSharing(false)
        assertFalse(safe.payload().toString().contains("chartHtml"))
        assertFalse(draft.withoutImages("省略").payload().toString().contains("svg"))
        assertNotEquals(draft.operation, safe.operation)
        assertEquals(safe.operation, draft.forSharing(false).operation)
        assertTrue(draft.forSharing(true).payload().toString().contains("<svg/>"))
        val page = LocalTranscript(draft).page(1).toString()
        assertTrue(page.contains("\"embedded\":[50]"))
        assertFalse(page.contains("svg"))
        assertEquals("报告", transcriptSendIntent("https://example.org", "报告").getStringExtra(Intent.EXTRA_TITLE))
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        assertTrue(wechatThumbnail(context, safe.withoutImages("省略")).size in 1..32768)
    }

    @Test fun preview() = previewTheme(false)
    @Test fun darkPreview() = previewTheme(true)

    private fun previewTheme(dark: Boolean) {
        val draft = LinkDraft("项目进度", "mac", listOf(PublicTurn("user", "目前进度如何？", emptyList()),
            PublicTurn("assistant", "第一阶段已经完成。", emptyList())))
        compose.setContent {
            InChinese { HermesTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) { LinkPreview(draft, Modifier.padding(20.dp)) }
            } }
        }
        compose.onNodeWithContentDescription("项目进度").assertExists()
        if (System.getenv("HG292_PREVIEW") == "1") {
            compose.onRoot().captureRoboImage("build/outputs/link-preview-$dark.png")
        }
    }
}
