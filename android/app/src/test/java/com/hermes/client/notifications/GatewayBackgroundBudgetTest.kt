package com.hermes.client.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayBackgroundBudgetTest {
    @Test
    fun repeatedStartsDoNotExtendTheBackgroundLimit() {
        var elapsed = 1000L
        val budget = GatewayBackgroundBudget { elapsed }
        val period = budget.begin()
        elapsed += GatewayBackgroundBudget.LIMIT_MS - 1
        assertEquals(period, budget.begin())
        assertEquals(1L, budget.remainingMillis(period))
        elapsed++
        assertEquals(0L, budget.remainingMillis(period))
    }

    @Test
    fun timeoutRemainsExhaustedUntilForegroundAndLateTimeoutCannotExhaustNewPeriod() {
        val budget = GatewayBackgroundBudget { 1000L }
        val oldPeriod = budget.begin()
        budget.exhaust(oldPeriod)
        assertTrue(budget.exhausted.value)
        assertEquals(0L, budget.remainingMillis(budget.begin()))

        budget.enterForeground()
        val newPeriod = budget.begin()
        budget.exhaust(oldPeriod)

        assertFalse(budget.exhausted.value)
        assertNull(budget.remainingMillis(oldPeriod))
        assertEquals(GatewayBackgroundBudget.LIMIT_MS, budget.remainingMillis(newPeriod))
    }
}
