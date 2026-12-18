package com.erneys.code

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class AgentTraceTest {
    @Test fun appendAndExportRetainsFailureAndRedactsCredentials() {
        val dir = Files.createTempDirectory("agent-traces").toFile()
        try {
            val store = AgentTraceStore(dir)
            val trace = store.begin { it.replace("secret-value", "[redacted]") }
            trace.event("tool_start", "read_file")
            trace.event("tool_result", "failed: secret-value Bearer abcdefghijklmnop")
            trace.event("cancelled", "stopped")
            val bytes = ByteArrayOutputStream()
            assertTrue(store.export(trace.id, bytes))
            val text = bytes.toString("UTF-8")
            assertTrue(text.contains("tool_start"))
            assertTrue(text.contains("cancelled"))
            assertFalse(text.contains("secret-value"))
            assertFalse(text.contains("abcdefghijklmnop"))
            assertFalse(trace.incomplete)
        } finally { dir.deleteRecursively() }
    }
}
