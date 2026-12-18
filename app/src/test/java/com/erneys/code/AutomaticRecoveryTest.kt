package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class AutomaticRecoveryTest {
    @Test fun recoveryRequiresRemainingOriginalBudgetAndNoUnconfirmedMutation() {
        val record = TaskJournal("task", "project", "dev", "chat", 1000,
            expiresAt = 100_000, requestsLimit = 32, requestsUsed = 20, goalSequence = 1,
            phase = "interrupted", counterName = "requests-123.count", autoEligible = true,
            policyHash = "policy", settingsHash = "settings", workspaceFingerprint = "workspace")
        assertTrue(record.canAutoResume(2000, NativeRequestProgress(22, 32)))
        assertFalse(record.canAutoResume(2000, NativeRequestProgress(19, 32)))
        assertFalse(record.canAutoResume(2000, NativeRequestProgress(32, 32)))
        assertFalse(record.canAutoResume(2000, NativeRequestProgress(22, 64)))
        assertFalse(record.before("git_push").after("git_push", false, null).canAutoResume(2000, NativeRequestProgress(22, 32)))
        assertFalse(record.copy(autoRestarts = 3).canAutoResume(2000, NativeRequestProgress(22, 32)))
        assertFalse(record.canAutoResume(99_000, NativeRequestProgress(22, 32)))
    }
}
