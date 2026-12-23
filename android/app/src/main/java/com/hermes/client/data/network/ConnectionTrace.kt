package com.hermes.client.data.network

import com.hermes.client.data.diagnostics.DebugLog
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener

/** Local categories only. Never retain a request, peer address, response body or exception message. */
internal class ConnectionTrace private constructor(private val operation: String, private val attempt: Long?) : EventListener() {
    private val start = System.nanoTime()
    private var stage = "start"
    private var acquired = "unknown"
    private var connected = false
    private var status = 0

    private var dnsStart = 0L
    private var dnsMs: Long? = null
    private var connectStart = 0L
    private var tlsStart = 0L
    private var tlsMs: Long? = null
    private var tcpMs: Long? = null
    private var sent = 0L
    private var headers = 0L
    private var responseHeadersMs: Long? = null
    private var bodyMs: Long? = null

    private fun elapsed(since: Long) = (System.nanoTime() - since) / 1_000_000

    override fun dnsStart(call: Call, domainName: String) {
        dnsStart = System.nanoTime()
        stage = "dns"
    }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<java.net.InetAddress>) {
        dnsMs = elapsed(dnsStart)
    }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        stage = "tcp"
        connected = true
        connectStart = System.nanoTime()
    }
    override fun secureConnectStart(call: Call) {
        tcpMs = elapsed(connectStart)
        tlsStart = System.nanoTime()
        stage = "tls"
    }
    override fun secureConnectEnd(call: Call, handshake: okhttp3.Handshake?) {
        tlsMs = elapsed(tlsStart)
    }
    override fun requestHeadersEnd(call: Call, request: okhttp3.Request) {
        sent = System.nanoTime()
    }
    override fun responseBodyEnd(call: Call, byteCount: Long) {
        if (headers != 0L) bodyMs = elapsed(headers)
    }
    override fun connectionAcquired(call: Call, connection: Connection) {
        acquired = if (connected) "dialed" else "reused"
        stage = "http"
    }
    override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
        if (sent != 0L) responseHeadersMs = elapsed(sent)
        headers = System.nanoTime()
        status = response.code
        stage = "response"
    }
    override fun callFailed(call: Call, ioe: IOException) = record(ioe.javaClass.simpleName)
    override fun callEnd(call: Call) {
        if (attempt != null || operation != "status" || status !in 200..299) record("complete")
    }

    internal fun summary(result: String) =
        "operation=$operation stage=$stage connection=$acquired http=$status result=$result " +
            "elapsedMs=${elapsed(start)} net=${NetworkTransports.current()} " +
            "attempt=${attempt ?: "-"} dnsMs=${dnsMs ?: "-"} tcpMs=${tcpMs ?: "-"} tlsMs=${tlsMs ?: "-"} " +
            "responseHeadersMs=${responseHeadersMs ?: "-"} bodyMs=${bodyMs ?: "-"}"

    private fun record(result: String) {
        DebugLog.log("net") { summary(result) }
    }

    companion object : Factory {
        override fun create(call: Call): EventListener {
            val path = call.request().url.encodedPath
            val name = when {
                path == "/v2/auth/refresh" -> "refresh"
                path == "/v2/devices" || path == "/v2/connector-binding" -> "devices"
                path == "/health" -> "health"
                path == "/relay-health" -> "relay-health"
                path.endsWith("/api/status") -> "status"
                path.endsWith("/api/profiles/sessions") -> "sessions"
                else -> return NONE
            }
            return ConnectionTrace(name, call.request().tag(com.hermes.client.data.diagnostics.StartupTiming::class.java)?.id)
        }
    }
}
