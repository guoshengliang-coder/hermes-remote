package com.hermes.client.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.theme.HermesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-420dpi")
class QueuedChatBarTest {
    @get:Rule val compose = createComposeRule()

    @Test fun collapsedQueueShowsHeadAndExpandedQueueCanForceTheSecondEntry() {
        var forced: String? = null
        val entries = listOf(
            QueuedChatMessage("b", "First follow-up", emptyList()),
            QueuedChatMessage("c", "Second follow-up", emptyList()),
        )
        compose.setContent {
            HermesTheme {
                QueuedChatBar(
                    QueuedChatMessages(entries), true, "chat", AppLanguage.EN,
                    onForce = { forced = it }, onRemove = {}, onResume = {},
                )
            }
        }

        compose.onNodeWithText("First follow-up").assertIsDisplayed()
        compose.onNodeWithText("Second follow-up").assertDoesNotExist()
        compose.onNodeWithText("2 unsent", substring = true).performClick()
        compose.onNodeWithText("Second follow-up").assertIsDisplayed()
        compose.onAllNodesWithText("Send now")[1].performClick()
        compose.runOnIdle { assertEquals("c", forced) }
    }
}
