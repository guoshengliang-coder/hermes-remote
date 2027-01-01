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
    @Test fun timestampsStayWithMessagesAndGroupByLocalDay() {
        val today = java.time.LocalDate.now()
        fun at(day: java.time.LocalDate, hour: Int, minute: Int) =
            day.atTime(hour, minute).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val rows = listOf(
            ChatMessage("q1", Role.USER, "这几天的情况如何？", timestamp = at(today.minusDays(1), 23, 58)),
            ChatMessage("a1", Role.ASSISTANT, "起风这几天仍在亏损，但单日亏损已经明显收窄。", timestamp = at(today.minusDays(1), 23, 59)),
            ChatMessage("q2", Role.USER, "昨天的数据已经出齐了吗？", timestamp = at(today, 0, 1)),
            ChatMessage("a2", Role.ASSISTANT, "还没有。建议等今天 15 点的批次完成后再复核。", timestamp = at(today, 0, 2)),
            ChatMessage("q3", Role.USER, "帮我对比一下 27 日和 28 日。", timestamp = at(today, 9, 8)),
            ChatMessage("a3", Role.ASSISTANT, "28 日比 27 日少亏了 1.12 万元。", timestamp = at(today, 9, 9)),
        )
        compose.setContent {
            CompositionLocalProvider(LocalAppLanguage provides AppLanguage.ZH) {
                HermesTheme(darkTheme = false) {
                    androidx.compose.material3.Surface {
                        ChatMessageList(state = ChatUiState(messages = rows, historyLoaded = true), sessionId = "time")
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("今天 ·", substring = true).assertCountEquals(1)
        compose.onAllNodesWithText("昨天 ·", substring = true).assertCountEquals(1)
        listOf("23:58", "23:59", "00:01", "00:02", "09:08", "09:09").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
        compose.onRoot().captureRoboImage("build/outputs/time-chat.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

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
