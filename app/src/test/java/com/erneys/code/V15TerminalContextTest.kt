package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class V15TerminalContextTest {
    @Test fun terminalMapsRealProjectCommandsWithoutShell() {
        assertEquals("read_file", parseProjectCommand("cat \"src/a b.kt\"").tool)
        assertEquals("src/a b.kt", parseProjectCommand("cat \"src/a b.kt\"").args.str("path"))
        assertEquals("search_matches", parseProjectCommand("rg GameManager").tool)
        assertEquals("10", parseProjectCommand("lines 10 20 src/a.kt").args.str("start"))
        assertEquals("git_diff", parseProjectCommand("git diff -- src/a.kt").tool)
        assertTrue(runCatching { parseProjectCommand("cat a; rm b") }.isFailure)
        assertTrue(runCatching { parseProjectCommand("bash") }.isFailure)
        assertEquals("terminal_find_files", parseProjectCommand("find . -type f -not -path './.git/*'").tool)
        assertTrue(runCatching { parseProjectCommand("find . -type f -delete") }.isFailure)
    }

    @Test fun receiptMustMatchContentAndScope() {
        val cache = ReadReceipts()
        val (hash, hit) = cache.unchanged("repo/dev/a", "original", null)
        assertFalse(hit)
        assertTrue(cache.unchanged("repo/dev/a", "original", hash).second)
        assertFalse(cache.unchanged("repo/dev/a", "changed", hash).second)
        assertFalse(cache.unchanged("repo/main/a", "original", hash).second)
        assertFalse(cache.unchanged("repo/dev/a", "changed", null).second)
    }

    @Test fun generatedDirectoriesAreExcludedFromBroadSearch() {
        assertTrue(skipGeneratedDirectory("Library"))
        assertTrue(skipGeneratedDirectory("node_modules"))
        assertFalse(skipGeneratedDirectory("Assets"))
    }

    @Test fun longConversationTurnRetainsBothEnds() {
        val body = "START_REQUIREMENT " + "middle ".repeat(3000) + " FINAL_REQUIREMENT"
        val part = boundedContextPart(Message("conversation", "user", body), 250)!!
        assertTrue(part.contains("START_REQUIREMENT"))
        assertTrue(part.contains("FINAL_REQUIREMENT"))
        assertTrue(roughTokens(part) + 8 <= 250)
    }
}
