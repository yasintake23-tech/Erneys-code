package com.erneys.code

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class PublicWebTest {
    @Test fun excludesPrivateAndSpecialAddresses() {
        listOf("127.0.0.1", "10.0.0.1", "169.254.169.254", "172.16.0.1", "192.168.0.1",
            "100.64.0.1", "198.18.0.1", "224.0.0.1", "203.0.113.1", "::1").forEach {
            assertFalse(it, publicIpv4(InetAddress.getByName(it)))
        }
        assertTrue(publicIpv4(InetAddress.getByName("8.8.8.8")))
        for (value in listOf("http://example.com", "https://127.0.0.1", "https://localhost", "https://user:pass@example.com", "https://example.com:8443")) {
            assertTrue(value, runCatching { publicHttps(value) }.isFailure)
        }
        assertEquals("example.com", publicHttps("https://example.com/test").host)
    }
    @Test fun namesAreScopedAndNonExecutable() {
        assertTrue(safeDownloadName("robot.glb"))
        assertFalse(safeDownloadName("../robot.glb"))
        assertFalse(safeDownloadName("install.apk"))
        assertFalse(safeDownloadName("script.sh"))
    }
}
