package com.hermes.client.ui.sessions

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionRefreshNoticesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun leavingAndReenteringTheListDoesNotShowAnOldNotice() {
        val events = MutableSharedFlow<Pair<ListOwner, AppError>>(extraBufferCapacity = 1)
        val notice = ("mac" to "login") to AppError(AppErrorCode.HERMES_UNREACHABLE, true)
        val visible = mutableStateOf(true)
        var shown = 0
        compose.setContent {
            if (visible.value) SessionRefreshNotices(events) { _, _ -> shown++ }
        }
        compose.runOnIdle { events.tryEmit(notice) }
        compose.runOnIdle {
            assertEquals(1, shown)
            visible.value = false
        }
        compose.runOnIdle {
            events.tryEmit(notice)
            visible.value = true
        }
        compose.runOnIdle {
            assertEquals(1, shown)
            events.tryEmit(notice)
        }
        compose.runOnIdle { assertEquals(2, shown) }
    }
}
