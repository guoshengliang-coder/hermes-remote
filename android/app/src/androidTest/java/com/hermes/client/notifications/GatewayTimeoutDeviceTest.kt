package com.hermes.client.notifications

import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in only on a disposable emulator with a shortened dataSync quota (ANDROID_SMOKE.md). */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class GatewayTimeoutDeviceTest {
    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val activity = ActivityScenarioRule(ComponentActivity::class.java)

    @Test fun systemTimeoutStopsServiceAndBlocksRestart() {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        assumeTrue(InstrumentationRegistry.getArguments().getString("shortQuota") == "true")
        hilt.inject()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val budget = GatewayConnectionService.backgroundBudget
        budget.enterForeground()
        try {
            activity.scenario.onActivity { assertTrue(GatewayConnectionService.start(it)) }
            val start = SystemClock.elapsedRealtime()
            SystemClock.sleep(1000)
            assertFalse(budget.exhausted.value)
            activity.scenario.moveToState(Lifecycle.State.CREATED)
            while (!budget.exhausted.value && SystemClock.elapsedRealtime() - start < 25_000) {
                SystemClock.sleep(100)
            }
            assertTrue("system timeout missing", budget.exhausted.value)
            assertFalse(GatewayConnectionService.start(context))
            SystemClock.sleep(6000) // Survive the system stop grace period.
        } finally {
            GatewayConnectionService.stop(context)
            budget.enterForeground()
        }
    }
}
