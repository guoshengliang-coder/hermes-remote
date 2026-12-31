package com.hermes.client.ui.sessions

import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.data.network.connectionProbeError
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private val requestId = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

internal fun sessionListFailure(failure: Exception): AppError {
    val api = failure as? HermesApiException
    val known = connectionProbeError(api?.errorCode)
    val code = known?.code ?: when (failure) {
        is SocketTimeoutException -> AppErrorCode.CONNECTION_TIMEOUT
        is UnknownHostException -> AppErrorCode.ADDRESS_NOT_FOUND
        is InterruptedIOException, is SocketException, is EOFException -> AppErrorCode.CONNECTION_INTERRUPTED
        else -> AppErrorCode.RPC_FAILED
    }
    val cause = if (api == null) failure.javaClass.simpleName else {
        "HTTP ${api.code}" + (api.correlationId?.takeIf(requestId::matches)?.let { " requestId=$it" } ?: "")
    }
    return AppError(code, retryable = known?.retryable ?: true, technicalCause = cause, stage = "sessions_load")
}

internal typealias ListOwner = Pair<String, String?>

/** Main-thread state. Multiple foreground waiters may observe the same repository read. */
internal class SessionRefreshFeedback {
    private var owner: ListOwner? = null
    private var previous: AppErrorCode? = null
    private var notified = false
    private var lastRead: Any? = null
    private var offered = false
    private var consumed = false

    fun reset() {
        owner = null
        previous = null
        notified = false
        lastRead = null
    }

    fun shouldNotify(current: ListOwner, read: Any, code: AppErrorCode, automatic: Boolean): Boolean {
        if (owner != current) reset()
        owner = current
        if (lastRead === read) {
            // An explicit waiter can promote a suppressed first failure, never duplicate a notice.
            if (automatic || offered) return false
        } else {
            lastRead = read
            offered = false
            consumed = false
        }
        if (!automatic || code !in transient) {
            previous = null
        } else if (previous != code) {
            previous = code
            notified = false
            return false
        } else if (notified) {
            return false
        }
        offered = true
        return true
    }

    // A shared flow drops events with no visible collector. Only consumption ends the streak.
    fun consume(read: Any): Boolean {
        if (lastRead !== read || !offered || consumed) return false
        consumed = true
        notified = true
        return true
    }

    private companion object {
        val transient = setOf(
            AppErrorCode.HERMES_UNREACHABLE, AppErrorCode.CONNECTION_TIMEOUT,
            AppErrorCode.CONNECTION_INTERRUPTED, AppErrorCode.ADDRESS_NOT_FOUND,
            AppErrorCode.CONNECTOR_OFFLINE, AppErrorCode.DEVICE_OFFLINE,
            AppErrorCode.CONNECTION_FAILED, AppErrorCode.SERVICE_UNAVAILABLE,
        )
    }
}
