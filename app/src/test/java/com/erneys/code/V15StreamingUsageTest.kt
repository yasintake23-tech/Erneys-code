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

    @Test fun revealDoesNotSplitEmojiAndLargeBurstsCatchUp() {
        val text = "A😀B"
        assertEquals(1, revealEnd(text, 0, 1))
        assertEquals(3, revealEnd(text, 1, 1))
        assertEquals(4, revealEnd(text, 3, 20))
        assertEquals(4, revealEnd(text, 4, 1))
        assertEquals(1, revealBatch(1))
        assertTrue(revealBatch(3000) > revealBatch(100))
    }
}
