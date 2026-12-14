package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class V15PermissionTest {
    @Test fun autoRoutesImplementationButNotPermissionQuestion() {
        assertEquals(AutoAction.AGENT, routeObvious("Kaldığın yerden devam et ve özelliği ekle", true, AgentMode.ASK))
        assertEquals(AutoAction.AGENT, routeObvious("Derleme başarısız oldu, düzelt", true, AgentMode.REVIEW))
        assertEquals(AutoAction.AGENT, routeObvious("Kaynak kodunu düzenle", true, null))
        assertEquals(AutoAction.INSPECT, routeObvious("Yazma yetkin var mı?", true, null))
        assertEquals(AutoAction.INSPECT, routeObvious("Hangi branch'e baktın?", true, null))
    }

    @Test fun rememberedGrantCannotCrossBranchRepoOrAccount() {
        val saved = WorkspacePolicy(mode = DevelopmentPolicy.AUTONOMOUS, repository = "a/b", branch = "dev",
            account = "owner", allowCommit = true, allowPush = true, allowCi = true)
        assertEquals(saved, scopedExecutionPolicy(saved, "a/b", "dev", "owner"))
        for (changed in listOf(scopedExecutionPolicy(saved, "a/b", "main", "owner"),
            scopedExecutionPolicy(saved, "a/c", "dev", "owner"), scopedExecutionPolicy(saved, "a/b", "dev", "other"))) {
            assertEquals(DevelopmentPolicy.MANUAL, changed.mode)
            assertFalse(changed.allowCommit); assertFalse(changed.allowPush); assertFalse(changed.allowCi)
        }
    }

    @Test fun localTrustIsPersistentWithoutGitHub() {
        val saved = WorkspacePolicy(mode = DevelopmentPolicy.TRUSTED)
        assertEquals(saved, scopedExecutionPolicy(saved, "", "", ""))
        assertTrue(explicitGitWrite("commit ve push yap"))
        assertFalse(explicitGitWrite("Dosyayı düzenle"))
    }
}
