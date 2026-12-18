package com.erneys.code

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext

class AgentReadEfficiencyTest {
    @Test fun linePaginationBoundsPayloadAndKeepsEveryLineReachable() {
        val rows = (1..100).map { "Türkçe " + "x".repeat(200) }
        var start = 1
        var count = 0
        while (start <= rows.size) {
            val result = json.parseToJsonElement(boundedLinePage(rows.drop(start - 1), start, 100, 2048)) as kotlinx.serialization.json.JsonObject
            val items = result.arr("lines")
            assertTrue(items.isNotEmpty())
            count += items.size
            val next = result.str("next_line").toIntOrNull() ?: break
            assertTrue(next > start)
            start = next
        }
        assertEquals(rows.size, count)
    }
    @Test fun cachedLineReadsInvalidateWhenFileChanges() {
        val file = File.createTempFile("line-cache", ".kt")
        try {
            val cache = SourceSearchCache()
            file.writeText("first\nsecond\nthird")
            assertEquals(listOf("second"), cache.lineWindow(file, "a.kt", 2, 1, EmptyCoroutineContext))
            file.writeText("replacement\nsecond changed\nthird")
            assertEquals(listOf("second changed"), cache.lineWindow(file, "a.kt", 2, 1, EmptyCoroutineContext))
        } finally { file.delete() }
    }
    @Test fun earlierUnconfirmedMutationCannotBeErasedByAnotherOperation() {
        val journal = TaskJournal("id", "p", "work", "c", 0L).before("git_push")
        val next = journal.before("git_fetch").after("git_fetch", true, null)
        assertEquals("git_push", next.pendingOperation)
        assertFalse(next.autoEligible)
    }
}
