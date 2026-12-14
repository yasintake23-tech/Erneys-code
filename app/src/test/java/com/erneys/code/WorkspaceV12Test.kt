package com.erneys.code

import kotlinx.coroutines.Job
import kotlinx.serialization.json.*
import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceV12Test {
    @get:Rule val temp = TemporaryFolder()

    private fun call(host: WorkspaceTools, tool: String, vararg args: Pair<String, String>): JsonObject =
        host.handle("item/tool/call", buildJsonObject {
            put("tool", tool)
            putJsonObject("arguments") { args.forEach { (key, value) -> put(key, value) } }
        })

    private fun value(result: JsonObject): String = result.arr("contentItems").single().jsonObject.str("text")
    private fun success(result: JsonObject): String = value(result).also { assertTrue(it, result["success"]!!.jsonPrimitive.boolean) }

    @Test fun autoRoutingAndRememberedScopesDoNotSpillAcrossProjects() {
        assertEquals(AutoAction.ASK, routeObvious("Naber?", false, null))
        assertEquals(AutoAction.INSPECT, routeObvious("Hangi branch e baktın?", true, AgentMode.REVIEW))
        assertTrue(useWorkspaceEngine(true, true, false, AgentMode.ASK, false))
        assertFalse(useWorkspaceEngine(false, true, false, AgentMode.ASK, false))
        assertFalse(useWorkspaceEngine(true, true, true, AgentMode.ASK, false))
        assertFalse(useWorkspaceEngine(true, false, false, AgentMode.ASK, false))
        assertEquals(AutoAction.INSPECT, routeObvious("Bu kod ne işe yarıyor?", true, null))
        assertEquals(AutoAction.PLAN, routeObvious("Projeyi incele ve geliştirme planı hazırla.", true, null))
        assertEquals(AutoAction.AGENT, routeObvious("Başla.", true, AgentMode.PLAN))
        assertEquals(AutoAction.AGENT, routeObvious("Yeni bir giriş ekranı oluştur.", true, null))
        assertEquals(AutoAction.REVIEW, routeObvious("Son derleme neden başarısız?", true, null))
        assertEquals(AutoAction.IMPORT, routeObvious("THE-LAST-BELL repomu çek.", false, null))
        assertNull(routeObvious("I have an unusual situation", true, null))
        val grant = SharingGrant("provider-a", SharingData.CHAT, "alpha", "first")
        assertTrue(grant.allows(grant))
        assertFalse(grant.allows(grant.copy(conversation = "second")))
        assertFalse(grant.allows(grant.copy(data = SharingData.ATTACHMENTS)))
        assertFalse(grant.allows(grant.copy(destination = "provider-b")))
        assertTrue(grant.copy(conversation = null).allows(grant.copy(conversation = "second")))
        assertFalse(grant.copy(conversation = null).allows(grant.copy(project = "beta")))
    }

    @Test fun brokerEditsRecoversCommitsAndPushesOnlyTaskOwnedFiles() {
        val workspace = Workspace(temp.newFolder(), temp.newFolder())
        workspace.create("fixture")
        workspace.create("other")
        workspace.write("fixture", "a.txt", null, "before\n")
        workspace.write("fixture", "drop.txt", null, "delete\n")
        workspace.write("fixture", "user.txt", null, "initial user file\n")
        workspace.write("other", "a.txt", null, "do not touch")
        val work = workspace.root("fixture")
        val remote = temp.newFolder()
        Git.init().setDirectory(remote).setBare(true).call().close()
        Git.init().setDirectory(work).setInitialBranch("work").call().use { git ->
            val config = git.repository.config
            config.setString("remote", "origin", "url", remote.canonicalFile.toURI().toString())
            config.save()
            git.add().addFilepattern(".").call()
            git.commit().setMessage("Baseline").setAuthor("Fixture", "fixture@example.invalid")
                .setCommitter("Fixture", "fixture@example.invalid").call()
            git.push().setRemote("origin").setRefSpecs(org.eclipse.jgit.transport.RefSpec("refs/heads/work:refs/heads/work")).call()
        }
        workspace.write("fixture", "user.txt", "initial user file\n", "unrelated edits\n")
        val host = WorkspaceTools(
            workspace, "fixture", emptyList(),
            WorkspacePolicy(DevelopmentPolicy.AUTONOMOUS, "fixture/local", "work", allowDelete = true,
                allowCommit = true, allowPush = true, inferenceRequests = 60),
            identity = GitHubAccount("fixture", ""), controlledRemote = remote
        )
        assertFalse(call(host, "write_file", "path" to "a.txt", "text" to "bad")["success"]!!.jsonPrimitive.boolean)
        host.mode = AgentMode.AGENT
        assertFalse(call(host, "write_file", "path" to "../other/a.txt", "text" to "bad")["success"]!!.jsonPrimitive.boolean)
        assertFalse(call(host, "write_file", "path" to "user.txt", "text" to "bad")["success"]!!.jsonPrimitive.boolean)
        assertFalse(call(host, "create_file", "path" to ".github/workflows/fake.yml", "text" to "bad")["success"]!!.jsonPrimitive.boolean)
        success(call(host, "list_files", "path" to ""))
        success(call(host, "apply_patch", "path" to "a.txt", "patch" to "@@ -1 +1 @@\n-before\n+revised"))
        assertEquals("revised\n", success(call(host, "read_file", "path" to "a.txt")))
        success(call(host, "create_file", "path" to "new.txt", "text" to "new\n"))
        success(call(host, "delete_file", "path" to "drop.txt"))
        success(call(host, "git_status"))
        assertTrue(success(call(host, "git_diff", "path" to "a.txt")).contains("+revised"))
        assertFalse(call(host, "git_stage", "path" to "user.txt")["success"]!!.jsonPrimitive.boolean)
        listOf("a.txt", "new.txt", "drop.txt").forEach { success(call(host, "git_stage", "path" to it)) }
        val commit = json.parseToJsonElement(success(call(host, "git_commit", "message" to "Implement fixture update"))).jsonObject.str("commit")
        assertEquals(commit, json.parseToJsonElement(success(call(host, "git_push"))).jsonObject.str("commit"))
        org.eclipse.jgit.api.Git.open(remote).use { assertEquals(commit, it.repository.resolve("refs/heads/work").name()) }
        assertEquals("do not touch", workspace.read("other", "a.txt"))
        assertEquals("unrelated edits\n", workspace.read("fixture", "user.txt"))
        val approved = ApprovedChange("user.txt", LocalGit(work).head(), changeFingerprint("unrelated edits\n"))
        val recovery = WorkspaceTools(workspace, "fixture", emptyList(),
            WorkspacePolicy(DevelopmentPolicy.AUTONOMOUS, "fixture/local", "work", allowCommit = true,
                allowPush = true, approvedChange = approved), identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        recovery.mode = AgentMode.AGENT
        assertTrue(success(call(recovery, "terminal", "command" to "cat", "path" to "user.txt")).contains("unrelated edits"))
        success(call(recovery, "git_stage", "path" to "user.txt"))
        val resumed = json.parseToJsonElement(success(call(recovery, "git_commit", "message" to "Adopt reviewed change"))).jsonObject.str("commit")
        assertEquals(resumed, json.parseToJsonElement(success(call(recovery, "git_push"))).jsonObject.str("commit"))
        assertTrue(host.steps > 12)
        val checkpoint = workspace.checkpoints("fixture").first { it.changes.single().path == "drop.txt" }
        workspace.restore("fixture", checkpoint)
        assertEquals("delete\n", workspace.read("fixture", "drop.txt"))
    }

    @Test fun workflowPathsRequireExactApprovalAndNeverGrantGeneralGithubWrites() {
        val workspace = Workspace(temp.newFolder(), temp.newFolder())
        workspace.create("fixture")
        val policy = WorkspacePolicy(DevelopmentPolicy.TRUSTED, allowCi = true)
        val path = ".github/workflows/android.yml"
        val requests = mutableListOf<AgentApproval>()
        val denied = WorkspaceTools(workspace, "fixture", emptyList(), policy, approve = { requests += it; false })
        denied.mode = AgentMode.AGENT
        assertFalse(call(denied, "create_file", "path" to path, "text" to "name: Android")["success"]!!.jsonPrimitive.boolean)
        assertFalse(workspace.resolve("fixture", path).exists())
        val host = WorkspaceTools(workspace, "fixture", emptyList(), policy, approve = { requests += it; true })
        host.mode = AgentMode.AGENT
        success(call(host, "create_file", "path" to path, "text" to "name: Android"))
        assertEquals("name: Android", workspace.read("fixture", path))
        assertEquals("name: Android", requests.last().after)
        assertFalse(call(host, "create_file", "path" to ".github/other.yml", "text" to "blocked")["success"]!!.jsonPrimitive.boolean)
        assertFalse(isWorkflowPath(".github/workflows/../bad.yml"))
    }

    @Test fun paginatesLargeUtf8FilesAndHonorsCancellation() {
        val workspace = Workspace(temp.newFolder(), temp.newFolder())
        workspace.create("fixture")
        val text = "Türkçe örnek 🧪\n".repeat(70_000)
        workspace.resolve("fixture", "large.txt").writeText(text)
        val host = WorkspaceTools(workspace, "fixture", emptyList())
        val first = json.parseToJsonElement(success(call(host, "read_file", "path" to "large.txt"))).jsonObject
        val next = first["next_offset"]!!.jsonPrimitive.long
        assertTrue(next > 12_000)
        val second = json.parseToJsonElement(success(call(host, "read_file_range", "path" to "large.txt", "offset" to "$next"))).jsonObject
        assertTrue(text.startsWith(first.str("text") + second.str("text")))
        val editor = WorkspaceTools(workspace, "fixture", emptyList(), WorkspacePolicy(DevelopmentPolicy.TRUSTED))
            .apply { mode = AgentMode.AGENT }
        success(call(editor, "apply_patch", "path" to "large.txt", "patch" to "@@ -1 +1 @@\n-Türkçe örnek 🧪\n+New first line"))
        assertTrue(workspace.read("fixture", "large.txt", MAX_BROKER_FILE_BYTES).startsWith("New first line\n"))
        workspace.restore("fixture", workspace.checkpoints("fixture").first())
        assertEquals(text, workspace.read("fixture", "large.txt", MAX_BROKER_FILE_BYTES))

        val cancelled = Job().apply { cancel() }
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            host.handle("item/tool/call", buildJsonObject {}, cancelled)
        }
    }

    @Test fun documentedGroqCapsAreNotInventedForUnknownModels() {
        val settings = ProviderSettings(provider = Provider.GROQ, protocol = Protocol.CHAT, model = "openai/gpt-oss-120b",
            autoContext = true, autoOutput = true, maxTokens = 1234)
        assertEquals(131_072, settings.effectiveLimits().context)
        assertEquals(65_536, settings.effectiveLimits().maxTokens)
        assertEquals(1234, settings.copy(model = "unknown").effectiveLimits().maxTokens)
    }
}
