package com.hermes.client.data.auth

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class ConversationDevicePreferencesTest {
    @Test fun unchangedBindingsNeverOpenAnEditor() {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString(any(), null) } returns "mac"
        updateConversationDevicePreferences(prefs, sequenceOf("already-bound"), "mac")
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun changedAndUnreadableBindingsAreReplacedWithOneApply() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.edit() } returns editor
        every { prefs.getString("same", null) } returns "mac"
        every { prefs.getString("new", null) } returns null
        every { prefs.getString("old", null) } returns "previous-mac"
        every { prefs.getString("unreadable", null) } throws SecurityException()
        every { prefs.getString("wrong-type", null) } throws ClassCastException()

        updateConversationDevicePreferences(
            prefs, sequenceOf("same", "new", "old", "unreadable", "wrong-type"), "mac",
        )

        verify(exactly = 0) { editor.putString("same", any()) }
        verify(exactly = 1) { prefs.edit() }
        verify(exactly = 1) { editor.apply() }
        for (changed in listOf("new", "old", "unreadable", "wrong-type")) {
            verify(exactly = 1) { editor.putString(changed, "mac") }
        }
    }
    @Test fun repeatedBatchSkipsIndividualReadsRegardlessOfOrder() {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString("last_complete_conversation_device_batch", null) } returns "123\nmac\nrow-a\nrow-b"
        updateConversationDevicePreferences(prefs, sequenceOf("row-b", "row-a"), "mac", batchEpoch = 123)
        verify(exactly = 0) { prefs.getString("row-a", null) }
        verify(exactly = 0) { prefs.getString("row-b", null) }
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun newBatchPublishesMarkerAndBindingsInSameEdit() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.getString(any(), null) } returns null
        every { prefs.edit() } returns editor
        updateConversationDevicePreferences(prefs, sequenceOf("row"), "mac", batchEpoch = 123)
        verify(exactly = 1) { editor.putString("row", "mac") }
        verify(exactly = 1) { editor.putString("last_complete_conversation_device_batch", "123\nmac\nrow") }
        verify(exactly = 1) { editor.apply() }
    }
    @Test fun staleInstallationMarkerDoesNotSkipRepair() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.edit() } returns editor
        every { prefs.getString("last_complete_conversation_device_batch", null) } returns "122\nmac\nrow"
        every { prefs.getString("row", null) } returns "other-mac"
        updateConversationDevicePreferences(prefs, sequenceOf("row"), "mac", batchEpoch = 123)
        verify(exactly = 1) { editor.putString("row", "mac") }
        verify(exactly = 1) { editor.putString("last_complete_conversation_device_batch", "123\nmac\nrow") }
        verify(exactly = 1) { editor.apply() }
    }
}
