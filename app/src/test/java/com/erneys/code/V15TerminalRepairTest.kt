package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class V15TerminalRepairTest {
    @Test fun ansiSequencesDoNotLeakAcrossNetworkChunks() {
        val terminal = TerminalTranscript()
        assertEquals("hello", terminal.append("hello\u001b[3"))
        assertEquals("hello world", terminal.append("1m world\u001b[0m"))
        assertEquals("hello world", terminal.append("\u001b]0;title"))
        assertEquals("hello world!", terminal.append("\u0007!"))
    }
    @Test fun progressAndEraseAreRenderedWithoutDuplicateLines() {
        val terminal = TerminalTranscript()
        assertEquals("progress 10%", terminal.append("progress 10%"))
        assertEquals("done", terminal.append("\rdone\u001b[K"))
        assertEquals("done\nnew", terminal.append("\r\nnew"))
        assertEquals("clean", terminal.append("\u001b[2Jclean"))
    }
    @Test fun transcriptIsBoundedAndSourceRankingIsRelevant() {
        assertEquals("56789", TerminalTranscript(5).append("0123456789"))
        assertTrue(teamSourceRank("src/GameManager.kt", "GameManager düzelt") > teamSourceRank("README.md", "GameManager düzelt"))
        assertEquals(0, teamSourceRank("src/Other.kt", "GameManager düzelt"))
    }
}
