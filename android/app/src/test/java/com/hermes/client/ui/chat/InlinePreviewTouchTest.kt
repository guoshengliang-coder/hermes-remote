package com.hermes.client.ui.chat

import android.view.MotionEvent
import android.view.MotionEvent.*
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InlinePreviewTouchTest {
    private val events = mutableListOf<Pair<Int, Float>>()
    private var taps = 0
    private val view by lazy {
        object : InlinePreviewWebView(RuntimeEnvironment.getApplication(), { taps++ }) {
            override fun sendToPage(event: MotionEvent) {
                events += event.actionMasked to event.x
            }
        }
    }

    private fun touch(action: Int, x: Float = 100f, y: Float = 100f, time: Long = 10) {
        val event = MotionEvent.obtain(0, time, action, x, y, 0)
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test fun heldDragReachesPageBeforeReleaseAndCanReverse() {
        touch(ACTION_DOWN)
        touch(ACTION_MOVE, 101f)
        assertEquals(0, events.size)
        touch(ACTION_MOVE, 210f, time = 1200)
        touch(ACTION_MOVE, 60f, time = 1250)
        assertEquals(listOf(ACTION_DOWN to 100f, ACTION_MOVE to 210f, ACTION_MOVE to 60f), events)
        touch(ACTION_UP, 60f, time = 1300)
        assertEquals(ACTION_UP to 60f, events.last())
        assertEquals(0, taps)
    }

    @Test fun verticalDragStaysWithChatEvenAfterTurning() {
        touch(ACTION_DOWN)
        touch(ACTION_MOVE, y = 220f)
        touch(ACTION_MOVE, 240f)
        touch(ACTION_UP)
        assertEquals(0, events.size)
    }

    @Test fun interruptionsCancelOnceAndNextTapStillWorks() {
        for (stop in listOf(ACTION_CANCEL, ACTION_POINTER_DOWN)) {
            events.clear()
            touch(ACTION_DOWN)
            touch(ACTION_MOVE, 210f)
            touch(stop)
            touch(ACTION_UP)
            touch(ACTION_DOWN)
            touch(ACTION_UP)
            assertEquals(listOf(ACTION_DOWN, ACTION_MOVE, ACTION_CANCEL, ACTION_DOWN, ACTION_UP), events.map { it.first })
        }
        assertEquals(2, taps)
    }
}
