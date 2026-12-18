package com.erneys.code

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class V15BatchToolsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun call(host: WorkspaceTools, tool: String, vararg args: Pair<String, String>): JsonObject =
        host.handle("item/tool/call", buildJsonObject {
            put("tool", tool)
            putJsonObject("arguments") { args.forEach { (key, value) -> put(key, value) } }
        })
    private fun call(host: WorkspaceTools, tool: String, key: String, data: String): JsonObject = call(host, tool, key to data)

    private fun ok(result: JsonObject) = result["success"]!!.jsonPrimitive.boolean
    private fun value(result: JsonObject): String = result.arr("contentItems").single().jsonObject.str("text")
    private fun success(result: JsonObject): String = value(result).also { assertTrue(it, ok(result)) }

    @Test fun sixEditsUseOneCheckpointAndPreserveOperationBudget() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        repeat(6) { ws.write("demo", "f$it.txt", null, "before $it") }
        val host = WorkspaceTools(ws, "demo", emptyList(), WorkspacePolicy(DevelopmentPolicy.TRUSTED))
        host.mode = AgentMode.AGENT
        val edits = buildJsonArray {
            repeat(6) { addJsonObject { put("path", "f$it.txt"); put("op", "replace"); put("old", "before $it"); put("text", "after $it") } }
        }
        assertTrue(ok(call(host, "edit_files_batch", "edits", edits.toString())))
        assertEquals(6, host.steps)
        assertEquals(1, ws.checkpoints("demo").size)
        assertEquals(6, ws.checkpoints("demo").single().changes.size)
        repeat(6) { assertEquals("after $it", ws.read("demo", "f$it.txt")) }
    }

    @Test fun byteOffsetsWorkOnReadFileAndLinePagesAllowFourHundredRows() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "bytes.txt", null, "0123456789".repeat(40))
        ws.write("demo", "lines.txt", null, "x\n".repeat(400))
        val host = WorkspaceTools(ws, "demo", emptyList())
        val bytePage = json.parseToJsonElement(success(call(host, "read_file", "path" to "bytes.txt", "bytes" to "256", "offset" to "10"))).jsonObject
        assertEquals(10, bytePage["offset"]!!.jsonPrimitive.int)
        val linePage = json.parseToJsonElement(success(call(host, "read_lines", "path" to "lines.txt", "start" to "1", "count" to "380"))).jsonObject
        assertEquals(380, linePage.arr("lines").size)
    }


    @Test fun failedExactMatchDoesNotPartiallyWriteAndAskCannotEdit() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "a.txt", null, "old")
        val host = WorkspaceTools(ws, "demo", emptyList(), WorkspacePolicy(DevelopmentPolicy.TRUSTED))
        val good = """[{"path":"a.txt","op":"replace","old":"old","text":"new"}]"""
        assertFalse(ok(call(host, "edit_files_batch", "edits", good)))
        host.mode = AgentMode.AGENT
        val invalid = """[{"path":"a.txt","op":"replace","old":"old","text":"new"},{"path":"missing.txt","op":"replace","old":"x","text":"y"}]"""
        assertFalse(ok(call(host, "edit_files_batch", "edits", invalid)))
        assertEquals("old", ws.read("demo", "a.txt"))
        assertTrue(ws.checkpoints("demo").isEmpty())
        assertFalse(ok(call(host, "edit_files_batch", "edits", """[{"path":".github/workflows/a.yml","op":"create","text":"blocked"}]""")))
    }

    @Test fun batchReadAndSequentialEditsRespectManualProposals() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "a.txt", null, "original")
        val host = WorkspaceTools(ws, "demo", emptyList())
        host.mode = AgentMode.AGENT
        val edits = """[{"path":"a.txt","op":"replace","old":"original","text":"middle"},{"path":"a.txt","op":"replace","old":"middle","text":"final"}]"""
        assertTrue(ok(call(host, "edit_files_batch", "edits", edits)))
        assertEquals("original", ws.read("demo", "a.txt"))
        assertEquals("final", host.proposals.getValue("a.txt").after)
        val result = call(host, "read_files_batch", "requests", """[{"path":"a.txt","bytes":1024}]""")
        assertTrue(ok(result))
        assertTrue(result.toString().contains("final"))
        fun entry(value: JsonObject) = json.parseToJsonElement(value.arr("contentItems").single().jsonObject.str("text"))
            .jsonObject.arr("files").single().jsonObject
        val receipt = entry(result).str("receipt")
        val conditional = """[{"path":"a.txt","bytes":1024,"known_receipt":"$receipt"}]"""
        val cached = entry(call(host, "read_files_batch", "requests", conditional))
        assertTrue(cached["unchanged"]!!.jsonPrimitive.boolean)
        assertFalse("page" in cached)
        val changed = """[{"path":"a.txt","op":"replace","old":"final","text":"new final"}]"""
        assertTrue(ok(call(host, "edit_files_batch", "edits", changed)))
        val refreshed = entry(call(host, "read_files_batch", "requests", conditional))
        assertFalse(refreshed["unchanged"]!!.jsonPrimitive.boolean)
        assertTrue(refreshed.str("page").contains("new final"))
    }

    @Test fun structuredBatchesKeepHtmlQuotesAndRejectAmbiguousMutations() {
        val code = """<button class="genre-button">Click</button>"""
        val payload = buildJsonArray { addJsonObject { put("path", "index.html"); put("op", "create"); put("text", code) } }
        val normalized = normalizeWorkspaceArguments("edit_files_batch", buildJsonObject { put("edits", payload) })
        val parsed = parseWorkspaceBatch(normalized.str("edits"), "edits")
        assertEquals(code, parsed[0].jsonObject.str("text"))
        assertEquals("array", workspaceArgumentSchema("edits").str("type"))
        assertEquals("object", workspaceArgumentSchema("requests").child("items").str("type"))
        val incompleteRead = """[{"path":"README.md","offset":0,"bytes":2000}"""
        assertEquals("README.md", parseWorkspaceBatch(incompleteRead, "requests", true)[0].jsonObject.str("path"))
        assertTrue(runCatching { parseWorkspaceBatch(payload.toString().dropLast(1), "edits") }.isFailure)
        assertTrue(runCatching { parseWorkspaceBatch("""[{"path":"a","text":"<button class="broken">"}]""", "edits") }.isFailure)
        assertEquals("Invalid JSON arguments; regenerate a valid structured payload",
            safeWorkspaceToolError(kotlinx.serialization.SerializationException("JSON input: confidential")))
    }

    @Test fun providerSummaryPartsAreSeparatedButStreamingChunksStayIntact() {
        assertEquals("Checking files", appendReasoningSummary("Checking ", "files", false))
        assertEquals("Checking files\n\nWriting code", appendReasoningSummary("Checking files", "Writing code", true))
    }
    @Test fun adaptiveReadBudgetAndParallelOrderAreBounded() {
        val small = SourceReadBudget.forContext(8000, 1536)
        val large = SourceReadBudget.forContext(32768, 4096)
        assertTrue(large.maxBytes > small.maxBytes)
        assertTrue(large.perFile(8) * 8 <= large.batchBytes)
        val barrier = java.util.concurrent.CountDownLatch(4)
        val values = parallelReadPages(listOf(0, 1, 2, 3), kotlin.coroutines.EmptyCoroutineContext) {
            barrier.countDown()
            check(barrier.await(3, java.util.concurrent.TimeUnit.SECONDS))
            it * 2
        }
        assertEquals(listOf(0, 2, 4, 6), values)
        val paths = rankedRepositoryPaths(sequenceOf("src/Other.kt", "src/GameManager.kt", "README.md", ".env"), "GameManager fix", 200)
        assertEquals("src/GameManager.kt", paths.first())
        assertFalse(".env" in paths)
    }

    @Test fun parallelBatchPreservesPerPageReceiptsAndRequestOrder() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        repeat(4) { ws.write("demo", "f$it.txt", null, "content $it") }
        val host = WorkspaceTools(ws, "demo", emptyList(), readBudget = SourceReadBudget.forContext(32768, 4096))
        val payload = buildJsonArray { repeat(4) { addJsonObject { put("path", "f$it.txt") } } }
        val result = call(host, "read_files_batch", "requests", payload.toString())
        assertTrue(ok(result))
        val entries = json.parseToJsonElement(result.arr("contentItems").single().jsonObject.str("text")).jsonObject.arr("files")
        assertEquals(listOf("f0.txt", "f1.txt", "f2.txt", "f3.txt"), entries.map { it.jsonObject.str("path") })
        assertTrue(entries.all { it.jsonObject.str("receipt").isNotBlank() })
        assertEquals(4, host.steps)
    }

    @Test fun fastDemoRouteIsNarrowAndDoesNotSkipExistingWorkspaceInspection() {
        val prompt = "Bir sinema film izleme demosu yap"
        assertTrue(standaloneDemoRequest(prompt))
        assertEquals(AutoAction.AGENT, routeObvious(prompt, true, null))
        assertFalse(standaloneDemoRequest("Bu demo nasıl yapılır?"))
        assertFalse(standaloneDemoRequest("Mevcut demo yapma"))
        assertFalse(standaloneDemoRequest("Demo oluşturma planı hazırla"))
        assertFalse(standaloneDemoRequest("Demo yapma"))
        val empty = temp.newFolder()
        assertTrue(fastDemoEligible(prompt, empty, AgentMode.AGENT, false, 0, false))
        assertFalse(fastDemoEligible(prompt, empty, AgentMode.ASK, false, 0, false))
        assertFalse(fastDemoEligible(prompt, empty, AgentMode.AGENT, true, 0, false))
        assertFalse(fastDemoEligible(prompt, empty, AgentMode.AGENT, false, 1, false))
        assertFalse(fastDemoEligible(prompt, empty, AgentMode.AGENT, false, 0, true))
        java.io.File(empty, ".env").writeText("local-only")
        assertFalse(fastDemoEligible(prompt, empty, AgentMode.AGENT, false, 0, false))
        assertTrue(fastDemoInstructions(WorkspacePolicy(), false).contains("Manual mode queues proposals"))
        assertTrue(fastDemoInstructions(WorkspacePolicy(), true).contains("git_deliver"))
    }

    @Test fun startupContextPreloadsExactFilesWithoutRemoteOrMutationAndPreservesBudget() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "index.html", null, "<main>original</main>")
        ws.write("demo", "app.js", null, "console.log('demo')")
        ws.write("demo", ".env", null, "PRIVATE_SECRET=never_send")
        ws.write("demo", "style.css", null, "body{color:white}")
        val host = WorkspaceTools(ws, "demo", emptyList(), WorkspacePolicy(DevelopmentPolicy.TRUSTED))
        host.mode = AgentMode.AGENT
        val snap = requireNotNull(host.startupContext("film demo", 4000, kotlin.coroutines.EmptyCoroutineContext))
        assertTrue(roughTokens(snap.toString()) <= 4000)
        assertEquals("not_checked_local_snapshot", snap.child("permissions").str("remote_check"))
        assertEquals(0, host.steps)
        val files = snap.arr("complete_files").map { it.jsonObject }
        assertEquals("<main>original</main>", files.single { it.str("path") == "index.html" }.str("text"))
        assertFalse(snap.toString().contains("PRIVATE_SECRET"))
        assertFalse(snap.toString().contains(".env"))
        assertTrue(ws.checkpoints("demo").isEmpty())
        assertNull(host.startupContext("demo", 100, kotlin.coroutines.EmptyCoroutineContext))
    }

    @Test fun stalePreloadedFullReplacementRequiresFreshRead() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "index.html", null, "original")
        val host = WorkspaceTools(ws, "demo", emptyList())
        host.mode = AgentMode.AGENT
        assertNotNull(host.startupContext("demo", 4000, kotlin.coroutines.EmptyCoroutineContext))
        ws.write("demo", "index.html", "original", "external change")
        fun invoke(tool: String, text: String? = null) = host.handle("item/tool/call", buildJsonObject {
            put("tool", tool)
            putJsonObject("arguments") { put("path", "index.html"); if (text != null) put("text", text) }
        })
        assertFalse(ok(invoke("write_file", "replacement")))
        assertEquals("external change", ws.read("demo", "index.html"))
        assertTrue(ok(invoke("read_file")))
        assertTrue(ok(invoke("write_file", "replacement")))
        assertEquals("external change", ws.read("demo", "index.html"))
        assertEquals("replacement", host.proposals.getValue("index.html").after)
    }

    @Test fun startupBudgetReservesCapacityAndLargeProjectsAvoidUnrelatedSources() {
        assertEquals(0L, startupContextBudget(8000, 4096, 2000))
        assertTrue(startupContextBudget(32768, 4096, 3000) <= 6000)
        val paths = startupSourcePaths(listOf("src/Other.kt", "src/Player.kt", "README.md", ".env", "dirty.js"),
            setOf("dirty.js"), "Player fix", false)
        assertEquals("dirty.js", paths.first())
        assertTrue("src/Player.kt" in paths)
        assertFalse("src/Other.kt" in paths)
        assertFalse(".env" in paths)
    }

    @Test fun catalogDoesNotFailForMoreThanEightAndNeverGrantsUnknownTools() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        val host = WorkspaceTools(ws, "demo", emptyList())
        val names = "list_files,list_tree,read_file,read_file_range,read_files_batch,read_file_cached,read_lines,search_matches,search_code,file_info,git_status,git_branch,not_registered"
        val result = call(host, "tool_catalog", "names", names)
        assertTrue(ok(result))
        val payload = json.parseToJsonElement(result.arr("contentItems").single().jsonObject.str("text")).jsonObject
        assertTrue(payload.arr("requested").size > 8)
        assertTrue(payload.arr("unavailable").any { it.jsonPrimitive.content == "not_registered" })
        assertFalse(payload.arr("requested").any { it.jsonPrimitive.content == "not_registered" })
    }

    @Test fun batchIdentifiesCompleteFilesAndExactContinuationOffsets() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "short.txt", null, "short source")
        ws.write("demo", "long.txt", null, "abcd".repeat(500))
        val host = WorkspaceTools(ws, "demo", emptyList())
        val result = call(host, "read_files_batch", "requests", """[{"path":"short.txt","bytes":256},{"path":"long.txt","bytes":256}]""")
        assertTrue(ok(result))
        val files = json.parseToJsonElement(result.arr("contentItems").single().jsonObject.str("text")).jsonObject.arr("files")
        assertTrue(files[0].jsonObject["complete"]!!.jsonPrimitive.boolean)
        assertFalse(files[1].jsonObject["complete"]!!.jsonPrimitive.boolean)
        assertEquals(256L, files[1].jsonObject["next_offset"]!!.jsonPrimitive.long)
    }
    @Test fun eofAndInvalidOffsetDoNotPoisonOtherBatchItems() {
        val ws = Workspace(temp.newFolder(), temp.newFolder())
        ws.create("demo")
        ws.write("demo", "a.txt", null, "0123456789")
        ws.write("demo", "b.txt", null, "valid")
        val host = WorkspaceTools(ws, "demo", emptyList())
        val result = call(host, "read_files_batch", "requests", """[{"path":"a.txt","offset":7},{"path":"a.txt","offset":999},{"path":"b.txt"}]""")
        assertTrue(ok(result))
        val files = json.parseToJsonElement(result.arr("contentItems").single().jsonObject.str("text")).jsonObject.arr("files")
        assertTrue(files[0].jsonObject["eof"]!!.jsonPrimitive.boolean)
        assertFalse(files[0].jsonObject["complete"]!!.jsonPrimitive.boolean)
        assertEquals("789", files[0].jsonObject.str("page"))
        assertFalse(files[1].jsonObject["ok"]!!.jsonPrimitive.boolean)
        assertTrue(files[2].jsonObject["complete"]!!.jsonPrimitive.boolean)
    }
}
