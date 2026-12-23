package com.hermes.client.data.network

import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTraceTest {
    @Test fun startupListHeaderTimingIncludesServerWait() {
        mockwebserver3.MockWebServer().use { server ->
            server.start()
            server.enqueue(mockwebserver3.MockResponse.Builder()
                .headersDelay(150, java.util.concurrent.TimeUnit.MILLISECONDS)
                .body("{}").build())
            lateinit var trace: ConnectionTrace
            val client = OkHttpClient.Builder().eventListenerFactory { call ->
                (ConnectionTrace.create(call) as ConnectionTrace).also { trace = it }
            }.build()
            val request = Request.Builder().url(server.url("/api/profiles/sessions?ignored=secret"))
                .tag(com.hermes.client.data.diagnostics.StartupTiming::class.java,
                    com.hermes.client.data.diagnostics.StartupTiming())
                .build()
            client.newCall(request).execute().use { it.body.string() }

            val summary = trace.summary("complete")
            val headersMs = Regex("responseHeadersMs=(\\d+)").find(summary)?.groupValues?.get(1)?.toLong()
            assertTrue(summary, headersMs != null && headersMs >= 120)
            assertFalse(summary.contains("secret"))
        }
    }

    @Test fun recordsOnlyFixedOperationAndTransportEvidence() {
        val client = OkHttpClient()
        fun call(path: String) = client.newCall(Request.Builder()
            .url("https://secret.invalid/$path?private=secret")
            .header("Authorization", "secret").build())
        val request = call("v2/auth/refresh")
        val trace = ConnectionTrace.create(request) as ConnectionTrace
        trace.dnsStart(request, "secret.invalid")
        assertTrue(trace.summary("failed").contains("stage=dns"))
        trace.secureConnectStart(request)
        val message = trace.summary("SSLHandshakeException")
        assertTrue(message.contains("operation=refresh stage=tls"))
        assertFalse(message.contains("secret"))
        assertSame(EventListener.NONE, ConnectionTrace.create(call("downloads")))
    }
}
