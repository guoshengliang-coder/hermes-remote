package com.hermes.client.data.repository

import com.hermes.client.data.auth.AccountRoutingContext
import com.hermes.client.data.auth.AccountSessionManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.ProfilesDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DraftDefaultModelStoreTest {
    private val route = AccountRoutingContext("account", "mac")
    private val manager = mockk<AccountSessionManager> {
        every { session } returns MutableStateFlow(null)
        every { routingContext() } returns route
        every { transportRoutingContext() } returns route
    }
    private val network = MutableStateFlow<ConnectionState>(ConnectionState.Connected)
    private val chat = mockk<ChatRepository> { every { connectionState } returns network }
    private val repo = mockk<ConfigRepository>()

    @Test fun malformed_hints_do_not_break_roles_and_cannot_replace_confirmed_values() = runTest {
        val roles = Json.decodeFromString<ProfilesDto>("""{"profiles":[
            {"name":"old"},{"name":"bad","model":["invalid"],"provider":123},
            {"name":"empty","model":"   "},{"name":"work","model":"a","provider":"p"},
            {"name":"normal","is_default":true,"model":"b","provider":{}}
        ]}""").profiles
        assertEquals(listOf(null, null, null, "a", "b"), roles.map { it.model })
        assertEquals(listOf(null, null, null, "p", null), roles.map { it.provider })
        val store = DraftDefaultModelStore(repo, manager, chat, backgroundScope) { testScheduler.currentTime }
        store.acceptRoster(ProfileManager.Catalog(route, roles, "another-login"))
        assertNull(store.peek("work"))
        store.acceptRoster(ProfileManager.Catalog(route, roles))
        assertEquals(ModelChoice("a", "p"), store.peek("work"))
        assertEquals(ModelChoice("b"), store.peek("default"))
        store.onDefaultSet(store.owner()!!, "work", ModelChoice("new", "other"))
        store.acceptRoster(ProfileManager.Catalog(route, roles))
        assertEquals(ModelChoice("new", "other"), store.peek("work"))
        coVerify(exactly = 0) { repo.getDraftConfig(any(), any()) }
    }

    @Test fun matching_roster_backfills_provider_but_old_roster_cannot_revert_same_name_write() = runTest {
        val store = DraftDefaultModelStore(repo, manager, chat, backgroundScope) { testScheduler.currentTime }
        val rows = listOf(com.hermes.client.data.network.ProfileDto("work", model = "same", provider = "old"))
        coEvery { repo.getDraftConfig("work", any()) } returns buildJsonObject { put("model", "same") }
        store.read("work")
        assertNull(store.peek("work")?.provider)
        store.acceptRoster(ProfileManager.Catalog(route, rows))
        assertEquals("old", store.peek("work")?.provider)
        store.onDefaultSet(store.owner()!!, "work", ModelChoice("same", "chosen"))
        store.acceptRoster(ProfileManager.Catalog(route, rows))
        store.read("work", force = true)
        assertEquals(ModelChoice("same", "chosen"), store.peek("work"))
        coEvery { repo.getDraftConfig("work", any()) } returns buildJsonObject { put("model", "different") }
        store.read("work", force = true)
        assertNull(store.peek("work")?.provider)
    }

    @Test fun failed_cold_read_is_throttled_but_manual_refresh_bypasses_cooldown() = runTest {
        val store = DraftDefaultModelStore(repo, manager, chat, backgroundScope) { testScheduler.currentTime }
        coEvery { repo.getDraftConfig("default", any()) } throws IOException("offline")
        repeat(5) { org.junit.Assert.assertTrue(runCatching { store.read("default") }.isFailure) }
        coVerify(exactly = 2) { repo.getDraftConfig(any(), any()) }
        coEvery { repo.getDraftConfig("default", any()) } returns buildJsonObject { put("model", "recovered") }
        assertEquals("recovered", store.read("default", force = true))
        coVerify(exactly = 3) { repo.getDraftConfig(any(), any()) }
    }

    @Test fun warm_value_is_immediate_and_older_request_cannot_revert_settings() = runTest {
        val store = DraftDefaultModelStore(repo, manager, chat, backgroundScope) { testScheduler.currentTime }
        val owner = store.owner()!!
        store.onDefaultSet(owner, "work", ModelChoice("before", "p"))
        val slow = kotlinx.coroutines.CompletableDeferred<kotlinx.serialization.json.JsonObject>()
        coEvery { repo.getDraftConfig("work", any()) } coAnswers { slow.await() }
        testScheduler.advanceTimeBy(7_200_000)
        repeat(10) { assertEquals("before", store.read("work")) }
        runCurrent()
        coVerify(exactly = 1) { repo.getDraftConfig("work", any()) }
        store.onDefaultSet(owner, "work", ModelChoice("after", "q"))
        slow.complete(buildJsonObject { put("model", "before") })
        runCurrent()
        assertEquals(ModelChoice("after", "q"), store.peek("work"))
        store.handoff("work", "s", "mac", ModelChoice("manual"))
        assertNull(store.transition("work", "s", "elsewhere", true))
        assertNull(store.transition("default", "s", "mac", true))
        assertEquals("manual", store.transition("work", "s", "mac", true)?.model)
        assertNull(store.transition("work", "s", "mac", true))
    }

    @Test fun foreground_calibrates_default_and_open_draft_only_and_stops_in_background() = runTest {
        val visible = MutableStateFlow(true)
        var value = "first"
        coEvery { repo.getDraftConfig(any(), any()) } coAnswers { buildJsonObject { put("model", value) } }
        val store = DraftDefaultModelStore(repo, manager, chat, backgroundScope) { testScheduler.currentTime }
        val watching = backgroundScope.launch { store.observe("work").collect {} }
        store.start(visible)
        runCurrent()
        assertEquals("first", store.peek("work")?.model)
        value = "second"
        testScheduler.advanceTimeBy(300_000)
        runCurrent()
        assertEquals("second", store.peek("work")?.model)
        watching.cancel()
        visible.value = false
        runCurrent()
        testScheduler.advanceTimeBy(7_200_000)
        coVerify(exactly = 2) { repo.getDraftConfig("work", any()) }
        coVerify(exactly = 2) { repo.getDraftConfig("default", any()) }
        visible.value = true
        runCurrent()
        network.value = ConnectionState.Disconnected
        runCurrent()
        network.value = ConnectionState.Connected
        runCurrent()
        coVerify(exactly = 4) { repo.getDraftConfig("default", any()) }
        coVerify(exactly = 2) { repo.getDraftConfig("work", any()) }
    }

    @Test fun offline_restart_restores_only_the_matching_login_and_device() = runTest {
        val file = java.io.File.createTempFile("hg289", ".json")
        try {
            file.writeText("broken")
            val disk = DraftModelCache(file)
            val visible = MutableStateFlow(false)
            fun create() = DraftDefaultModelStore(repo, manager, chat, backgroundScope, disk) { testScheduler.currentTime }
            val first = create()
            first.start(visible)
            runCurrent()
            assertNull(first.peek("work"))
            first.onDefaultSet(first.owner()!!, "work", ModelChoice("saved", "vendor"))
            runCurrent()
            val restarted = create()
            restarted.start(visible)
            runCurrent()
            assertEquals(ModelChoice("saved", "vendor"), restarted.peek("work"))
            assertNull(restarted.peek("default"))
            every { manager.routingContext() } returns AccountRoutingContext("account", "other")
            assertNull(restarted.peek("work"))
            every { manager.routingContext() } returns AccountRoutingContext("other", "mac")
            assertNull(restarted.peek("work"))
            every { manager.routingContext() } returns route
            every { manager.session } returns MutableStateFlow(mockk {
                every { accountId } returns "account"
                every { selectedDeviceId } returns "mac"
                every { baseUrl } returns "base"
                every { modelSyncGeneration } returns "new"
            })
            assertNull(restarted.peek("work"))
            coVerify(exactly = 0) { repo.getDraftConfig(any(), any()) }
        } finally {
            file.delete()
        }
    }

    @Test fun transient_failure_retries_and_same_owner_reuses_the_result() = runTest {
        val config = mockk<ConfigRepository>()
        val account = mockk<AccountSessionManager>()
        every { account.session } returns MutableStateFlow(null)
        every { account.transportRouteEpoch } returns MutableStateFlow(0L)
        every { account.routingContext() } returns AccountRoutingContext("account", "mac")
        var attempts = 0
        coEvery { config.getDraftConfig("work", any()) } coAnswers {
            if (++attempts == 1) throw IOException("temporary")
            buildJsonObject { put("model", "model-a") }
        }
        val store = DraftDefaultModelStore(config, account, mockk(), backgroundScope) { testScheduler.currentTime }

        assertEquals("model-a", store.read("work"))
        assertEquals("model-a", store.read("work"))
        coVerify(exactly = 2) { config.getDraftConfig("work", any()) }

        testScheduler.advanceTimeBy(7_200_000)
        coEvery { config.getDraftConfig("work", any()) } throws IOException("offline")
        assertEquals("model-a", store.read("work"))
        testScheduler.advanceTimeBy(500)
        assertEquals("model-a", store.read("work"))
        coVerify(exactly = 4) { config.getDraftConfig("work", any()) }

        every { account.routingContext() } returns AccountRoutingContext("account", "another-mac")
        coEvery { config.getDraftConfig("work", any()) } returns buildJsonObject { put("model", "model-b") }
        assertEquals("model-b", store.read("work"))
    }

    @Test fun a_pending_role_does_not_block_other_roles_and_deduplicates_reads() = runTest {
        val config = mockk<ConfigRepository>()
        val account = mockk<AccountSessionManager>()
        every { account.session } returns MutableStateFlow(null)
        every { account.routingContext() } returns AccountRoutingContext("account", "mac")
        val slowConfig = kotlinx.coroutines.CompletableDeferred<kotlinx.serialization.json.JsonObject>()
        coEvery { config.getDraftConfig("slow", any()) } coAnswers { slowConfig.await() }
        coEvery { config.getDraftConfig("default", any()) } returns buildJsonObject { put("model", "default-model") }
        val store = DraftDefaultModelStore(config, account, mockk(), backgroundScope) { testScheduler.currentTime }
        val first = async { store.read("slow") }
        val second = async { store.read("slow", force = true) }

        assertEquals("default-model", store.read("default"))
        org.junit.Assert.assertFalse(first.isCompleted)
        slowConfig.complete(buildJsonObject { put("model", "slow-model") })
        assertEquals("slow-model", first.await())
        assertEquals("slow-model", second.await())
        coVerify(exactly = 1) { config.getDraftConfig("slow", any()) }
    }
}
