package com.erneys.code

import kotlinx.serialization.json.*
import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class V15ScopedAutonomyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun call(host: WorkspaceTools, tool: String, vararg args: Pair<String, String>) =
        host.handle("item/tool/call", buildJsonObject {
            put("tool", tool)
            putJsonObject("arguments") { args.forEach { (key, value) -> put(key, value) } }
        })
    private fun ok(value: JsonObject) = value["success"]!!.jsonPrimitive.boolean

    @Test fun permissionQuestionsRemainReadOnlyButReportSavedCapability() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "a.txt", null, "original")
        val host = WorkspaceTools(ws, "demo", emptyList(), WorkspacePolicy(DevelopmentPolicy.TRUSTED, allowDelete = true))
        val result = call(host, "workspace_permissions")
        val info = json.parseToJsonElement(result.arr("contentItems").single().jsonObject.str("text")).jsonObject
        assertTrue(info["direct_file_edits"]!!.jsonPrimitive.boolean)
        assertFalse(info["current_turn_file_edits"]!!.jsonPrimitive.boolean)
        assertFalse(ok(call(host, "terminal", "command" to "rm a.txt")))
        assertEquals("original", ws.read("demo", "a.txt"))
        assertEquals(AutoAction.INSPECT, routeObvious("Yazma yetkin var mı?", true, null))
        assertEquals(AutoAction.AGENT, routeObvious("Github'a geri gönder", true, null))
        assertTrue(explicitPush("Düzelt ve pushla"))
    }

    @Test fun fullScopeAndBatchDeletionPreserveRecovery() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "a.txt", null, "a")
        ws.write("demo", "b.txt", null, "b")
        val host = WorkspaceTools(ws, "demo", emptyList(), WorkspacePolicy(DevelopmentPolicy.TRUSTED, allowDelete = true))
        host.mode = AgentMode.AGENT
        assertFalse(ok(call(host, "terminal", "command" to "git rm -r .")))
        assertTrue(ok(call(host, "delete_files_batch", "paths" to """["a.txt","b.txt"]""")))
        assertFalse(ws.resolve("demo", "a.txt").exists())
        ws.restore("demo", ws.checkpoints("demo").single())
        assertEquals("a", ws.read("demo", "a.txt"))
        assertEquals("b", ws.read("demo", "b.txt"))
        val full = fullScopedPolicy(WorkspacePolicy(repository = "owner/repo", branch = "main", account = "owner"))
        assertTrue(full.allowDelete && full.allowCommit && full.allowPush && full.allowDefaultPush && full.allowExistingChanges)
        assertFalse(scopedExecutionPolicy(full, "owner/repo", "other", "owner").allowPush)
    }

    @Test fun autonomousTerminalStagesCommitsAndPushesToControlledRemote() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "a.txt", null, "old")
        val root = ws.root("demo")
        val remote = temp.newFolder()
        Git.init().setDirectory(remote).setBare(true).call().close()
        Git.init().setDirectory(root).setInitialBranch("work").call().use { git ->
            val config = git.repository.config
            config.setString("remote", "origin", "url", remote.canonicalFile.toURI().toString())
            config.save()
            git.add().addFilepattern(".").call()
            git.commit().setMessage("Initial").setAuthor("Fixture", "fixture@example.invalid").setCommitter("Fixture", "fixture@example.invalid").call()
            git.push().setRemote("origin").setRefSpecs(org.eclipse.jgit.transport.RefSpec("refs/heads/work:refs/heads/work")).call()
        }
        val policy = fullScopedPolicy(WorkspacePolicy(repository = "fixture/demo", branch = "work", account = "fixture"))
        val host = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        host.mode = AgentMode.AGENT
        assertTrue(ok(call(host, "write_file", "path" to "a.txt", "text" to "new")))
        assertTrue(ok(call(host, "terminal", "command" to "git add .")))
        assertTrue(ok(call(host, "terminal", "command" to "git commit -m 'Update fixture'")))
        assertTrue(ok(call(host, "terminal", "command" to "git push")))
        Git.open(remote).use { assertEquals(LocalGit(root).head(), it.repository.resolve("refs/heads/work").name()) }

        // A later task may explicitly adopt multiple saved files without per-file approval.
        ws.write("demo", "a.txt", "new", "saved edit")
        ws.write("demo", "b.txt", null, "new saved file")
        val next = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        next.mode = AgentMode.AGENT
        // Stage in an earlier task, then commit directly in a fresh broker.
        LocalGit(root).stagePaths(listOf("a.txt", "b.txt"))
        val resumed = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        resumed.mode = AgentMode.AGENT
        assertTrue(ok(call(resumed, "terminal", "command" to "git commit -m 'Adopt saved files'")))
        assertTrue(ok(call(resumed, "terminal", "command" to "git push")))
        Git.open(remote).use { assertEquals(LocalGit(root).head(), it.repository.resolve("refs/heads/work").name()) }

        ws.write("demo", "a.txt", "saved edit", "delivery")
        LocalGit(root).stage("a.txt")
        ws.write("demo", "unrelated.txt", null, "leave unstaged")
        val delivery = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""),
            controlledRemote = remote, explicitExistingPush = true)
        delivery.mode = AgentMode.AGENT
        assertTrue(ok(call(delivery, "git_deliver", "message" to "Deliver saved edit")))
        assertEquals(setOf("unrelated.txt"), LocalGit(root).dirtyPaths())
        // Without a saved adoption grant, a direct explicit commit can review each staged file.
        ws.write("demo", "a.txt", "delivery", "review me")
        LocalGit(root).stagePaths(listOf("a.txt", "unrelated.txt"))
        val noGrant = policy.copy(allowExistingChanges = false)
        val denied = WorkspaceTools(ws, "demo", emptyList(), noGrant, identity = GitHubAccount("fixture", ""),
            controlledRemote = remote, explicitExistingCommit = true, approve = { false })
        denied.mode = AgentMode.AGENT
        val beforeReview = LocalGit(root).head()
        assertFalse(ok(call(denied, "git_commit", "message" to "Denied")))
        assertEquals(beforeReview, LocalGit(root).head())
        var reviews = 0
        val reviewed = WorkspaceTools(ws, "demo", emptyList(), noGrant, identity = GitHubAccount("fixture", ""),
            controlledRemote = remote, explicitExistingCommit = true, approve = { reviews++; true })
        reviewed.mode = AgentMode.AGENT
        assertTrue(ok(call(reviewed, "git_commit", "message" to "Reviewed staged files")))
        assertEquals(2, reviews)
        assertTrue(ok(call(reviewed, "git_push")))

        val interrupted = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        interrupted.mode = AgentMode.AGENT
        assertTrue(ok(call(interrupted, "write_file", "path" to "a.txt", "text" to "recover this")))
        val snapshot = interrupted.continuationOwnership()
        assertTrue("a.txt" in snapshot.files)
        val recovered = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        recovered.mode = AgentMode.AGENT
        assertEquals(1, recovered.adoptContinuation(snapshot))
        assertTrue(ok(call(recovered, "git_stage_all")))
        assertTrue(ok(call(recovered, "git_commit", "message" to "Resume")))
        assertTrue(ok(call(recovered, "git_push")))
        val stale = WorkspaceTools(ws, "demo", emptyList(), policy, identity = GitHubAccount("fixture", ""), controlledRemote = remote)
        stale.mode = AgentMode.AGENT
        assertEquals(0, stale.adoptContinuation(snapshot))
        Git.open(remote).use { assertEquals(LocalGit(root).head(), it.repository.resolve("refs/heads/work").name()) }
    }
    @Test fun catalogDoesNotExpandAuthorization() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("catalog")
        val readOnly = WorkspaceTools(ws, "catalog", emptyList())
        val result = call(readOnly, "tool_catalog", "names" to "read_file,git_push,write_file")
        assertTrue(ok(result))
        val catalog = json.parseToJsonElement(result.arr("contentItems").single().jsonObject.str("text")).jsonObject
        assertEquals(listOf("read_file"), catalog.arr("requested").map { it.jsonPrimitive.content })
        assertTrue(catalog.arr("unavailable").any { it.jsonPrimitive.content == "git_push" })
        assertFalse(ok(call(readOnly, "write_file", "path" to "a.txt", "text" to "denied")))
    }
}
