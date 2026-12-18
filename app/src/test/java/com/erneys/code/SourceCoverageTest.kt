package com.erneys.code

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SourceCoverageTest {
    private fun page(start: Int, lines: List<String>) = json.parseToJsonElement(boundedLinePage(lines, start, lines.size, 8192)).jsonObject
    @Test fun overlapTracksActualLinesAndChangedText() {
        val c = SourceCoverage()
        assertEquals(SourceCoverage.Stats(3, 0), c.mark("a.kt", page(10, listOf("a","b","c"))))
        assertEquals(SourceCoverage.Stats(1, 2), c.mark("a.kt", page(11, listOf("b","c","d"))))
        assertEquals(SourceCoverage.Stats(1, 0), c.mark("a.kt", page(11, listOf("changed"))))
        c.invalidate()
        assertEquals(SourceCoverage.Stats(1, 0), c.mark("a.kt", page(11, listOf("changed"))))
    }
    @Test fun mergesOverlappingRangesWithoutDroppingFiles() {
        assertEquals(listOf(SourceLineRange("a.kt", 10, 50), SourceLineRange("b.kt", 5, 10)),
            mergeSourceRanges(listOf(SourceLineRange("a.kt", 10, 30), SourceLineRange("a.kt", 25, 50), SourceLineRange("b.kt", 5, 10))))
        assertEquals("IdeViewModel", symbolSearchTerm("class IdeViewModel"))
    }
    @Test fun stagnationPromptsFocusWithoutRemovingAccess() {
        val progress = WorkProgress()
        repeat(2) { progress.observe("read_lines", """{"new_lines":0,"repeated_lines":20}""") }
        assertEquals("focus", progress.observe("read_lines", """{"new_lines":0,"repeated_lines":20}""").str("stage"))
        assertEquals("implement", progress.observe("replace_text", "ok").str("stage"))
        assertEquals("verify", progress.observe("git_diff", "ok").str("stage"))
        assertEquals("deliver", progress.observe("git_deliver", "ok").str("stage"))
    }
}
