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

    private fun assertStopped(service: GatewayConnectionService) {
        val shadow = shadowOf(service)
        assertTrue(shadow.isForegroundStopped)
        assertTrue(shadow.notificationShouldRemoved)
        assertTrue(shadow.isStoppedBySelf)
    }
}
