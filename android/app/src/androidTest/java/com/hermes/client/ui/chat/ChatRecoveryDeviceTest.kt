package com.hermes.client.ui.chat

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.client.data.auth.AccountSession
import com.hermes.client.data.network.*
import com.hermes.client.data.repository.ModelSwitchResult
import com.hermes.client.ui.localization.AppLanguage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatRecoveryDeviceTest {
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)

    @Test fun mountedOwnerSurvivesConcurrentRefreshFailureAndChatChanges() {
        val account = AccountSession(baseUrl = "https://example.test/", accountId = "a", installationId = "i",
            installationDisplayName = "", accessToken = "", accessExpiresAt = "", refreshToken = "", refreshExpiresAt = "")
        val device = mutableStateOf("one")
        val draws = LinkedBlockingQueue<String>()
        activity.scenario.onActivity { host ->
            host.setContent {
                val mac = device.value
                val key = rememberDownloadOwner(account, mac) { publish ->
                    val refresh = CompletableDeferred<Unit>()
                    refresh.completeExceptionally(java.net.SocketTimeoutException())
                    assertTrue(runCatching { refresh.await() }.isFailure)
                    publish(account.downloadOwnerKey(mac))
                }
                Text(key.orEmpty())
                SideEffect { if (key != null) draws.offer(key) }
            }
        }
        for (mac in listOf("one", "two", "one")) {
            activity.scenario.onActivity { device.value = mac }
            assertEquals("account:https://example.test#a#i#$mac", draws.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test fun simulatedRuntimeMustChangeBeforeFirstSubmitAndReentry() = runBlocking {
        val models = LiveSessionModels()
        val key = ModelTarget(1, "stored", "live", "work")
        var actual = "terra"
        val received = mutableListOf<String>()
        fun report() = models.accept(1, "live", buildJsonObject {
            put("stored_session_id", "stored")
            put("profile_name", "work")
            put("running", false)
            put("provider", "provider")
            put("model", actual)
        })
        val applied = CompletableDeferred<Unit>()
        val sender = launch(start = CoroutineStart.UNDISPATCHED) {
            verifyFirstModel(models, key, "provider", "astra", { true }, {
                applied.complete(Unit)
                ModelSwitchResult.Applied("astra", null)
            }, { fail() })
            received.add(actual)
        }
        assertFalse(applied.isCompleted)
        report()
        withTimeout(5_000) { applied.await() }
        yield()
        assertTrue(received.isEmpty())
        actual = "astra"
        report()
        withTimeout(5_000) { sender.join() }
        assertEquals(listOf("astra"), received)
        assertEquals("astra", modelChipLabel(models.current(key.copy())?.model, "", false, AppLanguage.ZH))
    }
}
