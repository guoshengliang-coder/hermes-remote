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
    private val token = "0".repeat(64) + "." + draft.operation.replace("-", "")
    private val root = "https://reader.invalid"
    val url = "$root/s/$token"
    val data = "$root/v2/public-links/$token/"

    fun page(number: Int): JsonObject {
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
                        put("text", turn.text)
                        putJsonArray("images") { for (j in offsets[i] until offsets[i+1]) add(j) }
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
                path == url && request.isForMainFrame -> WebResourceResponse("text/html", "utf-8", assets.open("share-reader/share.html"))
                path.startsWith("$root/app/assets/") && bundle.matches(name) ->
                    WebResourceResponse(if (name.endsWith(".js")) "application/javascript" else "text/css",
                        "utf-8", assets.open("share-reader/$name"))
                path.startsWith(data) && part.startsWith("p") -> WebResourceResponse("application/json", "utf-8",
                    ByteArrayInputStream(page(part.drop(1).toInt()).toString().toByteArray()))
                path.startsWith(data) && part.startsWith("i") -> WebResourceResponse("image/jpeg", null,
                    ByteArrayInputStream(Base64.decode(pictures[part.drop(1).toInt()], Base64.NO_WRAP)))
                else -> null
            }
        }.getOrNull() ?: return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        response.responseHeaders = mapOf("Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer",
            "Content-Security-Policy" to "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'")
        return response
    }
}

@Composable
internal fun LinkPreview(draft: LinkDraft, modifier: Modifier = Modifier, onReady: (Boolean) -> Unit = {}) {
    val ready by rememberUpdatedState(onReady)
    key(draft.operation) {
        val snapshot = remember { LocalTranscript(draft) }
        AndroidView(modifier = modifier.semantics { contentDescription = draft.title }, factory = { context ->
            WebView(context).apply {
                isolateForPreview(true, 100)
                // Permit synthetic HTTPS image requests to reach the allowlisted interceptor.
                // Network loads remain blocked. Untrusted chart frames keep their stricter policy.
                settings.blockNetworkImage = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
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
                            view.evaluateJavascript("!!document.querySelector('article')") {
                                if (!gone && it == "true") ready(true)
                                else if (view.isAttachedToWindow) view.postDelayed({ checkContent() }, 250)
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
