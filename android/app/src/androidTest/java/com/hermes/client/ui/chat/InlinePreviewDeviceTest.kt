package com.hermes.client.ui.chat

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hermes.client.domain.PreviewDirective
import com.hermes.client.ui.theme.HermesTheme
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InlinePreviewDeviceTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun allTwelveMonthsFitInsideTheInlineViewport() {
        activity.scenario.onActivity { activity ->
            activity.setContent {
                HermesTheme {
                    val scope = rememberCoroutineScope()
                    val host = remember {
                        InlinePreviewHost(scope, {
                            (1..12).joinToString("") { """<div style="height:125px">Month $it</div>""" }
                        }, { "/" }, {}, {}, {}, {})
                    }
                    CompositionLocalProvider(LocalInlinePreviewHost provides host) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            InlinePreviewBlock(PreviewDirective("/months.html", 1200), "months", false)
                        }
                    }
                }
            }
        }
        await("the last month fits without scrolling inside the WebView") {
            val result = ArrayBlockingQueue<String>(1)
            activity.scenario.onActivity { activity ->
                findWebView(activity.window.decorView)?.evaluateJavascript(
                    """document.querySelectorAll('div').length === 12 &&
                       document.querySelector('div:last-of-type').getBoundingClientRect().bottom <= innerHeight + 1""",
                ) { result.offer(it ?: "false") }
            }
            result.poll(500, TimeUnit.MILLISECONDS) == "true"
        }
    }

    @Test fun widePreviewScrollsHorizontallyWithoutStealingPageClicksOrChatScroll() {
        var cardBounds = androidx.compose.ui.geometry.Rect.Zero
        val expansions = AtomicInteger()
        var chatScroll = { 0 }
        activity.scenario.onActivity { activity ->
            activity.setContent {
                HermesTheme {
                    val scope = rememberCoroutineScope()
                    val scroll = rememberScrollState()
                    chatScroll = { scroll.value }
                    val host = remember {
                        InlinePreviewHost(
                            scope = scope,
                            fetch = {
                                """<style>body{min-height:100vh}</style><main style="min-height:100vh"><div id="chart" style="height:70px;touch-action:none">Day</div>
                                <script>
                                    const chart = document.getElementById('chart');
                                    for (const type of ['pointermove', 'touchmove']) {
                                        chart.addEventListener(type, e => {
                                            const x = (e.touches ? e.touches[0] : e).clientX;
                                            const day = 1 + Math.floor(x * 10 / chart.clientWidth);
                                            chart.dataset[type] = day;
                                            chart.textContent = day + ' / ' + day * 2 + ' / ' + day * 3;
                                            chart.style.background = 'linear-gradient(to right, skyblue ' + day * 10 + '%, transparent 0)';
                                        });
                                    }
                                    chart.onpointerup = () => chart.dataset.ended = 'yes';
                                    chart.onclick = () => chart.dataset.clicked = 'yes';
                                </script>
                                <div id="wide" style="overflow-x:auto;width:100%;height:140px">
                                    <button id="control" style="width:1000px;height:130px;background:var(--accent)"
                                        onclick="if(event.isTrusted){this.dataset.clicks=Number(this.dataset.clicks||0)+1;
                                            setTimeout(()=>document.getElementById('details').hidden=this.dataset.clicks==='2',150)}">Wide chart</button>
                                </div><div id="details" hidden style="height:140px">Details</div></main>"""
                            },
                            cwd = { "/" },
                            open = {},
                            share = {},
                            openFullscreen = { expansions.incrementAndGet() },
                            openLink = {},
                        )
                    }
                    CompositionLocalProvider(LocalInlinePreviewHost provides host) {
                        Column(Modifier.systemBarsPadding().verticalScroll(scroll)) {
                            Box(Modifier.onGloballyPositioned { cardBounds = it.boundsInWindow() }) {
                                InlinePreviewBlock(PreviewDirective("/fixture.html"), "fixture", false)
                            }
                            Spacer(Modifier.height(1400.dp))
                        }
                    }
                }
            }
        }
        lateinit var webView: WebView
        await("layout") {
            var found: WebView? = null
            activity.scenario.onActivity { found = findWebView(it.window.decorView) }
            found?.takeIf { it.height > 100 }?.also { webView = it } != null
        }
        fun evaluate(script: String): String? {
            val values = ArrayBlockingQueue<String>(1)
            instrumentation.runOnMainSync {
                webView.evaluateJavascript(script) { values.offer(it ?: "-1") }
            }
            return values.poll(2, TimeUnit.SECONDS)
        }
        fun position() = evaluate("document.getElementById('wide')?.scrollLeft ?? -1")?.toDoubleOrNull() ?: -1.0
        fun chatPosition(): Int {
            var value = -1
            instrumentation.runOnMainSync { value = chatScroll() }
            return value
        }
        await("document") { position() == 0.0 }
        val leftTop = IntArray(2)
        var width = 0
        var height = 0
        instrumentation.runOnMainSync {
            webView.getLocationInWindow(leftTop)
            val inset = (12 * webView.resources.displayMetrics.density).roundToInt()
            assertEquals(inset, leftTop[0] - cardBounds.left.roundToInt())
            assertEquals(inset, cardBounds.right.roundToInt() - leftTop[0] - webView.width)
            webView.getLocationOnScreen(leftTop)
            width = webView.width
            height = webView.height
        }
        assertTrue("The chart starts at 210dp", kotlin.math.abs(height / webView.resources.displayMetrics.density - 210) <= 2)
        val x = leftTop[0] + width * 0.8f
        val y = leftTop[1] + height * 0.65f
        val chartY = leftTop[1] + height * 0.15f
        gesture(x, chartY, -width * 0.6f, 0f, reverse = true) { step ->
            if (step == 0) SystemClock.sleep(650)
            if (step == 12 || step == 22) {
                val range = if (step == 12) 2..3 else 7..8
                for (type in listOf("pointermove", "touchmove")) {
                    await("day changes before release at step $step via $type") {
                        evaluate("Number(chart.dataset.$type)")?.toIntOrNull() in range
                    }
                }
            }
        }
        await("chart released") { evaluate("chart.dataset.ended === 'yes'") == "true" }
        assertEquals("false", evaluate("Boolean(chart.dataset.clicked)"))
        assertEquals(0, chatPosition())
        gesture(x, y, -width * 0.6f, 0f)
        await("chart scroll") { position() > 50 }
        val maxScroll = evaluate("let w = document.getElementById('wide'); w.scrollWidth - w.clientWidth")
            ?.toDoubleOrNull() ?: error("Missing scroll width")
        repeat(3) { gesture(x, y, -width * 0.6f, 0f) }
        await("rightmost column") { position() >= maxScroll - 1 }
        assertEquals(0, chatPosition())
        fun clicks() = evaluate("Number(document.getElementById('control').dataset.clicks || 0)")?.toIntOrNull()
        assertEquals(0, expansions.get())
        assertEquals(0, clicks())
        gesture(leftTop[0] + width * 0.2f, y, width * 0.6f, 0f)
        await("reverse scroll") { position() < maxScroll - 30 }
        // Interact after the initial page measurements have finished.
        SystemClock.sleep(4_200)
        gesture(x, y, 0f, 0f)
        await("trusted page click") { clicks() == 1 }
        assertEquals(0, expansions.get())
        await("expanded details are inside the inline frame") {
            var grown = false
            instrumentation.runOnMainSync { grown = webView.height > height }
            grown
        }
        gesture(x, y, 0f, 0f)
        await("collapsed details release the viewport height") {
            var restored = false
            instrumentation.runOnMainSync { restored = webView.height == height }
            restored && clicks() == 2
        }
        var expandBounds: Rect? = null
        await("fullscreen button") {
            expandBounds = findExpand(instrumentation.uiAutomation.rootInActiveWindow)
            expandBounds != null
        }
        val bounds = checkNotNull(expandBounds)
        gesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 0f, 0f)
        await("expand") { expansions.get() == 1 }
        gesture(x, y, 0f, -height * 0.5f)
        await("chat scroll") { chatPosition() > 0 }
        assertEquals(2, clicks())
        assertEquals(1, expansions.get())
    }

    private fun findExpand(node: AccessibilityNodeInfo?): Rect? {
        if (node == null) return null
        if (node.contentDescription?.toString() in listOf("全屏查看", "Open full screen")) {
            var target: AccessibilityNodeInfo? = node
            while (target?.isClickable == false) target = target.parent
            return target?.let { action -> Rect().also(action::getBoundsInScreen) }
        }
        for (index in 0 until node.childCount) findExpand(node.getChild(index))?.let { return it }
        return null
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun gesture(x: Float, y: Float, dx: Float, dy: Float,
                        reverse: Boolean = false, afterStep: (Int) -> Unit = {}) {
        val start = SystemClock.uptimeMillis()
        val end = if (reverse) 24 else 12
        for (step in 0..end) {
            if (dx == 0f && dy == 0f && step in 1..11) continue
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                end -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val offset = if (step > 12) 24 - step else step
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x + dx * offset / 12, y + dy * offset / 12, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
            afterStep(step)
            SystemClock.sleep(18)
        }
    }

    private fun await(label: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            SystemClock.sleep(50)
        }
        assertTrue(label, predicate())
    }
}
