package com.erneys.code

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class CodexToolSmokeTest {
    @Test fun androidNativeCodexExecutesAToolAndRestoresItsSession() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "codex-smoke-${id()}").apply { mkdirs() }
        val credentials = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val certificate = File(root, "mock-ca.pem").apply { writeText(credentials.certificatePem()) }
        val turns = AtomicInteger()
        val workspace = Workspace(File(root, "projects"), File(root, "metadata")).apply {
            create("fixture")
            write("fixture", "app/sample.txt", null, "Fixture content\n")
            write("fixture", "docs/notes.txt", null, "Fixture notes\n")
            write("fixture", "docs/delete.txt", null, "Remove this fixture\n")
        }
        val local = workspace.root("fixture")
        val remote = File(root, "bare")
        org.eclipse.jgit.api.Git.init().setBare(true).setDirectory(remote).call().close()
        org.eclipse.jgit.api.Git.init().setInitialBranch("work").setDirectory(local).call().use { git ->
            val config = git.repository.config
            config.setString("remote", "origin", "url", remote.canonicalFile.toURI().toString())
            config.save()
            git.add().addFilepattern(".").call()
            git.commit().setMessage("Fixture baseline").setAuthor("Fixture", "fixture@example.invalid")
                .setCommitter("Fixture", "fixture@example.invalid").call()
            git.push().setRemote("origin").setRefSpecs(org.eclipse.jgit.transport.RefSpec("refs/heads/work:refs/heads/work")).call()
        }
        val toolHost = WorkspaceTools(
            workspace, "fixture", listOf("test-key"),
            WorkspacePolicy(DevelopmentPolicy.AUTONOMOUS, "fixtures/local", "work",
                allowDelete = true, allowCommit = true, allowPush = true, inferenceRequests = 48),
            identity = GitHubAccount("fixture", ""), controlledRemote = remote
        ).apply { mode = AgentMode.AGENT }
        data class Operation(val tool: String, val expected: String, val args: Map<String, String>)
        fun action(tool: String, expected: String, vararg args: Pair<String, String>) = Operation(tool, expected, args.toMap())
        val operations = listOf(
            action("list_files", "app/", "path" to ""),
            action("list_files", "app/sample.txt", "path" to "app"),
            action("list_files", "docs/notes.txt", "path" to "docs"),
            action("read_file", "Fixture content", "path" to "app/sample.txt"),
            action("read_file", "Fixture notes", "path" to "docs/notes.txt"),
            action("create_file", "checkpoint", "path" to "docs/new.txt", "text" to "New content\n"),
            action("replace_text", "checkpoint", "path" to "app/sample.txt", "old" to "Fixture content", "text" to "Changed content"),
            action("read_file", "Changed content", "path" to "app/sample.txt"),
            action("delete_file", "checkpoint", "path" to "docs/delete.txt"),
            action("git_status", "docs/new.txt"),
            action("git_diff", "Changed content", "path" to "app/sample.txt"),
            action("git_stage", "Staged", "path" to "app/sample.txt"),
            action("git_stage", "Staged", "path" to "docs/new.txt"),
            action("git_stage", "Staged", "path" to "docs/delete.txt"),
            action("git_commit", "commit", "message" to "Complete workspace fixture"),
            action("git_push", "https://github.com/fixtures/local/commit/")
        )
        val provider = MockWebServer()
        provider.useHttps(HandshakeCertificates.Builder().heldCertificate(credentials).build().sslSocketFactory(), false)
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                fun reject(reason: String) = MockResponse().setResponseCode(400)
                    .setBody(buildJsonObject { putJsonObject("error") { put("message", reason) } }.toString())
                if (request.path != "/v1/chat/completions") return reject("Unexpected fixture path")
                if (request.getHeader("Authorization") != "Bearer test-key") return MockResponse().setResponseCode(401)
                val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                if (body.str("model") != "gpt-5.1-codex") return reject("Incorrect fixture model")
                val messages = body.arr("messages").map { it.jsonObject }
                if (messages.any { it.str("role") != "assistant" && "tool_calls" in it }) {
                    return reject("Only assistant messages may contain tool_calls")
                }
                val expectedIds = ArrayDeque<String>()
                messages.forEach { message ->
                    when (message.str("role")) {
                        "assistant" -> {
                            if (expectedIds.isNotEmpty()) return reject("Assistant message interrupts tool results")
                            message.arr("tool_calls").forEach { expectedIds.addLast(it.jsonObject.str("id")) }
                        }
                        "tool" -> if (expectedIds.removeFirstOrNull() != message.str("tool_call_id")) return reject("Unpaired tool result")
                        else -> if (expectedIds.isNotEmpty()) return reject("Tool results missing before message")
                    }
                }
                if (expectedIds.isNotEmpty()) return reject("Missing tool result")
                val index = turns.getAndIncrement()
                if (index > 0 && index <= operations.size) {
                    val previous = messages.lastOrNull() ?: return reject("Missing messages")
                    if (previous.str("tool_call_id") != "fixture_${index - 1}" ||
                        !previous.str("content").contains(operations[index - 1].expected)) {
                        return reject("Unexpected tool result at step $index: ${previous.str("content").take(180)}")
                    }
                }
                if (index > operations.size && messages.none { it.str("role") == "user" && it.str("content").contains("Continue the fixture") }) {
                    return reject("Restored request is missing the continuation")
                }
                val call = operations.getOrNull(index)
                if (call != null && body.arr("tools").none { it.jsonObject.child("function").str("name") == call.tool }) {
                    return reject("Missing registered tool ${call.tool}")
                }
                fun chunk(finish: String?, delta: JsonObject) = buildJsonObject {
                    put("id", "fixture-response-$index")
                    putJsonArray("choices") { addJsonObject {
                        put("delta", delta)
                        put("finish_reason", finish?.let(::JsonPrimitive) ?: JsonNull)
                    } }
                }
                val chunks = if (call != null) {
                    val arguments = JsonObject(call.args.mapValues { JsonPrimitive(it.value) }).toString()
                    val split = arguments.length / 2
                    listOf(chunk(null, buildJsonObject { putJsonArray("tool_calls") { addJsonObject {
                        put("index", 0); put("id", "fixture_$index"); put("type", "function")
                        putJsonObject("function") { put("name", call.tool); put("arguments", arguments.take(split)) }
                    } } }), chunk(null, buildJsonObject { putJsonArray("tool_calls") { addJsonObject {
                        put("index", 0)
                        putJsonObject("function") { put("arguments", arguments.drop(split)) }
                    } } }), chunk("tool_calls", buildJsonObject {}))
                } else listOf(chunk(null, buildJsonObject {
                    put("content", if (index == operations.size) "Fixture confirmed" else "Continuation confirmed")
                }), chunk("stop", buildJsonObject {}))
                return MockResponse().addHeader("Content-Type", "text/event-stream")
                    .setBody(chunks.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
            }
        }
        val home = File(root, "home").apply { mkdirs() }
        val cwd = File(root, "sandbox").apply { mkdirs() }
        try {
            provider.start()
            File(home, "config.toml").writeText(
                """
                model = "gpt-5.1-codex"
                model_provider = "erneys"
                web_search = "disabled"
                [analytics]
                enabled = false
                [model_providers.erneys]
                name = "Mock provider"
                wire_api = "responses"
                base_url = "${provider.url("/v1")}"
                env_key = "ERNEYS_PROVIDER_KEY"
                request_max_retries = 0
                stream_max_retries = 0
                """.trimIndent()
            )
            val binary = CodexRuntime.executable(context)
            assertTrue(binary.canExecute())
            suspend fun <T> appServer(block: suspend (CodexRpc) -> T): T = withContext(Dispatchers.IO) {
                val process = ProcessBuilder(binary.path).directory(cwd)
                    .redirectError(File(root, "native-stderr.log"))
                    .apply {
                        environment().clear()
                        environment()["HOME"] = home.path
                        environment()["CODEX_HOME"] = home.path
                        environment()["TMPDIR"] = root.path
                        environment()["PATH"] = "/nonexistent"
                        environment()["CODEX_CA_CERTIFICATE"] = certificate.path
                        environment()["ERNEYS_PROVIDER_KEY"] = "test-key"
                        environment()["ERNEYS_CHAT_COMPLETIONS"] = "1"
                        environment()["ERNEYS_CHAT_USAGE"] = "1"
                        environment()["ERNEYS_REQUEST_LIMIT"] = "48"
                    }.start()
                val rpc = CodexRpc(process.inputStream.reader(), process.outputStream.writer(), this) { method, params ->
                    toolHost.handle(method, params)
                }
                try { rpc.initialize(); block(rpc) }
                finally { process.destroyForcibly(); rpc.close() }
            }
            suspend fun turn(rpc: CodexRpc, thread: String, prompt: String, expected: String) = coroutineScope {
                val done = CompletableDeferred<String>()
                val text = StringBuilder()
                val collect = launch(start = CoroutineStart.UNDISPATCHED) {
                    rpc.notifications.collect { event ->
                        if (event.method == "item/agentMessage/delta") text.append(event.params.str("delta"))
                        if (event.method == "turn/completed") {
                            val turn = event.params.child("turn")
                            done.complete(turn.str("status") + ":" + turn.child("error").str("message"))
                        }
                    }
                }
                try {
                    rpc.call("turn/start", buildJsonObject {
                        put("threadId", thread)
                        putJsonArray("input") { addJsonObject { put("type", "text"); put("text", prompt) } }
                    })
                    assertEquals("completed:", withTimeout(95_000) { done.await() })
                    assertEquals(expected, text.toString())
                } finally { collect.cancel() }
            }
            val threadId = appServer { rpc ->
                val id = rpc.call("thread/start", buildJsonObject {
                    put("cwd", cwd.path)
                    put("approvalPolicy", "on-request")
                    put("sandbox", "read-only")
                    put("dynamicTools", toolHost.schema())
                    put("persistExtendedHistory", true)
                }).child("thread").str("id")
                assertTrue(id.isNotBlank())
                turn(rpc, id, "Inspect the workspace, change files and push the fixture.", "Fixture confirmed")
                id
            }
            assertEquals(operations.size + 1, turns.get())
            assertEquals(operations.size, toolHost.steps)
            assertTrue(toolHost.steps > 12)
            assertEquals("Changed content\n", workspace.read("fixture", "app/sample.txt"))
            assertFalse(workspace.resolve("fixture", "docs/delete.txt").exists())
            org.eclipse.jgit.api.Git.open(remote).use { git ->
                assertEquals(LocalGit(local).head(), git.repository.resolve("refs/heads/work").name())
            }
            appServer { rpc ->
                val restored = rpc.call("thread/resume", buildJsonObject { put("threadId", threadId) }).child("thread")
                assertEquals(threadId, restored.str("id"))
                assertTrue(restored.arr("turns").isNotEmpty())
                turn(rpc, threadId, "Continue the fixture", "Continuation confirmed")
            }
            assertEquals(operations.size + 2, turns.get())
        } catch (failure: Throwable) {
            val stderr = File(root, "native-stderr.log").takeIf(File::isFile)?.readText().orEmpty()
            if (stderr.isNotBlank()) failure.addSuppressed(AssertionError(stderr.take(6000)))
            throw failure
        } finally {
            provider.close()
            root.deleteRecursively()
        }
    }
}
