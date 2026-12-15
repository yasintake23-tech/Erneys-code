package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class AgentRecoveryTest {
    @Test fun temporaryFailuresBackOffAndPermanentFailuresStop() {
        assertEquals(5_000L, agentRecoveryDelay(ProviderFailure("stream disconnected before completion"), 0))
        assertEquals(60_000L, agentRecoveryDelay(ProviderFailure("timeout"), 20))
        assertEquals(121_000L, agentRecoveryDelay(ProviderFailure("HTTP 429", 429, 120), 0))
        assertNull(agentRecoveryDelay(ProviderFailure("HTTP 429 insufficient_quota", 429), 0))
        assertNull(agentRecoveryDelay(ProviderFailure("HTTP 401", 401), 0))
        assertNull(agentRecoveryDelay(ProviderFailure("Provider context limit"), 0))
        val tool = ProviderFailure("stream disconnected before completion: Provider rejected tool generation")
        assertEquals(2_000L, agentRecoveryDelay(tool, 0))
        assertNull(agentRecoveryDelay(tool, 3))
        assertNull(agentRecoveryDelay(ProviderFailure("stream disconnected before completion: Provider rejected the stream (unclassified error)"), 0))
        assertTrue(isAgentContinuation("Devam et"))
        assertEquals(AutoAction.AGENT, routeObvious("devam", true, AgentMode.AGENT))
        assertFalse(isAgentContinuation("Devam et ama dosyaları sil"))
    }
}
