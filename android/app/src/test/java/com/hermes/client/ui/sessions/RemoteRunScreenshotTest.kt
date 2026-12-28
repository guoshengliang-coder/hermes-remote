package com.hermes.client.ui.sessions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsNotEnabled
import com.hermes.client.ui.chat.RemoteStopIndicator
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.hermes.client.domain.Session
import com.hermes.client.ui.theme.HermesTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

import com.hermes.client.data.progress.SessionRuntime
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.ui.chat.ChatUiState
import com.hermes.client.ui.chat.RemoteRunLabel
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.LocalAppLanguage

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-notnight-420dpi")
@OptIn(ExperimentalRoborazziApi::class)
class RemoteRunScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun verify(language: AppLanguage, dark: Boolean, label: String) {
        compose.setContent {
            HermesTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, 1.3f),
                    LocalAppLanguage provides language,
                ) {
                    Surface {
                        Column(Modifier.width(360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            SessionRow(
                                session = Session("s", "Analysis", "model", null, 1, "personal"),
                                runtime = SessionRuntime(SessionRuntimeKey("personal", "s", null),
                                    chat = ChatUiState.empty().copy(remoteRunning = true)),
                                isPinned = false, defaultProjectPath = null, onMoveToProject = {},
                                onOpen = {}, onTogglePin = {}, onRename = { null }, onArchive = { null }, onDelete = { null },
                            )
                            RemoteRunLabel(language)
                            androidx.compose.foundation.layout.Row(Modifier.align(Alignment.End)) { RemoteStopIndicator(language) }
                        }
                    }
                }
            }
        }
        val stop = if (language == AppLanguage.ZH) "请在电脑端停止" else "Stop on your computer"
        compose.onAllNodesWithText(label, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText("$label · $stop").assertCountEquals(1)
        compose.onNodeWithContentDescription(stop).assertIsNotEnabled()
        compose.onNodeWithTag("run-spinner").assertIsDisplayed()
        val target = File("build/outputs/hg291/$language.png")
        target.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(target.absolutePath,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test fun light() = verify(AppLanguage.ZH, false, "会话运行中")
    @Test fun dark() = verify(AppLanguage.EN, true, "Conversation running")
}
