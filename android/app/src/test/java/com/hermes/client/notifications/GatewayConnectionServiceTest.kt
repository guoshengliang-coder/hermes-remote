package com.hermes.client.notifications

import android.app.Application
import android.content.pm.ServiceInfo
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// These tests invoke the callbacks directly. System timeout delivery is a device smoke test.
@Config(sdk = [34], application = Application::class)
class GatewayConnectionServiceTest {
    @Test
    fun untypedTimeoutDemotesAndStopsService() {
        val service = Robolectric.buildService(GatewayConnectionService::class.java).get()
        service.onTimeout(1)
        assertStopped(service)
    }

    @Test
    fun dataSyncTimeoutDemotesAndStopsService() {
        val service = Robolectric.buildService(GatewayConnectionService::class.java).get()
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertStopped(service)
    }

    @Test
    fun queuedStartAfterTimeoutCannotLeaveServiceSticky() {
        val service = Robolectric.buildService(GatewayConnectionService::class.java).get()
        service.onTimeout(1)
        org.junit.Assert.assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(null, 0, 2))
        assertStopped(service)
    }

    @Test
    fun wakeupOnlyReachesTheCurrentServiceInstance() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(android.app.AlarmManager::class.java)
        val alarms = shadowOf(manager)
        fun deliver(action: String) {
            context.sendBroadcast(android.content.Intent(action).setPackage(context.packageName))
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        var calls = 0
        val old = GatewayDeadlineReceiver(context) { calls += 10 }
        val current = GatewayDeadlineReceiver(context) { calls++ }
        old.schedule(5000)
        current.schedule(6000)
        old.cancel()
        try {
            val alarm = alarms.scheduledAlarms.single()
            org.junit.Assert.assertEquals(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, alarm.getType())
            assertTrue(alarm.isAllowWhileIdle)
            deliver(old.action)
            deliver(current.action)
            org.junit.Assert.assertEquals(1, calls)
        } finally {
            current.cancel()
        }
        assertTrue(alarms.scheduledAlarms.isEmpty())
        deliver(current.action)
        org.junit.Assert.assertEquals(1, calls)
    }

    private fun assertStopped(service: GatewayConnectionService) {
        val shadow = shadowOf(service)
        assertTrue(shadow.isForegroundStopped)
        assertTrue(shadow.notificationShouldRemoved)
        assertTrue(shadow.isStoppedBySelf)
    }
}
