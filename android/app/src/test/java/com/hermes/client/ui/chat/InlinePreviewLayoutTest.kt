package com.hermes.client.ui.chat

import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.LocalAppLanguage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.descendants
import androidx.core.view.drawToBitmap
import com.github.takahirom.roborazzi.captureRoboImage
import com.hermes.client.domain.PreviewDirective
import com.hermes.client.ui.theme.HermesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-420dpi")
class InlinePreviewLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = checkInsets(320, false, 1f)
    @Test fun narrowDarkLargeText() = checkInsets(280, true, 1.3f)

    @Test fun fullscreenLight() = checkFullscreen(false)

    @Test
    @Config(qualifiers = "w320dp-h640dp-420dpi", fontScale = 1.3f)
    fun fullscreenNarrowDarkLargeText() = checkFullscreen(true)

    @Test
    @Config(qualifiers = "w740dp-h360dp-land-420dpi")
    fun fullscreenLandscape() = checkFullscreen(false)

    private fun checkFullscreen(dark: Boolean) {
        compose.setContent {
            val scope = rememberCoroutineScope()
            val host = remember { InlinePreviewHost(scope, { "<p>Preview</p>" }, { "/" }, {}, {}, {}, {}) }
            HermesTheme(darkTheme = dark) {
                InlinePreviewFullscreenDialog("/fixture.html", host) {}
            }
        }
        val viewer = compose.onNodeWithTag("inline-preview-fullscreen")
        val bounds = viewer.fetchSemanticsNode().boundsInWindow
        val toolbar = compose.onNodeWithTag("inline-preview-toolbar").fetchSemanticsNode().boundsInWindow
        val decor = compose.runOnIdle {
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val root = dialog.window!!.decorView as ViewGroup
            val page = root.descendants.filterIsInstance<WebView>().single()
            val location = IntArray(2)
            page.getLocationInWindow(location)
            val inset = with(compose.density) { 12.dp.roundToPx() }
            assertEquals(inset, location[0] - bounds.left.toInt())
            assertEquals(inset, location[1] - toolbar.bottom.toInt())
            assertEquals(inset, bounds.right.toInt() - location[0] - page.measuredWidth)
            assertEquals(inset, bounds.bottom.toInt() - location[1] - page.measuredHeight)
            // Mark the viewport because Robolectric does not render the HTML.
            root.overlay.add(android.graphics.drawable.ColorDrawable(0xff8297ab.toInt()).apply {
                setBounds(location[0], location[1], location[0] + page.measuredWidth, location[1] + page.measuredHeight)
            })
            root.drawToBitmap()
        }
        decor.captureRoboImage("screenshots/inline-preview-fullscreen-${bounds.width.toInt()}.png")
    }

    @Test fun overflowLight() = checkOverflow(false, AppLanguage.EN, "View full content in full screen")
    @Test fun overflowDark() = checkOverflow(true, AppLanguage.ZH, "全屏查看完整内容")

    private fun checkOverflow(dark: Boolean, language: AppLanguage, label: String) {
        val size = mutableStateOf<InlinePreviewSize?>(null)
        var clicks = 0
        compose.setContent {
            HermesTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalAppLanguage provides language,
                    LocalDensity provides Density(LocalDensity.current.density, 1.3f),
                ) {
                    Surface(Modifier.width(280.dp)) {
                        PreviewOverflowAction(size.value) { clicks++ }
                    }
                }
            }
        }
        val button = compose.onNodeWithText(label)
        button.assertDoesNotExist()
        compose.runOnIdle { size.value = inlinePreviewSize(2401) }
        compose.onRoot().captureRoboImage("screenshots/inline-preview-overflow-${language.name}.png")
        button.performClick()
        compose.runOnIdle {
            assertEquals(1, clicks)
            size.value = inlinePreviewSize(2400, size.value)
        }
        button.assertDoesNotExist()
    }

    private fun checkInsets(width: Int, dark: Boolean, scale: Float) {
        lateinit var root: ViewGroup
        val viewport = mutableStateOf(Rect.Zero)
        compose.setContent {
            root = LocalView.current.rootView as ViewGroup
            val scope = rememberCoroutineScope()
            val host = remember {
                InlinePreviewHost(scope, { "<p>Preview</p>" }, { "/" }, {}, {}, {}, {}).apply {
                    // Robolectric does not run the page's height measurement script.
                    rememberHeight("fixture\u0000/fixture.html", 96)
                }
            }
            HermesTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalInlinePreviewHost provides host,
                    LocalDensity provides Density(LocalDensity.current.density, scale),
                ) {
                    Box(Modifier.width(width.dp).drawWithContent {
                        drawContent()
                        // Robolectric does not paint HTML. Highlight the measured native viewport.
                        drawRect(Color(0xff8297ab), viewport.value.topLeft, viewport.value.size)
                    }) {
                        InlinePreviewBlock(PreviewDirective("/fixture.html"), "fixture", false)
                    }
                }
            }
        }
        val card = compose.onNodeWithTag("inline-preview-fixture")
        val bounds = card.fetchSemanticsNode().boundsInWindow
        val origin = compose.onRoot().fetchSemanticsNode().boundsInWindow.topLeft
        compose.runOnIdle {
            val page = root.descendants.filterIsInstance<WebView>().single()
            val location = IntArray(2)
            page.getLocationInWindow(location)
            val inset = with(compose.density) { 12.dp.roundToPx() }
            assertEquals(inset, location[0] - bounds.left.toInt())
            assertEquals(inset, bounds.right.toInt() - location[0] - page.measuredWidth)
            val left = location[0] - origin.x
            val top = location[1] - origin.y
            viewport.value = Rect(left, top, left + page.measuredWidth, top + page.measuredHeight)
        }
        compose.onRoot().captureRoboImage("screenshots/inline-preview-$width.png")
    }
}
