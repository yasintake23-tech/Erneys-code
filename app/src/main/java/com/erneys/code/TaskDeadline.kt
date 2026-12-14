package com.erneys.code

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async

/** A single monotonic task deadline shared by runtime and tool broker. */
internal fun taskDeadline(minutes: Int, now: Long = System.nanoTime()): Long {
    require(minutes in 1..120)
    return now + TimeUnit.MINUTES.toNanos(minutes.toLong())
}

internal fun remainingTaskMillis(deadline: Long, now: Long = System.nanoTime()): Long {
    val remaining = deadline - now
    return if (remaining <= 0L) 0L else (remaining + 999_999L) / 1_000_000L
}


// Extensions are explicit and capped by the original task start, not by the current time.
internal class AdjustableTaskClock(minutes: Int, private val start: Long = System.nanoTime()) {
    private val end = java.util.concurrent.atomic.AtomicLong(taskDeadline(minutes, start))
    fun remaining(now: Long = System.nanoTime()): Long = remainingTaskMillis(end.get(), now)
    fun extend(minutes: Int, now: Long = System.nanoTime()): Boolean {
        require(minutes in 1..120)
        while (true) {
            val old = end.get()
            if (old - now <= 0L) return false
            val next = minOf(taskDeadline(120, start), old + TimeUnit.MINUTES.toNanos(minutes.toLong()))
            if (next <= old) return false
            if (end.compareAndSet(old, next)) return true
        }
    }
}

internal suspend fun <T : Any> awaitAdjustableTask(clock: AdjustableTaskClock, block: suspend () -> T): T? =
    kotlinx.coroutines.coroutineScope {
        val work = async { block() }
        try {
            var result: T? = null
            while (result == null && clock.remaining() > 0L) {
                result = kotlinx.coroutines.withTimeoutOrNull(minOf(clock.remaining(), 1000L)) { work.await() }
            }
            result
        } finally {
            if (!work.isCompleted) work.cancel()
        }
    }
