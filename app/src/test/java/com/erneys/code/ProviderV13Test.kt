package com.erneys.code

import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ProviderV13Test {
    @Test fun keyDetectionAndModelMetadataDoNotInventCapabilities() {
        assertEquals(Provider.GROQ, suggestedProvider("gsk_fixture"))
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

    @Test fun cloneFailureCategoriesAreStable() {
        assertEquals(CloneProblem.AUTH, cloneProblem(java.io.IOException("403 Forbidden")))
        assertEquals(CloneProblem.SHALLOW, cloneProblem(java.io.IOException("shallow history unsupported")))
        assertEquals(CloneProblem.NETWORK, cloneProblem(java.io.IOException("Connection reset")))
        assertEquals(CloneProblem.TLS, cloneProblem(java.io.IOException("certificate error")))
    }
}
