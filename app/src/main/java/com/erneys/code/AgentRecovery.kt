package com.erneys.code

internal fun localRequestBudgetReached(message: String?): Boolean =
    message.orEmpty().contains("Android turn request budget reached", ignoreCase = true)

/** Only known transient errors are retried; permanent auth, billing and context failures stop. */
internal fun agentRecoveryDelay(error: ProviderFailure, attempt: Int): Long? {
    if (attempt < 0 || localRequestBudgetReached(error.message)) return null
    val message = error.message.orEmpty().lowercase(java.util.Locale.ROOT)
    if (error.status in setOf(400, 401, 402, 403, 404) ||
        listOf("insufficient_quota", "billing", "daily limit", "quota or billing", "context limit", "context length",
            "request too large", "authentication", "invalid api key", "request budget", "request limit",
            "unclassified error", "provider rejected the stream", "unsupported chat", "unsupported codex").any { it in message }) return null
    if ("provider rejected tool generation" in message) return if (attempt < 3) (2_000L shl attempt) else null
    if (error.status == 429 || "rate limit (429)" in message || "http 429" in message) {
        val seconds = error.retryAfterSeconds ?: 60L
        return if (seconds in 1..3600) maxOf(seconds + 1, 60L) * 1000L else null
    }
    val transient = error.status in setOf(408, 500, 502, 503, 504) ||
        listOf("timed out", "timeout", "stream disconnected", "connection reset", "connection refused",
            "network error", "provider unavailable (503)", "http 502", "http 503", "http 504").any { it in message }
    return if (transient) (5_000L shl attempt.coerceAtMost(4)).coerceAtMost(60_000L) else null
}

internal fun isAgentContinuation(prompt: String): Boolean =
    Regex("^(devam(?: et)?|kaldığın yerden devam(?: et)?|continue|resume|proceed)[!?. ]*$",
        RegexOption.IGNORE_CASE).matches(prompt.trim())
