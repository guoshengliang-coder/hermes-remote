package com.hermes.client.data.progress

import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.LifecycleEventDto
import com.hermes.client.data.network.ServerEvent
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.ui.chat.ApprovalRequest
import com.hermes.client.ui.chat.ClarifyQuestion
import com.hermes.client.ui.chat.ClarifyRequest
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hermes.client.notifications.NotificationKind
import com.hermes.client.notifications.NotificationPrefs
import com.hermes.client.notifications.badgeCount
import com.hermes.client.notifications.planNotifications
import com.hermes.client.data.repository.SessionReadMarkers
import com.hermes.client.data.repository.SeenTurn
import com.hermes.client.data.repository.SessionAccess
import com.hermes.client.data.repository.SessionAccessState
import com.hermes.client.ui.localization.AppLanguage

/** The fields SessionRuntime carries purely for the one-card-per-session notification projection. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRuntimeNotificationStateTest : SessionRuntimeTest() {
    private fun event(type: String, sessionId: String, vararg fields: Pair<String, Any?>) = ServerEvent(
        type = type,
        sessionId = sessionId,
        payload = buildJsonObject {
            put("session_id", sessionId)
            if (type == "message.start") put("message_id", "agent")
            fields.forEach { (k, v) ->
                when (v) {
                    is String -> put(k, v)
                    is Boolean -> put(k, v)
                    else -> Unit
                }
            }
        },
    )

    private fun todoComplete(sessionId: String, vararg statuses: String) = ServerEvent(
        type = "tool.complete",
        sessionId = sessionId,
        payload = buildJsonObject {
            put("session_id", sessionId)
            put("name", "todo")
            put("tool_id", "t1")
            putJsonArray("todos") {
                statuses.forEach { status -> addJsonObject { put("content", "x"); put("status", status) } }
            }
        },
    )

    private fun lifecycle(kind: String, sessionId: String, occurredAt: String, title: String? = "Observed title") = LifecycleEventDto(
        type = "session.lifecycle",
        version = 1,
        eventId = "event-$kind-$occurredAt",
        deviceId = "mac-mini",
        profile = "personal",
        runtimeSessionId = "runtime-$sessionId",
        storedSessionId = sessionId,
        event = kind,
        state = if (kind == "run.completed") "idle" else "working",
        occurredAt = occurredAt,
        title = title,
    )

    private class Fixture(val store: SessionRuntimeStore, val events: MutableSharedFlow<ServerEvent>)

    private fun TestScope.fixture(
        age: Long = 0L,
        reads: SessionReadMarkers? = null,
        sendRead: (suspend (String) -> Unit)? = null,
    ): Fixture {
        val events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)
        val chat = legacyChatRepositoryFixture()
        every { chat.events } returns events
        every { chat.connectionState } returns MutableStateFlow<ConnectionState>(ConnectionState.Connected)
        val profiles = mockk<ProfileManager>(relaxed = true)
        every { profiles.active } returns MutableStateFlow<String?>("personal")
        val scope = eagerAppScope()
        return Fixture(SessionRuntimeStore(chatRepository = chat, appScope = scope, profiles = profiles, readStore = reads, sendReadReceipt = sendRead, clock = { System.currentTimeMillis() - age }), events)
    }

    @Test fun a_run_start_stamps_its_start_time_and_resets_todo_counts() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        val before = System.currentTimeMillis()
        f.events.emit(event("message.start", "s1"))
        f.events.emit(todoComplete("s1", "completed", "pending", "cancelled"))
        runCurrent()

        val runtime = f.store.runtimes.value.getValue(key)
        assertNotNull(runtime.runStartedAt)
        assertTrue(runtime.runStartedAt!! >= before)
        assertEquals(1, runtime.todoDone)
        assertEquals(2, runtime.todoTotal)
        assertEquals(0L, runtime.lastTerminalAt)

        f.events.emit(event("message.complete", "s1"))
        f.events.emit(event("message.start", "s1"))
        runCurrent()
        val next = f.store.runtimes.value.getValue(key)
        assertEquals(0, next.todoDone)
        assertEquals(0, next.todoTotal)
    }

    @Test fun terminal_events_stamp_the_terminal_and_occurred_times() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        runCurrent()
        val started = f.store.runtimes.value.getValue(key).occurredAt
        assertTrue(started > 0L)

        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        val done = f.store.runtimes.value.getValue(key)
        assertTrue(done.lastTerminalAt > 0L)
        assertTrue(done.occurredAt >= started)
        assertEquals(SessionRunPhase.COMPLETED_UNREAD, done.phase)
    }

    @Test fun session_info_idle_counts_as_a_terminal_transition() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("session.info", "s1", "running" to false))
        runCurrent()
        assertTrue(f.store.runtimes.value.getValue(key).lastTerminalAt > 0L)
    }

    @Test fun an_inbox_completion_replaying_a_delivered_socket_completion_is_ignored() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        f.store.markRead(key)
        assertEquals(SessionRunPhase.IDLE, f.store.runtimes.value.getValue(key).phase)

        // The Connector observed the same idle transition a second later.
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", java.time.Instant.now().toString()))

        val runtime = f.store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.IDLE, runtime.phase)
        assertFalse("personal/s1" in f.store.unreadTokens.value)
        assertEquals("Observed title", runtime.title)
    }

    @Test fun an_inbox_completion_of_a_later_run_still_applies() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        f.store.markRead(key)

        // The Mac started another turn; the observer reports start then completion.
        f.store.applyObservedLifecycle(lifecycle("run.started", "s1", java.time.Instant.now().toString()))
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", java.time.Instant.now().toString()))

        assertEquals(SessionRunPhase.COMPLETED_UNREAD, f.store.runtimes.value.getValue(key).phase)
        assertTrue("personal/s1" in f.store.unreadTokens.value)
    }

    @Test fun an_inbox_completion_overrides_a_local_failure_verdict() = runTest {
        // The send RPC timed out locally (markFailed) but Hermes ran the prompt: the observer's
        // completion is the truth and must not be treated as a replay of the failure.
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.beginPrompt(key, "run it")
        f.store.markFailed(key, f.store.runtimes.value.getValue(key).chat)
        assertEquals(SessionRunPhase.FAILED, f.store.runtimes.value.getValue(key).phase)

        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", java.time.Instant.now().toString()))

        assertEquals(SessionRunPhase.COMPLETED_UNREAD, f.store.runtimes.value.getValue(key).phase)
    }

    @Test fun an_inbox_interruption_replaying_a_delivered_completion_is_ignored() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()

        f.store.applyObservedLifecycle(lifecycle("run.unknown", "s1", java.time.Instant.now().toString()))

        assertEquals(SessionRunPhase.COMPLETED_UNREAD, f.store.runtimes.value.getValue(key).phase)
    }

    @Test fun a_visible_chat_only_counts_as_read_while_the_app_is_in_the_foreground() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setVisible(key, true)
        f.store.setAppInForeground(false)
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        // Phone locked with the chat still composed: the completion is unread and gets a card.
        assertEquals(SessionRunPhase.COMPLETED_UNREAD, f.store.runtimes.value.getValue(key).phase)
        assertTrue("personal/s1" in f.store.unreadTokens.value)

        // Unlocking with that chat in front means the user is now looking at the result.
        f.store.setAppInForeground(true)
        assertEquals(SessionRunPhase.IDLE, f.store.runtimes.value.getValue(key).phase)
        assertFalse("personal/s1" in f.store.unreadTokens.value)

        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        assertEquals(SessionRunPhase.IDLE, f.store.runtimes.value.getValue(key).phase)
    }

    @Test fun an_inbox_completion_while_the_socket_still_shows_the_run_active_applies() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        runCurrent()

        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", java.time.Instant.now().toString()))

        assertEquals(SessionRunPhase.COMPLETED_UNREAD, f.store.runtimes.value.getValue(key).phase)
    }

    @Test fun observed_run_start_uses_the_event_time_as_the_run_start() = runTest {
        val f = fixture()
        f.store.applyObservedLifecycle(lifecycle("run.started", "ext", "2026-08-31T08:30:00.000Z"))
        val runtime = f.store.runtimes.value.getValue(SessionRuntimeKey("personal", "ext", "mac-mini"))
        assertEquals(java.time.Instant.parse("2026-08-31T08:30:00.000Z").toEpochMilli(), runtime.runStartedAt)
        assertEquals(runtime.runStartedAt, runtime.occurredAt)
        assertEquals("Observed title", runtime.title)
    }

    @Test fun setTitle_ignores_blank_titles_and_keeps_the_last_real_one() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.store.setTitle(key, "  ")
        assertNull(f.store.runtimes.value.getValue(key).title)
        f.store.setTitle(key, "Fix build")
        f.store.setTitle(key, null)
        assertEquals("Fix build", f.store.runtimes.value.getValue(key).title)
    }

    @Test fun visibleSessions_mirrors_setVisible() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        assertTrue(f.store.visibleSessions.value.isEmpty())
        f.store.setVisible(key, true)
        assertEquals(setOf(key), f.store.visibleSessions.value)
        f.store.setVisible(key, false)
        assertTrue(f.store.visibleSessions.value.isEmpty())
    }

    @Test fun clearing_a_pending_approval_from_the_shade_updates_the_chat_state() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        // A card only survives normalization while the run is active (StalePendingCardTest).
        f.store.beginPrompt(key, "ls")
        f.store.updateChat(key) { it.copy(pendingApproval = ApprovalRequest("ls", "", emptyList(), true)) }
        assertNotNull(f.store.runtimes.value.getValue(key).chat.pendingApproval)
        f.store.settleShadeAnswer(key, ShadeAnswer(approval = true, requestId = null, serverRequest = false), expired = false, language = com.hermes.client.ui.localization.AppLanguage.EN)
        assertNull(f.store.runtimes.value.getValue(key).chat.pendingApproval)
    }

    @Test fun locking_a_clarify_answer_advances_a_batch_and_clears_a_single_question() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        val batch = ClarifyRequest("req", listOf(ClarifyQuestion("q1", "A?"), ClarifyQuestion("q2", "B?")))
        // A card only survives normalization while the run is active (StalePendingCardTest).
        f.store.beginPrompt(key, "deploy")
        f.store.updateChat(key) { it.copy(pendingClarify = batch) }

        f.store.settleShadeAnswer(key, ShadeAnswer(false, "req", false, "q1", "yes"), false, com.hermes.client.ui.localization.AppLanguage.EN)
        val advanced = f.store.runtimes.value.getValue(key).chat.pendingClarify!!
        assertEquals("q2", advanced.currentQuestion!!.qid)

        f.store.settleShadeAnswer(key, ShadeAnswer(false, "req", false, "q2", "no"), false, com.hermes.client.ui.localization.AppLanguage.EN)
        assertNull(f.store.runtimes.value.getValue(key).chat.pendingClarify)

        f.store.updateChat(key) { it.copy(pendingClarify = ClarifyRequest("req2", listOf(ClarifyQuestion("", "C?")))) }
        f.store.settleShadeAnswer(key, ShadeAnswer(false, "req2", false, null, "sure"), false, com.hermes.client.ui.localization.AppLanguage.EN)
        assertNull(f.store.runtimes.value.getValue(key).chat.pendingClarify)
    }

    @Test fun inboxFirstArrivesHoursAfterReadingASocketAnswer() = runTest {
        val noon = java.time.Instant.now().minusSeconds(21600)
        val id = "relay_cursor/personal/s1"
        val seen = SeenTurn(id, noon.plusSeconds(5).toEpochMilli(), 0, "")
        val reads = object : SessionReadMarkers {
            override val unread = MutableStateFlow(emptySet<String>())
            override suspend fun markRead(token: String) = Unit
            override suspend fun markUnread(token: String) = Unit
            var attempts = 0
            override suspend fun seenTurns(): Map<String, SeenTurn> {
                if (++attempts == 1) throw java.io.IOException()
                return mapOf(id to seen)
            }
        }
        val store = fixture(reads = reads).store
        val key = store.register("s1", "personal")
        assertTrue(runCatching { store.prepareLifecycleSync() }.isFailure)
        store.prepareLifecycleSync()
        store.applyObservedLifecycle(lifecycle("run.completed", "s1", noon.toString())
            .copy(relayReceivedAt = noon.plusSeconds(1).toString()))
        assertTrue(plan(store).cards.isEmpty())
        assertTrue(store.unreadTokens.value.isEmpty())
        store.applyObservedLifecycle(lifecycle("run.completed", "s1", noon.plusSeconds(15).toString()))
        assertEquals(NotificationKind.COMPLETED, plan(store).cards[key]?.kind)
    }

    @Test fun openingPreviousResultOfflineCannotAcknowledgeALaterRequest() = runTest {
        val store = fixture().store
        val key = store.register("s1", "personal")
        val now = java.time.Instant.now()
        store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.minusSeconds(120).toString()))
        store.markRead(key)
        store.applyObservedLifecycle(lifecycle("run.waiting", "s1", now.minusSeconds(150).toString()))
        assertTrue(plan(store).cards.isEmpty())
        store.applyObservedLifecycle(lifecycle("run.waiting", "s1", now.minusSeconds(60).toString()))
        assertEquals(NotificationKind.NEEDS_ATTENTION, plan(store).cards[key]?.kind)
    }

    @Test fun offlineReadOfPreviousResultDoesNotHideNextRunOrItsCompletion() = runTest {
        val store = fixture().store
        val key = store.register("s1", "personal")
        val now = java.time.Instant.now()
        fun observe(kind: String, age: Long) =
            store.applyObservedLifecycle(lifecycle(kind, "s1", now.minusSeconds(age).toString()))
        observe("run.completed", 120)
        store.markRead(key)
        observe("run.started", 90)
        assertEquals(NotificationKind.RUNNING, plan(store).cards[key]?.kind)
        observe("run.waiting", 60)
        assertEquals(NotificationKind.NEEDS_ATTENTION, plan(store).cards[key]?.kind)
        observe("run.completed", 30)
        assertEquals(NotificationKind.COMPLETED, plan(store).cards[key]?.kind)
        assertTrue("personal/s1" in store.unreadTokens.value)
    }

    @Test fun cachedHistoryDoesNotHidePendingApproval() = runTest {
        val store = fixture().store
        val key = store.register("s1", "personal")
        store.markHistoryLoading(key, listOf(com.hermes.client.domain.ChatMessage(
            "old", com.hermes.client.domain.Role.ASSISTANT, "cached",
        )))
        store.markRead(key)
        store.applyObservedLifecycle(lifecycle("run.waiting", "s1", java.time.Instant.now().minusSeconds(60).toString()))
        assertEquals(NotificationKind.NEEDS_ATTENTION, plan(store).cards[key]?.kind)
    }

    @Test fun priorObservedTurnDoesNotMakeViewedSocketCompletionNew() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        val now = java.time.Instant.now()
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.minusSeconds(20).toString()))
        f.store.markRead(key)
        f.store.beginPrompt(key, "second")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        f.store.markRead(key)
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.plusSeconds(1).toString()))
        assertTrue(plan(f.store).cards.isEmpty())
        assertTrue(f.store.unreadTokens.value.isEmpty())
    }

    @Test fun seenSocketReplayFollowedByShortTurn() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        f.store.markRead(key)
        val now = java.time.Instant.now()
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.minusSeconds(1).toString()))
        assertTrue(plan(f.store).cards.isEmpty())
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.plusSeconds(5).toString()))
        assertEquals(NotificationKind.COMPLETED, plan(f.store).cards[key]?.kind)
        assertTrue("personal/s1" in f.store.unreadTokens.value)
    }

    @Test fun distinctCompletionWithoutStartIsNotSuppressed() = runTest {
        val store = fixture().store
        val key = store.register("s1", "personal")
        val now = java.time.Instant.now()
        store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.toString()))
        store.markRead(key)
        store.applyObservedLifecycle(lifecycle("run.completed", "s1", now.plusSeconds(2).toString()))
        assertEquals(NotificationKind.COMPLETED, plan(store).cards[key]?.kind)
    }

    @Test fun restartDropsReadEventButAcceptsNextTurn() = runTest {
        val reads = object : SessionReadMarkers {
            override val unread = MutableStateFlow(emptySet<String>())
            var saved: String? = null
            override suspend fun markRead(token: String) { unread.value -= token }
            override suspend fun markUnread(token: String) { unread.value += token }
            override suspend fun markSeen(token: String, receipt: SeenTurn) {
                saved = receipt.encode()
                markRead(token)
            }
            override suspend fun seenTurns() = listOfNotNull(saved?.let(SeenTurn::decode)).associateBy { it.id }
        }
        val acks = mutableListOf<String>()
        val first = fixture(reads = reads, sendRead = { acks.add(it) }).store
        val key = first.register("s1", "personal")
        val now = java.time.Instant.now()
        val done = lifecycle("run.completed", "s1", now.toString())
        first.applyObservedLifecycle(done)
        first.markRead(key)
        runCurrent()
        assertEquals(listOf(done.eventId), acks)
        val fresh = fixture(reads = reads).store
        fresh.register("s1", "personal")
        fresh.prepareLifecycleSync()
        fresh.applyObservedLifecycle(done)
        assertTrue(plan(fresh).cards.isEmpty())
        fresh.applyObservedLifecycle(lifecycle("run.started", "s1", now.plusSeconds(1).toString()))
        fresh.applyObservedLifecycle(lifecycle("run.completed", "s1", now.plusSeconds(2).toString()))
        assertEquals(NotificationKind.COMPLETED, plan(fresh).cards[key]?.kind)
    }

    private fun plan(s: SessionRuntimeStore) = planNotifications(
        s.runtimes.value.values, emptySet(), false, NotificationPrefs(enabled = true), AppLanguage.EN, false,
    )

    @Test fun delayedSameBatchAfterSocketRead() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        f.store.markRead(key)
        assertTrue(plan(f.store).cards.isEmpty())
        f.store.applyObservedLifecycle(lifecycle("run.started", "s1", "2026-12-30T04:00:00Z"))
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", "2026-12-30T04:01:00Z"))
        assertTrue(plan(f.store).cards.isEmpty())
        assertEquals(0, badgeCount(f.store.unreadTokens.value, plan(f.store).cards, setOf("personal/s1")))
    }

    @Test fun accessCompletionCardAndBadge() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        runCurrent()
        assertEquals(NotificationKind.RUNNING, plan(f.store).cards[key]?.kind)
        f.store.applyAuthoritativeAccess(key, SessionAccess(SessionAccessState.AVAILABLE, running = false, writable = true, ownerSurface = null))
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", java.time.Instant.now().toString()))
        assertEquals(NotificationKind.COMPLETED, plan(f.store).cards[key]?.kind)
        assertEquals(1, badgeCount(f.store.unreadTokens.value, plan(f.store).cards, setOf("personal/s1")))
    }

    @Test fun listRunProjectsProgress() {
        val key = SessionRuntimeKey("personal", "s1")
        val projected = ListRunHint(true, 0L, 0L).project(key, null)!!
        assertTrue(projected.chat.remoteRunning)
        assertTrue(planNotifications(listOf(projected), emptySet(), false, NotificationPrefs(enabled = true), AppLanguage.EN, false).cards[key]?.kind == NotificationKind.RUNNING)
    }

    @Test fun oldCompletionOnlyAfterReading() = runTest {
        for (age in listOf(30000L, 3 * 3_600_000L)) {
            val f = fixture(age)
            val key = f.store.register("s1", "personal")
            f.store.applyAuthoritativeAccess(key, SessionAccess(SessionAccessState.OWNED_ELSEWHERE, running = true, writable = false, ownerSurface = "cli"))
            f.store.applyAuthoritativeAccess(key, SessionAccess(SessionAccessState.AVAILABLE, running = false, writable = true, ownerSurface = null))
            f.store.markRead(key)
            assertTrue(plan(f.store).cards.isEmpty())
            val occurred = f.store.runtimes.value.getValue(key).lastTerminalAt
            f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", java.time.Instant.ofEpochMilli(occurred).toString()))
            assertFalse(plan(f.store).cards[key]?.kind == NotificationKind.COMPLETED)
            assertFalse("personal/s1" in f.store.unreadTokens.value)
        }
    }

    @Test fun olderCompletionCannotEndNewLiveRun() = runTest {
        val f = fixture()
        val key = f.store.register("s1", "personal")
        f.events.emit(event("message.start", "s1"))
        f.events.emit(event("message.complete", "s1"))
        runCurrent()
        f.store.markRead(key)
        f.events.emit(event("message.start", "s1"))
        runCurrent()
        assertEquals(NotificationKind.RUNNING, plan(f.store).cards[key]?.kind)
        f.store.applyObservedLifecycle(lifecycle("run.completed", "s1", "2026-12-30T04:01:00Z"))
        assertEquals(NotificationKind.RUNNING, plan(f.store).cards[key]?.kind)
        assertFalse("personal/s1" in f.store.unreadTokens.value)
    }
}
