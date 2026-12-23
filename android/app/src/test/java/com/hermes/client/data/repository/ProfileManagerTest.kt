package com.hermes.client.data.repository

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileManagerTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun startsBothReadsAndKeepsAnExplicitSwitchOverAnOlderRead() = runTest {
        val repository = mockk<ProfileRepository>()
        val catalog = kotlinx.coroutines.CompletableDeferred<List<com.hermes.client.data.network.ProfileDto>>()
        val active = kotlinx.coroutines.CompletableDeferred<String?>()
        coEvery { repository.list() } coAnswers { catalog.await() }
        coEvery { repository.active() } coAnswers { active.await() }
        coEvery { repository.setActive("work") } returns Unit
        val manager = ProfileManager(repository)

        val request = launch { manager.refresh() }
        testScheduler.runCurrent()
        io.mockk.coVerify(exactly = 1) { repository.active() }
        assertTrue(manager.switchTo("work"))
        catalog.complete(listOf(com.hermes.client.data.network.ProfileDto("work")))
        testScheduler.runCurrent()
        org.junit.Assert.assertEquals(listOf("work"), manager.list.value.map { it.name })
        active.complete("default")
        request.join()
        org.junit.Assert.assertEquals("work", manager.active.value)
    }

    @Test fun shellReusesACompleteStartupReadForTheSameMac() = runTest {
        val repository = mockk<ProfileRepository>()
        val accounts = mockk<com.hermes.client.data.auth.AccountSessionManager>()
        var route = com.hermes.client.data.auth.AccountRoutingContext("account", "first")
        io.mockk.every { accounts.routingContext() } answers { route }
        io.mockk.every { accounts.session } returns kotlinx.coroutines.flow.MutableStateFlow(null)
        coEvery { repository.list() } returns emptyList()
        coEvery { repository.active() } returns "default"
        val manager = ProfileManager(repository, accounts)
        manager.refresh()
        manager.refreshIfMissing()
        io.mockk.coVerify(exactly = 1) { repository.list() }
        coEvery { repository.active() } throws java.io.IOException("unavailable")
        route = route.copy(deviceId = "second")
        manager.refreshIfMissing()
        io.mockk.coVerify(exactly = 2) { repository.list() }


        route = route.copy(deviceId = "first")
        manager.refresh()
        coEvery { repository.active() } returns "recovered"
        manager.refreshIfMissing()
        io.mockk.coVerify(exactly = 4) { repository.list() }
        org.junit.Assert.assertEquals("recovered", manager.active.value)
    }

    @Test fun cancelledSwitchIsNotConvertedIntoOrdinaryFailure() = runTest {
        val repository = mockk<ProfileRepository>()
        coEvery { repository.setActive("work") } throws CancellationException("superseded tap")
        val manager = ProfileManager(repository)

        var cancelled = false
        try {
            manager.switchTo("work")
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }
}
