package com.hermes.client.ui.startup

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.hermes.client.BuildConfig
import com.hermes.client.ui.theme.HermesTheme
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.LocalAppLanguage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioural contract of the startup gate (DESIGN.md §5.11). The clock is driven manually: the
 * progress highlight is an infinite transition, which never lets an auto-advancing clock go idle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class StartupScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = mutableStateOf<StartupUiState>(StartupUiState.Hidden)
    private val language = mutableStateOf(AppLanguage.ZH)
    private var retries = 0

    private fun show(initial: StartupUiState, dark: Boolean = false) {
        state.value = initial
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalAppLanguage provides language.value) {
                HermesTheme(darkTheme = dark) {
                    StartupScreen(state = state.value, onRetry = { retries++ }, onOpenConnectionSettings = {})
                }
            }
        }
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private val progressBar = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test fun statusStaysHiddenUntilTheRevealDelay() {
        show(StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.NETWORK))
        advance(STATUS_REVEAL_DELAY_MS - 100)
        compose.onNodeWithText("正在连接").assertDoesNotExist()
        compose.onNode(progressBar).assertDoesNotExist()

        advance(500)
        compose.onNodeWithText("正在连接").assertIsDisplayed()
        compose.onNode(progressBar).assertIsDisplayed()
    }

    @Test fun readyBeforeTheRevealDelayNeverShowsStatus() {
        show(StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.CONFIGURATION))
        advance(300)
        state.value = StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.READY)
        advance(1_500)
        compose.onNodeWithText("连接就绪").assertDoesNotExist()
        compose.onNodeWithText("正在连接").assertDoesNotExist()
    }

    @Test fun earlyPhasesKeepOneLineAndLaterPhasesChangeIt() {
        show(StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.NETWORK))
        advance(1_200)
        compose.onNodeWithText("正在连接").assertIsDisplayed()

        state.value = StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.AUTHENTICATION)
        advance(400)
        compose.onAllNodesWithText("正在连接").onFirst().assertIsDisplayed()
        compose.onNodeWithText("正在验证连接凭据").assertDoesNotExist()

        state.value = StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.INITIAL_DATA)
        advance(400)
        compose.onAllNodesWithText("正在准备会话").onFirst().assertIsDisplayed()
    }

    @Test fun failureShowsCodeOnItsOwnLineHidesProgressAndRetries() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.CONNECTOR_OFFLINE))
        advance(600)
        compose.onNodeWithText("手机能连上服务，但你电脑上的 Hermes Go 没有连接，请在电脑上打开它。").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-005").assertIsDisplayed()
        compose.onNode(progressBar).assertDoesNotExist()

        compose.onNodeWithText("重新连接").performClick()
        assertEquals(1, retries)
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun secureFailureOffersNetworkSwitchAndRetry() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.SECURE_CONNECTION_FAILED), dark = true)
        advance(600)
        compose.onNodeWithText("无法建立安全连接，请切换 Wi-Fi 或移动网络后重试。").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-012").assertIsDisplayed()
        compose.onRoot().captureRoboImage("/tmp/hg284-startup.png")
        compose.onNodeWithText("重新连接").performClick()
        assertEquals(1, retries)
    }

    @Test fun addressFailureUsesPlainCopyWithItsStableCode() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.ADDRESS_NOT_FOUND))
        advance(600)
        compose.onNodeWithText("手机解析不了服务地址，请切换 Wi-Fi 或移动网络后重试。").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-008").assertIsDisplayed()
    }

    @Test fun serviceFailureUsesPlainCopyWithItsStableCode() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.SERVICE_UNAVAILABLE))
        advance(600)
        compose.onNodeWithText("服务地址能访问，但 Relay 没有正常响应，请稍后重试。").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-010").assertIsDisplayed()
    }

    @Test fun fluctuatingFailureUsesPlainCopyWithItsStableCode() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.CONNECTION_FLAPPING))
        advance(600)
        compose.onNodeWithText("连接时好时坏，暂时无法判断是哪一端的问题。应用已自动重试，请稍后再试。").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-011").assertIsDisplayed()
    }

    @Test fun englishConnectionErrorFitsOnTheStartupScreen() {
        language.value = AppLanguage.EN
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.CONNECTION_TIMEOUT))
        advance(600)
        compose.onNodeWithText("Couldn't reach the service. Switch Wi-Fi or mobile data and retry.").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-009").assertIsDisplayed()
    }

    @Test fun retryProgressIsVisibleAfterTheRevealDelay() {
        show(StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.AUTHENTICATION, retryAttempt = 1))
        advance(1_200)
        compose.onNodeWithText("正在重新连接（第 1/2 次）").assertIsDisplayed()
        state.value = StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.AUTHENTICATION, retryAttempt = 2)
        advance(400)
        compose.onNodeWithText("正在重新连接（第 2/2 次）").assertIsDisplayed()
    }

    @Test fun exhaustedRetryReplacesTheLoadingLineWithItsFailure() {
        show(StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.AUTHENTICATION, retryAttempt = 2))
        advance(1_200)
        state.value = StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.ADDRESS_NOT_FOUND)
        advance(600)
        compose.onNodeWithText("手机解析不了服务地址，请切换 Wi-Fi 或移动网络后重试。").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-008").assertIsDisplayed()
    }

    @Test fun accountRateLimitKeepsItsLocalizedStableCode() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.ACCOUNT_RATE_LIMITED))
        advance(600)
        compose.onNodeWithText("登录请求过于频繁，请稍候再试。").assertIsDisplayed()
        compose.onNodeWithText("HR-AUTH-007").assertIsDisplayed()
    }

    @Test fun disabledAccountKeepsItsLocalizedStableCode() {
        show(StartupUiState.Failed(StartupReason.COLD_START, StartupFailure.ACCOUNT_UNAVAILABLE))
        advance(600)
        compose.onNodeWithText("此 Hermes GO 账号当前不可用，请联系支持。").assertIsDisplayed()
        compose.onNodeWithText("HR-ACCOUNT-001").assertIsDisplayed()
    }

    @Test fun versionLineNamesVersionAndChannel() {
        show(StartupUiState.Loading(StartupReason.COLD_START, StartupPhase.NETWORK), dark = true)
        advance(600)
        compose.onNodeWithText("${BuildConfig.VERSION_NAME} · DEBUG").assertIsDisplayed()
    }

    @Test fun hiddenStateRendersNothing() {
        show(StartupUiState.Hidden)
        advance(600)
        compose.onNodeWithText("HERMES GO").assertDoesNotExist()
    }

    // DESIGN.md §5.11: a warm reconnect recovers silently. The conversation keeps the screen with
    // the content it already committed; throwing the gate over it on every self-healing socket
    // blip read as "the app went back to the launch screen".
    @Test fun warmReconnectRecoversWithoutCoveringTheScreen() {
        show(StartupUiState.Loading(StartupReason.CONNECTION_RECOVERY, StartupPhase.CONNECTION))
        advance(STATUS_REVEAL_DELAY_MS + 900)
        compose.onNodeWithText("HERMES GO").assertDoesNotExist()
        compose.onNodeWithText("正在恢复连接").assertDoesNotExist()
    }

    // …but a recovery that actually FAILED still owns the screen: it carries the error code and
    // the only two actions that can fix it.
    @Test fun warmReconnectFailureStillOwnsTheScreen() {
        show(StartupUiState.Failed(StartupReason.CONNECTION_RECOVERY, StartupFailure.CONNECTION_FAILED))
        advance(600)
        compose.onNodeWithText("HERMES GO").assertIsDisplayed()
        compose.onNodeWithText("HR-CONN-002").assertIsDisplayed()
        compose.onNodeWithText("重新连接").assertIsDisplayed()
    }
}
