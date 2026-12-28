package com.hermes.client.ui.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Golden renders of the assistant markdown body (DESIGN.md §5.4). These exist so a change to the
 * spacing/type scale is visible in review instead of only on a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp-420dpi")
class MarkdownTypographyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val general = """
把主要问题分成三类，下面逐条说明。第一段正文用来观察段落之间的间距是否足够。

## 一、间距问题

段落文字在这里继续，用来对照标题上方与下方的留白。

1. **列表项一** 这是一条比较长的列表内容，用来观察换行之后的行距，以及与下一条之间的间隔是否足够。
2. **列表项二** 第二条同样是长文本，如果两条之间没有明显的空白，读起来就会变成一堵信息墙。
3. **列表项三** 第三条收尾。

- 无序项一，同样需要检查间隔
- 无序项二
  - 嵌套项，检查缩进层级
  - 嵌套项二

### 二、链接与行内元素

正文中的链接 [Hermes 文档](https://example.com/docs) 有外链图标，[PR #465](https://github.com/example/project/pull/465) 有 GitHub 标记，另外还有 `inline code` 与 **加粗** 与 *斜体*。

> 引用块用来检查左侧竖线与内边距。

| 列 A | 列 B |
| --- | --- |
| 1 | 2 |

```kotlin
fun main() { println("hi") }
```

最后一段正文，用来收尾。
""".trimIndent()

    private val edgeCases = """
# H1 一级标题
正文紧跟一级标题。

#### H4 四级标题
正文紧跟四级标题，检查 h4/h5 与正文的区分度。

##### H5 五级标题
正文紧跟五级标题。

任务清单：

- [ ] 未完成的任务项
- [x] 已完成的任务项

裸链接自动识别：https://example.com/a/very/long/path/that/wraps 以及 www.example.com。

编号对齐（两位数）：

8. 第八项
9. 第九项
10. 第十项，检查两位数编号是否让文字左缘偏移

---

多层嵌套：

1. 第一层
   1. 第二层
      - 第三层
        1. 第四层

链接密集段落：见 [文档 A](https://a.example.com)、[文档 B](https://b.example.com) 和 [文档 C](https://c.example.com)。
""".trimIndent()

    /**
     * HG-25. A table whose cells carry inline icons, which is the shape the report arrived in:
     * `PR ![](…) #30332`. What the golden is for is the sizing — the icon has to sit on the text's
     * line and leave the row's height alone. The library's own placeholder rule would reserve a
     * 110dp square here, one per cell.
     */
    private val inlineIcons = """
| 提案 | 上限 |
| --- | --- |
| PR ![](https://example.com/mark.png) #30332 | 8,000 |
| PR ![](https://example.com/mark.png) #101505 | 6,000 |

正文里的图标 ![](https://example.com/mark.png) 也一样贴着这一行，后面继续写字。
""".trimIndent()

    @Test
    @Config(qualifiers = "w676dp-h1400dp-320dpi")
    fun wideReading() {
        shot("markdown-reading-wide", """
## 目前的完成情况

分两个阶段。

**第一阶段：视觉定稿**

确认图表样式，检查明暗主题与文字层级。

**第二阶段：组件化**

将确认后的视觉标准落实到常用图表。

| 能力 | 当前状态 |
| --- | --- |
| 图表设计基本规范 | 已建立 |
| 内嵌尺寸与滚动控制 | 已改善 |
| 自动化视觉验收 | 测试尚未完全固化 |

~~~kotlin
val total = listOf(12, 34).sum()
~~~

| 日期 | 数量 | 收入 | 成本 | 毛利 | 环比 |
| --- | --- | --- | --- | --- | --- |
| 周一 | 10 | 500 | 200 | 300 | 5% |
""".trimIndent(), true)
        fun bounds(text: String) = compose.onNodeWithText(text, substring = true, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val title = bounds("第一阶段")
        val before = title.top - bounds("分两个阶段").bottom
        val after = bounds("确认图表样式").top - title.bottom
        org.junit.Assert.assertTrue("Heading must group with following prose", before > after)
        val inset = compose.density.density * 16f
        val left = title.left
        org.junit.Assert.assertEquals("Status table edge", left, bounds("能力").left - inset, 1f)
        org.junit.Assert.assertEquals("Code edge", left, bounds("kotlin").left - 12f * compose.density.density, 1f)
        org.junit.Assert.assertTrue("Six columns may extend past prose", bounds("日期").left - inset < left)
        val status = bounds("当前状态")
        val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        org.junit.Assert.assertTrue("Status column should follow the short labels", status.left / width in 0.32f..0.38f)
    }

    @Test fun narrowStatusGrid() = shot("markdown-status-grid-narrow", """
| 能力 | 当前状态 |
| --- | --- |
| 主题适配 | 已实现 |
| 自动化视觉验收 | 测试尚未完全固化，需要继续验证 |
""".trimIndent(), false)

    @Test fun general() = shot("markdown-body", general, false)
    @Test fun generalDark() = shot("markdown-body-dark", general, true)
    @Test fun edges() = shot("markdown-body-edge-cases", edgeCases, false)

    /**
     * Reading surfaces follow the system font scale (DESIGN.md §3.1). The link glyph is sized in
     * sp and the list bullet is centred on the item's measured line height, so both must grow with
     * the text here rather than staying pinned to a dp value.
     */
    @Test fun largeFont() = shot("markdown-body-large-font", general, false, fontScale = 1.5f)

    @Test fun inlineImages() = shot("markdown-body-inline-images", inlineIcons, false)

    /** Sized in sp, so an inline icon has to grow with the text beside it. */
    @Test fun inlineImagesLargeFont() =
        shot("markdown-body-inline-images-large-font", inlineIcons, false, fontScale = 1.5f)

    /**
     * A loader backed by a real file on disk, so the decode and the intrinsic-size clamp both run.
     * Deliberately not a network stub: the point of the golden is the geometry the transformer
     * produces once bytes exist.
     */
    private object FakeIcons : com.hermes.client.ui.chat.MarkdownImageLoader {
        private val file: java.io.File by lazy {
            val bitmap = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(bitmap).drawColor(android.graphics.Color.rgb(0x24, 0x29, 0x2f))
            java.io.File.createTempFile("hermes-inline-icon", ".png").apply {
                outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                deleteOnExit()
            }
        }

        override fun cached(url: String): java.io.File = file
        override suspend fun load(url: String): java.io.File = file
    }

    private fun shot(name: String, text: String, dark: Boolean, fontScale: Float? = null) {
        compose.setContent {
            com.hermes.client.ui.theme.HermesTheme(darkTheme = dark) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                        density.density,
                        fontScale ?: density.fontScale,
                    ),
                ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.hermes.client.ui.chat.LocalMarkdownImageLoader provides FakeIcons,
                ) {
                androidx.compose.material3.Surface {
                    com.hermes.client.ui.chat.AssistantTurn(
                        msg = com.hermes.client.domain.ChatMessage(
                            id = "a", role = com.hermes.client.domain.Role.ASSISTANT,
                            text = text, isStreaming = false,
                        ),
                        canRegenerate = false, showActions = false,
                        onRegenerate = {}, onRetryWithModel = {}, onOpenTableFullscreen = {},
                        isSpeaking = false, onReadAloud = {}, onStopReading = {},
                        onOpenImage = { _, _ -> }, onFileOpen = {}, onFileShare = {},
                    )
                }
                }
                }
            }
        }
        Thread.sleep(600)
        compose.waitForIdle()
        // A missing 1dp column divider changes much less than 1% of the image.
        val threshold = when (name) {
            "markdown-reading-wide", "markdown-status-grid-narrow" -> 0.0001f
            else -> 0.01f
        }
        compose.onRoot().captureRoboImage(
            "screenshots/$name.png",
            roborazziOptions = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = threshold)),
        )
    }
}
