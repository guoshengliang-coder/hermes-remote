package com.hermes.client.data.network

import com.hermes.client.data.diagnostics.DebugLog
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener

/** Local categories only. Never retain a request, peer address, response body or exception message. */
internal class ConnectionTrace private constructor(private val operation: String) : EventListener() {
    private val start = System.nanoTime()
    private var stage = "start"
    private var acquired = "unknown"
    private var connected = false
    private var status = 0

    override fun dnsStart(call: Call, domainName: String) { stage = "dns" }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        stage = "tcp"
        connected = true
    }
    override fun secureConnectStart(call: Call) { stage = "tls" }
    override fun connectionAcquired(call: Call, connection: Connection) {
        acquired = if (connected) "dialed" else "reused"
        stage = "http"
    }
    override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
        status = response.code
        stage = "response"
    }
    override fun callFailed(call: Call, ioe: IOException) = record(ioe.javaClass.simpleName)
    override fun callEnd(call: Call) {
        if (operation != "status" || status !in 200..299) record("complete")
    }

    internal fun summary(result: String) =
        "operation=$operation stage=$stage connection=$acquired http=$status result=$result " +
            "elapsedMs=${(System.nanoTime() - start) / 1_000_000} net=${NetworkTransports.current()}"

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
                else -> return NONE
            }
            return ConnectionTrace(name)
        }
    }
}
