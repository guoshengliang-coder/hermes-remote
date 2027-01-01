package com.hermes.client.ui.chat

import android.content.res.AssetManager
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import kotlinx.serialization.json.*

/** Serve the real reader against a private in-memory snapshot. No bridge, network or account. */
internal class LocalTranscript(private val draft: LinkDraft) {
    private val offsets = draft.messages.runningFold(0) { n, turn -> n + turn.images.size }
    private val pictures = draft.messages.flatMap { it.images }
    private val sources = buildMap {
        draft.messages.forEachIndexed { i, turn ->
            turn.chartHtml.forEachIndexed { j, html -> if (html != null) put(offsets[i] + j, html) }
        }
    }
    // Only enable source publication after every interactive document rendered.
    // Auto-advance short previews, preserving manual pagination for very long histories.
    val readiness = """
        (() => {
          if (document.querySelector('[data-interactive=failed]')) return -1;
          if (!document.querySelector('article') || document.querySelector('[data-chart],[data-interactive]')) return 0;
          if (document.querySelectorAll('article iframe:not(.waiting)').length === ${sources.size}) return 1;
          const next = document.querySelector('footer button');
          if (!next || next.hidden) return 0;
          if (document.querySelectorAll('article').length >= 500 || next.textContent.includes('Retry')) return 2;
          const loaded = document.querySelectorAll('article').length;
          next.click();
          return loaded + 2;
        })()
    """.trimIndent()
    val frameUrl = "https://reader.invalid/app/chart-frame.html"
    private val token = "0".repeat(64) + "." + draft.operation.replace("-", "")
    private val root = "https://reader.invalid"
    val url = "$root/s/$token"
    val data = "$root/v2/public-links/$token/"

    fun page(number: Int, inlineCharts: Boolean = false): JsonObject {
        val count = draft.messages.size
        val pages = (count + 49) / 50
        require(number in 0 until pages)
        return buildJsonObject {
            put("agent", draft.agent)
            put("title", draft.title)
            put("count", count)
            put("pages", pages)
            putJsonArray("messages") {
                for (i in number * 50 until minOf(count, number * 50 + 50)) {
                    val turn = draft.messages[i]
                    addJsonObject {
                        put("role", turn.role)
                        turn.timestampMs?.let { put("timestampMs", it) }
                        put("text", turn.text)
                        putJsonArray("images") { for (j in offsets[i] until offsets[i+1]) add(j) }
                        // A WebView can suppress HTTPS images before the interceptor when offline.
                        if (inlineCharts && turn.chartOffsets.isNotEmpty()) putJsonArray("localCharts") {
                            for (j in turn.chartOffsets.indices) add(turn.images[j])
                        }
                        putJsonArray("embedded") { for (j in offsets[i] until offsets[i+1]) if (j in sources) add(j) }
                        putJsonArray("chartOffsets") { turn.chartOffsets.forEach { add(it) } }
                    }
                }
            }
        }
    }

    private val bundle = Regex("""(share|render)-[a-zA-Z0-9_-]+\.(js|css)""")
    fun serve(request: WebResourceRequest, assets: AssetManager): WebResourceResponse {
        val path = request.url.toString()
        val name = path.removePrefix("$root/app/assets/")
        val part = path.removePrefix(data)
        val response = runCatching {
            require(request.method == "GET")
            when {
                path == frameUrl && !request.isForMainFrame ->
                    WebResourceResponse("text/html", "utf-8", assets.open("share-reader/chart-frame.html"))
                path.startsWith(data) && part.startsWith("c") && !request.isForMainFrame ->
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(sources.getValue(part.drop(1).toInt()).toByteArray()))
                path == url && request.isForMainFrame -> WebResourceResponse("text/html", "utf-8", assets.open("share-reader/share.html"))
                path.startsWith("$root/app/assets/") && bundle.matches(name) ->
                    WebResourceResponse(if (name.endsWith(".js")) "application/javascript" else "text/css",
                        "utf-8", assets.open("share-reader/$name"))
                path.startsWith(data) && part.startsWith("p") -> WebResourceResponse("application/json", "utf-8",
                    ByteArrayInputStream(page(part.drop(1).toInt(), inlineCharts = true).toString().toByteArray()))
                path.startsWith(data) && part.startsWith("i") -> WebResourceResponse("image/jpeg", null,
                    ByteArrayInputStream(Base64.decode(pictures[part.drop(1).toInt()], Base64.NO_WRAP)))
                else -> null
            }
        }.getOrNull() ?: return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        response.responseHeaders = mapOf("Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer",
            "X-Content-Type-Options" to "nosniff",
            "Content-Security-Policy" to if (path == frameUrl)
                "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; form-action 'none'; base-uri 'none'; frame-ancestors 'self'"
            else "frame-src 'self'; default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; base-uri 'none'; form-action 'none'")
        return response
    }
}

@Composable
internal fun LinkPreview(draft: LinkDraft, modifier: Modifier = Modifier, onProgress: (Int) -> Unit = {}, onReady: (Boolean) -> Unit = {}) {
    val ready by rememberUpdatedState(onReady)
    val progress by rememberUpdatedState(onProgress)
    key(draft.operation) {
        val snapshot = remember { LocalTranscript(draft) }
        AndroidView(modifier = modifier.semantics { contentDescription = draft.title }, factory = { context ->
            WebView(context).apply {
                isolateForPreview(true, 100)
                // Permit synthetic HTTPS image requests to reach the allowlisted interceptor.
                // Network loads remain blocked. Untrusted chart frames keep their stricter policy.
                settings.blockNetworkImage = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        request.isForMainFrame || request.url.toString() != snapshot.frameUrl
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                        snapshot.serve(request, context.assets)
                    private var gone = false
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        gone = true
                        ready(false)
                        return true
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url != snapshot.url) return
                        fun checkContent() {
                            if (gone || !view.isAttachedToWindow) return
                            view.evaluateJavascript(snapshot.readiness) {
                                if (gone || !view.isAttachedToWindow) return@evaluateJavascript
                                when (it) {
                                    "-1" -> ready(false)
                                    "1" -> ready(true)
                                    else -> {
                                        progress(it.toIntOrNull() ?: 0)
                                        view.postDelayed({ checkContent() }, 250)
                                    }
                                }
                            }
                        }
                        view.post { checkContent() }
                    }
                }
                loadUrl(snapshot.url)
            }
        }, onRelease = { it.stopLoading(); it.destroy() })
    }
}
