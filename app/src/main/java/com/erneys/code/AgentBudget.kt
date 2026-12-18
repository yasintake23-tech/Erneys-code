package com.erneys.code

import kotlinx.serialization.Serializable
import java.io.File

/** Admitted native model requests. Physical HTTP retries are not included. */
@Serializable
data class NativeRequestProgress(val used: Int, val limit: Int) {
    init { require(limit in 0..256 && used >= 0 && (limit == 0 || used <= limit)) }
    val unlimited: Boolean get() = limit == 0
    val remaining: Int get() = if (unlimited) Int.MAX_VALUE - used else limit - used
    val reserve: Int get() = if (unlimited) 0 else (limit / 4).coerceIn(2, 8).coerceAtMost(limit)
    companion object {
        internal fun read(file: File, limit: Int): NativeRequestProgress? = runCatching {
            NativeRequestProgress(file.readText().trim().toInt(), limit)
        }.getOrNull()
    }
}

/** Zero is unlimited only when the user has no monetary caps. Existing paid-cap admission remains bounded. */
internal fun effectiveRequestCap(configured: Int, monetaryCaps: Boolean, affordable: Int?): Int {
    require(configured in 0..256)
    val ceiling = if (configured == 0 && monetaryCaps) 256 else configured
    if (affordable != null) {
        require(affordable > 0) { "The remaining task budget cannot cover one request" }
        return if (ceiling == 0) affordable.coerceAtMost(256) else minOf(ceiling, affordable)
    }
    return ceiling
}
internal fun requestCapAllows(cap: Int, used: Int): Boolean = cap in 0..256 && used >= 0 && (cap == 0 || used < cap)
