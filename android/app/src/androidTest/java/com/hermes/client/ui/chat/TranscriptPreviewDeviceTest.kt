package com.hermes.client.ui.chat

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TranscriptPreviewDeviceTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)

    private fun findReader(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findReader(view.getChildAt(it)) }
        else -> null
    }

    @Test fun privateChartRendersInsideOfflineReader() {
        val picture = runBlocking {
            captureShareChart(InstrumentationRegistry.getInstrumentation().targetContext,
                """<div style="height:80px;background:#135ebc;width:55%">23%</div>""")
        }
        val result = ArrayBlockingQueue<String>(1)
        val draft = LinkDraft("报告", "private-device",
            List(50) { PublicTurn("user", "前文", emptyList()) } + listOf(PublicTurn("assistant", "**前**后", listOf(picture), listOf(5), listOf("<button>23%</button>"))), "小雪")
        activity.scenario.onActivity { screen ->
            screen.setContent {
                LinkPreview(draft, Modifier.fillMaxSize()) {
                    if (it) {
                        val view = requireNotNull(findReader(screen.window.decorView))
                        fun inspect(tries: Int) {
                            view.evaluateJavascript("""document.title === '报告' &&
                            !!document.querySelector('article>p>strong') &&
                            !!document.querySelector('article>p+button+iframe:not(.waiting)+button+p') &&
                            document.querySelector('article img')?.complete &&
                            document.querySelector('article img')?.naturalWidth > 0 &&
                            !document.body.innerText.includes('private-device')""") { value ->
                                if (value == "true" || tries == 0) result.offer(value)
                                else view.postDelayed({ inspect(tries - 1) }, 100)
                            }
                        }
                        inspect(60)
                    }
                }
            }
        }
        assertEquals("true", result.poll(15, TimeUnit.SECONDS))
    }
}
