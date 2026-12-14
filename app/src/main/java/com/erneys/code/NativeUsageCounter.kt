package com.erneys.code

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Count changes in cumulative totals, not repeated "last" snapshots. */
internal class NativeUsageCounter {
    var resumed = false
    private var previous: JsonObject? = null
    private var accumulated = Tokens()

    fun record(total: JsonObject, last: JsonObject): Tokens {
        if (total.isEmpty()) return accumulated
        val before = previous
        if (before == total) return accumulated
        fun read(obj: JsonObject?, key: String): Long? =
            (obj?.get(key) as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }
        fun sum(key: String, current: Long?): Long? {
            val value = read(total, key) ?: return current
            val prior = read(before, key)
            val delta = when {
                prior != null && value >= prior -> value - prior
                prior != null || resumed -> read(last, key) ?: return current
                else -> value
            }
            return (current ?: 0L) + delta
        }
        accumulated = Tokens(sum("inputTokens", accumulated.input), sum("outputTokens", accumulated.output),
            sum("cachedInputTokens", accumulated.cached), sum("reasoningOutputTokens", accumulated.reasoning))
        previous = total
        return accumulated
    }
}
