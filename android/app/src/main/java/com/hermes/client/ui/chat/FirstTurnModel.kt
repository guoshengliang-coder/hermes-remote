package com.hermes.client.ui.chat

import com.hermes.client.data.network.LiveSessionModels
import com.hermes.client.data.network.ModelTarget
import com.hermes.client.data.repository.ModelSwitchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal class UnverifiedModel : Exception("First model unverified")

// Only the runtime's own idle frame is evidence that asynchronous construction finished.
// config.set alone can succeed while the default agent is still being built.
internal suspend fun verifyFirstModel(
    liveModels: LiveSessionModels, target: ModelTarget, provider: String, model: String,
    current: () -> Boolean, switch: suspend () -> ModelSwitchResult, confirm: () -> Unit,
) {
    try {
        val verified = withTimeoutOrNull(15_000L) {
            val live = liveModels.awaitIdle(target, null, null)
            if (!current()) throw UnverifiedModel()
            if (!live.matches(model, provider)) {
                when (val reply = switch()) {
                    ModelSwitchResult.ConfirmationRequired -> {
                        if (current()) confirm()
                        throw UnverifiedModel()
                    }
                    ModelSwitchResult.Deferred -> throw UnverifiedModel()
                    is ModelSwitchResult.Applied -> if (reply.model != model) throw UnverifiedModel()
                }
                liveModels.awaitIdle(target, model, provider)
            }
            current()
        }
        if (verified != true) throw UnverifiedModel()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        throw UnverifiedModel()
    }
}
