package com.erneys.code

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class V15StreamingUsageTest {
    private fun usage(input: Long, output: Long = input / 10) = buildJsonObject {
        put("inputTokens", input); put("outputTokens", output)
    }

    @Test fun cumulativeEventsDoNotDoubleCountLast() {
        val counter = NativeUsageCounter()
        assertEquals(100L, counter.record(usage(100), usage(100)).input)
        assertEquals(100L, counter.record(usage(100), usage(100)).input)
        assertEquals(140L, counter.record(usage(140), usage(40)).input)
        assertEquals(190L, counter.record(usage(190), usage(40)).input)
    }

    @Test fun resumedThreadExcludesHistoricalTotals() {
        val counter = NativeUsageCounter().apply { resumed = true }
        assertEquals(30L, counter.record(usage(1030), usage(30)).input)
        assertEquals(50L, counter.record(usage(1050), usage(20)).input)
        assertEquals(50L, counter.record(usage(1050), usage(20)).input)
    }

    @Test fun monotonicTimingSeparatesWaitToolsAndBackoff() {
        var now = 100L
        val timer = AgentPhaseTimer { now }
        now += 20; timer.move(AgentPhase.MODEL)
        now += 100; timer.move(AgentPhase.TOOL)
        now += 30; timer.move(AgentPhase.MODEL)
        now += 40; timer.move(AgentPhase.RETRY)
        now += 50; timer.move(AgentPhase.OTHER)
        assertEquals(AgentTiming(140, 30, 50, 20), timer.snapshot())
    }

    @Test fun onlyDocumentedFirstPartyModelFamiliesEnableParallelReads() {
        val settings = ProviderSettings(provider = Provider.OPENAI, model = "gpt-5", protocol = Protocol.RESPONSES)
        assertTrue(settings.supportsParallelReadCalls())
        assertFalse(settings.copy(provider = Provider.CUSTOM, endpoint = "https://jarvisai.to/v1").supportsParallelReadCalls())
        assertFalse(settings.copy(endpoint = "https://example.invalid/v1").supportsParallelReadCalls())
        val groq = settings.copy(provider = Provider.GROQ, protocol = Protocol.CHAT, model = "llama-3.3-70b-versatile")
        assertTrue(groq.supportsParallelReadCalls())
        assertFalse(groq.copy(model = "openai/gpt-oss-20b").supportsParallelReadCalls())
        assertFalse(groq.copy(model = "openai/gpt-oss-120b").supportsParallelReadCalls())
    }
}
