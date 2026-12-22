package com.hermes.client.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One limit per continuous background period, shared by every service start entry point. */
internal class GatewayBackgroundBudget(private val now: () -> Long) {
    private var period = 0L
    private var startedAt: Long? = null
    private val exhaustedState = MutableStateFlow(false)
    val exhausted = exhaustedState.asStateFlow()

    @Synchronized
    fun enterForeground() {
        period++
        startedAt = null
        exhaustedState.value = false
    }

    @Synchronized
    fun begin(): Long {
        if (startedAt == null) startedAt = now()
        return period
    }

    @Synchronized
    fun remainingMillis(expectedPeriod: Long): Long? {
        if (expectedPeriod != period) return null
        if (exhaustedState.value) return 0
        val start = startedAt ?: return null
        return (LIMIT_MS - (now() - start)).coerceAtLeast(0)
    }

    @Synchronized
    fun exhaust(expectedPeriod: Long) {
        if (period == expectedPeriod) exhaustedState.value = true
    }

    companion object {
        internal const val LIMIT_MS = 5 * 60 * 60_000L
    }
}
