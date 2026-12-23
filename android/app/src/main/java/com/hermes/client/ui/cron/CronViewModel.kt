package com.hermes.client.ui.cron

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.client.data.network.CronJobDto
import com.hermes.client.data.network.HermesApiException
import com.hermes.client.data.repository.ProfileManager
import com.hermes.client.data.repository.ToolsRepository
import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.ui.localization.LocalizedText
import com.hermes.client.ui.localization.localizedText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class CronAction { PAUSE, RESUME, RUN, DELETE }

/**
 * A short failure line for a cron screen: what failed, then the code that failed it.
 *
 * The code is read off the throwable — the server's own stable code when this build knows it,
 * `HR-CRON-003` when it does not. Before HG-51 every one of these strings ended in a hand-typed
 * 「（HR-RPC-001）」 regardless of what had happened, which is a transport code asserting a cause
 * nobody had read off the wire. Shared by the list, the detail page and the editor so the next one
 * cannot drift back to a literal.
 */
internal fun cronFailureText(zh: String, en: String, error: Throwable): LocalizedText {
    val code = AppErrorCode.fromValue((error as? HermesApiException)?.errorCode)
        ?: AppErrorCode.CRON_ACTION_FAILED
    return localizedText("$zh（${code.value}）", "$en (${code.value})")
}

data class CronUiState(
    val jobs: List<CronJobDto> = emptyList(),
    val profile: String? = null,
    val loading: Boolean = true,
    val sampledAt: Long = 0,
    val error: AppError? = null,
    val message: LocalizedText? = null,
)

@HiltViewModel
class CronViewModel @Inject constructor(
    private val tools: ToolsRepository,
    profileManager: ProfileManager,
    private val cron: CronSnapshots = CronSnapshots(tools, profileManager),
) : ViewModel() {
    private val _state = MutableStateFlow(CronUiState())
    val state: StateFlow<CronUiState> = _state.asStateFlow()

    private var displayed: CronSnapshots.Scope? = null
    private var loadVersion = 0L

    init {
        viewModelScope.launch { cron.scopes.collect { load() } }
        viewModelScope.launch {
            cron.snapshots.collect { sample ->
                if (sample != null && sample.scope === cron.scope()) show(sample)
            }
        }
    }

    private fun show(sample: CronSnapshots.Snapshot) {
        val current = if (displayed === sample.scope) _state.value else CronUiState()
        displayed = sample.scope
        _state.value = current.copy(
            jobs = sample.jobs, sampledAt = sample.sampledAt, profile = sample.scope.owner.profile,
            loading = false, error = null,
        )
    }

    fun load() = viewModelScope.launch {
        val scope = cron.scope()
        cron.invalidatePendingReads()
        val version = ++loadVersion
        if (displayed !== scope) {
            displayed = scope
            _state.value = CronUiState(profile = scope.owner.profile)
            cron.snapshots.value?.takeIf { it.scope === scope }?.let(::show)
        }
        val before = cron.snapshots.value
        _state.value = _state.value.copy(loading = true, error = null)
        runCatching { cron.refresh(scope) }
            .onSuccess {
                if (version == loadVersion && scope === cron.scope()) cron.snapshots.value?.let(::show)
            }
            .onFailure {
                if (version != loadVersion || scope !== cron.scope() || cron.snapshots.value !== before) return@onFailure
                _state.value = _state.value.copy(
                    loading = false,
                    error = AppError(AppErrorCode.RPC_FAILED, retryable = true, technicalCause = it.message, stage = "cron_load"),
                )
            }
    }

    fun runAction(jobId: String, name: String, action: CronAction) = viewModelScope.launch {
        val scope = cron.scope()
        if (scope !== displayed) return@launch
        val p = _state.value.profile
        val lastRunBefore = _state.value.jobs.firstOrNull { it.id == jobId }?.lastRunAt
        val outcome = runCatching {
            when (action) {
                CronAction.PAUSE -> tools.pauseCron(jobId, p)
                CronAction.RESUME -> tools.resumeCron(jobId, p)
                CronAction.RUN -> tools.triggerCron(jobId, p)
                CronAction.DELETE -> tools.deleteCron(jobId, p)
            }
        }
        // A timed-out or claim-racing 「立即运行」 is not failed until the job record says so.
        if (scope !== cron.scope()) return@launch
        val startedInBackground = action == CronAction.RUN &&
            triggerStartedDespiteFailure(jobId, p, lastRunBefore, outcome.exceptionOrNull())
        if (scope !== cron.scope()) return@launch
        val started = localizedText(
            "已触发 $name，正在后台运行",
            "Triggered $name — running in the background",
        )
        val message = outcome.fold(
            onSuccess = {
                when (action) {
                    CronAction.PAUSE -> localizedText("已暂停 $name", "Paused $name")
                    CronAction.RESUME -> localizedText("已恢复 $name", "Resumed $name")
                    CronAction.RUN -> localizedText("已触发 $name", "Triggered $name")
                    CronAction.DELETE -> localizedText("已删除 $name", "Deleted $name")
                }
            },
            // The code comes from the failure, not from a literal typed beside the verb (HG-51).
            // All four of these used to end in 「（HR-RPC-001）」 whatever had actually gone wrong.
            // The toast names the job first: that is what the user was looking at.
            onFailure = { error ->
                when (action) {
                    CronAction.PAUSE -> cronFailureText("无法暂停 $name", "Couldn't pause $name", error)
                    CronAction.RESUME -> cronFailureText("无法恢复 $name", "Couldn't resume $name", error)
                    CronAction.RUN -> cronFailureText("无法触发 $name", "Couldn't trigger $name", error)
                    CronAction.DELETE -> cronFailureText("无法删除 $name", "Couldn't delete $name", error)
                }
            },
        )
        _state.value = _state.value.copy(message = if (startedInBackground) started else message)
        if (outcome.isSuccess || startedInBackground) {
            runCatching { cron.refresh(scope) }
        }
    }

    /**
     * Whether an uncertain 「立即运行」 failure nevertheless started the job.
     *
     * `POST .../trigger` runs the job synchronously upstream, so any run longer than the REST
     * timeout answers with a timeout while executing to completion on the Mac. `fire_claim` is the
     * live proof of that ([CronJobDto.isRunning]); a moved `last_run_at` catches the run that
     * finished between the timeout and this question. A job that cannot be re-read answers no, so
     * a genuinely unreachable gateway still reports the failure it is.
     */
    private suspend fun triggerStartedDespiteFailure(
        jobId: String,
        profile: String?,
        lastRunBefore: String?,
        error: Throwable?,
    ): Boolean {
        if (error?.isUncertainCronTrigger() != true) return false
        val job = runCatching { tools.cronJob(jobId, profile) }.getOrNull() ?: return false
        return job.isRunning || (job.lastRunAt != null && job.lastRunAt != lastRunBefore)
    }

    fun clearMessage() { _state.value = _state.value.copy(message = null) }
}
