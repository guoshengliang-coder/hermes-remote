package com.hermes.client.data.progress

import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.ServerEvent
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ActiveSession
import com.hermes.client.data.repository.ActiveSessionsSnapshot
import com.hermes.client.data.repository.ActiveSessionStatus
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.domain.Role
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A run the store believes is active is asked about — on waking up, on a foreground watchdog
 * tick once it has been silent for a while, and on demand — instead of spinning until an event
 * that may never come. Only silence past the hard cap plus an unreachable Mac ends a run
 * without an answer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ActivePhaseBackstopTest : SessionRuntimeTest() {
    private fun event(type: String, sessionId: String, text: String? = null, running: Boolean? = null) = ServerEvent(
        type = type, sessionId = sessionId,
        payload = buildJsonObject {
            put("session_id", sessionId)
            text?.let { put("text", it) }
            running?.let { put("running", it) }
            if (type == "message.start") put("message_id", "agent")
        },
    )

    private class Clock(var now: Long = System.currentTimeMillis()) : () -> Long {
        override fun invoke() = now
    }

    private data class Fixture(
        val store: SessionRuntimeStore,
        val events: MutableSharedFlow<ServerEvent>,
        val chat: ChatRepository,
        val clock: Clock,
    )

    private fun kotlinx.coroutines.test.TestScope.fixture(watchdog: Boolean = false): Fixture {
        val events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)
        val chat = legacyChatRepositoryFixture()
        every { chat.events } returns events
        every { chat.connectionState } returns MutableStateFlow<ConnectionState>(ConnectionState.Connected)
        val profiles = mockk<ProfileManager>(relaxed = true)
        every { profiles.active } returns MutableStateFlow<String?>("personal")
        val clock = Clock()
        val scope = eagerAppScope()
        val store = SessionRuntimeStore(chat, scope, profiles, clock = clock, watchdogEnabled = watchdog)
        runCurrent()
        return Fixture(store, events, chat, clock)
    }

    private fun startRun(f: Fixture, id: String = "s1"): SessionRuntimeKey {
        val key = f.store.register(id, "personal")
        f.store.beginPrompt(key, "跑起来")
        return key
    }

    @Test fun wakingUpAsksAboutEveryActiveRun() = runTest {
        val f = fixture()
        startRun(f)
        // A null handle keeps the test free of the live process poll that a bound handle starts.
        coEvery { f.chat.resume("s1", "personal") } returns null

        f.store.setAppInForeground(true)
        runCurrent()

        coVerify(exactly = 1) { f.chat.resume("s1", "personal") }
    }

    @Test fun listSharesOneReadAcrossRowsRenewsAndDoesNotRegisterChats() = runTest {
        val f = fixture()
        val key = SessionRuntimeKey("personal", "s1")
        val other = key.copy(sessionId = "s2")
        val rows = MutableStateFlow(setOf(key, other))
        var hints = emptyMap<SessionRuntimeKey, ListRunHint>()
        f.store.setAppInForeground(true)
        coEvery { f.chat.projectRuns("personal", null, any()) } returnsMany listOf(
            mapOf("s1" to true, "s2" to false), mapOf("s1" to true), mapOf("s1" to false),
        )
        val observer = backgroundScope.launch { f.store.observeListRuns(rows) { hints = it } }
        advanceTimeBy(500)
        assertTrue(hints.getValue(key).project(key, null)!!.chat.remoteRunning)
        assertFalse(other in hints)
        rows.value = setOf(key)
        advanceTimeBy(75_000)
        coVerify(exactly = 2) { f.chat.projectRuns("personal", null, any()) }
        assertTrue(hints.getValue(key).running)
        assertTrue(f.store.runtimes.value.isEmpty())
        assertTrue(f.store.visibleSessions.value.isEmpty())
        coVerify(exactly = 0) { f.chat.resume(any(), any()) }
        advanceTimeBy(46_000)
        assertFalse(key in hints)
        observer.cancel()
        runCurrent()
        assertTrue(hints.isEmpty())
        advanceTimeBy(65_000)
        coVerify(exactly = 3) { f.chat.projectRuns("personal", null, any()) }
    }

    @Test fun closingChatDoesNotCancelTheListsSharedRead() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setAppInForeground(true)
        val pending = kotlinx.coroutines.CompletableDeferred<Map<String, Boolean>>()
        coEvery { f.chat.projectRuns("personal", null, any()) } coAnswers { pending.await() }
        var hints = emptyMap<SessionRuntimeKey, ListRunHint>()
        f.store.setVisible(key, true)
        val observer = backgroundScope.launch {
            f.store.observeListRuns(MutableStateFlow(setOf(key))) { hints = it }
        }
        advanceTimeBy(500)
        f.store.setVisible(key, false)
        pending.complete(mapOf("s1" to true))
        runCurrent()
        coVerify(exactly = 1) { f.chat.projectRuns("personal", null, any()) }
        assertTrue(hints[key]?.running == true)
        assertFalse(f.store.runtimes.value.getValue(key).chat.remoteRunning)
        observer.cancel()
    }

    @Test fun listSnapshotCannotOverrideNewerRunOrCompletion() {
        val key = SessionRuntimeKey("personal", "s1", "mac")
        val hint = ListRunHint(true, 0, 0)
        val idle = SessionRuntime(key)
        for (runtime in listOf(
            idle.copy(phase = SessionRunPhase.WAITING_APPROVAL),
            idle.copy(phase = SessionRunPhase.SUBMITTING),
            idle.copy(lastTerminalAt = 10L),
            idle.copy(occurredAt = 10L),
            idle.copy(key = key.copy(profile = "other")),
            idle.copy(key = key.copy(deviceId = "other")),
        )) assertFalse(hint.project(key, runtime)!!.chat.remoteRunning)
    }

    @Test fun openingInForegroundReadsStatusOnceWithoutAttaching() = runTest {
        val f = fixture()
        f.store.setAppInForeground(true)
        val key = f.store.register("s1", "personal")
        coEvery { f.chat.activeSessions("personal") } returns ActiveSessionsSnapshot(
            listOf(ActiveSession("pc", "s1", ActiveSessionStatus.WORKING)),
        )
        f.store.setVisible(key, true)
        f.store.setVisible(key, true)
        runCurrent()
        coVerify(exactly = 1) { f.chat.activeSessions("personal") }
        coVerify(exactly = 0) { f.chat.resume(any(), any()) }
    }

    @Test fun remoteLeaseIsDisplayOnlyAndExpiresWhenNoLongerWatched() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setAppInForeground(true)
        coEvery { f.chat.activeSessions("personal") } returns ActiveSessionsSnapshot(
            listOf(ActiveSession("short", "s1", ActiveSessionStatus.IDLE)),
        )
        coEvery { f.chat.projectRuns("personal", null, any()) } returns mapOf("s1" to true)
        f.store.setVisible(key, true)
        runCurrent()
        val observed = f.store.runtimes.value.getValue(key)
        assertTrue(observed.chat.remoteRunning)
        assertFalse(observed.chat.isGenerating)
        assertFalse(observed.hasActiveWork)
        assertEquals(SessionRunPhase.IDLE, observed.phase)
        f.store.setVisible(key, false)
        advanceTimeBy(75_001L)
        assertFalse(f.store.runtimes.value.getValue(key).chat.remoteRunning)
    }

    @Test fun listNoticeSharesPendingOpenCheck() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setAppInForeground(true)
        val pending = kotlinx.coroutines.CompletableDeferred<ActiveSessionsSnapshot>()
        coEvery { f.chat.activeSessions("personal") } coAnswers { pending.await() }
        coEvery { f.chat.projectRuns("personal", null, any()) } returns mapOf("s1" to true)
        f.store.setVisible(key, true)
        runCurrent()
        f.events.emit(event(SESSIONS_CHANGED_EVENT, "s1"))
        runCurrent()
        pending.complete(ActiveSessionsSnapshot(emptyList()))
        runCurrent()
        coVerify(exactly = 1) { f.chat.activeSessions("personal") }
        assertTrue(f.store.runtimes.value.getValue(key).chat.remoteRunning)
    }

    @Test fun repeatedIdleInfoDuringOpenDoesNotDiscardLease() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setAppInForeground(true)
        val pending = kotlinx.coroutines.CompletableDeferred<Map<String, Boolean>>()
        coEvery { f.chat.projectRuns("personal", null, any()) } coAnswers { pending.await() }
        f.store.setVisible(key, true)
        runCurrent()
        f.clock.now += 1000
        f.events.emit(event("session.info", "s1", running = false))
        runCurrent()
        pending.complete(mapOf("s1" to true))
        runCurrent()
        assertTrue(f.store.runtimes.value.getValue(key).chat.remoteRunning)
    }

    @Test fun closingAndSendingFenceAnInflightLease() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setAppInForeground(true)
        val pending = kotlinx.coroutines.CompletableDeferred<Map<String, Boolean>>()
        coEvery { f.chat.projectRuns("personal", null, any()) } coAnswers { pending.await() }
        f.store.setVisible(key, true)
        runCurrent()
        f.store.setVisible(key, false)
        f.store.beginPrompt(key, "new")
        pending.complete(mapOf("s1" to true))
        runCurrent()
        assertFalse(f.store.runtimes.value.getValue(key).chat.remoteRunning)
        assertEquals(SessionRunPhase.SUBMITTING, f.store.runtimes.value.getValue(key).phase)
    }

    @Test fun recheckRetiresLeaseWithoutAnUnreadVerdict() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setAppInForeground(true)
        coEvery { f.chat.projectRuns("personal", null, any()) } returnsMany
            listOf(mapOf("s1" to true), mapOf("s1" to false))
        f.store.setVisible(key, true)
        runCurrent()
        assertTrue(f.store.runtimes.value.getValue(key).chat.remoteRunning)
        f.store.checkVisibleRun(key)
        runCurrent()
        assertFalse(f.store.runtimes.value.getValue(key).chat.remoteRunning)
        assertEquals(SessionRunPhase.IDLE, f.store.runtimes.value.getValue(key).phase)
    }

    @Test fun aVisibleIdleChatLearnsAboutAPcRunOnTheNextStatusTick() = runTest {
        val f = fixture(watchdog = true)
        val key = f.store.register("s1", "personal")
        coEvery { f.chat.activeSessions("personal") } returnsMany listOf(
            ActiveSessionsSnapshot(emptyList()),
            ActiveSessionsSnapshot(listOf(ActiveSession("live-1", "s1", ActiveSessionStatus.WORKING))),
        )
        f.store.setVisible(key, true)
        f.store.setAppInForeground(true)
        runCurrent()
        assertEquals(SessionRunPhase.IDLE, f.store.runtimes.value.getValue(key).phase)

        f.clock.now += 60_000L
        advanceTimeBy(60_001L); runCurrent()
        assertEquals(SessionRunPhase.THINKING, f.store.runtimes.value.getValue(key).phase)
        f.store.setAppInForeground(false)
    }

    @Test fun theAnswerSettlesTheRunThroughTheNormalFold() = runTest {
        val f = fixture()
        val key = startRun(f)
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.delta", "s1", "部分"))
        runCurrent()
        coEvery { f.chat.resume("s1", "personal") } returns "s1"

        f.store.setAppInForeground(true)
        runCurrent()
        // What Hermes sends back after session.resume for a run that has already finished.
        f.events.emit(event("session.info", "s1", running = false))
        runCurrent()

        val runtime = f.store.runtimes.value.getValue(key)
        assertFalse(runtime.phase.isActive)
        assertFalse(runtime.chat.isGenerating)
        assertFalse(runtime.chat.messages.last { it.role == Role.ASSISTANT }.isStreaming)
    }

    @Test fun probesAreRateLimitedPerRun() = runTest {
        val f = fixture()
        startRun(f)
        // A null handle keeps the test free of the live process poll that a bound handle starts.
        coEvery { f.chat.resume("s1", "personal") } returns null

        f.store.setAppInForeground(true); runCurrent()
        f.store.setAppInForeground(false); runCurrent()
        f.store.setAppInForeground(true); runCurrent()

        coVerify(exactly = 1) { f.chat.resume("s1", "personal") }
    }

    @Test fun theWatchdogAsksOnlyAboutRunsThatHaveGoneSilent() = runTest {
        val f = fixture(watchdog = true)
        startRun(f)
        // A null handle keeps the test free of the live process poll that a bound handle starts.
        coEvery { f.chat.resume("s1", "personal") } returns null
        f.store.setAppInForeground(true)
        runCurrent()
        coVerify(exactly = 1) { f.chat.resume("s1", "personal") } // the wake-up probe

        // One tick later the run is fresh: nothing to ask.
        f.clock.now += 60_000L
        advanceTimeBy(60_001L); runCurrent()
        coVerify(exactly = 1) { f.chat.resume("s1", "personal") }

        // Past the stale threshold the next tick asks again.
        f.clock.now += 3 * 60_000L
        advanceTimeBy(60_001L); runCurrent()
        coVerify(exactly = 2) { f.chat.resume("s1", "personal") }
        f.store.setAppInForeground(false)
    }

    @Test fun aTransportErrorNeverInventsATerminalState() = runTest {
        val f = fixture()
        val key = startRun(f)
        coEvery { f.chat.resume("s1", "personal") } throws IllegalStateException("socket reset")

        f.store.setAppInForeground(true)
        runCurrent()

        assertTrue(f.store.runtimes.value.getValue(key).phase.isActive)
    }

    @Test fun silentPastTheHardCapAndUnreachableTwiceEndsAsInterrupted() = runTest {
        val f = fixture()
        val key = startRun(f)
        f.events.emit(event("message.start", "s1"))
        runCurrent()
        coEvery { f.chat.resume("s1", "personal") } throws IllegalStateException("no route to host")

        f.clock.now += 31 * 60_000L
        assertEquals(SessionRuntimeStore.ProbeResult.FAILED, f.store.probe(key, force = true))
        assertTrue("第一次失败不下结论", f.store.runtimes.value.getValue(key).phase.isActive)
        assertEquals(SessionRuntimeStore.ProbeResult.GAVE_UP, f.store.probe(key, force = true))

        val runtime = f.store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.INTERRUPTED, runtime.phase)
        assertFalse(runtime.chat.isGenerating)
        val answer = runtime.chat.messages.last { it.role == Role.ASSISTANT }
        assertFalse(answer.isStreaming)
        assertTrue("带「已中断」注记", answer.interrupted)
    }
}
