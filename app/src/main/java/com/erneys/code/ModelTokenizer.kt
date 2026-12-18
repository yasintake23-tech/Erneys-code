package com.erneys.code

import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType

internal data class TokenEstimate(val tokens: Long, val encoding: String, val exactText: Boolean)

/** Local BPE for documented model families; custom endpoints never inherit an encoding by model name alone.
 * Exact means ordinary text only, not the provider's chat framing, tools, images, or hidden tokens. */
internal object ModelTokenizer {
    private val registry by lazy { Encodings.newLazyEncodingRegistry() }

    internal fun encoding(settings: ProviderSettings): EncodingType? {
        when (settings.tokenizer) {
            "estimate" -> return null
            "o200k_base" -> return EncodingType.O200K_BASE
            "cl100k_base" -> return EncodingType.CL100K_BASE
            "p50k_base" -> return EncodingType.P50K_BASE
            "r50k_base" -> return EncodingType.R50K_BASE
        }
        val host = runCatching { settings.base().host }.getOrNull()
        if (settings.provider != Provider.OPENAI || host != "api.openai.com") return null
        val model = settings.model.lowercase(java.util.Locale.ROOT)
        return when {
            model == "gpt-4o" || model.startsWith("gpt-4o-") ||
                model == "gpt-4.1" || model.startsWith("gpt-4.1-") ||
                model == "gpt-5" || model.startsWith("gpt-5-") || model.startsWith("gpt-5.") ||
                model.matches(Regex("o[134](-.*)?")) -> EncodingType.O200K_BASE
            model == "gpt-4" || model.startsWith("gpt-4-") ||
                model == "gpt-3.5-turbo" || model.startsWith("gpt-3.5-turbo-") ||
                model.startsWith("text-embedding-3-") -> EncodingType.CL100K_BASE
            else -> null
        }
    }

    fun count(settings: ProviderSettings, text: String): TokenEstimate {
        if (text.isEmpty()) return TokenEstimate(0, encoding(settings)?.name ?: "estimated", encoding(settings) != null)
        val type = encoding(settings)
        if (type != null) {
            try {
                val n = registry.getEncoding(type).countTokensOrdinary(text)
                return TokenEstimate(n.toLong(), type.name, true)
            } catch (_: RuntimeException) {
                // Unsupported platform/regex: fall back without preventing tasks.
            } catch (_: LinkageError) {
                // A missing implementation must not crash the host.
            }
        }
        // Conservative estimate for unknown tokenizers, including punctuation-heavy code and Unicode.
        // This is not a guaranteed upper bound on a private tokenizer.
        val bytes = text.toByteArray(Charsets.UTF_8).size.toLong()
        val punctuation = text.count { !it.isLetterOrDigit() && !it.isWhitespace() }.toLong()
        return TokenEstimate(maxOf((bytes + 1) / 2, punctuation), "estimated", false)
    }

    fun budget(settings: ProviderSettings, text: String): Long = count(settings, text).tokens
}
