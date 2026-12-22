package com.hermes.client.data.network

import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTraceTest {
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
