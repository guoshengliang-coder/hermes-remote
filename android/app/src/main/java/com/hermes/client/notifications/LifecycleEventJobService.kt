package com.hermes.client.notifications

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.hermes.client.data.repository.LifecycleEventRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Fifteen-minute OS-managed fallback when live background monitoring is unavailable or idle. */
@AndroidEntryPoint
class LifecycleEventJobService : JobService() {
    @Inject lateinit var events: LifecycleEventRepository
    @Inject lateinit var dispatcher: LifecycleNotificationDispatcher
    @Inject lateinit var channelHealth: ChannelHealthWatcher

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                // Not gated on the notification switch: the sync folds cross-device run state
                // (HG-142), and the projector inside already shows no card when notifications are
                // off. Skipping the fetch left a notifications-off user with permanently stale
                // session status on the fallback cadence too.
                events.sync { batch -> dispatcher.dispatch(batch) }
                // One extra call on a wake-up that was happening anyway; never its own timer.
                runCatching { channelHealth.check() }
                jobFinished(params, false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                jobFinished(params, true)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = null
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

object LifecycleEventJobScheduler {
    private const val JOB_ID = 0x484C43
    private const val PERIOD_MS = 15 * 60 * 1000L

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        // Application.onCreate also runs when JobScheduler wakes this process. Re-submitting the
        // same ID from that startup path can replace the job that is currently executing.
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val info = JobInfo.Builder(JOB_ID, ComponentName(context, LifecycleEventJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(PERIOD_MS)
            .build()
        scheduler.schedule(info)
    }

    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }
}
