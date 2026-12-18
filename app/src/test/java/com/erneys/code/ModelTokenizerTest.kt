package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class ModelTokenizerTest {
    @Test fun knownBpeAndUnknownEndpointAreDistinguished() {
        val open = ProviderSettings(provider = Provider.OPENAI, protocol = Protocol.RESPONSES, model = "gpt-4o")
        val result = ModelTokenizer.count(open, "hello world")
        assertTrue(result.exactText)
        assertEquals(2L, result.tokens)
        val custom = ProviderSettings(provider = Provider.CUSTOM, model = "gpt-4o")
        assertFalse(ModelTokenizer.count(custom, "hello world").exactText)
        assertTrue(ModelTokenizer.count(custom, "fun f() = \"Türkçe 😀\"").tokens > 0)
    }

    @Test fun specialTokensAreCountedAsOrdinaryText() {
        val open = ProviderSettings(provider = Provider.OPENAI, protocol = Protocol.RESPONSES, model = "gpt-4")
        assertTrue(ModelTokenizer.count(open, "<|endoftext|>").tokens > 1)
    }
}
