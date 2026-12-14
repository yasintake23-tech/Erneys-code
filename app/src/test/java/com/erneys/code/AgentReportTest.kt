package com.erneys.code

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentReportTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun reportsStayWithExactReply() {
        val store = AgentReportStore(temp.newFolder())
        val message = Message("first", "assistant", "Done", created = 123L, sequence = 7L, execution = "ASK")
        val report = AgentReport("completed", 100L, 200L, 10L, 0,
            listOf(AgentActivity("tool", "git_branch", "", 1L, "completed")), emptyList())
        store.save(message, report)
        assertEquals(report, store.read(message))
        assertNull(store.read(message.copy(sequence = 8L)))
        assertNull(store.read(message.copy(conversationId = "second")))
        assertNull(store.read(message.copy(created = 124L)))
        store.remove("first")
        assertNull(store.read(message))
    }

    @Test fun largeChunksAreProgressiveAndLossless() {
        val text = "Türkçe 🧪 🚀 hello ".repeat(90)
        val parts = streamSlices(text)
        assertTrue(parts.size > 1)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.none { it.isNotEmpty() && Character.isHighSurrogate(it.last()) })
        assertEquals(listOf("short"), streamSlices("short"))
    }
}
