package com.erneys.code

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class V15BatchToolsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun call(host: WorkspaceTools, tool: String, key: String, data: String): JsonObject =
        host.handle("item/tool/call", buildJsonObject {
            put("tool", tool)
            putJsonObject("arguments") { put(key, data) }
        })
    private fun ok(result: JsonObject) = result["success"]!!.jsonPrimitive.boolean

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
}
