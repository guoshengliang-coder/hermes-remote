package com.hermes.client.ui.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.theme.HermesTheme
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ChatPresentationContinuityTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun hiddenEndShowsOneInterruptionAndKeepsPartialAnswer() {
        val rows = listOf(
            ChatMessage("u", Role.USER, "问题"),
            ChatMessage("a", Role.ASSISTANT, "已有回复"),
            ChatMessage("end", Role.ASSISTANT, "private", serverId = 3, interrupted = true, displayKind = "hidden"),
        )
        val state = mutableStateOf(ChatUiState(messages = rows.take(2), historyLoaded = true, replySync = ReplySync.CHECKING))
        compose.setContent {
            CompositionLocalProvider(LocalAppLanguage provides AppLanguage.ZH) {
                HermesTheme(darkTheme = true) {
                    androidx.compose.material3.Surface {
                        ChatMessageList(state = state.value, sessionId = "interruption")
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("top-progress-line").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithTag("top-progress-line").assertCountEquals(1)
        state.value = state.value.copy(replySync = ReplySync.INCOMPLETE)
        compose.onNodeWithText("HR-SYNC-001", substring = true).assertIsDisplayed()
        state.value = state.value.copy(messages = rows, replySync = null)
        compose.mainClock.advanceTimeBy(600)
        compose.onAllNodesWithTag("top-progress-line").assertCountEquals(0)
        compose.onNodeWithText("已有回复").assertIsDisplayed()
        compose.onAllNodesWithText("private").assertCountEquals(0)
        compose.onNodeWithText("本轮已中断 (HR-SYNC-002)").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/hg300-interrupted.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test fun completingVisibleStreamDoesNotRaiseColdOpenSkeleton() {
        val state = mutableStateOf(
            ChatUiState(
                messages = listOf(
                    ChatMessage("u1", Role.USER, "问题"),
                    ChatMessage("a1", Role.ASSISTANT, "已经显示的回答", isStreaming = true),
                ),
                isGenerating = true,
                historyLoading = true,
                historyLoaded = false,
            ),
        )
        compose.setContent {
            CompositionLocalProvider(LocalAppLanguage provides AppLanguage.ZH) {
                HermesTheme(darkTheme = false) {
                    androidx.compose.material3.Surface(Modifier) {
                        ChatMessageList(state = state.value, sessionId = "completion-continuity")
                    }
                }
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("chat-history-skeleton").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("已经显示的回答").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("已经显示的回答").assertIsDisplayed()

        state.value = state.value.copy(
            messages = state.value.messages.map {
                if (it.id == "a1") it.copy(isStreaming = false) else it
            },
            isGenerating = false,
        )
        compose.waitForIdle()

        compose.onAllNodesWithTag("chat-history-skeleton").assertCountEquals(0)
        compose.onNodeWithText("已经显示的回答").assertIsDisplayed()
    }
}
