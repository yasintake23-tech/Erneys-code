package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class V15TeamIdeaTest {
    @Test fun replacementDoesNotDuplicateVisibleIdeas() {
        val pool = orbitIdeas("demo", true)
        val current = pool.take(3).toMutableList()
        var cursor = 3
        repeat(25) {
            val (idea, next) = replacementIdea(pool, current, cursor)
            assertFalse(idea in current)
            current[it % 3] = idea
            cursor = next
            assertEquals(3, current.distinct().size)
        }
    }
    @Test fun independentRolesAndHonestReport() {
        assertEquals(3, teamRoles.map { it.id }.distinct().size)
        val report = teamReport(teamRoles.map { TeamResult(it, "result", true) }, false)
        assertTrue(report.contains("No files were edited"))
        assertTrue(report.contains("Architect"))
        assertTrue(report.contains("Reviewer"))
        assertTrue(report.contains("Test engineer"))
    }
}
