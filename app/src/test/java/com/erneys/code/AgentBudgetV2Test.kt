package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class AgentBudgetV2Test {
    @Test fun listingByteBudgetKeepsCursorAndEveryRowReachable() {
        val source = (1..20).map { "$it:" + "x".repeat(500) }
        var cursor = 0
        val actual = mutableListOf<String>()
        do {
            val payload = json.parseToJsonElement(page(source.asSequence(), cursor, 100, 2048)) as kotlinx.serialization.json.JsonObject
            val items = payload["items"] as kotlinx.serialization.json.JsonArray
            actual += items.map { (it as kotlinx.serialization.json.JsonPrimitive).content }
            val next = (payload["next_cursor"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toInt()
            if (next == null) break
            assertTrue(next > cursor)
            cursor = next
        } while (true)
        assertEquals(source, actual)
    }

    @Test fun directGitRoutingIsExactAndHonorsReadOnlyModes() {
        assertEquals("git_status", directGitTool("git status", AgentMode.ASK))
        assertEquals("git_push", directGitTool("git push", AgentMode.AUTO))
        assertNull(directGitTool("git push", AgentMode.REVIEW))
        assertNull(directGitTool("git push --force", AgentMode.AGENT))
        assertNull(directGitTool("should I git push?", AgentMode.AGENT))
    }

    @Test fun nativeBudgetStopIsNotProviderRetry() {
        val message = "stream disconnected before completion: Android turn request budget reached"
        assertTrue(localRequestBudgetReached(message))
        assertFalse(localRequestBudgetReached("provider context limit"))
        assertNull(agentRecoveryDelay(ProviderFailure(message), 0))
    }
}
