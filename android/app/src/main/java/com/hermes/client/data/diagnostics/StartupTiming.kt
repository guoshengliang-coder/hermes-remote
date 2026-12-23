package com.hermes.client.data.diagnostics
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class StartupTiming : AbstractCoroutineContextElement(Key) {
    val id = ids.incrementAndGet()
    private val start = System.nanoTime()

    fun mark(stage: String, outcome: String) {
        DebugLog.log("startup-timing") {
            "attempt=$id stage=$stage result=$outcome elapsedMs=${(System.nanoTime() - start) / 1_000_000}"
        }
    }

    companion object Key : CoroutineContext.Key<StartupTiming> {
        private val ids = AtomicLong()
    }
}
