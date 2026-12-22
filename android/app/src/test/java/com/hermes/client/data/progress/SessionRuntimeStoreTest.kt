package com.hermes.client.data.progress

import com.hermes.client.data.network.ConnectionState
import com.hermes.client.data.network.LifecycleEventDto
import com.hermes.client.data.network.ServerEvent
import com.hermes.client.data.repository.ActiveSession
import com.hermes.client.data.repository.ActiveSessionsSnapshot
import com.hermes.client.data.repository.ActiveSessionStatus
import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.SubagentStatus
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SessionReadStore
import com.hermes.client.data.repository.SessionAccess
import com.hermes.client.data.repository.SessionAccessState
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.ui.chat.withDelivery
import com.hermes.client.ui.chat.withUserMessage
import io.mockk.every
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionRuntimeStoreTest : SessionRuntimeTest() {
    private fun event(type: String, sessionId: String, text: String? = null) = ServerEvent(
        type = type,
        sessionId = sessionId,
        payload = buildJsonObject {
            put("session_id", sessionId)
            text?.let { put("text", it) }
            if (type == "message.start") put("message_id", "agent")
        },
    )

    private data class Fixture(
        val store: SessionRuntimeStore,
        val events: MutableSharedFlow<ServerEvent>,
        val connection: MutableStateFlow<ConnectionState>,
        val chat: ChatRepository,
    )

    @Test fun queuedFollowUpNeedsAnExplicitIdleStatusForItsBoundHandle() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored", "personal")
        fixture.store.bindLiveHandle(key, "live")
        coEvery { fixture.chat.activeSessions("personal") } returnsMany listOf(
            ActiveSessionsSnapshot(emptyList()),
            ActiveSessionsSnapshot(listOf(ActiveSession("other", "stored", ActiveSessionStatus.IDLE))),
            ActiveSessionsSnapshot(listOf(ActiveSession("live", "stored", ActiveSessionStatus.WAITING))),
            ActiveSessionsSnapshot(listOf(ActiveSession("live", "stored", ActiveSessionStatus.IDLE))),
        )

        assertEquals(null, fixture.store.readQueueRunStatus(key))
        assertEquals(null, fixture.store.readQueueRunStatus(key))
        assertEquals(ActiveSessionStatus.WAITING, fixture.store.readQueueRunStatus(key))
        assertEquals(ActiveSessionStatus.IDLE, fixture.store.readQueueRunStatus(key))
    }

    @Test fun queuedFollowUpLeavesTheNextDraftAttachmentInTheComposer() = runTest {
        val store = fixture().store
        val key = store.register("queue", "personal")
        val draftAttachment = com.hermes.client.ui.chat.PendingAttachment("draft", byteArrayOf(1), "image/png")
        store.updateChat(key) { it.copy(pendingAttachments = listOf(draftAttachment)) }

        store.beginPrompt(key, "Earlier queued follow-up", clearPendingAttachments = false)

        assertEquals(listOf(draftAttachment), store.runtimes.value.getValue(key).chat.pendingAttachments)
    }

    @Test fun an_unknown_local_turn_does_not_block_history_or_steal_same_text_identity() = runTest {
        val store = fixture().store
        val key = store.register("unknown", "personal")
        val history = (1..10).map { ChatMessage(id = "h$it", serverId = it.toLong(), role = Role.USER, text = "same") }
        store.acceptHistory(key, history, Long.MAX_VALUE)
        store.beginPrompt(key, "same", messageId = "local-unknown")
        store.updateUserDelivery(key, "local-unknown", com.hermes.client.domain.DeliveryState.UNCONFIRMED)
        store.finishLocal(key)
        store.acceptHistory(key, history + ChatMessage(id = "answer", serverId = 11L, role = Role.ASSISTANT, text = "new answer"), Long.MAX_VALUE)
        val messages = store.runtimes.value.getValue(key).chat.messages
        assertTrue(messages.any { it.text == "new answer" })
        assertEquals(11, messages.count { it.role == Role.USER })
        assertEquals(null, messages.single { it.id == "local-unknown" }.serverId)
        assertEquals(com.hermes.client.domain.DeliveryState.UNCONFIRMED, messages.last().delivery)
    }

    @Test fun childRemainsVisibleAfterParentAnswerAndClearsOnNextTurn() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s1", "personal")
        fixture.store.beginPrompt(key, "开始")
        fixture.events.emit(ServerEvent("subagent.start", "s1", buildJsonObject {
            put("subagent_id", "child-1")
            put("goal", "审计代码")
        }))
        runCurrent()
        fixture.events.emit(event("message.complete", "s1", "主回答完成"))
        runCurrent()
        assertEquals(SessionRunPhase.COMPLETED_UNREAD, fixture.store.runtimes.value.getValue(key).phase)
        assertTrue(fixture.store.runtimes.value.getValue(key).hasRunningSubagents)
        fixture.events.emit(ServerEvent("subagent.complete", "s1", buildJsonObject {
            put("subagent_id", "child-1")
            put("status", "completed")
            put("summary", "审计完成")
        }))
        runCurrent()
        assertEquals("审计完成", fixture.store.runtimes.value.getValue(key).chat.subagents.single().result)

        fixture.store.beginPrompt(key, "下一轮")
        assertTrue(fixture.store.runtimes.value.getValue(key).chat.subagents.isEmpty())
    }

    @Test fun openingIdleParentHydratesLiveChildFromRoster() = runTest {
        val fixture = fixture()
        coEvery { fixture.chat.listProcesses("runtime-s1") } returns emptyList()
        var polls = 0
        coEvery { fixture.chat.listSubagents("runtime-s1") } answers {
            if (++polls == 1) listOf(SubagentStatus(id = "child-1", goal = "检查代码")) else emptyList()
        }
        val key = fixture.store.register("s1", "personal")
        fixture.store.bindLiveHandle(key, "runtime-s1")
        runCurrent()

        val runtime = fixture.store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.IDLE, runtime.phase)
        assertEquals("检查代码", runtime.chat.subagents.single().goal)
        assertTrue(runtime.hasActiveWork)
        coVerify { fixture.chat.listSubagents("runtime-s1") }
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(fixture.store.runtimes.value.getValue(key).chat.subagents.isEmpty())
    }

    @Test fun aLongRunningChildKeepsPollingWithoutPreventingTestCleanup() = runTest {
        val fixture = fixture()
        var polls = 0
        coEvery { fixture.chat.listSubagents("runtime-long") } answers {
            polls++
            listOf(SubagentStatus(id = "long-child", goal = "long running task"))
        }
        val key = fixture.store.register("long-parent", "personal")
        fixture.store.bindLiveHandle(key, "runtime-long")
        runCurrent()
        advanceUntilIdle() // This used to drain a forever-active poller at CPU speed.
        assertEquals(1, polls)
        advanceTimeBy(2 * 60 * 60 * 1_000L)
        runCurrent()
        assertEquals(1_441, polls)
        assertTrue(fixture.store.runtimes.value.getValue(key).hasRunningSubagents)
        // runTest owns cleanup; no fake terminal event or production polling cutoff is needed.
    }

    private fun lifecycle(
        kind: String,
        sessionId: String = "external",
        profile: String? = "personal",
        deviceId: String = "mac-mini",
    ) = LifecycleEventDto(
        type = "session.lifecycle",
        version = 1,
        eventId = "event-$kind-$sessionId",
        deviceId = deviceId,
        profile = profile,
        runtimeSessionId = "runtime-$sessionId",
        storedSessionId = sessionId,
        event = kind,
        state = when (kind) {
            "run.waiting" -> "waiting"
            "run.completed" -> "idle"
            else -> "working"
        },
        occurredAt = "2026-08-31T08:30:00.000Z",
    )

    private fun kotlinx.coroutines.test.TestScope.fixture(
        sessions: com.hermes.client.data.repository.SessionRepository? = null,
    ): Fixture {
        val events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)
        val chat = legacyChatRepositoryFixture()
        every { chat.events } returns events
        val connection = MutableStateFlow<ConnectionState>(ConnectionState.Connected)
        every { chat.connectionState } returns connection
        val profiles = mockk<ProfileManager>(relaxed = true)
        every { profiles.active } returns MutableStateFlow<String?>("personal")
        val eagerScope = eagerAppScope()
        return Fixture(
            SessionRuntimeStore(
                chatRepository = chat,
                appScope = eagerScope,
                profiles = profiles,
                sessionRepository = sessions,
            ),
            events,
            connection,
            chat,
        )
    }

    // ---- Disk-cached transcripts (docs/DESIGN.md §5.4 rule 4) ----------------------------------
    // Reading a stored transcript is IO, so it can land after the network or after a run has
    // started streaming. Both of those are authoritative; a stored copy may only fill a blank.

    private fun message(id: String, text: String) =
        ChatMessage(id = id, role = Role.USER, text = text)

    @Test fun cachedHistoryFillsAnEmptyTranscriptAndLeavesTheRefreshRunning() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored-1", "personal")
        fixture.store.markHistoryLoading(key, null)

        fixture.store.acceptCachedHistory(key, listOf(message("h-0-1", "从磁盘来的")))

        val chat = fixture.store.runtimes.value.getValue(key).chat
        assertEquals(listOf("从磁盘来的"), chat.messages.map { it.text })
        assertTrue("content exists, so the surface may reveal it", chat.historyLoaded)
        assertTrue("the authoritative refresh is still running", chat.historyLoading)
    }

    @Test fun cachedHistoryIsDroppedWhenTheNetworkAnsweredFirst() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored-1", "personal")
        fixture.store.markHistoryLoading(key, null)
        fixture.store.acceptHistory(key, listOf(message("h-0-9", "服务端的")), System.currentTimeMillis())

        fixture.store.acceptCachedHistory(key, listOf(message("h-0-1", "磁盘的")))

        val chat = fixture.store.runtimes.value.getValue(key).chat
        assertEquals(listOf("服务端的"), chat.messages.map { it.text })
        assertFalse(chat.historyLoading)
    }

    @Test fun automaticHistoryRecoversPastARestoredFailedSendAfterSocketRecovery() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored-1", "personal")
        fixture.store.markHistoryLoading(key, null)
        // A failed send is restored while REST is in flight. An ordinary session.info reply from
        // resume can advance lastEventAt even when session.access is unsupported on this Hermes.
        fixture.store.updateChat(key) { state ->
            state.withUserMessage("unsent", messageId = "u-unsent")
                .withDelivery("u-unsent", com.hermes.client.domain.DeliveryState.FAILED)
        }
        fixture.events.emit(
            ServerEvent("session.info", "stored-1", buildJsonObject {
                put("session_id", "stored-1")
                put("running", false)
            }),
        )
        val requestStartedAt = fixture.store.runtimes.value.getValue(key).lastEventAt - 1L

        fixture.store.acceptHistory(
            key,
            listOf(message("h-0-1", "earlier user"), ChatMessage("h-1-2", Role.ASSISTANT, "earlier reply")),
            requestStartedAt = requestStartedAt,
        )

        val shown = fixture.store.runtimes.value.getValue(key).chat.messages
        assertEquals(listOf("earlier user", "earlier reply", "unsent"), shown.map { it.text })
        assertEquals("h-0-1", shown.first().id)
        assertEquals("u-unsent", shown.last().id)
        assertEquals(com.hermes.client.domain.DeliveryState.FAILED, shown.last().delivery)
    }

    @Test fun foregroundAndManualRecoveryKeepTheFailedBubbleBesideServerHistory() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>(relaxed = true)
        val history = listOf(message("h-0-1", "earlier user"), ChatMessage("h-1-2", Role.ASSISTANT, "earlier reply"))
        coEvery { sessions.history("stored-1", "personal", null) } returns history
        val fixture = fixture(sessions)
        coEvery { fixture.chat.resume("stored-1", "personal") } returns null
        val key = fixture.store.register("stored-1", "personal")
        fixture.store.markHistoryLoading(key, null)
        fixture.store.updateChat(key) { state ->
            state.withUserMessage("unsent", messageId = "u-unsent")
                .withDelivery("u-unsent", com.hermes.client.domain.DeliveryState.FAILED)
        }

        assertTrue(fixture.store.recoverVisibleSession(key))
        assertEquals(
            listOf("earlier user", "earlier reply", "unsent"),
            fixture.store.runtimes.value.getValue(key).chat.messages.map { it.text },
        )
        assertEquals(
            ManualHistoryResult.UNCHANGED,
            fixture.store.acceptManualHistory(key, history),
        )
        assertEquals("u-unsent", fixture.store.runtimes.value.getValue(key).chat.messages.last().id)
    }

    @Test fun cachedHistoryIsDroppedWhenSomethingIsAlreadyOnScreen() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored-1", "personal")
        fixture.store.markHistoryLoading(key, listOf(message("u-live", "刚发出去的")))

        fixture.store.acceptCachedHistory(key, listOf(message("h-0-1", "磁盘的")))

        assertEquals(
            listOf("刚发出去的"),
            fixture.store.runtimes.value.getValue(key).chat.messages.map { it.text },
        )
    }

    @Test fun anEmptyCachedTranscriptChangesNothing() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored-1", "personal")
        fixture.store.markHistoryLoading(key, null)

        fixture.store.acceptCachedHistory(key, emptyList())

        val chat = fixture.store.runtimes.value.getValue(key).chat
        assertTrue(chat.messages.isEmpty())
        assertFalse("an empty cache must not claim the transcript is loaded", chat.historyLoaded)
    }

    @Test fun notificationTargetMapsALiveHandleBackToItsStoredConversation() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("stored-42", "artist")
        fixture.store.bindLiveHandle(key, "runtime-17")

        assertEquals(key, fixture.store.notificationTarget("runtime-17"))
        assertEquals(key, fixture.store.notificationTarget("stored-42"))
    }

    @Test fun observedLifecycleBindsItsRuntimeIdToTheStoredConversation() = runTest {
        val fixture = fixture()
        val observed = lifecycle("run.started", sessionId = "stored-42", profile = "artist")

        fixture.store.applyObservedLifecycle(observed)

        assertEquals(
            SessionRuntimeKey("artist", "stored-42", "mac-mini"),
            fixture.store.notificationTarget("runtime-stored-42"),
        )
    }

    @Test fun reopening_a_running_session_continues_its_persisted_assistant_tail() = runTest {
        val fixture = fixture()
        val key = SessionRuntimeKey("personal", "s1", "mac-mini")
        fixture.store.applyObservedLifecycle(lifecycle("run.started", sessionId = "s1"))
        val persistedAt = java.time.Instant.parse("2026-08-31T08:31:00Z").toEpochMilli()
        fixture.store.markHistoryLoading(key, listOf(
            ChatMessage("u1", Role.USER, "继续", timestamp = persistedAt),
            ChatMessage("a1", Role.ASSISTANT, "已有内容", timestamp = persistedAt),
        ))

        fixture.events.emit(event("message.delta", "runtime-s1", "新内容"))
        runCurrent()

        val messages = fixture.store.runtimes.value.getValue(key).chat.messages
        assertEquals(2, messages.size)
        assertEquals("已有内容新内容", messages.last().text)
    }

    @Test fun intentionalDisconnectMarksAnActiveTurnForResume() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s1", "personal")
        fixture.store.beginPrompt(key, "继续处理")
        fixture.events.emit(event("message.start", "s1"))
        fixture.events.emit(event("message.delta", "s1", "半截内容"))
        runCurrent()

        fixture.connection.value = ConnectionState.Disconnected
        runCurrent()

        val runtime = fixture.store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.RECONNECTING, runtime.phase)
        assertTrue(runtime.chat.isGenerating)
        assertEquals("半截内容", runtime.chat.messages.last().text)
    }

    @Test fun authoritativeAccessRetiresAVisibleRunWhoseTerminalPushWasLost() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s1", "personal")
        fixture.store.setVisible(key, true)
        fixture.store.setAppInForeground(true)
        fixture.store.beginPrompt(key, "继续")
        fixture.connection.value = ConnectionState.Disconnected
        runCurrent()
        assertEquals(SessionRunPhase.RECONNECTING, fixture.store.runtimes.value.getValue(key).phase)

        fixture.store.applyAuthoritativeAccess(
            key,
            SessionAccess(SessionAccessState.AVAILABLE, running = false, writable = true, ownerSurface = null),
        )

        val settled = fixture.store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.IDLE, settled.phase)
        assertFalse(settled.chat.isGenerating)
        assertEquals(null, settled.runStartedAt)
    }

    @Test fun authoritativeAccessCanRestoreAQuietRun() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s1", "personal")

        fixture.store.applyAuthoritativeAccess(
            key,
            SessionAccess(SessionAccessState.OWNED_ELSEWHERE, running = true, writable = false, ownerSurface = "cli"),
        )

        val running = fixture.store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.THINKING, running.phase)
        assertTrue(running.chat.isGenerating)
    }

    @Test fun offscreen_stream_is_retained_and_marked_running() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "查一下")
        advanceUntilIdle()

        events.emit(event("message.start", "s1"))
        events.emit(event("reasoning.delta", "s1", "正在分析"))
        events.emit(event("message.delta", "s1", "部分结果"))
        advanceUntilIdle()

        val runtime = store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.STREAMING, runtime.phase)
        assertTrue(runtime.chat.isGenerating)
        assertEquals("正在分析", runtime.chat.messages.last().thinking)
        assertEquals("部分结果", runtime.chat.messages.last().text)
    }

    @Test fun stale_history_does_not_overwrite_a_live_turn() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "新问题")
        events.emit(event("message.start", "s1"))
        events.emit(event("message.delta", "s1", "实时内容"))
        advanceUntilIdle()

        store.acceptHistory(
            key,
            listOf(ChatMessage("old", Role.ASSISTANT, "旧历史")),
            requestStartedAt = System.currentTimeMillis() + 10_000,
        )

        val messages = store.runtimes.value.getValue(key).chat.messages
        assertEquals("实时内容", messages.last().text)
    }

    @Test fun two_sessions_keep_independent_streams() = runTest {
        val (store, events) = fixture()
        val first = store.register("s1", "personal")
        val second = store.register("s2", "personal")
        store.beginPrompt(first, "一")
        store.beginPrompt(second, "二")
        advanceUntilIdle()

        events.emit(event("message.start", "s1"))
        events.emit(event("message.delta", "s1", "回答一"))
        events.emit(event("message.start", "s2"))
        events.emit(event("message.delta", "s2", "回答二"))
        advanceUntilIdle()

        assertEquals("回答一", store.runtimes.value.getValue(first).chat.messages.last().text)
        assertEquals("回答二", store.runtimes.value.getValue(second).chat.messages.last().text)
    }

    @Test fun unscoped_event_with_two_active_sessions_is_not_misrouted() = runTest {
        val (store, events) = fixture()
        val first = store.register("s1", "personal")
        val second = store.register("s2", "personal")
        store.beginPrompt(first, "一")
        store.beginPrompt(second, "二")

        events.emit(ServerEvent("message.delta", null, buildJsonObject { put("text", "ambiguous") }))
        advanceUntilIdle()

        assertEquals("一", store.runtimes.value.getValue(first).chat.messages.last().text)
        assertEquals("二", store.runtimes.value.getValue(second).chat.messages.last().text)
    }

    @Test fun terminal_event_retries_until_server_history_contains_the_turn() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        val user = ChatMessage("persisted-user", Role.USER, "开始")
        val answer = ChatMessage("persisted-answer", Role.ASSISTANT, "完成内容")
        coEvery { sessions.history("s1", "personal") } returnsMany listOf(
            listOf(user),
            listOf(user, answer),
            listOf(user, answer),
            listOf(user, answer),
        )
        val (store, events) = fixture(sessions)
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "开始")
        events.emit(event("message.complete", "s1", "完成内容"))
        runCurrent()

        advanceTimeBy(250L)
        runCurrent()
        // First pass: REST does not yet contain the answer turn — rejected, history not loaded.
        assertTrue(!store.runtimes.value.getValue(key).chat.historyLoaded)

        advanceTimeBy(1_000L)
        runCurrent()
        // Second pass accepted: persisted CONTENT lands, while identity alignment reuses the
        // live ids so list keys survive the swap — the REST id must NOT replace the local one.
        val chat = store.runtimes.value.getValue(key).chat
        assertTrue(chat.historyLoaded)
        assertTrue(chat.messages.any { it.text == answer.text })
        assertTrue(chat.messages.none { it.id == "persisted-answer" })
    }

    // The ladder exists to wait out a turn Hermes has not committed yet. It used to run all four
    // rungs unconditionally, so an already-reconciled conversation was re-downloaded in full three
    // more times — per session, per reconnect. That is what made a half-megabyte transcript cost
    // megabytes of mobile traffic every time the socket blinked (measured 2026-09-03).
    /**
     * Reconnecting used to re-download the transcript of every chat that merely happened to be on
     * screen. An idle chat has no gap to recover — nothing was streaming — and the foreground
     * startup gate already refreshes the visible destination, so that fetch was pure duplication.
     */
    @Test fun reconnecting_only_re_reads_transcripts_that_had_work_in_flight() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        coEvery { sessions.history(any(), any()) } returns listOf(
            ChatMessage("u", Role.USER, "开始"),
            ChatMessage("a", Role.ASSISTANT, "回答"),
        )
        val fixture = fixture(sessions)

        val watching = fixture.store.register("idle-but-open", "personal")
        fixture.store.setVisible(watching, true)

        val busy = fixture.store.register("still-running", "personal")
        fixture.store.beginPrompt(busy, "跑起来")
        fixture.events.emit(event("message.start", "still-running"))
        fixture.events.emit(event("message.delta", "still-running", "半截"))
        runCurrent()

        fixture.connection.value = ConnectionState.Reconnecting
        runCurrent()
        fixture.connection.value = ConnectionState.Connected
        advanceTimeBy(20_000)
        runCurrent()

        coVerify(exactly = 0) { sessions.history("idle-but-open", "personal") }
        coVerify(atLeast = 1) { sessions.history("still-running", "personal") }
    }

    @Test fun reconciliation_stops_downloading_once_a_snapshot_is_accepted() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        val user = ChatMessage("persisted-user", Role.USER, "开始")
        val answer = ChatMessage("persisted-answer", Role.ASSISTANT, "完成内容")
        coEvery { sessions.history("s1", "personal") } returns listOf(user, answer)
        val (store, events) = fixture(sessions)
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "开始")
        events.emit(event("message.complete", "s1", "完成内容"))
        runCurrent()

        advanceTimeBy(250L)
        runCurrent()
        assertTrue(store.runtimes.value.getValue(key).chat.historyLoaded)

        // Run out the rest of the ladder (1s + 3s + 10s): no further passes may fire.
        advanceTimeBy(14_000L)
        runCurrent()
        coVerify(exactly = 1) { sessions.history("s1", "personal") }
    }

    @Test fun acceptHistory_reusesLiveIds_soListKeysSurviveReopen() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")
        store.setVisible(key, true)          // completion while visible -> phase IDLE, keepLive=false
        store.beginPrompt(key, "你好")
        events.emit(event("message.complete", "s1", "答案"))
        runCurrent()
        val runtime = store.runtimes.value.getValue(key)
        val liveIds = runtime.chat.messages.map { it.id }
        assertTrue(liveIds.none { it.startsWith("h-") })
        // Reopen path: REST history lands with h-* ids; identity must be reused, not replaced.
        store.acceptHistory(
            key,
            listOf(
                ChatMessage("h-0-10", Role.USER, "你好"),
                ChatMessage("h-1-11", Role.ASSISTANT, "答案"),
            ),
            requestStartedAt = Long.MAX_VALUE,
        )
        val after = store.runtimes.value.getValue(key).chat.messages
        assertEquals("答案", after.last().text)
        assertTrue(after.none { it.id.startsWith("h-") })
        assertEquals(liveIds.take(after.size), after.map { it.id })
    }

    @Test fun manualRefreshReportsWhetherStableRowsActuallyChanged() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        val history = listOf(
            ChatMessage("server-user", Role.USER, "问题"),
            ChatMessage("server-answer", Role.ASSISTANT, "答案"),
        )

        assertEquals(ManualHistoryResult.CHANGED, store.acceptManualHistory(key, history))
        assertEquals(
            ManualHistoryResult.UNCHANGED,
            store.acceptManualHistory(
                key,
                history.mapIndexed { index, message -> message.copy(id = "new-server-$index") },
            ),
        )
    }

    @Test fun manualRefreshNeverOverwritesAnActiveTurn() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "正在处理")

        val result = store.acceptManualHistory(
            key,
            listOf(ChatMessage("server-old", Role.ASSISTANT, "旧内容")),
        )

        assertEquals(ManualHistoryResult.BUSY, result)
        assertEquals("正在处理", store.runtimes.value.getValue(key).chat.messages.last().text)
    }

    @Test fun completion_while_offscreen_becomes_unread() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "开始")
        events.emit(event("message.start", "s1"))
        events.emit(event("message.complete", "s1", "完成内容"))
        advanceUntilIdle()

        assertEquals(SessionRunPhase.COMPLETED_UNREAD, store.runtimes.value.getValue(key).phase)
        assertTrue("personal/s1" in store.unreadTokens.value)
        store.setVisible(key, true)
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
        assertFalse("personal/s1" in store.unreadTokens.value)
    }

    @Test fun resumed_running_session_restores_generating_state() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")

        events.emit(
            ServerEvent(
                "session.info",
                "s1",
                buildJsonObject { put("session_id", "s1"); put("running", true) },
            ),
        )
        advanceUntilIdle()

        val runtime = store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.THINKING, runtime.phase)
        assertTrue(runtime.chat.isGenerating)
    }

    @Test fun opening_a_just_completed_turn_does_not_accept_shorter_server_history() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "开始")
        events.emit(event("message.start", "s1"))
        events.emit(event("message.complete", "s1", "手机已经收到的完整答案"))
        advanceUntilIdle()

        store.setVisible(key, true)
        store.acceptHistory(
            key,
            listOf(ChatMessage("old", Role.USER, "开始")),
            requestStartedAt = System.currentTimeMillis() + 10_000,
        )
        store.markRead(key) // successful history display clears the unread badge

        assertEquals("手机已经收到的完整答案", store.runtimes.value.getValue(key).chat.messages.last().text)
    }

    /**
     * Regression for HG-1. `session.resume` returns no live handle for a session that already
     * finished — which is the ordinary case when a run completes while the app is away. Treating
     * that as a failed recovery made the startup gate cover the whole app with "couldn't load the
     * first screen", over a transcript that had just been accepted correctly.
     */
    @Test fun foreground_recovery_succeeds_for_a_session_that_already_finished() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        val user = ChatMessage("persisted-user", Role.USER, "开始")
        val answer = ChatMessage("persisted-answer", Role.ASSISTANT, "完成内容")
        coEvery { sessions.history("s1", "personal") } returns listOf(user, answer)
        val fixture = fixture(sessions)
        val key = fixture.store.register("s1", "personal")
        // A relaxed ChatRepository returns no handle from resume(), which is exactly what an
        // idle session hands back.
        coEvery { fixture.chat.resume("s1", "personal") } returns null

        val recovered = fixture.store.recoverVisibleSession(key)

        assertTrue("an idle session is recovered, not failed", recovered)
        assertEquals("完成内容", fixture.store.runtimes.value.getValue(key).chat.messages.last().text)
    }

    @Test fun foregroundRecoveryWaitsForCompleteHistoryBeforeReportingReady() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        val user = ChatMessage("persisted-user", Role.USER, "开始")
        val answer = ChatMessage("persisted-answer", Role.ASSISTANT, "完整答案")
        coEvery { sessions.history("s1", "personal") } returnsMany listOf(
            listOf(user),
            listOf(user, answer),
        )
        val fixture = fixture(sessions)
        coEvery { fixture.chat.resume("s1", "personal") } returns "runtime-s1"
        val key = fixture.store.register("s1", "personal")
        fixture.store.beginPrompt(key, "开始")
        fixture.events.emit(event("message.delta", "s1", "完整答案"))
        runCurrent()

        assertTrue(fixture.store.recoverVisibleSession(key))

        coVerify(exactly = 2) { sessions.history("s1", "personal") }
        coVerify(exactly = 1) { fixture.chat.resume("s1", "personal") }
        assertEquals("完整答案", fixture.store.runtimes.value.getValue(key).chat.messages.last().text)
        assertFalse("personal/s1" in fixture.store.unreadTokens.value)
        // Stop the resumed run so the store's background process poller can settle in runTest.
        fixture.events.emit(event("error", "s1"))
        runCurrent()
    }

    @Test fun foregroundRecoveryDoesNotResumeOrHideGateForPersistentlyStaleHistory() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        val user = ChatMessage("persisted-user", Role.USER, "开始")
        coEvery { sessions.history("s1", "personal") } returns listOf(user)
        val fixture = fixture(sessions)
        val key = fixture.store.register("s1", "personal")
        fixture.store.beginPrompt(key, "开始")
        fixture.events.emit(event("message.delta", "s1", "完整答案"))
        runCurrent()

        assertFalse(fixture.store.recoverVisibleSession(key))

        coVerify(exactly = 4) { sessions.history("s1", "personal") }
        coVerify(exactly = 0) { fixture.chat.resume(any(), any()) }
    }

    @Test fun idle_runtime_cache_is_bounded_but_keeps_active_sessions() = runTest {
        val (store, _) = fixture()
        repeat(25) { store.register("idle-$it", "personal") }
        assertEquals(20, store.runtimes.value.size)

        val active = store.register("active", "personal")
        store.beginPrompt(active, "继续运行")
        repeat(25) { store.register("more-$it", "personal") }

        assertTrue(active in store.runtimes.value)
        assertEquals(SessionRunPhase.SUBMITTING, store.runtimes.value.getValue(active).phase)
        assertTrue(store.runtimes.value.size <= 21)
    }

    @Test fun unsentAttachmentsSurviveIdleCachePressureAndAccountExitCleansThem() = runTest {
        val (store, _) = fixture()
        val file = java.io.File.createTempFile("hg197-runtime", ".pending").apply { writeText("draft") }
        try {
            store.bindPendingAttachmentOwner("relay/account-a")
            val key = store.register("draft", "personal", "mac-a")
            store.updateChat(key) { it.copy(pendingAttachments = listOf(
                com.hermes.client.ui.chat.PendingAttachment("file", byteArrayOf(), "text/plain", "draft.txt", stagedFile = file),
            )) }
            repeat(25) { store.register("other-$it", "personal", "mac-b") }
            assertEquals(file, store.runtimes.value.getValue(key).chat.pendingAttachments.single().stagedFile)
            store.bindPendingAttachmentOwner("relay/account-a")
            assertTrue(file.exists())
            store.bindPendingAttachmentOwner("relay/account-b")
            assertFalse(file.exists())
            assertTrue(store.runtimes.value.getValue(key).chat.pendingAttachments.isEmpty())
        } finally { file.delete() }
    }

    /**
     * Regression for problem B of the background-connection review. `message.complete` used to
     * clear phone ownership, so a run that finished its message while a background process kept
     * working fell out of the keep-alive policy and had its socket closed 45s later — mid-run.
     */
    @Test fun a_completed_message_keeps_phone_ownership_while_a_background_process_runs() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s1", "personal")
        fixture.store.beginPrompt(key, "起一个长任务")
        fixture.store.updateChat(key) { state ->
            state.copy(
                backgroundProcesses = listOf(
                    com.hermes.client.data.repository.BackgroundProcess(
                        id = "p1",
                        command = "npm run dev",
                        running = true,
                    ),
                ),
            )
        }

        fixture.events.emit(event("message.complete", "s1"))
        advanceUntilIdle()

        val runtime = fixture.store.runtimes.value.getValue(key)
        assertTrue("background work must keep the session phone-owned", runtime.startedLocally)
        assertTrue(runtime.hasActiveWork)
    }

    /** The authoritative "no longer running" snapshot is still what releases phone ownership. */
    @Test fun an_authoritative_not_running_snapshot_releases_phone_ownership() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s1", "personal")
        fixture.store.beginPrompt(key, "起一个长任务")

        fixture.events.emit(
            ServerEvent(
                "session.info",
                "s1",
                buildJsonObject { put("session_id", "s1"); put("running", false) },
            ),
        )
        advanceUntilIdle()

        val runtime = fixture.store.runtimes.value.getValue(key)
        assertFalse(runtime.startedLocally)
        assertFalse(runtime.hasActiveWork)
    }

    @Test fun observed_external_run_updates_list_state_without_becoming_phone_owned() = runTest {
        val (store, _) = fixture()
        val key = SessionRuntimeKey("personal", "external", "mac-mini")

        store.applyObservedLifecycle(lifecycle("run.started"))
        assertEquals(SessionRunPhase.THINKING, store.runtimes.value.getValue(key).phase)
        assertTrue(store.runtimes.value.getValue(key).hasActiveWork)
        assertFalse(store.runtimes.value.getValue(key).startedLocally)

        store.applyObservedLifecycle(lifecycle("run.waiting"))
        assertEquals(SessionRunPhase.WAITING_ATTENTION, store.runtimes.value.getValue(key).phase)

        store.applyObservedLifecycle(lifecycle("run.completed"))
        assertEquals(SessionRunPhase.COMPLETED_UNREAD, store.runtimes.value.getValue(key).phase)
        assertTrue(SessionReadStore.token("personal", "external", "mac-mini") in store.unreadTokens.value)
    }

    @Test fun equal_session_ids_from_different_macs_keep_separate_runtime_state() = runTest {
        val (store, _) = fixture()

        store.applyObservedLifecycle(lifecycle("run.started", sessionId = "same", deviceId = "mac-a"))
        store.applyObservedLifecycle(lifecycle("run.completed", sessionId = "same", deviceId = "mac-b"))

        assertEquals(SessionRunPhase.THINKING, store.runtimes.value.getValue(
            SessionRuntimeKey("personal", "same", "mac-a"),
        ).phase)
        assertEquals(SessionRunPhase.COMPLETED_UNREAD, store.runtimes.value.getValue(
            SessionRuntimeKey("personal", "same", "mac-b"),
        ).phase)
    }

    @Test fun profileless_completion_finishes_and_reconciles_the_default_profile_runtime() = runTest {
        val sessions = mockk<com.hermes.client.data.repository.SessionRepository>()
        val persisted = listOf(
            ChatMessage("persisted-user", Role.USER, "查询"),
            ChatMessage("persisted-answer", Role.ASSISTANT, "服务端已经生成完成的完整回答"),
        )
        coEvery { sessions.history("s-default", "default") } returns persisted
        val (store, events) = fixture(sessions)
        val key = store.register("s-default", "default")
        store.beginPrompt(key, "查询")
        events.emit(event("message.start", "s-default"))
        events.emit(event("message.delta", "s-default", "手机离开前收到的部分回答"))
        advanceUntilIdle()

        store.applyObservedLifecycle(
            lifecycle("run.completed", sessionId = "s-default", profile = null),
        )
        runCurrent()

        assertEquals(1, store.runtimes.value.keys.count { it.sessionId == "s-default" })
        assertFalse(store.runtimes.value.getValue(key).chat.isGenerating)
        assertEquals(SessionRunPhase.COMPLETED_UNREAD, store.runtimes.value.getValue(key).phase)

        advanceTimeBy(250L)
        runCurrent()
        assertEquals(
            "服务端已经生成完成的完整回答",
            store.runtimes.value.getValue(key).chat.messages.last().text,
        )
    }

    // ── Terminal verdicts (docs/DESIGN.md §5.2, decision 2026-09-02) ─────────────────────────

    @Test fun a_local_stop_returns_to_idle_and_swallows_the_observers_interruption() = runTest {
        val (store, events) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "开始")
        events.emit(event("message.start", "s1"))
        advanceUntilIdle()
        assertTrue(store.runtimes.value.getValue(key).phase.isActive)

        store.markInterrupted(key)
        val stopped = store.runtimes.value.getValue(key)
        assertEquals(SessionRunPhase.IDLE, stopped.phase)
        assertFalse(stopped.chat.isGenerating)

        // The Connector observes the same interruption a moment later: a replay, not a verdict.
        store.applyObservedLifecycle(lifecycle("run.interrupted", "s1"))
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
    }

    @Test fun an_observed_interruption_offscreen_persists_until_the_chat_is_opened() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        store.applyObservedLifecycle(lifecycle("run.started", "s1"))
        store.applyObservedLifecycle(lifecycle("run.interrupted", "s1"))
        assertEquals(SessionRunPhase.INTERRUPTED, store.runtimes.value.getValue(key).phase)

        store.setVisible(key, true)
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
    }

    @Test fun an_observed_interruption_while_watching_the_chat_leaves_no_verdict() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        store.setAppInForeground(true)
        store.setVisible(key, true)
        store.applyObservedLifecycle(lifecycle("run.started", "s1"))
        store.applyObservedLifecycle(lifecycle("run.interrupted", "s1"))
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
    }

    @Test fun a_failure_offscreen_persists_until_the_chat_is_opened() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        store.beginPrompt(key, "run it")
        store.markFailed(key, store.runtimes.value.getValue(key).chat)
        assertEquals(SessionRunPhase.FAILED, store.runtimes.value.getValue(key).phase)

        store.markRead(key)
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
    }

    @Test fun a_failure_while_watching_the_chat_leaves_no_verdict() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        store.setAppInForeground(true)
        store.setVisible(key, true)
        store.beginPrompt(key, "run it")
        store.markFailed(key, store.runtimes.value.getValue(key).chat)
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
    }

    @Test fun returning_to_the_foreground_retires_a_verdict_on_the_open_chat() = runTest {
        val (store, _) = fixture()
        val key = store.register("s1", "personal")
        store.setVisible(key, true)
        store.setAppInForeground(false)
        store.applyObservedLifecycle(lifecycle("run.started", "s1"))
        store.applyObservedLifecycle(lifecycle("run.interrupted", "s1"))
        assertEquals(SessionRunPhase.INTERRUPTED, store.runtimes.value.getValue(key).phase)

        store.setAppInForeground(true)
        assertEquals(SessionRunPhase.IDLE, store.runtimes.value.getValue(key).phase)
    }

    // ---- Image hydration (HG-44) --------------------------------------------------------------
    // A message parsed out of REST history carries a remote path and no local file, which the
    // bubble draws as a waiting mark. Hydration downloads the file and merges it back in. None of
    // this had a test, which is how the merge came to be keyed on something that does not survive
    // the trip.

    private fun withImage(id: String, vararg images: com.hermes.client.domain.ChatImage) =
        ChatMessage(id = id, role = Role.USER, text = "图", images = images.toList())

    private fun remoteImage(id: String) = com.hermes.client.domain.ChatImage(
        id = id,
        mimeType = "image/jpeg",
        remotePath = "/Users/someone/$id.jpg",
    )

    /**
     * The HG-44 regression, stated exactly.
     *
     * `acceptHistory` runs `alignMessageIds`, which rewrites a REST row's `h-*` id to the local
     * `u-*` it corresponds to. The network path hydrated the list it had FETCHED — the pre-rewrite
     * one — so the hydrated messages still said `h-*`. Matching on message id therefore missed
     * every time and the downloaded file was dropped in silence: images visible while the message
     * was live, three waiting marks forever after the first reconcile replaced it.
     */
    @Test fun hydratedImagesLandEvenAfterTheMessageIdWasRewritten() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s-img", "personal")
        // Something local on screen first — that is what makes alignMessageIds rewrite the id.
        fixture.store.acceptCachedHistory(key, listOf(withImage("u-1", remoteImage("img-1"))))
        fixture.store.acceptHistory(
            key,
            listOf(withImage("h-0-1", remoteImage("img-1"))),
            System.currentTimeMillis(),
        )
        val onScreenId = fixture.store.messagesFor(key).single().id

        // Hydration of the PRE-alignment list: still `h-0-1`, which is no longer on screen.
        fixture.store.acceptHydratedImages(
            key,
            listOf(withImage("h-0-1", remoteImage("img-1").copy(localPath = "/cache/shot.jpg"))),
        )

        assertEquals("u-1", onScreenId)
        assertEquals(
            "/cache/shot.jpg",
            fixture.store.messagesFor(key).single().images.single().localPath,
        )
    }

    /** A hydrate that failed comes back with no file and must not erase one already in hand. */
    @Test fun aFailedHydrateDoesNotBlankAnImageThatAlreadyHasItsFile() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s-img", "personal")
        val ready = remoteImage("img-1").copy(localPath = "/cache/shot.jpg")
        fixture.store.acceptHistory(key, listOf(withImage("u-1", ready)), System.currentTimeMillis())

        fixture.store.acceptHydratedImages(key, listOf(withImage("u-1", remoteImage("img-1"))))

        assertEquals(
            "/cache/shot.jpg",
            fixture.store.messagesFor(key).single().images.single().localPath,
        )
    }

    /** Only the image that resolved changes; its neighbours in the same message are untouched. */
    @Test fun hydrationTouchesOnlyTheImagesItResolved() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s-img", "personal")
        val message = withImage("u-1", remoteImage("img-1"), remoteImage("img-2"), remoteImage("img-3"))
        fixture.store.acceptHistory(key, listOf(message), System.currentTimeMillis())

        fixture.store.acceptHydratedImages(
            key,
            listOf(withImage("u-1", remoteImage("img-2").copy(localPath = "/cache/two.jpg"))),
        )

        val images = fixture.store.messagesFor(key).single().images
        assertEquals(listOf(null, "/cache/two.jpg", null), images.map { it.localPath })
        assertEquals(listOf("img-1", "img-2", "img-3"), images.map { it.id })
    }

    // ---- Image hydration (HG-143) --------------------------------------------------------------

    /**
     * A hydrate that gave up used to be dropped at the merge, so the on-screen image stayed READY
     * with no local file — the bubble that spins forever with no trace in the diagnostics. The
     * failure has to reach the runtime for the cell to show its broken state instead.
     */
    @Test fun aFailedHydrateReachesTheRuntimeSoTheBubbleCanStopWaiting() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s-img", "personal")
        fixture.store.acceptHistory(key, listOf(withImage("u-1", remoteImage("img-1"))), System.currentTimeMillis())

        fixture.store.acceptHydratedImages(
            key,
            listOf(withImage("u-1", remoteImage("img-1").copy(state = com.hermes.client.domain.ImageTransferState.FAILED))),
        )

        val image = fixture.store.messagesFor(key).single().images.single()
        assertEquals(
            "下载失败的图片必须以 FAILED 到达界面，而不是永远 READY 转圈（HG-143）",
            com.hermes.client.domain.ImageTransferState.FAILED,
            image.state,
        )
    }

    /** The failure must not demote a copy that already holds its file (the HG-44 rule, kept). */
    @Test fun aFailedHydrateStillDoesNotDemoteAnImageThatAlreadyHasItsFile() = runTest {
        val fixture = fixture()
        val key = fixture.store.register("s-img", "personal")
        val ready = remoteImage("img-1").copy(localPath = "/cache/shot.jpg")
        fixture.store.acceptHistory(key, listOf(withImage("u-1", ready)), System.currentTimeMillis())

        fixture.store.acceptHydratedImages(
            key,
            listOf(withImage("u-1", remoteImage("img-1").copy(state = com.hermes.client.domain.ImageTransferState.FAILED))),
        )

        val image = fixture.store.messagesFor(key).single().images.single()
        assertEquals("/cache/shot.jpg", image.localPath)
        assertEquals(com.hermes.client.domain.ImageTransferState.READY, image.state)
    }
}
