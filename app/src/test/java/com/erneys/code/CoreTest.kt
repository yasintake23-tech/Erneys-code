package com.erneys.code

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun settings(protocol: Protocol) = ProviderSettings(protocol = protocol, model = "example.test-model:1")

    @Test fun documentedBedrockRequests() {
        val inference = Inference()
        val input = listOf(Turn("user", "Hello"))
        val responses = inference.request(settings(Protocol.RESPONSES), "ABS-example", input, true)
        assertEquals("https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1/responses", responses.url.toString())
        assertEquals("Bearer ABS-example", responses.header("Authorization"))
        val chat = inference.request(settings(Protocol.CHAT).copy(endpoint = "https://bedrock-mantle.us-east-1.api.aws/v1"),
            "ABS-example", input, true)
        assertEquals("/v1/chat/completions", chat.url.encodedPath)
        val messages = inference.request(settings(Protocol.MESSAGES), "ABS-example", input, true)
        assertEquals("ABS-example", messages.header("x-api-key"))
        assertEquals("/anthropic/v1/messages", messages.url.encodedPath)
        val converse = inference.request(settings(Protocol.CONVERSE), "ABS-example", input, true)
        assertEquals("/model/example.test-model:1/converse-stream", converse.url.encodedPath)
    }

    @Test fun isolationAndCustomHeaders() {
        val inference = Inference()
        val groq = ProviderSettings(provider = Provider.GROQ, protocol = Protocol.CHAT, model = "manual")
        val request = inference.request(groq, "account-a", listOf(Turn("user", "Ping")), true,
            mapOf("X-Tenant" to "tenant-a"))
        assertEquals("api.groq.com", request.url.host)
        assertEquals("tenant-a", request.header("X-Tenant"))
        assertEquals("Bearer account-a", request.header("Authorization"))
        assertThrows(IllegalArgumentException::class.java) { validateHeaders(mapOf("authorization" to "replacement")) }
        assertThrows(IllegalArgumentException::class.java) {
            settings(Protocol.RESPONSES).copy(endpoint = "https://example.org").base()
        }
        val gemini = inference.request(ProviderSettings(provider = Provider.GEMINI, protocol = Protocol.GEMINI, model = "manual"),
            "account-b", listOf(Turn("user", "Ping")), true)
        assertEquals("account-b", gemini.header("x-goog-api-key"))
        assertNull(gemini.header("X-Tenant"))
        assertNull(gemini.header("Authorization"))
    }

    @Test fun streamingAndUsage() {
        val output = mutableListOf<InferenceEvent>()
        sse(Buffer().writeUtf8(
            "event: response.output_text.delta\ndata: {\"delta\":\"Hello\"}\n\n" +
                "event: response.completed\ndata: {\"response\":{\"usage\":{\"input_tokens\":12,\"output_tokens\":2}}}\n\n"
        )) { type, data -> output += events(Protocol.RESPONSES, data, type, true) }
        assertEquals(listOf(InferenceEvent.Text("Hello"), InferenceEvent.Count(Tokens(12, 2))), output)
    }

    @Test fun providerPermissionErrorRedactsBody() {
        val request = okhttp3.Request.Builder().url("https://example.test").build()
        val response = okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
            .code(403).message("Forbidden").body(okhttp3.ResponseBody.create(media,
                """{"__type":"AccessDeniedException","message":"credential-secret"}""")).build()
        val error = assertThrows(ProviderFailure::class.java) { response.use(::checkResponse) }
        assertTrue(error.message!!.contains("Access denied"))
        assertFalse(error.message!!.contains("credential-secret"))
    }

    @Test fun budgetAccounting() {
        val profile = settings(Protocol.CHAT).copy(inputPrice = 2.0, outputPrice = 8.0, maxTokens = 1000)
        assertEquals(0.01, enforceBudget(profile, 1000, 0.0, 0.0)!!, 0.000001)
        assertThrows(IllegalArgumentException::class.java) {
            enforceBudget(profile.copy(dailyLimit = 0.02), 1000, 0.0, 0.016)
        }
        assertThrows(IllegalArgumentException::class.java) {
            enforceBudget(profile.copy(outputPrice = null, requestLimit = 0.05), 1000, 0.0, 0.0)
        }
    }

    @Test fun githubAuthorizationAndPagination() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[{"full_name":"owner/repository"}]"""))
            val github = GitHub(api = server.url("/"))
            assertEquals("owner/repository", github.get("user/repos", "test-only", 2).jsonArray[0].jsonObject.str("full_name"))
            val request = server.takeRequest()
            assertEquals("/user/repos?page=2&per_page=30", request.path)
            assertEquals("Bearer test-only", request.getHeader("Authorization"))
            assertThrows(IllegalArgumentException::class.java) { github.repo("https://example.org/owner/repo") }
        }
    }

    @Test fun checkpointRestoresAndRefusesConcurrentEdits() {
        val workspace = Workspace(temporary.newFolder(), temporary.newFolder())
        workspace.create("test")
        workspace.write("test", "src/one.kt", null, "original")
        val checkpoint = workspace.apply("test", listOf(Change("src/one.kt", "original", "edited"), Change("two.kt", null, "new")))
        assertEquals("edited", workspace.read("test", "src/one.kt"))
        workspace.write("test", "src/one.kt", "edited", "outside edit")
        assertThrows(IllegalStateException::class.java) { workspace.restore("test", checkpoint) }
        assertEquals("new", workspace.read("test", "two.kt"))
        workspace.write("test", "src/one.kt", "outside edit", "edited")
        workspace.restore("test", checkpoint)
        assertEquals("original", workspace.read("test", "src/one.kt"))
        assertFalse(workspace.resolve("test", "two.kt").exists())
    }

    @Test fun workspaceTraversalAndToolPermissions() {
        val workspace = Workspace(temporary.newFolder(), temporary.newFolder())
        workspace.create("test")
        for (path in listOf("../escape", "/absolute", "src/../../escape", ".git/config", "a\\b")) {
            assertThrows(IllegalArgumentException::class.java) { workspace.resolve("test", path) }
        }
        workspace.write("test", "lfs.dat", null, "version https://git-lfs.github.com/spec/v1\noid sha256:example")
        assertThrows(IllegalArgumentException::class.java) {
            workspace.write("test", "lfs.dat", workspace.read("test", "lfs.dat"), "invalid")
        }
        val host = WorkspaceTools(workspace, "test", listOf("test-secret"))
        val tool = buildJsonObject {
            put("tool", "propose_file")
            putJsonObject("arguments") { put("path", "src/example.kt"); put("text", "fun example() = Unit") }
        }
        assertEquals("false", host.handle("item/tool/call", tool).str("success"))
        host.mode = AgentMode.AGENT
        assertEquals("true", host.handle("item/tool/call", tool).str("success"))
        assertFalse(workspace.resolve("test", "src/example.kt").exists())
        assertEquals(1, host.proposals.size)
    }

    @Test fun localGitStagesCommitsAndReadsDiff() {
        val root = temporary.newFolder()
        org.eclipse.jgit.api.Git.init().setDirectory(root).call().use { git ->
            java.io.File(root, "sample.txt").writeText("before\n")
            git.add().addFilepattern("sample.txt").call()
            git.commit().setMessage("Initial").setAuthor("Test", "test@example.invalid").call()
        }
        val file = java.io.File(root, "sample.txt")
        file.writeText("after\n")
        val local = LocalGit(root)
        assertTrue(local.status().any { it.contains("Modified") })
        assertTrue(local.diff("sample.txt", false).contains("+after"))
        local.stage("sample.txt")
        assertTrue(local.diff("sample.txt", true).contains("-before"))
        local.commit("Edited", "Test", "test@example.invalid")
        assertTrue(local.log().first().endsWith("Edited"))
    }

    @Test fun rpcHandshakeAndInterruptFrames() = runBlocking {
        val androidReads = java.io.PipedReader(8192)
        val serverWrites = java.io.PipedWriter(androidReads)
        val serverReads = java.io.PipedReader(8192)
        val androidWrites = java.io.PipedWriter(serverReads)
        val server = Thread {
            val i = serverReads.buffered()
            fun answer(method: String) {
                val packet = json.parseToJsonElement(i.readLine()).jsonObject
                check(packet.str("method") == method)
                serverWrites.write("""{"id":${packet["id"]},"result":{"userAgent":"codex/test"}}""" + "\n")
                serverWrites.flush()
            }
            answer("initialize")
            check(json.parseToJsonElement(i.readLine()).jsonObject.str("method") == "initialized")
            answer("turn/interrupt")
        }
        server.start()
        CodexRpc(androidReads, androidWrites, this) { _, _ -> buildJsonObject {} }.use { rpc ->
            assertEquals("codex/test", rpc.initialize().str("userAgent"))
            assertEquals("codex/test", rpc.call("turn/interrupt").str("userAgent"))
        }
        server.join(3000)
        assertFalse(server.isAlive)
    }
}
