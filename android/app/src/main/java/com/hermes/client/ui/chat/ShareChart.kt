package com.hermes.client.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import android.view.View.MeasureSpec
import android.webkit.WebView
import androidx.compose.ui.graphics.Color
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.*

/** Only pixels leave the isolated HTML frame. Never grant author JS access to the draft. */
internal suspend fun captureShareChart(context: Context, html: String): String {
    val bitmap = requireNotNull(withTimeoutOrNull(12_000L) {
        withContext(Dispatchers.Main) {
            val frame = WebView(context)
            val ready = CompletableDeferred<Boolean>()
            val token = UUID.randomUUID().toString()
            val theme = PreviewTheme(false, Color(0xff202326), Color(0xff616974),
                Color(0xff004ac6), Color(0xff34393e), Color(0xfff0efe9))
            val width = (480 * context.resources.displayMetrics.density).toInt().coerceIn(480, 2048)
            fun layout(height: Int) {
                frame.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                frame.layout(0, 0, width, height)
            }
            try {
                frame.isolateForPreview(false, 100)
                frame.webViewClient = PreviewWebViewClient(token,
                    inlinePreviewDocument(html, previewThemePrelude(theme)).toByteArray(), false,
                    { ready.complete(true) }, { ready.complete(false) }, {})
                layout(width * 2 / 3)
                frame.loadUrl("https://$PREVIEW_HOST/$token")
                check(ready.await())
                delay(500)
                val measured = CompletableDeferred<Double?>()
                frame.evaluateJavascript(PREVIEW_MEASURE_SCRIPT) { measured.complete(it.toDoubleOrNull()) }
                val height = kotlin.math.ceil(requireNotNull(measured.await()) * context.resources.displayMetrics.density).toInt()
                require(height in 1..8192 && height * width <= 12_000_000)
                layout(height)
                delay(450)
                val scale = minOf(1f, 2048f / height)
                val image = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.drawColor(android.graphics.Color.WHITE)
                canvas.scale(scale, scale)
                frame.draw(canvas)
                image
            } finally {
                frame.stopLoading()
                frame.destroy()
            }
        }
    })
    return try {
        val first = bitmap.getPixel(0, 0)
        require((0 until bitmap.height step 4).any { y ->
            (0 until bitmap.width step 4).any { x -> bitmap.getPixel(x, y) != first }
        })
        val bytes = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, bytes))
        require(bytes.size() <= 3 * 1024 * 1024)
        Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    } finally { bitmap.recycle() }
}
