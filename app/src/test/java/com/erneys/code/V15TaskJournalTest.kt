package com.erneys.code

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString

class V15TaskJournalTest {
    @Test fun interruptedIntentAndReceiptsSurviveSerialization() {
        val journal = TaskJournal("task", "project", "dev", "chat", 1000L, expiresAt = 6000L)
            .before("git_push")
        val read = json.decodeFromString<TaskJournal>(json.encodeToString(journal))
        assertEquals("git_push", read.pendingOperation)
        assertEquals(1000L, read.timeLeft(5000L))
        val after = read.after("git_push", true, "verified receipt")
        assertEquals("", after.pendingOperation)
        assertEquals(1, after.steps)
        assertEquals(listOf("git_push · verified receipt"), after.receipts)
        assertEquals(0L, after.timeLeft(7000L))
    }

    @Test fun timeExtensionIsBoundedByOriginalStart() {
        val start = 10_000L
        val clock = AdjustableTaskClock(110, start)
        assertTrue(clock.extend(15, start))
        assertEquals(120 * 60_000L, clock.remaining(start))
        assertFalse(clock.extend(15, start))
        assertFalse(clock.extend(15, start + 121 * 60_000_000_000L))
    }

    @Test fun nativeReuseIsBoundedAndSideEffectsRecognized() {
        assertTrue(canReuseNativeThread(true, 3))
        assertFalse(canReuseNativeThread(true, 4))
        assertFalse(canReuseNativeThread(false, 1))
        assertTrue(journalMutation("github_terminal_run"))
        assertTrue(journalMutation("git_push"))
        assertFalse(journalMutation("read_lines"))
    }
    @Test fun continuationIsBoundToOriginalDestinationAndScope() {
        val record = TaskJournal("id", "project", "work", "chat", 1L, repository = "owner/repo",
            profileId = "profile", phase = "resumable", destination = "destination", model = "model", account = "owner")
        assertTrue(record.matchesContinuation("project", "chat", "owner/repo", "work", "profile", "destination", "model", "owner"))
        assertFalse(record.matchesContinuation("project", "chat", "owner/repo", "main", "profile", "destination", "model", "owner"))
        assertFalse(record.matchesContinuation("project", "chat", "owner/repo", "work", "profile", "different", "model", "owner"))
        assertFalse(record.copy(phase = "completed").matchesContinuation("project", "chat", "owner/repo", "work", "profile", "destination", "model", "owner"))
    }
}
