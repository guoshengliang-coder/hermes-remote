package com.hermes.client.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.hermes.client.data.diagnostics.DebugLog
import java.util.UUID

/** Registered only for this service instance. An orphaned alarm cannot cold-start the app. */
internal class GatewayDeadlineReceiver(
    private val context: Context,
    private val onDeadline: () -> Unit,
) : BroadcastReceiver() {
    val action = "com.hermes.remote.GATEWAY_DEADLINE." + UUID.randomUUID()
    private var pending: PendingIntent? = null
    private var registered = false

    override fun onReceive(context: Context, intent: Intent) {
        if (registered && intent.action == action) onDeadline()
    }

    fun schedule(remaining: Long) {
        try {
            ContextCompat.registerReceiver(context, this, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            val intent = Intent(action).setPackage(context.packageName).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
            val operation = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            pending = operation
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + remaining, operation,
            )
        } catch (_: RuntimeException) {
            cancel()
            DebugLog.log("service", "background deadline unavailable")
        }
    }

    fun cancel() {
        if (registered) {
            registered = false
            try {
                context.unregisterReceiver(this)
            } catch (_: IllegalArgumentException) {
                // The service context already released its receivers.
            }
        }
        val operation = pending ?: return
        pending = null
        try {
            context.getSystemService(AlarmManager::class.java).cancel(operation)
        } catch (_: RuntimeException) {
            DebugLog.log("service", "background deadline cancellation unavailable")
        }
    }
}
