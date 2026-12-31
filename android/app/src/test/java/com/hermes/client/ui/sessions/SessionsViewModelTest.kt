package com.hermes.client.ui.sessions

import com.hermes.client.data.repository.ChatRepository
import com.hermes.client.data.repository.PinStore
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.data.progress.SessionRuntimeStore
import com.hermes.client.data.progress.SessionRuntimeKey
import com.hermes.client.data.progress.SessionRuntime
import com.hermes.client.data.progress.SessionRunPhase
import com.hermes.client.domain.Session
import com.hermes.client.ui.cron.CronSnapshots
import com.hermes.client.ui.cron.CronViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localizedMessage

@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelTest {
    private val sessionRepo = mockk<SessionRepository>(relaxed = true)
    private val chatRepo = mockk<ChatRepository>(relaxed = true)
    private val profileManager = mockk<ProfileManager>(relaxed = true)
    private val pinStore = mockk<PinStore>(relaxed = true)
    private val viewModeStore = mockk<com.hermes.client.data.repository.ViewModeStore>(relaxed = true)
    private val runtimeStore = mockk<SessionRuntimeStore>(relaxed = true)
    private val toolsRepo = mockk<com.hermes.client.data.repository.ToolsRepository>(relaxed = true)
    private val projectPrefs = mockk<com.hermes.client.data.repository.ProjectPrefsStore>(relaxed = true)
    private val projectsRepo = mockk<com.hermes.client.data.repository.ProjectsRepository>(relaxed = true)
    // The catalog is the real one: it is the shared decision the Projects page, both pickers and
    // every row's project name now run through, so faking it would test nothing.
    private val projectCatalog by lazy {
        com.hermes.client.data.repository.ProjectCatalog(projectsRepo, sessionRepo, profileManager, projectPrefs)
    }
    private val defaultPathFlow = MutableStateFlow<String?>(null)
    // Controllable so tests can switch tenants and watch the scoped lists follow.
    private val activeProfileFlow = MutableStateFlow<String?>("personal")
    // Controllable so tests can flip the persisted view mode (drives the VM's launch/toggle load).
    private val modeFlow = MutableStateFlow(ViewMode.SESSIONS)

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        every { chatRepo.events } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { profileManager.active } returns activeProfileFlow
        // No profile is marked default, so projectsAreManaged() falls back to the "default" name —
        // the tests' active profile is "personal", which keeps the derived (unmanaged) path.
        every { profileManager.list } returns MutableStateFlow(emptyList())
        every { pinStore.pinned } returns MutableStateFlow<Set<String>>(emptySet())
        every { viewModeStore.mode } returns modeFlow
        every { runtimeStore.runtimes } returns MutableStateFlow(emptyMap())
        every { projectPrefs.defaultProjectPath } returns defaultPathFlow
        every { projectPrefs.introSeen } returns MutableStateFlow<Set<String>>(emptySet())
    }

    private fun session(id: String, title: String, profile: String = "personal") = Session(
        id = id, title = title, model = null, provider = null,
        messageCount = 1, profile = profile, workspace = "No workspace", source = "hermes-dispatch",
    )

    /** A conversation that happened on another app — what the Bots segment renders. */
    private fun bot(id: String, title: String = id, profile: String = "personal") = Session(
        id = id, title = title, model = null, provider = null,
        messageCount = 3, profile = profile, source = "dingtalk", lastActive = 1L,
    )

    private val drafts = com.hermes.client.data.repository.FakeDraftSnapshot(
        listOf(com.hermes.client.data.repository.DraftRecord(token = "personal/s1", text = "半句话", updatedAt = 1L)),
    )

    // HG-49: one conversation holds a message that was submitted and refused.
    private val unsent = com.hermes.client.data.repository.FakeUnsentSnapshot(
        listOf(
            com.hermes.client.data.repository.UnsentRecord(
                token = "personal/s2", messageId = "u-1", text = "巨浪事业群呢",
                code = "HR-SESS-013", updatedAt = 1L,
            ),
        ),
    )

    private fun buildVm(
        accountSessions: com.hermes.client.data.auth.AccountSessionManager? = null,
        cron: CronSnapshots = CronSnapshots(toolsRepo, profileManager, accountSessions),
    ) = SessionsViewModel(
        sessionRepo, chatRepo, profileManager, pinStore, viewModeStore, runtimeStore, toolsRepo, projectPrefs,
        projectsRepo, projectCatalog, drafts, unsent, accountSessions, cron = cron,
    )

    private fun repoSession(id: String, repo: String?, profile: String = "personal") = Session(
        id = id, title = id, model = null, provider = null, messageCount = 1,
        profile = profile, source = "tui", gitRepoRoot = repo,
    )

    // Regression: a session created or updated while the user was in a chat must appear once
    // the list is re-fetched. The Sessions screen calls refresh() on ON_RESUME (the "sessions"
    // ViewModel is not recreated when navigating back, so init runs only once). This proves
    // refresh() re-queries the repository and surfaces the newly-added session — the mechanism
    // the resume hook relies on. Without that hook, the user's just-run session never shows.
    // Typing a query is an instant client-side concern; only the explicit Search action hits
    // the gateway. searchMessages must populate messageResults from the repo, and clearing the
    // query must clear results.
    // Scope rule: the derived project tree must only contain the ACTIVE profile's sessions.
    // Before the fix it derived from listAllProfiles() unfiltered, so switching tenants still
    // showed every other tenant's projects.
    // HG-41. null is the first-frame gate, exactly as pinnedTokens is: the list must not render
    // before the markers are known, or rows visibly change under the user.
    @Test fun listNeverBorrowsWaitingStateFromAnotherRoleOrDevice() = runTest {
        val vm = buildVm()
        val row = session("same", "work", "work").copy(deviceId = "mac")
        val key = SessionRuntimeKey("personal", "same", "mac")
        val waiting = SessionRuntime(key, phase = SessionRunPhase.WAITING_APPROVAL)
        val values = mapOf(key to waiting)
        assertNull(vm.runtimeFor(row, values))
        assertNull(vm.runtimeFor(row.copy(profile = "personal", deviceId = null), values))
        assertEquals(waiting, vm.runtimeFor(row.copy(profile = "personal"), values))
    }

    @Test fun startupSnapshotSkipsOnlyFirstVisibleListRefresh() = runTest {
        every { sessionRepo.consumeStartupList() } returns true
        every { sessionRepo.cachedAllProfiles() } returns listOf(session("cached", "Cached"))
        val vm = buildVm()
        runCurrent()

        vm.onVisible()
        runCurrent()
        assertEquals(listOf("cached"), vm.state.value.sessions.map { it.id })
        coVerify(exactly = 0) { sessionRepo.listAllProfiles() }
        coVerify(exactly = 0) { toolsRepo.cronJobs(any()) }
        advanceUntilIdle()
        coVerify(exactly = 1) { toolsRepo.cronJobs(any()) }

        vm.onVisible()
        runCurrent()
        coVerify(exactly = 1) { sessionRepo.listAllProfiles() }
    }

    @Test fun draftTokens_start_unknown_and_then_resolve() = runTest {
        val vm = buildVm()
        assertNull(vm.draftTokens.value)
        val collect = launch { vm.draftTokens.collect {} }
        advanceUntilIdle()
        assertEquals(setOf("personal/s1"), vm.draftTokens.value)
        assertTrue(vm.hasDraft(session("s1", "有草稿")))
        assertFalse(vm.hasDraft(session("s2", "没有")))
        collect.cancel()
    }

    // HG-49. Same gate, same reason, and deliberately a SEPARATE set from draftTokens: a draft was
    // never sent and is the user's own business; this one was sent and refused, and the row has to
    // say so. s2 is the conversation holding the refusal — note it is not the one holding a draft.
    @Test fun unsentTokens_start_unknown_and_then_resolve() = runTest {
        val vm = buildVm()
        assertNull(vm.unsentTokens.value)
        val collect = launch { vm.unsentTokens.collect {} }
        advanceUntilIdle()
        assertEquals(setOf("personal/s2"), vm.unsentTokens.value)
        assertTrue(vm.hasUnsent(session("s2", "发送失败了")))
        assertFalse(vm.hasUnsent(session("s1", "只有草稿")))
        // The two markers are independent; neither implies the other.
        assertFalse(vm.hasDraft(session("s2", "发送失败了")))
        collect.cancel()
    }

    /** The token carries the profile, so another tenant's conversation with the same id is not it. */
    @Test fun unsent_is_scoped_to_the_conversations_own_profile() = runTest {
        val vm = buildVm()
        val collect = launch { vm.unsentTokens.collect {} }
        advanceUntilIdle()
        assertTrue(vm.hasUnsent(session("s2", "发送失败了", profile = "personal")))
        assertFalse(vm.hasUnsent(session("s2", "同名但别的身份", profile = "work")))
        collect.cancel()
    }

    @Test fun projectTree_is_filtered_to_the_active_profile() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("a", "/repo/one", profile = "personal"),
            repoSession("b", "/repo/two", profile = "work"),
        )
        val vm = buildVm()
        vm.loadProjectTree()
        advanceUntilIdle()
        val sessions = vm.projectsState.value.tree
            .flatMap { it.repos }.flatMap { it.lanes }.flatMap { it.sessions }
        assertEquals(listOf("a"), sessions.map { it.id })
    }

    // switchTo is a gateway write and can fail; a refused switch must surface via switchFailed
    // and must NOT pretend the profile changed (the UI keeps rendering the old profile).
    @Test fun switchProfile_failure_sets_switchFailed_and_success_does_not() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { profileManager.switchTo("work") } returns false
        coEvery { profileManager.switchTo("personal") } returns true
        val vm = buildVm()
        vm.switchProfile("work")
        advanceUntilIdle()
        assertEquals("work", vm.switchFailed.value)
        vm.clearSwitchFailed()
        vm.switchProfile("personal")
        advanceUntilIdle()
        assertNull(vm.switchFailed.value)
    }

    // Ported from the deleted ArchivedSessionsViewModelTest: the Archived page loads the
    // active profile's archived sessions, and unarchive re-pulls both lists.
    @Test fun archived_page_loads_all_profiles_and_unarchive_reloads() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.archivedAllProfiles() } returns listOf(
            session("x", "Old chat", profile = "personal"),
            session("y", "Other tenant", profile = "work"),
        )
        val vm = buildVm()
        vm.loadArchived()
        advanceUntilIdle()
        assertEquals(listOf("x", "y"), vm.archivedState.value.sessions.map { it.id })

        coEvery { sessionRepo.archivedAllProfiles(afterMutation = true) } returns listOf(
            session("y", "Other tenant", profile = "work"),
        )
        coEvery { sessionRepo.archive("x", false, "personal") } returns Unit
        vm.unarchive(vm.archivedState.value.sessions.first())
        advanceUntilIdle()
        io.mockk.coVerify { sessionRepo.archive("x", false, "personal") }
        assertEquals(listOf("y"), vm.archivedState.value.sessions.map { it.id })
    }

    @Test fun deleting_an_archived_row_requests_a_post_mutation_archive_snapshot() = runTest {
        val row = session("x", "Old chat", profile = "personal")
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.archivedAllProfiles() } returns listOf(row)
        coEvery { sessionRepo.delete("x", "personal") } returns Unit
        coEvery { sessionRepo.archivedAllProfiles(afterMutation = true) } returns emptyList()
        val vm = buildVm()
        vm.loadArchived()
        advanceUntilIdle()

        assertNull(vm.performDelete(row, archived = true))
        advanceUntilIdle()

        assertEquals(emptyList<Session>(), vm.archivedState.value.sessions)
        io.mockk.coVerify(exactly = 1) { sessionRepo.archivedAllProfiles(afterMutation = true) }
    }

    @Test fun refresh_resurfaces_newly_added_session() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s1", "old"))
        val vm = buildVm()
        advanceUntilIdle()
        assertEquals(listOf("s1"), vm.state.value.sessions.map { it.id })

        // A new session now exists on the gateway, as if a prompt created one while in a chat.
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s2", "new"), session("s1", "old"))
        vm.refresh()
        advanceUntilIdle()

        val ids = vm.state.value.sessions.map { it.id }
        assertTrue("refresh must surface the newly-added session", ids.contains("s2"))
        assertEquals(2, ids.size)
    }

    // HG-149: the alert strip above the list is built from the cron jobs and the channels, and
    // `refresh()` reads neither. Handling a job on the 定时任务 page and returning to the list
    // therefore kept announcing the count from app start — "2 个定时任务需要处理" over a list whose
    // cron page already said one. Resume is exactly when it has to be right.
    private fun failingJob(id: String) =
        com.hermes.client.data.network.CronJobDto(id = id, name = id, lastStatus = "error")

    @Test fun task_screen_replaces_ten_with_one_then_zero_despite_late_reads() = runTest {
        val shared = CronSnapshots(toolsRepo, profileManager)
        val ten = List(10) { failingJob("job$it") }
        coEvery { toolsRepo.cronJobs(any()) } returns ten
        val home = buildVm(cron = shared)
        advanceUntilIdle()
        assertEquals(10, home.health.value.standaloneCronJobs)
        val late = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { toolsRepo.cronJobs(any()) } coAnswers { late.await(); ten }
        home.onVisible()
        runCurrent()
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("one"))
        val tasks = CronViewModel(toolsRepo, profileManager, shared)
        advanceUntilIdle()
        assertEquals("one", home.health.value.soleStandaloneJob?.jobId)
        late.complete(Unit)
        advanceUntilIdle()
        assertEquals("one", tasks.state.value.jobs.single().id)
        assertEquals(1, home.health.value.total)
        coEvery { toolsRepo.cronJobs(any()) } returns emptyList()
        tasks.load()
        advanceUntilIdle()
        assertTrue(tasks.state.value.jobs.isEmpty())
        assertEquals(0, home.health.value.total)
    }

    @Test fun cached_jobs_are_not_shared_across_mac_or_login_changes() = runTest {
        val accounts = mockk<com.hermes.client.data.auth.AccountSessionManager>()
        fun owner(mac: String, login: String) = mockk<com.hermes.client.data.auth.AccountSession> {
            every { accountId } returns "same-account"
            every { selectedDeviceId } returns mac
            every { modelSyncGeneration } returns login
        }
        val session = MutableStateFlow<com.hermes.client.data.auth.AccountSession?>(owner("a", "first"))
        every { accounts.session } returns session
        val shared = CronSnapshots(toolsRepo, profileManager, accounts)
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("original"))
        val tasks = CronViewModel(toolsRepo, profileManager, shared)
        advanceUntilIdle()
        assertEquals("original", tasks.state.value.jobs.single().id)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { toolsRepo.cronJobs(any()) } coAnswers { gate.await(); listOf(failingJob("late")) }
        session.value = owner("b", "first")
        runCurrent()
        assertTrue(tasks.state.value.jobs.isEmpty())
        coEvery { toolsRepo.cronJobs(any()) } throws java.io.IOException()
        session.value = owner("b", "second")
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(shared.snapshots.value)
        assertTrue(tasks.state.value.jobs.isEmpty())
        assertTrue(tasks.state.value.error != null)
    }

    @Test fun failed_resume_keeps_last_success_and_error_when_background_read_finishes() = runTest {
        val shared = CronSnapshots(toolsRepo, profileManager)
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("stable"))
        val home = buildVm(cron = shared)
        val tasks = CronViewModel(toolsRepo, profileManager, shared)
        advanceUntilIdle()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { toolsRepo.cronJobs(any()) } coAnswers { gate.await(); emptyList() }
        tasks.load()
        runCurrent()
        coEvery { toolsRepo.cronJobs(any()) } throws java.io.IOException()
        tasks.load()
        runCurrent()
        assertTrue(tasks.state.value.error != null)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(tasks.state.value.error != null)
        assertEquals("stable", tasks.state.value.jobs.single().id)
        assertEquals("stable", home.health.value.soleStandaloneJob?.jobId)
    }

    @Test fun identical_jobs_are_reassessed_only_on_a_new_sample() = runTest {
        val shared = CronSnapshots(toolsRepo, profileManager)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { toolsRepo.messagingPlatforms(any()) } coAnswers { gate.await(); emptyList() }
        coEvery { toolsRepo.cronJobs(any()) } returns emptyList()
        val home = buildVm(cron = shared)
        runCurrent()
        val now = java.time.Instant.now().minusSeconds(81 * 60)
        val jobs = listOf(failingJob("one").copy(lastStatus = "delivery_failed")) +
            List(9) { failingJob("job$it").copy(lastStatus = "ok", nextRunAt = now.plusSeconds(60).toString()) }
        coEvery { toolsRepo.cronJobs(any()) } returns jobs
        val scope = shared.scope()
        shared.refresh(scope) { now.toEpochMilli() }
        runCurrent()
        assertEquals(1, home.health.value.total)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, home.health.value.total)
        shared.refresh(scope) { now.plusSeconds(81 * 60).toEpochMilli() }
        runCurrent()
        assertEquals(10, home.health.value.total)
        activeProfileFlow.value = "work"
        assertTrue(scope !== shared.scope())
        assertNull(shared.snapshots.value)
        activeProfileFlow.value = "personal"
        shared.refresh(scope)
        assertNull(shared.snapshots.value)
    }

    @Test fun slow_channels_do_not_hold_back_a_fresh_task_count() = runTest {
        coEvery { toolsRepo.cronJobs(any()) } returns List(10) { failingJob("job$it") }
        val vm = buildVm()
        advanceUntilIdle()
        assertEquals(10, vm.health.value.standaloneCronJobs)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { toolsRepo.messagingPlatforms(any()) } coAnswers { gate.await(); emptyList() }
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("one"))
        vm.onVisible()
        advanceUntilIdle()
        assertEquals(1, vm.health.value.standaloneCronJobs)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("one", vm.health.value.soleStandaloneJob?.jobId)
    }

    @Test fun resuming_the_list_re_reads_the_alert_strip() = runTest {
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("a"), failingJob("b"))
        val vm = buildVm()
        advanceUntilIdle()
        assertEquals(2, vm.health.value.standaloneCronJobs)

        // One of the two was handled on the cron screen; the strip must follow on resume.
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("a"))
        vm.onVisible()
        advanceUntilIdle()

        assertEquals(1, vm.health.value.standaloneCronJobs)
    }

    // The strip's sources are broadcast separately from the session list. A cron or channel change
    // must re-read them WITHOUT paying for a `limit=500` list page (HG-104).
    @Test fun a_cron_change_event_refreshes_the_strip_without_reloading_the_list() = runTest {
        val events = kotlinx.coroutines.flow.MutableSharedFlow<com.hermes.client.data.network.ServerEvent>(extraBufferCapacity = 8)
        every { chatRepo.events } returns events
        coEvery { toolsRepo.cronJobs(any()) } returns listOf(failingJob("a"))
        var fetches = 0
        coEvery { sessionRepo.listAllProfiles() } coAnswers { fetches++; emptyList() }
        val vm = buildVm()
        advanceUntilIdle()
        assertEquals(1, vm.health.value.standaloneCronJobs)
        val before = fetches

        coEvery { toolsRepo.cronJobs(any()) } returns emptyList()
        events.emit(
            com.hermes.client.data.network.ServerEvent(
                // The literal upstream wire name, not the production constant: this is the
                // contract, so a typo in the constant has to fail here.
                type = "cron.changed", sessionId = null, payload = buildJsonObject {},
            ),
        )
        advanceUntilIdle()

        assertEquals(0, vm.health.value.standaloneCronJobs)
        assertEquals("a cron change is not a session-list change", before, fetches)
    }

    @Test fun warmEmptyListTracksTheWholeRefreshIncludingItsFollowUp() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        val vm = buildVm()
        advanceUntilIdle()
        every { sessionRepo.hasLoadedAllProfiles() } returns true
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val second = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { sessionRepo.listAllProfiles() } coAnswers {
            if (first.isCompleted) second.await() else first.await()
            emptyList()
        }

        vm.refresh()
        testScheduler.runCurrent()
        assertFalse(vm.state.value.loading)
        assertTrue(vm.roleFilterScope() in vm.refreshingScopes.value)
        vm.refresh()
        first.complete(Unit)
        testScheduler.runCurrent()
        assertTrue(vm.roleFilterScope() in vm.refreshingScopes.value)
        second.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.refreshingScopes.value.isEmpty())
    }

    @Test fun transientNoticesAreLiveOnlyAndExplicitRetryIsImmediate() = runTest {
        val rows = listOf(session("s1", "cached"))
        coEvery { sessionRepo.listAllProfiles() } returns rows
        val vm = buildVm()
        advanceUntilIdle()
        val notices = mutableListOf<AppErrorCode>()
        fun observe() = backgroundScope.launch { vm.refreshNotices.collect { notices.add(it.second.code) } }
        val first = observe()
        runCurrent()
        coEvery { sessionRepo.listAllProfiles() } throws java.net.SocketTimeoutException()
        repeat(3) { index ->
            assertFalse(vm.recoverForForeground())
            runCurrent()
            assertEquals(if (index == 0) 0 else 1, notices.size)
        }
        assertEquals(AppErrorCode.CONNECTION_TIMEOUT, notices.single())
        first.cancel()
        runCurrent()
        vm.refresh()
        advanceUntilIdle()
        observe()
        runCurrent()
        assertEquals(1, notices.size)
        vm.refresh()
        runCurrent()
        assertEquals(2, notices.size)
        assertFalse(vm.recoverForForeground())
        coEvery { sessionRepo.listAllProfiles() } returns rows
        assertTrue(vm.checkPins(false))
        assertNull(vm.state.value.error)
        coEvery { sessionRepo.listAllProfiles() } throws java.net.SocketTimeoutException()
        assertFalse(vm.recoverForForeground())
        runCurrent()
        assertEquals(2, notices.size)
    }

    @Test fun sharedReadCountsOnceAndOwnerChangesResetTheStreak() {
        val feedback = SessionRefreshFeedback()
        val code = AppErrorCode.HERMES_UNREACHABLE
        val read = Any()
        val owner = "mac" to "login"
        repeat(2) { assertFalse(feedback.shouldNotify(owner, read, code, true)) }
        val second = Any()
        assertTrue(feedback.shouldNotify(owner, second, code, true))
        assertFalse(feedback.shouldNotify(owner, second, code, false))
        assertTrue(feedback.consume(second))
        assertFalse(feedback.consume(second))
        assertFalse(feedback.shouldNotify(owner, Any(), code, true))
        assertFalse(feedback.shouldNotify("other" to "login", Any(), code, true))
        assertFalse(feedback.shouldNotify("other" to "new", Any(), code, true))
        assertTrue(feedback.shouldNotify(owner, Any(), AppErrorCode.RPC_FAILED, true))
    }

    @Test fun missedNoticeDoesNotSilenceANewFailureWhenVisible() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s1", "cached"))
        val vm = buildVm()
        advanceUntilIdle()
        coEvery { sessionRepo.listAllProfiles() } throws java.net.SocketTimeoutException()
        repeat(2) { assertFalse(vm.recoverForForeground()) }
        var shown = 0
        backgroundScope.launch { vm.refreshNotices.collect { shown++ } }
        runCurrent()
        assertEquals(0, shown)
        repeat(2) {
            assertFalse(vm.recoverForForeground())
            runCurrent()
            assertEquals(1, shown)
        }
    }

    @Test fun explicitWaiterPromotesOnlySuppressedFailuresInEitherOrder() {
        val owner = "mac" to "login"
        for (code in listOf(AppErrorCode.CONNECTION_TIMEOUT, AppErrorCode.RPC_FAILED)) {
            for (automaticFirst in listOf(true, false)) {
                val feedback = SessionRefreshFeedback()
                val read = Any()
                val offers = listOf(automaticFirst, !automaticFirst).count { automatic ->
                    feedback.shouldNotify(owner, read, code, automatic)
                }
                assertEquals(1, offers)
                assertTrue(feedback.consume(read))
            }
        }
    }

    @Test fun listFailureMappingUsesOnlyRecognizedEvidence() {
        val error = sessionListFailure(HermesApiException(502, "private", "HR-CONN-006", "invalid-id"))
        assertTrue(error.localizedMessage(AppLanguage.ZH).contains("没有响应"))
        assertTrue(error.localizedMessage(AppLanguage.EN).contains("isn't responding"))
        assertFalse(error.sanitizedDiagnostic().contains("invalid-id"))
        assertEquals(AppErrorCode.RPC_FAILED, sessionListFailure(HermesApiException(502, "private")).code)
        assertEquals(AppErrorCode.RPC_FAILED, sessionListFailure(java.io.IOException("bad cursor")).code)
        assertEquals(AppErrorCode.CONNECTION_INTERRUPTED, sessionListFailure(java.net.SocketException()).code)
    }

    @Test fun emptyListFailureRemainsRetryableAndUnauthorizedStillRoutesToLogin() = runTest {
        coEvery { sessionRepo.listAllProfiles() } throws java.net.SocketTimeoutException()
        val vm = buildVm()
        advanceUntilIdle()
        assertTrue(requireNotNull(vm.state.value.error).retryable)
        assertTrue(vm.state.value.sessions.isEmpty())
        coEvery { sessionRepo.listAllProfiles() } throws HermesApiException(401, "denied")
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.state.value.unauthorized)
        assertNull(vm.state.value.error)
    }

    @Test fun listFailurePreservesHermesCodeAndRecoveryOutcome() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s1", "cached"))
        val vm = buildVm()
        advanceUntilIdle()
        coEvery { sessionRepo.listAllProfiles() } throws
            com.hermes.client.data.network.HermesApiException(502, "private body", "HR-CONN-006")
        assertFalse(vm.recoverForForeground())
        val error = requireNotNull(vm.state.value.error)
        assertEquals("HR-CONN-006", error.code.value)
        assertTrue(error.retryable)
        assertFalse(error.sanitizedDiagnostic().contains("private body"))
        assertEquals("s1", vm.state.value.sessions.single().id)
    }

    @Test fun failed_background_refresh_keeps_the_existing_list() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s1", "cached"))
        val vm = buildVm()
        advanceUntilIdle()
        assertEquals(listOf("s1"), vm.state.value.sessions.map { it.id })

        coEvery { sessionRepo.listAllProfiles() } throws RuntimeException("offline")
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf("s1"), vm.state.value.sessions.map { it.id })
        assertFalse(vm.state.value.loading)
        assertEquals(com.hermes.client.data.error.AppErrorCode.RPC_FAILED, vm.state.value.error?.code)
        val diagnostic = requireNotNull(vm.state.value.error).sanitizedDiagnostic()
        assertTrue(diagnostic.contains("RuntimeException"))
        assertFalse(diagnostic.contains("offline"))
    }

    // Regression: after a new chat's first message, the gateway auto-generates a title and pushes a
    // `session.title` WS event. The list must re-fetch on that event so the AI title replaces
    // "Untitled" — mirroring the desktop. Without this the new chat stays "Untitled" forever.
    @Test fun session_title_event_refreshes_the_list() = runTest {
        val events = kotlinx.coroutines.flow.MutableSharedFlow<com.hermes.client.data.network.ServerEvent>(extraBufferCapacity = 8)
        every { chatRepo.events } returns events
        var fetches = 0
        coEvery { sessionRepo.listAllProfiles() } coAnswers { fetches++; emptyList() }
        buildVm()
        advanceUntilIdle()
        val before = fetches

        events.emit(
            com.hermes.client.data.network.ServerEvent(
                type = "session.title",
                sessionId = "sk1",
                payload = buildJsonObject { put("title", "Fix the login bug") },
            ),
        )
        advanceUntilIdle()

        assertTrue("a session.title event must trigger a list refresh", fetches > before)
    }

    @Test fun message_complete_event_retries_list_refresh_for_delayed_persistence() = runTest {
        val events = kotlinx.coroutines.flow.MutableSharedFlow<com.hermes.client.data.network.ServerEvent>(extraBufferCapacity = 8)
        every { chatRepo.events } returns events
        var fetches = 0
        coEvery { sessionRepo.listAllProfiles() } coAnswers {
            fetches++
            if (fetches < 3) listOf(session("s1", "old")) else listOf(session("s1", "updated"))
        }
        val vm = buildVm()
        advanceUntilIdle()
        val before = fetches

        events.emit(
            com.hermes.client.data.network.ServerEvent(
                type = "message.complete",
                sessionId = "s1",
                payload = buildJsonObject { put("session_id", "s1"); put("text", "done") },
            ),
        )
        advanceUntilIdle()

        assertTrue(fetches >= before + 2)
        assertEquals("updated", vm.state.value.sessions.single().title)
    }

    // HG-104: every list fetch is a full limit=500 page. The old schedule fired three of them per
    // event (+250 ms, +1.5 s, +4.5 s) and restarted on each one, so a turn's event burst still
    // ended in three full pages. Now: one fetch per burst once events go quiet, plus one late
    // settle fetch only when the burst finished a turn.
    private fun titleEvent(id: String) = com.hermes.client.data.network.ServerEvent(
        type = "session.title", sessionId = id, payload = buildJsonObject { put("title", "t") },
    )

    private fun completeEvent(id: String) = com.hermes.client.data.network.ServerEvent(
        type = "message.complete", sessionId = id, payload = buildJsonObject { put("session_id", id) },
    )

    @Test fun an_event_burst_costs_one_list_fetch_after_it_goes_quiet() = runTest {
        val events = kotlinx.coroutines.flow.MutableSharedFlow<com.hermes.client.data.network.ServerEvent>(extraBufferCapacity = 32)
        every { chatRepo.events } returns events
        var fetches = 0
        coEvery { sessionRepo.listAllProfiles() } coAnswers { fetches++; emptyList() }
        buildVm()
        advanceUntilIdle()
        val before = fetches

        repeat(5) {
            events.emit(titleEvent("s$it"))
            testScheduler.advanceTimeBy(300L)
            testScheduler.runCurrent()
        }
        assertEquals("nothing while the burst is still going", before, fetches)

        testScheduler.advanceTimeBy(EVENT_REFRESH_DEBOUNCE_MS)
        testScheduler.runCurrent()
        assertEquals(before + 1, fetches)

        advanceUntilIdle()
        assertEquals("no settle pass without a finished turn", before + 1, fetches)
    }

    @Test fun a_finished_turn_adds_exactly_one_settle_fetch() = runTest {
        val events = kotlinx.coroutines.flow.MutableSharedFlow<com.hermes.client.data.network.ServerEvent>(extraBufferCapacity = 32)
        every { chatRepo.events } returns events
        var fetches = 0
        coEvery { sessionRepo.listAllProfiles() } coAnswers { fetches++; emptyList() }
        buildVm()
        advanceUntilIdle()
        val before = fetches

        events.emit(completeEvent("s1"))
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(EVENT_REFRESH_DEBOUNCE_MS + 1)
        testScheduler.runCurrent()
        assertEquals(before + 1, fetches)

        // A title that lands between the two passes restarts the burst but keeps its settle pass.
        events.emit(titleEvent("s1"))
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(EVENT_REFRESH_DEBOUNCE_MS + 1)
        testScheduler.runCurrent()
        assertEquals(before + 2, fetches)

        testScheduler.advanceTimeBy(EVENT_SETTLE_REFRESH_MS)
        testScheduler.runCurrent()
        assertEquals(before + 3, fetches)

        advanceUntilIdle()
        assertEquals("one settle pass, not a ladder", before + 3, fetches)
    }

    @Test fun list_preserves_all_profile_owners() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            session("s1", "mine", profile = "personal"),
            session("s2", "client", profile = "odos"),
        )
        val vm = buildVm() // active profile is "personal"
        advanceUntilIdle()

        assertEquals(listOf("s1", "s2"), vm.state.value.sessions.map { it.id })
        assertEquals(listOf("personal", "odos"), vm.state.value.sessions.map { it.profile })
    }

    @Test fun pinUsesOwningProfileAndRevealsOnlyAfterServerConfirmation() = runTest {
        val row = session("s2", "client", "odos").copy(pinned = false, deviceId = "mac")
        val updated = row.copy(pinned = true)
        coEvery { sessionRepo.listAllProfiles() } returns listOf(row)
        val vm = buildVm()
        advanceUntilIdle()
        coEvery { sessionRepo.setPinned(row, true) } returns Unit
        coEvery { sessionRepo.listAllProfiles() } returns listOf(updated)
        vm.togglePin(row)
        advanceUntilIdle()
        io.mockk.coVerify(exactly = 1) { sessionRepo.setPinned(row, true) }
        assertEquals(1L, vm.pinRevealRequests.value)
        assertTrue(vm.state.value.sessions.single().pinned == true)
        coEvery { sessionRepo.setPinned(updated, false) } throws java.io.IOException("offline")
        vm.togglePin(updated)
        advanceUntilIdle()
        assertEquals("HR-SESS-032", vm.rowMutationFailed.value?.code?.value)
        assertEquals(1L, vm.pinRevealRequests.value)
    }

    @Test fun migrationRequiresMatchingDeviceProfileAndKnownFlag() {
        val row = session("same", "one", "work").copy(deviceId = "mac", pinned = false)
        val tokens = setOf(PinStore.token("work", "same", "mac"))
        assertEquals(listOf(row), importablePins(tokens, listOf(row, row.copy(deviceId = "other"),
            row.copy(profile = "home"), row.copy(pinned = null), row.copy(deviceId = null))))
    }

    // Archiving must carry the session's profile, or the gateway PATCH 404s against the wrong
    // per-profile DB and the session never leaves the list (looks like "refresh doesn't work").
    @Test fun archive_passes_session_profile() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        val vm = buildVm()
        advanceUntilIdle()

        vm.archive(session("s1", "mine", profile = "personal"))
        advanceUntilIdle()
        io.mockk.coVerify { sessionRepo.archive("s1", archived = true, "personal") }
    }

    // HG-250: a refused row action must be named, not swallowed. Before this, runCatching had no
    // onFailure at all, so upstream's 409 client_upgrade_required (every write refused once
    // Hermes ≥ 0.22.5 fences mutations) read on the phone as "confirm did nothing".
    @Test fun archive_failure_surfaces_row_mutation_error() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.archive("s1", archived = true, "personal") } throws
            com.hermes.client.data.network.HermesApiException(409, "client_upgrade_required")
        val vm = buildVm()
        advanceUntilIdle()

        vm.archive(session("s1", "mine", profile = "personal"))
        advanceUntilIdle()

        val failure = vm.rowMutationFailed.value
        assertEquals("HR-SESS-026", failure?.code?.value)
        assertFalse(vm.rowMutationFailed.value!!.retryable)
        vm.clearRowMutationFailed()
        assertNull(vm.rowMutationFailed.value)
    }

    @Test fun rename_and_delete_failures_surface_their_own_codes() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.rename("s1", "new", "personal") } throws
            com.hermes.client.data.network.HermesApiException(409, "revision_conflict")
        coEvery { sessionRepo.delete("s1", "personal") } throws java.io.IOException("offline")
        val vm = buildVm()
        advanceUntilIdle()

        vm.rename(session("s1", "mine", profile = "personal"), "new")
        advanceUntilIdle()
        assertEquals("HR-SESS-028", vm.rowMutationFailed.value?.code?.value)
        assertFalse(vm.rowMutationFailed.value!!.retryable)

        vm.clearRowMutationFailed()
        vm.delete(session("s1", "mine", profile = "personal"))
        advanceUntilIdle()
        assertEquals("HR-SESS-027", vm.rowMutationFailed.value?.code?.value)
        assertFalse(vm.rowMutationFailed.value!!.retryable)
    }

    @Test fun setViewMode_persists_the_mode() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        val vm = buildVm()
        advanceUntilIdle()

        vm.setViewMode(ViewMode.BOTS)
        advanceUntilIdle()

        io.mockk.coVerify { viewModeStore.set(ViewMode.BOTS) }
    }

    @Test fun projects_derive_only_from_the_active_profiles_sessions() = runTest {
        // Scope rule (2026-08 redesign): projects follow the active profile like everything else.
        // The other tenant's repo must NOT appear even though listAllProfiles returns it.
        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("a", "/u/andrew/personal/travel-business", profile = "personal"),
            repoSession("b", "/u/andrew/work/clients/dito/Southington", profile = "dito"),
        )
        val vm = buildVm()
        advanceUntilIdle()

        vm.loadProjectTree() // what opening the Projects page does
        advanceUntilIdle()

        // The default project is always derived (first); the other tenant's repo is absent.
        assertEquals(
            listOf(DEFAULT_PROJECT_ID, "/u/andrew/personal/travel-business"),
            vm.projectsState.value.tree.map { it.id },
        )
    }

    // A profile switch rebuilds a tree that has already been loaded, so returning to the
    // Projects page after switching tenants never shows the previous tenant's folders. An
    // untouched tree is left alone — the page fetches for itself when it is opened.
    @Test fun profile_switch_rebuilds_an_already_loaded_tree() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("x", "/u/andrew/personal/inbound", profile = "personal"),
        )
        val vm = buildVm()
        advanceUntilIdle()
        assertTrue(vm.projectsState.value.tree.isEmpty()) // nobody opened Projects yet

        vm.loadProjectTree()
        advanceUntilIdle()
        assertEquals(listOf(DEFAULT_PROJECT_ID, "/u/andrew/personal/inbound"), vm.projectsState.value.tree.map { it.id })

        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("y", "/u/andrew/work/acme", profile = "work"),
        )
        activeProfileFlow.value = "work"
        advanceUntilIdle()
        assertEquals(listOf(DEFAULT_PROJECT_ID, "/u/andrew/work/acme"), vm.projectsState.value.tree.map { it.id })
    }

    /**
     * HG-54: the row actions are now shared with the Bots segment, so their refresh has to be too.
     *
     * `refresh()` only refills `sessions`, which the Bots segment does not render — it reads the
     * same endpoint separately. Archiving a bot row therefore succeeded upstream while the row sat
     * on screen until the next resume.
     *
     * Note what this is keyed on: the SESSION being a bot session, not the view mode. `viewMode` is
     * `WhileSubscribed`, so its `.value` reads SESSIONS whenever nothing is collecting it — this
     * test passes with no collector precisely because the rule does not consult it.
     */
    @Test fun rowActionsOnABotSessionReloadTheBotsList() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.botSessions() } returns listOf(bot("b1"), bot("b2"))
        val vm = buildVm()
        vm.loadBots()
        advanceUntilIdle()
        assertEquals(listOf("b1", "b2"), vm.state.value.botSessions.map { it.id })

        coEvery { sessionRepo.archive("b1", true, "personal", null) } returns Unit
        coEvery { sessionRepo.botSessions() } returns listOf(bot("b2"))
        vm.archive(bot("b1"))
        advanceUntilIdle()

        assertEquals(listOf("b2"), vm.state.value.botSessions.map { it.id })
    }

    /** The same reload, for the other two mutations that share the sheet. */
    @Test fun deleteAndRenameOnABotSessionReloadTheBotsList() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.botSessions() } returns listOf(bot("b1"), bot("b2"))
        val vm = buildVm()
        vm.loadBots()
        advanceUntilIdle()

        coEvery { sessionRepo.delete("b1", "personal", null) } returns Unit
        coEvery { sessionRepo.botSessions() } returns listOf(bot("b2"))
        vm.delete(bot("b1"))
        advanceUntilIdle()
        assertEquals(listOf("b2"), vm.state.value.botSessions.map { it.id })

        coEvery { sessionRepo.rename("b2", "新名字", "personal", null) } returns Unit
        coEvery { sessionRepo.botSessions() } returns listOf(bot("b2", title = "新名字"))
        vm.rename(bot("b2"), "新名字")
        advanceUntilIdle()
        assertEquals(listOf("新名字"), vm.state.value.botSessions.map { it.title })
    }

    /**
     * An ordinary session must NOT re-read the bots list — that is a second network call, and the
     * row the user touched cannot be in it.
     */
    @Test fun rowActionsOnAnOrdinarySessionLeaveTheBotsListAlone() = runTest {
        modeFlow.value = ViewMode.BOTS // even here: what matters is the session, not the segment
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.botSessions() } returns listOf(bot("b1"))
        val vm = buildVm()
        advanceUntilIdle()

        coEvery { sessionRepo.archive("s1", true, "personal", null) } returns Unit
        vm.archive(session("s1", "Hi"))
        advanceUntilIdle()

        io.mockk.coVerify(exactly = 0) { sessionRepo.botSessions() }
    }

    // The Chats list recovers the same way in either segment — Bots reads the same
    // cross-profile list and filters it client-side.
    @Test fun foregroundRecoveryRefreshesTheListInEitherSegment() = runTest {
        modeFlow.value = ViewMode.BOTS
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s1", "Hi"))
        val vm = buildVm()
        advanceUntilIdle()

        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("s1", "Hi"), session("s2", "There"))
        assertTrue(vm.recoverForForeground())
        assertEquals(setOf("s1", "s2"), vm.state.value.sessions.map { it.id }.toSet())
    }

    @Test fun foregroundRecoveryDiscardsAnOldMacResult() = runTest {
        val macA = mockk<com.hermes.client.data.auth.AccountSession> {
            every { accountId } returns "account"
            every { modelSyncGeneration } returns "login"
            every { selectedDeviceId } returns "mac-a"
        }
        val macB = mockk<com.hermes.client.data.auth.AccountSession> {
            every { accountId } returns "account"
            every { modelSyncGeneration } returns "login"
            every { selectedDeviceId } returns "mac-b"
        }
        val account = MutableStateFlow<com.hermes.client.data.auth.AccountSession?>(macA)
        val manager = mockk<com.hermes.client.data.auth.AccountSessionManager>(relaxed = true)
        every { manager.session } returns account
        every { manager.routingContext() } returns null
        coEvery { sessionRepo.listAllProfiles() } returns listOf(session("mac-a-old", "Old list"))
        val vm = buildVm(manager)
        advanceUntilIdle()

        val oldRequest = kotlinx.coroutines.CompletableDeferred<List<Session>>()
        coEvery { sessionRepo.listAllProfiles() } coAnswers { oldRequest.await() }
        val recovered = kotlinx.coroutines.CompletableDeferred<Boolean>()
        launch { recovered.complete(vm.recoverForForeground()) }
        testScheduler.runCurrent()
        account.value = macB
        oldRequest.complete(listOf(session("mac-a-late", "Stale result")))
        testScheduler.runCurrent()
        assertFalse(recovered.await())
        assertEquals(listOf("mac-a-old"), vm.state.value.sessions.map { it.id })

        val newRequest = kotlinx.coroutines.CompletableDeferred<List<Session>>()
        coEvery { sessionRepo.listAllProfiles() } coAnswers { newRequest.await() }
        vm.refresh()
        testScheduler.runCurrent()
        assertTrue(vm.state.value.loading)
        assertTrue(vm.state.value.sessions.isEmpty())
        assertTrue(vm.refreshingScopes.value.isEmpty())
        newRequest.complete(emptyList())
        advanceUntilIdle()
    }

    @Test fun foregroundRecoveryRefreshesTheArchiveAndReportsFailure() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        coEvery { sessionRepo.archivedAllProfiles() } returns listOf(
            session("x", "Old chat", profile = "personal"),
            session("y", "Other tenant", profile = "work"),
        )
        val vm = buildVm()
        advanceUntilIdle()

        assertTrue(vm.recoverArchivedForForeground())
        assertEquals(listOf("x", "y"), vm.archivedState.value.sessions.map { it.id })

        coEvery { sessionRepo.archivedAllProfiles() } throws RuntimeException("net down")
        assertFalse(vm.recoverArchivedForForeground())
        assertTrue(vm.archivedState.value.error != null)
    }

    // ── The two project data sources ───────────────────────────────────────────────────────
    // Upstream's projects.* take no profile param and always resolve the DEFAULT profile's
    // projects.db, so only that tenant may read and edit the gateway's list.

    private fun serverProject(id: String, label: String, path: String, auto: Boolean = false) =
        com.hermes.client.domain.Project(
            id = id, label = label, path = path, color = "hsl(30 68% 58%)", icon = "rocket",
            isAuto = auto, sessionCount = 2, lastActive = null,
            repos = emptyList(), previewSessions = emptyList(),
        )

    @Test fun the_default_profile_reads_the_gateways_own_project_list() = runTest {
        every { profileManager.list } returns MutableStateFlow(
            listOf(com.hermes.client.data.network.ProfileDto(name = "personal", isDefault = true)),
        )
        coEvery { projectsRepo.tree(any()) } returns com.hermes.client.domain.ProjectTree(
            projects = listOf(serverProject("p_a1", "Hermes Remote", "/u/andrew/hr")),
            activeId = null,
        )
        val vm = buildVm()
        advanceUntilIdle()
        vm.loadProjectTree()
        advanceUntilIdle()

        assertTrue(vm.projectsState.value.managed)
        assertEquals(listOf("p_a1"), vm.projectsState.value.tree.map { it.id })
        // The name, glyph and colour only exist server-side — derivation can never produce them.
        assertEquals("Hermes Remote", vm.projectsState.value.tree.single().label)
        assertEquals("rocket", vm.projectsState.value.tree.single().icon)
        io.mockk.coVerify { projectsRepo.tree(any()) }
    }

    @Test fun another_profile_stays_on_the_derived_read_only_list() = runTest {
        every { profileManager.list } returns MutableStateFlow(
            listOf(com.hermes.client.data.network.ProfileDto(name = "work", isDefault = true)),
        )
        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("x", "/u/andrew/personal/inbound", profile = "personal"),
        )
        val vm = buildVm()
        advanceUntilIdle()
        vm.loadProjectTree()
        advanceUntilIdle()

        assertFalse(vm.projectsState.value.managed)
        assertEquals(
            listOf(DEFAULT_PROJECT_ID, "/u/andrew/personal/inbound"),
            vm.projectsState.value.tree.map { it.id },
        )
        io.mockk.coVerify(exactly = 0) { projectsRepo.tree(any()) }
    }

    /**
     * Upstream calls the no-project bucket `__no_project__`; this app has always called it
     * 「默认项目」, pins it first and creates into it with no cwd. Renaming it on the way in keeps
     * every one of those conventions working against the server list.
     */
    @Test fun the_upstream_no_project_bucket_becomes_this_apps_default_project() = runTest {
        every { profileManager.list } returns MutableStateFlow(
            listOf(com.hermes.client.data.network.ProfileDto(name = "personal", isDefault = true)),
        )
        coEvery { projectsRepo.tree(any()) } returns com.hermes.client.domain.ProjectTree(
            projects = listOf(
                serverProject("p_a1", "Hermes Remote", "/u/andrew/hr"),
                serverProject("__no_project__", "Home", "/u/andrew").copy(isNoProject = true),
            ),
            activeId = null,
        )
        val vm = buildVm()
        advanceUntilIdle()
        vm.loadProjectTree()
        advanceUntilIdle()

        // Renamed AND pulled to the front, which is where the design pins it.
        assertEquals(DEFAULT_PROJECT_ID, vm.projectsState.value.tree.first().id)
        assertEquals(listOf(DEFAULT_PROJECT_ID, "p_a1"), vm.projectsState.value.tree.map { it.id })
    }

    @Test fun creating_a_project_writes_it_then_rebuilds_the_list() = runTest {
        every { profileManager.list } returns MutableStateFlow(
            listOf(com.hermes.client.data.network.ProfileDto(name = "personal", isDefault = true)),
        )
        coEvery { projectsRepo.tree(any()) } returns com.hermes.client.domain.ProjectTree(emptyList(), null)
        val vm = buildVm()
        advanceUntilIdle()

        vm.createProject("Hermes Remote", "/u/andrew/hr", "rocket", "hsl(30 68% 58%)")
        advanceUntilIdle()

        io.mockk.coVerify { projectsRepo.create("Hermes Remote", "/u/andrew/hr", "rocket", "hsl(30 68% 58%)") }
        // Membership is recomputed by path upstream, so the list has to be re-read, not patched.
        io.mockk.coVerify(atLeast = 1) { projectsRepo.tree(any()) }
    }

    /** A rejected edit surfaces as a registered code and never blanks the list already on screen. */
    @Test fun a_failed_edit_reports_a_code_and_keeps_the_list() = runTest {
        every { profileManager.list } returns MutableStateFlow(
            listOf(com.hermes.client.data.network.ProfileDto(name = "personal", isDefault = true)),
        )
        coEvery { projectsRepo.tree(any()) } returns com.hermes.client.domain.ProjectTree(
            projects = listOf(serverProject("p_a1", "Hermes Remote", "/u/andrew/hr")),
            activeId = null,
        )
        coEvery { projectsRepo.update(any(), any(), any(), any()) } throws
            com.hermes.client.data.network.GatewayRpcException(5063, "name required")
        val vm = buildVm()
        advanceUntilIdle()
        vm.loadProjectTree()
        advanceUntilIdle()

        vm.updateProject("p_a1", name = "")
        advanceUntilIdle()

        assertEquals(
            com.hermes.client.data.error.AppErrorCode.PROJECT_NAME_INVALID,
            vm.projectsState.value.editError?.code,
        )
        assertEquals(listOf("p_a1"), vm.projectsState.value.tree.map { it.id })
        assertNull(vm.projectsState.value.error)

        vm.clearProjectEditError()
        assertNull(vm.projectsState.value.editError)
    }

    /** Removing the grouping must also leave the project you were standing inside. */
    @Test fun removing_the_open_project_exits_the_drill_in() = runTest {
        every { profileManager.list } returns MutableStateFlow(
            listOf(com.hermes.client.data.network.ProfileDto(name = "personal", isDefault = true)),
        )
        coEvery { projectsRepo.tree(any()) } returns com.hermes.client.domain.ProjectTree(
            projects = listOf(serverProject("p_a1", "Hermes Remote", "/u/andrew/hr")),
            activeId = null,
        )
        coEvery { projectsRepo.projectSessions("p_a1") } returns null
        val vm = buildVm()
        advanceUntilIdle()
        vm.loadProjectTree()
        advanceUntilIdle()
        vm.enterProject(vm.projectsState.value.tree.single())
        advanceUntilIdle()
        assertEquals("p_a1", vm.projectsState.value.scope?.id)

        coEvery { projectsRepo.tree(any()) } returns com.hermes.client.domain.ProjectTree(emptyList(), null)
        vm.deleteProject("p_a1")
        advanceUntilIdle()

        assertNull(vm.projectsState.value.scope)
        io.mockk.coVerify { projectsRepo.delete("p_a1") }
    }

    @Test fun loadProjectTree_sets_error_on_failure() = runTest {
        // First call (Sessions init refresh) succeeds; the Projects build then fails.
        coEvery { sessionRepo.listAllProfiles() } returns emptyList() andThenThrows RuntimeException("net down")
        val vm = buildVm()
        advanceUntilIdle()

        vm.loadProjectTree()
        advanceUntilIdle()

        assertFalse(vm.projectsState.value.loading)
        assertTrue(vm.projectsState.value.error != null)
    }

    @Test fun enterProject_sets_scope_then_exit_clears_it() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns emptyList()
        // A derived project already carries its sessions — enterProject just scopes to it (no fetch).
        val project = com.hermes.client.domain.Project(
            id = "/u/andrew/p", label = "p", path = "/u/andrew/p", color = null, icon = null,
            isAuto = true, sessionCount = 1, lastActive = null,
            repos = listOf(
                com.hermes.client.domain.ProjectRepo("/u/andrew/p", "p", "/u/andrew/p", 1, listOf(
                    com.hermes.client.domain.ProjectLane("all", "", null, true, listOf(session("s1", "Hi"))),
                )),
            ),
            previewSessions = emptyList(),
        )
        val vm = buildVm()
        advanceUntilIdle()

        vm.enterProject(project)
        advanceUntilIdle()
        assertEquals("/u/andrew/p", vm.projectsState.value.scope?.id)
        assertEquals("s1", vm.projectsState.value.scope?.repos?.single()?.lanes?.single()?.sessions?.single()?.id)

        vm.exitProject()
        assertNull(vm.projectsState.value.scope)
    }

    @Test fun foregroundRecoveryKeepsTheOpenProjectAndRefreshesItsSessions() = runTest {
        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("s1", "/u/andrew/p"),
        )
        val vm = buildVm()
        advanceUntilIdle()
        vm.loadProjectTree()
        advanceUntilIdle()
        vm.enterProject(vm.projectsState.value.tree.single { it.id != DEFAULT_PROJECT_ID })

        coEvery { sessionRepo.listAllProfiles() } returns listOf(
            repoSession("s1", "/u/andrew/p"),
            repoSession("s2", "/u/andrew/p"),
        )
        assertTrue(vm.recoverProjectsForForeground())

        assertEquals("/u/andrew/p", vm.projectsState.value.scope?.id)
        val ids = vm.projectsState.value.scope?.repos?.single()?.lanes?.single()?.sessions
            ?.map { it.id }
        assertEquals(setOf("s1", "s2"), ids?.toSet())
    }

    // Regression: exitProject must cancel an in-flight enterProject so a stale projectSessions
    // result does NOT resurrect the scope. The old code had no job tracking, so rapid exit
    // after enter would let the delayed fetch complete and set scope back to the hydrated
    // project (looking like the user can't leave the detail view). This test verifies the race
    // is fixed: exitProject cancels the pending fetch, scope stays null.

    // ── Projects: creation rule and move-to-project ──────────────────────────────────────────

    @Test fun createSession_in_a_project_passes_its_cwd_and_flags_a_silent_fallback() = runTest {
        // The gateway falls back to its launch dir when the requested folder is gone (HR-SESS-006).
        coEvery { chatRepo.createSession("default", "/u/proj") } returns
            com.hermes.client.data.repository.CreatedSession("s9", "/Users/me")
        val vm = buildVm()
        advanceUntilIdle()

        val result = vm.createSession("/u/proj")

        assertEquals("s9", result.id)
        assertTrue(result.fellBackToDefault)
        coVerify(exactly = 0) { projectPrefs.setDefaultProjectPath(any()) }
    }

    @Test fun createSession_in_a_project_that_exists_is_not_a_fallback() = runTest {
        coEvery { chatRepo.createSession("default", "/u/proj") } returns
            com.hermes.client.data.repository.CreatedSession("s9", "/u/proj/")
        val vm = buildVm()
        advanceUntilIdle()

        assertFalse(vm.createSession("/u/proj").fellBackToDefault)
    }

    @Test fun create_failure_reaches_the_fab_instead_of_becoming_a_silent_null() = runTest {
        coEvery { chatRepo.createSession("default", null) } throws
            com.hermes.client.data.network.GatewayResponseTimeoutException("gateway response timeout")
        val vm = buildVm()
        advanceUntilIdle()

        val error = runCatching { vm.createSession(null) }.exceptionOrNull()
        assertTrue(error is com.hermes.client.data.network.GatewayResponseTimeoutException)
        coVerify(exactly = 0) { sessionRepo.bindConversation(any(), any(), any()) }
    }

    @Test fun top_level_create_lands_in_the_default_project_and_teaches_its_path() = runTest {
        coEvery { chatRepo.createSession("default", null) } returns
            com.hermes.client.data.repository.CreatedSession("s1", "/Users/me/")
        val vm = buildVm()
        advanceUntilIdle()

        val result = vm.createSession(null)

        assertEquals("s1", result.id)
        assertFalse(result.fellBackToDefault)
        coVerify { projectPrefs.setDefaultProjectPath("/Users/me/") }
    }

    @Test fun create_restores_selected_mac_and_returns_that_device_affinity() = runTest {
        val accountSessions = mockk<com.hermes.client.data.auth.AccountSessionManager>()
        every { accountSessions.session } returns MutableStateFlow(null)
        every { accountSessions.routingContext() } returns null
        every { accountSessions.transportRoutingContext() } returns null
        every { accountSessions.restoreSelectedDeviceRoute() } returns true
        every { sessionRepo.currentDeviceId() } returns "mac-default"
        coEvery { chatRepo.createSession("default", null) } returns
            com.hermes.client.data.repository.CreatedSession("s-device", "/Users/me/")
        val vm = buildVm(accountSessions)
        advanceUntilIdle()

        val result = vm.createSession()

        assertEquals("mac-default", result.deviceId)
        io.mockk.verify { accountSessions.restoreSelectedDeviceRoute() }
        io.mockk.verify { chatRepo.reconnect() }
        io.mockk.verify { sessionRepo.bindConversation("default", "s-device", "mac-default") }
    }

    @Test fun moveToProject_maps_gateway_refusals_to_registered_errors() = runTest {
        coEvery { chatRepo.moveWorkspace(any(), any(), any()) } throws
            com.hermes.client.data.network.GatewayRpcException(4009, "session busy")
        val vm = buildVm()
        advanceUntilIdle()
        val project = deriveProjectsFromSessions(listOf(repoSession("a", "/u/proj"))).first { it.id == "/u/proj" }

        val error = vm.moveToProject(session("x", "x"), project)

        assertEquals(com.hermes.client.data.error.AppErrorCode.SESSION_BUSY, error?.code)
        coVerify { chatRepo.moveWorkspace("x", "/u/proj", "personal") }
    }

    @Test fun moveToProject_refuses_a_target_without_a_known_path() = runTest {
        val vm = buildVm()
        advanceUntilIdle()
        val default = deriveProjectsFromSessions(emptyList()).first() // launch dir not learned yet

        val error = vm.moveToProject(session("x", "x"), default)

        assertEquals(com.hermes.client.data.error.AppErrorCode.PROJECT_FOLDER_MISSING, error?.code)
        coVerify(exactly = 0) { chatRepo.moveWorkspace(any(), any(), any()) }
    }
}
