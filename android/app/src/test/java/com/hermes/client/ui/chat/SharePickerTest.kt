package com.hermes.client.ui.chat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import com.hermes.client.domain.ChatFile
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.ui.InChinese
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
@Config(sdk = [34], qualifiers = "w390dp-h844dp-320dpi")
class SharePickerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewKeepsAllFilesWithTheirOwnMessage() {
        fun files(vararg names: String) = names.map { ChatFile(it, it) }
        val picker = SharePickerState(shareTurns(listOf(
            ChatMessage("q", Role.USER, "", files = files("a.pdf", "b.pdf")),
            ChatMessage("a", Role.ASSISTANT, "", files = files("c.pdf", "d.pdf"))
        ), false), 1)
        compose.setContent { InChinese { HermesTheme(darkTheme = false) {
            ShareTranscriptSheet(picker, {}, {}, {}, {}, {})
        } } }
        compose.onNodeWithText("选择轮次").performClick()
        compose.onNodeWithText("查看回复").performClick()
        compose.onNodeWithText("附件：a.pdf\n附件：b.pdf", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("附件：c.pdf\n附件：d.pdf").assertIsDisplayed()
    }

    @Test fun pickEditAndReturnToFormat() {
        val picker = SharePickerState(shareTurns((1..10).flatMap {
            listOf(ChatMessage("q$it", Role.USER, "第 $it 天的销售数据", timestamp = java.time.LocalDate.now().atTime(9, 5 + it * 2)
                    .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()),
                ChatMessage("a$it", Role.ASSISTANT, "回复 $it"))
        }, false), 8)
        compose.setContent { InChinese { HermesTheme(darkTheme = false) {
            ShareTranscriptSheet(picker, {}, {}, {}, {}, {})
        } } }
        fun tap(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).performClick()
        tap("选择轮次")
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        compose.onNodeWithText("下一步（0 轮）").assertIsNotEnabled()
        compose.onNodeWithText("10 轮").assertIsDisplayed()
        val time = compose.onNodeWithText("今天 09:19", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val question = compose.onNodeWithText("第 7 天的销售数据", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val action = compose.onAllNodesWithText("查看回复").fetchSemanticsNodes().single { it.boundsInRoot.top == time.top }
        assertEquals(question.left, time.left, 1f)
        assertEquals(24f, action.boundsInRoot.left - time.right, 1f)
        compose.onAllNodesWithText("查看回复").onLast().performClick()
        compose.onNodeWithText("下一步（0 轮）").assertIsNotEnabled()
        compose.onNodeWithText("收起回复").performClick()
        for (i in listOf(9, 7, 8)) tap("第 $i 天的销售数据")
        compose.onNodeWithText("下一步（3 轮）").assertIsDisplayed()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/share-picker.png")
        val seventh = compose.onNodeWithText("今天 09:19", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val actions = compose.onAllNodesWithText("查看回复")
        actions[actions.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.top == seventh.top }].performClick()
        compose.onNodeWithText("回复 7").assertIsDisplayed()
        compose.onNodeWithText("下一步（3 轮）").assertIsDisplayed()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/share-open.png")
        tap("收起回复")
        tap("下一步（3 轮）")
        compose.onNodeWithText("已选 3 轮 · 第 7–9 轮").assertIsDisplayed()
        tap("修改")
        compose.onNodeWithText("第 8 天的销售数据").performTouchInput { click(centerRight - androidx.compose.ui.geometry.Offset(24f, 0f)) }
        tap("下一步（2 轮）")
        compose.onNodeWithText("已选 2 轮 · 第 7、9 轮").assertIsDisplayed()
        assertEquals(listOf(7, 9), picker.selection!!.turns.map { it.number })
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("下一步（2 轮）").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("已选 2 轮 · 第 7、9 轮").assertIsDisplayed()
    }
}
