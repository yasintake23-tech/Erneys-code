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
    @Test fun byteAndNumberedReadsShareContentMemory() {
        val c = SourceCoverage()
        assertEquals(SourceCoverage.Stats(3, 0), c.markText("a.js", "const a = 1\nconst b = 2\nexport { a }"))
        assertEquals(SourceCoverage.Stats(0, 3), c.mark("a.js", page(1, listOf("const a = 1", "const b = 2", "export { a }"))))
        assertEquals(SourceCoverage.Stats(1, 2), c.mark("a.js", page(2, listOf("const b = 2", "export { a }", "new line"))))
    }
    @Test fun webSourceOutlineSupportsFrontendFiles() {
        val parsed = SyntaxSymbols.parse("app.js", "import x from 'x';\nexport function renderApp() {}\nconst state = {};", kotlin.coroutines.EmptyCoroutineContext)!!
        assertTrue(parsed.symbols.any { it.name == "renderApp" })
        assertTrue(SyntaxSymbols.supported("index.html"))
        assertTrue(SyntaxSymbols.supported("styles.css"))
        assertTrue(SyntaxSymbols.supported("main.tsx"))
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
