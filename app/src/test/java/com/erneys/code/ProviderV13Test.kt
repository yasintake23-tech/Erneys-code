package com.erneys.code

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ProviderV13Test {
    @Test fun keyDetectionAndModelMetadataDoNotInventCapabilities() {
        assertEquals(Provider.GROQ, suggestedProvider("gsk_fixture"))
        assertEquals(Provider.CEREBRAS, suggestedProvider("csk-fixture"))
        assertEquals("api.cerebras.ai", quickProviderSettings(Provider.CEREBRAS).base().host)
        assertEquals(Protocol.CHAT, quickProviderSettings(Provider.CEREBRAS).protocol)
        assertEquals(Provider.HUGGING_FACE, suggestedProvider("hf_fixture"))
        assertNull(suggestedProvider("sk_generic_fixture"))
        val data = json.parseToJsonElement("""{"id":"example/model","name":"Example","context_length":32000,"top_provider":{"max_completion_tokens":4000},"architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"supported_parameters":["tools"]}""").jsonObject
        val model = parseDiscoveredModel(Provider.OPENROUTER, data)!!
        assertEquals(32000, model.contextWindow)
        assertEquals(4000, model.outputLimit)
        assertEquals(true, model.vision)
        assertEquals(true, model.tools)
        val old = ProviderSettings(provider = Provider.OPENROUTER, protocol = Protocol.CHAT, model = "old", inputPrice = 3.0, outputPrice = 4.0)
        val selected = old.withDiscoveredModel(model)
        assertEquals("example/model", selected.model)
        assertNull(selected.inputPrice)
        assertTrue(selected.imageInputEnabled)
        val unknown = parseDiscoveredModel(Provider.CUSTOM, buildJsonObject { put("id", "unknown") })!!
        assertNull(unknown.vision)
        assertNull(unknown.tools)
    }

    @Test fun groqFreeGuardIsOptionalAndSeparateFromAdvertisedCapacity() {
        val s = ProviderSettings(provider = Provider.GROQ, protocol = Protocol.CHAT, model = "openai/gpt-oss-120b", autoContext = true, autoOutput = true)
        assertEquals(131072, s.effectiveLimits().context)
        assertEquals(8000, s.requestLimits().context)
        assertEquals(1536, s.requestLimits().maxTokens)
        assertEquals(65536, s.copy(quotaFriendly = false).requestLimits().maxTokens)
        assertEquals(5L, retryAfterSeconds("4.2"))
        assertNull(retryAfterSeconds("invalid"))
        assertTrue(isRateLimited(ProviderFailure("HTTP 429", 429, 20)))
        assertEquals(AutoAction.INSPECT, routeObvious("Repo ne hakkında", true, null))
        assertEquals(AutoAction.INSPECT, routeObvious("Repoyu analiz et", true, null))
    }

    @Test fun discoveredCapacityAndEconomicalBudgetAreSeparate() {
        val s = ProviderSettings(provider = Provider.OPENROUTER, protocol = Protocol.CHAT, model = "example/model",
            autoContext = true, autoOutput = true, discoveredContext = 131072, discoveredOutput = 65536)
        assertEquals(131072, s.effectiveLimits().context)
        assertEquals(32768, s.requestLimits().context)
        assertEquals(4096, s.requestLimits().maxTokens)
        assertEquals(65536, s.copy(quotaFriendly = false).requestLimits().maxTokens)
        assertEquals(12000, s.copy(autoOutput = false, maxTokens = 12000).requestLimits().maxTokens)
        val groq = ProviderSettings(provider = Provider.GROQ, protocol = Protocol.CHAT, model = "openai/gpt-oss-20b")
        assertEquals("low", groq.requestLimits().reasoning)
        assertEquals("high", groq.copy(reasoning = "high").requestLimits().reasoning)
        assertEquals("", groq.copy(reasoning = "xhigh").safeWireSettings().reasoning)
    }
    @Test fun missingCapacityMetadataPreservesConfiguredValuesAndNeverClaimsMaximum() {
        val settings = ProviderSettings(provider = Provider.CUSTOM, protocol = Protocol.CHAT, endpoint = "https://example.invalid/v1",
            model = "fixture-model", autoContext = true, autoOutput = true, quotaFriendly = false)
        assertEquals(16_000, settings.effectiveLimits().context)
        assertEquals(2_048, settings.effectiveLimits().maxTokens)
        val largerConfigured = settings.copy(context = 96_000, maxTokens = 12_000)
        assertEquals(96_000, largerConfigured.requestLimits().context)
        assertEquals(12_000, largerConfigured.requestLimits().maxTokens)
    }



    @Test fun firstPartyReasoningParametersAreNormalizedWithoutTouchingCustomEndpoints() {
        val s = ProviderSettings(provider = Provider.OPENAI, protocol = Protocol.RESPONSES, model = "gpt-5.4", reasoning = "low", temperature = 0.4)
        assertNull(s.safeWireSettings().temperature)
        assertEquals(0.4, s.copy(reasoning = "none").safeWireSettings().temperature)
        assertEquals(0.4, s.copy(endpoint = "https://example.invalid/v1").safeWireSettings().temperature)
        val body = okio.Buffer()
        Inference().request(s, "fixture", listOf(Turn("user", "hello")), true).body!!.writeTo(body)
        val wire = json.parseToJsonElement(body.readUtf8()).jsonObject
        assertFalse("temperature" in wire)
        assertEquals("low", wire["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
    }

    @Test fun catalogFollowsGeminiPagesWithoutLeakingCredentials() {
        val requested = mutableListOf<HttpUrl>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requested += request.url
            assertEquals("generativelanguage.googleapis.com", request.url.host)
            assertEquals("synthetic-key", request.header("x-goog-api-key"))
            val second = request.url.queryParameter("pageToken") == "second"
            val body = if (!second) """{"models":[{"name":"models/a","supportedGenerationMethods":["generateContent"],"inputTokenLimit":12000}],"nextPageToken":"second"}"""
                else """{"models":[{"name":"models/b","supportedGenerationMethods":["embedContent"]}]}"""
            Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody(media)).build()
        }.build()
        val models = Inference(http).discover(ProviderSettings(provider = Provider.GEMINI, protocol = Protocol.GEMINI), "synthetic-key")
        assertEquals(listOf("a", "b"), models.map { it.id })
        assertEquals(2, requested.size)
        assertEquals(true, models[0].chatUsable)
        assertEquals(false, models[1].chatUsable)
        assertEquals("gsk_fixture", normalizeProviderKey("Bearer gsk_fixture"))
        assertEquals(4L, ProviderFailure("rate", 429, 3, true).rateRetryDelay())
        assertNull(ProviderFailure("quota", 429, 3600, true).rateRetryDelay())
        assertNull(ProviderFailure("too large", 429, 1, false).rateRetryDelay())
        assertEquals(3L, ProviderFailure("unavailable", 503).rateRetryDelay())
        assertNull(ProviderFailure("unavailable", 503, 60).rateRetryDelay())
    }

    @Test fun cloneFailureCategoriesAreStable() {
        assertEquals(CloneProblem.AUTH, cloneProblem(java.io.IOException("403 Forbidden")))
        assertEquals(CloneProblem.SHALLOW, cloneProblem(java.io.IOException("shallow history unsupported")))
        assertEquals(CloneProblem.NETWORK, cloneProblem(java.io.IOException("Connection reset")))
        assertEquals(CloneProblem.TLS, cloneProblem(java.io.IOException("certificate error")))
    }

    @Test fun customReasoningChoicesAreExplicitAndJarvisPresetIsEndpointScoped() {
        val settings = ProviderSettings(provider = Provider.CUSTOM, protocol = Protocol.RESPONSES,
            endpoint = "https://jarvisai.to/v1", model = "gpt-6.1-sol")
        assertTrue(settings.isJarvisResponses())
        assertTrue("low" in settings.reasoningOptions())
        assertEquals("", settings.safeWireSettings().reasoning)
        assertFalse(settings.copy(endpoint = "https://example.invalid/v1").isJarvisResponses())
        assertFalse(settings.copy(protocol = Protocol.CHAT).isJarvisResponses())
    }
}
