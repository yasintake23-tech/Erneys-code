package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class UnlimitedRequestsTest {
    @Test fun noRequestCapStillCountsRequests() {
        WorkspacePolicy(inferenceRequests = 0).validate()
        val p = NativeRequestProgress(512, 0)
        assertTrue(p.unlimited)
        assertTrue(requestCapAllows(0, 512))
        assertFalse(requestCapAllows(32, 32))
        assertEquals(0, effectiveRequestCap(0, false, null))
        assertEquals(256, effectiveRequestCap(0, true, null))
        assertEquals(12, effectiveRequestCap(0, true, 12))
        assertEquals(12, effectiveRequestCap(32, true, 12))
    }
}
