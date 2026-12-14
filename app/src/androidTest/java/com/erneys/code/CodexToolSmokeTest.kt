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
        val provider = MockWebServer()
        provider.useHttps(HandshakeCertificates.Builder().heldCertificate(credentials).build().sslSocketFactory(), false)
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/v1/chat/completions") {
                    return MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Unexpected fixture path"}}""")
                }
                if (request.getHeader("Authorization") != "Bearer test-key") return MockResponse().setResponseCode(401)
                val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                if (body.str("model") != "gpt-5.1-codex") return MockResponse().setResponseCode(400)
                val payload = if (turns.incrementAndGet() == 1) {
                    if (body.arr("tools").none { it.jsonObject.child("function").str("name") == "read_file" }) {
                        return MockResponse().setResponseCode(400)
                    }
                    listOf(
                        """{"id":"smoke-one","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_read","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"sample.txt\"}"}}]},"finish_reason":null}]}""",
                        """{"id":"smoke-one","choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""
                    )
                } else {
                    if (body.arr("messages").none { it.jsonObject.str("role") == "tool" &&
                            it.jsonObject.str("tool_call_id") == "call_read" && it.jsonObject.str("content") == "Fixture content" }) {
                        return MockResponse().setResponseCode(400)
                    }
                    listOf(
                        """{"id":"smoke-two","choices":[{"delta":{"content":"Fixture confirmed"},"finish_reason":null}]}""",
                        """{"id":"smoke-two","choices":[{"delta":{},"finish_reason":"stop"}]}""",
                        """{"id":"smoke-two","choices":[],"usage":{"prompt_tokens":25,"completion_tokens":3,"total_tokens":28}}"""
                    )
                }
                return MockResponse().addHeader("Content-Type", "text/event-stream")
                    .setBody(payload.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
            }
        }
        val workspaceRoot = File(root, "projects")
        val workspace = Workspace(workspaceRoot, File(root, "metadata")).apply {
            create("fixture")
            write("fixture", "sample.txt", null, "Fixture content")
        }
        val toolHost = WorkspaceTools(workspace, "fixture", listOf("test-key"))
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
                    }.start()
                val rpc = CodexRpc(process.inputStream.reader(), process.outputStream.writer(), this) { method, params ->
                    toolHost.handle(method, params)
                }
                try { rpc.initialize(); block(rpc) }
                finally { process.destroyForcibly(); rpc.close() }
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
                coroutineScope {
                    val done = CompletableDeferred<String>()
                    val text = StringBuilder()
                    val collect = launch(start = CoroutineStart.UNDISPATCHED) {
                        rpc.notifications.collect { event ->
                            if (event.method == "item/agentMessage/delta") text.append(event.params.str("delta"))
                            if (event.method == "turn/completed") done.complete(event.params.child("turn").str("status"))
                        }
                    }
                    try {
                        rpc.call("turn/start", buildJsonObject {
                            put("threadId", id)
                            putJsonArray("input") { addJsonObject { put("type", "text"); put("text", "Read sample.txt") } }
                        })
                        assertEquals("completed", withTimeout(35_000) { done.await() })
                        assertEquals("Fixture confirmed", text.toString())
                    } finally { collect.cancel() }
                }
                id
            }
            assertEquals(2, turns.get())
            assertEquals(1, toolHost.steps)
            appServer { rpc ->
                val restored = rpc.call("thread/resume", buildJsonObject { put("threadId", threadId) }).child("thread")
                assertEquals(threadId, restored.str("id"))
                assertTrue(restored.arr("turns").isNotEmpty())
            }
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
