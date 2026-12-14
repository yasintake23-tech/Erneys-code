package com.erneys.code

import kotlinx.serialization.json.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class V15CoreTest {
    private fun run(id: Long, status: String, conclusion: String? = null, branch: String = "work", attempt: Int = 1) = buildJsonObject {
        put("id", id); put("status", status); put("head_branch", branch); put("run_attempt", attempt)
        put("created_at", "2026-12-14T14:00:00Z")
        put("conclusion", conclusion?.let { JsonPrimitive(it) } ?: JsonNull)
    }

    @Test fun newestActiveRunDoesNotDisappearBehindOldSuccess() {
        val old = run(1, "completed", "success")
        val queued = run(2, "queued")
        val running = run(3, "in_progress")
        val other = run(4, "completed", "success", "other")
        val rows = orderedActionRuns(listOf(old, other, queued, running), "work")
        assertEquals(listOf(running, queued, old), rows)
        assertEquals(old, rows.firstOrNull(::successfulActionRun))
        assertEquals(listOf(running, queued), rows.filter(::activeActionRun))
        assertEquals(JsonNull, actionRunReceipt(queued)["conclusion"])
        assertTrue(orderedActionRuns(emptyList(), "work").isEmpty())
    }

    @Test fun rerunAndCancelledAreDistinctFromSuccess() {
        val previous = run(10, "completed", "success")
        val rerun = run(10, "in_progress", attempt = 2)
        val cancelled = run(11, "completed", "cancelled")
        assertEquals(listOf(cancelled, rerun), orderedActionRuns(listOf(previous, rerun, cancelled)))
        assertFalse(successfulActionRun(cancelled))
        assertFalse(activeActionRun(cancelled))
        assertTrue(activeActionRun(run(12, "unknown")))
    }

    @Test fun queryRejectsInvalidCommitAndBlankBranch() {
        assertEquals(mapOf("branch" to "work"), actionsQuery("work"))
        assertEquals("a".repeat(40), actionsQuery("work", "A".repeat(40))["head_sha"])
        assertTrue(runCatching { actionsQuery("work", "abc") }.isFailure)
        assertTrue(runCatching { actionsQuery("") }.isFailure)
    }

    @Test fun budgetsPreserveExplicitSixAndAllowTwoHours() {
        assertEquals(30, WorkspacePolicy().minutes)
        WorkspacePolicy(minutes = 6).validate()
        WorkspacePolicy(minutes = 120).validate()
        assertTrue(runCatching { WorkspacePolicy(minutes = 121).validate() }.isFailure)
        val start = 5_000_000L
        val deadline = taskDeadline(6, start)
        assertEquals(360_000L, remainingTaskMillis(deadline, start))
        assertEquals(0L, remainingTaskMillis(deadline, deadline))
    }

    @Test fun ownTimeoutReturnsNullButUserCancellationPropagates() = runBlocking {
        assertNull(withTimeoutOrNull(0L) { true })
        val result = runCatching { withTimeoutOrNull(1000L) { throw CancellationException("user stop") } }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }
}
