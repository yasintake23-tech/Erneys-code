package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class AgentBudgetV2Test {
    @Test fun nativeBudgetStopIsNotProviderRetry() {
        val message = "stream disconnected before completion: Android turn request budget reached"
        assertTrue(localRequestBudgetReached(message))
        assertFalse(localRequestBudgetReached("provider context limit"))
        assertNull(agentRecoveryDelay(ProviderFailure(message), 0))
    }
}
