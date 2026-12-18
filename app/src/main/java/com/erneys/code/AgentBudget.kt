package com.erneys.code

import kotlinx.serialization.Serializable
import java.io.File

/** Admitted native model requests. Physical HTTP retries are not included. */
@Serializable
data class NativeRequestProgress(val used: Int, val limit: Int) {
    init { require(limit in 1..256 && used in 0..limit) }
    val remaining: Int get() = limit - used
    val reserve: Int get() = (limit / 4).coerceIn(2, 8).coerceAtMost(limit)
    companion object {
        internal fun read(file: File, limit: Int): NativeRequestProgress? = runCatching {
            NativeRequestProgress(file.readText().trim().toInt(), limit)
        }.getOrNull()
    }
}
