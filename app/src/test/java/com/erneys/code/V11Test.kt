package com.erneys.code

import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class V11Test {
    @Test fun pastedGitHubCredentialIsNormalizedBeforeIdentityRequest() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"login":"fixture","avatar_url":"https://avatars.githubusercontent.com/u/1"}"""))
            val github = GitHub(api = server.url("/"))
            val account = github.account("  'Bearer github_pat_example'\n")
            assertEquals("fixture", account.login)
            val sent = server.takeRequest()
            assertEquals("/user", sent.path)
            assertEquals("Bearer github_pat_example", sent.getHeader("Authorization"))
            assertEquals("2022-11-28", sent.getHeader("X-GitHub-Api-Version"))
            assertThrows(IllegalArgumentException::class.java) { normalizeGitHubToken("fixture\r\nX-Test: secret") }
        }
    }

    @Test fun githubErrorsDistinguishAuthenticationRateLimitAndPermissions() {
        MockWebServer().use { server ->
            val github = GitHub(api = server.url("/"))
            fun check(status: Int, kind: GitHubProblem, header: Pair<String, String>? = null, body: String = "{}") {
                val response = MockResponse().setResponseCode(status).setBody(body)
                header?.let { response.setHeader(it.first, it.second) }
                server.enqueue(response)
                val error = assertThrows(GitHubFailure::class.java) { github.account("synthetic-token") }
                assertEquals(kind, error.problem)
                assertFalse(error.message.orEmpty().contains("synthetic-token"))
            }
            check(401, GitHubProblem.CREDENTIAL)
            check(401, GitHubProblem.EXPIRED, "GitHub-Authentication-Token-Expiration" to "2020-01-01 00:00:00 UTC")
            check(403, GitHubProblem.PERMISSION, body = """{"message":"Resource not accessible by personal access token"}""")
            check(403, GitHubProblem.RATE_LIMIT, "X-RateLimit-Remaining" to "0")
            check(404, GitHubProblem.NOT_FOUND)
            check(429, GitHubProblem.RATE_LIMIT)
        }
    }

    @Test fun attachmentValidationAndOptInVisionPayloads() {
        assertTrue(acceptsText("application/octet-stream", "Engine.cs"))
        assertFalse(acceptsText("application/octet-stream", "image.exe"))
        assertEquals(3, bounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 3).size)
        assertThrows(IllegalArgumentException::class.java) { bounded(ByteArrayInputStream(ByteArray(4)), 3) }

        val picture = PromptImage("image/jpeg", "SGVsbG8=")
        val input = listOf(Turn("user", "Question", listOf(picture)))
        val open = ProviderSettings(provider = Provider.OPENAI, protocol = Protocol.RESPONSES, model = "gpt-4.1")
        val inference = Inference()
        assertThrows(IllegalArgumentException::class.java) { inference.request(open, "test-key", input, true) }
        val protocols = mapOf(Protocol.RESPONSES to "input_image", Protocol.CHAT to "image_url",
            Protocol.MESSAGES to "media_type", Protocol.CONVERSE to "bytes", Protocol.GEMINI to "inline_data")
        val bedrock = ProviderSettings(provider = Provider.BEDROCK, model = "fixture", imageInputEnabled = true)
        protocols.forEach { (protocol, field) ->
            val settings = if (protocol == Protocol.GEMINI) ProviderSettings(
                provider = Provider.GEMINI, protocol = protocol, model = "fixture", imageInputEnabled = true
            ) else bedrock.copy(protocol = protocol)
            val request = inference.request(settings, "test-key", input, true)
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            assertTrue(body.contains(field))
            assertTrue(body.contains(picture.base64))
        }
    }

    @Test fun modeAndReasoningCapabilitiesRemainIndependent() {
        assertFalse(AgentMode.ASK.isCodexMode())
        assertFalse(AgentMode.AUTO.isCodexMode())
        assertTrue(listOf(AgentMode.PLAN, AgentMode.AGENT, AgentMode.REVIEW).all(AgentMode::isCodexMode))
        val groq = ProviderSettings(provider = Provider.GROQ, protocol = Protocol.CHAT, model = "openai/gpt-oss-120b")
        assertEquals(listOf("low", "medium", "high"), groq.reasoningOptions())
        assertTrue(groq.copy(model = "unverified-model").reasoningOptions().isEmpty())
        assertFalse(groq.canAttachImages())
    }
}
